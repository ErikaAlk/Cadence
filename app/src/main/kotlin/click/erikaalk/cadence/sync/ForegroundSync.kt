package click.erikaalk.cadence.sync

import android.content.Context
import androidx.work.WorkManager
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.provider.ProviderLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** 打开应用时按来源检查同步条件，用户也可以在设置中手动同步。 */
object ForegroundSync {

    private val running = AtomicBoolean(false)

    /**
     * 静默同步。**不弹任何通知**——用户就在屏幕前，课表会自己刷新；
     * 会话失效由设置页那行状态说明，不必半路打断他。
     * 教务改了用户覆盖过的值时，课表页顶上挂一条提示（冲突从课表推出来，见 OverrideConflicts），这里只记日志。
     */
    fun trigger(context: Context) {
        val app = context.applicationContext
        if (!running.compareAndSet(false, true)) return
        val graph = app.graph
        graph.scope.launch {
            try {
                val sources = graph.repository.observeSources().first()
                // 保活注册和同步分开：同步有 6 小时的节流，而会话每次打开都得重报一遍
                // ——服务端不落盘，重启即空；同步链路上换发过会话时它也变了。
                if (graph.settings.current().keepAliveEnabled) {
                    sources.filter { it.authState == AuthState.CONNECTED }
                        .forEach { s -> graph.authStore.load(s.id)?.let { KeepAlive.register(it) } }
                }
                sources
                    .forEach { source ->
                        when (val outcome = graph.sync.syncOnOpen(source)) {
                            is SyncOutcome.Applied -> ProviderLog.d(
                                TAG,
                                "打开同步：" + outcome.diff.changeCount + " 处变化，" + outcome.conflicts.size + " 处和本地覆盖冲突",
                            )

                            SyncOutcome.AuthExpired -> ProviderLog.d(TAG, "打开同步：会话已失效")
                            is SyncOutcome.Failed -> ProviderLog.d(TAG, "打开同步失败：" + outcome.error)
                            SyncOutcome.NoChanges, SyncOutcome.NotConnected -> Unit
                        }
                    }
                syncCouple(app)
            } finally {
                running.set(false)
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
    private suspend fun syncCouple(context: Context) {
        val graph = context.applicationContext.graph
        if (!graph.settings.current().couple.connected) return
        graph.couple.push(graph.repository.currentSchedule())
            ?.let { ProviderLog.d(TAG, "情侣课表上传：$it") }
        graph.couple.pull(automatic = true)?.let { ProviderLog.d(TAG, "情侣课表拉取：$it") }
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
