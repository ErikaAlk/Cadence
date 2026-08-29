package click.erikaalk.cadence.reminder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.MainActivity
import click.erikaalk.cadence.R
import click.erikaalk.cadence.domain.ReminderPlan
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 提醒怎么显示。**ReminderEngine 不许直接碰通知 API**，只跟这个接口打交道，
 * 以后接别家厂商的能力就是再加一个实现。
 */
interface ReminderPresenter {
    /** 这台设备/当前设置下能不能用。 */
    fun isAvailable(): Boolean

    fun show(plan: ReminderPlan, now: LocalDateTime)

    fun clear()
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

internal const val REMINDER_NOTIFICATION_ID = 1001

internal fun remainingText(now: LocalDateTime, start: LocalDateTime): String {
    val minutes = Duration.between(now, start).toMinutes().coerceAtLeast(0)
    return if (minutes >= 60) {
        val h = minutes / 60
        val m = minutes % 60
        if (m == 0L) "还有 ${h}h" else "还有 ${h}h${m}m"
    } else {
        "还有 $minutes 分钟"
    }
}

internal fun contentIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/**
 * OPPO 流体云。
 *
 * ColorOS 16 起流体云直接对接 Android 16 的 Live Updates，所以这里**不需要**
 * OPPO 私有 SDK、白名单或者 event code——按平台规范发一条 promoted ongoing 通知即可。
 *
 * `setRequestPromotedOngoing()` 这个方法只在 API 36.1 才有，但请求提升用的 extra
 * 是公开常量，直接塞 extra 效果等价，也不用把 compileSdk 顶到 36.1。
 */
class LiveUpdatePresenter(private val context: Context) : ReminderPresenter {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun isAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < LIVE_UPDATE_SDK) return false
        return manager.canPostPromotedNotifications()
    }

    override fun show(plan: ReminderPlan, now: LocalDateTime) {
        if (Build.VERSION.SDK_INT < LIVE_UPDATE_SDK) return
        val target = plan.target
        val startMillis = target.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val minutesLeft = Duration.between(now, target.start).toMinutes().coerceAtLeast(0)

        val extras = Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) }

        val builder = Notification.Builder(context, CadenceApp.CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_cadence)
            .setContentTitle(target.course.shownName)
            .setContentText(buildString {
                append(target.start.format(TIME))
                target.session.location?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            })
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setWhen(startMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            // 小状态只放"课名 · 剩余分钟"，不堆别的
            .setShortCriticalText(minutesLeft.toString() + " min")
            // 流体云要在锁屏上也能看见，所以必须 PUBLIC
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent(context))
            .addExtras(extras)

        // 进度条从"提醒出现"走到"上课"，是 Live Update 的标准表达
        val totalSeconds = Duration.between(plan.showAt, target.start).seconds.coerceAtLeast(1)
        val elapsed = Duration.between(plan.showAt, now).seconds.coerceIn(0, totalSeconds)
        builder.setStyle(
            Notification.ProgressStyle()
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(totalSeconds.toInt())))
                .setProgress(elapsed.toInt()),
        )

        manager.notify(REMINDER_NOTIFICATION_ID, builder.build())
    }

    override fun clear() {
        manager.cancel(REMINDER_NOTIFICATION_ID)
    }

    companion object {
        /** Android 16。Live Updates 从这里开始有。 */
        const val LIVE_UPDATE_SDK = 36

        /** 公开常量，值取自 android.app.Notification（API 36.1 才在 SDK 里暴露方法）。 */
        const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        const val ACTION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"
    }
}

/**
 * 普通通知兜底：非 OPPO、系统不支持、权限不可用、或者用户自己关了流体云时用它。
 * 业务逻辑一行都不重复，只是换个显示通道。
 */
class StandardNotificationPresenter(private val context: Context) : ReminderPresenter {

    private val manager = NotificationManager::class.java.let { context.getSystemService(it) }

    override fun isAvailable(): Boolean = true

    override fun show(plan: ReminderPlan, now: LocalDateTime) {
        val target = plan.target
        val startMillis = target.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val text = buildString {
            append(target.start.format(TIME))
            target.session.location?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            append(" · ").append(remainingText(now, target.start))
        }

        val notification = NotificationCompat.Builder(context, CadenceApp.CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_cadence)
            .setContentTitle(target.course.shownName)
            .setContentText(text)
            .setOngoing(true)
            .setWhen(startMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(contentIntent(context))
            .build()

        manager.notify(REMINDER_NOTIFICATION_ID, notification)
    }

    override fun clear() {
        manager.cancel(REMINDER_NOTIFICATION_ID)
    }
}
