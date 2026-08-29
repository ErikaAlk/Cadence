package click.erikaalk.cadence.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.MainActivity
import click.erikaalk.cadence.domain.ReminderPlanner
import click.erikaalk.cadence.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId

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

    private val livePresenter by lazy { LiveUpdatePresenter(context) }
    private val standardPresenter by lazy { StandardNotificationPresenter(context) }

    /**
     * 当前该用哪个展示通道。
     *
     * 注意**不要**拿 `canPostPromotedNotifications()` 当硬门槛：平台的设计是
     * "应用请求提升、系统决定给不给"，没被提升时这条通知照样以普通常驻通知显示。
     * 拿它当门槛只会让首次安装、系统还没给应用记上这条设置时白白退回兜底。
     * 那个查询留给设置页显示状态用。
     */
    suspend fun presenter(): ReminderPresenter {
        val settings = graph.settings.current()
        return if (settings.liveUpdateEnabled && Build.VERSION.SDK_INT >= LiveUpdatePresenter.LIVE_UPDATE_SDK) {
            livePresenter
        } else {
            standardPresenter
        }
    }

    /**
     * 重新计算并排下一次唤醒。课表一变、设置一变、开机、改时间，都要调这个。
     */
    suspend fun reschedule() {
        val settings = graph.settings.current()
        if (!settings.remindersEnabled) {
            clearAll()
            cancelAlarm()
            return
        }

        val resolver = graph.repository.currentResolver()
        val now = LocalDateTime.now()

        val active = ReminderPlanner.activeReminderAt(resolver, now)
        if (active != null) {
            presenter().show(active, now)
        } else {
            clearAll()
        }

        // 下一次唤醒：正在显示时定期刷新小状态里的"还有几分钟"，否则等下一条提醒开始。
        // 刷新间隔必须 >= 10 分钟：setExactAndAllowWhileIdle 在系统打盹时
        // 每个应用大约 9 分钟只放行一次，排得太密会被整体降级成带窗口的不精确闹钟
        // （真机实测：5 分钟一次时窗口有 3 分 45 秒）。
        val nextWake = when {
            active != null -> minOf(now.plusMinutes(REFRESH_MINUTES), active.hideAt)
            else -> ReminderPlanner.nextWakeUp(resolver, now)?.showAt
        }
        // 正在显示时的刷新只是更新"还有几分钟"，早几分钟晚几分钟无所谓；
        // 而"提醒该出现了"那一刻必须准点，值得用闹钟级 API。
        if (nextWake != null) {
            scheduleAlarm(nextWake, punctual = active == null && settings.punctualReminders)
        } else {
            cancelAlarm()
        }
    }

    private fun clearAll() {
        livePresenter.clear()
        standardPresenter.clear()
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
     * `next_alarm_formatted` 也保持 null）。为了把这个代价压到最小，
     * 只给"提醒该出现了"那一刻用，显示期间的刷新走普通精确闹钟。
     * 用户可以在设置里关掉，代价是提醒可能晚十几分钟。
     */
    private fun scheduleAlarm(at: LocalDateTime, punctual: Boolean) {
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = alarmIntent()
        try {
            if (punctual) {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(millis, showIntent()), intent)
                return
            }
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
            if (canExact) {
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

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST,
        Intent(context, ReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 精确闹钟权限当前拿到了没有，设置页要显示。 */
    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    private companion object {
        const val TAG = "ReminderScheduler"
        const val ALARM_REQUEST = 42
        const val SHOW_REQUEST = 43
        const val REFRESH_MINUTES = 10L
    }
}

/** 闹钟到点：重新算一遍，该显示显示、该清掉清掉，并排下一次。 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val graph = context.graph
        CoroutineScope(Dispatchers.Default).launch {
            try {
                graph.reminders.reschedule()
            } finally {
                pending.finish()
            }
        }
    }
}

/** 开机、更新、改时间之后闹钟会丢，重排一次。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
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
}
