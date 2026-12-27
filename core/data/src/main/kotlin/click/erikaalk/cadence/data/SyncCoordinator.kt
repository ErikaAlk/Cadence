package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.ScheduleDiff
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.ProviderResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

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
    data object SessionChanged : SyncOutcome
    data object ScheduleRestored : SyncOutcome
    data class Failed(val error: ProviderError) : SyncOutcome
}

data class ScheduleProgress(val completed: Int, val total: Int)

internal class ScheduleRequests(private val scope: CoroutineScope) {
    private data class Key(val source: String, val revision: Long, val restoreRevision: Long)
    private val tasks = mutableMapOf<Key, Deferred<SyncOutcome?>>()
    private val sources = MutableStateFlow<Map<String, ScheduleProgress?>>(emptyMap())
    val running = sources.asStateFlow()

    fun progress(source: String, revision: Long, restoreRevision: Long, value: ScheduleProgress) {
        synchronized(tasks) {
            val current = tasks.keys.lastOrNull { it.source == source }
            if (current == Key(source, revision, restoreRevision)) {
                sources.value = sources.value + (source to value)
            }
        }
    }

    fun start(source: String, revision: Long, restoreRevision: Long, read: suspend () -> SyncOutcome?): Deferred<SyncOutcome?> {
        val key = Key(source, revision, restoreRevision)
        val task = synchronized(tasks) {
            tasks[key]?.takeUnless { it.isCompleted }?.let { return it }
            val next = scope.async(start = CoroutineStart.LAZY) { read() }
            tasks[key] = next
            sources.value = sources.value + (source to null)
            next.invokeOnCompletion {
                synchronized(tasks) {
                    if (tasks[key] === next) tasks.remove(key)
                    if (tasks.keys.none { it.source == source }) sources.value = sources.value - source
                }
            }
            next
        }
        task.start()
        return task
    }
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
    scope: CoroutineScope,
    private val accounts: SchoolAccounts = SchoolAccounts(registry, authStore, repo),
) {

    private val writer = RemoteScheduleWriter(db, repo)

    private val requests = ScheduleRequests(scope)
    val running = requests.running

    private fun request(sourceId: String, revision: Long, restoreRevision: Long, automatic: Boolean) =
        requests.start(sourceId, revision, restoreRevision) {
            accounts.withSyncLock(sourceId) { syncLocked(sourceId, revision, restoreRevision, automatic) }
        }

    suspend fun sync(sourceId: String): SyncOutcome {
        val revision = accounts.revision(sourceId)
        val restoreRevision = repo.restoreRevision
        // 共享的自动请求可能在排队后发现未到同步时间，手动操作仍应执行。
        while (true) {
            request(sourceId, revision, restoreRevision, automatic = false).await()?.let { return it }
        }
    }

    val restoreRevision get() = repo.restoreRevision

    suspend fun syncOnOpen(source: ScheduleSource, openedAt: Long = repo.restoreRevision): SyncOutcome {
        if (!source.shouldSyncOnOpen()) return SyncOutcome.NoChanges
        return request(source.id, accounts.revision(source.id), openedAt, automatic = true).await() ?: SyncOutcome.NoChanges
    }

    private fun ScheduleSource.shouldSyncOnOpen(): Boolean {
        if (sourceType != SourceType.SCHOOL || !enabled || !syncEnabled || authState != AuthState.CONNECTED) return false
        val last = lastSyncTime ?: return true
        return Duration.between(last, Instant.now()) >= MIN_INTERVAL
    }

    private suspend fun syncLocked(sourceId: String, revision: Long, restoreRevision: Long, automatic: Boolean): SyncOutcome? {
        if (repo.restoreRevision != restoreRevision) return SyncOutcome.ScheduleRestored
        val source = repo.source(sourceId) ?: return SyncOutcome.NotConnected
        // 排队期间手动同步可能已经完成，用户也可能关闭了同步或退出账号。
        if (automatic && !source.shouldSyncOnOpen()) return null
        val provider = registry[source.providerId] ?: return SyncOutcome.NotConnected
        val authentication = accounts.access(sourceId, fresh = true, expectedRevision = revision)
        if (accounts.revision(sourceId) != revision) return SyncOutcome.SessionChanged
        if (authentication is ProviderResult.Failure) return when (authentication.error) {
            ProviderError.AuthExpired -> SyncOutcome.AuthExpired
            else -> SyncOutcome.Failed(authentication.error)
        }
        val access = (authentication as ProviderResult.Success).value

        // 服务端中途换会话时把新的存回去，否则下次同步还拿着作废的那个
        var refreshed: click.erikaalk.cadence.provider.ProviderSession? = null
        val fetched = accounts.readSchedule(sourceId, revision) {
            provider.fetchSchedule(access.session, onWeekProgress = { completed, total ->
                requests.progress(sourceId, revision, restoreRevision, ScheduleProgress(completed, total))
            }) { refreshed = it }
        } ?: return SyncOutcome.SessionChanged
        return accounts.withSourceLock(sourceId) {
            if (!accounts.canApplySchedule(sourceId, access)) return@withSourceLock SyncOutcome.SessionChanged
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
                val (outcome, weeksGrown) = writer.commitSync(sourceId, remote, restoreRevision)
                if (outcome is SyncOutcome.Applied || weeksGrown) postCommit.onScheduleChanged()
                outcome
            }
        }
    }

    private companion object {
        val MIN_INTERVAL: Duration = Duration.ofHours(6)
        const val TAG = "SyncCoordinator"
    }
}
