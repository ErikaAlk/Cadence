package click.erikaalk.cadence.domain

import click.erikaalk.cadence.domain.TestSchedule.course
import click.erikaalk.cadence.domain.TestSchedule.session
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OverrideConflictsTest {

    private val math = course("math", "高等数学")

    /** 用户在教务还是 [seenLocation] 时把教室覆盖成 [mine]，教务现在是 [remote]。 */
    private fun locationOverridden(mine: String, seenLocation: String?, remote: String?, id: String = "s1") = session(
        id, math, DayOfWeek.MONDAY, 3, 4,
        location = remote,
        override = SessionOverride(id, location = mine, seen = OverrideSeen(location = seenLocation)),
    )

    private fun EffectiveSession.withRemote(transform: (CourseSession) -> CourseSession) = copy(session = transform(session))

    @Test
    fun `同一节次的单双周调课能区分各自的上课周次`() {
        val odd = locationOverridden("甲", "乙", "丙", "a").withRemote { it.copy(weeks = WeekSet.odd(1, 5)) }
        val even = locationOverridden("甲", "乙", "丙", "b").withRemote { it.copy(weeks = WeekSet.even(2, 6)) }
        assertEquals(
            listOf("周一 第 3-4 节 · 1-5 周 单周", "周一 第 3-4 节 · 2-6 周 双周"),
            OverrideConflicts.pending(listOf(even, odd)).map { it.slot },
        )
    }

    @Test
    fun `同校同名同一时段也必须核对课程和排课编号`() {
        val original = locationOverridden("甲", "乙", "丙")
        val shown = OverrideConflicts.pending(listOf(original)).single()
        val other = math.copy(id = "second")
        val changed = listOf(
            original.copy(course = other, session = original.session.copy(courseId = other.id)),
            original.copy(course = math.copy(sourceCourseId = "second")),
            original.withRemote { it.copy(sourceSessionId = "second") },
        )
        for (entry in changed) assertEquals(false, OverrideConflicts.isPending(entry, shown))
        assertTrue(OverrideConflicts.isPending(original, shown))
    }

    @Test
    fun `教务改了覆盖过的教室，报一条冲突，两边的值都写出来`() {
        val conflicts = OverrideConflicts.pending(listOf(locationOverridden("天山堂 A101", "天山堂 A110", "天山堂 B202")))
        assertEquals(
            listOf(OverrideConflict(
                "s1", OverrideField.LOCATION, "高等数学", "周一 第 3-4 节 · 1-16 周",
                mine = "天山堂 A101", remote = "天山堂 B202", sourceId = math.sourceId,
                courseId = math.id, sourceCourseId = math.sourceCourseId, sourceSessionId = "s1",
            )),
            conflicts,
        )
    }

    @Test
    fun `教务没动这一项、改成和覆盖值一样、只是多了空白，都不算冲突`() {
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(locationOverridden("天山堂 A101", "天山堂 A110", "天山堂 A110"))))
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(locationOverridden("天山堂 A101", "天山堂 A110", "天山堂 A101"))))
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(locationOverridden("天山堂 A101", "天山堂 A110", " 天山堂 A110 "))))
    }

    @Test
    fun `教务原来没填、现在填了，算改动`() {
        val conflict = OverrideConflicts.pending(listOf(locationOverridden("A101", seenLocation = null, remote = "B202"))).single()
        assertEquals("B202", conflict.remote)
        // 反过来教务把教室清空了，也要问
        assertEquals("未填", OverrideConflicts.pending(listOf(locationOverridden("A101", "B202", remote = null))).single().remote)
    }

    @Test
    fun `教务改的是没覆盖的项，不是冲突`() {
        // 只覆盖了教室，教务换了老师：课表直接显示新老师，没什么要选的
        val s = locationOverridden("A101", "天山堂 A110", "天山堂 A110").withRemote { it.copy(teacher = "李四") }
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(s)))
    }

    @Test
    fun `隐藏的课不报冲突，恢复之后照样报`() {
        val hidden = locationOverridden("A101", "A110", "B202").let { it.copy(course = it.course.copy(hidden = true)) }
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(hidden)))
        assertEquals(1, OverrideConflicts.pending(listOf(hidden.copy(course = hidden.course.copy(hidden = false)))).size)
    }

    @Test
    fun `节次只覆盖了开始，教务改了结束也要问，我的那一段按覆盖后的写`() {
        val s = session(
            "s1", math, DayOfWeek.TUESDAY, 3, 5,
            override = SessionOverride("s1", startPeriod = 4, seen = OverrideSeen(startPeriod = 3, endPeriod = 4)),
        )
        val conflict = OverrideConflicts.pending(listOf(s)).single()
        assertEquals(OverrideField.PERIODS, conflict.field)
        assertEquals("第 4-5 节", conflict.mine)
        assertEquals("第 3-5 节", conflict.remote)
        assertEquals("周二 第 4-5 节 · 1-16 周", conflict.slot)
    }

    @Test
    fun `星期和周次的写法`() {
        val s = session(
            "s1", math, DayOfWeek.WEDNESDAY, 1, 1, weeks = WeekSet.range(1, 8),
            override = SessionOverride(
                "s1",
                dayOfWeek = DayOfWeek.THURSDAY,
                weeks = WeekSet.range(1, 16),
                seen = OverrideSeen(dayOfWeek = DayOfWeek.MONDAY, weeks = WeekSet.range(1, 16)),
            ),
        )
        val conflicts = OverrideConflicts.pending(listOf(s))
        assertEquals(listOf(OverrideField.DAY, OverrideField.WEEKS), conflicts.map { it.field })
        assertEquals("周四" to "周三", conflicts[0].mine to conflicts[0].remote)
        assertEquals("1-16 周" to "1-8 周", conflicts[1].mine to conflicts[1].remote)
        assertEquals("周四 第 1 节 · 1-16 周", conflicts[0].slot)
        kotlin.test.assertSame(conflicts[0].slot, conflicts[1].slot)
    }

    @Test
    fun `按这节课排在哪排，不按教务原来的时间`() {
        val moved = session(
            "a", course("a", "线性代数"), DayOfWeek.FRIDAY, 1, 2, location = "B",
            override = SessionOverride("a", dayOfWeek = DayOfWeek.MONDAY, location = "A", seen = OverrideSeen(dayOfWeek = DayOfWeek.FRIDAY, location = "C")),
        )
        val tuesday = session(
            "b", course("b", "大学英语"), DayOfWeek.TUESDAY, 1, 2, location = "B",
            override = SessionOverride("b", location = "A", seen = OverrideSeen(location = "C")),
        )
        assertEquals(listOf("a", "b"), OverrideConflicts.pending(listOf(tuesday, moved)).map { it.sessionId })
    }

    @Test
    fun `保留我的之后不再报，教务再改才又报`() {
        val s = locationOverridden("A101", "A110", "B202")
        val kept = OverrideConflicts.keepMine(s.override!!, OverrideField.LOCATION, s.session)
        assertEquals("A101", kept.location)
        assertEquals(emptyList(), OverrideConflicts.pending(listOf(s.copy(override = kept))))

        val changedAgain = s.copy(override = kept).withRemote { it.copy(location = "C303") }
        assertEquals("C303", OverrideConflicts.pending(listOf(changedAgain)).single().remote)
    }

    @Test
    fun `用教务的清掉那一项，别的项和它们记下的值不动`() {
        val o = SessionOverride(
            "s1", location = "A101", teacher = "王五",
            seen = OverrideSeen(location = "A110", teacher = "张三"),
        )
        val used = OverrideConflicts.useRemote(o, OverrideField.LOCATION)
        assertEquals(SessionOverride("s1", teacher = "王五", seen = OverrideSeen(teacher = "张三")), used)
        assertTrue(OverrideConflicts.useRemote(used, OverrideField.TEACHER).isEmpty)
    }

    @Test
    fun `这一项已经不覆盖了，保留我的原样返回`() {
        val o = SessionOverride("s1", teacher = "王五", seen = OverrideSeen(teacher = "张三"))
        assertEquals(o, OverrideConflicts.keepMine(o, OverrideField.LOCATION, locationOverridden("A", "A", "B").session))
    }

    @Test
    fun `改覆盖时，改了的项记下教务现在的值，没改的项留着原来记下的，不覆盖的项清空`() {
        val remote = session("s1", math, DayOfWeek.MONDAY, 3, 4, location = "B202", teacher = "李四").session
        val previous = SessionOverride(
            "s1", location = "A101", teacher = "王五", weeks = WeekSet.range(1, 8),
            seen = OverrideSeen(location = "A110", teacher = "张三", weeks = WeekSet.range(1, 16)),
        )
        // 详情面板里只改了教师、去掉了周次
        val next = previous.copy(teacher = "赵六", weeks = null)
        assertEquals(
            SessionOverride("s1", location = "A101", teacher = "赵六", seen = OverrideSeen(location = "A110", teacher = "李四")),
            OverrideConflicts.stamp(previous, next, remote),
        )
        // 头一次覆盖：覆盖了的项全记下
        assertEquals(
            OverrideSeen(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 3, endPeriod = 4),
            OverrideConflicts.stamp(null, SessionOverride("s1", dayOfWeek = DayOfWeek.TUESDAY, startPeriod = 5), remote).seen,
        )
    }

    @Test
    fun `只去掉教室和教师两端的空白时保留待确认的教务改动`() {
        val remote = session("s1", math, DayOfWeek.MONDAY, 3, 4, location = "B202", teacher = "李四").session
        val previous = SessionOverride(
            "s1", location = " A101　", teacher = "　王五 ",
            seen = OverrideSeen(location = "A110", teacher = "张三"),
        )
        val saved = previous.copy(location = "A101", teacher = "王五")
        assertEquals(saved, OverrideConflicts.stamp(previous, saved, remote))
    }

    @Test
    fun `覆盖了星期却没记下当时的值，当场报错`() {
        val broken = session("s1", math, DayOfWeek.MONDAY, 1, 2, override = SessionOverride("s1", dayOfWeek = DayOfWeek.TUESDAY))
        assertFailsWith<IllegalStateException> { OverrideConflicts.pending(listOf(broken)) }
    }

    @Test
    fun `读进来的覆盖缺了星期、节次、周次记下的值就拦下，教室教师没记下是教务当时没填`() {
        assertFailsWith<IllegalStateException> {
            OverrideConflicts.requireSeen(SessionOverride("s1", startPeriod = 5, seen = OverrideSeen(startPeriod = 3)))
        }
        assertFailsWith<IllegalStateException> {
            OverrideConflicts.requireSeen(SessionOverride("s1", weeks = WeekSet.range(1, 8)))
        }
        val ok = SessionOverride("s1", location = "A101", dayOfWeek = DayOfWeek.FRIDAY, seen = OverrideSeen(dayOfWeek = DayOfWeek.MONDAY))
        assertEquals(ok, OverrideConflicts.requireSeen(ok))
    }
}
