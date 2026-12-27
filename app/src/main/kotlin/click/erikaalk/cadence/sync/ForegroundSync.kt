package click.erikaalk.cadence.sync

import android.content.Context
import androidx.work.WorkManager
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderLog
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart

/** 保留正在执行的一轮和最新请求，避免遗漏登录返回时的同步。 */
internal class ForegroundRequests {
    private var pending: (suspend () -> Unit)? = null
    private var queued: Job? = null
    private val mutex = Mutex()

    fun submit(scope: CoroutineScope, restoreRevision: Long, sync: suspend (Long) -> Unit) {
        synchronized(this) {
            pending = { sync(restoreRevision) }
            if (queued?.isActive == true) return
            val task = scope.launch(start = CoroutineStart.LAZY) {
                mutex.withLock {
                    val next = synchronized(this@ForegroundRequests) {
                        queued = null
                        checkNotNull(pending).also { pending = null }
                    }
                    next()
                }
            }
            queued = task
            task.start()
        }
    }
}

internal class ForegroundTasks {
    private val requests = ForegroundRequests()
    private val registrations = ForegroundRequests()
    private val transfers = ForegroundRequests()

    fun registerOnly(scope: CoroutineScope, revision: Long, register: suspend () -> Unit) {
        registrations.submit(scope, revision) { register() }
    }

    fun submit(
        scope: CoroutineScope,
        revision: Long,
        register: suspend () -> Unit,
        couple: suspend () -> Unit,
        sync: suspend (Long) -> Unit,
    ) {
        requests.submit(scope, revision) {
            sync(it)
            // 每轮先完成教务读取，再按顺序上传。上传无需占用下一轮教务同步。
            transfers.submit(scope, it) { couple() }
        }
        registerOnly(scope, revision, register)
    }
}

object ForegroundSync {
    private val tasks = ForegroundTasks()

    fun registerKeepAlive(context: Context) {
        val app = context.applicationContext
        val graph = app.graph
        tasks.registerOnly(graph.scope, graph.sync.restoreRevision) { registerSessions(app) }
    }

    private suspend fun registerSessions(app: Context) {
        val graph = app.graph
        if (!graph.settings.current().keepAliveEnabled) return
        graph.awaitSources()
        for (source in graph.repository.currentSources()) {
            if (source.sourceType != SourceType.SCHOOL || source.authState != AuthState.CONNECTED) continue
            KeepAlive.register(graph.accounts, graph.settings, source.id)
        }
    }

    /**
     * 静默同步。**不弹任何通知**——用户就在屏幕前，课表会自己刷新；
     * 会话失效由设置页那行状态说明，不必半路打断他。
     * 教务改了用户覆盖过的值时，课表页顶上挂一条提示（冲突从课表推出来，见 OverrideConflicts），这里只记日志。
     */
    fun trigger(context: Context) {
        val app = context.applicationContext
        val graph = app.graph
        val openedAt = graph.sync.restoreRevision
        val read = graph.sync.foregroundRead(openedAt)
        val connection = graph.couple.connectionRevision
        val partner = graph.couple.partnerRevision
        tasks.submit(graph.scope, openedAt, register = { registerSessions(app) },
            couple = { syncCouple(app, openedAt, connection, partner) }) {
            graph.awaitSources()
            for (source in graph.repository.currentSources()) {
                when (val outcome = read(source)) {
                    is SyncOutcome.Applied -> ProviderLog.d(
                        TAG,
                        "打开同步：" + outcome.diff.changeCount + " 处变化，" + outcome.conflicts.size + " 处和本地覆盖冲突",
                    )
                    SyncOutcome.AuthExpired -> ProviderLog.d(TAG, "打开同步：会话已失效")
                    is SyncOutcome.Failed -> ProviderLog.d(TAG, "打开同步失败：" + outcome.error)
                    SyncOutcome.NoChanges, SyncOutcome.NotConnected, SyncOutcome.SessionChanged, SyncOutcome.ScheduleRestored -> Unit
                }
            }
        }
    }

    /**
     * 情侣课表：上传我的、拉一次 TA 的。
     *
     * 不做 6 小时节流。教务那边的节流是怕把学校服务器碰烦，这里是自己的网盘，
     * 一次一读一写几十 KB；而"打开就是最新的"正是这个功能的全部意义——
     * 隔六小时才更新的话，今天临时调的课根本传不过去。
     */
    private suspend fun syncCouple(context: Context, openedAt: Long, connection: Long, partner: Long) {
        val graph = context.applicationContext.graph
        if (graph.couple.connectionRevision != connection || !graph.settings.current().couple.connected) return
        graph.sync.uploadTo(graph.couple, openedAt, connection)
            ?.let { ProviderLog.d(TAG, "情侣课表上传：$it") }
        if (graph.sync.restoreRevision != openedAt || graph.couple.connectionRevision != connection) return
        graph.couple.pull(automaticAt = partner)?.let { ProviderLog.d(TAG, "情侣课表拉取：$it") }
    }

    /**
     * v0.1.13 之前排过一个"每天一次"的后台同步。装过旧版的机器上它还在队列里，
     * 留着只会继续在半夜弹"需要重新登录"，所以启动时取消掉。
     */
    fun cancelLegacyDailySync(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(LEGACY_WORK_NAME) }
    }

    private const val TAG = "ForegroundSync"
    private const val LEGACY_WORK_NAME = "cadence_daily_sync"
}
