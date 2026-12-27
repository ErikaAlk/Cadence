package click.erikaalk.cadence.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.designsystem.component.ColorSwatches
import click.erikaalk.cadence.designsystem.component.CourseColorDot
import click.erikaalk.cadence.designsystem.component.TextSheet
import click.erikaalk.cadence.designsystem.component.dangerItem
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideField
import click.erikaalk.cadence.domain.WeekSetText
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.ui.Format
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoBottomSheet
import click.erikaalk.coloroskit.components.CoCardGroup
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoPanelTitleBar
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.components.LocalCoBottomSheetClose
import click.erikaalk.coloroskit.tokens.CoTokens
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 课程详情（面板，全局 DESIGN.md 第 8 章：面板顶栏左「关闭」）。看信息 + 改用户自己那部分
 * （显示名 / 颜色 / 备注 / 隐藏 / 本地覆盖）。改动立即生效（11.2），所以是「关闭」不是「取消」。
 *
 * 教务来的值（远端所有）只读；用户的值（显示名、颜色、备注、隐藏、覆盖）同步永远不碰（不变量 3）。
 */
@Composable
fun CourseDetailSheet(
    session: EffectiveSession,
    schedule: Schedule,
    adjustments: List<DayAdjustment>,
    onDismiss: () -> Unit,
) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors

    val course = session.course
    var editing by rememberSaveable(session.id, session.session.sourceSessionId, course.id, course.sourceId, course.sourceCourseId) {
        mutableStateOf<EditTarget?>(null)
    }
    val arrangements = remember(schedule, course.id, course.isManual) {
        if (course.isManual) schedule.sessions.mapNotNull { it.session.takeIf { row -> row.courseId == course.id } }
        else emptyList()
    }
    var confirmDelete by remember(course, arrangements) { mutableStateOf(false) }
    val periods = schedule.periodsFor(session)
    val start = periods.startOf(session.startPeriod)
    val end = periods.endOf(session.endPeriod)
    // 教务改了这节课覆盖过的项：覆盖那一行写出教务现在的值（异常状态，只在出现时写）
    val conflicts = remember(session) { OverrideConflicts.pending(listOf(session)).associateBy { it.field } }
    fun remoteChanged(field: OverrideField) = conflicts[field]?.let {
        if (course.isManual) "原值已改为 " + it.remote else "教务已改为 " + it.remote
    }

    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(course.shownName, dismiss = CoBarAction("关闭", onClick = close, text = "关闭"))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            // 修改显示名后仍保留原名供核对。
            if (course.displayName != null && course.displayName != course.officialName) {
                CadenceText(
                    course.officialName,
                    style = CadenceType.secondary,
                    color = colors.textSecondary,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = CadencePadding.text),
                )
            }

            CardGroup(footer = "这节课有本地覆盖，教务同步不会把它改回去".takeIf { session.isOverridden && !course.isManual }) {
                fun value(title: String, text: String) = row { p ->
                    CoListItem(title, p, trailing = CoTrailing.Status(text, arrow = false))
                }
                val original = adjustments.firstOrNull()?.classesOf
                for (adjustment in adjustments) {
                    val date = adjustment.date
                    value(if (original == null) "当天停课" else "本次上课", Format.date(date) + " " + DAY_NAMES[date.dayOfWeek.value - 1])
                }
                if (original != null) value("原定日期", Format.date(original) + " " + DAY_NAMES[original.dayOfWeek.value - 1])
                val regular = adjustments.isNotEmpty() && (original == null || adjustments.size > 1)
                val day = DAY_NAMES[(adjustments.singleOrNull()?.date?.dayOfWeek ?: session.dayOfWeek).value - 1]
                value(if (regular) "常规时间" else "时间", if (start != null && end != null) "$day ${start.format(TIME)}-${end.format(TIME)}" else day)
                value("节次", "第 ${session.startPeriod}-${session.endPeriod} 节")
                value(if (adjustments.isEmpty()) "周次" else "常规周次", WeekSetText.describe(session.weeks))
                value("教室", session.location.orEmpty().ifBlank { "未填" })
                value("教师", session.teacher.orEmpty().ifBlank { "未填" })
            }

            CardGroup(title = "我的设置") {
                row { p ->
                    CoListItem(
                        "显示名称",
                        p,
                        trailing = CoTrailing.Status(course.displayName.orEmpty().ifBlank {
                            if (course.isManual) "使用原名" else "跟随教务"
                        }),
                        onClick = { editing = EditTarget.DisplayName },
                    )
                }
                row { p ->
                    CoListItem(
                        "颜色",
                        p,
                        // 色块旁边写出颜色名：只给一个圆点的话，读屏和色觉障碍都拿不到这个值
                        trailing = CoTrailing.Custom(arrow = true) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CadenceGap.inline)) {
                                CadenceText(colors.courseName(course.colorIndex), style = CadenceType.secondary, color = colors.textSecondary)
                                CourseColorDot(course.colorIndex)
                            }
                        },
                        onClick = { editing = EditTarget.Color },
                    )
                }
                row { p ->
                    CoListItem(
                        "备注",
                        p,
                        trailing = CoTrailing.Status(course.note.orEmpty()),
                        onClick = { editing = EditTarget.Note },
                    )
                }
                row { p ->
                    CoListItem(
                        "在课表中隐藏",
                        p,
                        // 效果写全：不只是网格，小组件和提醒也一起没了
                        summary = "课表、小组件和提醒里都不再出现",
                        trailing = CoTrailing.Switch(course.hidden) { hide -> graph.setCourseHidden(course, hide) },
                    )
                }
            }

            CardGroup(
                title = "本地覆盖",
                footer = if (course.isManual) "清除覆盖后，恢复添加课程时填写的教室和教师"
                    else "只改这台手机上显示和提醒用的值，教务的原始数据不变",
            ) {
                row { p ->
                    CoListItem(
                        "教室",
                        p,
                        summary = remoteChanged(OverrideField.LOCATION),
                        trailing = CoTrailing.Status(session.override?.location.orEmpty()),
                        onClick = { editing = EditTarget.OverrideLocation },
                    )
                }
                row { p ->
                    CoListItem(
                        "教师",
                        p,
                        summary = remoteChanged(OverrideField.TEACHER),
                        trailing = CoTrailing.Status(session.override?.teacher.orEmpty()),
                        onClick = { editing = EditTarget.OverrideTeacher },
                    )
                }
            }

            val removable = session.isOverridden || course.isManual
            if (removable) {
                Spacer(Modifier.height(CoTokens.List.groupTop))
                CoCardGroup {
                    if (session.isOverridden) dangerItem("清除本地覆盖") { graph.clearOverride(session) }
                    if (course.isManual) dangerItem("删除这门课") { confirmDelete = true }
                }
            }
        }
    }

    when (val target = editing) {
        null -> Unit
        EditTarget.Color -> CoAlertDialog(
            onDismissRequest = { editing = null },
            title = "课程颜色",
            buttons = listOf(CoDialogButton("完成", CoDialogButtonRole.Recommended) {}),
        ) {
            ColorSwatches(
                selected = course.colorIndex,
                onPick = { index -> graph.scope.launch { graph.repository.setColor(course, index) } },
                modifier = Modifier.padding(horizontal = CoTokens.Dialog.paddingH),
            )
        }

        else -> TextSheet(
            title = target.title,
            initial = target.initial(course, session),
            label = if (course.isManual) target.manualLabel else target.label,
            footer = target.originalValue(session),
            onDismiss = { editing = null },
            onSave = { value ->
                when (target) {
                    EditTarget.DisplayName -> graph.setCourseDisplayName(course, value)
                    EditTarget.Note -> graph.scope.launch { graph.repository.setNote(course, value) }
                    EditTarget.OverrideLocation -> graph.setOverride(session) { current ->
                        current.copy(location = value.takeIf { it.isNotBlank() })
                    }
                    EditTarget.OverrideTeacher -> graph.setOverride(session) { current ->
                        current.copy(teacher = value.takeIf { it.isNotBlank() })
                    }
                    EditTarget.Color -> Unit
                }
            },
        )
    }

    if (confirmDelete) {
        // 不可逆：写清对象、范围和后果，按钮写具体动作（11.4）
        CoAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = "要删除“${course.shownName}”吗？",
            message = "这门课的全部上课时间会一起删除，删除后无法恢复",
            buttons = listOf(
                CoDialogButton("取消") {},
                CoDialogButton("删除", CoDialogButtonRole.Danger) {
                    // 面板马上就关，它的作用域一取消，删到一半或者后处理没跑完。所以放在 App 级的作用域里
                    graph.scope.launch {
                        if (graph.repository.deleteManualCourse(course, arrangements)) graph.postCommit.onScheduleChanged()
                    }
                    onDismiss()
                },
            ),
        )
    }
}

private enum class EditTarget(val title: String, val label: String, val manualLabel: String = label) {
    DisplayName("显示名称", "留空则跟随教务", "留空则使用原名"),
    Note("备注", "备注"),
    Color("颜色", ""),
    OverrideLocation("覆盖教室", "留空则用教务的教室", "留空则使用原教室"),
    OverrideTeacher("覆盖教师", "留空则用教务的教师", "留空则使用原教师"),
    ;

    fun initial(course: Course, session: EffectiveSession): String = when (this) {
        DisplayName -> course.displayName.orEmpty()
        Note -> course.note.orEmpty()
        OverrideLocation -> session.override?.location.orEmpty()
        OverrideTeacher -> session.override?.teacher.orEmpty()
        Color -> ""
    }

    fun originalValue(session: EffectiveSession): String? {
        val value = when (this) {
            OverrideLocation -> session.session.location
            OverrideTeacher -> session.session.teacher
            else -> return null
        }
        val source = if (session.course.isManual) "原始记录" else "教务记录"
        return "$source　${value?.takeIf { it.isNotBlank() } ?: "未填写"}"
    }
}
