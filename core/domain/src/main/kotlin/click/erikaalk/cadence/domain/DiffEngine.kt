package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.CourseWithSessions
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession

data class FieldChange(val field: String, val from: String, val to: String)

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
    val removedCourses: List<Course>,
    val changedCourses: List<CourseDiff>,
    val unchangedCourseCount: Int,
    /** 只补录编号的课程不计入面向用户的调课提示。 */
    val identityUpdates: List<CourseDiff> = emptyList(),
) {
    val hasChanges: Boolean
        get() = addedCourses.isNotEmpty() || removedCourses.isNotEmpty() || changedCourses.isNotEmpty()

    val changeCount: Int
        get() = addedCourses.size + removedCourses.size + changedCourses.sumOf {
            1 + it.addedSessions.size + it.removedSessions.size + it.changedSessions.size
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
        return lines.take(limit) + ("等 " + lines.size + " 项变化")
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
 * 2. 课程按 officialName；排课按相似度配对，存在遗漏时查找增广路径
 *
 * 打分而不是精确匹配，是因为调课本身就会改星期或节次——
 * 精确匹配会把「改了教室的同一节课」看成一删一增，通知就变成噪音了。
 */
object DiffEngine {

    fun diff(local: List<CourseWithSessions>, remote: NormalizedSchedule): ScheduleDiff {
        val sourceId = remote.sourceId
        val localOfSource = local.filter { it.course.sourceId == sourceId }

        val byRemoteId = localOfSource.groupBy { it.course.sourceCourseId }
        // 先为整张课表保留编号匹配的课程。新出现的同名课程可能排在原课之前。
        val usedLocal = mutableSetOf<String>()
        val idMatches = remote.courses.map { rc ->
            val id = rc.sourceCourseId?.takeIf { it.isNotBlank() } ?: return@map null
            byRemoteId[id]?.firstOrNull { usedLocal.add(it.course.id) }
        }
        val byName = localOfSource.filter { it.course.id !in usedLocal }
            .groupBy { it.course.officialName.trim() }
        val added = mutableListOf<NormalizedCourse>()
        val changed = mutableListOf<CourseDiff>()
        val identityUpdates = mutableListOf<CourseDiff>()
        var unchanged = 0

        for ((index, rc) in remote.courses.withIndex()) {
            val match = idMatches[index]
                ?: byName[rc.officialName.trim()]?.firstOrNull { it.course.id !in usedLocal }

            if (match == null) {
                added += rc
                continue
            }
            usedLocal += match.course.id
            val d = diffCourse(match, rc)
            if (d.hasChanges) changed += d else {
                unchanged++
                if (d.courseIdChanged || d.sessionIdsChanged.isNotEmpty()) identityUpdates += d
            }
        }

        val removed = localOfSource
            .filter { it.course.id !in usedLocal }
            .map { it.course }

        return ScheduleDiff(sourceId, added, removed, changed, unchanged, identityUpdates)
    }

    private fun diffCourse(local: CourseWithSessions, remote: NormalizedCourse): CourseDiff {
        val nameChange = if (local.course.officialName.trim() != remote.officialName.trim()) {
            FieldChange("课程名", local.course.officialName, remote.officialName)
        } else {
            null
        }

        val (pairs, added) = matchSessions(local.sessions, remote.sessions)
        val matchedLocal = pairs.map { it.first.id }.toSet()

        val changedSessions = mutableListOf<SessionChange>()
        val unchangedSessions = mutableListOf<Pair<CourseSession, NormalizedSession>>()
        for ((l, r) in pairs) {
            val fields = compareSession(l, r)
            if (fields.isEmpty()) {
                unchangedSessions += l to r
            } else {
                changedSessions += SessionChange(l, r, fields)
            }
        }

        return CourseDiff(
            local = local.course,
            remote = remote,
            nameChange = nameChange,
            addedSessions = added,
            removedSessions = local.sessions.filter { it.id !in matchedLocal },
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
                l.startPeriod.toString() + "-" + l.endPeriod,
                r.startPeriod.toString() + "-" + r.endPeriod,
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

    /**
     * 先固定远端编号和完全一致的排课，再按相似度匹配。
     * 分数低于 [MIN_SCORE] 的安排分别计入删除和新增。
     */
    private fun matchSessions(
        local: List<CourseSession>,
        remote: List<NormalizedSession>,
    ): SessionMatches {
        val pairs = mutableListOf<Pair<CourseSession, NormalizedSession>>()
        val takenLocal = BooleanArray(local.size)
        val takenRemote = BooleanArray(remote.size)

        val remoteById = remote.indices.groupBy { remote[it].sourceSessionId }
        for ((li, l) in local.withIndex()) {
            val id = l.sourceSessionId?.takeIf { it.isNotBlank() } ?: continue
            val ri = remoteById[id]?.firstOrNull { !takenRemote[it] } ?: continue
            pairs += l to remote[ri]
            takenLocal[li] = true
            takenRemote[ri] = true
        }

        // 先固定未调整的课，避免为了多配一对而挪走原本完全一致的安排。
        for ((li, l) in local.withIndex()) {
            if (takenLocal[li]) continue
            val ri = remote.indices.firstOrNull {
                !takenRemote[it] && l.dayOfWeek == remote[it].dayOfWeek &&
                    l.startPeriod == remote[it].startPeriod && l.endPeriod == remote[it].endPeriod &&
                    l.weeks == remote[it].weeks && compareSession(l, remote[it]).isEmpty()
            } ?: continue
            pairs += l to remote[ri]
            takenLocal[li] = true
            takenRemote[ri] = true
        }

        val candidates = mutableListOf<Candidate>()
        for ((li, l) in local.withIndex()) {
            if (takenLocal[li]) continue
            for ((ri, r) in remote.withIndex()) {
                if (takenRemote[ri]) continue
                val s = score(l, r)
                if (s >= MIN_SCORE) candidates += Candidate(s, li, ri)
            }
        }
        candidates.sortWith(
            compareByDescending<Candidate> { it.score }
                .thenBy { it.localIndex }
                .thenBy { it.remoteIndex },
        )
        val owner = IntArray(remote.size) { -1 }
        for (c in candidates) {
            if (takenLocal[c.localIndex] || takenRemote[c.remoteIndex]) continue
            takenLocal[c.localIndex] = true
            takenRemote[c.remoteIndex] = true
            owner[c.remoteIndex] = c.localIndex
        }
        if (takenLocal.contains(false) && takenRemote.contains(false)) {
            val choices = candidates.groupBy { it.localIndex }
            for (li in local.indices) {
                if (!takenLocal[li] && li in choices) augment(li, choices, owner, takenRemote)
            }
        }
        for ((ri, li) in owner.withIndex()) {
            if (li >= 0) pairs += local[li] to remote[ri]
        }
        return SessionMatches(pairs, remote.filterIndexed { index, _ -> !takenRemote[index] })
    }

    /** 从未配对的本地排课开始，找到空位后沿原路重排。找不到时保留全部原匹配。 */
    private fun augment(
        start: Int,
        choices: Map<Int, List<Candidate>>,
        owner: IntArray,
        takenRemote: BooleanArray,
    ) {
        val queue = ArrayDeque<Pair<Int, Int>>()
        val parent = IntArray(owner.size) { -1 }
        val previous = IntArray(owner.size) { -1 }
        queue.addLast(start to -1)
        while (queue.isNotEmpty()) {
            val (li, from) = queue.removeFirst()
            for (candidate in choices[li].orEmpty()) {
                val ri = candidate.remoteIndex
                if (parent[ri] >= 0) continue
                parent[ri] = li
                previous[ri] = from
                if (owner[ri] >= 0) {
                    queue.addLast(owner[ri] to ri)
                    continue
                }
                takenRemote[ri] = true
                var slot = ri
                while (slot >= 0) {
                    owner[slot] = parent[slot]
                    slot = previous[slot]
                }
                return
            }
        }
    }

    private data class SessionMatches(
        val pairs: List<Pair<CourseSession, NormalizedSession>>,
        val added: List<NormalizedSession>,
    )

    private data class Candidate(
        val score: Int,
        val localIndex: Int,
        val remoteIndex: Int,
    )

    private fun score(l: CourseSession, r: NormalizedSession): Int {
        var s = 0
        if (l.dayOfWeek == r.dayOfWeek) s += 4
        if (l.startPeriod == r.startPeriod) s += 3
        if (l.endPeriod == r.endPeriod) s += 1
        if (l.weeks == r.weeks) s += 2
        if (!l.location.isNullOrBlank() && l.location == r.location) s += 2
        if (!l.teacher.isNullOrBlank() && l.teacher == r.teacher) s += 1
        return s
    }

    /** 例如星期相同，或起止节次均相同。 */
    private const val MIN_SCORE = 4

    private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
}
