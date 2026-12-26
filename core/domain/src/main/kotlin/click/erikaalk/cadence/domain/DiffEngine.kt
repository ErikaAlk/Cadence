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
 * 2. 课程按 officialName；排课按整组相似度总分最大配对
 *
 * 打分而不是精确匹配，是因为调课本身就会改星期或节次——
 * 精确匹配会把「改了教室的同一节课」看成一删一增，通知就变成噪音了。
 */
object DiffEngine {

    fun diff(local: List<CourseWithSessions>, remote: NormalizedSchedule): ScheduleDiff {
        val sourceId = remote.sourceId
        val localOfSource = local.filter { it.course.sourceId == sourceId }

        val byRemoteId = HashMap<String, ArrayDeque<CourseWithSessions>>()
        for (item in localOfSource) {
            val id = item.course.sourceCourseId?.takeIf(String::isNotBlank) ?: continue
            byRemoteId.getOrPut(id) { ArrayDeque(1) }.addLast(item)
        }
        // 先为整张课表保留编号匹配的课程。新出现的同名课程可能排在原课之前。
        val usedLocal = mutableSetOf<String>()
        val idMatches = remote.courses.map { rc ->
            val id = rc.sourceCourseId?.takeIf { it.isNotBlank() } ?: return@map null
            byRemoteId[id]?.removeFirstOrNull()?.also { usedLocal += it.course.id }
        }
        val byName = HashMap<String, ArrayDeque<CourseWithSessions>>()
        for (item in localOfSource) {
            if (item.course.id in usedLocal) continue
            byName.getOrPut(item.course.officialName.trim()) { ArrayDeque(1) }.addLast(item)
        }
        val added = mutableListOf<NormalizedCourse>()
        val changed = mutableListOf<CourseDiff>()
        val identityUpdates = mutableListOf<CourseDiff>()
        var unchanged = 0

        for ((index, rc) in remote.courses.withIndex()) {
            val match = idMatches[index]
                ?: byName[rc.officialName.trim()]?.removeFirstOrNull()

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

    private data class SessionKey(
        val day: DayOfWeek,
        val start: Int,
        val end: Int,
        val weeks: WeekSet,
        val teacher: String,
        val location: String,
    )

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

        // 相同的编号或排课可以出现多次，按原顺序逐一取出，保留每条本地记录的归属。
        fun <K : Any> matchBy(localKey: (CourseSession) -> K?, remoteKey: (NormalizedSession) -> K?) {
            if (pairs.size == local.size || pairs.size == remote.size) return
            val available = HashMap<K, ArrayDeque<Int>>()
            for ((ri, r) in remote.withIndex()) {
                if (takenRemote[ri]) continue
                val key = remoteKey(r) ?: continue
                available.getOrPut(key) { ArrayDeque(1) }.addLast(ri)
            }
            if (available.isEmpty()) return
            for ((li, l) in local.withIndex()) {
                if (takenLocal[li]) continue
                val key = localKey(l) ?: continue
                val ri = available[key]?.removeFirstOrNull() ?: continue
                pairs += l to remote[ri]
                takenLocal[li] = true
                takenRemote[ri] = true
            }
        }

        matchBy(
            { it.sourceSessionId?.takeIf(String::isNotBlank) },
            { it.sourceSessionId?.takeIf(String::isNotBlank) },
        )
        matchBy(
            { SessionKey(it.dayOfWeek, it.startPeriod, it.endPeriod, it.weeks, it.teacher.orEmpty().trim(), it.location.orEmpty().trim()) },
            { SessionKey(it.dayOfWeek, it.startPeriod, it.endPeriod, it.weeks, it.teacher.orEmpty().trim(), it.location.orEmpty().trim()) },
        )
        if (pairs.size == remote.size) return SessionMatches(pairs, emptyList())
        if (pairs.size == local.size) {
            return SessionMatches(pairs, remote.filterIndexed { index, _ -> !takenRemote[index] })
        }

        val left = local.indices.filterNot { takenLocal[it] }
        val right = remote.indices.filterNot { takenRemote[it] }
        // 较少的一侧作行，避免单次排课与大量安排比较时补成方阵。
        val transpose = left.size > right.size
        val rows = if (transpose) right else left
        val columns = if (transpose) left else right
        val weights = Array(rows.size) { i ->
            IntArray(columns.size) { j ->
                val l = local[if (transpose) columns[j] else rows[i]]
                val r = remote[if (transpose) rows[i] else columns[j]]
                score(l, r).takeIf { it >= MIN_SCORE } ?: 0
            }
        }
        for ((j, i) in maximumWeightAssignment(weights).withIndex()) {
            if (i < 0 || weights[i][j] == 0) continue
            val li = if (transpose) columns[j] else rows[i]
            val ri = if (transpose) rows[i] else columns[j]
            pairs += local[li] to remote[ri]
            takenRemote[ri] = true
        }
        return SessionMatches(pairs, remote.filterIndexed { index, _ -> !takenRemote[index] })
    }

    /** 矩形匈牙利算法。用负分作代价，零分表示不配对。内部第 0 列是每次搜索的起点。 */
    private fun maximumWeightAssignment(weights: Array<IntArray>): IntArray {
        if (weights.isEmpty()) return IntArray(0)
        val width = weights.first().size
        val rowPotential = IntArray(weights.size + 1)
        val colPotential = IntArray(width + 1)
        val owner = IntArray(width + 1)
        val previous = IntArray(width + 1)
        for (row in 1..weights.size) {
            owner[0] = row
            var column = 0
            val used = BooleanArray(width + 1)
            val distance = IntArray(width + 1) { Int.MAX_VALUE }
            do {
                used[column] = true
                val current = owner[column]
                var delta = Int.MAX_VALUE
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
