package click.erikaalk.cadence.ui.manual

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import click.erikaalk.cadence.data.ManualSessionDraft
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing
import click.erikaalk.cadence.designsystem.component.BannerTone
import click.erikaalk.cadence.designsystem.component.ChoiceRow
import click.erikaalk.cadence.designsystem.component.InlineBanner
import click.erikaalk.cadence.designsystem.component.SectionContent
import click.erikaalk.cadence.designsystem.component.SettingRow
import click.erikaalk.cadence.designsystem.component.SettingsSection
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.WeekSet
import kotlinx.coroutines.launch
import java.time.DayOfWeek

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** Android 的触控下限。 */
private val TOUCH_TARGET = 48.dp

private enum class WeekMode(val label: String) {
    EVERY("每周"), ODD("单周"), EVEN("双周"), CUSTOM("自定义")
}

private class SessionDraftState(
    day: DayOfWeek = DayOfWeek.MONDAY,
    start: Int = 1,
    end: Int = 2,
) {
    var day by mutableStateOf(day)

    // 文本才是唯一真相。只留 Int 的话，输入非法值时界面显示的和数据里存的会不一致，
    // 用户看着 61 保存出来却是 2 —— 真机上踩过。
    var startText by mutableStateOf(start.toString())
    var endText by mutableStateOf(end.toString())
    var mode by mutableStateOf(WeekMode.EVERY)
    var fromWeek by mutableStateOf("1")
    var toWeek by mutableStateOf("16")
    var custom by mutableStateOf("")
    var location by mutableStateOf("")
    var teacher by mutableStateOf("")

    fun weeks(): WeekSet {
        val from = fromWeek.toIntOrNull() ?: 1
        val to = toWeek.toIntOrNull() ?: 16
        return when (mode) {
            WeekMode.EVERY -> WeekSet.range(from, to)
            WeekMode.ODD -> WeekSet.odd(from, to)
            WeekMode.EVEN -> WeekSet.even(from, to)
            WeekMode.CUSTOM -> WeekSet.parse(custom)
        }
    }

    private fun period(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MAX_PERIOD }

    /** 校验不过返回 null，由调用方提示，不静默用一个旧值糊过去。 */
    fun toDraftOrNull(): ManualSessionDraft? {
        val s = period(startText) ?: return null
        val e = period(endText) ?: return null
        val w = weeks()
        if (w.isEmpty) return null
        return ManualSessionDraft(
            dayOfWeek = day,
            startPeriod = minOf(s, e),
            endPeriod = maxOf(s, e),
            weeks = w,
            teacher = teacher.trim().takeIf { it.isNotBlank() },
            location = location.trim().takeIf { it.isNotBlank() },
        )
    }

    companion object {
        const val MAX_PERIOD = 20
    }
}

/**
 * 新建手动课程。手动课程与教务课程是两个来源，
 * 教务同步时远端没有它也不会被删掉。
 *
 * 这是一整页表单，不是浮层里的小表单，所以直接铺在 canvas 上：
 * 输入框自己已经是控件，外面不再套一层圆角容器。
 */
@Composable
fun ManualCourseEditor(onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    val sessions = remember { mutableStateListOf(SessionDraftState()) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.canvas),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(CadenceSpacing.Padding.pageX),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onDismiss) { Text("取消", color = colors.text.secondary) }
                Text("添加课程", style = CadenceType.title, color = colors.text.primary)
                TextButton(
                    onClick = {
                        if (name.isBlank()) {
                            error = "课程名称不能为空"
                            return@TextButton
                        }
                        val drafts = sessions.map { it.toDraftOrNull() }
                        if (drafts.any { it == null }) {
                            error = "节次要在 1-20 之间，周次不能为空"
                            return@TextButton
                        }
                        scope.launch {
                            graph.repository.addManualCourse(
                                officialName = name.trim(),
                                displayName = displayName.trim().takeIf { it.isNotBlank() },
                                sessions = drafts.filterNotNull(),
                            )
                            graph.postCommit.onScheduleChanged()
                            onDismiss()
                        }
                    },
                ) { Text("保存", color = colors.accent.text) }
            }

            // 校验信息紧挨着触发它的那个动作，别放到页面最底下等人滚下去找
            error?.let {
                InlineBanner(
                    text = it,
                    tone = BannerTone.Error,
                    modifier = Modifier.padding(horizontal = CadenceSpacing.Padding.pageX),
                )
            }

            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = CadenceSpacing.space8),
            ) {
                SettingsSection(
                    title = "课程",
                    rows = listOf(
                        {
                            SectionContent {
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it; error = null },
                                    label = { Text("名称") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                        {
                            SectionContent {
                                OutlinedTextField(
                                    value = displayName,
                                    onValueChange = { displayName = it },
                                    label = { Text("显示名称") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                    ),
                )

                sessions.forEachIndexed { index, draft ->
                    SettingsSection(
                        title = "第 ${index + 1} 次上课",
                        rows = sessionRows(
                            draft = draft,
                            removable = sessions.size > 1,
                            onRemove = { sessions.removeAt(index) },
                        ),
                    )
                }

                SettingsSection(
                    modifier = Modifier.padding(top = CadenceSpacing.Gap.group),
                    rows = listOf(
                        {
                            SettingRow(
                                "再加一次上课",
                                onClick = { sessions.add(SessionDraftState()) },
                            )
                        },
                    ),
                )
            }
        }
    }
}

/**
 * 一次上课的那些行。返回 row 列表交给 [SettingsSection] 装进 Card——
 * 自己再包一层就成了 Card 套 Card。
 */
private fun sessionRows(
    draft: SessionDraftState,
    removable: Boolean,
    onRemove: () -> Unit,
): List<@Composable () -> Unit> = buildList {
    add { DayRow(draft) }
    add {
        SectionContent {
            Row(horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.control)) {
                NumberField("开始节次", draft.startText) { draft.startText = it }
                NumberField("结束节次", draft.endText) { draft.endText = it }
            }
        }
    }
    add { WeeksContent(draft) }
    add {
        SectionContent {
            Row(horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.control)) {
                PlainField("教室", draft.location, KeyboardType.Text) { draft.location = it }
                PlainField("教师", draft.teacher, KeyboardType.Text) { draft.teacher = it }
            }
        }
    }
    if (removable) {
        add { SettingRow("删除这次上课", destructive = true, onClick = onRemove) }
    }
}

/**
 * 星期是 7 个互斥项。7 个 chip 横排在 360dp 屏上每个只有 45dp 宽，够不到 48dp 的
 * 触控下限；纵向铺 7 行 Radio 又会让"三次上课"变成 21 行。所以走 Picker：
 * 一行显示当前值，点开在浮层里用 ChoiceRow 选。
 */
@Composable
private fun DayRow(draft: SessionDraftState) {
    val colors = cadenceColors
    var pickDay by remember { mutableStateOf(false) }

    SettingRow(
        title = "星期",
        value = DAY_NAMES[draft.day.value - 1],
        onClick = { pickDay = true },
    )

    if (pickDay) {
        AlertDialog(
            onDismissRequest = { pickDay = false },
            title = { Text("星期") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DAY_NAMES.forEachIndexed { i, label ->
                        val day = DayOfWeek.of(i + 1)
                        ChoiceRow(
                            label,
                            selected = draft.day == day,
                            onSelect = { draft.day = day; pickDay = false },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickDay = false }) { Text("取消", color = colors.accent.text) }
            },
            containerColor = colors.surfaceElevated,
        )
    }
}

@Composable
private fun WeeksContent(draft: SessionDraftState) {
    val colors = cadenceColors
    SectionContent {
        Text("周次", style = CadenceType.body, color = colors.text.primary)
        // 4 个互斥项、标签短、要直接比较：分段选择
        Row(
            Modifier.padding(top = CadenceSpacing.Gap.related),
            horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.inline),
        ) {
            WeekMode.entries.forEach { mode ->
                Chip(
                    label = mode.label,
                    selected = draft.mode == mode,
                    modifier = Modifier.weight(1f),
                    onClick = { draft.mode = mode },
                )
            }
        }
        if (draft.mode == WeekMode.CUSTOM) {
            OutlinedTextField(
                value = draft.custom,
                onValueChange = { draft.custom = it },
                label = { Text("周次") },
                placeholder = { Text("1-3,5,7-9") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.Gap.control),
            )
        } else {
            Row(
                Modifier.padding(top = CadenceSpacing.Gap.control),
                horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.control),
            ) {
                PlainField("从第几周", draft.fromWeek) { draft.fromWeek = it }
                PlainField("到第几周", draft.toWeek) { draft.toWeek = it }
            }
        }
    }
}

/**
 * 分段选择。2–4 个互斥项、标签短、需要直接比较时才用它。
 *
 * 选中态用 accent.subtle 加 accent.border，不是整块刷成品牌色——
 * 品牌色是染色剂不是油漆，一行实心蓝块会把整页的重心抢走。
 *
 * **未选中的那几个也有边框。** 它们只有一块 `fill.control` 底，对身下的 Card
 * 只有 1.19:1（深色 1.11:1），按全局 2.5「只有填充、没有边界，且填充与相邻 Surface
 * 不足 3:1 的控件不成立」，边界得由 `border` 画出来。
 */
@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .defaultMinSize(minHeight = TOUCH_TARGET)
            .cadenceFocusRing(interaction, CadenceRadius.smallShape)
            .clip(CadenceRadius.smallShape)
            .background(if (selected) colors.accent.subtle else colors.fill.control)
            .border(
                width = 1.dp,
                color = if (selected) colors.accent.border else colors.border,
                shape = CadenceRadius.smallShape,
            )
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = CadenceSpacing.Gap.related),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = CadenceType.secondary,
            color = if (selected) colors.accent.text else colors.text.primary,
        )
    }
}

@Composable
private fun RowScope.NumberField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onChange(input.filter { it.isDigit() }.take(2)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun RowScope.PlainField(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Number,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.weight(1f),
    )
}
