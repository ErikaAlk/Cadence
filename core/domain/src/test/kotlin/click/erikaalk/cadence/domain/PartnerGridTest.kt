package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.PartnerSession
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.SUNDAY
import java.time.LocalTime

/**
 * TA 的课怎么落到我的格子里。
 *
 * 两个人开学日期不同是常态，所以对齐走日期。错一周的表现和不变量 10b 说的一样：
 * 课名、教室、节次全对，只有周次错——不写测试根本发现不了。
 */
class PartnerGridTest {

    /** 我的第 1 周周一是 2026-09-07；TA 早一周开学。 */
    private val partnerFirstMonday = TestSchedule.semesterStart.minusWeeks(1)

    private fun partner(
        weeks: WeekSet,
        firstMonday: java.time.LocalDate? = partnerFirstMonday,
        start: LocalTime = LocalTime.of(10, 30),
        end: LocalTime = LocalTime.of(12, 10),
        day: DayOfWeek = DayOfWeek.TUESDAY,
    ) = PartnerSchedule(
        name = "小鹿",
        firstMonday = firstMonday,
        totalWeeks = 20,
        sessions = listOf(
            PartnerSession(
                id = "p1",
                name = "线性代数",
                teacher = "李四",
                location = "逸夫楼 201",
                dayOfWeek = day,
                startTime = start,
                endTime = end,
                weeks = weeks,
            ),
        ),
    )

    @Test
    fun `TA 早一周开学时，TA 的第 2 周落在我的第 1 周`() {
        val grid = TestSchedule.resolver().partnerGrid(partner(WeekSet.of(2)), week = 1)
        assertEquals(1, grid.size)
        assertEquals(3, grid.single().startPeriod)
        assertEquals(4, grid.single().endPeriod)
    }

    @Test
    fun `同一节课不会在我的其他周次里重复冒出来`() {
        val resolver = TestSchedule.resolver()
        val p = partner(WeekSet.of(2))
        assertTrue(resolver.partnerGrid(p, week = 2).isEmpty())
        assertTrue(resolver.partnerGrid(p, week = 3).isEmpty())
    }

    @Test
    fun `TA 没填开学日期就不显示，猜一个偏移只会让整张表悄悄错开`() {
        val grid = TestSchedule.resolver()
            .partnerGrid(partner(WeekSet.range(1, 20), firstMonday = null), week = 1)
        assertTrue(grid.isEmpty())
    }

    @Test
    fun `按时间落格，不照抄 TA 的节次号`() {
        // 08:00-09:40 跨了我的第 1、2 节（08:30-09:15、09:25-10:10）
        val grid = TestSchedule.resolver().partnerGrid(
            partner(WeekSet.of(2), start = LocalTime.of(8, 0), end = LocalTime.of(9, 40)),
            week = 1,
        )
        assertEquals(1, grid.single().startPeriod)
        assertEquals(2, grid.single().endPeriod)
    }

    @Test
    fun `只蹭到上一节几分钟不算盖到，否则 TA 连着的两节课会互相挤成窄条`() {
        // 轻屿那边 3-4 节是 10:00-11:40，会蹭到我第 2 节（09:25-10:10）的最后 10 分钟。
        // 算上的话它和 TA 的 1-2 节（落在我的 1-2）重叠，两块各占半格——真机上就是那张
        // 「TA 的课全是窄条、还整体上移一格」的图。
        val grid = TestSchedule.resolver().partnerGrid(
            partner(WeekSet.of(2), start = LocalTime.of(10, 0), end = LocalTime.of(11, 40)),
            week = 1,
        )
        assertEquals(3, grid.single().startPeriod)
        assertEquals(4, grid.single().endPeriod)
    }

    @Test
    fun `比一节还短的课按它自己的长度算，别整个筛掉`() {
        val grid = TestSchedule.resolver().partnerGrid(
            partner(WeekSet.of(2), start = LocalTime.of(8, 35), end = LocalTime.of(8, 50)),
            week = 1,
        )
        assertEquals(1, grid.single().startPeriod)
        assertEquals(1, grid.single().endPeriod)
    }

    @Test
    fun `完全落在我的作息之外的课不画，别在网格外面挤出一格`() {
        val grid = TestSchedule.resolver().partnerGrid(
            partner(WeekSet.of(2), start = LocalTime.of(6, 0), end = LocalTime.of(7, 0)),
            week = 1,
        )
        assertTrue(grid.isEmpty())
    }

    @Test
    fun `周次偏移为正时课程提前显示，负数时推迟显示`() {
        val resolver = TestSchedule.resolver()
        val p = partner(WeekSet.of(3))
        assertEquals(1, resolver.partnerGrid(p, week = 2).size)
        assertTrue(resolver.partnerGrid(p, week = 1).isEmpty())
        assertEquals(1, resolver.partnerGrid(p, week = 1, weekOffset = 1).size)
        assertEquals(1, resolver.partnerGrid(p, week = 3, weekOffset = -1).size)
    }

    @Test
    fun `TA 的学期比我短时，超出去的那几周不显示`() {
        val short = partner(WeekSet.range(1, 20)).copy(totalWeeks = 3)
        val resolver = TestSchedule.resolver()
        // 我的第 2 周 = TA 的第 3 周，还在；我的第 3 周 = TA 的第 4 周，超了
        assertEquals(1, resolver.partnerGrid(short, week = 2).size)
        assertTrue(resolver.partnerGrid(short, week = 3).isEmpty())
    }

    // ── 校历 ────────────────────────────────────────────────
    // 对方那份文件里只有「第几周星期几」，放假调休它也推不出来，所以两边走同一张校历。

    @Test
    fun `放假那天 TA 的课不画`() {
        val holiday = TestSchedule.dateOf(1, DayOfWeek.TUESDAY)
        val resolver = TestSchedule.resolver(
            adjustments = listOf(DayAdjustment(holiday, null, "国庆")),
        )
        assertTrue(resolver.partnerGrid(partner(WeekSet.of(2)), week = 1).isEmpty())
    }

    @Test
    fun `调休那天画的是被换过来那天的课，落在调休那一列`() {
        // 我的第 2 周周日（09-20）上第 3 周周二的课，兰大 2026 国庆就是这个样子
        val sunday = TestSchedule.dateOf(2, SUNDAY)
        val swapped = TestSchedule.dateOf(3, DayOfWeek.TUESDAY)
        val resolver = TestSchedule.resolver(
            adjustments = listOf(DayAdjustment(sunday, swapped, "调休")),
        )
        // TA 早一周开学，我的第 3 周是 TA 的第 4 周
        val grid = resolver.partnerGrid(partner(WeekSet.of(4)), week = 2)
        assertEquals(1, grid.size)
        assertEquals(SUNDAY, grid.single().day)
        assertEquals(3, grid.single().startPeriod)
    }

    @Test
    fun `调休那天 TA 自己星期的课不上`() {
        val sunday = TestSchedule.dateOf(2, SUNDAY)
        val swapped = TestSchedule.dateOf(3, DayOfWeek.TUESDAY)
        val resolver = TestSchedule.resolver(
            adjustments = listOf(DayAdjustment(sunday, swapped, "调休")),
        )
        // 周日本来有课（TA 的第 3 周 = 我的第 2 周），但那天上的是被换过来的周二那节
        val both = partner(WeekSet.of(3), day = SUNDAY).let { p ->
            p.copy(sessions = p.sessions + partner(WeekSet.of(4)).sessions.map { it.copy(id = "p2") })
        }
        assertEquals(listOf("p2"), resolver.partnerGrid(both, week = 2).map { it.session.id })
    }
}
