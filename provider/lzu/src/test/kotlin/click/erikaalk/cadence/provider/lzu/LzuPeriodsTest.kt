package click.erikaalk.cadence.provider.lzu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalTime

/**
 * 作息表照兰大官方「本科生课程表」页面逐节核对（2026-08-29）。
 *
 * 这里把每一节的起止时间硬写一遍，不是重复实现——是防止有人"顺手优化"成
 * 等差数列生成，把 10:30 和 14:30 这两个不规则的大课间抹平。
 */
class LzuPeriodsTest {

    private val expected = listOf(
        1 to (LocalTime.of(8, 30) to LocalTime.of(9, 15)),
        2 to (LocalTime.of(9, 25) to LocalTime.of(10, 10)),
        3 to (LocalTime.of(10, 30) to LocalTime.of(11, 15)),
        4 to (LocalTime.of(11, 25) to LocalTime.of(12, 10)),
        5 to (LocalTime.of(14, 30) to LocalTime.of(15, 15)),
        6 to (LocalTime.of(15, 25) to LocalTime.of(16, 10)),
        7 to (LocalTime.of(16, 30) to LocalTime.of(17, 15)),
        8 to (LocalTime.of(17, 25) to LocalTime.of(18, 10)),
        9 to (LocalTime.of(19, 0) to LocalTime.of(19, 45)),
        10 to (LocalTime.of(19, 55) to LocalTime.of(20, 40)),
        11 to (LocalTime.of(20, 50) to LocalTime.of(21, 35)),
        12 to (LocalTime.of(21, 45) to LocalTime.of(22, 30)),
    )

    @Test
    fun `每一节的起止时间与官方页面一致`() {
        expected.forEach { (number, times) ->
            val definition = LzuPeriods.schedule[number]
            assertTrue("第 $number 节不存在", definition != null)
            assertEquals("第 $number 节开始时间", times.first, definition!!.startTime)
            assertEquals("第 $number 节结束时间", times.second, definition.endTime)
        }
    }

    /**
     * 第 11、12 节真的会排课——2026 秋「职业生涯发展与规划」就是周一 9-11 节，
     * 所以作息必须到 12 节。别再按"晚上只有 9、10 两节"砍回去。
     */
    @Test
    fun `一共十二节，晚上排到第十二节`() {
        assertEquals(12, LzuPeriods.schedule.size)
        assertEquals(12, LzuPeriods.schedule.maxPeriod)
        assertNull(LzuPeriods.schedule[13])
    }

    @Test
    fun `每节都是 45 分钟`() {
        LzuPeriods.schedule.periods.forEach {
            assertEquals(
                "第 ${it.periodNumber} 节",
                45,
                Duration.between(it.startTime, it.endTime).toMinutes().toInt(),
            )
        }
    }

    @Test
    fun `课间要么 10 分钟、要么是上下午之间的大间隔`() {
        val periods = LzuPeriods.schedule.periods.sortedBy { it.periodNumber }
        periods.zipWithNext { a, b ->
            val gap = Duration.between(a.endTime, b.startTime).toMinutes()
            assertTrue(
                "第 ${a.periodNumber} 节到第 ${b.periodNumber} 节的间隔是 $gap 分钟",
                gap == 10L || gap >= 20L,
            )
        }
    }

    @Test
    fun `上午下午晚上各自的第一节`() {
        assertEquals(LocalTime.of(8, 30), LzuPeriods.schedule.startOf(1))
        assertEquals(LocalTime.of(14, 30), LzuPeriods.schedule.startOf(5))
        assertEquals(LocalTime.of(19, 0), LzuPeriods.schedule.startOf(9))
    }
}
