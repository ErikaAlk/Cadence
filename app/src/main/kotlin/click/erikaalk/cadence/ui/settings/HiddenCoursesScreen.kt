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
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.coloroskit.components.CoEmptyState
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoTrailing
import java.time.DayOfWeek

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 隐藏课程（二级页）：每门课一行开关，打开就是隐藏（ColorOS「隐藏应用」的做法）。
 *
 * 隐藏的课连网格都不画（`ActiveSessionResolver`），课程块点不到，详情面板里那个开关也就够不着了，
 * 恢复只能从这里进。所以列的是全部课程，开关拨动时行不换位置，也不会从列表里消失。
 */
@Composable
fun HiddenCoursesScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)
    val rows = remember(schedule) { schedule?.let { courseRows(it.sessions) } }

    val scroll = rememberScrollState()
    CadencePage(title = "隐藏课程", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
        when {
            // Room 读一次比转圈还快，读到之前什么都不画，读到之后也没有东西要挪位置
            rows == null -> Unit

            rows.isEmpty() -> CoEmptyState(title = "暂无课程", modifier = Modifier.fillMaxSize().padding(padding))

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

/** 一门课和它一周里的上课时间（「周一 第 1-2 节 ｜ 周三 第 3-4 节」）。 */
internal data class CourseRow(val course: Course, val times: String)

private data class Slot(val day: DayOfWeek, val start: Int, val end: Int) {
    val text: String
        get() = DAY_NAMES[day.value - 1] + if (start == end) " 第 $start 节" else " 第 $start-$end 节"
}

private val SLOT_ORDER = compareBy<Slot>({ it.day }, { it.start }, { it.end })

/**
 * 课表里的每门课一行，隐藏的和没隐藏的都在。按一周里最早那次上课排（星期、节次），同一时段按名字。
 * 同一时段只写一次：教务按排课记录逐条列，同一格可能是只差周次的两段。
 */
internal fun courseRows(sessions: List<EffectiveSession>): List<CourseRow> =
    sessions.groupBy { it.course.id }.values
        .map { ofCourse ->
            ofCourse.first().course to ofCourse.map { Slot(it.dayOfWeek, it.startPeriod, it.endPeriod) }.distinct().sortedWith(SLOT_ORDER)
        }
        .sortedWith(compareBy<Pair<Course, List<Slot>>, Slot>(SLOT_ORDER) { it.second.first() }.thenBy { it.first.shownName }.thenBy { it.first.id })
        .map { (course, slots) -> CourseRow(course, slots.joinToString(" ｜ ") { it.text }) }
