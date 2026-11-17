package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.ScheduleDiff
import click.erikaalk.cadence.domain.SemesterFit
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.ProviderResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 同步之后必须统一走的后处理。少一步就会出现"调课了但还按老时间提醒"。
 * 实现在 :app（要碰 Widget 和 AlarmManager），这里只声明。
 */
interface SchedulePostCommit {
    suspend fun onScheduleChanged()
}

sealed interface SyncOutcome {
    data object NoChanges : SyncOutcome

    /**
     * [conflicts] 是这次改到的上课安排上、教务改了用户覆盖过的那一项：覆盖不动，等用户自己定。
     * 只拿来报数；冲突一直挂在课表上，随时从课表推出来（[OverrideConflicts]），不靠这一份。
     */
    data class Applied(val diff: ScheduleDiff, val conflicts: List<OverrideConflict>) : SyncOutcome

    /** 会话失效。**不要重试**，等用户重新登录。 */
    data object AuthExpired : SyncOutcome
    data object NotConnected : SyncOutcome
    data class Failed(val error: ProviderError) : SyncOutcome
}

/**
 * 教务同步。三条铁律：
 * 1. 绝不 delete all + insert all，走 [DiffEngine]。
 * 2. 只写 remote-owned 字段，user-owned（显示名/颜色/备注/隐藏/覆盖）一个都不碰（[RemoteScheduleWriter]）。
 * 3. 解析失败先保住本地课表，绝不清库。
 */
class SyncCoordinator(
    private val db: CadenceDatabase,
    private val repo: ScheduleRepository,
    private val registry: ProviderRegistry,
    private val authStore: AuthStore,
    private val postCommit: SchedulePostCommit,
    private val accounts: SchoolAccounts = SchoolAccounts(registry, authStore, repo),
) {

    private val writer = RemoteScheduleWriter(db, repo)

    suspend fun sync(sourceId: String): SyncOutcome = accounts.withSyncLock(sourceId) { syncLocked(sourceId) }

    private suspend fun syncLocked(sourceId: String): SyncOutcome {
        val source = repo.source(sourceId) ?: return SyncOutcome.NotConnected
        val provider = registry[source.providerId] ?: return SyncOutcome.NotConnected
        val authentication = accounts.access(sourceId, fresh = true)
        if (authentication is ProviderResult.Failure) return when (authentication.error) {
            ProviderError.AuthExpired -> SyncOutcome.AuthExpired
            else -> SyncOutcome.Failed(authentication.error)
        }
        val access = (authentication as ProviderResult.Success).value

        // 服务端中途换会话时把新的存回去，否则下次同步还拿着作废的那个
        var refreshed: click.erikaalk.cadence.provider.ProviderSession? = null
        val fetched = provider.fetchSchedule(access.session) { refreshed = it }
        return accounts.withSourceLock(sourceId) {
            if (!accounts.isCurrent(sourceId, access)) return@withSourceLock SyncOutcome.NotConnected
            refreshed?.let { authStore.save(sourceId, it) }
            if (fetched is ProviderResult.Failure) {
                return@withSourceLock when (fetched.error) {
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
            // 拉到课表之后的这一段不许被取消（不变量 10）：在设置里点了同步就离开，页面的协程会被取消，
            // 课表或总周数写进去了，提醒和小组件却还是旧的，下次同步没有变化也补不回来。
            withContext(NonCancellable) {
                db.sources().updateAuthState(sourceId, AuthState.CONNECTED.name)
                db.sources().updateLastSync(sourceId, System.currentTimeMillis())

                // 周次判断吃 totalWeeks：课表本身没变、但总周数不够时，照样得把周数顶上去，后处理也照样要走。
                val weeksGrown = growTotalWeeks(remote)
                val outcome = writer.commit(remote)
                if (outcome is SyncOutcome.Applied || weeksGrown) postCommit.onScheduleChanged()
                outcome
            }
        }
    }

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

    private companion object {
        const val TAG = "SyncCoordinator"
    }
}
