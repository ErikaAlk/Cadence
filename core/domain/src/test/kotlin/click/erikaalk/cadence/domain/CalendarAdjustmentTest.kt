package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 校历的放假与调休，照兰大 2026 国庆的样子搭：第 2 周周日上第 5 周周二的课，第 5 周周二放假。
 */
class CalendarAdjustmentTest {

    private val math = TestSchedule.course("math", "高等数学")
    private val physics = TestSchedule.course("phys", "大学物理")

    private val makeUpSunday = TestSchedule.dateOf(2, SUNDAY)
    private val holidayTuesday = TestSchedule.dateOf(5, TUESDAY)

    private val nationalDay = listOf(
        DayAdjustment(makeUpSunday, holidayTuesday, "调休"),
        DayAdjustment(holidayTuesday, null, "国庆"),
    )

    @Test
    fun `两天互换课程时从原定日期也能找到调出的课程`() {
        val tuesday = TestSchedule.session("s1", math, TUESDAY, 1, 2, WeekSet.of(5))
        val sunday = TestSchedule.session("s2", physics, SUNDAY, 3, 4, WeekSet.of(2))
        val movedToSunday = DayAdjustment(makeUpSunday, holidayTuesday, "互换")
        val movedToTuesday = DayAdjustment(holidayTuesday, makeUpSunday, "互换")
        val resolver = TestSchedule.resolver(tuesday, sunday, adjustments = listOf(movedToSunday, movedToTuesday))
        for (date in listOf(holidayTuesday, makeUpSunday)) {
            assertEquals(listOf(movedToSunday), resolver.sessionAdjustments(date, tuesday.id))
            assertEquals(listOf(movedToTuesday), resolver.sessionAdjustments(date, sunday.id))
        }
        assertTrue(resolver.sessionAdjustments(holidayTuesday, "other").isEmpty())
    }

    @Test
    fun `从放假日或补课日都可查到实际补课安排`() {
        val odd = TestSchedule.session("s1", math, TUESDAY, 1, 2, WeekSet.odd(1, 16))
        val even = TestSchedule.session("s2", physics, TUESDAY, 3, 4, WeekSet.even(1, 16))
        val r = TestSchedule.resolver(odd, even, adjustments = nationalDay)
        assertEquals(listOf(nationalDay.first()), r.sessionAdjustments(holidayTuesday, odd.id))
        assertEquals(listOf(nationalDay.first()), r.sessionAdjustments(makeUpSunday, odd.id))
        assertEquals(listOf(nationalDay.last()), r.sessionAdjustments(holidayTuesday, even.id))
        assertTrue(r.sessionAdjustments(TestSchedule.dateOf(4, TUESDAY), even.id).isEmpty())
    }

    @Test
    fun `放假那天原来的课不上`() {
        val s = TestSchedule.session("s1", math, TUESDAY, 1, 2)
        val r = TestSchedule.resolver(s, adjustments = nationalDay)
        assertTrue(r.classesOn(holidayTuesday).isEmpty())
        assertEquals(1, r.classesOn(TestSchedule.dateOf(4, TUESDAY)).size)
    }

    @Test
    fun `调休那天上被换过来那天的课，时间落在调休当天`() {
        val s = TestSchedule.session("s1", math, TUESDAY, 1, 2)
        val r = TestSchedule.resolver(s, adjustments = nationalDay)
        val c = r.classesOn(makeUpSunday).single()
        assertEquals(makeUpSunday, c.date)
        assertEquals(LocalDateTime.of(makeUpSunday, LocalTime.of(8, 30)), c.start)
        assertEquals("周次按被换过来那天算", 5, c.week)
    }

    @Test
    fun `调休按被换过来那天的周次判断单双周`() {
        val odd = TestSchedule.session("s1", math, TUESDAY, 1, 2, WeekSet.odd(1, 16))
        val even = TestSchedule.session("s2", physics, TUESDAY, 3, 4, WeekSet.even(1, 16))
        val r = TestSchedule.resolver(odd, even, adjustments = nationalDay)
        // 第 2 周是双周，但这天上的是第 5 周（单周）周二的课
        assertEquals(listOf("math"), r.classesOn(makeUpSunday).map { it.course.id })
    }

    @Test
    fun `调休那天自己星期的课不上`() {
        val saturday = TestSchedule.dateOf(6, SATURDAY)
        val sat = TestSchedule.session("s1", math, SATURDAY, 1, 2)
        val wed = TestSchedule.session("s2", physics, WEDNESDAY, 3, 4)
        val r = TestSchedule.resolver(
            sat, wed,
            adjustments = listOf(DayAdjustment(saturday, TestSchedule.dateOf(6, WEDNESDAY), "调休")),
        )
        assertEquals(listOf("phys"), r.classesOn(saturday).map { it.course.id })
    }

    @Test
    fun `学期外的调休日不上课`() {
        val s = TestSchedule.session("s1", math, TUESDAY, 1, 2)
        val beforeTerm = TestSchedule.dateOf(1, MONDAY).minusDays(1)
        val r = TestSchedule.resolver(
            s,
            adjustments = listOf(DayAdjustment(beforeTerm, TestSchedule.dateOf(1, TUESDAY), "调休")),
        )
        assertTrue(r.classesOn(beforeTerm).isEmpty())
    }

    @Test
    fun `下一节课跳过放假的那天`() {
        val s = TestSchedule.session("s1", math, TUESDAY, 1, 2)
        val r = TestSchedule.resolver(s, adjustments = nationalDay)
        val next = r.nextClass(LocalDateTime.of(TestSchedule.dateOf(5, MONDAY), LocalTime.NOON))
        assertEquals(TestSchedule.dateOf(6, TUESDAY), next?.date)
    }

    @Test
    fun `网格里放假那天的课淡化，调休那天画出换过来的课`() {
        val s = TestSchedule.session("s1", math, TUESDAY, 1, 2)
        val r = TestSchedule.resolver(s, adjustments = nationalDay)

        val holidayWeek = r.weekGrid(5).single()
        assertEquals(TUESDAY, holidayWeek.day)
        assertFalse(holidayWeek.activeThisWeek)

        val makeUpWeek = r.weekGrid(2)
        assertTrue("周二照常", makeUpWeek.single { it.day == TUESDAY }.activeThisWeek)
        assertTrue("周日补上", makeUpWeek.single { it.day == SUNDAY }.activeThisWeek)
    }

    // ── 小组件看哪天 ────────────────────────────────────────

    private fun at(week: Int, day: DayOfWeek, h: Int, m: Int) =
        LocalDateTime.of(TestSchedule.dateOf(week, day), LocalTime.of(h, m))

    @Test
    fun `今天还有没下课的就看今天，最后一节下课就看明天`() {
        val s = TestSchedule.session("s1", math, MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertEquals(TestSchedule.dateOf(1, MONDAY), r.agendaDayAt(at(1, MONDAY, 7, 0)))
        assertEquals("上课中", TestSchedule.dateOf(1, MONDAY), r.agendaDayAt(at(1, MONDAY, 10, 9)))
        assertEquals("下课那一刻", TestSchedule.dateOf(1, TUESDAY), r.agendaDayAt(at(1, MONDAY, 10, 10)))
    }

    @Test
    fun `小组件装不下全天安排时保留正在上和接下来的课`() {
        val sessions = (1..8).map { TestSchedule.session("s$it", math, MONDAY, it, it) }
        val resolver = TestSchedule.resolver(*sessions.toTypedArray())
        val now = at(1, MONDAY, 16, 10)
        val rows = resolver.agendaAt(now, maxRows = 6).second
        assertEquals((3..8).toList(), rows.map { it.session.startPeriod })
        assertEquals(7, resolver.agendaAt(at(1, MONDAY, 16, 45), maxRows = 1).second.single().session.startPeriod)
    }

    @Test
    fun `今天本来就没课就看明天`() {
        val s = TestSchedule.session("s1", math, MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertEquals(TestSchedule.dateOf(2, MONDAY), r.agendaDayAt(at(1, SUNDAY, 9, 0)))
    }
}
