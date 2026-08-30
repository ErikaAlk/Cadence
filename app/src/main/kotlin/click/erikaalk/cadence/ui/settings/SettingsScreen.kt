package click.erikaalk.cadence.ui.settings

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.BuildConfig
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.ChoiceRow
import click.erikaalk.cadence.designsystem.component.SettingRow
import click.erikaalk.cadence.designsystem.component.SettingsSection
import click.erikaalk.cadence.designsystem.component.SwitchRow
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.reminder.LiveUpdatePresenter
import click.erikaalk.cadence.ui.login.LoginActivity
import androidx.glance.appwidget.GlanceAppWidgetManager
import click.erikaalk.cadence.ui.manual.ManualCourseEditor
import click.erikaalk.cadence.widget.NextClassWidgetReceiver
import click.erikaalk.cadence.widget.TodayWidgetReceiver
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SYNC_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun SettingsScreen(topInset: Dp, bottomInset: Dp) {
    val context = LocalContext.current
    val graph = context.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val sources by graph.repository.observeSources()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)

    var showManualEditor by remember { mutableStateOf(false) }
    var showSemesterEditor by remember { mutableStateOf(false) }
    var showCurrentWeek by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }

    // 登录页只有真的拿到会话才 setResult(RESULT_OK)。不看 resultCode 的话，
    // 用户中途返回、或者认证链断在半路，也会被告知"已连接"。
    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK) {
                snackbar.showSnackbar("已连接，可以同步了")
            } else {
                snackbar.showSnackbar("没有登录成功，会话没保存")
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = graph.backup.export()
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            }.onSuccess { snackbar.showSnackbar("已导出") }
                .onFailure { snackbar.showSnackbar("导出失败：" + it.javaClass.simpleName) }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                    ?: error("读不到文件")
                graph.backup.import(json)
                graph.postCommit.onScheduleChanged()
            }.onSuccess { snackbar.showSnackbar("已导入") }
                .onFailure { snackbar.showSnackbar("导入失败，本地课表未改动") }
        }
    }

    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = topInset)
                .verticalScroll(rememberScrollState())
                .padding(bottom = bottomInset),
        ) {
            Text(
                "设置",
                style = CadenceType.pageTitle,
                color = colors.text.primary,
                modifier = Modifier.padding(
                    start = CadenceSpacing.Padding.pageX,
                    end = CadenceSpacing.Padding.pageX,
                    top = CadenceSpacing.Padding.pageY,
                    // 页面标题到首个 Section 固定 32；SectionHeader 自己已经带了 gap.section
                    bottom = CadenceSpacing.pageTitleToSection - CadenceSpacing.Gap.section,
                ),
            )

            // ── 课表来源 ──
            val schoolSources = sources.filter { it.sourceType == SourceType.SCHOOL }
            SettingsSection(
                title = "课表来源",
                footer = if (schoolSources.any { it.authState == AuthState.CONNECTED }) {
                    "点学校名立即同步。"
                } else {
                    "点学校名在学校自己的页面登录。Cadence 不保存账号密码，只保留同步用的会话。"
                },
                rows = buildList<@Composable () -> Unit> {
                    schoolSources.forEach { source ->
                        add {
                            SettingRow(
                                title = source.displayName,
                                subtitle = sourceSubtitle(source),
                                value = if (syncing) "同步中" else null,
                                onClick = {
                                    if (source.authState == AuthState.CONNECTED) {
                                        syncing = true
                                        scope.launch {
                                            val outcome = graph.sync.sync(source.id)
                                            syncing = false
                                            snackbar.showSnackbar(describe(outcome))
                                        }
                                    } else {
                                        loginLauncher.launch(
                                            LoginActivity.intent(context, source.providerId),
                                        )
                                    }
                                },
                            )
                        }
                    }
                    add { SettingRow("手动添加课程", onClick = { showManualEditor = true }) }
                },
            )

            schoolSources.filter { it.authState != AuthState.NOT_CONNECTED }.forEach { source ->
                SettingsSection(
                    // 只有一个来源时不重复学校名：上面那行已经写着"兰州大学 · 登录已失效"，
                    // 紧接着再来一个同名组标题，看着像出了什么错
                    title = if (schoolSources.size > 1) source.displayName else "登录与同步",
                    rows = listOf(
                        {
                            SwitchRow(
                                "打开时同步",
                                checked = source.syncEnabled,
                                enabled = source.authState == AuthState.CONNECTED,
                                onCheckedChange = { on ->
                                    scope.launch { graph.repository.setSyncEnabled(source.id, on) }
                                },
                            )
                        },
                        {
                            SettingRow(
                                "重新登录",
                                onClick = {
                                    loginLauncher.launch(
                                        LoginActivity.intent(context, source.providerId, fresh = true),
                                    )
                                },
                            )
                        },
                        {
                            SettingRow(
                                "退出登录",
                                destructive = true,
                                onClick = {
                                    scope.launch {
                                        graph.authStore.clear(source.id)
                                        graph.repository
                                            .setAuthState(source.id, AuthState.NOT_CONNECTED)
                                        snackbar.showSnackbar("已退出登录，本地课表保留")
                                    }
                                },
                            )
                        },
                        {
                            SettingRow(
                                "解析诊断",
                                enabled = source.authState == AuthState.CONNECTED,
                                onClick = { showDiagnostics = true },
                            )
                        },
                    ),
                )
            }

            // ── 学期 ──
            val semester = schedule?.semester
            val currentWeek = remember(schedule) {
                schedule?.let { ActiveSessionResolver(it).teachingWeekOf(LocalDate.now()) }
            }
            SettingsSection(
                title = "学期",
                footer = if (settings.semesterConfirmed) {
                    "教学周从开学日期所在周的周一算起。周次不对时先看这里。"
                } else {
                    // 猜出来的开学日期错了整张表一起偏一周，这条必须写足
                    "开学日期还是首次启动时猜的，没核对过。和教务系统对一下当前周次，" +
                        "差一周的话整张课表都会错开。"
                },
                rows = listOf(
                    {
                        SettingRow(
                            "开学日期",
                            value = semester?.firstMonday?.toString() ?: "未设置",
                            onClick = { showSemesterEditor = true },
                        )
                    },
                    {
                        SettingRow(
                            "总周数",
                            value = semester?.totalWeeks?.toString()?.plus(" 周") ?: "未设置",
                            onClick = { showSemesterEditor = true },
                        )
                    },
                    {
                        SettingRow(
                            "本周是第几周",
                            value = currentWeek?.let { "第 $it 周" } ?: "学期外",
                            enabled = semester != null,
                            onClick = { showCurrentWeek = true },
                        )
                    },
                ),
            )

            // ── 非本周课程 ──
            // 两行原来叫"非本周课程淡化""非本周课程隐藏"，前缀重复。
            // 同一信息只留一处：提到 Section 标题上，行里只写动作。
            SettingsSection(
                title = "非本周课程",
                rows = listOf(
                    {
                        ChoiceRow(
                            "淡化",
                            selected = settings.offWeekMode == OffWeekMode.DIM,
                            onSelect = { scope.launch { graph.settings.setOffWeekMode(OffWeekMode.DIM) } },
                        )
                    },
                    {
                        ChoiceRow(
                            "隐藏",
                            selected = settings.offWeekMode == OffWeekMode.HIDE,
                            onSelect = { scope.launch { graph.settings.setOffWeekMode(OffWeekMode.HIDE) } },
                        )
                    },
                ),
            )

            // ── 提醒 ──
            val liveSupported = Build.VERSION.SDK_INT >= LiveUpdatePresenter.LIVE_UPDATE_SDK
            val liveAllowed = remember { LiveUpdatePresenter(context).isAvailable() }
            val exactOk = remember { graph.reminders.canScheduleExact() }
            SettingsSection(
                title = "提醒",
                footer = "上课前 30 分钟提醒；如果那时还在上一节课，改成上一节下课前 5 分钟。",
                rows = listOf(
                    {
                        SwitchRow(
                            "上课提醒",
                            checked = settings.remindersEnabled,
                            onCheckedChange = { on ->
                                scope.launch {
                                    graph.settings.setRemindersEnabled(on)
                                    graph.reminders.reschedule()
                                }
                            },
                        )
                    },
                    {
                        SwitchRow(
                            "流体云",
                            subtitle = when {
                                !liveSupported -> "当前系统不支持，用普通通知"
                                !liveAllowed -> "系统未允许实时通知，会以普通通知显示"
                                else -> null
                            },
                            checked = settings.liveUpdateEnabled,
                            enabled = settings.remindersEnabled && liveSupported,
                            onCheckedChange = { on ->
                                scope.launch {
                                    graph.settings.setLiveUpdateEnabled(on)
                                    graph.reminders.reschedule()
                                }
                            },
                        )
                    },
                    {
                        SwitchRow(
                            "准点提醒",
                            // 关掉的后果要写足，这是"提醒会不准"这类必须说清的提示
                            subtitle = "关掉后提醒可能晚十几分钟",
                            checked = settings.punctualReminders,
                            enabled = settings.remindersEnabled,
                            onCheckedChange = { on ->
                                scope.launch {
                                    graph.settings.setPunctualReminders(on)
                                    graph.reminders.reschedule()
                                }
                            },
                        )
                    },
                    {
                        SettingRow(
                            "精确闹钟",
                            value = if (exactOk) "已允许" else "去开启",
                            enabled = !exactOk,
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    context.startActivity(
                                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM),
                                    )
                                }
                            },
                        )
                    },
                    {
                        SettingRow(
                            "系统流体云设置",
                            enabled = liveSupported,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(LiveUpdatePresenter.ACTION_PROMOTION_SETTINGS)
                                            .putExtra(
                                                "android.provider.extra.APP_PACKAGE",
                                                context.packageName,
                                            ),
                                    )
                                }
                            },
                        )
                    },
                ),
            )

            // ── 小组件 ──
            SettingsSection(
                title = "小组件",
                rows = listOf(
                    {
                        SettingRow(
                            "下一节课",
                            value = "添加到桌面",
                            onClick = {
                                scope.launch {
                                    pinWidget(context, snackbar) {
                                        GlanceAppWidgetManager(context)
                                            .requestPinGlanceAppWidget(NextClassWidgetReceiver::class.java)
                                    }
                                }
                            },
                        )
                    },
                    {
                        SettingRow(
                            "今日课程",
                            value = "添加到桌面",
                            onClick = {
                                scope.launch {
                                    pinWidget(context, snackbar) {
                                        GlanceAppWidgetManager(context)
                                            .requestPinGlanceAppWidget(TodayWidgetReceiver::class.java)
                                    }
                                }
                            },
                        )
                    },
                ),
            )

            // ── 数据 ──
            SettingsSection(
                title = "数据",
                footer = "导出内容不含登录信息。导入会覆盖当前全部课程。",
                rows = listOf(
                    { SettingRow("导出到文件", onClick = { exportLauncher.launch("cadence-课表.json") }) },
                    {
                        SettingRow(
                            "从文件导入",
                            onClick = { importLauncher.launch(arrayOf("application/json")) },
                        )
                    },
                ),
            )

            // ── 关于 ──
            SettingsSection(
                title = "关于",
                rows = listOf(
                    { SettingRow("Cadence", value = BuildConfig.VERSION_NAME) },
                    { SettingRow("开源协议", value = "MIT") },
                ),
            )
        }

        // Snackbar 必须浮在滚动内容之外：放进 Column 里会被滚出屏幕，
        // 结果就是同步失败、导入失败这些提示用户根本看不到。
        SnackbarHost(
            snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = CadenceSpacing.Padding.pageX)
                .padding(bottom = bottomInset),
        )
    }

    if (showManualEditor) {
        ManualCourseEditor(onDismiss = { showManualEditor = false })
    }
    if (showCurrentWeek) {
        CurrentWeekDialog(onDismiss = { showCurrentWeek = false })
    }
    if (showSemesterEditor) {
        SemesterDialog(onDismiss = { showSemesterEditor = false })
    }
    if (showDiagnostics) {
        DiagnosticsDialog(onDismiss = { showDiagnostics = false })
    }
}

private fun sourceSubtitle(source: ScheduleSource): String {
    val state = when (source.authState) {
        AuthState.CONNECTED -> "已登录"
        AuthState.AUTH_EXPIRED -> "登录已失效"
        AuthState.NOT_CONNECTED -> "未登录"
        AuthState.NOT_REQUIRED -> "无需登录"
    }
    val last = source.lastSyncTime?.let { "上次同步 " + SYNC_TIME.format(it) } ?: "从未同步"
    return "$state · $last"
}

private fun describe(outcome: SyncOutcome): String = when (outcome) {
    SyncOutcome.NoChanges -> "课表没有变化"
    is SyncOutcome.Applied -> outcome.diff.summaryLines(limit = 2).joinToString("；").ifBlank { "已更新" }
    SyncOutcome.AuthExpired -> "登录已失效，请重新登录"
    SyncOutcome.NotConnected -> "还没有登录"
    is SyncOutcome.Failed -> "同步失败，本地课表保持不变"
}

/**
 * 一键添加到桌面。
 *
 * 返回值不能全信：ColorOS 的桌面会把确认页开起来又立刻关掉，
 * 请求方拿到的仍然是 true，组件却没加上。所以失败与"加了没加上"都给同一句提示，
 * 让用户知道还有长按桌面这条路。
 */
private suspend fun pinWidget(
    context: android.content.Context,
    snackbar: SnackbarHostState,
    request: suspend () -> Boolean,
) {
    val supported = runCatching {
        android.appwidget.AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported
    }.getOrDefault(false)
    if (!supported) {
        snackbar.showSnackbar("当前桌面不支持一键添加，请长按桌面添加小组件")
        return
    }
    val ok = runCatching { request() }.getOrDefault(false)
    if (!ok) snackbar.showSnackbar("桌面拒绝了添加，请长按桌面添加小组件")
}
