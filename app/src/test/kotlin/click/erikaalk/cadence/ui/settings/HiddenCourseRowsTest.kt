package click.erikaalk.cadence.ui.settings

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals

class HiddenCourseRowsTest {

    private fun course(id: String, name: String, hidden: Boolean = true, displayName: String? = null) =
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
    fun `只列隐藏着的课`() {
        val pe = course("pe", "体育")
        val math = course("math", "高等数学", hidden = false)
        val rows = hiddenCourseRows(listOf(session("s1", math, DayOfWeek.MONDAY, 1, 2), session("s2", pe, DayOfWeek.TUESDAY, 3, 4)))
        assertEquals(listOf("pe"), rows.map { it.course.id })
    }

    @Test
    fun `这一页上刚恢复的课留在原地，开关显示已恢复`() {
        val pe = course("pe", "体育", hidden = false)
        val math = course("math", "高等数学", hidden = false)
        val rows = hiddenCourseRows(
            listOf(session("s1", math, DayOfWeek.MONDAY, 1, 2), session("s2", pe, DayOfWeek.TUESDAY, 3, 4)),
            keep = setOf("pe"),
        )
        assertEquals(listOf("pe" to false), rows.map { it.course.id to it.course.hidden })
    }

    @Test
    fun `按一周里最早那次上课排，同一时段按名字`() {
        val a = course("a", "线性代数")
        val b = course("b", "大学英语")
        val c = course("c", "概率论")
        val rows = hiddenCourseRows(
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
    fun `上课时间去重排序，单节只写一个数，周次取并集`() {
        val c = course("c", "形势与政策", displayName = "形策")
        val rows = hiddenCourseRows(
            listOf(
                session("s3", c, DayOfWeek.FRIDAY, 11, 11, WeekSet.of(13)),
                // 教务逐条列排课记录：同一格只差周次的两段，只写一次
                session("s1", c, DayOfWeek.THURSDAY, 3, 4, WeekSet.of(9)),
                session("s2", c, DayOfWeek.THURSDAY, 3, 4, WeekSet.of(11)),
            ),
        )
        assertEquals("形策", rows.single().course.shownName)
        assertEquals("周四 第 3-4 节、周五 第 11 节 ｜ 9-13 周 单周", rows.single().times)
    }

    @Test
    fun `别的应用一周写一门的同名活动靠周次分开，按周排`() {
        val week9 = course("ext:app:task-2", "晚自习")
        val week8 = course("ext:app:task-10", "晚自习")
        val rows = hiddenCourseRows(
            listOf(
                session("e2", week9, DayOfWeek.TUESDAY, 9, 11, WeekSet.of(9)),
                session("e10", week8, DayOfWeek.TUESDAY, 9, 11, WeekSet.of(8)),
            ),
        )
        assertEquals(listOf("周二 第 9-11 节 ｜ 第 8 周", "周二 第 9-11 节 ｜ 第 9 周"), rows.map { it.times })
    }

    @Test
    fun `本地覆盖改过的时间按覆盖后的写`() {
        val c = course("c", "高等数学")
        val moved = session("s1", c, DayOfWeek.MONDAY, 1, 2, override = SessionOverride("s1", dayOfWeek = DayOfWeek.TUESDAY))
        assertEquals("周二 第 1-2 节 ｜ 1-16 周", hiddenCourseRows(listOf(moved)).single().times)
    }
}
