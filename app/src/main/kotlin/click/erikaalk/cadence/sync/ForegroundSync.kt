package click.erikaalk.cadence.sync

import android.content.Context
import androidx.work.WorkManager
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 打开 App 时顺手同步一次。
 *
 * **为什么不是后台定时任务。** 教务的 `JSESSIONID` 空闲几十分钟就失效，
 * 而定时任务是隔天才跑的，跑起来会话必然已经死了——原来那个"每天一次"
 * 从来没有成功的机会，只会半夜弹一条"需要重新登录"。
 * 兰大 SSO 有图形验证码还要短信验证，后台静默重登这条路走不通，
 * 所以同步只在你打开 App、会话还热着的时候做。
 *
 * 课表一学期也改不了几次，这个频率足够；真要立刻拉一次，设置里点学校名。
 */
object ForegroundSync {

    /** 距上次同步不到这么久就不再打扰教务。 */
    private val MIN_INTERVAL: Duration = Duration.ofHours(6)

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
                syncCouple(context)

                sources
                    .filter { it.shouldSyncOnOpen() }
                    .forEach { source ->
                        when (val outcome = graph.sync.sync(source.id)) {
                            is SyncOutcome.Applied -> ProviderLog.d(
                                TAG,
                                "打开同步：" + outcome.diff.changeCount + " 处变化，" + outcome.conflicts.size + " 处和本地覆盖冲突",
                            )

                            SyncOutcome.AuthExpired -> ProviderLog.d(TAG, "打开同步：会话已失效")
                            is SyncOutcome.Failed -> ProviderLog.d(TAG, "打开同步失败：" + outcome.error)
                            SyncOutcome.NoChanges, SyncOutcome.NotConnected -> Unit
                        }
                    }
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

    private fun ScheduleSource.shouldSyncOnOpen(): Boolean {
        if (sourceType != SourceType.SCHOOL) return false
        if (!enabled || !syncEnabled) return false
        // 失效了就等用户重新登录，别每次打开都去撞一次墙
        if (authState != AuthState.CONNECTED) return false
        val last = lastSyncTime ?: return true
        return Duration.between(last, Instant.now()) >= MIN_INTERVAL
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
