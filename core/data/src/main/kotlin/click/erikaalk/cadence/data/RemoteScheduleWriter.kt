package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.CourseDiff
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.RemoteMerge
import click.erikaalk.cadence.domain.ScheduleDiff
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession
import java.time.Instant
import java.util.UUID

/**
 * 把一次同步的 [ScheduleDiff] 写进库。整个过程在一个事务里，中途失败不会留下半张课表。
 *
 * 只写 remote-owned 字段，合并只走 [RemoteMerge]；user-owned（显示名、颜色、备注、隐藏、本地覆盖）一个都不碰。
 * 从 [SyncCoordinator] 拆出来，是为了不经网络和登录、拿真的 SQLite 测它。
 */
internal class RemoteScheduleWriter(private val db: CadenceDatabase) {

    /**
     * 落库，返回这次改到的上课安排上待用户拿主意的覆盖冲突，给同步结果报数用。
     * 冲突本身不另存，之后随时从课表推出来（[OverrideConflicts]）。
     */
    suspend fun apply(diff: ScheduleDiff): List<OverrideConflict> = db.withTransaction {
        diff.addedCourses.forEach { insertCourse(diff.sourceId, it) }

        // 只删这个来源的课；手动课程 sourceId 不同，天然不会被 diff 带上
        val removable = diff.removedCourses.filter { it.sourceId == diff.sourceId && !it.isManual }
        if (removable.isNotEmpty()) db.courses().deleteByIds(removable.map { it.id })

        diff.changedCourses.flatMap { applyCourseChange(it) }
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
        val course = if (change.nameChange != null) {
            RemoteMerge.mergeCourse(change.local, change.remote, Instant.now()).also { db.courses().update(it.toEntity()) }
        } else {
            change.local
        }

        if (change.removedSessions.isNotEmpty()) {
            db.sessions().deleteByIds(change.removedSessions.map { it.id })
        }
        if (change.addedSessions.isNotEmpty()) {
            db.sessions().upsert(change.addedSessions.map { newSession(change.local.id, it).toEntity() })
        }

        return change.changedSessions.flatMap { sc ->
            // 远端原始值照常更新，覆盖叠在它上面，两者互不吞噬。
            // 必须原地 update：upsert 是 REPLACE（先删后插），会把这节课的覆盖级联删掉
            val merged = RemoteMerge.mergeSession(sc.local, sc.remote)
            db.sessions().update(merged.toEntity())
            // 教务改了用户覆盖过的同一项：覆盖不动，冲突从覆盖里记下的教务值推出来，等用户自己定
            val override = db.overrides().bySession(merged.id)?.toModel() ?: return@flatMap emptyList()
            OverrideConflicts.pending(listOf(EffectiveSession(merged, course, override)))
        }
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
