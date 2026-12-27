package click.erikaalk.cadence.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.ScheduleRepository.Companion.externalCourseId
import click.erikaalk.cadence.data.ScheduleRepository.Companion.externalSessionId
import click.erikaalk.cadence.data.ScheduleRepository.EventWrite
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.EventSlot
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 别的应用加的活动怎么存：同名的并成一门课，每次活动是其中一次上课安排。真的 SQLite，级联删除照跑。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExternalEventsTest {

    private lateinit var db: CadenceDatabase
    private lateinit var repo: ScheduleRepository

    private val app = "top.shijian.app"
    private val thursday = EventSlot(7, DayOfWeek.THURSDAY, 9, 11)
    private val group = externalCourseId(app, "晚自习")
    private val week7 = externalSessionId(app, "task-1")
    private val week8 = externalSessionId(app, "task-2")

    @BeforeTest
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
        repo = ScheduleRepository(db, periods, emptyMap())
    }

    @AfterTest
    fun tearDown() = db.close()

    private suspend fun courses() = db.courses().getAll().map { it.toModel() }.sortedBy { it.id }
    private suspend fun sessionsOf(courseId: String) = db.sessions().byCourse(courseId).map { it.toModel() }.sortedBy { it.id }
    private suspend fun course(id: String) = db.courses().byId(id)!!.toModel()

    @Test
    fun `外部活动按写入时的学期落在指定日期`() = runTest {
        val day = java.time.LocalDate.of(2026, 9, 14)
        val start = day.atTime(8, 0)
        val end = day.atTime(8, 45)
        assertTrue(repo.saveSemester(null, "秋季", day.minusWeeks(1), 16))
        assertTrue(repo.setSemesterStart(checkNotNull(repo.activeSemester()), day))
        assertEquals(EventWrite.CHANGED, repo.putExternalEvent(app, "task-1", "晚自习", null, start, end))
        assertEquals(EventWrite.OUTSIDE_SCHEDULE, repo.putExternalEvent(app, "task-1", "晚自习", null, start.minusWeeks(1), end.minusWeeks(1)))
        assertEquals(listOf(week7), repo.currentResolver().classesOn(day).map { it.session.id })
    }

    @Test
    fun `重复活动无需重排提醒但改变地点需要`() = runTest {
        val day = java.time.LocalDate.of(2026, 9, 14)
        val start = day.atTime(8, 0)
        val end = day.atTime(8, 45)
        assertTrue(repo.saveSemester(null, "秋季", day, 16))
        val added = repo.putExternalEvent(app, "task-1", "自习", "A101", start, end)
        val repeated = repo.putExternalEvent(app, "task-1", "自习", "A101", start, end)
        val moved = repo.putExternalEvent(app, "task-1", "自习", "A102", start, end)
        assertEquals(EventWrite.CHANGED, added)
        assertEquals(EventWrite.UNCHANGED, repeated)
        assertEquals(EventWrite.CHANGED, moved)
    }

    @Test
    fun `手动课程写入安排失败时不留下空课程`() = runTest {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_session BEFORE INSERT ON session BEGIN SELECT RAISE(ABORT, 'reject'); END",
        )
        val draft = ManualSessionDraft(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1))
        assertFailsWith<android.database.sqlite.SQLiteException> {
            repo.addManualCourse("自习", sessions = listOf(draft))
        }
        assertTrue(courses().isEmpty())
    }

    @Test
    fun `复用订阅时每次读取都能看到最新的完整课表`() = runTest {
        val schedule = repo.observeSchedule()
        assertTrue(schedule === repo.observeSchedule())
        assertTrue(schedule.first().sessions.isEmpty())
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        assertEquals(group, schedule.first().sessions.single().course.id)
    }

    @Test
    fun `同一个应用同名的活动并成一门课，每次活动的 ID 不变`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", "天山堂A503", thursday)
        repo.putExternalEvent(app, "task-2", "晚自习", "天山堂A503", thursday.copy(week = 8))
        repo.putExternalEvent(app, "task-3", "晚自习", null, EventSlot(8, DayOfWeek.TUESDAY, 9, 11))

        assertEquals(listOf(group), courses().map { it.id })
        assertTrue(course(group).isManual)
        // 对外接口读回来的 class_id 是「session ID@日期」，拾笺靠它认出自己加的那几条
        assertEquals(
            listOf("task-1", "task-2", "task-3").map { externalSessionId(app, it) },
            sessionsOf(group).map { it.id },
        )
        assertEquals("ext:top.shijian.app:task-1", externalSessionId(app, "task-1"))
        assertEquals(WeekSet.of(8), sessionsOf(group).last().weeks)
    }

    @Test
    fun `别的应用或者别的名字不并`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        repo.putExternalEvent("other.app", "task-1", "晚自习", null, thursday)
        repo.putExternalEvent(app, "task-2", "讲座", null, thursday.copy(week = 8))
        assertEquals(3, courses().size)
    }

    @Test
    fun `隐藏和颜色对整门课生效，再写也不改回去`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        val shown = course(group)
        repo.setHidden(shown, true)
        repo.setColor(shown, 5)

        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        repo.putExternalEvent(app, "task-2", "晚自习", null, thursday.copy(week = 8))

        assertTrue(course(group).hidden)
        assertEquals(5, course(group).colorIndex)
        assertEquals(2, sessionsOf(group).size)
    }

    @Test
    fun `改了名字挪到新名字那门课，新课沿用原来的设置，原来那门空了就删掉`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        val old = course(externalCourseId(app, "晚自习"))
        repo.setHidden(old, true)
        repo.setDisplayName(old, "自习")
        repo.setColor(old, 4)
        repo.setNote(old, "带教材")

        repo.putExternalEvent(app, "task-1", "晚自习（补）", null, thursday)

        val renamed = externalCourseId(app, "晚自习（补）")
        assertEquals(listOf(renamed), courses().map { it.id })
        with(course(renamed)) {
            assertTrue(hidden)
            assertEquals("自习", displayName)
            assertEquals(4, colorIndex)
            assertEquals("带教材", note)
            assertEquals("晚自习（补）", officialName)
        }
        assertEquals(listOf(externalSessionId(app, "task-1")), sessionsOf(renamed).map { it.id })
    }

    @Test
    fun `改名并进已有的那门课时用那门课的设置，原来那门还有别的活动就留着`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        repo.putExternalEvent(app, "task-2", "晚自习", null, thursday.copy(week = 8))
        repo.putExternalEvent(app, "task-3", "答疑", null, thursday.copy(week = 9))
        val answering = externalCourseId(app, "答疑")
        repo.setColor(course(answering), 2)

        repo.putExternalEvent(app, "task-2", "答疑", null, thursday.copy(week = 8))

        assertEquals(listOf(externalSessionId(app, "task-1")), sessionsOf(externalCourseId(app, "晚自习")).map { it.id })
        assertEquals(
            listOf("task-2", "task-3").map { externalSessionId(app, it) },
            sessionsOf(answering).map { it.id },
        )
        assertEquals(2, course(answering).colorIndex)
    }

    @Test
    fun `重复写入活动改名和改期都保留这次上课的本人备注`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        val saved = checkNotNull(db.sessions().byId(week7)).copy(note = "带教材")
        db.sessions().update(saved)
        repo.setOverride(SessionOverride(week7, location = "A101"))

        assertEquals(EventWrite.UNCHANGED, repo.putExternalEvent(app, "task-1", "晚自习", null, thursday))
        repo.putExternalEvent(app, "task-1", "自习", null, thursday)
        assertEquals("带教材", db.sessions().byId(week7)?.note)
        assertEquals("A101", db.overrides().bySession(week7)?.location)
        repo.putExternalEvent(app, "task-1", "自习", null, thursday.copy(week = 8))
        assertEquals("带教材", db.sessions().byId(week7)?.note)
        assertNull(db.overrides().bySession(week7))
    }

    @Test
    fun `只是换了课，本地调整留着；时段或地点变了才作废`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        val session = externalSessionId(app, "task-1")
        repo.setOverride(SessionOverride(session, location = "A101"))

        repo.putExternalEvent(app, "task-1", "自习", null, thursday)
        assertEquals("A101", db.overrides().bySession(session)?.location)

        repo.putExternalEvent(app, "task-1", "自习", null, thursday.copy(startPeriod = 10))
        assertNull(db.overrides().bySession(session))
        assertEquals(10, db.sessions().byId(session)!!.startPeriod)

        repo.setOverride(SessionOverride(session, location = "A101"))
        repo.putExternalEvent(app, "task-1", "自习", "天山堂A503", thursday.copy(startPeriod = 10))
        assertNull(db.overrides().bySession(session))
        assertEquals("天山堂A503", db.sessions().byId(session)!!.location)
    }

    @Test
    fun `活动编号与教务排课冲突时不能覆盖或删除教务课程`() = runTest {
        val school = Course("c1", "school", "101", "高等数学", note = "笔记")
        val session = CourseSession(week7, school.id, "s1", DayOfWeek.MONDAY, 1, 2, WeekSet.of(7))
        db.courses().insert(listOf(school.toEntity()))
        db.sessions().insert(listOf(session.toEntity()))
        assertFailsWith<IllegalArgumentException> { repo.putExternalEvent(app, "task-1", "自习", null, thursday) }
        assertFailsWith<IllegalArgumentException> { repo.deleteExternalEvent(app, "task-1") }
        assertEquals(listOf(school), courses())
        assertEquals(listOf(session), sessionsOf(school.id))
    }

    @Test
    fun `目标课程属于教务来源时不能插入活动或合并旧数据`() = runTest {
        val school = Course(group, "school", "101", "高等数学")
        db.courses().insert(listOf(school.toEntity()))
        assertFailsWith<IllegalArgumentException> { repo.putExternalEvent(app, "task-1", "晚自习", null, thursday) }
        seedOldFormat()
        assertFailsWith<IllegalArgumentException> { repo.mergeExternalEvents(rejectConflicts = true) }
        assertEquals(school, course(group))
        assertEquals(week7, db.sessions().byId(week7)?.courseId)
        assertTrue(sessionsOf(group).isEmpty())
    }

    @Test
    fun `启动合并保留整页编号冲突的旧活动并继续处理下一组`() = runTest {
        val school = Course(group, "school", "101", "高等数学")
        val conflicted = (1..130).map { index ->
            val id = externalSessionId(app, "clash$index")
            Course(id, Course.SOURCE_MANUAL, "$app:clash$index", "晚自习")
        }
        val other = Course(externalSessionId("z.app", "1"), Course.SOURCE_MANUAL, "z.app:1", "讲座")
        db.courses().insert((conflicted + other + school).map { it.toEntity() })
        db.sessions().insert((conflicted + other).map {
            CourseSession(it.id, it.id, null, DayOfWeek.THURSDAY, 9, 11, WeekSet.of(7)).toEntity()
        })
        assertTrue(repo.initializeSchedule())
        val semester = checkNotNull(repo.activeSemester())
        assertEquals(school, course(group))
        assertTrue(sessionsOf(group).isEmpty())
        assertEquals(other.id, sessionsOf(externalCourseId("z.app", "讲座")).single().id)
        assertEquals(130, db.sessions().getAll().count { it.id == it.courseId })
        assertFalse(repo.initializeSchedule())
        assertEquals(semester, repo.activeSemester())
    }

    @Test
    fun `删一次活动只删那一次，最后一次删掉连课一起删`() = runTest {
        repo.putExternalEvent(app, "task-1", "晚自习", null, thursday)
        repo.putExternalEvent(app, "task-2", "晚自习", null, thursday.copy(week = 8))

        assertTrue(repo.deleteExternalEvent(app, "task-1").deleted)
        assertEquals(listOf(externalSessionId(app, "task-2")), sessionsOf(group).map { it.id })

        assertTrue(repo.deleteExternalEvent(app, "task-2").deleted)
        assertEquals(emptyList(), courses())
        assertFalse(repo.deleteExternalEvent(app, "task-2").deleted)
        // 别的应用删不到这个应用加的
        repo.putExternalEvent(app, "task-3", "晚自习", null, thursday)
        assertFalse(repo.deleteExternalEvent("other.app", "task-3").deleted)
    }

    /**
     * v0.2.3 之前的数据：课程 ID 和那次上课安排的 ID 都是「ext:包名:外部 ID」，一次活动一门课。
     * 第 7 周那门最早加进来、写过备注；第 8 周那门隐藏了、改过显示名、有本地覆盖。另有一门用户自己加的同名手动课程。
     */
    private suspend fun seedOldFormat() {
        fun old(externalId: String, color: Int, created: Long, hidden: Boolean = false, displayName: String? = null, note: String? = null) = Course(
            id = externalSessionId(app, externalId),
            sourceId = Course.SOURCE_MANUAL,
            sourceCourseId = "$app:$externalId",
            officialName = "晚自习",
            displayName = displayName,
            colorIndex = color,
            note = note,
            hidden = hidden,
            createdAt = Instant.ofEpochMilli(created),
            updatedAt = Instant.ofEpochMilli(created),
        )
        val second = old("task-2", color = 7, created = 2_000, hidden = true, displayName = "自习")
        val first = old("task-1", color = 3, created = 1_000, note = "带教材")
        val manual = Course(id = "m1", sourceId = Course.SOURCE_MANUAL, sourceCourseId = null, officialName = "晚自习")
        db.courses().insert(listOf(second, first, manual).map { it.toEntity() })
        db.sessions().insert(listOf(first, second, manual).mapIndexed { i, c ->
            CourseSession(c.id, c.id, null, DayOfWeek.THURSDAY, 9, 11, WeekSet.of(7 + i)).toEntity()
        })
        db.overrides().upsert(SessionOverride(week8, location = "A101").toEntity())
    }

    /** 合并后那门课的设置：颜色取最早加进来的、显示名和备注取最早写过的、只隐藏过其中一周的不藏整门课。 */
    private suspend fun assertMergedSettings() = with(course(group)) {
        assertEquals(3, colorIndex)
        assertEquals("自习", displayName)
        assertEquals("带教材", note)
        assertFalse(hidden)
    }

    @Test
    fun `同一组旧活动超过一千次也保留后续批次的显示设置和上课覆盖`() = runTest {
        seedOldFormat()
        val template = db.courses().byId(week7)!!
        val session = db.sessions().byId(week7)!!
        val records = (1..1050).map { n ->
            template.copy(
                id = externalSessionId(app, "extra$n"), createdAt = n.toLong(), updatedAt = n.toLong(),
                hidden = true, displayName = null, note = null,
            )
        }
        db.courses().insert(records)
        db.sessions().insert(records.map { session.copy(id = it.id, courseId = it.id) })
        assertTrue(repo.mergeExternalEvents())
        assertMergedSettings()
        assertEquals(1052, sessionsOf(group).size)
        assertEquals("A101", db.overrides().bySession(week8)?.location)
        assertFalse(repo.mergeExternalEvents())
    }

    @Test
    fun `旧版一次一门课的数据启动时并起来`() = runTest {
        seedOldFormat()

        assertTrue(repo.mergeExternalEvents())

        assertEquals(listOf(group, "m1"), courses().map { it.id })
        assertMergedSettings()
        assertEquals(listOf(week7, week8), sessionsOf(group).map { it.id })
        assertEquals("A101", db.overrides().bySession(week8)?.location)
        // 用户自己加的同名手动课程不动
        assertEquals(listOf("m1"), sessionsOf("m1").map { it.id })

        assertFalse(repo.mergeExternalEvents())
    }

    @Test
    fun `含其他上课安排的手动课程不按旧版单次活动移动`() = runTest {
        seedOldFormat()
        val original = course(week7)
        val extra = CourseSession("personal", week7, null, DayOfWeek.MONDAY, 1, 2, WeekSet.of(8))
        db.sessions().insert(listOf(extra.toEntity()))
        assertTrue(repo.mergeExternalEvents())
        assertEquals(original, course(week7))
        assertEquals(setOf(week7, extra.id), sessionsOf(week7).map { it.id }.toSet())
        assertEquals(listOf(week8), sessionsOf(group).map { it.id })
        assertFalse(repo.mergeExternalEvents())
    }

    @Test
    fun `旧活动的来源应用与编号冲突时单独保留并保护其他活动`() = runTest {
        seedOldFormat()
        val original = checkNotNull(db.courses().byId(week7)).copy(sourceCourseId = "other.app:task-1")
        db.courses().update(original)
        assertTrue(repo.mergeExternalEvents())
        assertEquals(original, db.courses().byId(week7))
        assertEquals(week7, db.sessions().byId(week7)?.courseId)
        assertEquals(listOf(week8), sessionsOf(group).map { it.id })
        assertEquals(7, course(group).colorIndex)
        assertTrue(course(group).hidden)
        assertNull(course(group).note)
        assertFalse(repo.mergeExternalEvents())
        assertFailsWith<IllegalArgumentException> { repo.deleteExternalEvent(app, "task-1") }
        assertEquals(original, db.courses().byId(week7))
    }

    @Test
    fun `导入的文件里旧课没写 sourceCourseId，照样按 ID 认出应用并起来`() = runTest {
        val old = Course(id = week7, sourceId = Course.SOURCE_MANUAL, sourceCourseId = null, officialName = "晚自习")
        db.courses().insert(listOf(old.toEntity()))
        db.sessions().insert(listOf(CourseSession(week7, week7, null, DayOfWeek.THURSDAY, 9, 11, WeekSet.of(7)).toEntity()))

        assertTrue(repo.mergeExternalEvents())

        assertEquals(listOf(group), courses().map { it.id })
        assertEquals(listOf(week7), sessionsOf(group).map { it.id })
    }

    @Test
    fun `拾笺赶在启动合并之前重写一次，结果和先合并一样`() = runTest {
        seedOldFormat()

        val slot = thursday.copy(week = 8)
        assertEquals(EventWrite.CHANGED, repo.putExternalEvent(app, "task-2", "晚自习", null, slot))
        assertEquals(EventWrite.UNCHANGED, repo.putExternalEvent(app, "task-2", "晚自习", null, slot))

        assertEquals(listOf(group, "m1"), courses().map { it.id })
        assertMergedSettings()
        assertEquals(listOf(week7, week8), sessionsOf(group).map { it.id })
        assertEquals("A101", db.overrides().bySession(week8)?.location)
        assertFalse(repo.mergeExternalEvents())
    }

    @Test
    fun `拾笺赶在启动合并之前删掉最早那次，结果和先合并再删一样`() = runTest {
        seedOldFormat()

        assertEquals(ScheduleRepository.EventDeletion(true, true), repo.deleteExternalEvent(app, "task-1"))

        assertEquals(listOf(group, "m1"), courses().map { it.id })
        assertMergedSettings()
        assertEquals(listOf(week8), sessionsOf(group).map { it.id })
        assertFalse(repo.mergeExternalEvents())
    }
}
