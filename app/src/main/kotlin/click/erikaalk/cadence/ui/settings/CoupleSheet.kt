package click.erikaalk.cadence.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.CoupleSettings
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceIconButton
import click.erikaalk.cadence.designsystem.component.ColorSwatches
import click.erikaalk.cadence.designsystem.component.PrimaryButton
import click.erikaalk.cadence.designsystem.component.SecondaryButton
import click.erikaalk.cadence.designsystem.component.SectionContent
import click.erikaalk.cadence.designsystem.component.SettingRow
import click.erikaalk.cadence.designsystem.component.SettingsSection
import click.erikaalk.cadence.designsystem.component.SwitchRow
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.PartnerSchedule
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val UPDATED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * 情侣课表。
 *
 * 分组和顺序**照着轻屿课表那一页排**：已绑定的课表 → 坚果云 → 课表文件 →
 * 在课表上显示 → 周次偏移 → 叠加颜色。两个人对着两台手机核对设置是常事，
 * 这一页在两边长得不一样的话，「你那儿写的是几」得来回描述半天。
 *
 * 仍然按状态收敛：没连接时只有「连接」这一件事可做，连上之后其余的才出现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoupleSheet(snackbar: SnackbarHostState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val settings by graph.settings.settings
        .collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val partner by graph.couple.partner.collectAsStateWithLifecycle()
    val couple = settings.couple

    var showConnect by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val body = graph.couple.exportForPartner(graph.repository.currentSchedule())
                context.contentResolver.openOutputStream(uri)?.use { it.write(body.toByteArray()) }
            }.onSuccess { snackbar.showSnackbar("已导出，发给 TA 就行") }
                .onFailure { snackbar.showSnackbar("导出失败：" + it.javaClass.simpleName) }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        // .mikcb 没有注册过 MIME，限定类型会让文件在选择器里变灰选不中
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull()
            if (text == null) {
                snackbar.showSnackbar("读不到这个文件")
                return@launch
            }
            snackbar.showSnackbar(graph.couple.importFromText(text) ?: "已导入 TA 的课表")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = CadenceSpacing.space8),
        ) {
            Column(
                Modifier.padding(
                    horizontal = CadenceSpacing.Padding.pageX,
                    vertical = CadenceSpacing.Gap.related,
                ),
            ) {
                Text("情侣课表", style = CadenceType.title, color = colors.text.primary)
                Text(
                    when {
                        partner != null -> "TA 的课会叠在我的课表上"
                        couple.connected -> "已连接坚果云，还没拉到 TA 的课表"
                        else -> "和用轻屿课表的 TA 交换课表，两边都能看到对方的课"
                    },
                    style = CadenceType.secondary,
                    color = colors.text.secondary,
                )
            }

            partner?.let { BoundSection(it, couple.updatedAt) }

            CloudSection(
                couple = couple,
                busy = busy,
                onConnect = { showConnect = true },
                onBusy = { busy = it },
                snackbar = snackbar,
            )

            FileSection(
                hasPartner = partner != null,
                onExport = { exportLauncher.launch("cadence-课表.mikcb") },
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                snackbar = snackbar,
            )

            if (partner != null) DisplaySection(couple)
        }
    }

    if (showConnect) {
        CoupleConnectDialog(
            onDismiss = { showConnect = false },
            onConnected = {
                // 连上先跑一次，不然要等到下次打开 App 才有 TA 的课表
                scope.launch {
                    graph.couple.push(graph.repository.currentSchedule())
                    val failure = graph.couple.pull()
                    snackbar.showSnackbar(failure ?: "已连接")
                }
            },
        )
    }
}

/** 已绑定的那份课表长什么样。课程数量摆出来，是为了一眼看出拉到的是不是空壳。 */
@Composable
private fun BoundSection(partner: PartnerSchedule, updatedAt: Long) {
    SettingsSection(
        card = false,
        title = "已绑定 TA 的课表",
        rows = listOf(
            { SettingRow("对方名称", value = partner.name) },
            {
                SettingRow(
                    "课程数量",
                    value = partner.sessions.distinctBy { it.name }.size.toString() + " 门",
                )
            },
            {
                SettingRow(
                    "上次更新",
                    value = if (updatedAt > 0) {
                        Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).format(UPDATED_AT)
                    } else {
                        "未知"
                    },
                )
            },
        ),
    )
}

/** 坚果云。两个文件名摆出来，是为了让两个人当场核对槽位有没有选重。 */
@Composable
private fun CloudSection(
    couple: CoupleSettings,
    busy: Boolean,
    onConnect: () -> Unit,
    onBusy: (Boolean) -> Unit,
    snackbar: SnackbarHostState,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()

    if (!couple.connected) {
        SettingsSection(
            card = false,
            title = "坚果云",
            footer = "不连坚果云也能用，只是每次调课都要重发一次文件。",
            rows = listOf {
                SectionContent { PrimaryButton("连接坚果云", onClick = onConnect) }
            },
        )
        return
    }

    SettingsSection(
        card = false,
        title = "坚果云",
        // 选重了不报错，只是各自读回自己的课表，事后极难想到是这儿的问题
        footer = "TA 那边读的应该正是我写入的那个文件。",
        rows = listOf(
            { SettingRow("已连接", value = couple.webdavUser) },
            {
                SettingRow(
                    "我写入",
                    subtitle = graph.couple.myRemotePath(couple),
                    value = "槽位 " + couple.slot,
                )
            },
            {
                SettingRow(
                    "我读取",
                    subtitle = graph.couple.partnerRemotePath(couple),
                    value = "槽位 " + couple.partnerSlot,
                )
            },
            {
                SectionContent {
                    Column(verticalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.control)) {
                        PrimaryButton(
                            if (busy) "同步中…" else "立即拉取 TA 的课表",
                            enabled = !busy,
                            onClick = {
                                onBusy(true)
                                scope.launch {
                                    val failure = graph.couple.pull()
                                    onBusy(false)
                                    snackbar.showSnackbar(failure ?: "已拉到 TA 的课表")
                                }
                            },
                        )
                        SecondaryButton(
                            "上传我的课表到坚果云",
                            enabled = !busy,
                            onClick = {
                                onBusy(true)
                                scope.launch {
                                    val failure = graph.couple.push(graph.repository.currentSchedule())
                                    onBusy(false)
                                    snackbar.showSnackbar(failure ?: "已上传")
                                }
                            },
                        )
                    }
                }
            },
            { SettingRow("换账号或槽位", onClick = onConnect) },
            {
                SettingRow(
                    "断开连接",
                    subtitle = "TA 的课表留着，只是不再自动拉取",
                    destructive = true,
                    onClick = {
                        scope.launch {
                            graph.couple.disconnect()
                            snackbar.showSnackbar("已断开，我自己的课表没有变化")
                        }
                    },
                )
            },
        ),
    )
}

/** 不走网盘的那条路，外加「解除绑定」。 */
@Composable
private fun FileSection(
    hasPartner: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    snackbar: SnackbarHostState,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()

    SettingsSection(
        card = false,
        title = "课表文件",
        footer = "坚果云连不上时的备用路子，缺点是调过课要重发一次。",
        rows = buildList {
            add { SettingRow("导出我的课表给 TA", onClick = onExport) }
            add { SettingRow("导入 TA 的课表", onClick = onImport) }
            if (hasPartner) {
                add {
                    SettingRow(
                        "解除绑定",
                        subtitle = "只丢掉 TA 的课表，坚果云连接不动",
                        destructive = true,
                        onClick = {
                            scope.launch {
                                graph.couple.forgetPartner()
                                snackbar.showSnackbar("已解除绑定")
                            }
                        },
                    )
                }
            }
        },
    )
}

/** 显示相关：开关、周次偏移、叠加颜色。三样都只在有 TA 的课表时才有意义。 */
@Composable
private fun DisplaySection(couple: CoupleSettings) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()

    SettingsSection(
        card = false,
        rows = listOf {
            SwitchRow(
                "在课表上显示",
                subtitle = "课表页右上角那个心也是这个开关",
                checked = couple.showOnTimetable,
                onCheckedChange = { on -> scope.launch { graph.settings.setCoupleShown(on) } },
            )
        },
    )

    SettingsSection(
        card = false,
        title = "周次偏移",
        // 程序自己一周都不猜，见 ActiveSessionResolver.partnerGrid
        footer = "按双方的开学日期自动对齐。对方那份填错了才用它挪。",
        rows = listOf {
            SectionContent {
                WeekOffsetRow(
                    offset = couple.weekOffset,
                    onChange = { scope.launch { graph.settings.setCoupleWeekOffset(it) } },
                )
            }
        },
    )

    SettingsSection(
        card = false,
        title = "叠加颜色",
        footer = "三个挑成一样的话，网格上就分不出谁的课了。",
        rows = listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.group)) {
                    ColorGroup(
                        label = "我的课",
                        selected = couple.myColor,
                        onPick = {
                            scope.launch {
                                graph.settings.setCoupleColors(it, couple.partnerColor, couple.sharedColor)
                            }
                        },
                    )
                    ColorGroup(
                        label = "TA 的课",
                        selected = couple.partnerColor,
                        onPick = {
                            scope.launch {
                                graph.settings.setCoupleColors(couple.myColor, it, couple.sharedColor)
                            }
                        },
                    )
                    ColorGroup(
                        label = "一起上课",
                        selected = couple.sharedColor,
                        onPick = {
                            scope.launch {
                                graph.settings.setCoupleColors(couple.myColor, couple.partnerColor, it)
                            }
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun ColorGroup(label: String, selected: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.related)) {
        Text(label, style = CadenceType.body, color = cadenceColors.text.primary)
        ColorSwatches(selected = selected, onPick = onPick)
    }
}

/**
 * 周次偏移。−/+ 各一个按钮，中间写当前值。
 *
 * 不用 [SettingRow]：那一行整行是一个语义单元（`mergeDescendants`），
 * 把两个按钮塞进它的 `trailing` 会被并成一个读屏节点，「减一周」「加一周」就点不到了。
 */
@Composable
private fun WeekOffsetRow(offset: Int, onChange: (Int) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.inline),
    ) {
        CadenceIconButton(
            icon = DesignR.drawable.ic_cadence_minus,
            contentDescription = "往前挪一周",
            onClick = { onChange(offset - 1) },
        )
        Text(
            when {
                offset == 0 -> "无偏移"
                offset > 0 -> "TA 的课往后挪 $offset 周"
                else -> "TA 的课往前挪 ${-offset} 周"
            },
            style = CadenceType.body,
            color = cadenceColors.text.primary,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        CadenceIconButton(
            icon = DesignR.drawable.ic_cadence_plus,
            contentDescription = "往后挪一周",
            onClick = { onChange(offset + 1) },
        )
    }
}
