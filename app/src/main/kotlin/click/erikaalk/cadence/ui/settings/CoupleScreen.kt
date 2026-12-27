package click.erikaalk.cadence.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.CoupleSettings
import click.erikaalk.cadence.data.readPartnerText
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.ColorSwatches
import click.erikaalk.cadence.designsystem.component.CourseColorDot
import click.erikaalk.cadence.designsystem.component.actionItem
import click.erikaalk.cadence.designsystem.component.dangerItem
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.ui.rememberTimeAgo
import click.erikaalk.cadence.ui.LocalSnackBar
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoCardGroup
import click.erikaalk.coloroskit.components.CoCardRow
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoStepper
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.tokens.CoTokens
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 叠加颜色的三个槽。 */
private enum class CoupleColor(val label: String) { Mine("我的课"), Theirs("TA 的课"), Shared("一起上课") }

private enum class Transfer { Upload, Download, Import }

/**
 * 情侣课表（二级页）。
 *
 * 分组和顺序**照着轻屿课表那一页排**：已绑定的课表 → 坚果云 → 课表文件 → 显示。
 * 两个人对着两台手机核对设置是常事，这一页在两边长得不一样的话，「你那儿写的是几」得来回描述半天。
 * 仍然按状态收敛：没绑定时只有「连接」和「文件」两条路，绑定之后显示相关的才出现。
 */
@Composable
fun CoupleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val snackBar = LocalSnackBar.current
    val colors = cadenceColors

    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val partner by graph.couple.partner.collectAsStateWithLifecycle()
    val couple = settings.couple

    var showConnect by remember { mutableStateOf(false) }
    var transfer by remember { mutableStateOf<Transfer?>(null) }
    val busy = transfer != null
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<CoupleColor?>(null) }

    fun run(action: Transfer, block: suspend () -> String?, success: String) {
        if (transfer != null) return
        transfer = action
        scope.launch {
            val failure = block()
            transfer = null
            snackBar.show(failure ?: success)
        }
    }

    // 文件选择器按通用 JSON 类型追加扩展名，交换文件需要保留 .mikcb。
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.mikcb+json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val openedAt = graph.sync.restoreRevision
        if (graph.sync.awaitingSchedule) snackBar.show("正在同步教务课表，保存后自动导出文件")
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.Main.immediate) {
            val failure = runCatching {
                app.contentResolver.exportDocument(uri, graph.sync, openedAt, graph.couple::exportForPartner)
            }.getOrDefault("导出失败，请稍后重试")
            snackBar.show(failure ?: "已导出，把文件发给 TA 导入")
        }
    }

    // .mikcb 没有注册过 MIME，限定类型会让文件在选择器里变灰选不中
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        run(Transfer.Import, {
            graph.couple.importFromFile { context.contentResolver.readDocument(uri) { it.readPartnerText() } }
        }, "已导入 TA 的课表")
    }

    val scroll = rememberScrollState()
    CadencePage(title = "情侣课表", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            val bound = partner
            if (bound != null) {
                CardGroup {
                    row { p ->
                        CoListItem(
                            "在课表上显示",
                            p,
                            trailing = CoTrailing.Switch(couple.showOnTimetable) { on -> scope.launch { graph.settings.setCoupleShown(on) } },
                        )
                    }
                }
                // 课程数量摆出来，是为了一眼看出拉到的是不是空壳
                CardGroup(title = "TA 的课表") {
                    row { p -> CoListItem("名字", p, trailing = CoTrailing.Status(bound.name, arrow = false)) }
                    row { p ->
                        CoListItem("课程", p, trailing = CoTrailing.Status(bound.sessions.distinctBy { it.name }.size.toString(), arrow = false))
                    }
                    row { p ->
                        CoListItem(
                            "上次更新",
                            p,
                            trailing = CoTrailing.Status(
                                couple.updatedAt.takeIf { it > 0 }?.let { rememberTimeAgo(Instant.ofEpochMilli(it)) } ?: "未知",
                                arrow = false,
                            ),
                        )
                    }
                }
            }

            if (!couple.connected) {
                CardGroup(
                    title = "坚果云",
                    // 数据要离开手机：说清去哪、经不经过别人
                    footer = "两台手机在同一个坚果云目录里交换课表文件，不经过其他服务器。不连也能用，只是调课后要重新发一次文件。",
                ) {
                    row { p -> CoListItem("连接坚果云", p, trailing = CoTrailing.Arrow, enabled = !busy, onClick = { showConnect = true }) }
                }
            } else {
                // 两个文件名摆出来，是为了让两个人当场核对槽位有没有选重：选重了不报错，只是各自读回自己的课表
                CardGroup(title = "坚果云", footer = "TA 那边读取的应该正是我写入的那个文件") {
                    row { p -> CoListItem("账号", p, trailing = CoTrailing.Status(couple.webdavUser, arrow = false)) }
                    row { p ->
                        CoListItem(
                            "我写入",
                            p,
                            summary = graph.couple.myRemotePath(couple),
                            trailing = CoTrailing.Status("槽位 ${couple.slot}", arrow = false),
                        )
                    }
                    row { p ->
                        CoListItem(
                            "我读取",
                            p,
                            summary = graph.couple.partnerRemotePath(couple),
                            trailing = CoTrailing.Status("槽位 ${couple.partnerSlot}", arrow = false),
                        )
                    }
                    row { p ->
                        CoListItem("换账号或槽位", p, trailing = CoTrailing.Arrow, enabled = !busy, onClick = { showConnect = true })
                    }
                }
                Spacer(Modifier.height(CoTokens.List.groupTop))
                CoCardGroup {
                    actionItem(if (transfer == Transfer.Download) "正在拉取 TA 的课表…" else "拉取 TA 的课表", enabled = !busy) {
                        run(Transfer.Download, { graph.couple.pull() }, "已拉取 TA 的课表")
                    }
                    actionItem(if (transfer == Transfer.Upload) "正在上传我的课表…" else "上传我的课表", enabled = !busy) {
                        val revision = graph.sync.restoreRevision
                        run(Transfer.Upload, { graph.sync.uploadTo(graph.couple, revision) }, "已上传")
                    }
                }
            }

            CardGroup(title = "课表文件") {
                row { p -> CoListItem("导出我的课表给 TA", p, onClick = { exportLauncher.launch("cadence-课表.mikcb") }) }
                row { p ->
                    val label = if (transfer == Transfer.Import) "正在导入 TA 的课表…" else "导入 TA 的课表"
                    CoListItem(label, p, enabled = !busy, onClick = {
                        if (bound == null) importLauncher.launch(arrayOf("*/*")) else confirmImport = true
                    })
                }
            }

            if (bound != null) {
                // 程序自己一周都不猜，见 ActiveSessionResolver.partnerGrid
                CardGroup(title = "显示", footer = "周次按双方的开学日期自动对齐，对方的开学日期填错时才需要偏移") {
                    row { p ->
                        CoCardRow(p) {
                            Column(Modifier.weight(1f)) {
                                CadenceText("周次偏移", style = CoTokens.List.title.toTextStyle())
                                val offset = couple.weekOffset
                                if (offset != 0) {
                                    CadenceText(
                                        if (offset > 0) "TA 的课提前 $offset 周显示" else "TA 的课推迟 ${-offset} 周显示",
                                        style = CadenceType.secondary,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            CoStepper(
                                couple.weekOffset,
                                { scope.launch { graph.settings.setCoupleWeekOffset(it) } },
                                min = CoupleSettings.WEEK_OFFSETS.first,
                                max = CoupleSettings.WEEK_OFFSETS.last,
                            )
                        }
                    }
                    CoupleColor.entries.forEach { slot ->
                        row { p ->
                            val index = couple.colorOf(slot)
                            CoListItem(
                                slot.label,
                                p,
                                trailing = CoTrailing.Custom(arrow = true) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CadenceGap.inline)) {
                                        CadenceText(colors.courseName(index), style = CadenceType.secondary, color = colors.textSecondary)
                                        CourseColorDot(index)
                                    }
                                },
                                onClick = { picking = slot },
                            )
                        }
                    }
                }
            }

            if (couple.connected || bound != null) {
                Spacer(Modifier.height(CoTokens.List.groupTop))
                CoCardGroup {
                    if (couple.connected) dangerItem("断开坚果云", enabled = !busy) { confirmDisconnect = true }
                    if (bound != null) dangerItem("解除绑定", enabled = !busy) { confirmForget = true }
                }
            }
        }
    }

    if (showConnect) {
        CoupleConnectSheet(
            initial = couple,
            onDismiss = { showConnect = false },
            // 连上先跑一次，不然要等到下次打开 App 才有 TA 的课表
            onConnected = {
                val revision = graph.sync.restoreRevision
                val connection = graph.couple.connectionRevision
                val partnerAtConnect = graph.couple.partnerRevision
                run(Transfer.Upload, {
                    val upload = graph.sync.uploadTo(graph.couple, revision, connection)
                    transfer = Transfer.Download
                    val download = graph.couple.pull(partnerAtConnect)
                    when {
                        upload != null && download != null -> "已连接，上传和拉取均失败，请分别重试"
                        upload != null -> "已拉取 TA 的课表，我的课表未上传。$upload"
                        else -> download
                    }
                }, "已连接")
            },
        )
    }
    picking?.let { slot ->
        CoAlertDialog(
            onDismissRequest = { picking = null },
            title = slot.label,
            buttons = listOf(CoDialogButton("完成", CoDialogButtonRole.Recommended) {}),
        ) {
            ColorSwatches(
                selected = couple.colorOf(slot),
                onPick = { index ->
                    // 三个挑成一样也照存：用户自己的选择，网格上分不出来会自己改回去
                    val (my, theirs, shared) = when (slot) {
                        CoupleColor.Mine -> Triple(index, couple.partnerColor, couple.sharedColor)
                        CoupleColor.Theirs -> Triple(couple.myColor, index, couple.sharedColor)
                        CoupleColor.Shared -> Triple(couple.myColor, couple.partnerColor, index)
                    }
                    scope.launch { graph.settings.setCoupleColors(my, theirs, shared) }
                },
                modifier = Modifier.padding(horizontal = CoTokens.Dialog.paddingH),
            )
        }
    }
    if (confirmImport) {
        CoAlertDialog(
            onDismissRequest = { confirmImport = false },
            title = "要替换 TA 的课表吗？",
            message = "导入后，文件将替换本机保存的 TA 的课表，无法撤销。你的课表保持不变。",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("选择文件", CoDialogButtonRole.Danger) { importLauncher.launch(arrayOf("*/*")) },
            ),
        )
    }
    if (confirmDisconnect) {
        CoAlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = "要断开坚果云吗？",
            message = "TA 的课表会保留，只是不再自动拉取",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("断开", CoDialogButtonRole.Danger) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        graph.couple.disconnect()
                        snackBar.show("已断开坚果云")
                    }
                },
            ),
        )
    }
    if (confirmForget) {
        CoAlertDialog(
            onDismissRequest = { confirmForget = false },
            title = "要解除绑定吗？",
            message = "删除本机上的 TA 的课表并暂停自动拉取。坚果云保持连接，你的课表仍会上传。手动拉取或导入后恢复自动拉取。",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("解除绑定", CoDialogButtonRole.Danger) {
                    scope.launch {
                        graph.couple.forgetPartner()
                        snackBar.show("已解除绑定")
                    }
                },
            ),
        )
    }
}

private fun CoupleSettings.colorOf(slot: CoupleColor): Int = when (slot) {
    CoupleColor.Mine -> myColor
    CoupleColor.Theirs -> partnerColor
    CoupleColor.Shared -> sharedColor
}
