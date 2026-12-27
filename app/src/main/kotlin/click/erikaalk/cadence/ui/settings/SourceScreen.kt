package click.erikaalk.cadence.ui.settings

import android.app.Activity
import click.erikaalk.cadence.ui.schoolServiceMessage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import click.erikaalk.cadence.NavigationViewModel
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.ScheduleProgress
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.dangerItem
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.WebSessionKeepAlive
import click.erikaalk.cadence.sync.ForegroundSync
import click.erikaalk.cadence.ui.LocalSnackBar
import click.erikaalk.cadence.ui.SubPage
import click.erikaalk.cadence.ui.detail.OverrideConflictSheet
import click.erikaalk.cadence.ui.login.LoginActivity
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoCardGroup
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一个教务来源的登录与同步（二级页，标题是学校名）。
 *
 * 会话保活会把会话发到手机以外的机器上，这是信任边界：说明写在那张卡的页脚上，写足去处和能撑多久
 * （全局 DESIGN.md 第 10 章：数据要离开设备必须写解释）。
 */
@Composable
fun SourceScreen(page: SubPage.Source, onBack: () -> Unit) {
    val sourceId = page.sourceId
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val snackBar = LocalSnackBar.current

    val sources by graph.uiSources.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val timetable by graph.uiTimetable.collectAsStateWithLifecycle()
    val running by graph.sync.running.collectAsStateWithLifecycle()
    val progress = running[sourceId]
    val syncing = progress != null
    var confirmLogout by remember { mutableStateOf(false) }
    val navigation = viewModel<NavigationViewModel>()
    var showConflicts by remember { mutableStateOf(false) }
    // 这个来源的课上、教务改了覆盖过的值的那几处。同步结果的 Snackbar 一闪就没，这一行一直挂到拿完主意
    val conflicts = timetable?.conflictsBySource?.get(sourceId).orEmpty()

    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) page.loginSucceeded()
        snackBar.show(if (result.resultCode == Activity.RESULT_OK) "已登录" else "登录未完成，没有保存会话")
    }

    val source = sources.firstOrNull { it.id == sourceId } ?: return
    val connected = source.authState == AuthState.CONNECTED
    val supportsKeepAlive = graph.registry[source.providerId]?.auth is WebSessionKeepAlive
    val status = sourceSummary(source)
    LaunchedEffect(page, source.lastSyncTime) { page.observeSuccess(source.lastSyncTime) }
    val failure = (page.result as? SyncOutcome.Failed)?.takeIf { connected && !syncing }
    val accountLogin by produceState(
        initialValue = graph.registry[source.providerId]?.account != null,
        source.id, source.authState, page.loginRevision,
    ) {
        val provider = graph.registry[source.providerId]
        value = provider?.account != null && withContext(Dispatchers.IO) {
            val saved = graph.authStore.webLoginSession(source.id)
            saved == null || provider.auth.extractSession(saved.cookies) == null
        }
    }
    val scroll = rememberScrollState()

    CadencePage(
        title = source.displayName,
        scrolledPx = { scroll.value.toFloat() },
        snap = scroll,
        onBack = onBack,
    ) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            Spacer(Modifier.height(CoTokens.List.groupTop))
            CoCardGroup {
                item(
                    if (failure == null) "立即同步" else "重试同步",
                    summary = if (failure == null) status else "$status\n上次手动同步失败，${describe(failure)}",
                    trailing = if (connected && progress != null) CoTrailing.Status(syncStatus(progress), arrow = false)
                        else CoTrailing.None,
                    enabled = connected && !syncing,
                    onClick = {
                        navigation.viewModelScope.launch {
                            page.observeSuccess(source.lastSyncTime)
                            navigation.sync(page, graph.sync::sync)
                        }
                    },
                )
                if (conflicts.isNotEmpty()) {
                    // 当前值只写数字（全局 DESIGN.md 第 9 章）
                    item("待确认的改动", trailing = CoTrailing.Status("${conflicts.size}"), onClick = { showConflicts = true })
                }
            }

            CardGroup(
                footer = when {
                    !supportsKeepAlive -> "开启后，打开应用时会检查教务课表是否需要更新。"
                    !accountLogin -> "开启后，网页会话会发给 cadence.erikaalk.click 定时访问教务，最晚保留到当天午夜。关闭后停止发送，已发送的会话仍可能持续到午夜。"
                    settings.keepAliveEnabled -> "旧版保活设置仍然开启。只有网页会话会发给 cadence.erikaalk.click，移动端登录无需保活。关闭后停止发送，已发送的会话仍可能持续到午夜。"
                    else -> "同步前使用本机加密凭据自动登录学校移动端服务。学校拒绝登录时，请重新输入账号密码。"
                },
            ) {
                row { p ->
                    CoListItem(
                        "打开时同步",
                        p,
                        trailing = CoTrailing.Switch(source.syncEnabled) { on ->
                            graph.repository.saveSyncPreference(scope, source.id, on)
                        },
                        enabled = connected,
                    )
                }
                if (supportsKeepAlive && showKeepAlive(accountLogin, settings.keepAliveEnabled)) row { p ->
                    CoListItem(
                        "会话保活",
                        p,
                        trailing = CoTrailing.Switch(settings.keepAliveEnabled) { on ->
                            graph.scope.launch {
                                graph.settings.setKeepAliveEnabled(on)
                                if (on) ForegroundSync.registerKeepAlive(context)
                            }
                        },
                        enabled = connected || settings.keepAliveEnabled,
                    )
                }
            }

            CardGroup {
                row { p ->
                    CoListItem("重新登录", p, trailing = CoTrailing.Arrow, onClick = {
                        loginLauncher.launch(LoginActivity.intent(context, source.providerId, fresh = true))
                    })
                }
                row { p ->
                    CoListItem("解析诊断", p, trailing = CoTrailing.Arrow, enabled = connected && !syncing, onClick = {
                        val filesDir = context.filesDir
                        page.startDiagnostic(navigation.viewModelScope) { progress ->
                            withContext(Dispatchers.IO) { buildReport(graph, filesDir, sourceId, progress) }
                        }
                    })
                }
            }

            Spacer(Modifier.height(CoTokens.List.groupTop))
            CoCardGroup { dangerItem("退出登录") { confirmLogout = true } }
        }
    }

    val result = page.result
    if (result is SyncOutcome.Applied && connected) {
        SyncChangesSheet(result) { page.result = null }
    } else if (result != null && (result !is SyncOutcome.Failed || !connected)) {
        LaunchedEffect(result) {
            page.result = null
            if (result !is SyncOutcome.Applied) snackBar.show(describe(result))
        }
    }
    if (confirmLogout) {
        CoAlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = "要退出登录吗？",
            message = "删除本机保存的学校账号、密码和会话。本地课表会保留，之后同步需要重新登录。",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("退出登录", CoDialogButtonRole.Danger) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        graph.accounts.logout(source.id)
                        coroutineContext.ensureActive()
                        snackBar.show("已退出登录")
                        onBack()
                    }
                },
            ),
        )
    }
    page.diagnostic?.let { diagnostic ->
        DiagnosticsDialog(diagnostic.text, onDismiss = page::dismissDiagnostic)
    }
    if (showConflicts) {
        OverrideConflictSheet(conflicts, onDismiss = { showConflicts = false })
    }
}

internal fun syncStatus(progress: ScheduleProgress): String = when (progress) {
    ScheduleProgress.Waiting -> "等待同步…"
    ScheduleProgress.Authenticating -> "正在验证登录…"
    ScheduleProgress.Reading -> "正在读取课表…"
    is ScheduleProgress.Page -> pageReadStatus(progress.number)
    is ScheduleProgress.Weeks -> weekReadStatus(progress.completed, progress.total)
    ScheduleProgress.Updating -> "正在更新课表…"
    ScheduleProgress.Refreshing -> "正在刷新提醒和小组件…"
}

internal fun pageReadStatus(number: Int) = "正在读取第 $number 个网页…"

internal fun weekReadStatus(completed: Int, total: Int) =
    if (completed == total) "正在汇总课表…" else "已读取 $completed/$total 周"

internal fun showKeepAlive(accountLogin: Boolean, enabled: Boolean) = enabled || !accountLogin

internal fun ProviderError.Network.scheduleMessage(): String =
    scheduleWeekPrefix(scheduleWeek) + if (timedOut) "教务请求超时，请稍后重试" else "无法连接学校，请检查网络"

private fun scheduleWeekPrefix(week: Int?) = week?.let { "读取第 $it 周时，" }.orEmpty()

internal fun ProviderError.Server.scheduleMessage(): String =
    scheduleWeekPrefix(scheduleWeek) + schoolServiceMessage()

private fun describe(outcome: SyncOutcome): String = when (outcome) {
    SyncOutcome.NoChanges -> "课表没有变化"
    is SyncOutcome.Applied -> "已更新 ${outcome.diff.changeCount} 项"
    SyncOutcome.AuthExpired -> "登录已失效，请重新登录"
    SyncOutcome.NotConnected -> "未登录"
    SyncOutcome.SessionChanged -> "登录状态已变更，本次同步已停止"
    SyncOutcome.ScheduleRestored -> "已保留导入的课表，本次同步已停止"
    is SyncOutcome.Failed -> when (val error = outcome.error) {
        is ProviderError.ParseFailed -> "${error.detail}。本地课表没有改动"
        is ProviderError.Network -> error.scheduleMessage() + "。本地课表没有改动"
        is ProviderError.Server -> error.scheduleMessage() + "。本地课表没有改动"
        ProviderError.AuthExpired -> "登录已失效，请重新登录"
        is ProviderError.Unknown -> "同步失败，本地课表没有改动"
    }
}
