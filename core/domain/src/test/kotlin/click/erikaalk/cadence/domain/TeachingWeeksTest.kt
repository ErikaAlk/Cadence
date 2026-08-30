package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Schedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * "本周是第几周"反算开学日期。
 *
 * 这条钉的是真机上出过的那个错：首次启动把开学日期猜成"本周一"，
 * 真实开学是下一个周一，于是整张课表偏一周——课程、教室、节次全对，
 * 只有周次错。用户在设置里选一次当前周次就该把它掰回来。
 */
class TeachingWeeksTest {

    private fun scheduleStartingAt(start: LocalDate) = Schedule(
        semester = TestSchedule.semester().copy(startDate = start),
        sessions = emptyList(),
        defaultPeriods = TestSchedule.periods,
    )

    @Test
    fun `选定本周周次后 反算出的开学日期让今天正好落在那一周`() {
        val today = LocalDate.of(2026, 10, 15)
        for (week in 1..16) {
            val first = TeachingWeeks.firstMondayFor(today, week)
            val resolver = ActiveSessionResolver(scheduleStartingAt(first))
            assertEquals("选第 $week 周", week, resolver.teachingWeekOf(today))
        }
    }

    @Test
    fun `一周里哪一天选的都算同一周`() {
        val monday = LocalDate.of(2026, 10, 12)
        val expected = TeachingWeeks.firstMondayFor(monday, 7)
        for (offset in 0..6) {
            assertEquals(expected, TeachingWeeks.firstMondayFor(monday.plusDays(offset.toLong()), 7))
        }
    }

    /** 真机上那次：开学日 2026-08-31，教务的第 7 周是 10-12 那周，不是 10-05。 */
    @Test
    fun `兰大 2026 秋 第七周是十月十二日那周`() {
        val resolver = ActiveSessionResolver(scheduleStartingAt(LocalDate.of(2026, 8, 31)))
        assertEquals(LocalDate.of(2026, 10, 12), resolver.mondayOfWeek(7))
        assertEquals(7, resolver.teachingWeekOf(LocalDate.of(2026, 10, 15)))
    }

    @Test
    fun `开学日期给的不是周一时 按所在周的周一算`() {
        val wednesday = LocalDate.of(2026, 9, 9)
        assertEquals(DayOfWeek.WEDNESDAY, wednesday.dayOfWeek)
        val resolver = ActiveSessionResolver(scheduleStartingAt(wednesday))
        assertEquals(LocalDate.of(2026, 9, 7), resolver.mondayOfWeek(1))
        assertEquals(1, resolver.teachingWeekOf(LocalDate.of(2026, 9, 7)))
    }
}
