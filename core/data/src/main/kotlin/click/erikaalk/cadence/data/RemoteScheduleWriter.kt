package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.domain.CourseDiff
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.RemoteMerge
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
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

    /**
     * 读本地、比对、落库在同一个事务里。中途失败不会留下半张课表；两次同步赶在一起时排队执行，
     * 后一次比的是前一次落库之后的课表，不会拿着过期的结果去改已经删掉的课，也不会把同一门新课插两遍。
     *
     * 返回 [SyncOutcome.NoChanges] 或 [SyncOutcome.Applied]。
     */
    suspend fun commit(remote: NormalizedSchedule): SyncOutcome = db.withTransaction {
        val diff = DiffEngine.diff(repo.coursesWithSessions(), remote)
        if (!diff.hasChanges) return@withTransaction SyncOutcome.NoChanges

        diff.addedCourses.forEach { insertCourse(diff.sourceId, it) }

        // 只删这个来源的课；手动课程 sourceId 不同，天然不会被 diff 带上
        val removable = diff.removedCourses.filter { it.sourceId == diff.sourceId && !it.isManual }
        if (removable.isNotEmpty()) db.courses().deleteByIds(removable.map { it.id })

        SyncOutcome.Applied(diff, diff.changedCourses.flatMap { applyCourseChange(it) })
    }

    private suspend fun insertCourse(sourceId: String, remote: NormalizedCourse) {
        val id = UUID.randomUUID().toString()
        val now = Instant.now()
        val used = db.courses().getAll().map { it.colorIndex }.toSet()
        val course = Course(
            id = id,
            sourceId = sourceId,
            sourceCourseId = remote.sourceCourseId,
            officialName = remote.officialName,
            // 首次导入时分配颜色，之后同步永不再动它
            colorIndex = CoursePalette.assign(remote.stableKey(sourceId), used),
            createdAt = now,
            updatedAt = now,
        )
        db.courses().upsert(listOf(course.toEntity()))
        db.sessions().upsert(remote.sessions.map { newSession(id, it).toEntity() })
    }

    private suspend fun applyCourseChange(change: CourseDiff): List<OverrideConflict> {
        // 合并只走 RemoteMerge —— user-owned 字段的保护只有那一处实现，也只有那一处测试。
        if (change.nameChange != null) {
            db.courses().update(
                RemoteMerge.mergeCourse(change.local, change.remote, Instant.now()).toEntity(),
            )
        }

        if (change.removedSessions.isNotEmpty()) {
            db.sessions().deleteByIds(change.removedSessions.map { it.id })
        }
        if (change.addedSessions.isNotEmpty()) {
            db.sessions().upsert(change.addedSessions.map { newSession(change.local.id, it).toEntity() })
        }

        val conflicts = mutableListOf<OverrideConflict>()
        for (sc in change.changedSessions) {
            val override = db.overrides().bySession(sc.local.id)
            if (override != null) {
                // 远端改了用户覆盖过的同一个字段：保留覆盖，把冲突报出去让用户决定
                sc.changes.forEach { fc ->
                    val overridden = when (fc.field) {
                        "星期" -> override.dayOfWeek != null
                        "节次" -> override.startPeriod != null || override.endPeriod != null
                        "周次" -> override.weeksBits != null
                        "教室" -> override.location != null
                        "教师" -> override.teacher != null
                        else -> false
                    }
                    if (overridden) {
                        conflicts += OverrideConflict(change.local.shownName, fc.field, fc.to)
                    }
                }
            }
            // 远端原始值原地改，override 叠在它上面，两者互不吞噬。
            // upsert 是 REPLACE（先删后插），会把这节课的 override 级联删掉
            db.sessions().update(RemoteMerge.mergeSession(sc.local, sc.remote).toEntity())
        }
        return conflicts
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
