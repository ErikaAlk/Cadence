package click.erikaalk.cadence.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.DiffEngine
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideField
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 同步落库和覆盖冲突：教务改了用户覆盖过的项，覆盖留着、冲突一直挂着，直到用户拿主意。
 * 真的 SQLite（Room 内存库），外键级联照跑；教务那边的课表直接给 [NormalizedSchedule]，走真的 [DiffEngine]。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemoteScheduleWriterTest {

    private lateinit var db: CadenceDatabase
    private lateinit var repo: ScheduleRepository
    private lateinit var writer: RemoteScheduleWriter

    private val session = "s1"

    @BeforeTest
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
        repo = ScheduleRepository(db, periods, emptyMap())
        writer = RemoteScheduleWriter(db)

        // 上一次同步拉下来的：高等数学周一 3-4 节，天山堂 A110，张三
        db.courses().upsert(listOf(Course("math", "lzu", "math", "高等数学").toEntity()))
        db.sessions().upsert(listOf(CourseSession(session, "math", "math-1", DayOfWeek.MONDAY, 3, 4, WeekSet.range(1, 16), "张三", "天山堂 A110").toEntity()))
        // 用户提前知道换了教室，自己覆盖成 A101
        repo.setOverride(SessionOverride(session, location = "天山堂 A101"))
    }

    @AfterTest
    fun tearDown() = db.close()

    /** 教务这一次给的课表：同一节课，教室、教师按参数给；[sessions] 为 false 时这门课一节都没有了。 */
    private suspend fun sync(location: String = "天山堂 A110", teacher: String = "张三", sessions: Boolean = true): List<OverrideConflict> {
        val remote = NormalizedSchedule(
            sourceId = "lzu",
            semester = null,
            courses = listOf(
                NormalizedCourse(
                    "math",
                    "高等数学",
                    if (sessions) listOf(NormalizedSession("math-1", DayOfWeek.MONDAY, 3, 4, WeekSet.range(1, 16), teacher, location)) else emptyList(),
                ),
            ),
        )
        return writer.apply(DiffEngine.diff(repo.coursesWithSessions(), remote))
    }

    private suspend fun pending() = OverrideConflicts.pending(repo.currentSchedule().sessions)

    private suspend fun override() = db.overrides().bySession(session)?.toModel()

    private suspend fun shownLocation() = repo.currentSchedule().sessions.single { it.id == session }.location

    @Test
    fun `教务改了覆盖过的教室：覆盖留着，教务的值照常更新，冲突挂在课表上`() = runTest {
        val reported = sync(location = "天山堂 B202")

        val expected = OverrideConflict(session, OverrideField.LOCATION, "高等数学", "周一 第 3-4 节", mine = "天山堂 A101", remote = "天山堂 B202")
        assertEquals(listOf(expected), reported)
        assertEquals("天山堂 A101", override()?.location)
        assertEquals("天山堂 B202", db.sessions().byId(session)!!.location)
        // 课表照旧按覆盖显示，冲突从库里推得出来：关掉 App 再开也还在
        assertEquals("天山堂 A101", shownLocation())
        assertEquals(listOf(expected), pending())
        // 下一次同步课表没变，冲突照样挂着
        assertEquals(emptyList(), sync(location = "天山堂 B202"))
        assertEquals(listOf(expected), pending())
    }

    @Test
    fun `教务改了这节课没覆盖的项，覆盖照样留着，也不算冲突`() = runTest {
        // 曾经整行 REPLACE：教务一改这节课的任何一项，覆盖就跟着级联删掉
        assertEquals(emptyList(), sync(teacher = "李四"))

        assertEquals("天山堂 A101", override()?.location)
        assertEquals("李四", db.sessions().byId(session)!!.teacher)
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `用教务的：清掉那一项，一项不剩就整条删掉，课表改按教务的显示`() = runTest {
        sync(location = "天山堂 B202")
        assertEquals(1, pending().size)

        repo.useRemote(session, OverrideField.LOCATION)

        assertNull(override())
        assertEquals("天山堂 B202", shownLocation())
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `保留我的：覆盖不动，冲突没了；教务再改又要问`() = runTest {
        sync(location = "天山堂 B202")

        repo.keepOverride(session, OverrideField.LOCATION)
        assertEquals("天山堂 A101", shownLocation())
        assertEquals(emptyList(), pending())
        assertEquals(emptyList(), sync(location = "天山堂 B202"))

        assertEquals("天山堂 C303", sync(location = "天山堂 C303").single().remote)
        assertEquals("天山堂 C303", pending().single().remote)
    }

    @Test
    fun `在详情里改了覆盖的教室，算拿过主意；只改教师的话教室的冲突还在`() = runTest {
        sync(location = "天山堂 B202")

        repo.setOverride(override()!!.copy(teacher = "王五"))
        assertEquals(OverrideField.LOCATION, pending().single().field)

        repo.setOverride(override()!!.copy(location = "天山堂 D404"))
        assertEquals(emptyList(), pending())
        assertEquals("王五", override()?.teacher)
    }

    @Test
    fun `同步删掉了那节课，冲突跟着没有；之后再点拿主意什么都不做`() = runTest {
        sync(location = "天山堂 B202")
        val stale = pending().single()

        sync(sessions = false)

        assertNull(db.sessions().byId(session))
        assertEquals(emptyList(), pending())
        repo.keepOverride(stale.sessionId, stale.field)
        repo.useRemote(stale.sessionId, stale.field)
        repo.setOverride(SessionOverride(session, location = "天山堂 A101"))
        assertNull(override())
    }
}
