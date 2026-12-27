package click.erikaalk.cadence.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.data.CoupleSettings
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceFooter
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.domain.TeachingWeeks
import click.erikaalk.cadence.domain.scheduleDescription
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.BuildConfig
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.cadence.ui.LocalSnackBar
import kotlinx.coroutines.Dispatchers
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoBottomSheet
import click.erikaalk.coloroskit.components.CoCard
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoNumberPicker
import click.erikaalk.coloroskit.components.CoPanelTitleBar
import click.erikaalk.coloroskit.components.CoChoiceItem
import click.erikaalk.coloroskit.components.CoTextField
import click.erikaalk.coloroskit.components.LocalCoBottomSheetClose
import click.erikaalk.coloroskit.tokens.CoTokens
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.TimeSource

// 保存打开时的学期，提交时才能区分用户编辑与同步期间的变化。
private val semesterSaver = listSaver<Semester?, Any?>(
    save = { semester ->
        if (semester == null) emptyList() else with(semester) {
            listOf(id, sourceId, remoteTermId, name, startDate.toEpochDay(), totalWeeks, active)
        }
    },
    restore = {
        Semester(
            id = it[0] as String,
            sourceId = it[1] as String,
            remoteTermId = it[2] as String?,
            name = it[3] as String,
            startDate = LocalDate.ofEpochDay(it[4] as Long),
            totalWeeks = it[5] as Int,
            active = it[6] as Boolean,
        )
    },
)

/**
 * 学期设置。教学周全靠它算。三个字段一起提交：面板顶栏「取消 / 完成」（全局 DESIGN.md 11.2），
 * 校验失败写在对应输入框下面。
 */
@Composable
fun SemesterSheet(onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()

    var loaded by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable(stateSaver = semesterSaver) { mutableStateOf<Semester?>(null) }
    var saving by remember { mutableStateOf(false) }
    var startDate by rememberSaveable { mutableStateOf("") }
    var totalWeeks by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var dateError by rememberSaveable { mutableStateOf<String?>(null) }
    var weeksError by rememberSaveable { mutableStateOf<String?>(null) }

    // 每次打开都重读一遍：上一次关掉之后用户可能同步过，界面上的值不该是旧的
    LaunchedEffect(Unit) {
        if (loaded) return@LaunchedEffect
        val current = graph.repository.activeSemester()
        original = current
        startDate = current?.firstMonday?.toString() ?: LocalDate.now().toString()
        totalWeeks = current?.totalWeeks?.toString() ?: CadenceGraph.DEFAULT_TOTAL_WEEKS.toString()
        name = current?.name ?: "当前学期"
        loaded = true
    }

    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            "学期",
            dismiss = CoBarAction("取消", onClick = close, text = "取消", enabled = !saving),
            confirm = CoBarAction("完成", text = "完成", enabled = loaded && !saving, onClick = {
                if (saving) return@CoBarAction
                val date = runCatching { LocalDate.parse(startDate.trim()) }.getOrNull()
                val weeks = totalWeeks.trim().toIntOrNull()
                dateError = "格式如 2026-09-07".takeIf { date == null }
                weeksError = "请输入 1～60".takeIf { weeks == null || weeks !in 1..60 }
                if (date == null || weeks == null || weeksError != null) return@CoBarAction
                if (!Semester.supports(date, weeks)) {
                    dateError = "学期超出系统日期范围"
                    return@CoBarAction
                }
                val initial = original
                val semesterName = if (name == initial?.name) name else name.trim().ifBlank { "当前学期" }
                if (initial != null && semesterName == initial.name &&
                    date == initial.firstMonday && weeks == initial.totalWeeks
                ) {
                    close()
                    return@CoBarAction
                }
                saving = true
                scope.launch {
                    val saved = withContext(NonCancellable) {
                        if (!graph.repository.saveSemester(initial, semesterName, date, weeks)) return@withContext false
                        if (date != initial?.firstMonday) graph.settings.confirmSemester(date)
                        graph.postCommit.onScheduleChanged()
                        true
                    }
                    if (saved) {
                        close()
                    } else {
                        dateError = "学期已变更，请重新打开设置"
                        saving = false
                    }
                }
            }),
        )
        if (!loaded) return@CoBottomSheet
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
                CoTextField(name, { name = it }, label = "名称")
                CoTextField(
                    startDate,
                    { startDate = it; dateError = null },
                    label = "开学日期",
                    error = dateError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                )
                CoTextField(
                    totalWeeks,
                    { totalWeeks = it; weeksError = null },
                    label = "总周数",
                    error = weeksError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
            }
            // 开学日期填的是第 1 周的哪一天都行，程序会取那一周的周一
            CadenceFooter("教学周从开学日期所在那一周的周一算起")
        }
    }
}

/**
 * 本周是第几周。选完反算开学日期。
 *
 * 教务系统上当前周次是直接写着的，开学日期却要自己往回数一遍——
 * 让用户填前者，错得少得多。首次启动那个"本周一"猜出来的开学日期
 * 就是这么错的：课程、教室、节次全对，整张表偏一周，很难自己看出来。
 *
 * 学期外（还没开学、或者已经放假）根本没有"本周是第几周"这个答案。
 * 硬让用户从列表里选一个，反算出来的开学日期只会更歪——真机上就差点这么把
 * 已经调对的 08-31 设回 08-24。这种时候转去改开学日期（[onPickDate]）。
 */
@Composable
fun CurrentWeekDialog(onDismiss: () -> Unit, onPickDate: () -> Unit) {
    val graph = LocalContext.current.graph
    val snackBar = LocalSnackBar.current

    val schedule by graph.uiSchedule.collectAsStateWithLifecycle()
    val current = schedule ?: return
    val semester = current.semester
    val today = LocalToday.current
    val shownWeek = remember(semester, today) {
        graph.repository.calendarResolver(semester).teachingWeekOf(today)
    }
    if (semester == null || shownWeek == null) {
        LaunchedEffect(Unit) { onPickDate() }
        return
    }

    // 教务同步可能扩展可选范围，保留用户正在校准的周次。
    var selected by rememberSaveable(semester.id, shownWeek) { mutableIntStateOf(shownWeek) }
    val week = if (selected in 1..semester.totalWeeks) selected else shownWeek
    CoAlertDialog(
        onDismissRequest = onDismiss,
        title = "本周是第几周",
        buttons = listOf(
            CoDialogButton("取消") {},
            CoDialogButton("完成", CoDialogButtonRole.Recommended) {
                // 点完库会接着调 onDismissRequest，这个弹窗随即离开组合、自己的作用域被取消；
                // 改开学日期和后处理链（不变量 10）不能跟着断，所以放在 App 级的作用域里
                val date = TeachingWeeks.firstMondayFor(today, week)
                graph.scope.launch {
                    if (!graph.repository.setSemesterStart(semester, date)) {
                        withContext(Dispatchers.Main) { snackBar.show("学期已变更，请重新核对本周周次") }
                        return@launch
                    }
                    graph.settings.confirmSemester(date)
                    if (date != semester.firstMonday) graph.postCommit.onScheduleChanged()
                }
            },
        ),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CoNumberPicker(
                value = week,
                onValueChange = { selected = it },
                range = 1..semester.totalWeeks,
                format = { "第 $it 周" },
                semanticLabel = "当前教学周",
                modifier = Modifier.width(WEEK_PICKER_WIDTH),
            )
        }
    }
}

@Composable
internal fun SyncChangesSheet(result: SyncOutcome.Applied, onDismiss: () -> Unit) {
    val updates = remember(result) { result.diff.updates() }
    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar("课表已更新", dismiss = CoBarAction("关闭", onClick = close, text = "关闭"))
        LazyColumn(contentPadding = PaddingValues(bottom = CadencePadding.listBottom)) {
            item {
                val pending = result.conflicts.size
                val count = "${result.diff.changeCount} 项变化，${result.diff.unchangedCourseCount} 门课未变"
                CadenceFooter(if (pending == 0) count else "$count，$pending 处改动待确认")
            }
            items(updates) { update ->
                Spacer(Modifier.height(CoTokens.List.groupTop))
                CoCard(contentPadding = PaddingValues(horizontal = CadencePadding.card, vertical = CadenceGap.group)) {
                    CadenceText(update.title, style = CadenceType.body, color = cadenceColors.textPrimary, maxLines = Int.MAX_VALUE)
                    for (line in update.lines) {
                        CadenceText(
                            line, style = CadenceType.secondary, color = cadenceColors.textSecondary,
                            modifier = Modifier.padding(top = CadenceGap.inline), maxLines = Int.MAX_VALUE,
                        )
                    }
                }
            }
        }
    }
}

/** 「第 19 周」在 20dp 的选中字号下要这么宽，库的默认 64dp 放不下。 */
private val WEEK_PICKER_WIDTH = 120.dp

/**
 * 解析诊断（设计需求 §42）。
 *
 * 展示课程和请求轨迹。调试包仅在本次诊断收到网页时保存私有副本。
 */
@Composable
fun DiagnosticsDialog(report: String, onDismiss: () -> Unit) {
    CoAlertDialog(
        onDismissRequest = onDismiss,
        title = "解析诊断",
        buttons = listOf(CoDialogButton("关闭") {}),
    ) {
        val lines = remember(report) { report.lines() }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = REPORT_MAX_HEIGHT),
            contentPadding = PaddingValues(horizontal = CoTokens.Dialog.paddingH),
        ) {
            items(lines) { line ->
                CadenceText(line, style = CadenceType.mono, color = cadenceColors.textPrimary, maxLines = Int.MAX_VALUE)
            }
        }
    }
}

/** 对话框是"打断一下"的尺寸，报告再长也自己滚，不顶满屏幕。 */
private val REPORT_MAX_HEIGHT = 360.dp

internal suspend fun buildReport(
    graph: CadenceGraph,
    filesDir: File,
    sourceId: String,
    onProgress: (String) -> Unit,
): String {
    var pageInfo = ""
    val requested = TimeSource.Monotonic.markNow()
    var waiting: Duration? = null
    var readStarted: Duration? = null
    var weeksStarted: Duration? = null
    var weeksFinished: Duration? = null
    var readProgress: String? = null
    val (result, lines, slowest, omitted, timedRequests) = ProviderLog.captureReport {
        graph.accounts.fetchSchedule(sourceId,
            onDiagnosticStart = {
                waiting = requested.elapsedNow()
                onProgress("正在验证登录…")
                if (BuildConfig.DEBUG) dumpPage(filesDir)
            },
            onScheduleRead = {
                readStarted = requested.elapsedNow()
                onProgress("正在读取课表…")
            },
            onDiagnosticPage = if (BuildConfig.DEBUG) { html -> pageInfo = dumpPage(filesDir, html) } else null,
            onPageProgress = { number ->
                readProgress = "尝试访问 $number 个网页入口"
                onProgress(pageReadStatus(number))
            },
            onWeekProgress = { completed, total ->
                readProgress = "已校验 $completed/$total 周"
                if (completed == 0) weeksStarted = requested.elapsedNow()
                if (completed == total) weeksFinished = requested.elapsedNow()
                onProgress(weekReadStatus(completed, total))
            },
        )
    }
    val queued = waiting ?: return describeSchedule(result)
    val elapsed = requested.elapsedNow()
    onProgress("正在生成诊断报告…")
    val reading = readStarted
    val authentication = (reading ?: elapsed) - queued
    val timing = buildString {
        appendLine("总耗时 ${elapsed.inWholeMilliseconds} 毫秒 · 已计时请求 $timedRequests 次")
        append("排队 ${queued.inWholeMilliseconds} 毫秒 · 登录准备与验证 ${authentication.inWholeMilliseconds} 毫秒")
        if (reading != null) {
            append("\n读取与解析 ${(elapsed - reading).inWholeMilliseconds} 毫秒")
            readProgress?.let { append(" · $it") }
            val start = weeksStarted
            val finish = weeksFinished
            if (start != null) {
                append("\n分周前准备 ${(start - reading).inWholeMilliseconds} 毫秒")
                append(" · 分周读取 ${((finish ?: elapsed) - start).inWholeMilliseconds} 毫秒")
                if (finish != null) append(" · 汇总与返回 ${(elapsed - finish).inWholeMilliseconds} 毫秒")
            }
        }
        if (slowest != null) append("\n最慢请求：$slowest")
    }
    return describeSchedule(result, timing) + trace(lines, omitted) + pageInfo
}

internal fun dumpPage(filesDir: File, html: String? = null): String {
    val file = File(filesDir, click.erikaalk.cadence.data.DIAGNOSTIC_PAGE)
    if (html == null) {
        java.nio.file.Files.deleteIfExists(file.toPath())
        return ""
    }
    file.writeText(html)
    return "\n\n页面副本：" + file.name + "（" + html.length + " 字符）"
}

/** 请求实际走到哪一步。只有 host + path，没有 query、没有 cookie。 */
private fun trace(lines: List<String>, omitted: Int): String {
    if (lines.isEmpty()) return ""
    val note = if (omitted > 0) "（已省略前 $omitted 条记录）" else ""
    return "\n\n请求轨迹$note\n" + lines.joinToString("\n") { "  " + it }
}

internal fun describeSchedule(result: ProviderResult<NormalizedSchedule>, timing: String? = null): String {
    return when (result) {
        is ProviderResult.Success -> {
            val schedule = result.value
            buildString {
                appendLine("解析成功")
                if (timing != null) appendLine(timing)
                val slots = schedule.courses.sumOf { it.sessions.size }
                appendLine("共 ${schedule.courses.size} 门课程，$slots 个上课时段")
                appendLine()
                schedule.courses.forEach { c ->
                    appendLine(c.officialName)
                    c.sessions.forEach { s ->
                        appendLine("  " + s.scheduleDescription())
                    }
                }
                if (schedule.courses.isEmpty()) {
                    appendLine("本学期没有课程。")
                }
            }
        }

        is ProviderResult.Failure -> when (val e = result.error) {
            is ProviderError.ParseFailed -> "${e.detail}。请核对学校课表，本地课表没有改动。"

            ProviderError.AuthExpired -> "登录已失效，请重新登录。"
            is ProviderError.Network -> e.scheduleMessage() + "。"
            is ProviderError.Server -> e.scheduleMessage() + "。"
            is ProviderError.Unknown -> e.detail
        } + timing?.let { "\n$it" }.orEmpty()
    }
}

/**
 * 连接坚果云，和对方的轻屿课表对上。多字段表单，面板顶栏「取消 / 连接」。
 *
 * 两台设备**必须选不同的槽位**：选同一个的后果不是报错，而是各自覆盖对方的文件、
 * 再把自己的课表当成"TA 的课表"读回来——看起来一切正常，只是两个人的课一模一样。
 * 所以这一项是显式选的，不给默认猜；后果写在它下面。
 */
@Composable
fun CoupleConnectSheet(initial: CoupleSettings, onDismiss: () -> Unit, onConnected: () -> Unit) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()

    var user by remember { mutableStateOf(initial.webdavUser) }
    var password by remember { mutableStateOf("") }
    var myName by remember { mutableStateOf(initial.myName) }
    var slot by remember(user.trim()) {
        mutableStateOf(initial.slot.takeIf { initial.connected && initial.webdavUser == user.trim() })
    }
    var busy by remember { mutableStateOf(false) }
    var userError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            "连接坚果云",
            dismiss = CoBarAction("取消", onClick = close, text = "取消", enabled = !busy),
            confirm = CoBarAction(if (busy) "正在连接" else "连接", text = if (busy) "正在连接…" else "连接", enabled = !busy && slot != null, onClick = {
                val selectedSlot = slot ?: return@CoBarAction
                userError = "请输入坚果云账号".takeIf { user.isBlank() }
                passwordError = "请输入应用密码".takeIf { password.isBlank() }
                if (userError != null || passwordError != null) return@CoBarAction
                busy = true
                failure = null
                scope.launch {
                    val result = graph.couple.connect(user, password, selectedSlot, myName)
                    busy = false
                    if (result != null) {
                        failure = result
                    } else {
                        onConnected()
                        close()
                    }
                }
            }),
        )
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
                CoTextField(
                    user,
                    { user = it; userError = null },
                    label = "坚果云账号（邮箱）",
                    error = userError,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                )
                CoTextField(
                    password,
                    { password = it; passwordError = null },
                    label = "应用密码",
                    error = passwordError,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                    visualTransformation = PasswordVisualTransformation(),
                )
                CoTextField(myName, { myName = it }, label = "我的名字（TA 那边看到的）", enabled = !busy)
            }
            // 不写这一句几乎必然填成登录密码，然后 401
            CadenceFooter("请在坚果云网页版“账户信息 → 安全选项”里生成应用密码")
            failure?.let {
                CadenceText(
                    it,
                    style = CadenceType.caption,
                    color = colors.error,
                    maxLines = 3,
                    modifier = Modifier.padding(start = CadencePadding.text, end = CadencePadding.text, top = CadenceGap.related),
                )
            }

            CadenceText(
                "我的槽位",
                style = CadenceType.groupTitle,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = CadencePadding.text, top = CoTokens.List.groupTop + CoTokens.List.categoryMarginV, bottom = CoTokens.List.categoryMarginV),
            )
            CoCard(contentPadding = PaddingValues(0.dp)) {
                Column {
                    for (number in 1..2) {
                        CoChoiceItem("$number 号", selected = slot == number, onClick = { slot = number },
                            enabled = !busy && user.isNotBlank())
                    }
                }
            }
            CadenceFooter("填写账号后请选择与对方不同的槽位，选成同一个会互相覆盖课表")
        }
    }
}
