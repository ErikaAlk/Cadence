package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.TUESDAY
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 校历上的上班日，照兰大 2026 国庆的样子搭：第 2 周周日补班（上第 5 周周二的课），第 5 周周二放假。
 */
class CalendarDaysTest {

    private val makeUpSunday = TestSchedule.dateOf(2, SUNDAY)
    private val holidayTuesday = TestSchedule.dateOf(5, TUESDAY)

    private val resolver = TestSchedule.resolver(
        adjustments = listOf(
            DayAdjustment(makeUpSunday, holidayTuesday, "调休"),
            DayAdjustment(holidayTuesday, null, "国庆"),
        ),
    )

    @Test
    fun `平常周一到周五上班，周末休息`() {
        assertTrue(resolver.isWorkday(TestSchedule.dateOf(1, MONDAY)))
        assertTrue(resolver.isWorkday(TestSchedule.dateOf(1, FRIDAY)))
        assertFalse(resolver.isWorkday(TestSchedule.dateOf(1, SATURDAY)))
        assertFalse(resolver.isWorkday(TestSchedule.dateOf(1, SUNDAY)))
    }

    @Test
    fun `放假的周二休息，补班的周日上班`() {
        assertFalse(resolver.isWorkday(holidayTuesday))
        assertTrue(resolver.isWorkday(makeUpSunday))
    }

    @Test
    fun `学期外也按星期算`() {
        val summer = TestSchedule.dateOf(1, MONDAY).minusWeeks(6)
        assertTrue(resolver.isWorkday(summer))
        assertFalse(resolver.isWorkday(summer.minusDays(1)))
    }

    @Test
    fun `逐天给出，放假调休带短名，平常日子没有`() {
        val days = resolver.calendarDaysBetween(
            LocalDateTime.of(TestSchedule.dateOf(2, SATURDAY), LocalTime.of(12, 0)),
            LocalDateTime.of(TestSchedule.dateOf(3, MONDAY), LocalTime.of(0, 30)),
        )
        assertEquals(
            listOf(
                CalendarDay(TestSchedule.dateOf(2, SATURDAY), workday = false, label = null),
                CalendarDay(makeUpSunday, workday = true, label = "调休"),
                CalendarDay(TestSchedule.dateOf(3, MONDAY), workday = true, label = null),
            ),
            days,
        )
    }

    @Test
    fun `时钟回拨导致结束钟点更早时仍能读取当天`() {
        val zone = ZoneId.of("America/New_York")
        val start = Instant.parse("2026-11-01T05:45:00Z")
        val end = Instant.parse("2026-11-01T06:15:00Z")
        val days = resolver.calendarDaysBetween(start, end, zone)
        assertEquals(listOf(LocalDate.of(2026, 11, 1)), days.map { it.date })
    }

    @Test
    fun `跨过当地被跳过的日期时只返回真实经过的两天`() {
        val zone = ZoneId.of("Pacific/Apia")
        val start = Instant.parse("2011-12-30T09:00:00Z")
        val end = Instant.parse("2011-12-30T11:00:00Z")
        val days = resolver.calendarDaysBetween(start, end, zone)
        assertEquals(listOf(LocalDate.of(2011, 12, 29), LocalDate.of(2011, 12, 31)), days.map { it.date })
        val change = Instant.parse("2011-12-30T10:00:00Z")
        assertEquals(LocalDate.of(2011, 12, 29), resolver.calendarDaysBetween(start, change, zone).single().date)
        assertEquals(LocalDate.of(2011, 12, 31), resolver.calendarDaysBetween(change, end, zone).single().date)
    }

    @Test
    fun `结束正好零点不带那一天，空区间什么都没有`() {
        val tuesday = LocalDateTime.of(holidayTuesday, LocalTime.MIDNIGHT)
        assertEquals(
            listOf(CalendarDay(holidayTuesday, workday = false, label = "国庆")),
            resolver.calendarDaysBetween(tuesday, tuesday.plusDays(1)),
        )
        assertEquals(emptyList<CalendarDay>(), resolver.calendarDaysBetween(tuesday, tuesday))
    }
}
