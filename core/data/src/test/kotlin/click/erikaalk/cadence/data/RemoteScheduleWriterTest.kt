package click.erikaalk.cadence.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toModel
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
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 同步落库之后，用户给教务课设的本地覆盖还在。真的 SQLite：override 跟着 session、session 跟着 course 级联删除，
 * 改已有的行要是先删后插，覆盖就跟着没了。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemoteScheduleWriterTest {

    private lateinit var db: CadenceDatabase
    private lateinit var repo: ScheduleRepository
    private lateinit var writer: RemoteScheduleWriter

    private val monday = NormalizedSession(
        sourceSessionId = "s1",
        dayOfWeek = DayOfWeek.MONDAY,
        startPeriod = 3,
        endPeriod = 4,
        weeks = WeekSet.range(1, 16),
        teacher = "张老师",
        location = "天山堂A503",
    )

    @BeforeTest
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
        repo = ScheduleRepository(db, periods, emptyMap())
        writer = RemoteScheduleWriter(db, repo)
    }

    @AfterTest
    fun tearDown() = db.close()

    /** 教务上只有一门课、一节课。 */
    private fun remote(session: NormalizedSession, name: String = "数据结构") =
        NormalizedSchedule("school", null, listOf(NormalizedCourse("c1", name, listOf(session))))

    /** [SyncCoordinator.sync] 拉到课表之后走的就是这一步。这里每次都有变化，返回报出来的冲突。 */
    private suspend fun sync(session: NormalizedSession, name: String = "数据结构"): List<OverrideConflict> =
        (writer.commit(remote(session, name)) as SyncOutcome.Applied).conflicts

    /** 第一次同步导入这门课，用户把唯一那节课的教室改成 A101。返回这节课的 ID。 */
    private suspend fun importWithOverride(): String {
        sync(monday)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        return id
    }

    private suspend fun override(id: String) = db.overrides().bySession(id)?.toModel()

    @Test
    fun `教务改了教室，本地覆盖留着，远端教室原地更新，冲突报出来`() = runTest {
        val id = importWithOverride()

        val conflicts = sync(monday.copy(location = "天山堂B201"))

        assertEquals(SessionOverride(id, location = "A101"), override(id))
        assertEquals("天山堂B201", db.sessions().byId(id)?.location)
        assertEquals("A101", repo.currentSchedule().sessions.single().location)
        assertEquals(listOf(OverrideConflict("数据结构", "教室", "天山堂B201")), conflicts)
    }

    @Test
    fun `教务改了节次，用户只改过教室：覆盖留着，不报冲突`() = runTest {
        val id = importWithOverride()

        val conflicts = sync(monday.copy(startPeriod = 5, endPeriod = 6))

        assertEquals(SessionOverride(id, location = "A101"), override(id))
        with(db.sessions().byId(id)!!) {
            assertEquals(5, startPeriod)
            assertEquals(6, endPeriod)
        }
        assertEquals(emptyList(), conflicts)
    }

    @Test
    fun `教务什么都没改：不动课表，本地覆盖原样`() = runTest {
        val id = importWithOverride()

        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(monday)))
        assertEquals(SessionOverride(id, location = "A101"), override(id))
        assertEquals("天山堂A503", db.sessions().byId(id)?.location)
    }

    @Test
    fun `教务改了课名，这门课的上课安排和本地覆盖都留着`() = runTest {
        val id = importWithOverride()
        val courseId = db.sessions().byId(id)!!.courseId

        sync(monday, name = "数据结构（双语）")

        assertEquals("数据结构（双语）", db.courses().byId(courseId)?.officialName)
        assertEquals(listOf(id), db.sessions().byCourse(courseId).map { it.id })
        assertEquals(SessionOverride(id, location = "A101"), override(id))
    }
}
