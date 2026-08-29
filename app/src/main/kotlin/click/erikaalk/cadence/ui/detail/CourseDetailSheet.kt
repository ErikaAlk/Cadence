package click.erikaalk.cadence.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.GroupFooter
import click.erikaalk.cadence.designsystem.InsetGroup
import click.erikaalk.cadence.designsystem.SectionCaption
import click.erikaalk.cadence.designsystem.SettingRow
import click.erikaalk.cadence.designsystem.SwitchRow
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.domain.WeekSetText
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.SessionOverride
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 课程详情。看信息 + 改用户自己那部分（显示名 / 颜色 / 备注 / 隐藏 / 本地覆盖）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailSheet(
    session: EffectiveSession,
    schedule: Schedule,
    onDismiss: () -> Unit,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val colors = cadenceColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var editing by remember { mutableStateOf<EditTarget?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val course = session.course
    val periods = schedule.periodsFor(session)
    val start = periods.startOf(session.startPeriod)
    val end = periods.endOf(session.endPeriod)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.background,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadenceSpacing.xxl)) {
            Column(Modifier.padding(horizontal = CadenceSpacing.xl, vertical = CadenceSpacing.s)) {
                Text(course.shownName, style = CadenceType.pageTitle, color = colors.label)
                if (course.displayName != null && course.displayName != course.officialName) {
                    Text(course.officialName, style = CadenceType.secondary, color = colors.labelSecondary)
                }
            }

            SectionCaption("上课")
            InsetGroup(
                listOf(
                    { SettingRow("星期", value = DAY_NAMES[session.dayOfWeek.value - 1]) },
                    { SettingRow("节次", value = "第 ${session.startPeriod}-${session.endPeriod} 节") },
                    {
                        SettingRow(
                            "时间",
                            value = if (start != null && end != null) {
                                start.format(TIME) + " - " + end.format(TIME)
                            } else {
                                "作息未配置"
                            },
                        )
                    },
                    { SettingRow("教室", value = session.location.orEmpty().ifBlank { "未填" }) },
                    { SettingRow("教师", value = session.teacher.orEmpty().ifBlank { "未填" }) },
                    { SettingRow("周次", value = WeekSetText.describe(session.weeks)) },
                    {
                        SettingRow(
                            "来源",
                            value = if (course.isManual) "手动添加" else course.sourceId,
                        )
                    },
                ),
            )
            if (session.isOverridden) {
                GroupFooter("这节课有本地覆盖，教务同步不会把它改回去。")
            }

            SectionCaption("我的设置")
            InsetGroup(
                listOf(
                    {
                        SettingRow(
                            "显示名称",
                            value = course.displayName.orEmpty().ifBlank { "跟随教务" },
                            onClick = { editing = EditTarget.DisplayName },
                        )
                    },
                    {
                        SettingRow("颜色", onClick = { editing = EditTarget.Color }, trailing = {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(colors.courseColor(course.colorIndex)),
                            )
                        })
                    },
                    {
                        SettingRow(
                            "备注",
                            value = course.note.orEmpty().ifBlank { "无" },
                            onClick = { editing = EditTarget.Note },
                        )
                    },
                    {
                        SwitchRow(
                            "在课表中隐藏",
                            checked = course.hidden,
                            onCheckedChange = { hide ->
                                scope.launch { graph.repository.setHidden(course.id, hide) }
                            },
                        )
                    },
                ),
            )
            GroupFooter("隐藏后这门课不会出现在课表、小组件和上课提醒里。")

            SectionCaption("本地覆盖")
            InsetGroup(
                listOf(
                    {
                        SettingRow(
                            "覆盖教室",
                            value = session.override?.location.orEmpty().ifBlank { "无" },
                            onClick = { editing = EditTarget.OverrideLocation },
                        )
                    },
                    {
                        SettingRow(
                            "覆盖教师",
                            value = session.override?.teacher.orEmpty().ifBlank { "无" },
                            onClick = { editing = EditTarget.OverrideTeacher },
                        )
                    },
                    {
                        SettingRow(
                            "清除本地覆盖",
                            enabled = session.isOverridden,
                            destructive = true,
                            onClick = { scope.launch { graph.repository.clearOverride(session.id) } },
                        )
                    },
                ),
            )
            GroupFooter("覆盖只改这台设备上显示和提醒用的值，教务原始数据保持不变。")

            if (course.isManual) {
                SectionCaption("手动课程")
                InsetGroup(
                    listOf(
                        {
                            SettingRow(
                                "删除这门课",
                                destructive = true,
                                onClick = { confirmDelete = true },
                            )
                        },
                    ),
                )
            }
        }
    }

    editing?.let { target ->
        when (target) {
            EditTarget.Color -> ColorPickerDialog(
                current = course.colorIndex,
                onPick = { index ->
                    scope.launch { graph.repository.setColor(course.id, index) }
                    editing = null
                },
                onDismiss = { editing = null },
            )

            else -> TextEditDialog(
                title = target.title,
                initial = target.initial(course, session),
                onConfirm = { value ->
                    scope.launch {
                        when (target) {
                            EditTarget.DisplayName -> graph.repository.setDisplayName(course.id, value)
                            EditTarget.Note -> graph.repository.setNote(course.id, value)
                            EditTarget.OverrideLocation -> graph.repository.setOverride(
                                (session.override ?: SessionOverride(session.id))
                                    .copy(location = value.takeIf { it.isNotBlank() }),
                            )

                            EditTarget.OverrideTeacher -> graph.repository.setOverride(
                                (session.override ?: SessionOverride(session.id))
                                    .copy(teacher = value.takeIf { it.isNotBlank() }),
                            )

                            EditTarget.Color -> Unit
                        }
                    }
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除「${course.shownName}」") },
            text = { Text("删除后无法恢复，需要重新添加。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        graph.repository.deleteCourse(course.id)
                        graph.postCommit.onScheduleChanged()
                    }
                    confirmDelete = false
                    onDismiss()
                }) { Text("删除", color = colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
            containerColor = colors.surface,
        )
    }
}

private enum class EditTarget(val title: String) {
    DisplayName("显示名称"),
    Note("备注"),
    Color("颜色"),
    OverrideLocation("覆盖教室"),
    OverrideTeacher("覆盖教师"),
    ;

    fun initial(course: Course, session: EffectiveSession): String = when (this) {
        DisplayName -> course.displayName.orEmpty()
        Note -> course.note.orEmpty()
        OverrideLocation -> session.override?.location.orEmpty()
        OverrideTeacher -> session.override?.teacher.orEmpty()
        Color -> ""
    }
}

@Composable
private fun TextEditDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = cadenceColors
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }) { Text("保存", color = colors.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = colors.surface,
    )
}

@Composable
private fun ColorPickerDialog(
    current: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = cadenceColors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("课程颜色") },
        text = {
            Column {
                (0 until colors.paletteSize).chunked(6).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = CadenceSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.m),
                    ) {
                        row.forEach { index ->
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(colors.courseColor(index))
                                    .then(
                                        if (index == current) {
                                            Modifier.border(2.dp, colors.label, CircleShape)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .clickable { onPick(index) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index == current) {
                                    Text("✓", color = colors.onCourseColor(index), style = CadenceType.footnote)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成", color = colors.accent) } },
        containerColor = colors.surface,
    )
}
