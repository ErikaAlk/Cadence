package click.erikaalk.cadence.ui.settings

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.BuildConfig
import click.erikaalk.cadence.reminder.ReminderAccess
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.data.ScheduleBackup
import click.erikaalk.cadence.data.ScheduleRepository.EventSourceConflict
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.MenuRow
import click.erikaalk.cadence.domain.IcsExport
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.ui.Format
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.cadence.ui.rememberTimeAgo
import click.erikaalk.cadence.ui.LocalSnackBar
import click.erikaalk.cadence.ui.SnackBar
import click.erikaalk.cadence.ui.SubPage
import click.erikaalk.cadence.ui.login.LoginActivity
import click.erikaalk.cadence.widget.NextClassWidgetReceiver
import click.erikaalk.cadence.widget.TodayWidgetReceiver
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoMenuItem
import click.erikaalk.coloroskit.components.CoTrailing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置首页。灰底白卡、折叠大标题（全局 DESIGN.md 第 3、8、9 章）。
 *
 * 这一页只放「一眼能看完」的东西：来源、学期、显示、数据。
 * 一个来源的登录与同步、隐藏课程、上课提醒、情侣课表各自是一个二级页（[SubPage]），这里只显示当前值。
 * 行不配图标（第 13 章：普通设置条目不配图标），也不写复述标题的小字（第 10 章）。
 */
@Composable
fun SettingsScreen(
    /** 底下给悬浮底栏让出的高度。 */
    bottomExtra: Dp,
    onOpen: (SubPage) -> Unit,
    /** 这两个弹窗住在根布局：课表页的提示条也要开它们。 */
    onOpenCurrentWeek: () -> Unit,
    onOpenSemester: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val snackBar = LocalSnackBar.current

    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val sources by graph.uiSources.collectAsStateWithLifecycle()
    val running by graph.sync.running.collectAsStateWithLifecycle()
    val schedule by graph.uiSchedule.collectAsStateWithLifecycle()
    val partner by graph.couple.partner.collectAsStateWithLifecycle()
    val access by graph.reminders.notificationAccess.collectAsStateWithLifecycle()

    var confirmImport by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<Job?>(null) }
    var importing by remember { mutableStateOf(false) }

    // 登录页只有真的拿到会话才 setResult(RESULT_OK)。不看 resultCode 的话，
    // 用户中途返回、或者认证链断在半路，也会被告知"已连接"。
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        snackBar.show(if (result.resultCode == Activity.RESULT_OK) "已登录" else "登录未完成，没有保存会话")
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 文件位置已经选定，切换页面时仍需完成慢速网盘的写入。
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.Main.immediate) {
            val result = runCatching {
                app.contentResolver.exportBackup(uri, app.cacheDir, graph.backup)
            }
            snackBar.show(when (val error = result.exceptionOrNull()) {
                null -> "已导出"
                is EventSourceConflict -> "未导出，旧活动“${error.title}”的来源有冲突"
                else -> "导出失败，请稍后重试"
            })
        }
    }

    val icsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val openedAt = graph.sync.restoreRevision
        if (graph.sync.awaitingSchedule) snackBar.show("正在同步教务课表，保存后自动导出日历")
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.Main.immediate) {
            val failure = runCatching {
                app.contentResolver.exportDocument(uri, graph.sync, openedAt) { IcsExport.build(it) }
            }.getOrDefault("导出失败，请稍后重试")
            snackBar.show(failure ?: "已导出日历文件")
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || reading != null || importing) return@rememberLauncherForActivityResult
        scope.launch {
            reading = coroutineContext.job
            var prepared: ScheduleBackup.PreparedImport? = null
            try {
                runCatching {
                    context.contentResolver.readDocument(uri) {
                        prepared = graph.backup.prepareImport(it)
                    }
                }.getOrElse {
                    ensureActive()
                    snackBar.show("无法读取备份，请检查文件。本地课表没有改动")
                    return@launch
                }
                ensureActive()
                reading = null
                importing = true
                val result = withContext(NonCancellable) {
                    val imported = runCatching {
                        graph.settings.bindLegacyConfirmation(graph.repository.activeSemester()?.firstMonday)
                        graph.backup.restore(checkNotNull(prepared))
                    }
                    if (imported.isSuccess) graph.postCommit.onScheduleChanged()
                    imported
                }
                snackBar.show(when (val error = result.exceptionOrNull()) {
                    null -> "已导入"
                    is EventSourceConflict -> "旧活动“${error.title}”的来源有冲突，本地课表没有改动"
                    else -> "导入失败，本地课表没有改动"
                })
            } finally {
                reading = null
                importing = false
                withContext(NonCancellable + Dispatchers.IO) { prepared?.close() }
            }
        }
    }

    val scroll = rememberScrollState()
    CadencePage(
        title = "设置",
        scrolledPx = { scroll.value.toFloat() },
        snap = scroll,
        bottomExtra = bottomExtra,
    ) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            CardGroup {
                row { p -> CoListItem("云端备份", p, trailing = CoTrailing.Arrow, onClick = { click.erikaalk.backup.CloudBackup.open(context) }) }
            }
            // ── 课表来源 ──
            val schoolSources = sources.filter { it.sourceType == SourceType.SCHOOL }
            CardGroup(
                // 登录前说清会话去哪了。登录之后不再重复，同一件事只说一次
                footer = "学校账号密码通过 HTTPS 发给学校，并在本机加密保存以便自动登录"
                    .takeIf { schoolSources.none { it.authState != AuthState.NOT_CONNECTED } },
            ) {
                schoolSources.forEach { source ->
                    row { p ->
                        CoListItem(
                            source.displayName,
                            p,
                            summary = running[source.id]?.takeIf { source.authState == AuthState.CONNECTED }
                                ?.let(::syncStatus) ?: sourceSummary(source),
                            trailing = CoTrailing.Arrow,
                            onClick = {
                                // 从没登录过就直接去登录，没有别的可看
                                if (source.authState == AuthState.NOT_CONNECTED) {
                                    loginLauncher.launch(LoginActivity.intent(context, source.providerId))
                                } else {
                                    onOpen(SubPage.Source(source.id))
                                }
                            },
                        )
                    }
                }
                row { p -> CoListItem("手动添加课程", p, trailing = CoTrailing.Arrow, onClick = { onOpen(SubPage.ManualCourse()) }) }
            }

            // ── 学期 ──
            val semester = schedule?.semester
            val today = LocalToday.current
            val currentWeek = remember(semester, today) {
                graph.repository.calendarResolver(semester).teachingWeekOf(today)
            }
            CardGroup {
                row { p ->
                    CoListItem(
                        "开学日期",
                        p,
                        // 异常状态只在出现时写一句（第 9 章）。猜出来的开学日期错了整张表一起偏一周
                        summary = "未核对".takeIf { !settings.semesterConfirmed(semester?.firstMonday) },
                        trailing = CoTrailing.Status(semester?.firstMonday?.let { Format.date(it, today) } ?: "未设置"),
                        onClick = onOpenSemester,
                    )
                }
                row { p ->
                    CoListItem(
                        "总周数",
                        p,
                        trailing = CoTrailing.Status(semester?.totalWeeks?.let { "$it 周" } ?: "未设置"),
                        onClick = onOpenSemester,
                    )
                }
                row { p ->
                    CoListItem(
                        "本周是第几周",
                        p,
                        trailing = CoTrailing.Status(currentWeek?.let { "第 $it 周" } ?: "学期外"),
                        enabled = semester != null,
                        onClick = onOpenCurrentWeek,
                    )
                }
            }

            // ── 显示与提醒 ──
            val hiddenCount = remember(schedule) { schedule?.let { hiddenCourseRows(it.sessions).size } ?: 0 }
            CardGroup {
                row { p ->
                    MenuRow(
                        "非本周课程",
                        p,
                        value = if (settings.offWeekMode == OffWeekMode.DIM) "淡化" else "隐藏",
                        items = listOf(OffWeekMode.DIM to "淡化", OffWeekMode.HIDE to "隐藏").map { (mode, label) ->
                            CoMenuItem(label, checked = settings.offWeekMode == mode) {
                                scope.launch { graph.settings.setOffWeekMode(mode) }
                            }
                        },
                    )
                }
                // 隐藏的课在课表上点不到了，恢复只能从这里进。一门都没隐藏时没有可管的，这一行不出现
                if (hiddenCount > 0) {
                    row { p ->
                        CoListItem(
                            "隐藏课程",
                            p,
                            // 当前值只写数字（第 9 章）：隐藏了几门
                            trailing = CoTrailing.Status("$hiddenCount"),
                            onClick = { onOpen(SubPage.HiddenCourses) },
                        )
                    }
                }
                row { p ->
                    CoListItem(
                        "情侣课表",
                        p,
                        trailing = CoTrailing.Status(
                            partner?.name ?: if (settings.couple.connected) "已连接" else "未连接",
                        ),
                        onClick = { onOpen(SubPage.Couple) },
                    )
                }
                row { p ->
                    CoListItem(
                        "上课提醒",
                        p,
                        trailing = CoTrailing.Status(when {
                            !settings.remindersEnabled -> "已关闭"
                            access != ReminderAccess.ALLOWED -> "通知未允许"
                            else -> "已开启"
                        }),
                        onClick = { onOpen(SubPage.Reminders) },
                    )
                }
                row { p ->
                    CoListItem("应用授权", p, trailing = CoTrailing.Arrow, onClick = { onOpen(SubPage.AppAccess) })
                }
            }

            // ── 小组件 ──
            CardGroup(title = "添加小组件") {
                row { p ->
                    CoListItem("下一节课", p, onClick = {
                        scope.launch {
                            pinWidget(context, snackBar) {
                                GlanceAppWidgetManager(context).requestPinGlanceAppWidget(NextClassWidgetReceiver::class.java)
                            }
                        }
                    })
                }
                row { p ->
                    CoListItem("今日课程", p, onClick = {
                        scope.launch {
                            pinWidget(context, snackBar) {
                                GlanceAppWidgetManager(context).requestPinGlanceAppWidget(TodayWidgetReceiver::class.java)
                            }
                        }
                    })
                }
            }

            // ── 数据 ──
            CardGroup(footer = "导出的文件不含登录信息") {
                row { p -> CoListItem("导出到文件", p, onClick = { exportLauncher.launch("cadence-课表.json") }) }
                // 说清导出的是什么格式，用户才知道该拿它去哪儿
                row { p -> CoListItem("导出到日历", p, summary = "ICS 文件，可导入手机日历", onClick = { icsLauncher.launch("cadence-课表.ics") }) }
                row { p -> CoListItem("从文件导入", p, onClick = { confirmImport = true }) }
            }

            // ── 关于 ──
            CardGroup {
                row { p -> CoListItem("版本", p, trailing = CoTrailing.Status(BuildConfig.VERSION_NAME, arrow = false)) }
                row { p -> CoListItem("开源协议", p, trailing = CoTrailing.Status("MIT", arrow = false)) }
            }
        }
    }

    if (reading != null || importing) {
        CoAlertDialog(
            onDismissRequest = {},
            dismissEnabled = false,
            title = if (importing) "正在导入课表" else "正在读取文件",
            buttons = if (importing) emptyList() else listOf(
                CoDialogButton("取消读取", dismissOnClick = false) { reading?.cancel() },
            ),
        )
    }
    if (confirmImport) {
        // 不可逆：写清范围和后果（第 11.4 章）
        CoAlertDialog(
            onDismissRequest = { confirmImport = false },
            title = "要从文件导入课表吗？",
            message = "文件将替换全部课程和课程修改记录。如果文件包含计划或学期设置，也会替换本机对应的数据。导入后无法撤销。",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("导入", CoDialogButtonRole.Danger) { importLauncher.launch(arrayOf("application/json")) },
            ),
        )
    }
}

@Composable
internal fun sourceSummary(source: ScheduleSource): String {
    val state = when (source.authState) {
        AuthState.CONNECTED -> "已登录"
        AuthState.AUTH_EXPIRED -> "登录已失效"
        AuthState.NOT_CONNECTED -> "未登录"
        AuthState.NOT_REQUIRED -> "无需登录"
    }
    val last = source.lastSyncTime?.let { rememberTimeAgo(it) + "同步" } ?: return state
    return "$state ｜ $last"
}

/**
 * 一键添加到桌面。
 *
 * 返回值不能全信：ColorOS 的桌面会把确认页开起来又立刻关掉，
 * 请求方拿到的仍然是 true，组件却没加上。所以失败与"加了没加上"都给同一句提示，
 * 让用户知道还有长按桌面这条路。
 */
private suspend fun pinWidget(context: Context, snackBar: SnackBar, request: suspend () -> Boolean) {
    val supported = runCatching {
        android.appwidget.AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported
    }.getOrDefault(false)
    if (!supported) {
        snackBar.show("当前桌面不支持一键添加，请长按桌面添加小组件")
        return
    }
    val ok = runCatching { request() }.getOrDefault(false)
    if (!ok) snackBar.show("无法添加，请长按桌面添加小组件")
}
