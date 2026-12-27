package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.CourseWithSessions
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class DiffEngineTest {
    @Test
    fun `只有同一天同一节次的不同周段需要核对分周修改`() {
        val first = localSession("a", "c", weeks = WeekSet.range(1, 4))
        val later = first.copy(id = "b", weeks = WeekSet.range(5, 8))
        fun split(other: CourseSession) = DiffEngine.hasSplitWeeks(local("c", "实验", sessions = listOf(first, other)))
        assertTrue(split(later))
        assertFalse(split(later.copy(dayOfWeek = first.dayOfWeek.plus(1))))
        assertFalse(split(later.copy(endPeriod = first.endPeriod + 1)))
        assertFalse(split(later.copy(weeks = first.weeks)))
    }

    @Test
    fun `一对多和多对一排课优先保留重合周次最多的首条记录`() {
        val old = listOf(2, 5, 5).mapIndexed { index, end ->
            localSession("s$index", "c", weeks = WeekSet.range(1, end), location = "A$index", remoteId = null)
        }
        val incoming = listOf(2, 5, 5).mapIndexed { index, end ->
            remoteSession(weeks = WeekSet.range(1, end), location = "B$index")
        }
        val one = localSession("s", "c", weeks = WeekSet.range(1, 6), remoteId = null)
        val next = remoteSession(weeks = WeekSet.range(1, 6))
        fun changes(before: List<CourseSession>, after: List<NormalizedSession>) =
            DiffEngine.diff(listOf(local("c", "实验", sessions = before)), remote(NormalizedCourse("c", "实验", after)))
                .changedCourses.single().changedSessions
        assertEquals(old[1], changes(old, listOf(next)).single().local)
        assertEquals(incoming[1], changes(listOf(one), incoming).single().remote)
        assertTrue(changes(old, listOf(next.copy(dayOfWeek = DayOfWeek.FRIDAY, startPeriod = 8, endPeriod = 9))).isEmpty())
    }

    @Test
    fun `同一时段多位教师分别调课时明细可区分班级`() {
        val old = local("c", "实验", sessions = listOf(
            localSession("a", "c", teacher = "张老师", location = "A101"),
            localSession("b", "c", teacher = "李老师", location = "B102"),
        ))
        val next = NormalizedCourse("c", "实验", listOf(
            remoteSession(remoteId = "a", teacher = "张老师", location = "A201"),
            remoteSession(remoteId = "b", teacher = "李老师", location = "B102", day = DayOfWeek.FRIDAY),
        ))
        val lines = DiffEngine.diff(listOf(old), remote(next)).updates().single().lines
        val moved = lines.single { "教室 A101 → A201" in it }
        assertTrue("张老师" in moved)
        assertFalse("A101" in moved.substringBefore('\n'))
        val rescheduled = lines.single { "星期" in it }
        assertTrue("李老师" in rescheduled && "B102" in rescheduled)
    }

    @Test
    fun `单节调课的起止节次只显示一次`() {
        val original = local("c", "实验", sessions = listOf(localSession("s", "c", start = 2, end = 2)))
        val next = NormalizedCourse("c", "实验", listOf(remoteSession(start = 3, end = 4, remoteId = "s")))
        val diff = DiffEngine.diff(listOf(original), remote(next))
        assertTrue(diff.updates().single().lines.single().contains("第 2 节 → 第 3-4 节"))
        assertTrue(diff.summaryLines().single().contains("第 2 节 → 第 3-4 节"))
    }

    @Test
    fun `整批无编号排课换教室且无法区分时保留原有顺序`() {
        val records = (1..600).map { index ->
            localSession("s$index", "c", location = "原教室$index", remoteId = null)
        }
        val incoming = (1..600).map { remoteSession(location = "新教室$it") }
        val original = local("c", "实验", sessions = records)
        val diff = DiffEngine.diff(listOf(original), remote(NormalizedCourse("c", "实验", incoming)))
        val changed = diff.changedCourses.single().changedSessions
        assertEquals(records, changed.map { it.local })
        assertEquals(incoming, changed.map { it.remote })
    }

    @Test
    fun `上课日期和节次同时改变时忽略教师与教室首尾空白`() {
        for ((room, teacher) in listOf(" 实验室 " to null, " 实验室 " to " 张三 ")) {
            val prior = localSession("original", "c", location = room, teacher = teacher, remoteId = null)
            val changed = remoteSession(day = DayOfWeek.FRIDAY, start = 5, end = 6, location = room.trim(), teacher = teacher?.trim())
            val diff = DiffEngine.diff(listOf(local("c", "实验", sessions = listOf(prior))),
                remote(NormalizedCourse("c", "实验", listOf(changed))))
            val course = diff.changedCourses.single()
            assertTrue(course.removedSessions.isEmpty())
            assertTrue(course.addedSessions.isEmpty())
            assertEquals(listOf("星期", "节次"), course.changedSessions.single().changes.map { it.field })
        }
    }


    @Test
    fun `单双周分别换教室和周次时按重合周数匹配`() {
        for (id in listOf(null, "shared")) {
            val original = local("c", "实验", sessions = listOf(
                localSession("odd", "c", weeks = WeekSet.odd(1, 7), location = "A", remoteId = id),
                localSession("even", "c", weeks = WeekSet.even(2, 8), location = "B", remoteId = id),
            ))
            val odd = remoteSession(weeks = WeekSet.odd(1, 9), location = "C", remoteId = id)
            val even = remoteSession(weeks = WeekSet.even(2, 6), location = "D", remoteId = id)
            for (order in listOf(listOf(even, odd), listOf(odd, even))) {
                val result = DiffEngine.diff(listOf(original), remote(NormalizedCourse("c", "实验", order)))
                val matches = result.changedCourses.single().changedSessions.associate { it.local.id to it.remote }
                assertEquals(mapOf("odd" to odd, "even" to even), matches)
            }
        }
    }

    private fun local(
        id: String,
        name: String,
        remoteId: String? = id,
        sourceId: String = "lzu",
        sessions: List<CourseSession> = emptyList(),
    ) = CourseWithSessions(
        Course(id = id, sourceId = sourceId, sourceCourseId = remoteId, officialName = name),
        sessions,
    )

    private fun localSession(
        id: String,
        courseId: String,
        day: DayOfWeek = DayOfWeek.MONDAY,
        start: Int = 1,
        end: Int = 2,
        weeks: WeekSet = WeekSet.range(1, 16),
        location: String? = "天山堂 C102",
        teacher: String? = "张三",
        remoteId: String? = id,
    ) = CourseSession(id, courseId, remoteId, day, start, end, weeks, teacher, location)

    private fun remoteSession(
        day: DayOfWeek = DayOfWeek.MONDAY,
        start: Int = 1,
        end: Int = 2,
        weeks: WeekSet = WeekSet.range(1, 16),
        location: String? = "天山堂 C102",
        teacher: String? = "张三",
        remoteId: String? = null,
    ) = NormalizedSession(remoteId, day, start, end, weeks, teacher, location)

    private fun remote(vararg courses: NormalizedCourse) =
        NormalizedSchedule("lzu", null, courses.toList())

    @Test
    fun `只换教室的排课不会被两组弱匹配拆散`() {
        val original = local("c1", "制图", sessions = listOf(
            localSession("a", "c1", location = "A", remoteId = null),
            localSession("b", "c1", DayOfWeek.TUESDAY, 3, 4, location = "B", remoteId = null),
        ))
        val moved = remoteSession(location = "B")
        val added = remoteSession(DayOfWeek.WEDNESDAY, 5, 6, location = "A")
        for (order in listOf(listOf(moved, added), listOf(added, moved))) {
            val diff = DiffEngine.diff(listOf(original), remote(NormalizedCourse("c1", "制图", order))).changedCourses.single()
            assertEquals(listOf(added), diff.addedSessions)
            assertEquals("a", diff.changedSessions.single().local.id)
            assertEquals(moved, diff.changedSessions.single().remote)
        }
    }

    @Test
    fun `完全一致时没有变化`() {
        val l = listOf(local("c1", "工程制图", sessions = listOf(localSession("s1", "c1"))))
        val r = remote(NormalizedCourse("c1", "工程制图", listOf(remoteSession(remoteId = "s1"))))
        val d = DiffEngine.diff(l, r)
        assertFalse(d.hasChanges)
        assertEquals(1, d.unchangedCourseCount)
    }

    @Test
    fun `新增同名课程排在前面也保留原课编号匹配`() {
        val original = local("c1", "工程制图", sessions = listOf(localSession("s1", "c1")))
        val extra = NormalizedCourse(null, "工程制图", listOf(remoteSession(day = DayOfWeek.FRIDAY)))
        val existing = NormalizedCourse("c1", "工程制图", listOf(remoteSession(remoteId = "s1")))
        for (schedule in listOf(remote(extra, existing), remote(existing, extra))) {
            val diff = DiffEngine.diff(listOf(original), schedule)
            assertEquals(listOf(extra), diff.addedCourses)
            assertEquals(1, diff.unchangedCourseCount)
            assertTrue(diff.changedCourses.isEmpty())
            assertTrue(diff.removedCourses.isEmpty())
        }
    }

    @Test
    fun `新增无编号同名课程排在前面时仍优先匹配已有排课`() {
        val prior = local("c1", "实验", remoteId = null, sessions = listOf(localSession("a", "c1", remoteId = null)))
        val extra = NormalizedCourse(null, "实验", listOf(remoteSession(day = DayOfWeek.FRIDAY, start = 7, end = 8)))
        val existing = NormalizedCourse(null, "实验", listOf(remoteSession()))
        val diff = DiffEngine.diff(listOf(prior), remote(extra, existing))
        assertEquals(listOf(extra), diff.addedCourses)
        assertTrue(diff.changedCourses.isEmpty())
        assertEquals(1, diff.unchangedCourseCount)
    }

    @Test
    fun `同名同时间课程同时换老师时保留教室对应的班级`() {
        val originals = listOf("A", "B").map { room ->
            local(room, "实验", remoteId = null, sessions = listOf(
                localSession(room, room, location = room, teacher = "原教师", remoteId = null),
            ))
        }
        val incoming = listOf("B", "A").map { room ->
            NormalizedCourse(null, "实验", listOf(remoteSession(location = room, teacher = "新教师", remoteId = null)))
        }
        val diff = DiffEngine.diff(originals, remote(*incoming.toTypedArray()))
        assertEquals(2, diff.changedCourses.size)
        for (change in diff.changedCourses) assertEquals(change.local.id, change.remote.sessions.single().location)
    }

    @Test
    fun `同名同时间课程仍按各自的排课编号匹配`() {
        val originals = listOf("a", "b").map { id ->
            local(id, "实验", remoteId = null, sessions = listOf(localSession(id, id)))
        }
        val first = NormalizedCourse(null, "实验", listOf(remoteSession(remoteId = "a")))
        val second = NormalizedCourse(null, "实验", listOf(remoteSession(remoteId = "b")))
        val diff = DiffEngine.diff(originals, remote(second, first))
        assertFalse(diff.hasChanges)
        assertTrue(diff.identityUpdates.isEmpty())
    }

    @Test
    fun `多门同名课程先保留编号再依次匹配未编号课程`() {
        val records = listOf(
            local("local1", " 实验 ", remoteId = null),
            local("local2", "实验", remoteId = "known"),
            local("local3", "实验", remoteId = null),
        )
        val incoming = listOf("new1", "new2", "known", "extra").map { NormalizedCourse(it, "实验", emptyList()) }
        val diff = DiffEngine.diff(records, remote(*incoming.toTypedArray()))
        assertEquals(listOf(incoming.last()), diff.addedCourses)
        assertEquals(3, diff.unchangedCourseCount)
        assertEquals(mapOf("local1" to "new1", "local3" to "new2"),
            diff.identityUpdates.associate { it.local.id to it.remote.sourceCourseId })
        assertTrue(diff.removedCourses.isEmpty())
    }

    @Test
    fun `内容一致的多次安排分别匹配并保留数量`() {
        val single = localSession("s1", "c1", remoteId = null)
        val duplicate = single.copy(id = "s2")
        val schedule = remote(NormalizedCourse("c1", "工程制图", List(2) { remoteSession() }))
        val one = local("c1", "工程制图", sessions = listOf(single))
        assertEquals(listOf(remoteSession()), DiffEngine.diff(listOf(one), schedule).changedCourses.single().addedSessions)
        assertFalse(DiffEngine.diff(listOf(one.copy(sessions = listOf(single, duplicate))), schedule).hasChanges)
    }

    @Test
    fun `只改课程名称时保持重复编号的对应关系`() {
        val records = listOf(
            localSession("a", "c1", location = "A101", remoteId = "shared"),
            localSession("b", "c1", location = "A102", remoteId = "shared"),
        )
        val incoming = records.map { remoteSession(location = it.location, remoteId = "shared") }
        for (order in listOf(incoming, incoming.reversed())) {
            val diff = DiffEngine.diff(
                listOf(local("c1", "实验", sessions = records)),
                remote(NormalizedCourse("c1", "实验课", order)),
            )
            assertEquals(1, diff.changeCount)
            val change = diff.changedCourses.single()
            assertEquals(records.zip(incoming), change.unchangedSessions)
            assertTrue(change.sessionIdsChanged.isEmpty())
        }
    }

    @Test
    fun `两千条无编号排课倒序补发编号后仍保留每间教室的本地记录`() {
        val records = List(2000) { index ->
            localSession("s$index", "c1", location = " 教室$index ", teacher = null, remoteId = null)
        }
        val updated = records.indices.reversed().map { index ->
            remoteSession(location = "教室$index", teacher = " ", remoteId = "r$index")
        }
        val diff = DiffEngine.diff(
            listOf(local("c1", "实验", sessions = records)),
            remote(NormalizedCourse("c1", "实验", updated)),
        )
        assertFalse(diff.hasChanges)
        val pairs = diff.identityUpdates.single().unchangedSessions
        assertEquals(records, pairs.map { it.first })
        assertEquals(updated.reversed(), pairs.map { it.second })
    }

    @Test
    fun `相同排课先匹配已有编号再按远端顺序补录编号`() {
        val records = listOf(
            localSession("a", "c1", remoteId = null),
            localSession("b", "c1", remoteId = "known"),
            localSession("c", "c1", remoteId = null),
        )
        val updated = listOf("known", "first", "last").map { remoteSession(remoteId = it) }
        val diff = DiffEngine.diff(
            listOf(local("c1", "实验", sessions = records)),
            remote(NormalizedCourse("c1", "实验", updated)),
        )
        val matches = diff.identityUpdates.single().unchangedSessions
        assertEquals(
            mapOf("a" to "first", "b" to "known", "c" to "last"),
            matches.associate { it.first.id to it.second.sourceSessionId },
        )
    }

    @Test
    fun `新增课程`() {
        val d = DiffEngine.diff(
            emptyList(),
            remote(NormalizedCourse("c1", "大学物理实验", listOf(remoteSession()))),
        )
        assertEquals(1, d.addedCourses.size)
        assertEquals("大学物理实验", d.addedCourses.single().officialName)
        assertTrue(d.summaryLines().contains("新增：大学物理实验"))
    }

    @Test
    fun `远端消失的课程被标记为移除`() {
        val l = listOf(local("c1", "已经退掉的课"))
        val d = DiffEngine.diff(l, remote())
        assertEquals(1, d.removedCourses.size)
        assertTrue(d.summaryLines().contains("移除：已经退掉的课"))
    }

    @Test
    fun `手动课程不参与教务同步的移除`() {
        val l = listOf(
            local("m1", "自习", remoteId = null, sourceId = Course.SOURCE_MANUAL),
            local("c1", "工程制图"),
        )
        val d = DiffEngine.diff(l, remote(NormalizedCourse("c1", "工程制图", emptyList())))
        assertTrue("手动课程绝不能因为教务里没有就被删", d.removedCourses.none { it.isManual })
    }

    @Test
    fun `换教室被识别成同一节课的修改`() {
        val l = listOf(local("c1", "工程制图", sessions = listOf(localSession("s1", "c1", location = "天山堂 C102"))))
        val r = remote(
            NormalizedCourse("c1", "工程制图", listOf(remoteSession(remoteId = "s1", location = "天山堂 C104"))),
        )
        val d = DiffEngine.diff(l, r)
        assertEquals(1, d.changedCourses.size)
        val change = d.changedCourses.single().changedSessions.single()
        assertEquals(1, change.changes.size)
        assertEquals("教室", change.changes.single().field)
        assertEquals("天山堂 C102", change.changes.single().from)
        assertEquals("天山堂 C104", change.changes.single().to)
        assertEquals(1, d.changeCount)
        val renamed = r.copy(courses = listOf(r.courses.single().copy(officialName = "制图基础")))
        assertEquals(2, DiffEngine.diff(l, renamed).changeCount)
        assertTrue(d.summaryLines().any { it.contains("天山堂 C102 → 天山堂 C104") })
    }

    @Test
    fun `没有远端 session ID 时靠相似度认出同一节课`() {
        val l = listOf(
            local(
                "c1", "理论力学",
                sessions = listOf(localSession("s1", "c1", remoteId = null, location = "A110")),
            ),
        )
        val r = remote(
            NormalizedCourse("c1", "理论力学", listOf(remoteSession(remoteId = null, location = "A601"))),
        )
        val d = DiffEngine.diff(l, r)
        assertEquals("应当是一次修改而不是一删一增", 1, d.changedCourses.single().changedSessions.size)
        assertTrue(d.changedCourses.single().addedSessions.isEmpty())
        assertTrue(d.changedCourses.single().removedSessions.isEmpty())
    }

    @Test
    fun `星期都变了就当成一删一增而不是硬配`() {
        val l = listOf(
            local("c1", "理论力学", sessions = listOf(localSession("s1", "c1", DayOfWeek.MONDAY, remoteId = null))),
        )
        val r = remote(
            NormalizedCourse(
                "c1", "理论力学",
                listOf(remoteSession(DayOfWeek.FRIDAY, start = 7, end = 8, location = "别的楼", teacher = "李四")),
            ),
        )
        val d = DiffEngine.diff(l, r)
        val c = d.changedCourses.single()
        assertEquals(1, c.addedSessions.size)
        assertEquals(1, c.removedSessions.size)
        assertTrue(c.changedSessions.isEmpty())
    }

    @Test
    fun `调课改星期时靠远端 ID 仍然认得出是同一节`() {
        val l = listOf(
            local("c1", "理论力学", sessions = listOf(localSession("s1", "c1", DayOfWeek.MONDAY))),
        )
        val r = remote(
            NormalizedCourse("c1", "理论力学", listOf(remoteSession(DayOfWeek.FRIDAY, remoteId = "s1"))),
        )
        val d = DiffEngine.diff(l, r)
        val change = d.changedCourses.single().changedSessions.single()
        assertEquals("星期", change.changes.single().field)
        assertEquals("周一", change.changes.single().from)
        assertEquals("周五", change.changes.single().to)
    }

    @Test
    fun `教务变更中的单双周文案只考虑有效教学周`() {
        val unused = WeekSet(Long.MIN_VALUE or (1L shl WeekSet.MAX_WEEK))
        assertEquals("无", WeekSetText.describe(unused))
        assertEquals("第 60 周", WeekSetText.describe(unused + WeekSet.of(60)))
        assertEquals("1-59 周 单周", WeekSetText.describe(unused + WeekSet.odd(1, 59)))
        assertEquals("2-60 周 双周", WeekSetText.describe(unused + WeekSet.even(2, 60)))
        assertEquals("2,6 周", WeekSetText.describe(unused + WeekSet.of(2, 6)))
    }

    @Test
    fun `隔周排课有缺口时显示实际周次并区分变更前后`() {
        for (first in listOf(1, 2)) {
            val last = first + 4
            val sparse = WeekSet.of(first, last)
            val full = sparse.withWeek(first + 2, true)
            val before = listOf(local("c1", "高等数学", sessions = listOf(localSession("s1", "c1", weeks = sparse))))
            val after = remote(NormalizedCourse("c1", "高等数学", listOf(remoteSession(remoteId = "s1", weeks = full))))
            val change = DiffEngine.diff(before, after).changedCourses.single().changedSessions.single().changes.single()
            assertEquals("$first,$last 周", change.from)
            assertEquals(if (first == 1) "1-5 周 单周" else "2-6 周 双周", change.to)
        }
    }

    @Test
    fun `周次变化会被记录`() {
        val l = listOf(
            local("c1", "高等数学", sessions = listOf(localSession("s1", "c1", weeks = WeekSet.range(1, 16)))),
        )
        val r = remote(
            NormalizedCourse(
                "c1", "高等数学",
                listOf(remoteSession(remoteId = "s1", weeks = WeekSet.range(1, 8))),
            ),
        )
        val d = DiffEngine.diff(l, r)
        val change = d.changedCourses.single().changedSessions.single().changes.single()
        assertEquals("周次", change.field)
        assertEquals("1-16 周", change.from)
        assertEquals("1-8 周", change.to)
    }

    @Test
    fun `没有远端 ID 时按课程名匹配`() {
        val l = listOf(local("c1", "工程制图", remoteId = null, sessions = listOf(localSession("s1", "c1"))))
        val r = remote(NormalizedCourse(null, "工程制图", listOf(remoteSession(remoteId = null))))
        val d = DiffEngine.diff(l, r)
        assertFalse(d.hasChanges)
    }

    @Test
    fun `别的来源的课程不参与本次同步的 diff`() {
        val l = listOf(local("x1", "别家的课", sourceId = "other"))
        val d = DiffEngine.diff(l, remote())
        assertTrue(d.removedCourses.isEmpty())
    }

    @Test
    fun `手动同步完整列出每门课和发生改变的时段`() {
        val previous = listOf(
            local("c1", "制图", sessions = listOf(localSession("s1", "c1"))),
            local("c2", "写作", sessions = listOf(localSession("s2", "c2"))),
        )
        val next = remote(
            NormalizedCourse("c1", "制图", listOf(remoteSession(remoteId = "s1", location = "B201"))),
            NormalizedCourse("c3", "英语", listOf(remoteSession(day = DayOfWeek.FRIDAY))),
            NormalizedCourse("c4", "代数", emptyList()),
        )
        val updates = DiffEngine.diff(previous, next).updates()
        assertEquals(listOf("新增 英语", "新增 代数", "移除 写作", "制图"), updates.map { it.title })
        assertTrue(updates.first().lines.single().contains("周五 第 1-2 节"))
        assertTrue(updates[2].lines.single().contains("周一 第 1-2 节"))
        assertTrue(updates[2].lines.single().contains("天山堂 C102"))
        assertTrue(updates.last().lines.single().contains("周一 第 1-2 节"))
        assertTrue(updates.last().lines.single().contains("教室 天山堂 C102 → B201"))
    }

    @Test
    fun `摘要超过上限时收拢成一句`() {
        val courses = (1..10).map { NormalizedCourse("c$it", "课程$it", emptyList()) }
        val d = DiffEngine.diff(emptyList(), remote(*courses.toTypedArray()))
        val lines = d.summaryLines(limit = 3)
        assertEquals(4, lines.size)
        assertEquals("等 10 项变化", lines.last())
    }
}
