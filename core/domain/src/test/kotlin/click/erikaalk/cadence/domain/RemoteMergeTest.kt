package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant

/**
 * 设计需求 §22 的分界线。这几条断言塌了，就意味着同步会把用户的设置冲掉。
 */
class RemoteMergeTest {

    private val local = Course(
        id = "c1",
        sourceId = "lzu",
        sourceCourseId = "R-1",
        officialName = "高等数学（同济版）A（2）",
        displayName = "高数",
        colorIndex = 7,
        note = "第三排靠窗",
        hidden = true,
    )

    private val remote = NormalizedCourse(
        sourceCourseId = "R-1",
        officialName = "高等数学（同济版）A（3）",
        sessions = emptyList(),
    )

    @Test
    fun `同步更新官方名称`() {
        val merged = RemoteMerge.mergeCourse(local, remote, Instant.EPOCH)
        assertEquals("高等数学（同济版）A（3）", merged.officialName)
    }

    @Test
    fun `同步不覆盖显示名`() {
        assertEquals("高数", RemoteMerge.mergeCourse(local, remote, Instant.EPOCH).displayName)
    }

    @Test
    fun `同步不覆盖颜色`() {
        assertEquals(7, RemoteMerge.mergeCourse(local, remote, Instant.EPOCH).colorIndex)
    }

    @Test
    fun `同步不覆盖备注`() {
        assertEquals("第三排靠窗", RemoteMerge.mergeCourse(local, remote, Instant.EPOCH).note)
    }

    @Test
    fun `同步不覆盖隐藏状态`() {
        assertTrue(RemoteMerge.mergeCourse(local, remote, Instant.EPOCH).hidden)
    }

    @Test
    fun `显示名仍然优先于官方名`() {
        val merged = RemoteMerge.mergeCourse(local, remote, Instant.EPOCH)
        assertEquals("高数", merged.shownName)
    }

    @Test
    fun `远端没有 ID 时不要把已有的 ID 抹掉`() {
        val merged = RemoteMerge.mergeCourse(local, remote.copy(sourceCourseId = null), Instant.EPOCH)
        assertEquals("R-1", merged.sourceCourseId)
    }

    // ── 排课 ────────────────────────────────────────────────

    private val localSession = CourseSession(
        id = "s1",
        courseId = "c1",
        sourceSessionId = "RS-1",
        dayOfWeek = DayOfWeek.MONDAY,
        startPeriod = 1,
        endPeriod = 2,
        weeks = WeekSet.range(1, 16),
        teacher = "张三",
        location = "天山堂 C102",
        note = "本地备注",
    )

    @Test
    fun `调课会更新时间地点`() {
        val merged = RemoteMerge.mergeSession(
            localSession,
            NormalizedSession(
                sourceSessionId = "RS-1",
                dayOfWeek = DayOfWeek.FRIDAY,
                startPeriod = 5,
                endPeriod = 6,
                weeks = WeekSet.range(1, 8),
                teacher = "李四",
                location = "天山堂 C104",
            ),
        )
        assertEquals(DayOfWeek.FRIDAY, merged.dayOfWeek)
        assertEquals(5, merged.startPeriod)
        assertEquals(6, merged.endPeriod)
        assertEquals(WeekSet.range(1, 8), merged.weeks)
        assertEquals("李四", merged.teacher)
        assertEquals("天山堂 C104", merged.location)
        // id 必须保持不变，否则挂在上面的 override 会跟丢
        assertEquals("s1", merged.id)
    }

    @Test
    fun `合并不会动 session 的 id 与 courseId`() {
        val merged = RemoteMerge.mergeSession(
            localSession,
            NormalizedSession(null, DayOfWeek.TUESDAY, 3, 4, WeekSet.range(1, 16)),
        )
        assertEquals("s1", merged.id)
        assertEquals("c1", merged.courseId)
        assertEquals("RS-1", merged.sourceSessionId)
    }
}

class CoursePaletteTest {

    @Test
    fun `同一个 key 永远得到同一个颜色`() {
        val key = "lzu#R-1"
        val first = CoursePalette.indexFor(key)
        repeat(5) { assertEquals(first, CoursePalette.indexFor(key)) }
    }

    @Test
    fun `颜色索引落在色板范围内`() {
        listOf("a", "lzu#R-1", "manual#name:高等数学", "").forEach {
            val index = CoursePalette.indexFor(it)
            assertTrue("$it -> $index", index in 0 until CoursePalette.SIZE)
        }
    }

    @Test
    fun `新课程会避开已经用掉的颜色`() {
        val key = "manual#name:Thermo"
        val natural = CoursePalette.indexFor(key)
        val assigned = CoursePalette.assign(key, setOf(natural))
        assertTrue(assigned != natural)
        assertTrue(assigned in 0 until CoursePalette.SIZE)
    }

    @Test
    fun `没有冲突时用自然落点`() {
        val key = "manual#name:Thermo"
        assertEquals(CoursePalette.indexFor(key), CoursePalette.assign(key, emptySet()))
    }

    @Test
    fun `色板用满之后允许重复而不是死循环`() {
        val key = "manual#name:X"
        val all = (0 until CoursePalette.SIZE).toSet()
        assertEquals(CoursePalette.indexFor(key), CoursePalette.assign(key, all))
    }

    @Test
    fun `连续加入的课程互不撞色`() {
        val used = mutableSetOf<Int>()
        repeat(CoursePalette.SIZE) { i ->
            val index = CoursePalette.assign("manual#name:course$i", used)
            assertTrue("第 $i 门课撞色了", index !in used)
            used += index
        }
    }
}
