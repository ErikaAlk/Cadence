package click.erikaalk.cadence.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.domain.WeekSetText
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.WeekSet
import click.erikaalk.coloroskit.components.CoEmptyState
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoTrailing
import java.time.DayOfWeek

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 隐藏课程（二级页）：隐藏着的课一行一个开关，拨回去就恢复。
 *
 * 隐藏的课连网格都不画（`ActiveSessionResolver`），课程块点不到，详情面板里那个开关也就够不着了，
 * 恢复只能从这里进。只列隐藏着的：别的应用按周写进来的活动（拾笺的晚自习）一周一门，全列出来就是几十行同名的。
 */
@Composable
fun HiddenCoursesScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)
    // 列出来过的课在这一页上一直留着：恢复之后那一行原地变成关，拨错了还能拨回去，离开这一页再进来才不见
    val listed = remember { mutableSetOf<String>() }
    val rows = remember(schedule) {
        schedule?.let { s -> hiddenCourseRows(s.sessions, keep = listed).also { r -> r.forEach { listed += it.course.id } } }
    }

    val scroll = rememberScrollState()
    CadencePage(title = "隐藏课程", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
        when {
            // Room 读一次比转圈还快，读到之前什么都不画，读到之后也没有东西要挪位置
            rows == null -> Unit

            rows.isEmpty() -> CoEmptyState(title = "暂无隐藏的课程", modifier = Modifier.fillMaxSize().padding(padding))

            else -> Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
                // 效果写全：不只是网格，小组件和提醒也一起没了。每行第二行留给上课时间，说明只在页脚写一次
                CardGroup(footer = "隐藏的课程在课表、小组件和提醒里都不再出现") {
                    rows.forEach { r ->
                        row { p ->
                            CoListItem(
                                r.course.shownName,
                                p,
                                summary = r.times,
                                trailing = CoTrailing.Switch(r.course.hidden) { hide -> graph.setCourseHidden(r.course.id, hide) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 一门课和它的上课时间（「周一 第 5-6 节、周三 第 7-8 节 ｜ 4-19 周」）。 */
internal data class CourseRow(val course: Course, val times: String)

private data class Slot(val day: DayOfWeek, val start: Int, val end: Int) {
    val text: String
        get() = DAY_NAMES[day.value - 1] + if (start == end) " 第 $start 节" else " 第 $start-$end 节"
}

private val SLOT_ORDER = compareBy<Slot>({ it.day }, { it.start }, { it.end })

private class Grouped(val course: Course, val slots: List<Slot>, val weeks: WeekSet)

/**
 * 隐藏着的课一门一行，再加上 [keep] 里的（在这一页上刚恢复的）。
 *
 * 按一周里最早那次上课排（星期、节次），再按第一周、名字。周次是这门课全部上课安排的并集，
 * 同名同时段、只差周次的几门（别的应用一周写一门的活动）靠它分开。
 * 同一时段只写一次：教务按排课记录逐条列，同一格可能是只差周次的两段。
 */
internal fun hiddenCourseRows(sessions: List<EffectiveSession>, keep: Set<String> = emptySet()): List<CourseRow> =
    sessions.filter { it.course.hidden || it.course.id in keep }
        .groupBy { it.course.id }.values
        .map { ofCourse ->
            Grouped(
                course = ofCourse.first().course,
                slots = ofCourse.map { Slot(it.dayOfWeek, it.startPeriod, it.endPeriod) }.distinct().sortedWith(SLOT_ORDER),
                weeks = ofCourse.fold(WeekSet.EMPTY) { weeks, s -> weeks + s.weeks },
            )
        }
        .sortedWith(
            compareBy<Grouped, Slot>(SLOT_ORDER) { it.slots.first() }
                .thenBy { it.weeks.firstWeek() ?: Int.MAX_VALUE }
                .thenBy { it.course.shownName }
                .thenBy { it.course.id },
        )
        .map { g -> CourseRow(g.course, g.slots.joinToString("、") { it.text } + " ｜ " + WeekSetText.describe(g.weeks)) }
