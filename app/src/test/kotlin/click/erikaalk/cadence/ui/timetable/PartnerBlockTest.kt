package click.erikaalk.cadence.ui.timetable

import click.erikaalk.cadence.domain.WeekGridEntry
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek

class PartnerBlockTest {
    private fun entry(name: String, start: Int, active: Boolean) = WeekGridEntry(
        EffectiveSession(
            CourseSession(name, name, null, DayOfWeek.MONDAY, start, start + 1, WeekSet.range(1, 8)),
            Course(name, Course.SOURCE_MANUAL, null, name),
        ),
        active,
    )

    @Test
    fun 每个菜单项打开对应的课程() {
        val covered = listOf(entry("高等数学", 1, true), entry("英语", 3, false))
        val opened = mutableListOf<EffectiveSession>()
        val items = coveredCourseItems(covered) { opened.add(it) }
        assertEquals(listOf("第1-2节 高等数学", "第3-4节 英语（非本周）"), items.map { it.text })
        items.reversed().forEach { it.onClick() }
        assertEquals(covered.reversed().map { it.session }, opened)
    }

    @Test
    fun 同一格覆盖多门课时读出每门课和选择入口() {
        val covered = listOf(entry("高等数学", 1, true), entry("英语", 3, false))
        assertEquals("，盖住了我的第1-2节 高等数学、第3-4节 英语（非本周），点按选择课程", coveredCourseDescription(covered))
        assertEquals("", coveredCourseDescription(emptyList()))
    }
}
