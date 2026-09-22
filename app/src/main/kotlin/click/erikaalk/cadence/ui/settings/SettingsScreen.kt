package click.erikaalk.cadence.ui.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.BuildConfig
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.designsystem.CadenceBackdrop
import click.erikaalk.cadence.designsystem.LocalReducedMotion
import click.erikaalk.cadence.designsystem.component.CadenceHeader
import click.erikaalk.cadence.designsystem.component.CadencePageHeader
import click.erikaalk.cadence.designsystem.component.ChoiceRow
import click.erikaalk.cadence.designsystem.component.LocalTitleHandover
import click.erikaalk.cadence.designsystem.component.PageTitle
import click.erikaalk.cadence.designsystem.component.SettingRow
import click.erikaalk.cadence.designsystem.component.SettingsSection
import click.erikaalk.cadence.designsystem.component.SwitchRow
import click.erikaalk.cadence.designsystem.provideBackdrop
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.IcsExport
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.reminder.LiveUpdatePresenter
import click.erikaalk.cadence.sync.ForegroundSync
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

/**
 * [snackbar] 由根布局持有：Toast 要浮在悬浮导航之上（全局 2.5 的层叠顺序），
 * 而导航是根布局里画在页面之后的兄弟节点，宿主留在这一层会被它盖住。
 */
@Composable
fun SettingsScreen(
    backdrop: CadenceBackdrop,
    topInset: Dp,
    bottomInset: Dp,
    snackbar: SnackbarHostState,
    /** 这两个短决定弹窗住在根布局：它们的 Scrim 要盖住悬浮导航。 */
    onOpenCurrentWeek: () -> Unit,
    onOpenSemester: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()

    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val sources by graph.repository.observeSources()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)

    var showManualEditor by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showCoupleSheet by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }

    val partner by graph.couple.partner.collectAsStateWithLifecycle()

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

    val icsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val ics = IcsExport.build(graph.repository.currentSchedule())
                context.contentResolver.openOutputStream(uri)?.use { it.write(ics.toByteArray()) }
            }.onSuccess { snackbar.showSnackbar("已导出日历文件") }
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

    // 顶部页面导航的收起口径。大标题的上下边由 PageTitle 上报，材质看顶边、
    // 紧凑标题看中心、交接看同一个进度——三样东西一个来源，
    // 拆成两套算法就会在交接那一帧露出一层重影。
    val density = LocalDensity.current
    val reducedMotion = LocalReducedMotion.current
    // 这一页顶栏里没有返回键也没有操作图标，所以初值按 titleOnly 那一档给；
    // 真实高度由 onSizeChanged 量出来，系统字号放大时它会长高。
    var headerHeight by remember(topInset) {
        mutableStateOf(topInset + CadenceHeader.titleOnlyMinHeight)
    }
    val titleTopPx = remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val titleBottomPx = remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val reportTitleBounds = remember {
        { top: Float, bottom: Float ->
            titleTopPx.floatValue = top
            titleBottomPx.floatValue = bottom
        }
    }
    val headerBottomPx = with(density) { headerHeight.toPx() }
    val topInsetPx = with(density) { topInset.toPx() }
    val materialFadePx = with(density) { CadenceHeader.materialFade.toPx() }
    val followPx = with(density) { CadenceHeader.titleFollow.toPx() }
    // 紧凑标题槽位的中心：状态栏以下那段条的正中。字号放大时条会长高，它跟着走
    val slotCenterPx = topInsetPx + (headerBottomPx - topInsetPx) / 2f
    val materialAlpha = remember(headerBottomPx, materialFadePx) {
        { CadenceHeader.materialProgress(titleTopPx.floatValue, headerBottomPx, materialFadePx) }
    }
    val titleFollow = remember(slotCenterPx, followPx) {
        {
            CadenceHeader.followProgress(
                (titleTopPx.floatValue + titleBottomPx.floatValue) / 2f,
                slotCenterPx,
                followPx,
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 采样源只包页面内容：顶栏和悬浮导航都在它外面，否则材质会采到自己
        Box(Modifier.fillMaxSize().provideBackdrop(backdrop)) {
        CompositionLocalProvider(
            // 和顶栏那一份用同一个函数、同一个减少动态标志，两边差一点就会露出重影
            LocalTitleHandover provides {
                CadenceHeader.handoverProgress(titleFollow(), reducedMotion)
            },
        ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // 顶部留白由顶栏那一档给（这一页没有按钮，收到 48dp），不再另垫 pageY
                .padding(top = headerHeight, bottom = bottomInset),
        ) {
            PageTitle(text = "设置", onTitleBounds = reportTitleBounds)

            // ── 课表来源 ──
            val schoolSources = sources.filter { it.sourceType == SourceType.SCHOOL }
            SettingsSection(
                title = "课表来源",
                hasIcons = true,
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
                                icon = DesignR.drawable.ic_cadence_link,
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
                    add {
                        SettingRow(
                            "手动添加课程",
                            icon = DesignR.drawable.ic_cadence_plus,
                            // 打开的是整屏编辑器，不是就地执行的动作，所以给箭头
                            chevron = true,
                            onClick = { showManualEditor = true },
                        )
                    }
                },
            )

            schoolSources.filter { it.authState != AuthState.NOT_CONNECTED }.forEach { source ->
                SettingsSection(
                    // 只有一个来源时不重复学校名：上面那行已经写着"兰州大学 · 登录已失效"，
                    // 紧接着再来一个同名组标题，看着像出了什么错
                    title = if (schoolSources.size > 1) source.displayName else "登录与同步",
                    hasIcons = true,
                    rows = listOf(
                        {
                            SwitchRow(
                                "打开时同步",
                                icon = DesignR.drawable.ic_cadence_refresh,
                                checked = source.syncEnabled,
                                enabled = source.authState == AuthState.CONNECTED,
                                onCheckedChange = { on ->
                                    scope.launch { graph.repository.setSyncEnabled(source.id, on) }
                                },
                            )
                        },
                        {
                            SwitchRow(
                                "会话保活",
                                // 会话会离开手机，这是信任边界，代价必须写在开关上
                                subtitle = "把登录会话交给 cadence.erikaalk.click 定时碰，" +
                                    "能撑到当天午夜；教务每天零点清一次，之后仍要重新登录",
                                icon = DesignR.drawable.ic_cadence_clock,
                                checked = settings.keepAliveEnabled,
                                enabled = source.authState == AuthState.CONNECTED,
                                onCheckedChange = { on ->
                                    scope.launch {
                                        graph.settings.setKeepAliveEnabled(on)
                                        if (on) ForegroundSync.trigger(context)
                                    }
                                },
                            )
                        },
                        {
                            SettingRow(
                                "重新登录",
                                icon = DesignR.drawable.ic_cadence_login,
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
                                icon = DesignR.drawable.ic_cadence_logout,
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
                                icon = DesignR.drawable.ic_cadence_activity,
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
                hasIcons = true,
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
                            icon = DesignR.drawable.ic_cadence_calendar,
                            value = semester?.firstMonday?.toString() ?: "未设置",
                            onClick = onOpenSemester,
                        )
                    },
                    {
                        SettingRow(
                            "总周数",
                            icon = DesignR.drawable.ic_cadence_hash,
                            value = semester?.totalWeeks?.toString()?.plus(" 周") ?: "未设置",
                            onClick = onOpenSemester,
                        )
                    },
                    {
                        SettingRow(
                            "本周是第几周",
                            icon = DesignR.drawable.ic_cadence_calendar_check,
                            value = currentWeek?.let { "第 $it 周" } ?: "学期外",
                            enabled = semester != null,
                            onClick = onOpenCurrentWeek,
                        )
                    },
                ),
            )

            // ── 情侣课表 ──
            // 单独一屏：网盘、文件、显示开关三条路互不相干，摊在这一页会把它压垮。
            //
            // 组标题照给，哪怕组里只有一行：卡与卡之间的距离要全页一致，
            // 少一个组标题的那组会比别的挨得近一截，那是节奏坏了，不是"更紧凑"。
            // 标题和行不同名——组是这项功能，行是点进去要管的那个对象。
            val partnerName = partner?.name
            SettingsSection(
                title = "情侣课表",
                hasIcons = true,
                rows = listOf<@Composable () -> Unit> {
                    SettingRow(
                        "TA 的课表",
                        icon = DesignR.drawable.ic_cadence_heart_outline,
                        subtitle = when {
                            partnerName != null -> "已绑定「$partnerName」"
                            settings.couple.connected -> "已连接坚果云，还没拉到课表"
                            else -> "和用轻屿课表的 TA 交换课表"
                        },
                        chevron = true,
                        onClick = { showCoupleSheet = true },
                    )
                },
            )

            // ── 非本周课程 ──
            // 两行原来叫"非本周课程淡化""非本周课程隐藏"，前缀重复。
            // 同一信息只留一处：提到 Section 标题上，行里只写动作。
            SettingsSection(
                title = "非本周课程",
                hasIcons = true,
                rows = listOf(
                    {
                        ChoiceRow(
                            "淡化",
                            icon = DesignR.drawable.ic_cadence_eye,
                            selected = settings.offWeekMode == OffWeekMode.DIM,
                            onSelect = { scope.launch { graph.settings.setOffWeekMode(OffWeekMode.DIM) } },
                        )
                    },
                    {
                        ChoiceRow(
                            "隐藏",
                            icon = DesignR.drawable.ic_cadence_eye_off,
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
                hasIcons = true,
                footer = "上课前 30 分钟提醒；如果那时还在上一节课，改成上一节下课前 5 分钟。",
                rows = listOf(
                    {
                        SwitchRow(
                            "上课提醒",
                            icon = DesignR.drawable.ic_cadence_bell,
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
                            icon = DesignR.drawable.ic_cadence_phone,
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
                            icon = DesignR.drawable.ic_cadence_alarm,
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
                            icon = DesignR.drawable.ic_cadence_zap,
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
                            icon = DesignR.drawable.ic_cadence_settings,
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
                    {
                        // ColorOS 对没放开自启动的 App：进程一被清掉，闹钟就叫不醒它，
                        // 提醒只能等小组件刷新时顺带补上。这是系统策略，代码绕不过去，只能引导。
                        SettingRow(
                            "后台运行权限",
                            subtitle = "被清后台之后要靠自启动才收得到提醒。在耗电管理里把「自启动」和「后台运行」都允许。",
                            icon = DesignR.drawable.ic_cadence_battery,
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
                    },
                ),
            )

            // ── 小组件 ──
            SettingsSection(
                title = "小组件",
                hasIcons = true,
                rows = listOf(
                    {
                        SettingRow(
                            "下一节课",
                            icon = DesignR.drawable.ic_cadence_grid,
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
                            icon = DesignR.drawable.ic_cadence_list,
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
                hasIcons = true,
                footer = "导出内容不含登录信息。导入会覆盖当前全部课程。",
                rows = listOf(
                    {
                        SettingRow(
                            "导出到文件",
                            icon = DesignR.drawable.ic_cadence_download,
                            onClick = { exportLauncher.launch("cadence-课表.json") },
                        )
                    },
                    {
                        SettingRow(
                            "导出到日历",
                            // 说清导出的是什么，用户才知道该拿它去哪儿
                            subtitle = ".ics，可以导入手机日历",
                            icon = DesignR.drawable.ic_cadence_calendar_plus,
                            onClick = { icsLauncher.launch("cadence-课表.ics") },
                        )
                    },
                    {
                        SettingRow(
                            "从文件导入",
                            icon = DesignR.drawable.ic_cadence_upload,
                            onClick = { importLauncher.launch(arrayOf("application/json")) },
                        )
                    },
                ),
            )

            // ── 关于 ──
            SettingsSection(
                title = "关于",
                hasIcons = true,
                rows = listOf(
                    {
                        SettingRow(
                            "Cadence",
                            icon = DesignR.drawable.ic_cadence_info,
                            value = BuildConfig.VERSION_NAME,
                        )
                    },
                    {
                        SettingRow(
                            "开源协议",
                            icon = DesignR.drawable.ic_cadence_book,
                            value = "MIT",
                        )
                    },
                ),
            )
        }
        }
        }

        CadencePageHeader(
            title = "设置",
            materialAlpha = materialAlpha,
            titleFollow = titleFollow,
            backdrop = backdrop,
            topInset = topInset,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
        )
    }

    if (showManualEditor) {
        ManualCourseEditor(onDismiss = { showManualEditor = false })
    }
    if (showDiagnostics) {
        DiagnosticsDialog(onDismiss = { showDiagnostics = false })
    }
    if (showCoupleSheet) {
        CoupleSheet(snackbar = snackbar, onDismiss = { showCoupleSheet = false })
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
