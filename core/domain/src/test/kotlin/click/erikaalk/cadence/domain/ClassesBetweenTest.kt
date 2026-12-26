package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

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

    private val zone = ZoneId.of("America/New_York")
    private val early = ActiveSessionResolver(
        TestSchedule.schedule(TestSchedule.session("early", math, DayOfWeek.SUNDAY, 1, 1))
            .copy(defaultPeriods = TestSchedule.periods.copy(periods = listOf(
                PeriodDefinition(1, LocalTime.of(1, 15), LocalTime.of(1, 55)),
            ))),
    )

    @Test
    fun `回拨前开始上课且查询跨过回拨点时仍然命中`() {
        val start = Instant.parse("2026-11-01T05:45:00Z")
        val end = Instant.parse("2026-11-01T06:15:00Z")
        val found = early.classesBetween(start, end, zone).single()
        assertEquals("early", found.lesson.session.id)
        assertEquals(Instant.parse("2026-11-01T05:15:00Z"), found.start)
        assertEquals(Instant.parse("2026-11-01T05:55:00Z"), found.end)
        assertEquals(0, early.classesBetween(found.end, end, zone).size)
    }

    @Test
    fun `回拨后再次到同一钟点时不重复返回已经结束的课程`() {
        val start = Instant.parse("2026-11-01T06:15:00Z")
        val end = Instant.parse("2026-11-01T06:55:00Z")
        val classes = early.classesBetween(start, end, zone)
        assertEquals(0, classes.size)
    }

    @Test
    fun `时钟回拨后小组件不再为已结束的课程倒计时`() {
        val repeated = Instant.parse("2026-11-01T06:05:00Z").atZone(zone)
        val (date, classes) = early.agendaAt(repeated)
        assertEquals(repeated.toLocalDate().plusDays(1), date)
        assertEquals(0, classes.size)
        val first = repeated.minusHours(1)
        assertEquals(Instant.parse("2026-11-01T05:15:00Z"), early.agendaAt(first).second.single().start)
    }

    @Test
    fun `宽时间范围只遍历当前学期内的课程`() {
        val classes = early.classesBetween(Instant.MIN, Instant.MAX, zone)
        assertEquals(16, classes.size)
        assertEquals((1..16).toList(), classes.map { it.lesson.week })
    }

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
