package click.erikaalk.cadence.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceFooter
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.dangerItem
import click.erikaalk.cadence.domain.PLAN_ORDER
import click.erikaalk.cadence.domain.PlanText
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.ui.Format
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoBottomSheet
import click.erikaalk.coloroskit.components.CoCard
import click.erikaalk.coloroskit.components.CoCardGroup
import click.erikaalk.coloroskit.components.CoCardPosition
import click.erikaalk.coloroskit.components.CoCheckBox
import click.erikaalk.coloroskit.components.CoCheckState
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoNumberPicker
import click.erikaalk.coloroskit.components.CoPanelTitleBar
import click.erikaalk.coloroskit.components.CoTextField
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.components.LocalCoBottomSheetClose
import click.erikaalk.coloroskit.tokens.CoTokens
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.launch

/** 课表和计划各自保留打开的面板。详情读最新内容，编辑始终以打开时的原文为准。 */
@Stable
class PlanSheetState : ViewModel() {
    var day by mutableStateOf<LocalDate?>(null)
    var detailId by mutableStateOf<String?>(null)
    internal var editor by mutableStateOf<PlanEditorState?>(null)

    fun add(date: LocalDate) {
        editor = PlanEditorState(null, date)
    }
}

/** 用户粘贴的原文可能超过输入上限，只在内存里跨屏幕旋转保留。 */
internal class PlanEditorState(val plan: PlanItem?, date: LocalDate) {
    val title = mutableStateOf(plan?.title.orEmpty())
    val note = mutableStateOf(plan?.note.orEmpty())
    val day = mutableStateOf(date)
    val timed = mutableStateOf(plan?.isTimed == true || plan?.unconfirmedTime != null)
    val start = mutableStateOf(plan?.start ?: plan?.unconfirmedTime ?: DEFAULT_START)
    val end = mutableStateOf(plan?.end ?: plan?.unconfirmedTime ?: DEFAULT_END)
    var closing = false
}

@Composable
fun PlanSheets(state: PlanSheetState, plans: List<PlanItem>) {
    state.day?.let { day ->
        PlanDaySheet(day, plans.filter { it.date == day }.sortedWith(PLAN_ORDER), state, onDismiss = { state.day = null })
    }
    state.detailId?.let { id ->
        val plan = plans.firstOrNull { it.id == id }
        if (plan != null) {
            PlanDetailSheet(plan, state, onDismiss = { state.detailId = null })
        } else {
            // 面板开着时这一项没了（别的应用删了），面板跟着关，记住的 ID 也清掉
            LaunchedEffect(id) { state.detailId = null }
        }
    }
    state.editor?.let { editor ->
        val original = editor.plan
        if (original != null && plans.none { it.id == original.id }) {
            LaunchedEffect(editor) { if (state.editor === editor) state.editor = null }
        } else {
            // 屏幕在退出动画中旋转时，已保存或取消的草稿也应关闭。
            DisposableEffect(editor) {
                onDispose { if (editor.closing && state.editor === editor) state.editor = null }
            }
            PlanEditorSheet(editor, onDismiss = { state.editor = null })
        }
    }
}

/** 列表里的一项：行首勾选，点这一行看详情。 */
@Composable
fun PlanRow(plan: PlanItem, position: CoCardPosition, state: PlanSheetState, showDate: Boolean = false) {
    val graph = LocalContext.current.graph
    CoListItem(
        plan.title,
        position,
        summary = listOfNotNull(if (showDate) Format.date(plan.date, LocalToday.current) else null, Format.planSummary(plan))
            .joinToString(" ｜ ")
            .takeIf { it.isNotEmpty() },
        leading = {
            CoCheckBox(
                if (plan.done) CoCheckState.On else CoCheckState.Off,
                onClick = { graph.scope.launch { graph.plans.setDone(plan.id, !plan.done) } },
            )
        },
        trailing = CoTrailing.Arrow,
        onClick = { state.detailId = plan.id },
    )
}

/** 这一天的全部计划：课表页点表头下面那一行打开。 */
@Composable
private fun PlanDaySheet(day: LocalDate, items: List<PlanItem>, state: PlanSheetState, onDismiss: () -> Unit) {
    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            Format.planDay(day, LocalToday.current),
            dismiss = CoBarAction("关闭", onClick = close, text = "关闭"),
            confirm = CoBarAction("添加计划", text = "添加", onClick = { state.add(day) }),
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            CardGroup {
                items.forEach { plan -> row { p -> PlanRow(plan, p, state) } }
            }
        }
    }
}

/** 一项计划的详情。勾选立即生效，所以左边是「关闭」；改内容进编辑面板。 */
@Composable
private fun PlanDetailSheet(plan: PlanItem, state: PlanSheetState, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    var confirmDelete by remember { mutableStateOf(false) }
    val today = LocalToday.current

    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            plan.title,
            dismiss = CoBarAction("关闭", onClick = close, text = "关闭"),
            confirm = CoBarAction("修改计划", text = "修改", onClick = { state.editor = PlanEditorState(plan, plan.date) }),
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            CardGroup(
                // 代价写清楚：改过之后它就不会再按新的安排动这一项了
                footer = plan.sourceName?.takeIf { plan.isFromApp }?.let { "改过或做完的计划，$it 不会再改动" },
            ) {
                fun value(title: String, text: String) = row { p ->
                    CoListItem(title, p, trailing = CoTrailing.Status(text, arrow = false))
                }
                row { p ->
                    CoListItem(
                        "已完成",
                        p,
                        trailing = CoTrailing.Switch(plan.done) { done -> graph.scope.launch { graph.plans.setDone(plan.id, done) } },
                    )
                }
                value("日期", Format.planDay(plan.date, today))
                value("时间", Format.planTime(plan) ?: "未定")
                plan.sourceName?.let { value("安排者", it) }
            }

            plan.note?.let { note ->
                Spacer(Modifier.height(CoTokens.List.groupTop))
                CoCard {
                    CadenceText(note, style = CadenceType.body, maxLines = Int.MAX_VALUE)
                }
            }

            Spacer(Modifier.height(CoTokens.List.groupTop))
            CoCardGroup { dangerItem("删除这项计划") { confirmDelete = true } }
        }
    }

    if (confirmDelete) {
        CoAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = "要删除“${plan.title}”吗？",
            message = "删除后无法恢复",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("删除", CoDialogButtonRole.Danger) {
                    // 面板马上就关，放在 App 级的作用域里，别删到一半被取消
                    graph.scope.launch { graph.plans.delete(plan.id) }
                    onDismiss()
                },
            ),
        )
    }
}

private enum class PickerTarget { DATE, START, END }

/** 添加或修改一项计划（面板，顶栏「取消 / 保存」）。[plan] 为 null 是新建，日期先落在 [date]。 */
@Composable
private fun PlanEditorSheet(editor: PlanEditorState, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val plan = editor.plan
    var title by editor.title
    var note by editor.note
    var day by editor.day
    var timed by editor.timed
    var start by editor.start
    var end by editor.end
    var titleError by rememberSaveable { mutableStateOf<String?>(null) }
    val noteError = "内容最多 ${PlanDraft.MAX_NOTE} 字".takeIf { note.trim().length > PlanDraft.MAX_NOTE }
    val timeError = "结束时间要晚于开始时间".takeIf { timed && !end.isAfter(start) }
    var picking by rememberSaveable { mutableStateOf<PickerTarget?>(null) }

    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            if (plan == null) "添加计划" else "修改计划",
            dismiss = CoBarAction("取消", onClick = { editor.closing = true; close() }, text = "取消"),
            confirm = CoBarAction("保存", text = "保存", onClick = {
                if (editor.closing) return@CoBarAction
                titleError = when {
                    title.isBlank() -> "请输入标题"
                    title.trim().length > PlanDraft.MAX_TITLE -> "标题最多 ${PlanDraft.MAX_TITLE} 字"
                    else -> null
                }
                if (titleError != null || noteError != null || timeError != null) return@CoBarAction
                val draft = PlanDraft(
                    title = title.trim(),
                    note = note.trim().takeIf { it.isNotEmpty() },
                    date = day,
                    start = start.takeIf { timed },
                    end = end.takeIf { timed },
                )
                editor.closing = true
                graph.scope.launch {
                    if (plan == null) graph.plans.add(draft)
                    else graph.plans.edit(plan.id, draft, plan.draft)
                }
                close()
            }),
        )
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
                CoTextField(
                    title,
                    { title = it; titleError = null },
                    label = "标题",
                    error = titleError,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                CoTextField(note, { note = it }, label = "内容（可不填）", singleLine = false, error = noteError)
            }
            CardGroup {
                row { p ->
                    CoListItem("日期", p, trailing = CoTrailing.Status(Format.planDay(day, LocalToday.current)), onClick = { picking = PickerTarget.DATE })
                }
                row { p ->
                    CoListItem("定时间", p, trailing = CoTrailing.Switch(timed) { timed = it })
                }
                if (timed) {
                    row { p ->
                        CoListItem("开始", p, trailing = CoTrailing.Status(PlanText.time(start)), onClick = { picking = PickerTarget.START })
                    }
                    row { p ->
                        CoListItem("结束", p, trailing = CoTrailing.Status(PlanText.time(end)), onClick = { picking = PickerTarget.END })
                    }
                }
            }
            timeError?.let {
                CadenceText(
                    it,
                    style = CadenceType.caption,
                    color = cadenceColors.error,
                    modifier = Modifier.padding(start = CadencePadding.text, end = CadencePadding.text, top = CadenceGap.inline),
                )
            }
            if (!timed) CadenceFooter("没定时间的计划显示在课表的星期下面")
        }
    }

    when (picking) {
        null -> Unit
        PickerTarget.DATE -> DatePickerDialog(day, onPick = { day = it }, onDismiss = { picking = null })
        PickerTarget.START -> TimePickerDialog("开始时间", start, onPick = { start = it }, onDismiss = { picking = null })
        PickerTarget.END -> TimePickerDialog("结束时间", end, onPick = { end = it }, onDismiss = { picking = null })
    }
}

/** 选日期：一个滚轮滚日子，从 [DATE_BEFORE] 天前到 [DATE_AFTER] 天后，已经排在更远的日子上也滚得到。 */
@Composable
private fun DatePickerDialog(current: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val today = LocalToday.current
    // 日期变化时更新“今天”等文字，保持滚轮选中的实际日期。
    val anchor = rememberSaveable { today }
    val range = remember(current) {
        val offset = (current.toEpochDay() - anchor.toEpochDay()).toInt()
        minOf(-DATE_BEFORE, offset)..maxOf(DATE_AFTER, offset)
    }
    var offset by rememberSaveable { mutableIntStateOf((current.toEpochDay() - anchor.toEpochDay()).toInt()) }
    CoAlertDialog(
        onDismissRequest = onDismiss,
        title = "日期",
        buttons = listOf(
            CoDialogButton("取消") {},
            CoDialogButton("完成", CoDialogButtonRole.Recommended) { onPick(anchor.plusDays(offset.toLong())) },
        ),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CoNumberPicker(
                value = offset,
                onValueChange = { offset = it },
                range = range,
                format = { Format.planDay(anchor.plusDays(it.toLong()), today) },
                modifier = Modifier.width(DATE_PICKER_WIDTH),
            )
        }
    }
}

/** 选时间：时、分两个滚轮，到头接着转。 */
@Composable
private fun TimePickerDialog(title: String, current: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    var hour by rememberSaveable { mutableIntStateOf(current.hour) }
    var minute by rememberSaveable { mutableIntStateOf(current.minute) }
    CoAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        buttons = listOf(
            CoDialogButton("取消") {},
            CoDialogButton("完成", CoDialogButtonRole.Recommended) { onPick(LocalTime.of(hour, minute)) },
        ),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CadenceGap.inline, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoNumberPicker(hour, { hour = it }, 0..23, wrap = true, format = { "%02d".format(it) })
            CadenceText(":", style = CadenceType.body)
            CoNumberPicker(minute, { minute = it }, 0..59, wrap = true, format = { "%02d".format(it) })
        }
    }
}

private val DEFAULT_START: LocalTime = LocalTime.of(19, 0)
private val DEFAULT_END: LocalTime = LocalTime.of(20, 30)
private const val DATE_BEFORE = 30
private const val DATE_AFTER = 180

/** 「11月30日 周一」在滚轮选中字号下要这么宽。 */
private val DATE_PICKER_WIDTH = 180.dp
