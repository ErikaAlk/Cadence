package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.CourseWithSessions
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek

data class FieldChange(val field: String, val from: String, val to: String)

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun periodRangeText(start: Int, end: Int) =
    if (start == end) "第 $start 节" else "第 $start-$end 节"

internal fun slot(day: DayOfWeek, start: Int, end: Int, weeks: WeekSet): String =
    "${DAY_NAMES[day.value - 1]} ${periodRangeText(start, end)} · ${WeekSetText.describe(weeks)}"

fun NormalizedSession.scheduleDescription() = listOfNotNull(
    slot(dayOfWeek, startPeriod, endPeriod, weeks), location, teacher,
).joinToString(" · ")

/** 课程卡片首次进入可见区域时才格式化排课明细，滚动回来复用结果。 */
class CourseUpdate(val title: String, details: () -> List<String>) {
    val lines by lazy(details)
}

data class SessionChange(
    val local: CourseSession,
    val remote: NormalizedSession,
    val changes: List<FieldChange>,
)

data class CourseDiff(
    val local: Course,
    val remote: NormalizedCourse,
    val nameChange: FieldChange?,
    val addedSessions: List<NormalizedSession>,
    val removedSessions: List<CourseSession>,
    val changedSessions: List<SessionChange>,
    /** 排课内容相同，仍可能需要补录教务编号。 */
    val unchangedSessions: List<Pair<CourseSession, NormalizedSession>>,
) {
    val courseIdChanged: Boolean
        get() = !remote.sourceCourseId.isNullOrBlank() && remote.sourceCourseId != local.sourceCourseId

    val sessionIdsChanged = unchangedSessions.filter { (existing, incoming) ->
        !incoming.sourceSessionId.isNullOrBlank() && incoming.sourceSessionId != existing.sourceSessionId
    }

    val hasChanges: Boolean
        get() = nameChange != null || addedSessions.isNotEmpty() ||
            removedSessions.isNotEmpty() || changedSessions.isNotEmpty()
}

data class ScheduleDiff(
    val sourceId: String,
    val addedCourses: List<NormalizedCourse>,
    private val removed: List<CourseWithSessions>,
    val changedCourses: List<CourseDiff>,
    val unchangedCourseCount: Int,
    /** 只补录编号的课程不计入面向用户的调课提示。 */
    val identityUpdates: List<CourseDiff> = emptyList(),
) {
    val removedCourses = removed.map { it.course }

    val hasChanges: Boolean
        get() = addedCourses.isNotEmpty() || removedCourses.isNotEmpty() || changedCourses.isNotEmpty()

    val changeCount: Int
        get() = addedCourses.size + removedCourses.size + changedCourses.sumOf {
            (if (it.nameChange != null) 1 else 0) +
                it.addedSessions.size + it.removedSessions.size + it.changedSessions.size
        }

    /**
     * 给通知和同步预览用的人话。刻意只挑最有信息量的几条，
     * 不要因为一点无关字段变化就把用户淹了。
     */
    fun summaryLines(limit: Int = 4): List<String> {
        val lines = mutableListOf<String>()
        addedCourses.forEach { lines += "新增：" + it.officialName }
        removedCourses.forEach { lines += "移除：" + it.officialName }
        for (c in changedCourses) {
            val name = c.local.shownName
            c.nameChange?.let { lines += name + " 改名为 " + it.to }
            c.changedSessions.forEach { s ->
                val detail = s.changes.joinToString("，") { it.field + " " + it.from + " → " + it.to }
                lines += name + " " + detail
            }
            if (c.addedSessions.isNotEmpty()) lines += name + " 新增 " + c.addedSessions.size + " 次课"
            if (c.removedSessions.isNotEmpty()) lines += name + " 减少 " + c.removedSessions.size + " 次课"
        }
        if (lines.size <= limit) return lines
        return lines.take(limit) + ("等 " + changeCount + " 项变化")
    }

    /** 手动同步按课程列出全部变化。新增或移除整门课程只计一次。 */
    fun updates(): List<CourseUpdate> = buildList {
        for (course in addedCourses) {
            add(CourseUpdate("新增 ${course.officialName}") { course.sessions.map { it.scheduleDescription() } })
        }
        for (entry in removed) {
            add(CourseUpdate("移除 ${entry.course.shownName}") { entry.sessions.map { it.previousSlot() } })
        }
        for (course in changedCourses) {
            add(CourseUpdate(course.local.shownName) { course.detailLines() })
        }
    }

    private fun CourseSession.previousSlot() =
        listOfNotNull(slot(dayOfWeek, startPeriod, endPeriod, weeks), location, teacher).joinToString(" · ")

    private fun CourseDiff.detailLines(): List<String> = buildList {
        nameChange?.let { add("课程名 ${it.from} → ${it.to}") }
        for (session in addedSessions) add("新增 ${session.scheduleDescription()}")
        for (session in removedSessions) add("移除 ${session.previousSlot()}")
        for (change in changedSessions) with(change.local) {
            val fields = change.changes.joinToString("，") { "${it.field} ${it.from} → ${it.to}" }
            val context = listOfNotNull(
                slot(dayOfWeek, startPeriod, endPeriod, weeks),
                location?.trim()?.takeIf { it.isNotEmpty() && it == change.remote.location?.trim() },
                teacher?.trim()?.takeIf { it.isNotEmpty() && it == change.remote.teacher?.trim() },
            )
            add(context.joinToString(" · ") + "\n" + fields)
        }
    }

    companion object {
        fun empty(sourceId: String) = ScheduleDiff(sourceId, emptyList(), emptyList(), emptyList(), 0)
    }
}

/**
 * 课表 Diff。同步绝不允许 delete all + insert all，必须走这里。
 *
 * 匹配策略，从强到弱：
 * 1. 远端稳定 ID（sourceCourseId / sourceSessionId）
 * 2. 课程按 officialName；排课按整组相似度总分最大配对
 *
 * 打分而不是精确匹配，是因为调课本身就会改星期或节次——
 * 精确匹配会把「改了教室的同一节课」看成一删一增，通知就变成噪音了。
 */
object DiffEngine {

    private fun CourseSession.slot() = Triple(dayOfWeek, startPeriod, endPeriod)

    /** 只有同一时段按周拆开的排课，才需要在直接合并前核对个人修改。 */
    fun hasSplitWeeks(course: CourseWithSessions): Boolean {
        val sessions = course.sessions
        if (sessions.size < 2 || sessions.all { it.weeks == sessions.first().weeks }) return false
        val firstWeeks = mutableMapOf<Triple<DayOfWeek, Int, Int>, WeekSet>()
        return sessions.any { session ->
            firstWeeks.getOrPut(session.slot()) { session.weeks } != session.weeks
        }
    }

    fun hasAdjacentPeriods(course: CourseWithSessions): Boolean {
        val rows = course.sessions
        if (rows.size < 2) return false
        val starts = mutableMapOf<Pair<DayOfWeek, Int>, WeekSet>()
        for (row in rows) {
            val key = row.dayOfWeek to row.startPeriod
            starts[key] = (starts[key] ?: WeekSet.EMPTY) + row.weeks
        }
        return rows.any { row ->
            val next = starts[row.dayOfWeek to row.endPeriod + 1] ?: return@any false
            (next intersect row.weeks).isNotEmpty
        }
    }

    fun diff(
        local: List<CourseWithSessions>,
        remote: NormalizedSchedule,
        overriddenSessionIds: Set<String> = emptySet(),
    ): ScheduleDiff = compareCourses(local, remote) { _, _ -> overriddenSessionIds }

    /** 同步时先比较原排课，仅在变化的课程可能需要恢复分段时读取一次个人修改。 */
    suspend fun diffWithOverrides(
        local: List<CourseWithSessions>,
        remote: NormalizedSchedule,
        loadIds: suspend () -> Set<String>,
    ): ScheduleDiff {
        var loaded: Set<String>? = null
        return compareCourses(local, remote) { old, incoming ->
            loaded ?: if (old.sessions.isNotEmpty() && (incoming.sessions.any { it.hasMergedPeriods } ||
                hasSplitWeeks(old) || hasAdjacentPeriods(old))
            ) loadIds().also { loaded = it } else emptySet()
        }
    }

    private inline fun compareCourses(
        local: List<CourseWithSessions>,
        remote: NormalizedSchedule,
        overrides: (CourseWithSessions, NormalizedCourse) -> Set<String>,
    ): ScheduleDiff {
        val sourceId = remote.sourceId
        val localOfSource = local.filter { it.course.sourceId == sourceId }
        if (localOfSource.isEmpty() || remote.courses.isEmpty()) {
            return ScheduleDiff(sourceId, remote.courses.toList(), localOfSource, emptyList(), unchangedCourseCount = 0)
        }

        val usedLocal = BooleanArray(localOfSource.size)
        val matches = matchCourses(localOfSource, remote.courses, usedLocal)
        val added = mutableListOf<NormalizedCourse>()
        val changed = mutableListOf<CourseDiff>()
        val identityUpdates = mutableListOf<CourseDiff>()
        var unchanged = 0

        for ((index, rc) in remote.courses.withIndex()) {
            val match = matches[index]

            if (match == null) {
                added += rc
                continue
            }
            val comparison = match.compareSessions(rc)
            val adjusted = if (comparison != SessionComparison.Changed) {
                // 课程改名或补发课程编号不改变分段，无需读取个人覆盖。
                if (match.course.officialName.trim() == rc.officialName.trim() &&
                    (rc.sourceCourseId.isNullOrBlank() || match.course.sourceCourseId == rc.sourceCourseId)
                ) {
                    unchanged++
                    continue
                }
                rc
            } else {
                val overriddenSessionIds = overrides(match, rc)
                rc.preserveLocalPeriods(match, overriddenSessionIds)
                    .preserveLocalWeeks(match, overriddenSessionIds)
                    .preserveOverriddenPeriods(match, overriddenSessionIds)
            }
            val d = diffCourse(match, adjusted, comparison)
            if (d.hasChanges) changed += d else {
                unchanged++
                if (d.courseIdChanged || d.sessionIdsChanged.isNotEmpty()) identityUpdates += d
            }
        }

        val removed = localOfSource.filterIndexed { index, _ -> !usedLocal[index] }

        return ScheduleDiff(sourceId, added, removed, changed, unchanged, identityUpdates)
    }

    private enum class SessionComparison { Identical, Reordered, Changed }

    /** 排课编号也要相同。只补录排课编号的同步仍需进入正常匹配流程。 */
    private fun CourseWithSessions.compareSessions(remote: NormalizedCourse): SessionComparison {
        if (sessions.size != remote.sessions.size) return SessionComparison.Changed
        val firstDifference = sessions.indices.firstOrNull { i ->
            val old = sessions[i]
            val incoming = remote.sessions[i]
            old.sourceSessionId != incoming.sourceSessionId || old.key() != incoming.key()
        } ?: return SessionComparison.Identical
        if (firstDifference == sessions.lastIndex) return SessionComparison.Changed

        // 学校返回的顺序可能与数据库不同。只核对剩余排课，重复项逐次抵消。
        val counts = hashMapOf<Pair<String?, SessionKey>, Int>()
        for (i in firstDifference until sessions.size) {
            val old = sessions[i]
            val key = old.sourceSessionId to old.key()
            counts[key] = (counts[key] ?: 0) + 1
        }
        for (i in firstDifference until remote.sessions.size) {
            val incoming = remote.sessions[i]
            val key = incoming.sourceSessionId to incoming.key()
            val count = counts[key] ?: return SessionComparison.Changed
            if (count == 1) counts.remove(key) else counts[key] = count - 1
        }
        return SessionComparison.Reordered
    }

    /** 先给整张课表保留课程编号，再处理同名课。每组内用原始排课区分班次。 */
    private fun matchCourses(
        local: List<CourseWithSessions>,
        remote: List<NormalizedCourse>,
        used: BooleanArray,
    ): Array<CourseWithSessions?> {
        val matches = arrayOfNulls<CourseWithSessions>(remote.size)
        fun take(li: Int, ri: Int) {
            used[li] = true
            matches[ri] = local[li]
        }
        fun matchGroup(left: List<Int>, right: List<Int>) {
            if (left.size == 1 && right.size == 1) {
                take(left.single(), right.single())
                return
            }
            // 有些来源会在每门课程内重新编号，只有能唯一确定班次的整组排课编号才可单独使用。
            var remainingPairs = minOf(left.size, right.size)
            fun <K> reserve(
                localKey: (CourseWithSessions) -> K?,
                remoteKey: (NormalizedCourse) -> K?,
                unique: Boolean = false,
            ) {
                if (remainingPairs == 0) return
                val available = left.filterNot { used[it] }.groupBy { localKey(local[it]) }
                val pending = right.filter { matches[it] == null }.groupBy { remoteKey(remote[it]) }
                for ((key, incoming) in pending) {
                    val existing = available[key ?: continue] ?: continue
                    if (unique && (existing.size != 1 || incoming.size != 1)) continue
                    val count = minOf(existing.size, incoming.size)
                    for (i in 0 until count) take(existing[i], incoming[i])
                    remainingPairs -= count
                    if (remainingPairs == 0) return
                }
            }
            fun ids(values: List<String?>) = values.takeIf { list ->
                list.isNotEmpty() && list.none { it.isNullOrBlank() }
            }?.groupingBy { it }?.eachCount()
            reserve(
                { item -> ids(item.sessions.map { it.sourceSessionId }) },
                { item -> ids(item.sessions.map { it.sourceSessionId }) },
                unique = true,
            )
            // 先比较完整排课，再处理仅调换教师或教室的班次。计数保留重复排课且不依赖返回顺序。
            fun layout(uniqueDetail: Boolean = false, key: (SessionKey) -> SessionKey) {
                fun <T> signature(name: String, sessions: List<T>, slot: (T) -> SessionKey): Pair<String, Map<SessionKey, Int>>? {
                    val counts = sessions.groupingBy { key(slot(it)) }.eachCount()
                    if (uniqueDetail && counts.keys.none { it.teacher.isNotEmpty() || it.location.isNotEmpty() }) return null
                    return name.trim() to counts
                }
                reserve(
                    { item -> signature(item.course.officialName, item.sessions) { it.key() } },
                    { item -> signature(item.officialName, item.sessions) { it.key() } },
                    unique = uniqueDetail,
                )
            }
            layout { it }
            layout(uniqueDetail = true) { it.copy(location = "") }
            layout(uniqueDetail = true) { it.copy(teacher = "") }
            layout { it.copy(teacher = "", location = "") }
            if (remainingPairs == 0) return
            val remaining = left.asSequence().filterNot { used[it] }.iterator()
            for (ri in right) {
                if (!remaining.hasNext()) break
                if (matches[ri] == null) take(remaining.next(), ri)
            }
        }
        fun matchBy(localKey: (CourseWithSessions) -> String?, remoteKey: (NormalizedCourse) -> String?) {
            val available = local.indices.filterNot { used[it] }.groupBy { localKey(local[it]) }
            val pending = remote.indices.filter { matches[it] == null }.groupBy { remoteKey(remote[it]) }
            for ((key, group) in pending) {
                if (key == null) continue
                matchGroup(available[key] ?: continue, group)
            }
        }
        if (remote.any { !it.sourceCourseId.isNullOrBlank() } && local.any { !it.course.sourceCourseId.isNullOrBlank() }) {
            matchBy({ it.course.sourceCourseId?.takeIf(String::isNotBlank) }, { it.sourceCourseId?.takeIf(String::isNotBlank) })
            if (matches.none { it == null } || used.all { it }) return matches
        }
        matchBy({ it.course.officialName.trim() }, { it.officialName.trim() })
        return matches
    }

    private fun CourseSession.hasPersonalChanges(overriddenIds: Set<String>) =
        !note.isNullOrBlank() || id in overriddenIds

    /** 学校直接返回整段时，仅恢复能完整拼成该段、没有重叠和独立编号的原排课。 */
    private fun NormalizedCourse.preserveLocalPeriods(
        local: CourseWithSessions,
        overriddenIds: Set<String>,
    ): NormalizedCourse {
        if (local.sessions.size < 2 || local.sessions.none { it.hasPersonalChanges(overriddenIds) }) return this
        val byDay = local.sessions.groupBy { it.dayOfWeek }
        val intact = local.sessions.mapTo(hashSetOf()) { it.key().time() }
        return copy(sessions = sessions.flatMap { remote ->
            if (remote.hasMergedPeriods || remote.startPeriod == remote.endPeriod || remote.key().time() in intact)
                return@flatMap listOf(remote)
            fun overlaps(day: DayOfWeek, start: Int, end: Int, weeks: WeekSet) =
                day == remote.dayOfWeek && start <= remote.endPeriod && end >= remote.startPeriod &&
                    (weeks intersect remote.weeks).isNotEmpty
            val parts = byDay[remote.dayOfWeek].orEmpty()
                .filter { overlaps(it.dayOfWeek, it.startPeriod, it.endPeriod, it.weeks) }
                .sortedBy { it.startPeriod }
            if (parts.size < 2 || parts.none { it.hasPersonalChanges(overriddenIds) } ||
                parts.all { it.startPeriod == remote.startPeriod && it.endPeriod == remote.endPeriod } ||
                parts.any { (it.weeks - remote.weeks).isNotEmpty ||
                    (!it.sourceSessionId.isNullOrBlank() && it.sourceSessionId != remote.sourceSessionId) } ||
                !remote.coveredExactlyBy(parts) ||
                sessions.count { overlaps(it.dayOfWeek, it.startPeriod, it.endPeriod, it.weeks) } != 1
            ) listOf(remote)
            else parts.map { remote.copy(startPeriod = it.startPeriod, endPeriod = it.endPeriod, weeks = it.weeks) }
        })
    }

    // 原排课已按起始节次排序。每周都必须恰好拼成学校给出的整段，空档和重叠都会中断匹配。
    private fun NormalizedSession.coveredExactlyBy(parts: List<CourseSession>): Boolean {
        for (week in weeks.toList()) {
            var next = startPeriod
            for (part in parts) {
                if (week !in part.weeks) continue
                if (part.startPeriod != next) return false
                next = part.endPeriod + 1
            }
            if (next != endPeriod + 1) return false
        }
        return true
    }

    /** 学校直接给出整段周次时，只在原有排课恰好覆盖新记录且没有平行班次时拆回原周段。 */
    private fun NormalizedCourse.preserveLocalWeeks(
        local: CourseWithSessions,
        overriddenIds: Set<String>,
    ): NormalizedCourse {
        if (local.sessions.size < 2 || local.sessions.none { it.hasPersonalChanges(overriddenIds) }) return this
        val slots = local.sessions.groupBy { it.slot() }
        val counts = sessions.groupingBy { Triple(it.dayOfWeek, it.startPeriod, it.endPeriod) }.eachCount()
        return copy(sessions = sessions.flatMap { remote ->
            val slot = Triple(remote.dayOfWeek, remote.startPeriod, remote.endPeriod)
            val parts = slots[slot].orEmpty()
            if (remote.hasMergedPeriods || counts[slot] != 1 || parts.size < 2 || parts.none { it.hasPersonalChanges(overriddenIds) } ||
                parts.any { !it.sourceSessionId.isNullOrBlank() && it.sourceSessionId != remote.sourceSessionId } ||
                parts.sumOf { it.weeks.count } != remote.weeks.count ||
                parts.fold(WeekSet.EMPTY) { weeks, part -> weeks + part.weeks } != remote.weeks
            ) listOf(remote)
            else parts.map { remote.copy(weeks = it.weeks) }
        })
    }

    private fun NormalizedCourse.preserveOverriddenPeriods(
        local: CourseWithSessions,
        overriddenIds: Set<String>,
    ): NormalizedCourse {
        if (sessions.none { it.hasMergedPeriods }) return this
        val overrides = local.sessions.filter { it.hasPersonalChanges(overriddenIds) }
        if (overrides.isEmpty()) return this
        val intact = sessions.mapTo(hashSetOf()) { it.key() }
        val unmatched = overrides.filterNot { it.key() in intact }
        if (unmatched.isEmpty()) return this
        // 合并后的时间仍一一对应时，教师和教室变化只参与字段比较。
        val mergedTimes = sessions.filter { it.beforeWeekMerge.isNotEmpty() }.mapTo(hashSetOf()) { it.key().time() }
        val remoteCounts = sessions.groupingBy { it.key().time() }.eachCount()
        val localCounts = local.sessions.groupingBy { it.key().time() }.eachCount()
        val edited = unmatched.filter { old ->
            val time = old.key().time()
            time !in mergedTimes || remoteCounts[time] != 1 || localCounts[time] != 1
        }
        if (edited.isEmpty()) return this
        // 一条个人修改只恢复一组排课。优先选择原教室、教师及完整周次都一致的分段。
        fun candidate(old: CourseSession, parts: List<NormalizedSession>): NormalizedSession? {
            val key = old.key()
            return parts.asSequence().filter { part ->
                old.dayOfWeek == part.dayOfWeek && (old.weeks intersect part.weeks).isNotEmpty &&
                    (old.startPeriod == part.startPeriod && old.endPeriod == part.endPeriod ||
                        (old.startPeriod..old.endPeriod) in part.originalPeriods)
            }.maxByOrNull { part ->
                val other = part.key()
                (if (key.location == other.location) 4 else 0) +
                    (if (key.teacher == other.teacher) 2 else 0) +
                    (if (key.weeks == other.weeks) 1 else 0)
            }
        }
        val groups = sessions.map { it.beforeWeekMerge }.filter { it.isNotEmpty() }.distinct()
        val parts = groups.flatten()
        val matching = edited.mapNotNull { old -> candidate(old, parts)?.let { it to old.weeks } }
            .groupBy({ it.first }, { it.second })
        val restore = groups.filterTo(hashSetOf()) { group -> group.any { it in matching } }
        // 若修改所在的时段仍完整存在，只按周次切分，其他周沿用已经合并的排课。
        val splitWeeks = mutableMapOf<NormalizedSession, List<WeekSet>>()
        val extended = mutableMapOf<List<NormalizedSession>, List<NormalizedSession>>()
        val mergedGroups = sessions.filter { it.beforeWeekMerge in restore }.groupBy { it.beforeWeekMerge }
        groups@ for ((group, merged) in mergedGroups) {
            if (merged.size < 2) continue
            val protected = group.filter { it in matching }
            val retained = protected.mapNotNull { part ->
                val weeks = matching.getValue(part).singleOrNull() ?: return@mapNotNull null
                if (part.originalPeriods.isNotEmpty()) return@mapNotNull null
                if ((weeks - part.weeks).isNotEmpty) {
                    // 一次个人修改可以跨过同一时段的多个教务周段。
                    val available = group.fold(WeekSet.EMPTY) { total, slot ->
                        if (slot.startPeriod == part.startPeriod && slot.endPeriod == part.endPeriod &&
                            slot.originalPeriods.isEmpty()
                        ) total + slot.weeks else total
                    }
                    if ((weeks - available).isNotEmpty) return@mapNotNull null
                }
                part.copy(weeks = weeks)
            }
            if (retained.size == protected.size) {
                // 原时段完整存在时，只保留实际修改过的周次，其余课时沿用教务连排。
                extended[group] = retainSegments(merged, retained)
                continue
            }
            val targets = mutableMapOf<NormalizedSession, MutableList<WeekSet>>()
            for (part in group) {
                val ranges = matching[part] ?: continue
                if (part.originalPeriods.isNotEmpty()) continue@groups
                for (weeks in ranges) {
                    val target = merged.singleOrNull {
                        it.startPeriod == part.startPeriod && it.endPeriod == part.endPeriod && (weeks - it.weeks).isEmpty
                    } ?: continue@groups
                    targets.getOrPut(target) { mutableListOf() } += weeks
                }
            }
            restore.remove(group)
            splitWeeks.putAll(targets)
        }
        val restored = mutableSetOf<List<NormalizedSession>>()
        val expanded = sessions.flatMap { remote ->
            val group = remote.beforeWeekMerge
            when {
                remote in splitWeeks -> restoreWeekRanges(listOf(remote), splitWeeks.getValue(remote))
                group !in restore -> listOf(remote)
                restored.add(group) -> extended[group] ?: group.groupBy { it.startPeriod to it.endPeriod }.values.flatMap { slot ->
                    if (slot.size == 1) slot else restoreWeekRanges(slot, slot.flatMap { matching[it].orEmpty() })
                }
                else -> emptyList()
            }
        }
        val splitParts = edited.mapNotNull { old ->
            candidate(old, expanded)?.takeIf { remote ->
                old.startPeriod != remote.startPeriod || old.endPeriod != remote.endPeriod
            }?.let { it to old }
        }.groupBy({ it.first }, { it.second })
        if (splitParts.isEmpty()) return copy(sessions = expanded)
        val existing = local.sessions.mapTo(hashSetOf()) { it.key() }
        return copy(sessions = expanded.flatMap { remote ->
            val modified = splitParts[remote] ?: return@flatMap listOf(remote)
            val required = modified.groupBy { it.startPeriod..it.endPeriod }
            val time = remote.key().time()
            val alreadyCombined = localCounts.keys.any {
                it.copy(weeks = time.weeks) == time && (it.weeks intersect time.weeks).isNotEmpty
            }
            val periods = remote.originalPeriods.distinct()
            val retained = periods.flatMap { range ->
                val segment = remote.copy(startPeriod = range.first, endPeriod = range.last, originalPeriods = emptyList())
                val edits = required[range]
                // 学校直接给出整学期连排时，原来分教室上课的周段只能从本地课表识别。
                fun hadSeparateWeeks() = local.sessions.any { old ->
                    old.dayOfWeek == segment.dayOfWeek && old.startPeriod == range.first && old.endPeriod == range.last &&
                        (old.weeks intersect segment.weeks).isNotEmpty &&
                        edits.orEmpty().any { (it.weeks intersect old.weeks).isEmpty }
                }
                when {
                    edits == null -> listOfNotNull(segment.takeIf { it.key() in existing })
                    alreadyCombined || hadSeparateWeeks() ->
                        edits.map { segment.copy(weeks = it.weeks intersect remote.weeks) }.distinct()
                    else -> listOf(segment)
                }
            }
            retainSegments(listOf(remote.copy(originalPeriods = emptyList())), retained)
        })
    }

    private fun retainSegments(
        merged: List<NormalizedSession>,
        retained: List<NormalizedSession>,
    ): List<NormalizedSession> {
        val remaining = retained.fold(merged) { slots, part -> slots.flatMap { it.excluding(part) } }
        // 扣除个人修改后，其余时段可能只剩周次不同，合并后保持原排课的身份。
        val combined = remaining.groupBy { it.copy(weeks = WeekSet.EMPTY) }.values.map { parts ->
            parts.reduce { left, right -> left.copy(weeks = left.weeks + right.weeks) }
        }
        return (retained + combined).sortedBy { it.startPeriod }
    }

    private fun NormalizedSession.excluding(part: NormalizedSession): List<NormalizedSession> {
        val shared = weeks intersect part.weeks
        if (shared.isEmpty || part.endPeriod < startPeriod || part.startPeriod > endPeriod) return listOf(this)
        return buildList {
            val otherWeeks = weeks - shared
            if (otherWeeks.isNotEmpty) add(copy(weeks = otherWeeks))
            if (startPeriod < part.startPeriod) add(copy(endPeriod = part.startPeriod - 1, weeks = shared))
            if (endPeriod > part.endPeriod) add(copy(startPeriod = part.endPeriod + 1, weeks = shared))
        }
    }

    /** 个人修改可能覆盖多个教务周段。新增周段时，保留原来一起修改的完整范围。 */
    private fun restoreWeekRanges(
        group: List<NormalizedSession>,
        requestedWeeks: List<WeekSet>,
    ): List<NormalizedSession> {
        val ranges = requestedWeeks.distinct()
        if (ranges.isEmpty()) return group
        val overlappingEdits = ranges.sumOf { it.count } > ranges.fold(WeekSet.EMPTY) { all, weeks -> all + weeks }.count
        val parts = group.toMutableList()
        for (weeks in ranges) {
            val covered = parts.filter { (it.weeks intersect weeks).isNotEmpty }
            if (covered.isEmpty()) continue
            val available = covered.fold(WeekSet.EMPTY) { total, part -> total + part.weeks }
            val retained = available intersect weeks
            if (covered.size == 1 && retained == available) continue
            // 不同修改覆盖同一周时，保留学校给出的分界，避免把同一周分给多条修改。
            if (overlappingEdits && retained != available) continue
            parts.removeAll(covered.toSet())
            parts += covered.first().copy(weeks = retained)
            for (part in covered) {
                val added = part.weeks - weeks
                if (added.isNotEmpty) parts += part.copy(weeks = added)
            }
        }
        return parts
    }

    private fun diffCourse(
        local: CourseWithSessions,
        remote: NormalizedCourse,
        comparison: SessionComparison,
    ): CourseDiff {
        val nameChange = if (local.course.officialName.trim() != remote.officialName.trim()) {
            FieldChange("课程名", local.course.officialName, remote.officialName)
        } else {
            null
        }

        if (comparison != SessionComparison.Changed) {
            val pairs = if (comparison == SessionComparison.Identical) local.sessions.zip(remote.sessions)
                else matchSessions(local.sessions, remote.sessions).pairs
            return CourseDiff(local.course, remote, nameChange, emptyList(), emptyList(), emptyList(), pairs)
        }

        val (pairs, added, removed) = matchSessions(local.sessions, remote.sessions)

        val changedSessions = mutableListOf<SessionChange>()
        val unchangedSessions = mutableListOf<Pair<CourseSession, NormalizedSession>>()
        for (pair in pairs) {
            val (l, r) = pair
            val fields = compareSession(l, r)
            if (fields.isEmpty()) {
                unchangedSessions += pair
            } else {
                changedSessions += SessionChange(l, r, fields)
            }
        }

        return CourseDiff(
            local = local.course,
            remote = remote,
            nameChange = nameChange,
            addedSessions = added,
            removedSessions = removed,
            changedSessions = changedSessions,
            unchangedSessions = unchangedSessions,
        )
    }

    private fun compareSession(l: CourseSession, r: NormalizedSession): List<FieldChange> {
        val out = mutableListOf<FieldChange>()
        if (l.dayOfWeek != r.dayOfWeek) {
            out += FieldChange("星期", DAY_NAMES[l.dayOfWeek.value - 1], DAY_NAMES[r.dayOfWeek.value - 1])
        }
        if (l.startPeriod != r.startPeriod || l.endPeriod != r.endPeriod) {
            out += FieldChange(
                "节次",
                periodRangeText(l.startPeriod, l.endPeriod),
                periodRangeText(r.startPeriod, r.endPeriod),
            )
        }
        if (l.weeks != r.weeks) {
            out += FieldChange("周次", WeekSetText.describe(l.weeks), WeekSetText.describe(r.weeks))
        }
        if (l.location.orEmpty().trim() != r.location.orEmpty().trim()) {
            out += FieldChange("教室", displayOrUnset(l.location), displayOrUnset(r.location))
        }
        if (l.teacher.orEmpty().trim() != r.teacher.orEmpty().trim()) {
            out += FieldChange("教师", displayOrUnset(l.teacher), displayOrUnset(r.teacher))
        }
        return out
    }

    private fun displayOrUnset(v: String?): String = v.orEmpty().trim().ifBlank { "未填" }

    private data class SessionKey(
        val day: DayOfWeek,
        val start: Int,
        val end: Int,
        val weeks: WeekSet,
        val teacher: String,
        val location: String,
    )

    private fun SessionKey.time() = copy(teacher = "", location = "")

    private fun CourseSession.key() =
        SessionKey(dayOfWeek, startPeriod, endPeriod, weeks, teacher.orEmpty().trim(), location.orEmpty().trim())

    private fun NormalizedSession.key() =
        SessionKey(dayOfWeek, startPeriod, endPeriod, weeks, teacher.orEmpty().trim(), location.orEmpty().trim())

    /**
     * 先固定远端编号和完全一致的排课，再按相似度匹配。
     * 分数低于 [MIN_SCORE] 的安排分别计入删除和新增。
     */
    private fun matchSessions(
        local: List<CourseSession>,
        remote: List<NormalizedSession>,
    ): SessionMatches {
        if (local.isEmpty() || remote.isEmpty()) return SessionMatches(emptyList(), remote, local)
        if (local.size == 1 && remote.size == 1) {
            val old = local.single()
            val incoming = remote.single()
            val sameId = !old.sourceSessionId.isNullOrBlank() && old.sourceSessionId == incoming.sourceSessionId
            return if (sameId || score(old.key(), incoming.key()) >= MIN_SCORE) {
                SessionMatches(listOf(old to incoming), emptyList(), emptyList())
            } else SessionMatches(emptyList(), remote, local)
        }
        val pairs = mutableListOf<Pair<CourseSession, NormalizedSession>>()
        val takenLocal = BooleanArray(local.size)
        val takenRemote = BooleanArray(remote.size)
        val localKeys by lazy(LazyThreadSafetyMode.NONE) { local.map { it.key() } }
        val remoteKeys by lazy(LazyThreadSafetyMode.NONE) { remote.map { it.key() } }

        fun take(li: Int, ri: Int) {
            pairs += local[li] to remote[ri]
            takenLocal[li] = true
            takenRemote[ri] = true
        }

        fun matchGroup(locals: List<Int>, remotes: List<Int>, sameId: Boolean) {
            if (locals.isEmpty() || remotes.isEmpty()) return
            if (sameId && locals.size == 1 && remotes.size == 1) {
                take(locals.single(), remotes.single())
                return
            }
            // 编号重复时也先固定完全相同的排课，避免换序挪走用户的本地覆盖。
            val available = HashMap<SessionKey, ArrayDeque<Int>>()
            for (ri in remotes) available.getOrPut(remoteKeys[ri]) { ArrayDeque(1) }.addLast(ri)
            for (li in locals) {
                val ri = available[localKeys[li]]?.removeFirstOrNull() ?: continue
                take(li, ri)
            }
            val left = locals.filterNot { takenLocal[it] }
            if (left.isEmpty()) return
            val right = remotes.filterNot { takenRemote[it] }
            // 整组的重合周数只用于打破总分相同的平局。
            val scale = minOf(left.size, right.size).toLong() * WeekSet.MAX_WEEK + 1
            assignBest(left, right, { li, ri ->
                val score = score(localKeys[li], remoteKeys[ri])
                if (!sameId && score < MIN_SCORE) return@assignBest 0L
                val base = if (sameId) score + 1 else score
                base * scale + (local[li].weeks intersect remote[ri].weeks).count
            }, ::take)
        }

        val remoteById = remote.indices.filterNot { remote[it].sourceSessionId.isNullOrBlank() }
            .groupBy { remote[it].sourceSessionId }
        if (remoteById.isNotEmpty()) {
            val localById = local.indices.filter { local[it].sourceSessionId in remoteById }
                .groupBy { local[it].sourceSessionId }
            for ((id, indices) in localById) matchGroup(indices, remoteById.getValue(id), sameId = true)
        }
        if (pairs.size < minOf(local.size, remote.size)) {
            matchGroup(local.indices.filterNot { takenLocal[it] }, remote.indices.filterNot { takenRemote[it] }, sameId = false)
        }
        return SessionMatches(
            pairs,
            if (pairs.size == remote.size) emptyList() else remote.filterIndexed { index, _ -> !takenRemote[index] },
            if (pairs.size == local.size) emptyList() else local.filterIndexed { index, _ -> !takenLocal[index] },
        )
    }

    private inline fun assignBest(
        left: List<Int>,
        right: List<Int>,
        weight: (Int, Int) -> Long,
        take: (Int, Int) -> Unit,
    ) {
        if (left.isEmpty() || right.isEmpty()) return
        // 较少的一侧作行，避免单次排课与大量安排比较时补成方阵。
        val transpose = left.size > right.size
        val rows = if (transpose) right else left
        val columns = if (transpose) left else right
        // 只剩一条排课时，直接选出最高分。同分沿用原顺序，零分不配对。
        if (rows.size == 1) {
            val row = rows.single()
            var best = -1
            var score = 0L
            for (column in columns) {
                val value = if (transpose) weight(column, row) else weight(row, column)
                if (value > score) {
                    score = value
                    best = column
                }
            }
            if (best >= 0) {
                if (transpose) take(best, row) else take(row, best)
            }
            return
        }
        // 候选全部同分时每行只保留一个值，整批更换教室时无需构造完整矩阵。
        val weights = Array(rows.size) { i ->
            val first = if (transpose) weight(columns[0], rows[i]) else weight(rows[i], columns[0])
            var scores: LongArray? = null
            for (j in 1 until columns.size) {
                val value = if (transpose) weight(columns[j], rows[i]) else weight(rows[i], columns[j])
                if (value == first) continue
                if (scores == null) scores = LongArray(columns.size) { first }
                scores[j] = value
            }
            scores ?: longArrayOf(first)
        }
        if (weights.all { it.size == 1 }) {
            for (i in rows.indices) if (weights[i][0] != 0L) take(left[i], right[i])
            return
        }
        for (i in weights.indices) {
            if (weights[i].size == 1) weights[i] = LongArray(columns.size) { weights[i][0] }
        }
        for ((j, i) in maximumWeightAssignment(weights).withIndex()) {
            if (i < 0 || weights[i][j] == 0L) continue
            val li = if (transpose) columns[j] else rows[i]
            val ri = if (transpose) rows[i] else columns[j]
            take(li, ri)
        }
    }

    /** 矩形匈牙利算法。用负分作代价，零分表示不配对。内部第 0 列是每次搜索的起点。 */
    private fun maximumWeightAssignment(weights: Array<LongArray>): IntArray {
        if (weights.isEmpty()) return IntArray(0)
        val width = weights.first().size
        val rowPotential = LongArray(weights.size + 1)
        val colPotential = LongArray(width + 1)
        val owner = IntArray(width + 1)
        val previous = IntArray(width + 1)
        val used = BooleanArray(width + 1)
        val distance = LongArray(width + 1)
        for (row in 1..weights.size) {
            owner[0] = row
            var column = 0
            used.fill(false)
            distance.fill(Long.MAX_VALUE)
            do {
                used[column] = true
                val current = owner[column]
                var delta = Long.MAX_VALUE
                var next = 0
                for (j in 1..width) {
                    if (used[j]) continue
                    val cost = -weights[current - 1][j - 1] - rowPotential[current] - colPotential[j]
                    if (cost < distance[j]) {
                        distance[j] = cost
                        previous[j] = column
                    }
                    if (distance[j] < delta) {
                        delta = distance[j]
                        next = j
                    }
                }
                for (j in 0..width) {
                    if (used[j]) {
                        rowPotential[owner[j]] += delta
                        colPotential[j] -= delta
                    } else distance[j] -= delta
                }
                column = next
            } while (owner[column] != 0)
            do {
                val parent = previous[column]
                owner[column] = owner[parent]
                column = parent
            } while (column != 0)
        }
        return IntArray(width) { owner[it + 1] - 1 }
    }

    private data class SessionMatches(
        val pairs: List<Pair<CourseSession, NormalizedSession>>,
        val added: List<NormalizedSession>,
        val removed: List<CourseSession>,
    )

    private fun score(l: SessionKey, r: SessionKey): Int {
        var s = 0
        if (l.day == r.day) s += 4
        if (l.start == r.start) s += 3
        if (l.end == r.end) s += 1
        if (l.weeks == r.weeks) s += 2
        if (l.location.isNotEmpty() && l.location == r.location) s += 2
        if (l.teacher.isNotEmpty() && l.teacher == r.teacher) s += 1
        return s
    }

    /** 例如星期相同，或起止节次均相同。 */
    private const val MIN_SCORE = 4

}
