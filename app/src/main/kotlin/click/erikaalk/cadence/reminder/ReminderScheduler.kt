package click.erikaalk.cadence.reminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.MainActivity
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.domain.ReminderPlanner
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.widget.NextClassWidgetReceiver
import click.erikaalk.cadence.widget.TodayWidgetReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal enum class ReminderAccess { ALLOWED, APP_BLOCKED, CHANNEL_BLOCKED }

/**
 * 上课提醒的调度。
 *
 * 只有一条主循环：每次被唤醒就问 [ReminderPlanner]「现在该显示什么」，
 * 显示或清掉，然后把下一次唤醒排上。这样调课、改设置、重启、改系统时间
 * 都能自愈——不需要为每种情况写一套补偿逻辑。
 */
class ReminderScheduler(
    private val context: Context,
    private val graph: CadenceGraph,
) {

    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val access = MutableStateFlow(readAccess())
    internal val notificationAccess = access.asStateFlow()

    private fun readAccess(): ReminderAccess = when {
        !notifications.areNotificationsEnabled() -> ReminderAccess.APP_BLOCKED
        notifications.getNotificationChannel(CadenceApp.CHANNEL_REMINDER)?.importance == NotificationManager.IMPORTANCE_NONE ->
            ReminderAccess.CHANNEL_BLOCKED
        else -> ReminderAccess.ALLOWED
    }

    suspend fun refreshAccess() = lock.withLock {
        val current = readAccess()
        if (access.value != current) rescheduleLocked(current)
    }

    private val livePresenter by lazy { LiveUpdatePresenter(context) }
    private val standardPresenter by lazy { StandardNotificationPresenter(context) }

    /** 同步、改设置、闹钟会同时触发重排。排队执行，先开始的那次不会用旧课表盖掉后一次的结果。 */
    private val lock = Mutex()

    /**
     * 当前该用哪个展示通道。
     *
     * 注意**不要**拿 `canPostPromotedNotifications()` 当硬门槛：平台的设计是
     * "应用请求提升、系统决定给不给"，没被提升时这条通知照样以普通常驻通知显示。
     * 拿它当门槛只会让首次安装、系统还没给应用记上这条设置时白白退回兜底。
     * 那个查询留给设置页显示状态用。
     */
    private fun presenter(settings: CadenceSettings): ReminderPresenter =
        if (settings.liveUpdateEnabled && Build.VERSION.SDK_INT >= LiveUpdatePresenter.LIVE_UPDATE_SDK) {
            livePresenter
        } else {
            standardPresenter
        }

    /**
     * 重新计算并排下一次唤醒。课表一变、设置一变、开机、改时间，都要调这个。
     * 返回此刻有没有提醒在显示。
     */
    suspend fun reschedule(): Boolean = lock.withLock {
        rescheduleLocked(readAccess())
    }

    private suspend fun rescheduleLocked(permission: ReminderAccess): Boolean {
        val settings = graph.settings.current()
        val channel = presenter(settings)
        access.value = permission
        val allowed = permission == ReminderAccess.ALLOWED
        val widgets by lazy(LazyThreadSafetyMode.NONE) { hasWidgets() }
        if (!settings.remindersEnabled || (!allowed && !widgets)) {
            channel.clear()
            cancelAlarm()
            return false
        }

        val resolver = graph.repository.currentResolver()
        val now = ZonedDateTime.now()

        val window = ReminderPlanner.window(resolver, now, notificationsAllowed = allowed)
        val active = window.active
        val exact = canScheduleExact()
        val punctual = settings.canRefreshOnTime(exact)
        val showing = active != null
        if (showing) {
            channel.show(active, now, punctual)
        } else {
            channel.clear()
        }

        // 连排课可能没有第二次提醒，小组件仍要在下一节开始时结束倒计时。
        val nextStart = window.nextStart
        val currentEnd = window.currentEnd
        val wake = nextWake(
            now,
            activeHideAt = active?.hideAt,
            upcomingShowAt = window.next?.showAt,
            upcomingStartAt = nextStart,
            currentEndAt = currentEnd,
            punctual = punctual,
            liveUpdate = channel is LiveUpdatePresenter,
            access = permission,
            hasWidgets = { widgets },
        )
        if (wake != null) {
            val refreshWidgets = wake.at == nextStart || (wake.at == currentEnd && widgets)
            scheduleAlarm(wake.at, punctual = wake.punctual, exact = exact, refreshWidgets = refreshWidgets)
        } else {
            cancelAlarm()
        }
        return showing
    }

    private fun hasWidgets(): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return manager.getAppWidgetIds(ComponentName(context, NextClassWidgetReceiver::class.java)).isNotEmpty() ||
            manager.getAppWidgetIds(ComponentName(context, TodayWidgetReceiver::class.java)).isNotEmpty()
    }

    /**
     * [punctual] = true 时用 `setAlarmClock`。
     *
     * 为什么非用它不可：ColorOS 会给第三方的 `setExactAndAllowWhileIdle` 加一个
     * **约等于剩余时间 75% 的窗口**（真机实测：34 分钟后的闹钟窗口 26 分钟），
     * 系统日志里还写着 `exactAllowReason=policy_permission` —— 就是说它认了这是
     * 精确闹钟，然后照样批处理。这样"课前 30 分钟提醒"可能拖到上课之后才响，功能就废了。
     * `setAlarmClock` 是闹钟级 API，OEM 必须准点触发。
     *
     * 代价：部分系统会因此在状态栏显示闹钟图标（ColorOS 16 实测**不显示**，
     * `next_alarm_formatted` 也保持 null）。显示期间的刷新也走它——
     * 走普通精确闹钟的话刷新会被窗口拖到十几分钟后，胶囊上的分钟数就是死的。
     * 用户可以在设置里关掉，代价是提醒可能晚十几分钟、显示期间只能 10 分钟刷一次。
     */
    private fun scheduleAlarm(at: ZonedDateTime, punctual: Boolean, exact: Boolean, refreshWidgets: Boolean) {
        val millis = at.toInstant().toEpochMilli()
        val intent = alarmIntent(refreshWidgets)
        try {
            if (punctual) {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(millis, showIntent()), intent)
                return
            }
            if (exact) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
            } else {
                // 拿不到精确闹钟权限也要能用，只是可能晚几分钟
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "排精确闹钟被拒，退回不精确", e)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
        }
    }

    /** 点状态栏那个闹钟图标时打开课表。 */
    private fun showIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        SHOW_REQUEST,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelAlarm() {
        alarms.cancel(alarmIntent())
    }

    private fun alarmIntent(refreshWidgets: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST,
        Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_REFRESH_WIDGETS, refreshWidgets),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 精确闹钟权限当前拿到了没有，设置页要显示。 */
    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    private companion object {
        const val TAG = "ReminderScheduler"
        const val ALARM_REQUEST = 42
        const val SHOW_REQUEST = 43
    }
}

/** 一次唤醒：什么时候、用不用闹钟级 API。 */
internal data class Wake(val at: ZonedDateTime, val punctual: Boolean)

/** 胶囊与小组件的倒计时都需要能在上课时准点刷新。 */
internal fun CadenceSettings.canRefreshOnTime(exact: Boolean): Boolean =
    remindersEnabled && punctualReminders && exact

/**
 * 正在显示提醒时多久刷一次胶囊。
 *
 * - 走 `setAlarmClock` 时每到整分钟刷一次：它不受打盹限制，OEM 也必须准点。
 *   胶囊里的剩余分钟是固定文字，不逐分钟刷就会落后。
 * - 退回 `setExactAndAllowWhileIdle` 时 10 分钟，**别调小**：系统打盹时这类闹钟
 *   每应用约 9 分钟只放行一次，排得更密会被整体降级成带窗口的不精确闹钟
 *   （真机实测：5 分钟一次时窗口 3 分 45 秒）。
 */
internal const val REFRESH_PUNCTUAL_MINUTES = 1L
internal const val REFRESH_IDLE_MINUTES = 10L

/**
 * 下一次唤醒时刻。只有下课时间能提前唤醒时才需要查询桌面组件。
 * 流体云按刷新间隔唤醒，普通通知由系统倒计时，两者都在上课时重新计算。
 * 首次提醒和刷新共用根据开关与系统权限确定的精度。
 */
internal fun nextWake(
    now: ZonedDateTime,
    activeHideAt: ZonedDateTime?,
    upcomingShowAt: ZonedDateTime?,
    punctual: Boolean,
    liveUpdate: Boolean = true,
    access: ReminderAccess = ReminderAccess.ALLOWED,
    upcomingStartAt: ZonedDateTime? = null,
    currentEndAt: ZonedDateTime? = null,
    hasWidgets: () -> Boolean = { true },
): Wake? {
    val notificationAt = when {
        access != ReminderAccess.ALLOWED -> activeHideAt
        activeHideAt != null && !liveUpdate -> activeHideAt
        activeHideAt != null -> {
            val refreshAt = if (punctual) {
                now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(REFRESH_PUNCTUAL_MINUTES)
            } else {
                now.plusMinutes(REFRESH_IDLE_MINUTES)
            }
            minOf(refreshAt, activeHideAt)
        }
        else -> upcomingShowAt
    }
    val next = when {
        notificationAt == null -> upcomingStartAt
        upcomingStartAt == null -> notificationAt
        else -> minOf(notificationAt, upcomingStartAt)
    }
    if (currentEndAt != null && (next == null || currentEndAt < next) && hasWidgets()) {
        return Wake(currentEndAt, punctual)
    }
    return next?.let { Wake(it, punctual) }
}

private const val EXTRA_REFRESH_WIDGETS = "classStarts"

/** 闹钟到点：重新算一遍，该显示显示、该清掉清掉，并排下一次。 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            null, NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED -> Unit
            NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED ->
                if (intent.getStringExtra(NotificationManager.EXTRA_NOTIFICATION_CHANNEL_ID) != CadenceApp.CHANNEL_REMINDER) return
            else -> return
        }
        val pending = goAsync()
        val graph = context.graph
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val showing = graph.reminders.reschedule()
                // 两节课的提醒时段重叠时，上课后会直接接续下一条提醒。
                if (!showing || intent.getBooleanExtra(EXTRA_REFRESH_WIDGETS, false)) graph.postCommit.refreshWidgets()
            } finally {
                pending.finish()
            }
        }
    }
}

/** 开机、更新、改时间之后闹钟会丢，重排一次。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 这个接收器是导出的，别的应用能直接发 Intent 过来，只认清单里声明的系统广播
        if (intent.action !in SYSTEM_ACTIONS) return
        val pending = goAsync()
        val graph = context.graph
        CoroutineScope(Dispatchers.Default).launch {
            try {
                graph.bootstrap()
                graph.reminders.reschedule()
                graph.postCommit.refreshWidgets()
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val SYSTEM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
