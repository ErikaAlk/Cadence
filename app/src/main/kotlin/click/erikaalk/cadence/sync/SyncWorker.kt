package click.erikaalk.cadence.sync

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.R
import click.erikaalk.cadence.data.SchedulePostCommit
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.reminder.contentIntent
import androidx.glance.appwidget.updateAll
import click.erikaalk.cadence.widget.NextClassWidget
import click.erikaalk.cadence.widget.TodayWidget
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * 课表变了之后必须走完的一串。少一步就会出现"调课了但还按老时间提醒"。
 */
class AppPostCommit(
    private val context: Context,
    private val graph: CadenceGraph,
) : SchedulePostCommit {

    override suspend fun onScheduleChanged() {
        refreshWidgets()
        // 先取消旧的再按新课表重排，reschedule 内部就是"重算一遍"
        graph.reminders.reschedule()
    }

    suspend fun refreshWidgets() {
        runCatching { NextClassWidget().updateAll(context) }
        runCatching { TodayWidget().updateAll(context) }
    }
}

/**
 * 每天一次的静默同步。不每小时同步，也不每次打开 App 就去打扰教务系统。
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        val sources = graph.repository.observeSources().first()

        var retry = false
        for (source in sources) {
            if (source.sourceType != SourceType.SCHOOL) continue
            if (!source.enabled || !source.syncEnabled) continue
            // 登录已经失效就别再试了，等用户重新登录（§25）
            if (source.authState == AuthState.AUTH_EXPIRED) continue

            when (val outcome = graph.sync.sync(source.id)) {
                is SyncOutcome.Applied -> notifyChanges(outcome)
                SyncOutcome.AuthExpired -> notifyAuthExpired(source.displayName)
                is SyncOutcome.Failed -> retry = true
                SyncOutcome.NoChanges, SyncOutcome.NotConnected -> Unit
            }
        }
        return if (retry) Result.retry() else Result.success()
    }

    private fun notifyChanges(outcome: SyncOutcome.Applied) {
        val lines = outcome.diff.summaryLines()
        if (lines.isEmpty()) return
        val text = lines.joinToString("\n")
        post(
            id = NOTIFY_CHANGES,
            title = "课表已更新",
            text = text,
        )
    }

    private fun notifyAuthExpired(sourceName: String) {
        post(
            id = NOTIFY_AUTH,
            title = sourceName + " 需要重新登录",
            text = "自动同步已暂停，登录后恢复。",
        )
    }

    private fun post(id: Int, title: String, text: String) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val notification = NotificationCompat.Builder(applicationContext, CadenceApp.CHANNEL_SYNC)
            .setSmallIcon(R.drawable.ic_stat_cadence)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(contentIntent(applicationContext))
            .build()
        manager.notify(id, notification)
    }

    private companion object {
        const val NOTIFY_CHANGES = 2001
        const val NOTIFY_AUTH = 2002
    }
}

object SyncScheduler {

    private const val WORK_NAME = "cadence_daily_sync"

    fun ensureDailySync(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            // best-effort，不要求固定某一秒执行
            .setInitialDelay(2, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
