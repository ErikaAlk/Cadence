package click.erikaalk.cadence.ui.manual

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import click.erikaalk.cadence.data.ManualSessionDraft
import click.erikaalk.cadence.designsystem.CadenceShape
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.GroupFooter
import click.erikaalk.cadence.designsystem.InsetGroup
import click.erikaalk.cadence.designsystem.SectionCaption
import click.erikaalk.cadence.designsystem.SettingRow
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.WeekSet
import kotlinx.coroutines.launch
import java.time.DayOfWeek

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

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
                .background(colors.background),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(CadenceSpacing.l),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onDismiss) { Text("取消", color = colors.labelSecondary) }
                Text("添加课程", style = CadenceType.sectionTitle, color = colors.label)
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
                ) { Text("保存", color = colors.accent) }
            }

            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadenceSpacing.xxl)) {
                SectionCaption("课程")
                Column(Modifier.padding(horizontal = CadenceSpacing.l)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("显示名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.s),
                    )
                }

                sessions.forEachIndexed { index, draft ->
                    SectionCaption("第 ${index + 1} 次上课")
                    SessionEditor(draft)
                    if (sessions.size > 1) {
                        InsetGroup(
                            listOf(
                                {
                                    SettingRow(
                                        "删除这次上课",
                                        destructive = true,
                                        onClick = { sessions.removeAt(index) },
                                    )
                                },
                            ),
                            modifier = Modifier.padding(top = CadenceSpacing.s),
                        )
                    }
                }

                InsetGroup(
                    listOf(
                        {
                            SettingRow(
                                "再加一次上课",
                                onClick = { sessions.add(SessionDraftState()) },
                            )
                        },
                    ),
                    modifier = Modifier.padding(top = CadenceSpacing.l),
                )

                error?.let { GroupFooter(it) }
            }
        }
    }
}

@Composable
private fun SessionEditor(draft: SessionDraftState) {
    val colors = cadenceColors
    InsetGroup(
        listOf(
            {
                Column(Modifier.padding(CadenceSpacing.l)) {
                    Text("星期", style = CadenceType.body, color = colors.label)
                    Row(
                        Modifier.fillMaxWidth().padding(top = CadenceSpacing.s),
                        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.xs),
                    ) {
                        DAY_NAMES.forEachIndexed { i, label ->
                            val day = DayOfWeek.of(i + 1)
                            val selected = draft.day == day
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(CadenceShape.control))
                                    .background(if (selected) colors.accent else colors.fill)
                                    .clickable { draft.day = day }
                                    .padding(vertical = CadenceSpacing.s),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label.removePrefix("周"),
                                    style = CadenceType.footnote,
                                    color = if (selected) colors.onAccent else colors.label,
                                )
                            }
                        }
                    }
                }
            },
            {
                Row(
                    Modifier.fillMaxWidth().padding(CadenceSpacing.l),
                    horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.m),
                ) {
                    NumberField("开始节次", draft.startText) { draft.startText = it }
                    NumberField("结束节次", draft.endText) { draft.endText = it }
                }
            },
            {
                Column(Modifier.padding(CadenceSpacing.l)) {
                    Text("周次", style = CadenceType.body, color = colors.label)
                    Row(
                        Modifier.fillMaxWidth().padding(top = CadenceSpacing.s),
                        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.xs),
                    ) {
                        WeekMode.entries.forEach { mode ->
                            val selected = draft.mode == mode
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(CadenceShape.control))
                                    .background(if (selected) colors.accent else colors.fill)
                                    .clickable { draft.mode = mode }
                                    .padding(vertical = CadenceSpacing.s),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    mode.label,
                                    style = CadenceType.footnote,
                                    color = if (selected) colors.onAccent else colors.label,
                                )
                            }
                        }
                    }
                    if (draft.mode == WeekMode.CUSTOM) {
                        OutlinedTextField(
                            value = draft.custom,
                            onValueChange = { draft.custom = it },
                            label = { Text("如 1-3,5,7-9") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = CadenceSpacing.s),
                        )
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(top = CadenceSpacing.s),
                            horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.m),
                        ) {
                            TextField("从第几周", draft.fromWeek) { draft.fromWeek = it }
                            TextField("到第几周", draft.toWeek) { draft.toWeek = it }
                        }
                    }
                }
            },
            {
                Row(
                    Modifier.fillMaxWidth().padding(CadenceSpacing.l),
                    horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.m),
                ) {
                    TextField("教室", draft.location, KeyboardType.Text) { draft.location = it }
                    TextField("教师", draft.teacher, KeyboardType.Text) { draft.teacher = it }
                }
            },
        ),
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NumberField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onChange(input.filter { it.isDigit() }.take(2)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TextField(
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
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.weight(1f),
    )
}
