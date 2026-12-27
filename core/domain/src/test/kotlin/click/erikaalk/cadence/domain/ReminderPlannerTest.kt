package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 设计需求 §26-§30 的规则，逐条钉死。
 */
class ReminderPlannerTest {

    private val theory = TestSchedule.course("theory", "理论力学")
    private val thermo = TestSchedule.course("thermo", "热力学")
    private val drawing = TestSchedule.course("draw", "工程制图")

    private fun at(week: Int, day: DayOfWeek, h: Int, m: Int) =
        LocalDateTime.of(TestSchedule.dateOf(week, day), LocalTime.of(h, m)).atZone(ZoneOffset.UTC)

    private fun time(week: Int, day: DayOfWeek, h: Int, m: Int) = at(week, day, h, m)

    @Test
    fun `一次查询同时给出当前提醒下次提醒和连排课开课时刻`() {
        val day = DayOfWeek.MONDAY
        val resolver = TestSchedule.resolver(
            TestSchedule.session("first", theory, day, 1, 1, WeekSet.of(1)),
            TestSchedule.session("second", theory, day, 2, 2, WeekSet.of(1)),
            TestSchedule.session("later", thermo, day, 5, 6, WeekSet.of(12)),
        )
        for (week in listOf(1, 2, 12, 16)) {
            for (hour in listOf(0, 8, 9, 14, 22)) {
                val now = at(week, day, hour, 10)
                val window = ReminderPlanner.window(resolver, now)
                val active = ReminderPlanner.activeReminderAt(resolver, now)
                assertEquals(active, window.active)
                assertEquals(if (active == null) ReminderPlanner.nextWakeUp(resolver, now) else null, window.next)
                assertEquals(resolver.nextClass(now, horizonDays = null)?.start?.atZone(now.zone), window.nextStart)
            }
        }
    }

    @Test
    fun `当天最后一节课进行中时仍能找到小组件下次刷新时刻`() {
        val day = DayOfWeek.MONDAY
        val resolver = TestSchedule.resolver(TestSchedule.session("a", theory, day, 1, 2, WeekSet.of(1)))
        val end = at(1, day, 10, 10)
        for (allowed in listOf(true, false)) {
            val ongoing = ReminderPlanner.window(resolver, at(1, day, 9, 0), allowed)
            assertEquals(end, ongoing.currentEnd)
            assertNull(ongoing.nextStart)
            assertNull(ReminderPlanner.window(resolver, end, allowed).currentEnd)
        }
    }

    @Test
    fun `重叠课程按下课先后刷新且通知关闭时仍计算下次开课`() {
        val day = DayOfWeek.MONDAY
        val resolver = TestSchedule.resolver(
            TestSchedule.session("a", theory, day, 1, 3),
            TestSchedule.session("b", drawing, day, 2, 2),
            TestSchedule.session("c", thermo, day, 5, 6),
        )
        val during = ReminderPlanner.window(resolver, at(1, day, 9, 45), notificationsAllowed = false)
        assertEquals(at(1, day, 10, 10), during.currentEnd)
        assertEquals(at(1, day, 14, 30), during.nextStart)
        assertNull(during.next)
        assertNull(during.active)
        assertEquals(at(1, day, 11, 15), ReminderPlanner.window(resolver, at(1, day, 10, 10)).currentEnd)
    }

    @Test
    fun `同课连排只在实际重合的周次省去第二次提醒`() {
        val day = DayOfWeek.MONDAY
        val first = TestSchedule.session("first", theory, day, 1, 1, WeekSet.range(1, 2))
        val second = TestSchedule.session("second", theory, day, 2, 2, WeekSet.range(2, 3))
        val resolver = TestSchedule.resolver(first, second)
        fun targets(week: Int) = ReminderPlanner.plan(resolver, at(week, day, 0, 0), 1).map { it.target.session.id }
        assertEquals(listOf("first"), targets(1))
        assertEquals(listOf("first"), targets(2))
        assertEquals(listOf("second"), targets(3))
        assertNull(ReminderPlanner.activeReminderAt(resolver, at(2, day, 9, 12)))
        assertNull(ReminderPlanner.nextWakeUp(resolver, at(2, day, 8, 40), 1))
    }

    @Test
    fun `连排课教室与教师只有首尾空白差异时只提醒一次`() {
        val day = DayOfWeek.MONDAY
        val resolver = TestSchedule.resolver(
            TestSchedule.session("first", theory, day, 1, 1, location = " A101　", teacher = null),
            TestSchedule.session("second", theory, day, 2, 2, location = "A101", teacher = "　"),
            TestSchedule.session("third", theory, day, 3, 3, location = "A101", teacher = "王老师"),
        )
        val plans = ReminderPlanner.plan(resolver, at(1, day, 0, 0), 1)
        assertEquals(listOf("first", "third"), plans.map { it.target.session.id })
    }

    @Test
    fun `同课中途换教室或隔午休仍分别提醒`() {
        val day = DayOfWeek.MONDAY
        val resolver = TestSchedule.resolver(
            TestSchedule.session("first", theory, day, 3, 3, location = "实验室"),
            TestSchedule.session("second", theory, day, 4, 4),
            TestSchedule.session("third", theory, day, 5, 5),
        )
        assertEquals(3, ReminderPlanner.plan(resolver, at(1, day, 0, 0), 1).size)
    }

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
    fun `时钟回拨后不再唤醒已经上过的课`() {
        val session = TestSchedule.session("early", theory, DayOfWeek.SUNDAY, 1, 1, weeks = WeekSet.of(8))
        val periods = TestSchedule.periods.copy(periods = listOf(
            PeriodDefinition(1, LocalTime.of(1, 45), LocalTime.of(1, 55)),
        ))
        val resolver = ActiveSessionResolver(TestSchedule.schedule(session).copy(defaultPeriods = periods))
        val zone = ZoneId.of("America/New_York")
        val repeated = Instant.parse("2026-11-01T06:05:00Z").atZone(zone)
        assertNull(ReminderPlanner.nextWakeUp(resolver, repeated))
        assertNull(ReminderPlanner.activeReminderAt(resolver, repeated.plusMinutes(20)))
        assertNull(resolver.nextClass(repeated, horizonDays = null))
        val first = repeated.minusHours(1)
        assertEquals(Instant.parse("2026-11-01T05:15:00Z"), ReminderPlanner.nextWakeUp(resolver, first)?.showAt?.toInstant())
        assertEquals(Instant.parse("2026-11-01T05:45:00Z"), resolver.nextClass(first, horizonDays = null)?.start)
    }

    @Test
    fun `跨过时钟回拨点时提前三十分钟指向第二次一点四十分`() {
        val session = TestSchedule.session("late", theory, DayOfWeek.SUNDAY, 1, 1, weeks = WeekSet.of(8))
        val periods = TestSchedule.periods.copy(periods = listOf(
            PeriodDefinition(1, LocalTime.of(2, 10), LocalTime.of(2, 55)),
        ))
        val resolver = ActiveSessionResolver(TestSchedule.schedule(session).copy(defaultPeriods = periods))
        val zone = ZoneId.of("America/New_York")
        val before = Instant.parse("2026-11-01T05:05:00Z").atZone(zone)
        val plan = checkNotNull(ReminderPlanner.nextWakeUp(resolver, before))
        assertEquals(Instant.parse("2026-11-01T06:40:00Z"), plan.showAt.toInstant())
        assertNull(ReminderPlanner.activeReminderAt(resolver, plan.showAt.minusHours(1)))
        assertEquals(plan, ReminderPlanner.activeReminderAt(resolver, plan.showAt))
        assertEquals(Instant.parse("2026-11-01T07:10:00Z"), plan.hideAt.toInstant())
    }

    @Test
    fun `调快时钟时在实际上课前三十分钟唤醒并跳过无效节次`() {
        val missing = TestSchedule.session("missing", theory, DayOfWeek.SUNDAY, 1, 1, weeks = WeekSet.of(1))
        val valid = TestSchedule.session("valid", thermo, DayOfWeek.SUNDAY, 2, 2, weeks = WeekSet.of(1))
        val schedule = TestSchedule.schedule(missing, valid).copy(
            semester = TestSchedule.semester(1).copy(startDate = LocalDate.of(2026, 3, 2)),
            defaultPeriods = TestSchedule.periods.copy(periods = listOf(
                PeriodDefinition(1, LocalTime.of(2, 30), LocalTime.of(3, 10)),
                PeriodDefinition(2, LocalTime.of(3, 15), LocalTime.of(4, 0)),
            )),
        )
        val resolver = ActiveSessionResolver(schedule)
        val before = Instant.parse("2026-03-08T06:30:00Z").atZone(ZoneId.of("America/New_York"))
        val plan = ReminderPlanner.plan(resolver, before).single()
        assertEquals("valid", plan.target.session.id)
        assertEquals(Instant.parse("2026-03-08T06:45:00Z"), plan.showAt.toInstant())
        assertEquals(plan, ReminderPlanner.nextWakeUp(resolver, before))
        assertEquals(plan, ReminderPlanner.activeReminderAt(resolver, before.plusMinutes(15)))
        assertNull(ReminderPlanner.activeReminderAt(resolver, before.plusMinutes(45)))
    }

    @Test
    fun `回拨到前一天时仍能在午夜课前准时显示`() {
        val session = TestSchedule.session("midnight", theory, DayOfWeek.SUNDAY, 1, 1, weeks = WeekSet.of(1))
        val schedule = TestSchedule.schedule(session).copy(
            semester = TestSchedule.semester(1).copy(startDate = LocalDate.of(2010, 11, 1)),
            defaultPeriods = TestSchedule.periods.copy(periods = listOf(
                PeriodDefinition(1, LocalTime.MIDNIGHT, LocalTime.of(0, 30)),
            )),
        )
        val resolver = ActiveSessionResolver(schedule)
        val zone = ZoneId.of("America/St_Johns")
        val showAt = LocalDateTime.of(2010, 11, 6, 23, 30).atZone(zone).withEarlierOffsetAtOverlap()
        val plan = checkNotNull(ReminderPlanner.nextWakeUp(resolver, showAt.minusMinutes(1)))
        assertEquals(showAt, plan.showAt)
        assertEquals(plan, ReminderPlanner.activeReminderAt(resolver, showAt))
        assertNull(ReminderPlanner.activeReminderAt(resolver, showAt.plusHours(1)))
    }

    @Test
    fun `当地跳过一天时下一次实际午夜课在前一个有效日期提醒`() {
        val skipped = TestSchedule.session("fri", theory, DayOfWeek.FRIDAY, 1, 1, weeks = WeekSet.of(1))
        val next = TestSchedule.session("sat", thermo, DayOfWeek.SATURDAY, 1, 1, weeks = WeekSet.of(1))
        val schedule = TestSchedule.schedule(skipped, next).copy(
            semester = TestSchedule.semester(1).copy(startDate = LocalDate.of(2011, 12, 26)),
            defaultPeriods = TestSchedule.periods.copy(periods = listOf(
                PeriodDefinition(1, LocalTime.of(0, 15), LocalTime.of(1, 30)),
            )),
        )
        val resolver = ActiveSessionResolver(schedule)
        val now = LocalDateTime.of(2011, 12, 29, 23, 45).atZone(ZoneId.of("Pacific/Apia"))
        val plan = checkNotNull(ReminderPlanner.activeReminderAt(resolver, now))
        assertEquals(now, plan.showAt)
        assertEquals(plan, ReminderPlanner.nextWakeUp(resolver, now.minusMinutes(1)))
        assertEquals("sat", plan.target.session.id)
        assertEquals(plan.target, resolver.agendaAt(now).second.single().lesson)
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
