package click.erikaalk.cadence.ui.manual

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.data.ManualSessionDraft
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.MenuRow
import click.erikaalk.cadence.designsystem.component.actionItem
import click.erikaalk.cadence.designsystem.component.dangerItem
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.WeekSet
import click.erikaalk.cadence.ui.LocalSnackBar
import click.erikaalk.cadence.ui.SubPage
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoCard
import click.erikaalk.coloroskit.components.CoCardGroup
import click.erikaalk.coloroskit.components.CoCardPosition
import click.erikaalk.coloroskit.components.CoCardRow
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoMenuItem
import click.erikaalk.coloroskit.components.CoSegmentedButton
import click.erikaalk.coloroskit.components.CoStepper
import click.erikaalk.coloroskit.components.CoTextField
import click.erikaalk.coloroskit.tokens.CoTokens
import java.time.DayOfWeek
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal enum class WeekMode(val label: String) {
    EVERY("每周"), ODD("单周"), EVEN("双周"), CUSTOM("自定义")
}

internal class SessionDraftState(private val totalWeeks: Int) {
    var day by mutableStateOf(DayOfWeek.MONDAY)
    var start by mutableIntStateOf(1)
    var end by mutableIntStateOf(2)
    var mode by mutableStateOf(WeekMode.EVERY)
    var fromWeek by mutableIntStateOf(1)
    var toWeek by mutableIntStateOf(totalWeeks)
    var custom by mutableStateOf("")
    /** 周次选出来是空的。自定义时写在输入框下面，单双周时写在这次上课那张卡下面。 */
    var weeksError by mutableStateOf<String?>(null)
    var location by mutableStateOf("")
    var teacher by mutableStateOf("")

    /** 动过任何一项。没动过的话「取消」直接走，不用问要不要放弃。 */
    val touched: Boolean
        get() = day != DayOfWeek.MONDAY || start != 1 || end != 2 || mode != WeekMode.EVERY ||
            fromWeek != 1 || toWeek != totalWeeks || custom.isNotBlank() || location.isNotBlank() || teacher.isNotBlank()

    fun weeks(): WeekSet {
        val from = minOf(fromWeek, toWeek)
        val to = maxOf(fromWeek, toWeek)
        return when (mode) {
            WeekMode.EVERY -> WeekSet.range(from, to)
            WeekMode.ODD -> WeekSet.odd(from, to)
            WeekMode.EVEN -> WeekSet.even(from, to)
            WeekMode.CUSTOM -> WeekSet.parseInput(custom)
        }
    }

    /** 校验不过返回 null，错误写在对应的输入框下面，不静默用一个旧值糊过去。 */
    fun toDraftOrNull(): ManualSessionDraft? {
        val w = weeks()
        if (w.isEmpty) {
            weeksError = when (mode) {
                WeekMode.CUSTOM -> "请输入 1～${WeekSet.MAX_WEEK} 周内的周次，如 1-3,5,7-9"
                else -> "这个范围里没有${mode.label}"
            }
            return null
        }
        return ManualSessionDraft(
            dayOfWeek = day,
            startPeriod = minOf(start, end),
            endPeriod = maxOf(start, end),
            weeks = w,
            teacher = teacher.trim().takeIf { it.isNotBlank() },
            location = location.trim().takeIf { it.isNotBlank() },
        )
    }
}

internal class ManualCourseDraft(val totalWeeks: Int) {
    val name = mutableStateOf("")
    val displayName = mutableStateOf("")
    val nameError = mutableStateOf<String?>(null)
    val sessions = mutableStateListOf(SessionDraftState(totalWeeks))
    val confirmDiscard = mutableStateOf(false)
    val saving = mutableStateOf(false)

    data class Duplicate(val first: Int, val repeated: Int)
    var duplicate by mutableStateOf<Duplicate?>(null)

    fun validatedSessions(): List<ManualSessionDraft>? {
        duplicate = null
        val drafts = sessions.map { it.toDraftOrNull() }
        if (drafts.any { it == null }) return null
        val valid = drafts.filterNotNull()
        val firstIndex = mutableMapOf<ManualSessionDraft, Int>()
        valid.forEachIndexed { index, draft ->
            // 每次生成的标识只用于入库，比较的是实际排课信息。
            val previous = firstIndex.putIfAbsent(draft.copy(id = ""), index)
            if (previous != null) {
                duplicate = Duplicate(previous, index)
                return null
            }
        }
        return valid
    }
}

/**
 * 添加手动课程（整页编辑器，二级页）。手动课程与教务课程是两个来源，
 * 教务同步时远端没有它也不会被删掉（不变量 5）。
 *
 * 顶栏左「取消」右「保存」，明确提交（全局 DESIGN.md 11.2）；有未保存的改动时，
 * 取消和系统返回都先问「要放弃当前修改吗？」（11.5）。节次和周次用步进器，不再让人手敲数字。
 */
@Composable
fun ManualCourseEditor(page: SubPage.ManualCourse, onDone: () -> Unit) {
    val graph = LocalContext.current.graph
    val snackBar = LocalSnackBar.current

    val loaded by produceState(page.draft, page) {
        if (page.draft == null) {
            val weeks = graph.repository.activeSemester()?.totalWeeks ?: CadenceGraph.DEFAULT_TOTAL_WEEKS
            page.draft = ManualCourseDraft(weeks)
        }
        value = page.draft
    }
    val form = loaded ?: return
    var name by form.name
    var displayName by form.displayName
    var nameError by form.nameError
    val totalWeeks = form.totalWeeks
    val sessions = form.sessions
    var confirmDiscard by form.confirmDiscard
    var saving by form.saving

    fun cancel() {
        if (saving) return
        val dirty = name.isNotBlank() || displayName.isNotBlank() || sessions.size > 1 || sessions.any { it.touched }
        if (dirty) confirmDiscard = true else onDone()
    }

    fun save() {
        nameError = "请输入课程名称".takeIf { name.isBlank() }
        // 每一次上课都要校验一遍，错误各自标在自己那里，不在第一个错处就停
        val drafts = form.validatedSessions() ?: return
        if (nameError != null || saving) return
        saving = true
        graph.scope.launch(Dispatchers.Main.immediate) {
            val result = runCatching {
                graph.repository.addManualCourse(
                    officialName = name.trim(),
                    displayName = displayName.trim().takeIf { it.isNotBlank() },
                    sessions = drafts,
                )
            }
            if (result.isFailure) {
                saving = false
                snackBar.show("保存失败，请稍后重试")
                return@launch
            }
            graph.postCommit.onScheduleChanged()
            snackBar.show("已添加")
            onDone()
        }
    }

    BackHandler { cancel() }

    val scroll = rememberScrollState()
    CadencePage(
        title = "添加课程",
        scrolledPx = { scroll.value.toFloat() },
        largeTitle = false,
        navigation = CoBarAction("取消", text = "取消", enabled = !saving, onClick = ::cancel),
        actions = listOf(CoBarAction("保存", text = "保存", enabled = !saving, onClick = ::save)),
    ) { padding ->
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(padding)) {
            Spacer(Modifier.height(CoTokens.List.groupTop))
            CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
                CoTextField(
                    name,
                    { name = it; nameError = null },
                    label = "课程名称",
                    error = nameError,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                CoTextField(displayName, { displayName = it }, label = "显示名称（可不填）")
            }

            sessions.forEachIndexed { index, draft ->
                key(draft) {
                    SessionGroup(
                        title = "第 ${index + 1} 次上课",
                        draft = draft,
                        maxPeriod = graph.defaultPeriods.maxPeriod,
                        onRemove = if (sessions.size > 1) ({ sessions.remove(draft) }) else null,
                    )
                }
            }

            Spacer(Modifier.height(CoTokens.List.groupTop))
            CoCardGroup { actionItem("再加一次上课") { sessions.add(SessionDraftState(totalWeeks)) } }
        }
    }

    form.duplicate?.let { duplicate ->
        val repeated = duplicate.repeated + 1
        CoAlertDialog(
            onDismissRequest = { form.duplicate = null },
            title = "上课安排重复",
            message = "第 $repeated 次上课与第 ${duplicate.first + 1} 次完全相同。",
            buttons = listOf(
                CoDialogButton("继续编辑") {},
                CoDialogButton("删除第 $repeated 次", CoDialogButtonRole.Danger) {
                    sessions.removeAt(duplicate.repeated)
                },
            ),
        )
    }
    if (confirmDiscard) {
        CoAlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = "要放弃当前修改吗？",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("放弃修改", CoDialogButtonRole.Danger) { onDone() },
            ),
        )
    }
}

/** 一次上课：星期、节次、周次一张卡，教室和教师一张卡；删除排在最后（第 8 章）。 */
@Composable
private fun SessionGroup(title: String, draft: SessionDraftState, maxPeriod: Int, onRemove: (() -> Unit)?) {
    CardGroup(title = title) {
        row { p ->
            MenuRow(
                "星期",
                p,
                value = DAY_NAMES[draft.day.value - 1],
                items = DAY_NAMES.mapIndexed { i, label ->
                    val day = DayOfWeek.of(i + 1)
                    CoMenuItem(label, checked = draft.day == day) { draft.day = day }
                },
            )
        }
        row { p ->
            StepperRow("开始节次", p, draft.start, 1..maxPeriod) {
                draft.start = it
                draft.end = maxOf(draft.end, it)
            }
        }
        row { p ->
            StepperRow("结束节次", p, draft.end, 1..maxPeriod) {
                draft.end = it
                draft.start = minOf(draft.start, it)
            }
        }
        // 4 个互斥项、标签短、要直接比较：分段按钮
        row { p ->
            CoCardRow(p) {
                CoSegmentedButton(
                    items = WeekMode.entries.map { it.label },
                    selectedIndex = draft.mode.ordinal,
                    onSelect = { draft.mode = WeekMode.entries[it]; draft.weeksError = null },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (draft.mode == WeekMode.CUSTOM) {
            row { p ->
                CoCardRow(p) {
                    CoTextField(
                        draft.custom,
                        { draft.custom = it; draft.weeksError = null },
                        label = "周次，如 1-3,5,7-9",
                        error = draft.weeksError,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            row { p -> StepperRow("从第几周", p, draft.fromWeek, 1..WeekSet.MAX_WEEK) {
                draft.fromWeek = it
                draft.toWeek = maxOf(draft.toWeek, it)
                draft.weeksError = null
            } }
            row { p -> StepperRow("到第几周", p, draft.toWeek, 1..WeekSet.MAX_WEEK) {
                draft.toWeek = it
                draft.fromWeek = minOf(draft.fromWeek, it)
                draft.weeksError = null
            } }
        }
    }
    // 单双周选出空集（比如只选了第 2 周又要单周）：步进器没有地方写错误，写在卡片下面，和输入框的错误同一个样子
    draft.weeksError?.takeIf { draft.mode != WeekMode.CUSTOM }?.let {
        CadenceText(
            it,
            style = CadenceType.caption,
            color = cadenceColors.error,
            modifier = Modifier.padding(start = CadencePadding.text, end = CadencePadding.text, top = CadenceGap.inline),
        )
    }
    // 输入框自己带下划线，放进卡片行会和行间分割线叠成两道，所以单独一张卡（同顶上课程名称那张）
    Spacer(Modifier.height(CadenceGap.group))
    CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
        CoTextField(draft.location, { draft.location = it }, label = "教室")
        CoTextField(draft.teacher, { draft.teacher = it }, label = "教师")
    }
    if (onRemove != null) {
        Spacer(Modifier.height(CadenceGap.group))
        CoCardGroup { dangerItem("删除这次上课", onClick = onRemove) }
    }
}

@Composable
private fun StepperRow(title: String, position: CoCardPosition, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    CoCardRow(position) {
        CadenceText(title, style = CoTokens.List.title.toTextStyle(), modifier = Modifier.weight(1f))
        CoStepper(value, onChange, min = range.first, max = range.last)
    }
}
