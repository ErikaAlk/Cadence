package click.erikaalk.cadence.ui

import click.erikaalk.cadence.model.PlanItem
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {

    private val monday = LocalDate.of(2026, 11, 9)

    private fun plan(start: LocalTime? = null, end: LocalTime? = null, note: String? = null) = PlanItem(
        id = "p",
        source = PlanItem.SOURCE_USER,
        title = "复习",
        note = note,
        date = monday,
        start = start,
        end = end,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    @Test
    fun `计划排在哪天：今天明天直接说，别的写日期和星期，跨年才写年份`() {
        assertEquals("今天 周一", Format.planDay(monday, monday))
        assertEquals("明天 周二", Format.planDay(monday.plusDays(1), monday))
        assertEquals("11月11日 周三", Format.planDay(monday.plusDays(2), monday))
        assertEquals("2027年1月4日 周一", Format.planDay(LocalDate.of(2027, 1, 4), monday))
    }

    @Test
    fun `计划列表的第二行：时间和内容的第一行，都没有就不写`() {
        val evening = LocalTime.of(19, 0)
        val late = LocalTime.of(20, 30)
        assertEquals("19:00-20:30", Format.planTime(plan(evening, late)))
        assertEquals(null, Format.planTime(plan()))
        assertEquals("19:00-20:30 ｜ 第三章", Format.planSummary(plan(evening, late, "第三章\n习题 1-10")))
        assertEquals("第三章", Format.planSummary(plan(note = "第三章")))
        assertEquals("19:00-20:30", Format.planSummary(plan(evening, late)))
        assertEquals(null, Format.planSummary(plan()))
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.of(2026, 9, 25, 14, 30).atZone(zone).toInstant()

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant()

    @Test
    fun `过去的时间按远近换写法`() {
        assertEquals("刚刚", Format.ago(now.minusSeconds(30), now, zone))
        assertEquals("9月25日 14:35", Format.ago(at(2026, 9, 25, 14, 35), now, zone))
        assertEquals("2027年1月2日 08:05", Format.ago(at(2027, 1, 2, 8, 5), now, zone))
        assertEquals("1 分钟前", Format.ago(at(2026, 9, 25, 14, 29), now, zone))
        assertEquals("5 分钟前", Format.ago(at(2026, 9, 25, 14, 25), now, zone))
        assertEquals("3 小时前", Format.ago(at(2026, 9, 25, 11, 0), now, zone))
        // 昨晚 23 点只过了 15 个小时，也是「昨天」，不是「15 小时前」
        assertEquals("昨天", Format.ago(at(2026, 9, 24, 23, 0), now, zone))
        assertEquals("9月21日", Format.ago(at(2026, 9, 21, 8, 0), now, zone))
        assertEquals("2025年12月31日", Format.ago(at(2025, 12, 31, 8, 0), now, zone))
    }

    @Test
    fun `日期跨年才写年份`() {
        val today = LocalDate.of(2026, 9, 25)
        assertEquals("8月31日", Format.date(LocalDate.of(2026, 8, 31), today))
        assertEquals("2027年2月22日", Format.date(LocalDate.of(2027, 2, 22), today))
    }
}
