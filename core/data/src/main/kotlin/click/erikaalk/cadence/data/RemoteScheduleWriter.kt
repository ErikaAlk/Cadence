package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.CourseEntity
import click.erikaalk.cadence.data.db.OverrideEntity
import click.erikaalk.cadence.data.db.SessionEntity
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.CourseDiff
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.RemoteMerge
import click.erikaalk.cadence.domain.SemesterFit
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import java.time.Instant
import java.util.UUID

/**
 * 同步的落库那一步：拿库里现有的课表和这次拉到的比一遍（[DiffEngine]），把差别写进库。
 * 拉课表、认证、后处理在 [SyncCoordinator]，这里只碰数据库，所以能直接在真的 SQLite 上测。
 */
class RemoteScheduleWriter(private val db: CadenceDatabase, private val repo: ScheduleRepository) {

    internal data class SyncCommit(val outcome: SyncOutcome, val weeksGrown: Boolean)

    /** 来源状态、学期和课表一起提交，保证失败的同步不会推迟下一次自动同步。 */
    internal suspend fun commitSync(
        sourceId: String,
        remote: NormalizedSchedule,
        restoreRevision: Long = repo.restoreRevision,
    ): SyncCommit = db.withTransaction {
        require(remote.sourceId == sourceId) { "返回的课表来源与同步来源不一致" }
        if (restoreRevision != repo.restoreRevision) {
            return@withTransaction SyncCommit(SyncOutcome.ScheduleRestored, weeksGrown = false)
        }
        db.sources().recordSuccessfulSync(sourceId, AuthState.CONNECTED.name, System.currentTimeMillis())
        val weeksGrown = growTotalWeeks(remote)
        SyncCommit(commitInTransaction(remote), weeksGrown)
    }

    /** 即使课表没变，也要让学期覆盖最后一周。保留用户设置的开学日期。 */
    private suspend fun growTotalWeeks(remote: NormalizedSchedule): Boolean {
        val maxWeek = SemesterFit.lastWeekOf(remote) ?: return false
        return repo.growTotalWeeks(maxWeek)
    }

    /**
     * 读本地、比对、落库在同一个事务里。中途失败不会留下半张课表；两次同步赶在一起时排队执行，
     * 后一次比的是前一次落库之后的课表，不会拿着过期的结果去改已经删掉的课，也不会把同一门新课插两遍。
     *
     * 返回 [SyncOutcome.NoChanges] 或 [SyncOutcome.Applied]。
     */
    suspend fun commit(remote: NormalizedSchedule): SyncOutcome = db.withTransaction {
        commitInTransaction(remote)
    }

    private suspend fun commitInTransaction(remote: NormalizedSchedule): SyncOutcome {
        require(remote.sourceId != Course.SOURCE_MANUAL) { "手动课程不能通过教务同步修改" }
        val local = repo.coursesWithSessionsInTransaction(remote.sourceId)
        suspend fun sourceOverrides() = db.overrides().bySource(remote.sourceId).associateBy { it.sessionId }
        var edits: Map<String, OverrideEntity>? = null
        val diff = DiffEngine.diffWithOverrides(local, remote) {
            sourceOverrides().also { edits = it }.keys
        }
        if (!diff.hasChanges) {
            if (diff.identityUpdates.isNotEmpty()) applyCourseChanges(diff.identityUpdates, emptyMap())
            return SyncOutcome.NoChanges
        }

        if (diff.addedCourses.isNotEmpty()) {
            val used = db.courses().usedColorIndices().toMutableSet()
            val courses = ArrayList<CourseEntity>(diff.addedCourses.size)
            val sessions = mutableListOf<SessionEntity>()
            for (remoteCourse in diff.addedCourses) {
                val course = newCourse(diff.sourceId, remoteCourse, used)
                used += course.colorIndex
                courses += course.toEntity()
                remoteCourse.sessions.mapTo(sessions) { newSession(course.id, it).toEntity() }
            }
            db.courses().insert(courses)
            if (sessions.isNotEmpty()) db.sessions().insert(sessions)
        }

        // 只删这个来源的课；手动课程 sourceId 不同，天然不会被 diff 带上
        val removable = diff.removedCourses.filter { it.sourceId == diff.sourceId && !it.isManual }
        for (batch in removable.chunked(ID_BATCH_SIZE)) db.courses().deleteByIds(batch.map { it.id })

        val overrides = edits ?: run {
            // 本地编号已由当前来源的课表确定。小范围调课只按主键读取相关修改。
            val ids = diff.changedCourses.asSequence().flatMap { it.changedSessions.asSequence() }
                .map { it.local.id }.take(ID_BATCH_SIZE + 1).toList()
            when {
                ids.isEmpty() -> emptyMap()
                ids.size > ID_BATCH_SIZE -> sourceOverrides()
                else -> db.overrides().bySessions(ids).associateBy { it.sessionId }
            }
        }
        // 同步报告只计实际调课，补录的编号与调课共用一次批量写入。
        val updates = when {
            diff.identityUpdates.isEmpty() -> diff.changedCourses
            diff.changedCourses.isEmpty() -> diff.identityUpdates
            else -> diff.identityUpdates + diff.changedCourses
        }
        return SyncOutcome.Applied(diff, applyCourseChanges(updates, overrides))
    }

    private fun newCourse(sourceId: String, remote: NormalizedCourse, used: Set<Int>): Course {
        val now = Instant.now()
        return Course(
            id = UUID.randomUUID().toString(),
            sourceId = sourceId,
            sourceCourseId = remote.sourceCourseId,
            officialName = remote.officialName,
            // 首次导入时分配颜色，之后同步永不再动它
            colorIndex = CoursePalette.assign(remote.stableKey(sourceId), used),
            createdAt = now,
            updatedAt = now,
        )
    }

    /** 同一排课原样拆段时，新增段沿用整段的个人修改。起止节次只属于原记录。 */
    private fun splitChildren(old: CourseSession, retained: CourseSession, added: List<CourseSession>): List<CourseSession> {
        if (added.isEmpty()) return emptyList()
        val teacher = old.teacher.orEmpty().trim()
        val location = old.location.orEmpty().trim()
        val byWeeks = retained.weeks != old.weeks
        fun matches(part: CourseSession) =
            part.dayOfWeek == old.dayOfWeek && part.teacher.orEmpty().trim() == teacher &&
                part.location.orEmpty().trim() == location && if (byWeeks) {
                    part.startPeriod == old.startPeriod && part.endPeriod == old.endPeriod &&
                        part.weeks.isNotEmpty && (part.weeks - old.weeks).isEmpty
                } else {
                    part.startPeriod >= old.startPeriod && part.endPeriod <= old.endPeriod && part.weeks == old.weeks
                }
        if (!matches(retained)) return emptyList()
        val children = added.filter(::matches)
        if (children.isEmpty()) return emptyList()
        val parts = children.toMutableList().apply { add(retained) }
        val ids = parts.mapNotNull { it.sourceSessionId?.takeIf(String::isNotBlank) }.distinct()
        if (ids.size > 1) return emptyList()
        if (byWeeks) {
            var remaining = old.weeks
            for (part in parts) {
                if ((part.weeks - remaining).isNotEmpty) return emptyList()
                remaining -= part.weeks
            }
            return if (remaining.isEmpty) children else emptyList()
        }
        parts.sortBy { it.startPeriod }
        if (parts.first().startPeriod != old.startPeriod || parts.last().endPeriod != old.endPeriod ||
            parts.zipWithNext().any { (a, b) -> a.endPeriod + 1 != b.startPeriod }
        ) return emptyList()
        return children
    }

    /** 按表批量原地更新，保留个人修改，冲突按课表页的顺序展示。 */
    private suspend fun applyCourseChanges(
        changes: List<CourseDiff>,
        overrides: Map<String, OverrideEntity>,
    ): List<OverrideConflict> {
        if (changes.isEmpty()) return emptyList()
        val courses = mutableListOf<CourseEntity>()
        val added = mutableListOf<SessionEntity>()
        val updated = mutableListOf<SessionEntity>()
        val removedIds = mutableListOf<String>()
        val edited = mutableListOf<EffectiveSession>()
        val inherited = mutableListOf<EffectiveSession>()
        val now = Instant.now()
        for (change in changes) {
            val course = if (change.nameChange != null || change.courseIdChanged) {
                RemoteMerge.mergeCourse(change.local, change.remote, now).also { courses += it.toEntity() }
            } else change.local
            change.removedSessions.mapTo(removedIds) { it.id }
            val newSessions = change.addedSessions.map { newSession(course.id, it) }
            newSessions.mapTo(added) { it.toEntity() }
            change.sessionIdsChanged.mapTo(updated) { (local, remote) -> RemoteMerge.mergeSession(local, remote).toEntity() }
            for (sc in change.changedSessions) {
                val merged = RemoteMerge.mergeSession(sc.local, sc.remote)
                updated += merged.toEntity()
                val override = overrides[merged.id]?.toModel() ?: continue
                edited += EffectiveSession(merged, course, override)
                // 已自定义周次时，拆周后的个人范围由用户在原记录上确认。
                if (override.weeks != null && sc.local.weeks != merged.weeks) continue
                for (part in splitChildren(sc.local, merged, newSessions)) {
                    val copy = override.copy(
                        sessionId = part.id, startPeriod = null, endPeriod = null,
                        seen = override.seen.copy(startPeriod = null, endPeriod = null),
                    )
                    if (!copy.isEmpty) inherited += EffectiveSession(part, course, copy)
                }
            }
        }
        for (batch in removedIds.chunked(ID_BATCH_SIZE)) db.sessions().deleteByIds(batch)
        if (courses.isNotEmpty()) db.courses().updateAll(courses)
        if (added.isNotEmpty()) db.sessions().insert(added)
        if (updated.isNotEmpty()) db.sessions().updateAll(updated)
        if (inherited.isNotEmpty()) {
            // 只有唯一来源的新增分段能继承个人修改，原先确认的教务值随修改一起写入。
            val unique = inherited.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }
            if (unique.isNotEmpty()) {
                db.overrides().insertInherited(unique.map { checkNotNull(it.override).toEntity() })
                edited += unique
            }
        }
        return OverrideConflicts.pending(edited)
    }

    private companion object {
        // 每个编号都会占用一个 SQLite 绑定参数。
        const val ID_BATCH_SIZE = 500
    }

    private fun newSession(courseId: String, remote: NormalizedSession) = CourseSession(
        id = UUID.randomUUID().toString(),
        courseId = courseId,
        sourceSessionId = remote.sourceSessionId,
        dayOfWeek = remote.dayOfWeek,
        startPeriod = remote.startPeriod,
        endPeriod = remote.endPeriod,
        weeks = remote.weeks,
        teacher = remote.teacher,
        location = remote.location,
        note = remote.note,
    )
}
