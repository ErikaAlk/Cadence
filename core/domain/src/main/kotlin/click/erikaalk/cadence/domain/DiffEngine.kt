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
    /** 匹配上且完全没变的 session，同步时原样跳过。 */
    val unchangedSessions: List<Pair<CourseSession, NormalizedSession>>,
) {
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
 * 2. 课程按 officialName；session 按相似度打分贪心配对
 *
 * 打分而不是精确匹配，是因为调课本身就会改星期或节次——
 * 精确匹配会把「改了教室的同一节课」看成一删一增，通知就变成噪音了。
 */
object DiffEngine {

    fun diff(local: List<CourseWithSessions>, remote: NormalizedSchedule): ScheduleDiff {
        val sourceId = remote.sourceId
        val localOfSource = local.filter { it.course.sourceId == sourceId }

        val byRemoteId = localOfSource
            .filter { !it.course.sourceCourseId.isNullOrBlank() }
            .associateBy { it.course.sourceCourseId!! }
        val byName = localOfSource.groupBy { it.course.officialName.trim() }

        val usedLocal = mutableSetOf<String>()
        val added = mutableListOf<NormalizedCourse>()
        val changed = mutableListOf<CourseDiff>()
        var unchanged = 0

        for (rc in remote.courses) {
            val byId = rc.sourceCourseId?.takeIf { it.isNotBlank() }?.let { byRemoteId[it] }
            val match = byId
                ?: byName[rc.officialName.trim()]?.firstOrNull { it.course.id !in usedLocal }

            if (match == null) {
                added += rc
                continue
            }
            usedLocal += match.course.id
            val d = diffCourse(match, rc)
            if (d.hasChanges) changed += d else unchanged++
        }

        val removed = localOfSource
            .filter { it.course.id !in usedLocal }
            .map { it.course }

        return ScheduleDiff(sourceId, added, removed, changed, unchanged)
    }

    private fun diffCourse(local: CourseWithSessions, remote: NormalizedCourse): CourseDiff {
        val nameChange = if (local.course.officialName.trim() != remote.officialName.trim()) {
            FieldChange("课程名", local.course.officialName, remote.officialName)
        } else {
            null
        }

        val pairs = matchSessions(local.sessions, remote.sessions)
        val matchedLocal = pairs.map { it.first.id }.toSet()
        val matchedRemote = pairs.map { it.second }.toSet()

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
            addedSessions = remote.sessions.filter { it !in matchedRemote },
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
     * 先按远端 session ID 配对，剩下的按相似度贪心配。
     * 分数低于 [MIN_SCORE]（连星期都对不上）就不配，宁可报成一删一增。
     */
    private fun matchSessions(
        local: List<CourseSession>,
        remote: List<NormalizedSession>,
    ): List<Pair<CourseSession, NormalizedSession>> {
        val pairs = mutableListOf<Pair<CourseSession, NormalizedSession>>()
        val remainingLocal = local.toMutableList()
        val remainingRemote = remote.toMutableList()

        val remoteById = remote
            .filter { !it.sourceSessionId.isNullOrBlank() }
            .associateBy { it.sourceSessionId!! }
        for (l in local) {
            val id = l.sourceSessionId?.takeIf { it.isNotBlank() } ?: continue
            val r = remoteById[id] ?: continue
            if (!remainingRemote.remove(r)) continue
            pairs += l to r
            remainingLocal.remove(l)
        }

        // 稳定的贪心：所有候选按 (分数降序, 本地序, 远端序) 排一次，从头拿不冲突的。
        val candidates = mutableListOf<Candidate>()
        remainingLocal.forEachIndexed { li, l ->
            remainingRemote.forEachIndexed { ri, r ->
                val s = score(l, r)
                if (s >= MIN_SCORE) candidates += Candidate(s, li, ri, l, r)
            }
        }
        candidates.sortWith(
            compareByDescending<Candidate> { it.score }
                .thenBy { it.localIndex }
                .thenBy { it.remoteIndex },
        )
        val takenLocal = mutableSetOf<String>()
        val takenRemote = mutableSetOf<NormalizedSession>()
        for (c in candidates) {
            if (c.local.id in takenLocal) continue
            if (c.remote in takenRemote) continue
            takenLocal += c.local.id
            takenRemote += c.remote
            pairs += c.local to c.remote
        }
        return pairs
    }

    private data class Candidate(
        val score: Int,
        val localIndex: Int,
        val remoteIndex: Int,
        val local: CourseSession,
        val remote: NormalizedSession,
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

    /** 至少要星期相同（4 分），才认为是同一节课被改了。 */
    private const val MIN_SCORE = 4

    private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
}
