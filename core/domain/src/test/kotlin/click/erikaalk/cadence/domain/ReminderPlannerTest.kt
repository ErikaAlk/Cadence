package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 设计需求 §26-§30 的规则，逐条钉死。
 */
class ReminderPlannerTest {

    private val theory = TestSchedule.course("theory", "理论力学")
    private val thermo = TestSchedule.course("thermo", "热力学")
    private val drawing = TestSchedule.course("draw", "工程制图")

    private fun at(week: Int, day: DayOfWeek, h: Int, m: Int) =
        LocalDateTime.of(TestSchedule.dateOf(week, day), LocalTime.of(h, m))

    private fun time(week: Int, day: DayOfWeek, h: Int, m: Int) = at(week, day, h, m)

    // Case A：前面没课，正常提前 30 分钟

    @Test
    fun `前面没有课时提前 30 分钟提醒`() {
        // 理论力学 14:30（5-6 节），当天没有别的课
        val s = TestSchedule.session("s1", theory, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(s)
        val plan = ReminderPlanner.plan(r, at(1, DayOfWeek.MONDAY, 0, 0), horizonDays = 1).single()
        assertEquals(time(1, DayOfWeek.MONDAY, 14, 0), plan.showAt)
        assertEquals(time(1, DayOfWeek.MONDAY, 14, 30), plan.hideAt)
        assertNull(plan.blockedBy)
    }

    // Case B：提前 30 分钟那一刻正在上课 → 改成当前课下课前 5 分钟

    @Test
    fun `提醒时刻卡在上一节课里时改成下课前 5 分钟`() {
        // A 08:30-10:10（1-2 节），B 10:30-12:10（3-4 节）
        val a = TestSchedule.session("a", thermo, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", theory, DayOfWeek.MONDAY, 3, 4)
        val r = TestSchedule.resolver(a, b)
        val plans = ReminderPlanner.plan(r, at(1, DayOfWeek.MONDAY, 0, 0), horizonDays = 1)
        val planB = plans.single { it.target.course.id == "theory" }
        // 正常应该是 10:00，但那时 A 还在上 → 10:05
        assertEquals(time(1, DayOfWeek.MONDAY, 10, 5), planB.showAt)
        assertEquals("thermo", planB.blockedBy?.course?.id)
        assertEquals(time(1, DayOfWeek.MONDAY, 10, 30), planB.hideAt)
    }

    // §29：不要误解"前面有课"

    @Test
    fun `上午有课但下午的课仍然按提前 30 分钟提醒`() {
        // A 08:30-10:10，B 14:30-16:10；14:00 时 A 早就下课了
        val a = TestSchedule.session("a", thermo, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", theory, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(a, b)
        val planB = ReminderPlanner.plan(r, at(1, DayOfWeek.MONDAY, 0, 0), horizonDays = 1)
            .single { it.target.course.id == "theory" }
        assertEquals(time(1, DayOfWeek.MONDAY, 14, 0), planB.showAt)
        assertNull("不能在 10:05 就开始提醒下午的课", planB.blockedBy)
    }

    // §30：目标课开始，提醒结束

    @Test
    fun `目标课开始之后不再有活动提醒`() {
        val s = TestSchedule.session("s1", theory, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(s)
        assertNull(ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 13, 59)))
        assertEquals(
            "theory",
            ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 14, 0))?.target?.course?.id,
        )
        assertEquals(
            "theory",
            ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 14, 29))?.target?.course?.id,
        )
        assertNull(
            "14:30 上课，提醒必须消失",
            ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 14, 30)),
        )
    }

    @Test
    fun `上课期间不显示当前课程的提醒`() {
        val s = TestSchedule.session("s1", theory, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertNull(ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 9, 0)))
    }

    @Test
    fun `上课期间可以显示下一节课的提醒`() {
        val a = TestSchedule.session("a", thermo, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", theory, DayOfWeek.MONDAY, 3, 4)
        val r = TestSchedule.resolver(a, b)
        // 10:05，A 还有 5 分钟下课
        val active = ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 10, 5))
        assertEquals("theory", active?.target?.course?.id)
        // 10:04 还不到
        assertNull(ReminderPlanner.activeReminderAt(r, at(1, DayOfWeek.MONDAY, 10, 4)))
    }

    // 本周不生效的课不产生提醒

    @Test
    fun `本周不上的课不产生提醒`() {
        val s = TestSchedule.session("s1", theory, DayOfWeek.MONDAY, 5, 6, WeekSet.odd(1, 16))
        val r = TestSchedule.resolver(s)
        val plans = ReminderPlanner.plan(r, at(2, DayOfWeek.MONDAY, 0, 0), horizonDays = 1)
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `隐藏的课程不产生提醒`() {
        val hidden = TestSchedule.course("h", "隐藏课", hidden = true)
        val s = TestSchedule.session("s1", hidden, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(s)
        assertTrue(ReminderPlanner.plan(r, at(1, DayOfWeek.MONDAY, 0, 0), horizonDays = 1).isEmpty())
    }

    @Test
    fun `学期结束之后不产生提醒`() {
        val s = TestSchedule.session("s1", theory, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(s, totalWeeks = 16)
        assertTrue(ReminderPlanner.plan(r, at(17, DayOfWeek.MONDAY, 0, 0), horizonDays = 3).isEmpty())
    }

    // 三节连排：中间那节也要按下课前 5 分钟

    @Test
    fun `连着三节课时每一节都按前一节下课前 5 分钟提醒`() {
        val a = TestSchedule.session("a", thermo, DayOfWeek.TUESDAY, 1, 2)
        val b = TestSchedule.session("b", theory, DayOfWeek.TUESDAY, 3, 4)
        val c = TestSchedule.session("c", drawing, DayOfWeek.TUESDAY, 5, 6)
        val r = TestSchedule.resolver(a, b, c)
        val plans = ReminderPlanner.plan(r, at(1, DayOfWeek.TUESDAY, 0, 0), horizonDays = 1)
            .associateBy { it.target.course.id }
        assertEquals(time(1, DayOfWeek.TUESDAY, 8, 0), plans.getValue("thermo").showAt)
        assertEquals(time(1, DayOfWeek.TUESDAY, 10, 5), plans.getValue("theory").showAt)
        // 14:30 的课，14:00 时 B 已经在 12:10 下课了 → 正常提前 30 分钟
        assertEquals(time(1, DayOfWeek.TUESDAY, 14, 0), plans.getValue("draw").showAt)
    }

    @Test
    fun `开学前四周可以安排第一节课的提醒`() {
        val session = TestSchedule.session("a", theory, DayOfWeek.MONDAY, 1, 2, WeekSet.odd(1, 16))
        val resolver = TestSchedule.resolver(session)
        val first = at(1, DayOfWeek.MONDAY, 8, 0)
        assertEquals(first, ReminderPlanner.nextWakeUp(resolver, first.minusWeeks(4))?.showAt)
    }

    @Test
    fun `单周课程开始后继续安排下个单周的提醒`() {
        val session = TestSchedule.session("a", theory, DayOfWeek.MONDAY, 1, 2, WeekSet.odd(1, 16))
        val resolver = TestSchedule.resolver(session)
        val first = at(1, DayOfWeek.MONDAY, 8, 0)
        assertEquals(first.plusWeeks(2), ReminderPlanner.nextWakeUp(resolver, first.plusMinutes(30))?.showAt)
        assertNull(ReminderPlanner.nextWakeUp(resolver, first.plusWeeks(14).plusMinutes(30)))
    }

    @Test
    fun `凌晨课程的提醒与晚课重叠时在晚课开始后接续`() {
        val late = TestSchedule.session("a", theory, DayOfWeek.MONDAY, 1, 1)
        val early = TestSchedule.session("b", thermo, DayOfWeek.TUESDAY, 2, 2)
        val periods = TestSchedule.periods.copy(periods = listOf(
            PeriodDefinition(1, LocalTime.of(23, 54), LocalTime.of(23, 59)),
            PeriodDefinition(2, LocalTime.of(0, 1), LocalTime.of(0, 15)),
        ))
        val resolver = ActiveSessionResolver(TestSchedule.schedule(late, early).copy(defaultPeriods = periods))
        val now = at(1, DayOfWeek.MONDAY, 23, 29)
        assertEquals(now.plusMinutes(2), ReminderPlanner.nextWakeUp(resolver, now)?.showAt)
        assertEquals("a", ReminderPlanner.activeReminderAt(resolver, now.plusMinutes(2))?.target?.session?.id)
        assertEquals("b", ReminderPlanner.activeReminderAt(resolver, now.plusMinutes(25))?.target?.session?.id)
    }

    @Test
    fun `下一次唤醒时刻是最近一条还没到的提醒`() {
        val a = TestSchedule.session("a", thermo, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", theory, DayOfWeek.MONDAY, 5, 6)
        val r = TestSchedule.resolver(a, b)
        val wake = ReminderPlanner.nextWakeUp(r, at(1, DayOfWeek.MONDAY, 7, 0))
        assertEquals(time(1, DayOfWeek.MONDAY, 8, 0), wake?.showAt)
        val wake2 = ReminderPlanner.nextWakeUp(r, at(1, DayOfWeek.MONDAY, 9, 0))
        assertEquals(time(1, DayOfWeek.MONDAY, 14, 0), wake2?.showAt)
    }
}
