package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ActiveSessionResolverTest {

    @Test
    fun `远离学期的日期不能因周数溢出变成第一周`() {
        val date = TestSchedule.semesterStart.plusWeeks(1L shl 32)
        assertNull(TestSchedule.resolver().teachingWeekOf(date))
    }

    private val math = TestSchedule.course("math", "高等数学")
    private val physics = TestSchedule.course("phys", "大学物理")

    @Test
    fun `作息结束时间无效时最后一分钟的课程结束在次日零点`() {
        val session = TestSchedule.session("late", math, DayOfWeek.MONDAY, 1, 1, WeekSet.of(1))
        val periods = TestSchedule.periods.copy(
            periods = listOf(PeriodDefinition(1, LocalTime.of(23, 59), LocalTime.MIDNIGHT)),
        )
        val resolver = ActiveSessionResolver(TestSchedule.schedule(session).copy(defaultPeriods = periods))
        val lesson = resolver.classesOn(TestSchedule.semesterStart).single()
        assertEquals(TestSchedule.semesterStart.plusDays(1).atStartOfDay(), lesson.end)
        assertTrue(resolver.isInClass(lesson.start))
    }

    // ── 教学周 ──────────────────────────────────────────────

    @Test
    fun `第一周的周一是第 1 周`() {
        val r = TestSchedule.resolver()
        assertEquals(1, r.teachingWeekOf(LocalDate.of(2026, 9, 7)))
    }

    @Test
    fun `第一周的周日仍然是第 1 周`() {
        val r = TestSchedule.resolver()
        assertEquals(1, r.teachingWeekOf(LocalDate.of(2026, 9, 13)))
    }

    @Test
    fun `第二周周一是第 2 周`() {
        val r = TestSchedule.resolver()
        assertEquals(2, r.teachingWeekOf(LocalDate.of(2026, 9, 14)))
    }

    @Test
    fun `最后一周在学期内`() {
        val r = TestSchedule.resolver(totalWeeks = 16)
        assertEquals(16, r.teachingWeekOf(TestSchedule.dateOf(16, DayOfWeek.FRIDAY)))
    }

    @Test
    fun `开学前一天不属于任何教学周`() {
        val r = TestSchedule.resolver()
        assertNull(r.teachingWeekOf(LocalDate.of(2026, 9, 6)))
        assertFalse(r.isWithinSemester(LocalDate.of(2026, 9, 6)))
    }

    @Test
    fun `学期结束之后不属于任何教学周`() {
        val r = TestSchedule.resolver(totalWeeks = 16)
        assertNull(r.teachingWeekOf(TestSchedule.dateOf(17, DayOfWeek.MONDAY)))
    }

    @Test
    fun `开学前默认显示第一周，学期结束后显示最后一周`() {
        val r = TestSchedule.resolver(totalWeeks = 16)
        assertEquals(1, r.displayWeekFor(LocalDate.of(2026, 8, 1)))
        assertEquals(16, r.displayWeekFor(LocalDate.of(2027, 6, 1)))
        assertEquals(3, r.displayWeekFor(TestSchedule.dateOf(3, DayOfWeek.WEDNESDAY)))
    }

    // ── 周次集合生效 ────────────────────────────────────────

    @Test
    fun `单周课程在双周不上`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2, WeekSet.odd(1, 16))
        val r = TestSchedule.resolver(s)
        assertEquals(1, r.classesOn(TestSchedule.dateOf(1, DayOfWeek.MONDAY)).size)
        assertEquals(0, r.classesOn(TestSchedule.dateOf(2, DayOfWeek.MONDAY)).size)
        assertEquals(1, r.classesOn(TestSchedule.dateOf(3, DayOfWeek.MONDAY)).size)
    }

    @Test
    fun `双周课程在单周不上`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2, WeekSet.even(1, 16))
        val r = TestSchedule.resolver(s)
        assertEquals(0, r.classesOn(TestSchedule.dateOf(1, DayOfWeek.MONDAY)).size)
        assertEquals(1, r.classesOn(TestSchedule.dateOf(2, DayOfWeek.MONDAY)).size)
    }

    @Test
    fun `不连续周次只在列出的周生效`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2, WeekSet.parse("1-3,5,7-9"))
        val r = TestSchedule.resolver(s)
        listOf(1, 2, 3, 5, 7, 8, 9).forEach {
            assertEquals("第 $it 周应该有课", 1, r.classesOn(TestSchedule.dateOf(it, DayOfWeek.MONDAY)).size)
        }
        listOf(4, 6, 10, 16).forEach {
            assertEquals("第 $it 周不该有课", 0, r.classesOn(TestSchedule.dateOf(it, DayOfWeek.MONDAY)).size)
        }
    }

    @Test
    fun `1-8 周与 9-16 周的课互不相交`() {
        val first = TestSchedule.session("a", math, DayOfWeek.TUESDAY, 1, 2, WeekSet.range(1, 8))
        val second = TestSchedule.session("b", physics, DayOfWeek.TUESDAY, 1, 2, WeekSet.range(9, 16))
        val r = TestSchedule.resolver(first, second)
        assertEquals("math", r.classesOn(TestSchedule.dateOf(4, DayOfWeek.TUESDAY)).single().course.id)
        assertEquals("phys", r.classesOn(TestSchedule.dateOf(12, DayOfWeek.TUESDAY)).single().course.id)
    }

    // ── 此刻 ────────────────────────────────────────────────

    private fun at(week: Int, day: DayOfWeek, h: Int, m: Int) =
        LocalDateTime.of(TestSchedule.dateOf(week, day), LocalTime.of(h, m))

    @Test
    fun `正在上课时返回当前课程`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        val current = r.currentClass(at(1, DayOfWeek.MONDAY, 9, 0))
        assertEquals("math", current?.course?.id)
    }

    @Test
    fun `课间没有正在上的课`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertNull(r.currentClass(at(1, DayOfWeek.MONDAY, 10, 20)))
    }

    @Test
    fun `下课瞬间不算在上课`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertNull(r.currentClass(at(1, DayOfWeek.MONDAY, 10, 10)))
        assertTrue(r.currentClass(at(1, DayOfWeek.MONDAY, 10, 9)) != null)
    }

    @Test
    fun `下一节课跳过已经开始的课`() {
        val a = TestSchedule.session("a", math, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", physics, DayOfWeek.MONDAY, 3, 4)
        val r = TestSchedule.resolver(a, b)
        val next = r.nextClass(at(1, DayOfWeek.MONDAY, 9, 0))
        assertEquals("phys", next?.course?.id)
    }

    @Test
    fun `长假后第一节课可以查到学期末且保留指定的查询天数`() {
        val a = TestSchedule.session("a", math, DayOfWeek.MONDAY, 1, 2, weeks = WeekSet.of(16))
        val resolver = TestSchedule.resolver(a)
        val before = at(1, DayOfWeek.MONDAY, 0, 0).minusWeeks(4)
        assertNull(resolver.nextClass(before))
        val last = at(16, DayOfWeek.MONDAY, 8, 30)
        assertEquals(last, resolver.nextClass(before, horizonDays = null)?.start)
        assertNull(resolver.nextClass(last, horizonDays = null))
    }

    @Test
    fun `今天课上完之后下一节课落到后面的日子`() {
        val a = TestSchedule.session("a", math, DayOfWeek.MONDAY, 1, 2)
        val b = TestSchedule.session("b", physics, DayOfWeek.WEDNESDAY, 1, 2)
        val r = TestSchedule.resolver(a, b)
        val next = r.nextClass(at(1, DayOfWeek.MONDAY, 12, 0))
        assertEquals("phys", next?.course?.id)
        assertEquals(TestSchedule.dateOf(1, DayOfWeek.WEDNESDAY), next?.date)
    }

    @Test
    fun `今日课程结束的判定`() {
        val a = TestSchedule.session("a", math, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(a)
        assertFalse(r.todayFinished(at(1, DayOfWeek.MONDAY, 8, 0)))
        assertFalse(r.todayFinished(at(1, DayOfWeek.MONDAY, 9, 0)))
        assertTrue(r.todayFinished(at(1, DayOfWeek.MONDAY, 10, 30)))
    }

    @Test
    fun `今天本来就没课时不算课程结束`() {
        val a = TestSchedule.session("a", math, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(a)
        assertFalse(r.todayFinished(at(1, DayOfWeek.SUNDAY, 20, 0)))
    }

    // ── 隐藏与非本周 ────────────────────────────────────────

    @Test
    fun `隐藏的课程不出现在任何结果里`() {
        val hidden = TestSchedule.course("h", "被隐藏的课", hidden = true)
        val s = TestSchedule.session("s1", hidden, DayOfWeek.MONDAY, 1, 2)
        val r = TestSchedule.resolver(s)
        assertTrue(r.allCoursesHidden)
        assertFalse(TestSchedule.resolver().allCoursesHidden)
        assertFalse(TestSchedule.resolver(s, TestSchedule.session("s2", math, DayOfWeek.TUESDAY, 1, 2)).allCoursesHidden)
        assertTrue(r.classesOn(TestSchedule.dateOf(1, DayOfWeek.MONDAY)).isEmpty())
        assertTrue(r.weekGrid(1).isEmpty())
        assertNull(r.nextClass(at(1, DayOfWeek.MONDAY, 0, 0)))
    }

    @Test
    fun `本周不上的课出现在网格里但标记为非本周`() {
        val s = TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2, WeekSet.odd(1, 16))
        val r = TestSchedule.resolver(s)
        assertTrue(r.weekGrid(1).single().activeThisWeek)
        assertFalse(r.weekGrid(2).single().activeThisWeek)
        // 但它不能进入"今天有哪些课"
        assertTrue(r.classesOn(TestSchedule.dateOf(2, DayOfWeek.MONDAY)).isEmpty())
    }

    // ── 本地覆盖 ────────────────────────────────────────────

    @Test
    fun `本地覆盖改变实际上课时间`() {
        val s = TestSchedule.session(
            "s1", math, DayOfWeek.MONDAY, 1, 2,
            override = click.erikaalk.cadence.model.SessionOverride(
                sessionId = "s1",
                startPeriod = 5,
                endPeriod = 6,
            ),
        )
        val r = TestSchedule.resolver(s)
        val c = r.classesOn(TestSchedule.dateOf(1, DayOfWeek.MONDAY)).single()
        assertEquals(LocalTime.of(14, 30), c.start.toLocalTime())
        assertEquals(LocalTime.of(16, 10), c.end.toLocalTime())
    }

    @Test
    fun `本地覆盖可以把课挪到别的星期`() {
        val s = TestSchedule.session(
            "s1", math, DayOfWeek.MONDAY, 1, 2,
            override = click.erikaalk.cadence.model.SessionOverride(
                sessionId = "s1",
                dayOfWeek = DayOfWeek.THURSDAY,
            ),
        )
        val r = TestSchedule.resolver(s)
        assertTrue(r.classesOn(TestSchedule.dateOf(1, DayOfWeek.MONDAY)).isEmpty())
        assertEquals(1, r.classesOn(TestSchedule.dateOf(1, DayOfWeek.THURSDAY)).size)
    }

    @Test
    fun `没有学期时不产生任何课程`() {
        val schedule = click.erikaalk.cadence.model.Schedule.empty(TestSchedule.periods)
        val r = ActiveSessionResolver(schedule)
        assertNull(r.teachingWeekOf(LocalDate.of(2026, 9, 7)))
        assertTrue(r.classesOn(LocalDate.of(2026, 9, 7)).isEmpty())
    }
}
