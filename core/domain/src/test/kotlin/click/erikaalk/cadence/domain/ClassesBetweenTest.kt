package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

class ClassesBetweenTest {

    private val math = TestSchedule.course("math", "高等数学")
    private val physics = TestSchedule.course("phys", "大学物理")
    private val hidden = TestSchedule.course("pe", "体育", hidden = true)

    private val resolver = TestSchedule.resolver(
        TestSchedule.session("m", math, DayOfWeek.MONDAY, 1, 2),
        TestSchedule.session("p", physics, DayOfWeek.MONDAY, 3, 4, weeks = WeekSet.parse("1,3,5,7,9,11,13,15")),
        TestSchedule.session("pe", hidden, DayOfWeek.MONDAY, 5, 6),
        TestSchedule.session("m2", math, DayOfWeek.TUESDAY, 1, 2),
    )

    private fun at(week: Int, day: DayOfWeek, hour: Int, minute: Int = 0) =
        LocalDateTime.of(TestSchedule.dateOf(week, day), LocalTime.of(hour, minute))

    @Test
    fun `正在上的课也算，只要和这段时间有重叠`() {
        val classes = resolver.classesBetween(at(1, DayOfWeek.MONDAY, 9), at(1, DayOfWeek.MONDAY, 23))
        assertEquals(listOf("高等数学", "大学物理"), classes.map { it.course.shownName })
    }

    @Test
    fun `双周不出单周的课，隐藏的课不出去`() {
        val classes = resolver.classesBetween(at(2, DayOfWeek.MONDAY, 0), at(2, DayOfWeek.MONDAY, 23))
        assertEquals(listOf("m"), classes.map { it.session.id })
    }

    @Test
    fun `跨天按日期走`() {
        val classes = resolver.classesBetween(at(1, DayOfWeek.MONDAY, 12), at(1, DayOfWeek.TUESDAY, 12))
        assertEquals(listOf("p", "m2"), classes.map { it.session.id })
        assertEquals(TestSchedule.dateOf(1, DayOfWeek.TUESDAY), classes.last().date)
    }

    @Test
    fun `已经下课的不算，空区间什么都没有`() {
        assertEquals(emptyList<ScheduledClass>(),
            resolver.classesBetween(at(1, DayOfWeek.MONDAY, 12, 10), at(1, DayOfWeek.MONDAY, 14)))
        assertEquals(emptyList<ScheduledClass>(),
            resolver.classesBetween(at(1, DayOfWeek.MONDAY, 9), at(1, DayOfWeek.MONDAY, 9)))
    }
}
