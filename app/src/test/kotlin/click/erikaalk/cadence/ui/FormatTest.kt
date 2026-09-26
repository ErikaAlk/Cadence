package click.erikaalk.cadence.ui

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.of(2026, 9, 25, 14, 30).atZone(zone).toInstant()

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant()

    @Test
    fun `过去的时间按远近换写法`() {
        assertEquals("刚刚", Format.ago(now.minusSeconds(30), now, zone))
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
