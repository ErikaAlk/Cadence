package click.erikaalk.cadence.ui.settings

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals

class CourseRowsTest {

    private fun course(id: String, name: String, hidden: Boolean = false, displayName: String? = null) =
        Course(id = id, sourceId = "lzu", sourceCourseId = id, officialName = name, displayName = displayName, hidden = hidden)

    private fun session(
        id: String,
        course: Course,
        day: DayOfWeek,
        start: Int,
        end: Int,
        weeks: WeekSet = WeekSet.range(1, 16),
        override: SessionOverride? = null,
    ) = EffectiveSession(CourseSession(id, course.id, null, day, start, end, weeks), course, override)

    @Test
    fun `隐藏的课也列出来，开关才拨得回去`() {
        val pe = course("pe", "体育", hidden = true)
        val math = course("math", "高等数学")
        val rows = courseRows(listOf(session("s1", math, DayOfWeek.MONDAY, 1, 2), session("s2", pe, DayOfWeek.TUESDAY, 3, 4)))
        assertEquals(listOf("math" to false, "pe" to true), rows.map { it.course.id to it.course.hidden })
    }

    @Test
    fun `按一周里最早那次上课排，同一时段按名字`() {
        val a = course("a", "线性代数")
        val b = course("b", "大学英语")
        val c = course("c", "概率论")
        val rows = courseRows(
            listOf(
                session("a1", a, DayOfWeek.WEDNESDAY, 1, 2),
                // 周五那次排在前面，但这门课一周里最早是周一
                session("b2", b, DayOfWeek.FRIDAY, 1, 2),
                session("b1", b, DayOfWeek.MONDAY, 5, 6),
                session("c1", c, DayOfWeek.WEDNESDAY, 1, 2),
            ),
        )
        assertEquals(listOf("大学英语", "概率论", "线性代数"), rows.map { it.course.shownName })
    }

    @Test
    fun `上课时间去重排序，单节只写一个数`() {
        val c = course("c", "形势与政策", displayName = "形策")
        val rows = courseRows(
            listOf(
                session("s3", c, DayOfWeek.FRIDAY, 11, 11),
                // 教务逐条列排课记录：同一格只差周次的两段，只写一次
                session("s1", c, DayOfWeek.THURSDAY, 3, 4, WeekSet.of(9)),
                session("s2", c, DayOfWeek.THURSDAY, 3, 4, WeekSet.of(11)),
            ),
        )
        assertEquals("形策", rows.single().course.shownName)
        assertEquals("周四 第 3-4 节 ｜ 周五 第 11 节", rows.single().times)
    }

    @Test
    fun `本地覆盖改过的时间按覆盖后的写`() {
        val c = course("c", "高等数学")
        val moved = session("s1", c, DayOfWeek.MONDAY, 1, 2, override = SessionOverride("s1", dayOfWeek = DayOfWeek.TUESDAY))
        assertEquals("周二 第 1-2 节", courseRows(listOf(moved)).single().times)
    }
}
