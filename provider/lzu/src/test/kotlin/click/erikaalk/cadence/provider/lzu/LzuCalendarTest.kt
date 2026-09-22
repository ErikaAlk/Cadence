package click.erikaalk.cadence.provider.lzu

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 对着校历原文核一遍：原文每个日期后面都写了星期几，抄错一天这里就对不上。
 * 两组都比**整个集合**，多抄一天、少抄一天都会红。
 */
class LzuCalendarTest {

    @Test
    fun `调休补课与校历原文一致`() {
        // 9月20日（周日）上 10月6日（周二）的课，10月10日（周六）上 10月7日（周三）的课
        val expected = mapOf(
            date(2026, 9, 20, DayOfWeek.SUNDAY) to date(2026, 10, 6, DayOfWeek.TUESDAY),
            date(2026, 10, 10, DayOfWeek.SATURDAY) to date(2026, 10, 7, DayOfWeek.WEDNESDAY),
        )
        val makeUps = LzuCalendar.adjustments.filter { it.classesOf != null }.associate { it.date to it.classesOf }
        assertEquals(expected, makeUps)
    }

    @Test
    fun `放假的日子与校历原文一致`() {
        // 中秋 9月25日（周五）至27日（周日），国庆 10月1日（周四）至7日（周三），元旦按法定假日
        val expected = span(date(2026, 9, 25, DayOfWeek.FRIDAY), date(2026, 9, 27, DayOfWeek.SUNDAY)) +
            span(date(2026, 10, 1, DayOfWeek.THURSDAY), date(2026, 10, 7, DayOfWeek.WEDNESDAY)) +
            date(2027, 1, 1, DayOfWeek.FRIDAY)
        val holidays = LzuCalendar.adjustments.filter { it.classesOf == null }.map { it.date }
        assertEquals(expected, holidays)
    }

    /** 原文写的星期几先核一遍，测试里的日期常量抄错也能发现。 */
    private fun date(y: Int, m: Int, d: Int, day: DayOfWeek): LocalDate =
        LocalDate.of(y, m, d).also { assertEquals("$it 应该是 $day", day, it.dayOfWeek) }

    private fun span(first: LocalDate, last: LocalDate) = first.datesUntil(last.plusDays(1)).toList()
}
