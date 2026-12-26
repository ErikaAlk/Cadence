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

    /** [punctual] = 能按分钟准时刷新。做不到时只显示不会过期的内容。 */
    fun show(plan: ReminderPlan, now: LocalDateTime, punctual: Boolean)

    fun clear()
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

// 两种通道共用同一条通知，用户切换通道后也能直接更新或撤销。
internal const val REMINDER_NOTIFICATION_ID = 1001

/**
 * 胶囊里那段固定文字。系统不会替它走时，两次刷新之间一直是同一段字，所以：
 * - 每分钟准时刷新时写剩余分钟；
 * - 刷新可能被系统拖后时写上课时间，什么时候看都是对的。
 */
internal fun chipText(now: LocalDateTime, start: LocalDateTime, punctual: Boolean): String {
    if (!punctual) return start.format(TIME)
    // 不足一分钟按一分钟算：闹钟总会晚到几十毫秒，向下取整的话刚到 14:00 就少算一分钟
    return Duration.between(now, start).plusMinutes(1).minusNanos(1).toMinutes().toString() + " min"
}

/**
 * 标题带上地点。流体云的展开卡片和锁屏卡片只保证画标题——正文那一行被倒计时顶掉了
 * （ColorOS 16、HyperOS 真机都这样），写在 contentText 里的地点根本看不见。
 */
internal fun reminderTitle(name: String, location: String?): String =
    if (location.isNullOrBlank()) name else "$name · $location"

/**
 * 上课那一刻由系统自己撤掉通知（`setTimeoutAfter`），不等我们的闹钟。
 * App 被清后台、自启动又没放开时闹钟醒不过来，没有这条通知会停在「0 min」一直挂着。
 */
internal fun timeoutMillis(plan: ReminderPlan, now: LocalDateTime): Long =
    Duration.between(now, plan.hideAt).toMillis().coerceAtLeast(1)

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

    override fun show(plan: ReminderPlan, now: LocalDateTime, punctual: Boolean) {
        if (Build.VERSION.SDK_INT < LIVE_UPDATE_SDK) return
        val target = plan.target
        val startMillis = target.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val extras = Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) }

        val builder = Notification.Builder(context, CadenceApp.CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_cadence)
            .setContentTitle(reminderTitle(target.course.shownName, target.session.location))
            .setContentText(target.start.format(TIME))
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setWhen(startMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            // 每分钟更新同一条通知，只在第一次出现时响
            .setOnlyAlertOnce(true)
            .setShortCriticalText(chipText(now, target.start, punctual))
            // 流体云要在锁屏上也能看见，所以必须 PUBLIC
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent(context))
            .setTimeoutAfter(timeoutMillis(plan, now))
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

    override fun show(plan: ReminderPlan, now: LocalDateTime, punctual: Boolean) {
        val target = plan.target
        val startMillis = target.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val notification = NotificationCompat.Builder(context, CadenceApp.CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_cadence)
            .setContentTitle(reminderTitle(target.course.shownName, target.session.location))
            // 剩余时间由下面的系统倒计时来画，正文只写不会过期的上课时间
            .setContentText(target.start.format(TIME))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(startMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(contentIntent(context))
            .setTimeoutAfter(timeoutMillis(plan, now))
            .build()

        manager.notify(REMINDER_NOTIFICATION_ID, notification)
    }

    override fun clear() {
        manager.cancel(REMINDER_NOTIFICATION_ID)
    }
}
