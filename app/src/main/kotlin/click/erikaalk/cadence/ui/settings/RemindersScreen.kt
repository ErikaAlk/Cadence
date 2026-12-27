package click.erikaalk.cadence.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.reminder.LiveUpdatePresenter
import click.erikaalk.cadence.reminder.ReminderAccess
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoTrailing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 上课提醒（二级页）。主开关单独一张卡（全局 DESIGN.md 第 9 章），关着时下面的都不出现——
 * 它们只在提醒开着时才有意义。本机不支持流体云就连那两行一起隐藏，不做成禁用（11.1）。
 */
@Composable
fun RemindersScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val access by graph.reminders.notificationAccess.collectAsStateWithLifecycle()
    val activity = checkNotNull(LocalActivity.current)

    // 从系统设置页回来要重查一遍：用户可能刚在那边开了精确闹钟或流体云
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val liveSupported = Build.VERSION.SDK_INT >= LiveUpdatePresenter.LIVE_UPDATE_SDK
    val liveAllowed = remember(resumed) { LiveUpdatePresenter(context).isAvailable() }
    val exactOk = remember(resumed) { graph.reminders.canScheduleExact() }
    val permission = Manifest.permission.POST_NOTIFICATIONS
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        graph.scope.launch {
            graph.settings.markNotificationPermissionRequested()
            graph.reminders.refreshAccess()
        }
    }
    val canRequest = access == ReminderAccess.APP_BLOCKED &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        (!settings.notificationPermissionRequested || activity.shouldShowRequestPermissionRationale(permission))

    fun update(block: suspend () -> Unit) {
        // 返回上一级时也要完成设置写入、重排和小组件刷新。
        graph.scope.launch(Dispatchers.Main.immediate) {
            block()
            graph.reminders.reschedule()
            // 「下一节课」小组件的倒计时跟着这几个开关走
            graph.postCommit.refreshWidgets()
        }
    }

    val scroll = rememberScrollState()
    CadencePage(title = "上课提醒", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            CardGroup {
                row { p ->
                    CoListItem(
                        "上课提醒",
                        p,
                        summary = "上课前 30 分钟通知",
                        trailing = CoTrailing.Switch(settings.remindersEnabled) { on ->
                            update { graph.settings.setRemindersEnabled(on) }
                            if (on && canRequest) requestPermission.launch(permission)
                        },
                    )
                }
            }
            if (!settings.remindersEnabled) return@Column

            CardGroup {
                if (access != ReminderAccess.ALLOWED) {
                    val channel = access == ReminderAccess.CHANNEL_BLOCKED
                    row { p ->
                        CoListItem(
                            when {
                                channel -> "上课提醒通知类别"
                                canRequest -> "开启通知"
                                else -> "系统通知权限"
                            },
                            p,
                            trailing = CoTrailing.Status(if (canRequest) "未允许" else "前往设置"),
                            onClick = open@{
                                if (canRequest) {
                                    requestPermission.launch(permission)
                                    return@open
                                }
                                val action = if (channel) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                                    else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                if (channel) intent.putExtra(Settings.EXTRA_CHANNEL_ID, CadenceApp.CHANNEL_REMINDER)
                                context.startActivity(intent)
                            },
                        )
                    }
                }
                if (liveSupported) {
                    row { p ->
                        CoListItem(
                            "流体云",
                            p,
                            // 前提不满足时才写：没提升的通知照样以普通常驻通知显示（CLAUDE.md 第五节第 2 条）
                            summary = "系统未允许，会以普通通知显示".takeIf { access == ReminderAccess.ALLOWED && !liveAllowed },
                            trailing = CoTrailing.Switch(settings.liveUpdateEnabled) { on -> update { graph.settings.setLiveUpdateEnabled(on) } },
                        )
                    }
                }
                row { p ->
                    CoListItem(
                        "准点提醒",
                        p,
                        // 代价：关掉之后退回系统会加窗口的闹钟（CLAUDE.md 第五节第 4 条）
                        summary = "关闭后提醒可能晚十几分钟",
                        trailing = CoTrailing.Switch(settings.punctualReminders) { on -> update { graph.settings.setPunctualReminders(on) } },
                    )
                }
            }

            CardGroup(
                // ColorOS 对没放开自启动的 App：进程一被清掉，闹钟就叫不醒它。系统策略，代码绕不过去，只能引导
                footer = "清理后台之后，要在“耗电管理”里允许“自启动”和“后台运行”才能按时收到提醒。",
            ) {
                row { p ->
                    CoListItem(
                        "精确闹钟",
                        p,
                        trailing = CoTrailing.Status(if (exactOk) "已允许" else "未允许"),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                val packageUri = Uri.fromParts("package", context.packageName, null)
                                runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)) }
                            }
                        },
                    )
                }
                if (liveSupported) {
                    // ColorOS 的逐应用开关「流体云显示实时活动」就在这一页，新装应用默认关（CLAUDE.md 第五节第 1 条）
                    row { p ->
                        CoListItem(
                            "系统流体云设置",
                            p,
                            trailing = CoTrailing.Status(if (liveAllowed) "已允许" else "未允许"),
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(LiveUpdatePresenter.ACTION_PROMOTION_SETTINGS)
                                            .putExtra("android.provider.extra.APP_PACKAGE", context.packageName),
                                    )
                                }
                            },
                        )
                    }
                }
                row { p ->
                    CoListItem(
                        "后台运行权限",
                        p,
                        trailing = CoTrailing.Arrow,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}
