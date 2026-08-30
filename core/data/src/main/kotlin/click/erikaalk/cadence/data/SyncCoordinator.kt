package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.domain.CourseDiff
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.RemoteMerge
import click.erikaalk.cadence.domain.ScheduleDiff
import click.erikaalk.cadence.domain.SemesterFit
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.ProviderResult
import java.time.Instant
import java.util.UUID

/**
 * 同步之后必须统一走的后处理。少一步就会出现"调课了但还按老时间提醒"。
 * 实现在 :app（要碰 Widget 和 AlarmManager），这里只声明。
 */
interface SchedulePostCommit {
    suspend fun onScheduleChanged()
}

sealed interface SyncOutcome {
    data object NoChanges : SyncOutcome
    data class Applied(val diff: ScheduleDiff, val conflicts: List<OverrideConflict>) : SyncOutcome

    /** 会话失效。**不要重试**，等用户重新登录。 */
    data object AuthExpired : SyncOutcome
    data object NotConnected : SyncOutcome
    data class Failed(val error: ProviderError) : SyncOutcome
}

/**
 * 远端改了某个字段，而用户在本地恰好覆盖过同一个字段。
 * 不静默制造错误，也不粗暴丢弃用户的覆盖——报给用户自己定。
 */
data class OverrideConflict(
    val courseName: String,
    val field: String,
    val remoteValue: String,
)

/**
 * 教务同步。三条铁律：
 * 1. 绝不 delete all + insert all，走 [DiffEngine]。
 * 2. 只写 remote-owned 字段，user-owned（显示名/颜色/备注/隐藏/覆盖）一个都不碰。
 * 3. 解析失败先保住本地课表，绝不清库。
 */
class SyncCoordinator(
    private val db: CadenceDatabase,
    private val repo: ScheduleRepository,
    private val registry: ProviderRegistry,
    private val authStore: AuthStore,
    private val postCommit: SchedulePostCommit,
) {

    suspend fun sync(sourceId: String): SyncOutcome {
        val source = repo.source(sourceId) ?: return SyncOutcome.NotConnected
        val provider = registry[source.providerId] ?: return SyncOutcome.NotConnected
        val session = authStore.load(sourceId) ?: return SyncOutcome.NotConnected

        // 服务端中途换会话时把新的存回去，否则下次同步还拿着作废的那个
        val fetched = provider.fetchSchedule(session) { authStore.save(sourceId, it) }
        if (fetched is ProviderResult.Failure) {
            return when (fetched.error) {
                is ProviderError.AuthExpired -> {
                    // 标记失效并停掉自动同步，避免一天内反复失败、反复弹通知
                    db.sources().updateAuthState(sourceId, AuthState.AUTH_EXPIRED.name)
                    SyncOutcome.AuthExpired
                }

                else -> {
                    ProviderLog.w(TAG, "同步失败：" + fetched.error)
                    SyncOutcome.Failed(fetched.error)
                }
            }
        }

        val remote = (fetched as ProviderResult.Success).value
        val local = repo.coursesWithSessions()
        val diff = DiffEngine.diff(local, remote)

        db.sources().updateAuthState(sourceId, AuthState.CONNECTED.name)
        db.sources().updateLastSync(sourceId, System.currentTimeMillis())

        // 周次判断吃 totalWeeks，所以这一步要在"没有变化"之前做：
        // 课表本身没变、但总周数不够时，照样得把周数顶上去。
        val weeksGrown = growTotalWeeks(remote)
        if (!diff.hasChanges) {
            if (weeksGrown) postCommit.onScheduleChanged()
            return SyncOutcome.NoChanges
        }

        val conflicts = apply(diff)
        postCommit.onScheduleChanged()
        return SyncOutcome.Applied(diff, conflicts)
    }

    /**
     * 落库。整个过程在一个事务里，中途失败不会留下半张课表。
     */
    /**
     * 课表里出现的最大周次超过学期总周数时，把总周数顶上去。**只扩不缩。**
     *
     * 不做的话那几周的课**存在但看不到**：真实课表有排到第 19 周的课，
     * 而首次启动默认 16 周，界面就只能翻到第 16 周（实测）。
     * 开学日期不动——那个猜错了得用户自己改，这里没有判断依据。
     */
    private suspend fun growTotalWeeks(remote: NormalizedSchedule): Boolean {
        val maxWeek = SemesterFit.lastWeekOf(remote) ?: return false
        val semester = repo.activeSemester() ?: return false
        if (maxWeek <= semester.totalWeeks) return false
        repo.setActiveSemester(semester.copy(totalWeeks = maxWeek))
        ProviderLog.d(TAG, "总周数 " + semester.totalWeeks + " → " + maxWeek + "（课表排到那一周）")
        return true
    }

    private suspend fun apply(diff: ScheduleDiff): List<OverrideConflict> {
        val conflicts = mutableListOf<OverrideConflict>()
        db.withTransaction {
            diff.addedCourses.forEach { insertCourse(diff.sourceId, it) }

            // 只删这个来源的课；手动课程 sourceId 不同，天然不会被 diff 带上
            val removable = diff.removedCourses.filter { it.sourceId == diff.sourceId && !it.isManual }
            if (removable.isNotEmpty()) db.courses().deleteByIds(removable.map { it.id })

            diff.changedCourses.forEach { conflicts += applyCourseChange(it) }
        }
        return conflicts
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
            // 远端原始值照常更新——override 叠在它上面，两者互不吞噬
            db.sessions().upsert(listOf(RemoteMerge.mergeSession(sc.local, sc.remote).toEntity()))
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

    private companion object {
        const val TAG = "SyncCoordinator"
    }
}
