package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.ScheduleDiff
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.ProviderResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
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

sealed interface ScheduleProgress {
    data object Waiting : ScheduleProgress
    data object Authenticating : ScheduleProgress
    data object Reading : ScheduleProgress
    data class Page(val number: Int) : ScheduleProgress
    data class Weeks(val completed: Int, val total: Int) : ScheduleProgress
    data object Updating : ScheduleProgress
    data object Refreshing : ScheduleProgress
}

internal class ScheduleRetryWindow {
    private data class Limit(val revision: Long, val until: Long)
    private val limits = java.util.concurrent.ConcurrentHashMap<String, Limit>()

    fun record(source: String, revision: Long, result: SyncOutcome?, now: Long) {
        when (result) {
            is SyncOutcome.Failed -> recordFailure(source, revision, result.error, now)
            is SyncOutcome.Applied, SyncOutcome.NoChanges -> limits.remove(source)
            else -> Unit
        }
    }

    fun recordFailure(source: String, revision: Long, error: ProviderError, now: Long) {
        val seconds = (error as? ProviderError.Server)?.retryAfterSeconds ?: return
        if (seconds <= 0) return
        val until = now + seconds * 1_000L
        limits.compute(source) { _, previous ->
            if (previous?.revision == revision && previous.until >= until) previous
            else Limit(revision, until)
        }
    }

    fun waiting(source: String, revision: Long, now: Long): Boolean {
        val limit = limits[source] ?: return false
        return limit.revision == revision && now < limit.until
    }
}

internal class ScheduleRequests(private val scope: CoroutineScope) {
    private data class Key(val source: String, val revision: Long, val restoreRevision: Long)
    private class Request(val task: Deferred<SyncOutcome?>) {
        val committed = CompletableDeferred<Unit>()
    }
    private val tasks = mutableMapOf<Key, Request>()
    private val visible = mutableMapOf<String, Key>()
    private val sources = MutableStateFlow<Map<String, ScheduleProgress>>(emptyMap())
    val running = sources.asStateFlow()

    fun onOpen(restoreRevision: Long): ((String, Long) -> Deferred<SyncOutcome?>?)? {
        // 等到前台任务出队时，当前请求可能已经结束并从 tasks 移除。
        val active = synchronized(tasks) {
            if (tasks.isEmpty()) return null
            tasks.filter { (key, request) -> key.restoreRevision == restoreRevision && !request.task.isCompleted }
        }
        if (active.isEmpty()) return null
        return { source, revision -> active[Key(source, revision, restoreRevision)]?.task }
    }

    suspend fun forForegroundSharing(repo: ScheduleRepository, openedAt: Long, revision: (String) -> Long): Schedule? {
        val restored = repo.restoreSignal(openedAt) ?: return null
        if (!awaitCurrent(openedAt, restored, revision)) return null
        // 读事务也可能排在恢复事务之后，返回前再次核对。
        return repo.currentSchedule().takeUnless { restored.isCompleted }
    }

    suspend fun awaitCurrent(openedAt: Long, restored: Deferred<Unit>, revision: (String) -> Long): Boolean {
        for (request in currentTasks(openedAt, revision)) {
            select<Unit> {
                restored.onAwait { }
                request.committed.onAwait { }
                request.task.onAwait { }
            }
            if (restored.isCompleted) return false
        }
        return !restored.isCompleted
    }

    private fun currentTasks(restoreRevision: Long, revision: (String) -> Long) =
        synchronized(tasks) {
            tasks.filterKeys { it.restoreRevision == restoreRevision && it.revision == revision(it.source) }.values
        }

    fun progress(source: String, revision: Long, restoreRevision: Long, value: ScheduleProgress) {
        val key = Key(source, revision, restoreRevision)
        val committed = synchronized(tasks) {
            if (visible[source] != key) return
            sources.value = sources.value + (source to value)
            // 进入刷新阶段时数据库已经提交。导出可读取快照，其他同步仍复用完整任务。
            if (value == ScheduleProgress.Refreshing) tasks[key]?.committed else null
        }
        committed?.complete(Unit)
    }

    fun start(source: String, revision: Long, restoreRevision: Long, read: suspend () -> SyncOutcome?): Deferred<SyncOutcome?> {
        val key = Key(source, revision, restoreRevision)
        val task = synchronized(tasks) {
            val current = visible[source]
            if (current != null) {
                if (restoreRevision < current.restoreRevision) return CompletableDeferred(SyncOutcome.ScheduleRestored)
                if (restoreRevision == current.restoreRevision && revision < current.revision) {
                    return CompletableDeferred(SyncOutcome.SessionChanged)
                }
            }
            tasks[key]?.task?.takeUnless { it.isCompleted }?.let { return it }
            val next = scope.async(start = CoroutineStart.LAZY) { read() }
            tasks[key] = Request(next)
            visible[source] = key
            sources.value = sources.value + (source to ScheduleProgress.Waiting)
            next.invokeOnCompletion {
                synchronized(tasks) {
                    if (tasks[key]?.task === next) {
                        tasks.remove(key)
                        if (visible[source] == key) {
                            visible.remove(source)
                            sources.value = sources.value - source
                        }
                    }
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
    db: CadenceDatabase,
    private val repo: ScheduleRepository,
    private val registry: ProviderRegistry,
    authStore: AuthStore,
    private val postCommit: SchedulePostCommit,
    scope: CoroutineScope,
    private val accounts: SchoolAccounts = SchoolAccounts(registry, authStore, repo),
) {

    private val writer = RemoteScheduleWriter(db, repo)

    private val requests = ScheduleRequests(scope)
    private val retryWindow = accounts.retryWindow
    val running = requests.running
    val awaitingSchedule get() = running.value.values.any { it != ScheduleProgress.Refreshing }

    private fun request(sourceId: String, revision: Long, restoreRevision: Long, automatic: Boolean) =
        requests.start(sourceId, revision, restoreRevision) {
            accounts.syncWhileCurrent(sourceId, revision, restoreRevision) {
                if (automatic && retryWindow.waiting(sourceId, revision, android.os.SystemClock.elapsedRealtime())) {
                    return@syncWhileCurrent null
                }
                syncLocked(sourceId, revision, restoreRevision, automatic).also { result ->
                    retryWindow.record(sourceId, revision, result, android.os.SystemClock.elapsedRealtime())
                }
            }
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

    /** 分享前等当前账号已发起的同步完成，关闭自动同步时也能等到手动更新。 */
    suspend fun scheduleForSharing(openedAt: Long): Schedule? =
        requests.forForegroundSharing(repo, openedAt, accounts::revision)

    suspend fun uploadTo(
        couple: CoupleRepository,
        openedAt: Long = repo.restoreRevision,
        connection: Long = couple.connectionRevision,
    ): String? =
        couple.push(repo.restoreSignal(openedAt), connection) {
            scheduleForSharing(openedAt)
        }

    fun foregroundRead(openedAt: Long): suspend (ScheduleSource) -> SyncOutcome {
        val active = requests.onOpen(openedAt)
        return { source ->
            val pending = active?.invoke(source.id, accounts.revision(source.id))
            // 上一轮若因节流跳过读取，仍按最新来源状态检查一次。
            pending?.await() ?: syncOnOpen(source, openedAt)
        }
    }

    suspend fun syncOnOpen(source: ScheduleSource, openedAt: Long = repo.restoreRevision): SyncOutcome {
        if (!source.shouldSyncOnOpen()) return SyncOutcome.NoChanges
        val revision = accounts.revision(source.id)
        if (retryWindow.waiting(source.id, revision, android.os.SystemClock.elapsedRealtime())) return SyncOutcome.NoChanges
        return request(source.id, revision, openedAt, automatic = true).await() ?: SyncOutcome.NoChanges
    }

    private fun ScheduleSource.shouldSyncOnOpen(): Boolean {
        if (sourceType != SourceType.SCHOOL || !enabled || !syncEnabled || authState != AuthState.CONNECTED) return false
        val last = lastSyncTime ?: return true
        // 系统时间被调回后，未来的同步记录不能让课表一直停止更新。
        val elapsed = Duration.between(last, Instant.now())
        return elapsed.isNegative || elapsed >= MIN_INTERVAL
    }

    private suspend fun syncLocked(sourceId: String, revision: Long, restoreRevision: Long, automatic: Boolean): SyncOutcome? {
        if (repo.restoreRevision != restoreRevision) return SyncOutcome.ScheduleRestored
        val source = repo.source(sourceId) ?: return SyncOutcome.NotConnected
        // 排队期间手动同步可能已经完成，用户也可能关闭了同步或退出账号。
        if (automatic && !source.shouldSyncOnOpen()) return null
        val provider = registry[source.providerId] ?: return SyncOutcome.NotConnected
        fun report(stage: ScheduleProgress) = requests.progress(sourceId, revision, restoreRevision, stage)
        report(ScheduleProgress.Authenticating)
        fun interrupted() = if (repo.restoreRevision != restoreRevision) SyncOutcome.ScheduleRestored else SyncOutcome.SessionChanged
        val authentication = accounts.access(sourceId, fresh = true, expectedRevision = revision)
        if (accounts.revision(sourceId) != revision || repo.restoreRevision != restoreRevision) return interrupted()
        if (authentication is ProviderResult.Failure) return when (authentication.error) {
            ProviderError.AuthExpired -> SyncOutcome.AuthExpired
            else -> SyncOutcome.Failed(authentication.error)
        }
        val access = (authentication as ProviderResult.Success).value

        // 服务端中途换会话时把新的存回去，否则下次同步还拿着作废的那个
        var refreshed: click.erikaalk.cadence.provider.ProviderSession? = null
        report(ScheduleProgress.Reading)
        val fetched = provider.fetchSchedule(access.session, onWeekProgress = { completed, total ->
            report(ScheduleProgress.Weeks(completed, total))
        }, onPageProgress = { report(ScheduleProgress.Page(it)) }) { refreshed = it }
        if (accounts.revision(sourceId) != revision || repo.restoreRevision != restoreRevision) return interrupted()
        if (fetched is ProviderResult.Success) report(ScheduleProgress.Updating)
        // 等待账号锁和核验会话时仍可取消。开始写入后必须完成提交与提醒刷新。
        val (outcome, weeksGrown) = accounts.withSourceLock(sourceId) {
            if (!accounts.canApplySchedule(sourceId, access) || repo.restoreRevision != restoreRevision) {
                return@withSourceLock RemoteScheduleWriter.SyncCommit(interrupted(), weeksGrown = false)
            }
            withContext(NonCancellable) {
                accounts.recordScheduleSession(sourceId, refreshed, fetched)
                if (fetched is ProviderResult.Failure) {
                    val failure = when (fetched.error) {
                        ProviderError.AuthExpired -> SyncOutcome.AuthExpired
                        else -> {
                            ProviderLog.w(TAG, "同步失败：" + fetched.error)
                            SyncOutcome.Failed(fetched.error)
                        }
                    }
                    return@withContext RemoteScheduleWriter.SyncCommit(failure, weeksGrown = false)
                }
                writer.commitSync(sourceId, (fetched as ProviderResult.Success).value, restoreRevision)
            }
        }
        return withContext(NonCancellable) {
            if (outcome is SyncOutcome.Applied || weeksGrown) {
                report(ScheduleProgress.Refreshing)
                postCommit.onScheduleChanged()
            }
            if (accounts.revision(sourceId) == revision && repo.restoreRevision == restoreRevision) outcome else interrupted()
        }
    }

    private companion object {
        val MIN_INTERVAL: Duration = Duration.ofHours(6)
        const val TAG = "SyncCoordinator"
    }
}
