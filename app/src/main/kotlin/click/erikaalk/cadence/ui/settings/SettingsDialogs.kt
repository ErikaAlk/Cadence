package click.erikaalk.cadence.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.CadenceGraph
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.designsystem.CadenceBackdrop
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.component.CadenceDialog
import click.erikaalk.cadence.designsystem.component.ChoiceRow
import click.erikaalk.cadence.designsystem.component.PrimaryButton
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.TeachingWeeks
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.provider.ProviderDebug
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderResult
import java.io.File
import click.erikaalk.cadence.provider.lzu.LzuProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

/**
 * 学期设置。教学周全靠它算，所以放在设置页显眼位置。
 *
 * 走双层材质的短决定弹窗（[CadenceDialog]）：三个字段一个保存，没有第二条路。
 * 取消由标题行那个 × 承担，不再单独排一个按钮——两个并排的文字按钮里
 * 「取消」和「保存」看着一样重，用户得读完才知道该点哪个。
 */
@Composable
fun SemesterDialog(visible: Boolean, backdrop: CadenceBackdrop, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()

    var startDate by remember { mutableStateOf("") }
    var totalWeeks by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    // 每次打开都重读一遍：上一次关掉之后用户可能同步过，界面上的值不该是旧的
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        val current = graph.repository.activeSemester()
        startDate = current?.firstMonday?.toString() ?: LocalDate.now().toString()
        totalWeeks = current?.totalWeeks?.toString() ?: CadenceGraph.DEFAULT_TOTAL_WEEKS.toString()
        name = current?.name ?: "当前学期"
        error = null
    }

    CadenceDialog(visible = visible, onDismiss = onDismiss, title = "学期", backdrop = backdrop) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.Gap.control),
        )
        OutlinedTextField(
            value = startDate,
            onValueChange = { startDate = it; error = null },
            label = { Text("开学日期 2026-09-07") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.space2),
        )
        OutlinedTextField(
            value = totalWeeks,
            onValueChange = { totalWeeks = it; error = null },
            label = { Text("总周数") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.space2),
        )
        error?.let {
            Text(
                it,
                style = CadenceType.secondary,
                color = colors.semantic.error.text,
                modifier = Modifier.padding(top = CadenceSpacing.space2),
            )
        }
        PrimaryButton(
            text = "保存",
            modifier = Modifier.padding(top = CadenceSpacing.Gap.group),
            onClick = {
                val date = runCatching { LocalDate.parse(startDate.trim()) }.getOrNull()
                val weeks = totalWeeks.trim().toIntOrNull()
                if (date == null) {
                    error = "日期格式应为 2026-09-07"
                    return@PrimaryButton
                }
                if (weeks == null || weeks !in 1..60) {
                    error = "总周数应在 1 到 60 之间"
                    return@PrimaryButton
                }
                scope.launch {
                    val current = graph.repository.activeSemester()
                    graph.repository.setActiveSemester(
                        Semester(
                            id = current?.id ?: UUID.randomUUID().toString(),
                            sourceId = current?.sourceId ?: "local",
                            remoteTermId = current?.remoteTermId,
                            name = name.trim().ifBlank { "当前学期" },
                            startDate = date,
                            totalWeeks = weeks,
                            active = true,
                        ),
                    )
                    graph.settings.setSemesterConfirmed(true)
                    graph.postCommit.onScheduleChanged()
                    onDismiss()
                }
            },
        )
    }
}

/**
 * 本周是第几周。选完反算开学日期。
 *
 * 教务系统上当前周次是直接写着的，开学日期却要自己往回数一遍——
 * 让用户填前者，错得少得多。首次启动那个"本周一"猜出来的开学日期
 * 就是这么错的：课程、教室、节次全对，整张表偏一周，很难自己看出来。
 */
@Composable
fun CurrentWeekDialog(visible: Boolean, backdrop: CadenceBackdrop, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()

    val schedule by graph.repository.observeSchedule()
        .collectAsStateWithLifecycle(initialValue = null)
    val current = schedule
    val semester = current?.semester
    val today = LocalDate.now()
    val shownWeek = remember(current) {
        current?.let { ActiveSessionResolver(it).teachingWeekOf(today) }
    }

    // 学期外（还没开学、或者已经放假）根本没有"本周是第几周"这个答案。
    // 硬让用户从列表里选一个，反算出来的开学日期只会更歪——真机上就差点这么把
    // 已经调对的 08-31 设回 08-24。这种时候直接改日期。
    if (semester == null || shownWeek == null) {
        SemesterDialog(visible = visible, backdrop = backdrop, onDismiss = onDismiss)
        return
    }

    CadenceDialog(
        visible = visible,
        onDismiss = onDismiss,
        title = "本周是第几周",
        backdrop = backdrop,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = WEEK_LIST_MAX_HEIGHT)
                .verticalScroll(rememberScrollState()),
        ) {
            (1..semester.totalWeeks).forEach { week ->
                ChoiceRow(
                    "第 $week 周",
                    selected = week == shownWeek,
                    onSelect = {
                        scope.launch {
                            graph.repository.setActiveSemester(
                                semester.copy(
                                    startDate = TeachingWeeks.firstMondayFor(today, week),
                                ),
                            )
                            graph.settings.setSemesterConfirmed(true)
                            graph.postCommit.onScheduleChanged()
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

/**
 * 周次列表最多这么高，超了自己滚。
 *
 * 面板是短决定弹窗，不该长成半页——19 周就是 19 行 48dp，不封顶会顶到屏幕两端。
 * 封顶之后弹窗仍然是"打断一下"的尺寸，滚动条也告诉用户下面还有。
 */
private val WEEK_LIST_MAX_HEIGHT = 320.dp

/**
 * 解析诊断（设计需求 §42）。
 *
 * 只显示**结构信息**——找到几张表、认出几个星期列、解析出几门课、
 * 每门课的星期节次。**不显示 cookie，也不保存整页 HTML。**
 * 学校页面改版之后，这里是第一现场。
 */
@Composable
fun DiagnosticsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val colors = cadenceColors
    var report by remember { mutableStateOf("正在读取课表页面…") }

    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.IO) { buildReport(graph, context.filesDir) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("解析诊断") },
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .clip(CadenceRadius.smallShape)
                    .background(colors.surfaceSunken)
                    .border(0.5.dp, colors.separator.subtle, CadenceRadius.smallShape)
                    .padding(CadenceSpacing.space3),
            ) {
                Text(report, style = CadenceType.mono, color = colors.text.primary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", color = colors.accent.text) } },
        containerColor = colors.surfaceElevated,
        modifier = Modifier.padding(vertical = 24.dp),
    )
}

private suspend fun buildReport(graph: CadenceGraph, filesDir: File): String {
    val providerId = LzuProvider.PROVIDER_ID
    val provider = graph.registry[providerId] ?: return "没有找到 Provider"
    val session = graph.authStore.load(providerId) ?: return "还没有登录"

    ProviderLog.clearRecent()
    val report = describe(provider.fetchSchedule(session))
    return report + trace() + dumpPage(filesDir)
}

/**
 * debug 构建里把抓到的课表页存一份到 App 私有目录，方便对着真实 HTML 改解析器。
 * 页面上有学号姓名，所以只落私有目录，也只有 debug 构建会记（见 [ProviderDebug]）。
 */
private fun dumpPage(filesDir: File): String {
    val html = ProviderDebug.lastPageHtml ?: return ""
    return runCatching {
        val file = File(filesDir, "last-schedule.html")
        file.writeText(html)
        "\n\n页面副本：" + file.name + "（" + html.length + " 字符）"
    }.getOrElse { "" }
}

/** 请求实际走到哪一步。只有 host + path，没有 query、没有 cookie。 */
private fun trace(): String {
    val lines = ProviderLog.recent()
    if (lines.isEmpty()) return ""
    return "\n\n请求轨迹：\n" + lines.joinToString("\n") { "  " + it }
}

private fun describe(result: ProviderResult<NormalizedSchedule>): String {
    return when (result) {
        is ProviderResult.Success -> {
            val schedule = result.value
            buildString {
                appendLine("解析成功")
                appendLine("课程数：" + schedule.courses.size)
                appendLine()
                schedule.courses.take(20).forEach { c ->
                    appendLine(c.officialName)
                    c.sessions.forEach { s ->
                        appendLine(
                            "  周" + s.dayOfWeek.value +
                                " 第" + s.startPeriod + "-" + s.endPeriod + "节" +
                                " " + s.weeks.format() + "周" +
                                " " + s.location.orEmpty() +
                                " " + s.teacher.orEmpty(),
                        )
                    }
                }
                if (schedule.courses.isEmpty()) {
                    appendLine("页面能认出来，但这个学期没有课程。")
                }
            }
        }

        is ProviderResult.Failure -> when (val e = result.error) {
            is ProviderError.ParseFailed -> "页面结构不认识：" + e.detail + "\n\n" +
                "学校可能改版了。把这条信息发给开发者，改 LzuScheduleParser 即可。"

            ProviderError.AuthExpired -> "登录已失效，请重新登录。"
            is ProviderError.Network -> "网络不通：" + e.detail
            is ProviderError.Server -> "学校服务器返回 " + e.code
            is ProviderError.Unknown -> "未知错误：" + e.detail
        }
    }
}

/**
 * 连接坚果云，和对方的轻屿课表对上。
 *
 * 两台设备**必须选不同的槽位**：选同一个的后果不是报错，而是各自覆盖对方的文件、
 * 再把自己的课表当成"TA 的课表"读回来——看起来一切正常，只是两个人的课一模一样。
 * 所以这一项是显式选的，不给默认猜。
 */
@Composable
fun CoupleConnectDialog(onDismiss: () -> Unit, onConnected: () -> Unit) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()

    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var myName by remember { mutableStateOf("") }
    var slot by remember { mutableStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val current = graph.settings.current().couple
        user = current.webdavUser
        myName = current.myName
        slot = current.slot
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("连接坚果云") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "密码用坚果云「账户信息 → 安全选项 → 添加应用密码」生成的那串，不是账号密码。",
                    style = CadenceType.secondary,
                    color = colors.text.secondary,
                    modifier = Modifier.padding(bottom = CadenceSpacing.space3),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it; error = null },
                    label = { Text("坚果云账号（邮箱）") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("应用密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.space2),
                )
                OutlinedTextField(
                    value = myName,
                    onValueChange = { myName = it },
                    label = { Text("我的名字（TA 那边看到的）") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.space2),
                )
                Text(
                    "两个人必须选不同的槽位，选重了会互相覆盖课表。",
                    style = CadenceType.secondary,
                    color = colors.text.secondary,
                    modifier = Modifier.padding(top = CadenceSpacing.space3),
                )
                ChoiceRow("我是 1 号", selected = slot == 1, enabled = !busy, onSelect = { slot = 1 })
                ChoiceRow("我是 2 号", selected = slot == 2, enabled = !busy, onSelect = { slot = 2 })
                error?.let {
                    Text(
                        it,
                        style = CadenceType.secondary,
                        color = colors.semantic.error.text,
                        modifier = Modifier.padding(top = CadenceSpacing.space2),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (user.isBlank() || password.isBlank()) {
                        error = "账号和应用密码都要填"
                        return@TextButton
                    }
                    busy = true
                    scope.launch {
                        val failure = graph.couple.connect(user, password, slot, myName)
                        busy = false
                        if (failure != null) {
                            error = failure
                            return@launch
                        }
                        onConnected()
                        onDismiss()
                    }
                },
            ) { Text(if (busy) "连接中…" else "连接", color = colors.accent.text) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        containerColor = colors.surfaceElevated,
    )
}
