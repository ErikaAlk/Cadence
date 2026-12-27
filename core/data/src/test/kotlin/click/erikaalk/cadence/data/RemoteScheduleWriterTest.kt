package click.erikaalk.cadence.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideField
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import click.erikaalk.cadence.provider.CampusWallet
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.ProviderSession
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderError
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import click.erikaalk.cadence.domain.DiffEngine
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 同步落库之后，用户给教务课设的本地覆盖还在；教务改了覆盖过的项，冲突一直挂着，直到用户拿主意。
 * 真的 SQLite：override 跟着 session、session 跟着 course 级联删除，改已有的行要是先删后插，覆盖就跟着没了。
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

    /** 教务上只有一门课；[sessions] 是空的时这门课一节都不剩了。 */
    private fun remote(vararg sessions: NormalizedSession, name: String = "数据结构") =
        NormalizedSchedule("school", null, listOf(NormalizedCourse("c1", name, sessions.toList())))

    /** [SyncCoordinator.sync] 拉到课表之后走的就是这一步。这里每次都有变化，返回报出来的冲突。 */
    private suspend fun sync(vararg sessions: NormalizedSession, name: String = "数据结构"): List<OverrideConflict> =
        (writer.commit(remote(*sessions, name = name)) as SyncOutcome.Applied).conflicts

    /** 第一次同步导入这门课，用户把唯一那节课的教室改成 A101。返回这节课的 ID。 */
    private suspend fun importWithOverride(): String {
        sync(monday)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        return id
    }

    /** 覆盖成 A101 时教务是 A503，这一项记下的就是它。 */
    private fun overriddenAt503(id: String) = SessionOverride(id, location = "A101", seen = OverrideSeen(location = "天山堂A503"))

    private suspend fun override(id: String) = db.overrides().bySession(id)?.toModel()

    private suspend fun ScheduleRepository.clearOverride(id: String) =
        clearOverride(currentSchedule().sessions.single { it.id == id })

    @Test
    fun `详情页清除操作不能删除之后重新修改的教室`() = runTest {
        val id = importWithOverride()
        val shown = repo.currentSchedule().sessions.single()
        repo.setOverride(shown) { it.copy(location = "B202") }
        assertEquals(false, repo.clearOverride(shown))
        assertEquals("B202", override(id)?.location)
    }

    @Test
    fun `详情页清除操作遇到新的教务调课时保留个人修改`() = runTest {
        val id = importWithOverride()
        val shown = repo.currentSchedule().sessions.single()
        sync(monday.copy(location = "B202"))
        assertEquals(false, repo.clearOverride(shown))
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(true, repo.clearOverride(repo.currentSchedule().sessions.single()))
        assertNull(override(id))
    }

    @Test
    fun `同课同教室的新排课有独立编号时不继承原记录的个人教室`() = runTest {
        val whole = monday.copy(endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(monday, whole.copy(sourceSessionId = "s2", startPeriod = 5))
        writer.commit(incoming)
        assertEquals(overriddenAt503(id), override(id))
        val added = db.sessions().getAll().single { it.sourceSessionId == "s2" }
        assertNull(override(added.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `整学期原样拆成互不重叠的周段时各周段继承个人教室`() = runTest {
        val whole = monday.copy(sourceSessionId = null)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(whole.copy(weeks = WeekSet.odd(1, 16)), whole.copy(weeks = WeekSet.even(1, 16)))
        writer.commit(incoming)
        val parts = db.sessions().getAll()
        assertEquals(2, parts.size)
        for (part in parts) assertEquals(overriddenAt503(part.id), override(part.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `拆周时有重叠或缺周的新增排课不继承个人教室`() = runTest {
        val whole = monday.copy(sourceSessionId = null)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        for (start in listOf(8, 10)) {
            sync(whole.copy(weeks = WeekSet.range(1, 8)), whole.copy(weeks = WeekSet.range(start, 16)))
            assertNull(override(db.sessions().getAll().single { it.id != id }.id))
            sync(whole)
            assertEquals(overriddenAt503(id), override(id))
        }
    }

    @Test
    fun `整段拆成三段时新增两段一起保留个人教室`() = runTest {
        val whole = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(whole.copy(endPeriod = 2), whole.copy(startPeriod = 3, endPeriod = 4), whole.copy(startPeriod = 5))
        writer.commit(incoming)
        val parts = db.sessions().getAll()
        assertEquals(3, parts.size)
        for (part in parts) assertEquals(overriddenAt503(part.id), override(part.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `个人排课备注不影响教务拆段时继承教室`() = runTest {
        val whole = monday.copy(endPeriod = 6)
        sync(whole)
        val original = db.sessions().getAll().single()
        db.sessions().update(original.copy(note = "带实验报告"))
        repo.setOverride(SessionOverride(original.id, location = "A101"))
        val incoming = remote(monday, whole.copy(startPeriod = 5))
        writer.commit(incoming)
        val parts = db.sessions().getAll()
        assertEquals(2, parts.size)
        assertEquals("带实验报告", parts.single { it.id == original.id }.note)
        for (part in parts) assertEquals(overriddenAt503(part.id), override(part.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `拆段时教师和教室两端的空白不影响个人教室继承`() = runTest {
        val whole = monday.copy(endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(monday.copy(teacher = " 张老师 "), whole.copy(startPeriod = 5, location = "　天山堂A503 "))
        val applied = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(emptyList(), applied.conflicts)
        val parts = db.sessions().getAll()
        assertEquals(2, parts.size)
        for (part in parts) assertEquals(overriddenAt503(part.id), override(part.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `同一排课编号拆成连续两段时各段保留个人教室`() = runTest {
        val whole = monday.copy(endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(monday, whole.copy(startPeriod = 5))
        writer.commit(incoming)
        val parts = db.sessions().getAll()
        assertEquals(2, parts.size)
        for (part in parts) assertEquals(overriddenAt503(part.id), override(part.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `整段排课拆为独立时段时各段保留个人教室教师和星期`() = runTest {
        val whole = monday.copy(sourceSessionId = null, endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, dayOfWeek = DayOfWeek.TUESDAY, location = "C303", teacher = "陈老师"))
        val original = override(id)!!
        val incoming = remote(whole.copy(endPeriod = 4), whole.copy(startPeriod = 5),
            whole.copy(startPeriod = 7, endPeriod = 8))
        writer.commit(incoming)
        val saved = db.sessions().getAll().sortedBy { it.startPeriod }
        assertEquals(3, saved.size)
        for (part in saved.take(2)) assertEquals(original.copy(sessionId = part.id), override(part.id))
        assertNull(override(saved.last().id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        repo.clearOverride(saved[1].id)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        assertNull(override(saved[1].id))
    }

    @Test
    fun `拆段后各段保留待确认的教室冲突且起止节次只保留一份`() = runTest {
        val whole = monday.copy(sourceSessionId = null, endPeriod = 6)
        sync(whole)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303", startPeriod = 1, endPeriod = 2))
        val moved = whole.copy(location = "B201")
        sync(moved)
        val incoming = remote(moved.copy(endPeriod = 4), moved.copy(startPeriod = 5))
        val changes = writer.commit(incoming) as SyncOutcome.Applied
        val added = db.sessions().getAll().single { it.id != id }
        val inherited = override(added.id)!!
        assertNull(inherited.startPeriod)
        assertNull(inherited.endPeriod)
        assertEquals(whole.location, inherited.seen.location)
        assertEquals(setOf(id, added.id), changes.conflicts.filter { it.mine == "C303" }.map { it.sessionId }.toSet())
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `其他教室的独立修改不会拆开已经合并的课程`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1)
        val other = full.copy(startPeriod = 2, endPeriod = 2, location = "B201")
        sync(full, other)
        val id = db.sessions().getAll().single { it.startPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val merged = remote(full.copy(originalPeriods = listOf(1..4, 2..2)), other)
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        assertEquals("A101", override(id)?.location)
    }

    @Test
    fun `新增整学期连排且延长后半学期时保留原时段的完整个人修改`() = runTest {
        val original = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2)
        sync(original)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val added = monday.copy(sourceSessionId = null, weeks = WeekSet.range(1, 17))
        val parts = listOf(original.copy(weeks = WeekSet.range(1, 8)), original.copy(weeks = WeekSet.range(9, 17)), added)
        val incoming = remote(added.copy(startPeriod = 1, originalPeriods = listOf(1..2, 3..4), beforeWeekMerge = parts))
        writer.commit(incoming)
        val saved = db.sessions().byId(id)!!.toModel()
        assertEquals(original.weeks, saved.weeks)
        assertEquals(1..2, saved.startPeriod..saved.endPeriod)
        assertEquals("C303", override(id)?.location)
        val others = db.sessions().getAll().filterNot { it.id == id }.map { it.toModel() }
        assertEquals(WeekSet.of(17), others.single { it.startPeriod == 1 }.weeks)
        assertEquals(added.weeks, others.single { it.startPeriod == 3 }.weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `学校直接统一两间教室并连排时后半学期的修改只跟随后半学期`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.range(1, 8))
        val second = first.copy(weeks = WeekSet.range(9, 16), location = "B201")
        sync(first, second)
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val incoming = remote(monday.copy(sourceSessionId = null, startPeriod = 1, originalPeriods = listOf(1..2, 3..4)))
        val result = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(id, result.conflicts.single().sessionId)
        assertEquals(second.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `前两节合并教室后个人修改只保留在后半学期且不转移到新增连排`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.range(1, 8))
        val second = first.copy(weeks = WeekSet.range(9, 16))
        val added = monday.copy(sourceSessionId = null)
        sync(first, second.copy(location = "B201"))
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val incoming = remote(added.copy(startPeriod = 1, originalPeriods = listOf(1..2, 3..4),
            beforeWeekMerge = listOf(first, second, added)))
        val result = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(id, result.conflicts.single().sessionId)
        val saved = db.sessions().byId(id)!!.toModel()
        assertEquals(1..2, saved.startPeriod..saved.endPeriod)
        assertEquals(second.weeks, saved.weeks)
        assertEquals("C303", override(id)?.location)
        assertNull(override(db.sessions().getAll().single { it.startPeriod == 3 }.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        repo.clearOverride(id)
        writer.commit(incoming)
        assertEquals(4, db.sessions().getAll().single().endPeriod)
    }

    @Test
    fun `相邻课程周次扩展后保留后段的个人修改直到主动清除`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2)
        val second = monday.copy(sourceSessionId = null, weeks = WeekSet.range(9, 16))
        sync(first, second)
        val id = db.sessions().getAll().single { it.startPeriod == 3 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val merged = remote(first.copy(endPeriod = 4, originalPeriods = listOf(1..2, 3..4)))
        writer.commit(merged)
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(WeekSet.range(1, 16), db.sessions().getAll().single { it.id == id }.toModel().weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        repo.clearOverride(id)
        writer.commit(merged)
        val combined = db.sessions().getAll().single()
        assertEquals(1..4, combined.startPeriod..combined.endPeriod)
    }

    @Test
    fun `同一时段多个教室只有被修改的教室保留跨周分段`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1, weeks = WeekSet.of(1, 2))
        val part = full.copy(startPeriod = 2, endPeriod = 2, weeks = WeekSet.of(2))
        val other = full.copy(location = "B202")
        val otherPart = part.copy(location = "B202")
        sync(full, part, other, otherPart)
        val id = db.sessions().getAll().single { it.startPeriod == 2 && it.location == full.location }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val merged = remote(other.copy(beforeWeekMerge = listOf(other, otherPart)), full.copy(beforeWeekMerge = listOf(full, part)))
        writer.commit(merged)
        assertEquals(3, db.sessions().getAll().size)
        assertEquals(id, db.sessions().getAll().single { it.startPeriod == 2 }.id)
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
    }

    @Test
    fun `跨周合并后学校仅更换教师不会扩大个人教室的生效周次`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1))
        val second = first.copy(endPeriod = 3, weeks = WeekSet.of(2))
        sync(first, second)
        val id = db.sessions().getAll().single { it.endPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val parts = listOf(first.copy(weeks = WeekSet.of(1, 2)), second.copy(startPeriod = 2))
            .map { it.copy(teacher = "李老师") }
        val updated = listOf(first, second).map { it.copy(teacher = "李老师", beforeWeekMerge = parts) }
        writer.commit(remote(*updated.toTypedArray()))
        val sessions = db.sessions().getAll().map { it.toModel() }
        assertEquals(WeekSet.of(1), sessions.single { it.id == id }.weeks)
        assertEquals(1, sessions.single { it.weeks == WeekSet.of(2) }.startPeriod)
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(*updated.toTypedArray())))
    }

    @Test
    fun `重叠周段只保留一次共同周且个人教室按修改范围还原`() = runTest {
        val first = monday.copy(sourceSessionId = null, weeks = WeekSet.range(1, 4), location = "B201")
        val second = monday.copy(sourceSessionId = null, weeks = WeekSet.range(5, 7))
        sync(first, second)
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(second.copy(weeks = WeekSet.range(1, 3)), second.copy(weeks = WeekSet.of(4)), second)
        val incoming = remote(second.copy(weeks = WeekSet.range(1, 7), beforeWeekMerge = parts))
        val result = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(id, result.conflicts.single().sessionId)
        assertEquals(first.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals(second.weeks, db.sessions().getAll().single { it.id != id }.toModel().weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `学期中停课一周时保留其余周次的个人教室`() = runTest {
        val full = monday.copy(sourceSessionId = null)
        sync(full)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(WeekSet.range(1, 8), WeekSet.range(10, 16)).map { full.copy(weeks = it) }
        val merged = full.copy(weeks = full.weeks - WeekSet.of(9), beforeWeekMerge = parts)
        writer.commit(remote(merged))
        assertEquals(merged.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(1, db.sessions().getAll().size)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(merged)))
    }

    @Test
    fun `新增周并入后半学期时旧教室修改仍覆盖全部原周次`() = runTest {
        val full = monday.copy(sourceSessionId = null)
        sync(full)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(WeekSet.range(1, 8), WeekSet.range(9, 17)).map { full.copy(weeks = it) }
        val updated = remote(full.copy(weeks = WeekSet.range(1, 17), beforeWeekMerge = parts))
        writer.commit(updated)
        assertEquals(full.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(WeekSet.of(17), db.sessions().getAll().single { it.id != id }.toModel().weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(updated))
        repo.clearOverride(id)
        writer.commit(updated)
        assertEquals(WeekSet.range(1, 17), db.sessions().getAll().single().toModel().weeks)
    }

    @Test
    fun `新增周段不拆散原本覆盖多个周段的个人修改`() = runTest {
        val full = monday.copy(sourceSessionId = null)
        sync(full)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(WeekSet.range(1, 8), WeekSet.range(9, 16), WeekSet.of(17)).map { full.copy(weeks = it) }
        val merged = full.copy(weeks = WeekSet.range(1, 17), beforeWeekMerge = parts)
        writer.commit(remote(merged))
        assertEquals(full.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(WeekSet.of(17), db.sessions().getAll().single { it.id != id }.toModel().weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(merged)))
    }

    @Test
    fun `教务只改课名时直接保留连排和个人设置`() = runTest {
        val slot = monday.copy(originalPeriods = listOf(3..3, 4..4))
        sync(slot)
        val local = repo.coursesWithSessions("school")
        val id = local.single().sessions.single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val renamed = remote(slot, name = "数据结构实验")
        var queries = 0
        val diff = DiffEngine.diffWithOverrides(local, renamed) {
            queries++
            db.overrides().bySource("school").mapTo(hashSetOf()) { it.sessionId }
        }
        assertEquals(0, queries)
        assertEquals(1, diff.changeCount)
        assertEquals("数据结构实验", diff.changedCourses.single().nameChange?.to)
        writer.commit(renamed)
        assertEquals("C303", override(id)?.location)
        assertEquals("数据结构实验", db.courses().getAll().single().officialName)
    }

    @Test
    fun `连排课只改变返回顺序时不查询个人修改且保留重复次数`() = runTest {
        val first = monday.copy(originalPeriods = listOf(3..3, 4..4))
        val second = first.copy(dayOfWeek = DayOfWeek.FRIDAY)
        writer.commit(remote(first, first, second))
        val local = repo.coursesWithSessions("school")
        val stored = local.single().sessions
        assertEquals(3, stored.size)
        var queries = 0
        suspend fun compare(vararg sessions: NormalizedSession) = DiffEngine.diffWithOverrides(local, remote(*sessions)) {
            queries++
            db.overrides().bySource("school").mapTo(hashSetOf()) { it.sessionId }
        }
        val reordered = if (stored.first().dayOfWeek == first.dayOfWeek) listOf(second, first, first)
            else listOf(first, first, second)
        assertEquals(false, compare(*reordered.toTypedArray()).hasChanges)
        assertEquals(0, queries)
        assertEquals(true, compare(first, second, second).hasChanges)
        assertEquals(1, queries)
    }

    @Test
    fun `原样同步跳过个人修改查询且多门连排变化只查询一次`() = runTest {
        val slot = monday.copy(originalPeriods = listOf(3..3, 4..4))
        fun schedule(session: NormalizedSession) = remote().copy(courses = (1..3).map {
            NormalizedCourse("c$it", "课程$it", listOf(session.copy(sourceSessionId = "s$it")))
        })
        writer.commit(schedule(slot))
        val local = repo.coursesWithSessions("school")
        val id = local.first().sessions.single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        var queries = 0
        suspend fun compare(session: NormalizedSession) = DiffEngine.diffWithOverrides(local, schedule(session)) {
            queries++
            db.overrides().bySource("school").mapTo(hashSetOf()) { it.sessionId }
        }
        assertEquals(false, compare(slot).hasChanges)
        assertEquals(0, queries)
        assertEquals(3, compare(slot.copy(location = "B201")).changedCourses.size)
        assertEquals(1, queries)
    }

    @Test
    fun `学校同时合并周次和节次时个人教室只保留在原周段的前两节`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1)
        val first = full.copy(endPeriod = 2, weeks = WeekSet.range(1, 8))
        val second = first.copy(weeks = WeekSet.range(9, 16), location = "B201")
        sync(first, second, full.copy(startPeriod = 3))
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val conflicts = sync(full)
        val saved = db.sessions().byId(id)!!.toModel()
        assertEquals(second.weeks, saved.weeks)
        assertEquals(1..2, saved.startPeriod..saved.endPeriod)
        assertEquals("C303", override(id)?.location)
        assertEquals(id, conflicts.single().sessionId)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(full)))
        repo.clearOverride(id)
        sync(full)
        assertEquals(1, db.sessions().getAll().size)
    }

    @Test
    fun `学校只返回整学期一条排课时保留后半学期单独修改的教室`() = runTest {
        val full = monday.copy(sourceSessionId = null)
        val first = full.copy(weeks = WeekSet.range(1, 8))
        val second = full.copy(weeks = WeekSet.range(9, 16), location = "B201")
        sync(first, second)
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val conflicts = sync(full)
        assertEquals(second.weeks, db.sessions().byId(id)?.toModel()?.weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(id, conflicts.single().sessionId)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(full)))
        repo.clearOverride(id)
        sync(full)
        assertEquals(full.weeks, db.sessions().getAll().single().toModel().weeks)
    }

    @Test
    fun `教务统一前后半学期教室时后段个人修改只影响后半学期`() = runTest {
        val full = monday.copy(sourceSessionId = null)
        val first = full.copy(weeks = WeekSet.range(1, 8))
        val second = full.copy(weeks = WeekSet.range(9, 16))
        sync(first, second.copy(location = "B201"))
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val merged = full.copy(beforeWeekMerge = listOf(first, second))
        val conflict = sync(merged).single()
        assertEquals(id, conflict.sessionId)
        assertEquals("C303", conflict.mine)
        assertEquals(full.location, conflict.remote)
        assertEquals(second.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(merged)))
        repo.clearOverride(id)
        sync(merged)
        assertEquals(full.weeks, db.sessions().getAll().single().toModel().weeks)
    }

    @Test
    fun `每周前后都延长课时时原个人教室只保留在中间两节`() = runTest {
        val original = monday.copy(sourceSessionId = null, startPeriod = 2, endPeriod = 3)
        sync(original)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val incoming = remote(original.copy(
            startPeriod = 1, endPeriod = 4, originalPeriods = listOf(1..2, 2..3, 3..4),
        ))
        writer.commit(incoming)
        val saved = db.sessions().getAll().sortedBy { it.startPeriod }
        assertEquals(listOf(1..1, 2..3, 4..4), saved.map { it.startPeriod..it.endPeriod })
        assertEquals(id, saved[1].id)
        assertEquals("C303", override(id)?.location)
        assertNull(override(saved.first().id))
        assertNull(override(saved.last().id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `多个周段合并并延长第二周时同一节不会重复上课`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.range(1, 4))
        sync(first)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(
            first.copy(weeks = WeekSet.of(1, 2)), first.copy(weeks = WeekSet.of(3)),
            first.copy(weeks = WeekSet.of(4, 5)), first.copy(startPeriod = 2, endPeriod = 3, weeks = WeekSet.of(2)),
        )
        val incoming = remote(
            first.copy(weeks = WeekSet.of(1, 3, 4, 5), beforeWeekMerge = parts),
            first.copy(endPeriod = 3, weeks = WeekSet.of(2), beforeWeekMerge = parts),
        )
        writer.commit(incoming)
        val sessions = db.sessions().getAll().map { it.toModel() }
        assertEquals(first.weeks, sessions.single { it.id == id }.weeks)
        assertEquals("C303", override(id)?.location)
        assertEquals(3, sessions.single { it.endPeriod == 3 }.startPeriod)
        assertEquals(WeekSet.of(5), sessions.single { it.id != id && it.startPeriod == 1 }.weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `改过教室的课仅第二周延长时只增加缺少的节次`() = runTest {
        val original = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1, 2))
        sync(original)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val extra = original.copy(startPeriod = 2, endPeriod = 3, weeks = WeekSet.of(2))
        val parts = listOf(original, extra)
        val incoming = remote(
            original.copy(weeks = WeekSet.of(1), beforeWeekMerge = parts),
            extra.copy(startPeriod = 1, beforeWeekMerge = parts),
        )
        writer.commit(incoming)
        val saved = db.sessions().getAll().map { it.toModel() }
        assertEquals("C303", override(id)?.location)
        assertEquals(original.weeks, saved.single { it.id == id }.weeks)
        val extension = saved.single { it.id != id }
        assertEquals(3..3, extension.startPeriod..extension.endPeriod)
        assertEquals(WeekSet.of(2), extension.weeks)
        assertNull(override(extension.id))
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        repo.clearOverride(id)
        writer.commit(incoming)
        assertEquals(1..3, db.sessions().getAll().map { it.toModel() }.single { 2 in it.weeks }.let { it.startPeriod..it.endPeriod })
    }

    @Test
    fun `仅第二周延长课时时第三四周的个人教室仍只作用于原周段`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1, 2))
        val later = first.copy(weeks = WeekSet.of(3, 4))
        val extra = first.copy(startPeriod = 2, endPeriod = 3, weeks = WeekSet.of(2))
        sync(first, later.copy(location = "B201"))
        val id = db.sessions().getAll().single { it.location == "B201" }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val parts = listOf(first, later, extra)
        val incoming = remote(
            first.copy(weeks = WeekSet.of(1, 3, 4), beforeWeekMerge = parts),
            extra.copy(startPeriod = 1, beforeWeekMerge = parts),
        )
        val outcome = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(id, outcome.conflicts.single().sessionId)
        assertEquals(later.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals("C303", override(id)?.location)
        val secondWeek = db.sessions().getAll().map { it.toModel() }.filter { 2 in it.weeks }
        assertEquals(listOf(1..3), secondWeek.map { it.startPeriod..it.endPeriod })
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        repo.clearOverride(id)
        writer.commit(incoming)
        assertEquals(2, db.sessions().getAll().size)
    }

    @Test
    fun `全学期统一连排同时更换教师时单周个人教室仅保留在原周次`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1))
        val combined = first.copy(endPeriod = 4, weeks = WeekSet.range(2, 16))
        sync(first, combined)
        val id = db.sessions().getAll().single { it.endPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(combined.copy(
            teacher = "李", weeks = WeekSet.range(1, 16), originalPeriods = listOf(1..2, 3..4),
        ))
        writer.commit(incoming)
        assertEquals(first.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(setOf("李"), db.sessions().getAll().map { it.teacher }.toSet())
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `全学期改成统一连排后原先整段上课的周次不继承分段教室`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1))
        val combined = first.copy(endPeriod = 4, weeks = WeekSet.range(2, 16))
        sync(first, combined)
        val id = db.sessions().getAll().single { it.endPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val incoming = remote(combined.copy(weeks = WeekSet.range(1, 16), originalPeriods = listOf(1..2, 3..4)))
        writer.commit(incoming)
        assertEquals(first.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals(overriddenAt503(id), override(id))
        val other = db.sessions().getAll().filter { it.id != id }.map { it.toModel() }
        assertEquals(combined.weeks, other.single { it.startPeriod == 1 }.weeks)
        assertEquals(first.weeks, other.single { it.startPeriod == 3 }.weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
        repo.clearOverride(id)
        writer.commit(incoming)
        assertEquals(WeekSet.range(1, 16), db.sessions().getAll().single().toModel().weeks)
    }

    @Test
    fun `新增连排覆盖原单周时个人教室不扩展到其他周次`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(1))
        val middle = first.copy(endPeriod = 4, weeks = WeekSet.of(2, 3))
        val last = first.copy(startPeriod = 3, endPeriod = 4, weeks = WeekSet.of(4))
        sync(first, middle, last)
        val id = db.sessions().getAll().single { it.endPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val original = listOf(first.copy(weeks = WeekSet.range(1, 3)), last.copy(weeks = WeekSet.range(1, 4)))
        val updated = remote(
            middle.copy(weeks = WeekSet.range(1, 3), beforeWeekMerge = original),
            last.copy(beforeWeekMerge = original),
        )
        writer.commit(updated)
        assertEquals(first.weeks, db.sessions().byId(id)!!.toModel().weeks)
        assertEquals(overriddenAt503(id), override(id))
        val sessions = db.sessions().getAll().map { it.toModel() }
        assertEquals(middle.weeks, sessions.single { it.startPeriod == 1 && it.endPeriod == 4 }.weeks)
        assertEquals(WeekSet.of(1, 4), sessions.single { it.startPeriod == 3 }.weeks)
        assertEquals(SyncOutcome.NoChanges, writer.commit(updated))
    }

    @Test
    fun `共同上课的周次合并时个人教室仍只作用于原有后两节`() = runTest {
        val first = monday.copy(sourceSessionId = null, startPeriod = 1, endPeriod = 2, weeks = WeekSet.range(1, 3))
        val second = monday.copy(sourceSessionId = null, weeks = WeekSet.range(2, 4))
        sync(first, second)
        val id = db.sessions().getAll().single { it.startPeriod == 3 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val original = listOf(first, second)
        val merged = remote(
            first.copy(weeks = WeekSet.of(1), beforeWeekMerge = original),
            first.copy(endPeriod = 4, weeks = WeekSet.of(2, 3), beforeWeekMerge = original),
            second.copy(weeks = WeekSet.of(4), beforeWeekMerge = original),
        )
        writer.commit(merged)
        assertEquals(overriddenAt503(id), override(id))
        val stored = db.sessions().getAll()
        assertEquals(2, stored.size)
        assertEquals(second.weeks, stored.single { it.id == id }.toModel().weeks)
        assertEquals(3, stored.single { it.id == id }.startPeriod)
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        repo.clearOverride(id)
        writer.commit(merged)
        assertEquals(3, db.sessions().getAll().size)
    }

    @Test
    fun `跨周重叠课程保留个人修改对应的原周次`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1)
        val second = full.copy(startPeriod = 2, endPeriod = 2, weeks = WeekSet.of(2))
        sync(full, second)
        val id = db.sessions().getAll().single { it.startPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val merged = remote(full.copy(beforeWeekMerge = listOf(full, second)))
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        assertEquals(overriddenAt503(id), override(id))
        repo.clearOverride(id)
        assertEquals(true, writer.commit(merged) is SyncOutcome.Applied)
        assertEquals(1, db.sessions().getAll().single().startPeriod)
    }

    @Test
    fun `重复单节不删除后半段的个人教室也不重复排课`() = runTest {
        val second = monday.copy(sourceSessionId = null)
        val first = second.copy(startPeriod = 1, endPeriod = 2)
        sync(first, second.copy(location = "B201"))
        val id = db.sessions().getAll().single { it.startPeriod == 3 }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val incoming = remote(first.copy(endPeriod = 4, originalPeriods = listOf(1..2, 3..4, 3..3)))
        val result = writer.commit(incoming) as SyncOutcome.Applied
        assertEquals(id, result.conflicts.single().sessionId)
        assertEquals("C303", override(id)?.location)
        assertEquals(2, db.sessions().getAll().size)
        assertEquals(4, db.sessions().byId(id)!!.endPeriod)
        assertEquals(SyncOutcome.NoChanges, writer.commit(incoming))
    }

    @Test
    fun `独立编号或中间有空档的排课不把整段拆回旧时段`() = runTest {
        val first = monday.copy(startPeriod = 1, endPeriod = 2)
        val other = monday.copy(dayOfWeek = DayOfWeek.TUESDAY, sourceSessionId = null)
        sync(first, monday.copy(sourceSessionId = "s2"), other.copy(startPeriod = 1, endPeriod = 1), other)
        for (row in db.sessions().getAll().filter { it.startPeriod == 3 }) {
            repo.setOverride(SessionOverride(row.id, location = "C303"))
        }
        val merged = remote(monday.copy(startPeriod = 1), other.copy(startPeriod = 1))
        writer.commit(merged)
        assertEquals(listOf(1..4, 1..4), db.sessions().getAll().map { it.startPeriod..it.endPeriod })
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
    }

    @Test
    fun `前半学期已有整段不影响后半学期的分段修改`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1, weeks = WeekSet.range(1, 8))
        val later = full.copy(weeks = WeekSet.range(9, 16))
        sync(full, later.copy(endPeriod = 2), later.copy(startPeriod = 3))
        val id = db.sessions().getAll().single { it.startPeriod == 3 }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(full, later)))
        assertEquals("C303", override(id)?.location)
    }

    @Test
    fun `学校直接将两段课合为整段时自定义教室仍只用于后两节`() = runTest {
        val first = monday.copy(startPeriod = 1, endPeriod = 2)
        sync(first, monday)
        val id = db.sessions().getAll().single { it.startPeriod == 3 }.id
        repo.setOverride(SessionOverride(id, location = "C303"))
        val merged = remote(monday.copy(startPeriod = 1, location = "B201"))
        val result = writer.commit(merged) as SyncOutcome.Applied
        assertEquals(id, result.conflicts.single().sessionId)
        val saved = repo.currentSchedule().sessions.sortedBy { it.startPeriod }
        assertEquals(listOf(1..2, 3..4), saved.map { it.startPeriod..it.endPeriod })
        assertEquals(listOf("B201", "C303"), saved.map { it.location })
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        repo.clearOverride(id)
        assertEquals(true, writer.commit(merged) is SyncOutcome.Applied)
        assertEquals(1, db.sessions().getAll().size)
    }

    @Test
    fun `教务合并周次时不同周的个人备注仍各自保留`() = runTest {
        sync(monday.copy(weeks = WeekSet.range(1, 8)), monday.copy(weeks = WeekSet.range(9, 16)))
        val saved = db.sessions().getAll().map { it.copy(note = "上课周次 ${it.toModel().weeks}") }
        db.sessions().updateAll(saved)
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(monday)))
        assertEquals(saved.toSet(), db.sessions().getAll().toSet())
    }

    @Test
    fun `教务合并节次时保留只属于第二节的个人备注`() = runTest {
        val whole = monday.copy(sourceSessionId = null, startPeriod = 1)
        sync(whole, whole.copy(startPeriod = 2, endPeriod = 2))
        val second = db.sessions().getAll().single { it.startPeriod == 2 }.copy(note = "交报告")
        db.sessions().update(second)
        val merged = remote(whole.copy(originalPeriods = listOf(1..4, 2..2)))
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        assertEquals(second, db.sessions().byId(second.id))
        db.sessions().update(second.copy(note = null))
        assertEquals(true, writer.commit(merged) is SyncOutcome.Applied)
        assertEquals(1, db.sessions().getAll().size)
    }

    @Test
    fun `合并重叠课程时保留单独修改过的分段且清除覆盖后正常合并`() = runTest {
        val full = monday.copy(sourceSessionId = null, startPeriod = 1)
        val second = full.copy(startPeriod = 2, endPeriod = 2)
        sync(full, second)
        val id = db.sessions().getAll().single { it.startPeriod == 2 }.id
        repo.setOverride(SessionOverride(id, location = "A101"))
        val merged = remote(full.copy(originalPeriods = listOf(1..4, 2..2)))
        assertEquals(SyncOutcome.NoChanges, writer.commit(merged))
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(2, db.sessions().getAll().size)
        repo.clearOverride(id)
        assertEquals(true, writer.commit(merged) is SyncOutcome.Applied)
        assertEquals(1, db.sessions().getAll().single().startPeriod)
    }

    /** 课表上挂着的冲突，和界面上看到的是同一份：从库里推出来。 */
    private suspend fun pending() = OverrideConflicts.pending(repo.currentSchedule().sessions)

    @Test
    fun `多门课跨批撤销排课时保留剩余课时及其他来源的个人修改`() = runTest {
        val courses = (1..3).map { index ->
            val slots = (1..340).map { monday.copy(sourceSessionId = "s$index-$it", location = "教室$it") }
            NormalizedCourse("c$index", "课程$index", slots)
        }
        val schedule = remote().copy(courses = courses)
        writer.commit(schedule)
        writer.commit(remote(monday).copy(sourceId = "other"))
        val keep = db.sessions().getAll().filter { it.location == "教室340" || it.location == monday.location }
        assertEquals(4, keep.size)
        for (session in keep) repo.setOverride(SessionOverride(session.id, location = "A101"))
        val reduced = schedule.copy(courses = courses.map { it.copy(sessions = it.sessions.takeLast(1)) })
        writer.commit(reduced)
        assertEquals(keep.map { it.id }.toSet(), db.sessions().getAll().map { it.id }.toSet())
        for (session in keep) assertEquals("A101", override(session.id)?.location)
        assertEquals(SyncOutcome.NoChanges, writer.commit(reduced))
    }

    @Test
    fun `多门课同时调课时批量读取本来源个人修改并保留全部冲突`() = runTest {
        val courses = (1..12).map { index ->
            NormalizedCourse("c$index", "课程$index", listOf(monday.copy(location = "原教室$index")))
        }
        val schedule = remote().copy(courses = courses)
        writer.commit(schedule)
        writer.commit(remote(monday).copy(sourceId = "other"))
        for (session in db.sessions().getAll()) repo.setOverride(SessionOverride(session.id, location = "个人教室"))
        val edits = db.overrides().bySource("school")
        assertEquals(12, edits.size)
        assertEquals(1, db.overrides().bySource("other").size)
        val selected = edits.take(2)
        assertEquals(selected.toSet(), db.overrides().bySessions(selected.map { it.sessionId }).toSet())
        val changed = courses.map { it.copy(sessions = listOf(monday.copy(location = "新教室"))) }
        val result = writer.commit(schedule.copy(courses = changed)) as SyncOutcome.Applied
        assertEquals(12, result.conflicts.size)
        assertEquals(edits.map { it.sessionId }.toSet(), result.conflicts.map { it.sessionId }.toSet())
        assertEquals(pending(), result.conflicts)
    }

    @Test
    fun `调课后结束早于本地开始时保留上次确认的节次直到本人处理`() = runTest {
        sync(monday)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, startPeriod = 4, location = "A101"))
        val original = override(id)
        val conflict = sync(monday.copy(startPeriod = 1, endPeriod = 2)).single()
        assertEquals("第 4 节", conflict.mine)
        assertEquals("第 1-2 节", conflict.remote)
        assertEquals(1, repo.currentSchedule().sessions.single().periodCount)
        assertEquals(original, override(id))
        repo.keepOverride(conflict)
        assertEquals(emptyList(), pending())
        assertEquals(4, repo.currentSchedule().sessions.single().endPeriod)
        assertEquals("A101", override(id)?.location)
        val next = sync(monday.copy(startPeriod = 7, endPeriod = 8)).single()
        assertEquals("第 4 节", next.mine)
    }

    @Test
    fun `调课后开始晚于本地结束时可采用教务新安排`() = runTest {
        sync(monday)
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, endPeriod = 3))
        val conflict = sync(monday.copy(startPeriod = 7, endPeriod = 8)).single()
        assertEquals("第 3 节", conflict.mine)
        assertEquals(1, repo.currentSchedule().sessions.single().periodCount)
        repo.useRemote(conflict)
        assertNull(override(id))
        assertEquals(7, repo.currentSchedule().sessions.single().startPeriod)
        assertEquals(8, repo.currentSchedule().sessions.single().endPeriod)
    }

    @Test
    fun `重复教务排课编号换序和改教室时保留各自的个人覆盖`() = runTest {
        val friday = monday.copy(dayOfWeek = DayOfWeek.FRIDAY, startPeriod = 7, endPeriod = 8, location = "B")
        sync(monday, friday)
        val original = repo.currentSchedule().sessions.associate { it.dayOfWeek to it.id }
        val id = original.getValue(DayOfWeek.MONDAY)
        repo.setOverride(SessionOverride(id, location = "A101"))
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(friday, monday)))
        val conflicts = sync(friday.copy(location = "C"), monday.copy(location = "D"))
        assertEquals("D", conflicts.single().remote)
        val after = repo.currentSchedule().sessions
        assertEquals(original, after.associate { it.dayOfWeek to it.id })
        assertEquals("A101", after.single { it.dayOfWeek == DayOfWeek.MONDAY }.location)
        assertEquals("C", after.single { it.dayOfWeek == DayOfWeek.FRIDAY }.location)
    }

    @Test
    fun `同名同节次的班级换教室并倒序返回时保留对应教师的个人修改`() = runTest {
        val first = monday.copy(sourceSessionId = null, teacher = "甲老师", location = "A")
        val second = first.copy(teacher = "乙老师", location = "B")
        fun schedule(vararg sessions: NormalizedSession) =
            NormalizedSchedule("school", null, sessions.map { NormalizedCourse(null, "实验", listOf(it)) })
        writer.commit(schedule(first, second))
        for (entry in repo.currentSchedule().sessions) {
            repo.setNote(entry.course, "备注 ${entry.teacher}")
            repo.setOverride(SessionOverride(entry.id, location = "自选 ${entry.teacher}"))
        }
        val result = writer.commit(schedule(second.copy(location = "C"), first.copy(location = "D"))) as SyncOutcome.Applied
        assertEquals(2, result.conflicts.size)
        for (entry in repo.currentSchedule().sessions) {
            assertEquals("备注 ${entry.teacher}", entry.course.note)
            assertEquals("自选 ${entry.teacher}", entry.location)
        }
    }

    @Test
    fun `无编号同名课程换序后仍保留两门课的备注和覆盖`() = runTest {
        val first = monday.copy(sourceSessionId = null)
        val second = first.copy(dayOfWeek = DayOfWeek.FRIDAY, startPeriod = 7, endPeriod = 8, location = "B", teacher = "李老师")
        fun schedule(vararg sessions: NormalizedSession) =
            NormalizedSchedule("school", null, sessions.map { NormalizedCourse(null, "实验", listOf(it)) })
        writer.commit(schedule(first, second))
        val records = repo.currentSchedule().sessions
        for (entry in records) {
            repo.setNote(entry.course, "原课程 ${entry.startPeriod}")
            repo.setOverride(SessionOverride(entry.id, location = "自选${entry.startPeriod}"))
        }
        val saved = repo.currentSchedule().sessions.associateBy { it.startPeriod }
        assertEquals(SyncOutcome.NoChanges, writer.commit(schedule(second, first)))
        assertEquals(saved, repo.currentSchedule().sessions.associateBy { it.startPeriod })
        writer.commit(schedule(second.copy(location = "C"), first.copy(location = "D")))
        for (entry in repo.currentSchedule().sessions) {
            val old = saved.getValue(entry.startPeriod)
            assertEquals(old.course, entry.course)
            assertEquals(old.id, entry.id)
            assertEquals(old.override, entry.override)
        }
    }

    @Test
    fun `两次无编号排课同时调课时保留各自的覆盖`() = runTest {
        val first = monday.copy(sourceSessionId = null, dayOfWeek = DayOfWeek.TUESDAY,
            startPeriod = 1, endPeriod = 2, location = "A")
        val second = monday.copy(sourceSessionId = null, location = "B")
        sync(first, second)
        val ids = db.sessions().getAll().associate { it.startPeriod to it.id }
        for ((period, id) in ids) repo.setOverride(SessionOverride(id, location = "自选$period"))

        sync(second.copy(dayOfWeek = DayOfWeek.FRIDAY, location = "C"),
            first.copy(dayOfWeek = DayOfWeek.MONDAY, location = "B"))
        assertEquals(ids, db.sessions().getAll().associate { it.startPeriod to it.id })
        for ((period, id) in ids) assertEquals("自选$period", override(id)?.location)
    }

    @Test
    fun `同批补录编号与调课时只报告实际改动并保留双方的个人教室`() = runTest {
        val initial = NormalizedCourse(null, "数据结构", listOf(monday.copy(sourceSessionId = null)))
        val other = NormalizedCourse("c2", "算法", listOf(monday.copy(sourceSessionId = "s2")))
        writer.commit(NormalizedSchedule("school", null, listOf(initial, other)))
        val rows = db.sessions().getAll()
        for (row in rows) repo.setOverride(SessionOverride(row.id, location = "A101"))
        val changed = other.copy(sessions = listOf(other.sessions.single().copy(location = "B202")))
        val schedule = remote(monday)
        val result = writer.commit(schedule.copy(courses = schedule.courses + changed)) as SyncOutcome.Applied
        assertEquals(1, result.diff.changeCount)
        assertEquals("算法", result.conflicts.single().courseName)
        val saved = repo.currentSchedule().sessions
        assertEquals(rows.map { it.id }.toSet(), saved.map { it.id }.toSet())
        assertEquals(listOf("A101", "A101"), saved.map { it.location })
        val updated = saved.single { it.course.officialName == "数据结构" }
        assertEquals("c1", updated.course.sourceCourseId)
        assertEquals("s1", updated.session.sourceSessionId)
    }

    @Test
    fun `补发编号后改名和调课仍保留用户覆盖`() = runTest {
        val anonymous = NormalizedCourse(null, "数据结构", listOf(monday.copy(sourceSessionId = null)))
        writer.commit(NormalizedSchedule("school", null, listOf(anonymous)))
        val id = db.sessions().getAll().single().id
        repo.setOverride(SessionOverride(id, location = "A101"))
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(monday)))
        assertEquals("s1", db.sessions().getAll().single().sourceSessionId)
        sync(monday.copy(dayOfWeek = DayOfWeek.FRIDAY, startPeriod = 7, endPeriod = 8), name = "算法")
        assertEquals(id, db.sessions().getAll().single().id)
        assertEquals("A101", override(id)?.location)
    }

    private suspend fun shownLocation() = repo.currentSchedule().sessions.single().location

    @Test
    fun `前台读取仅包含已连接学校且保留关闭自动同步的账号`() = runTest {
        val school = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        val manualSync = school.copy(id = "manualSync", syncEnabled = false)
        repo.ensureSources(listOf(
            school, manualSync, ScheduleRepository.manualSource(),
            school.copy(id = "expired", authState = AuthState.AUTH_EXPIRED),
            school.copy(id = "disconnected", authState = AuthState.NOT_CONNECTED),
        ))
        assertEquals(setOf(school, manualSync), repo.connectedSchools().toSet())
        repo.setAuthState(school.id, AuthState.AUTH_EXPIRED)
        assertEquals(listOf(manualSync), repo.connectedSchools())
    }

    @Test
    fun `启动批量补齐来源时保留并发写入的学校登录状态和同步开关`() = runTest {
        val school = ScheduleSource("school", "school", "教务", SourceType.SCHOOL)
        val manual = ScheduleRepository.manualSource()
        val existing = repo.sourceIds()
        val missing = listOf(school, manual).filterNot { it.id in existing }
        assertEquals(2, missing.size)
        val connected = school.copy(authState = AuthState.CONNECTED, syncEnabled = false)
        repo.upsertSource(connected)
        repo.ensureSources(missing)
        assertEquals(connected, repo.source(school.id))
        assertEquals(manual, repo.source(manual.id))
        assertEquals(setOf(school.id, manual.id), repo.sourceIds())
    }

    @Test
    fun `首次同步早于初始化时仍能显示超过默认周数的课程`() = runTest {
        repo.upsertSource(ScheduleSource("school", "school", "教务", SourceType.SCHOOL))
        val late = remote(monday.copy(weeks = WeekSet.of(19)))
        val commit = writer.commitSync("school", late)
        repo.ensureSemester()
        val semester = requireNotNull(repo.activeSemester())
        assertEquals(19, semester.totalWeeks)
        assertEquals(true, commit.weeksGrown)
        assertEquals(1, repo.currentResolver().classesOn(semester.firstMonday.plusWeeks(18)).size)
        assertEquals(false, writer.commitSync("school", late).weeksGrown)
    }

    @Test
    fun `打开学期面板后同步延长学期再改名时保留新周数和原始开学日期`() = runTest {
        val initial = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 9), 16, true)
        repo.setActiveSemester(initial)
        writer.commitSync(initial.sourceId, remote(monday.copy(weeks = WeekSet.of(19))))
        assertEquals(true, repo.saveSemester(initial, "秋季学期", initial.firstMonday, initial.totalWeeks))
        val renamed = initial.copy(name = "秋季学期", totalWeeks = 19)
        assertEquals(renamed, repo.activeSemester())

        val date = initial.firstMonday.minusWeeks(1)
        assertEquals(true, repo.setSemesterStart(initial, date))
        assertEquals(renamed.copy(startDate = date), repo.activeSemester())
        assertEquals(true, repo.saveSemester(initial, initial.name, initial.firstMonday, 20))
        assertEquals(renamed.copy(startDate = date, totalWeeks = 20), repo.activeSemester())
    }

    @Test
    fun `确认本周周次不变时保留实际开学日`() = runTest {
        val original = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 9), 16, true)
        repo.setActiveSemester(original)
        writer.commitSync(original.sourceId, remote(monday.copy(weeks = WeekSet.of(19))))
        assertEquals(true, repo.setSemesterStart(original, original.firstMonday))
        assertEquals(original.copy(totalWeeks = 19), repo.activeSemester())
    }

    @Test
    fun `校准提交前同一学期的开学日期已变化时保留新日期`() = runTest {
        val initial = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.setActiveSemester(initial)
        val latest = initial.copy(startDate = initial.firstMonday.minusWeeks(1))
        repo.setActiveSemester(latest)
        assertEquals(false, repo.setSemesterStart(initial, initial.firstMonday.plusWeeks(1)))
        assertEquals(latest, repo.activeSemester())
        repo.setActiveSemester(initial.copy(totalWeeks = 12))
        assertEquals(false, repo.setSemesterStart(initial, initial.firstMonday.minusWeeks(2)))
        assertEquals(initial.copy(totalWeeks = 12), repo.activeSemester())
    }

    @Test
    fun `同一学期旧面板不能覆盖已校准的日期或已修改的名称`() = runTest {
        val initial = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.setActiveSemester(initial)
        val latest = initial.copy(name = "秋季学期", startDate = initial.firstMonday.minusWeeks(1))
        repo.setActiveSemester(latest)
        assertEquals(false, repo.saveSemester(initial, initial.name, initial.firstMonday.plusWeeks(1), 20))
        assertEquals(false, repo.saveSemester(initial, "新名称", initial.firstMonday, 20))
        assertEquals(latest, repo.activeSemester())
        assertEquals(true, repo.saveSemester(initial, latest.name, latest.firstMonday, 20))
        assertEquals(latest.copy(totalWeeks = 20), repo.activeSemester())
    }

    @Test
    fun `旧面板修改总周数时不能覆盖后来缩短的学期`() = runTest {
        val original = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 19, true)
        repo.setActiveSemester(original)
        assertEquals(true, repo.saveSemester(original, original.name, original.firstMonday, 16))
        assertEquals(false, repo.saveSemester(original, "秋季学期", original.firstMonday, 18))
        assertEquals(original.copy(totalWeeks = 16), repo.activeSemester())
        assertEquals(true, repo.saveSemester(original, "秋季学期", original.firstMonday, 16))
        assertEquals(original.copy(name = "秋季学期", totalWeeks = 16), repo.activeSemester())
    }

    @Test
    fun `旧面板填写的周数不能截短同步刚扩展的学期`() = runTest {
        val initial = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.setActiveSemester(initial)
        writer.commitSync(initial.sourceId, remote(monday.copy(weeks = WeekSet.of(19))))
        assertEquals(false, repo.saveSemester(initial, "更名", initial.firstMonday, 18))
        val latest = initial.copy(totalWeeks = 19)
        assertEquals(latest, repo.activeSemester())
        assertEquals(true, repo.saveSemester(latest, latest.name, latest.firstMonday, 18))
        assertEquals(18, repo.activeSemester()?.totalWeeks)
    }

    @Test
    fun `切换学期后旧面板不能覆盖新学期`() = runTest {
        val initial = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.setActiveSemester(initial)
        val next = initial.copy(id = "next", name = "春季", startDate = LocalDate.of(2027, 3, 1))
        repo.setActiveSemester(next)
        assertEquals(false, repo.saveSemester(initial, "上学期", initial.firstMonday, 19))
        assertEquals(false, repo.setSemesterStart(initial, initial.firstMonday))
        assertEquals(next, repo.activeSemester())
    }

    @Test
    fun `不同来源的同步结果不能写入本地课表`() = runTest {
        val id = importWithOverride()
        assertFailsWith<IllegalArgumentException> { writer.commitSync("other", remote()) }
        assertFailsWith<IllegalArgumentException> { writer.commit(remote().copy(sourceId = "manual")) }
        assertEquals(overriddenAt503(id), override(id))
    }

    @Test
    fun `按来源读取课程和排课且新课避开其他来源的颜色`() = runTest {
        val schedule = remote(monday)
        val preferred = CoursePalette.indexFor(schedule.courses.single().stableKey("school"))
        writer.commit(schedule.copy(sourceId = "other"))
        val other = db.courses().getAll().single()
        repo.setColor(other.toModel(), preferred)
        val original = repo.coursesWithSessions("other")
        assertEquals(emptyList(), repo.coursesWithSessions("school"))
        writer.commit(schedule)
        val school = repo.coursesWithSessions("school").single()
        assertEquals("school", school.course.sourceId)
        assertEquals(school.course.id, school.sessions.single().courseId)
        assertEquals((preferred + 1) % CoursePalette.SIZE, school.course.colorIndex)
        assertEquals(SyncOutcome.NoChanges, writer.commit(schedule))
        assertEquals(original, repo.coursesWithSessions("other"))
    }

    @Test
    fun `新课避开旧课表实际显示的颜色并保留旧编号`() = runTest {
        val schedule = remote(monday)
        val preferred = CoursePalette.indexFor(schedule.courses.single().stableKey("school"))
        writer.commit(schedule.copy(sourceId = "other"))
        val old = db.courses().getAll().single()
        val index = preferred - CoursePalette.SIZE
        repo.setColor(old.toModel(), index)
        writer.commit(schedule)
        assertEquals((preferred + 1) % CoursePalette.SIZE, repo.coursesWithSessions("school").single().course.colorIndex)
        assertEquals(index, repo.coursesWithSessions("other").single().course.colorIndex)
    }

    @Test
    fun `批量新增按顺序分配颜色并保留各自上课安排`() = runTest {
        val courses = (1..11).map { index ->
            NormalizedCourse("c$index", "课程$index", listOf(monday.copy(location = "教室$index")))
        }
        val schedule = remote().copy(courses = courses)
        writer.commit(schedule)
        val saved = repo.coursesWithSessions()
        assertEquals(11, saved.map { it.course.colorIndex }.toSet().size)
        saved.forEach { item ->
            assertEquals(item.course.officialName.replace("课程", "教室"), item.sessions.single().location)
        }
        assertEquals(SyncOutcome.NoChanges, writer.commit(schedule))
    }

    @Test
    fun `重复使用手动排课编号不会移走原课程或清除本地修改`() = runTest {
        val draft = ManualSessionDraft(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 3, endPeriod = 4, weeks = WeekSet.of(7))
        val original = repo.addManualCourse("原课程", sessions = listOf(draft))
        repo.setOverride(SessionOverride(draft.id, location = "A101"))
        val before = repo.currentSchedule()
        assertFailsWith<SQLiteConstraintException> {
            repo.addManualCourse("新课程", sessions = listOf(draft.copy(id = "new"), draft))
        }
        assertEquals(listOf(original), db.courses().getAll().map { it.id })
        assertEquals(before.sessions, repo.currentSchedule().sessions)
        assertEquals("A101", override(draft.id)?.location)
    }

    @Test
    fun `手动课程及本地周次调整扩展学期且不缩短`() = runTest {
        val semester = Semester("term", "school", null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.setActiveSemester(semester)
        val draft = ManualSessionDraft(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 1, endPeriod = 2, weeks = WeekSet.of(19))
        repo.addManualCourse("自习", sessions = listOf(draft))
        assertEquals(semester.copy(totalWeeks = 19), repo.activeSemester())
        repo.setOverride(SessionOverride(draft.id, weeks = WeekSet.of(21)))
        repo.setOverride(SessionOverride(draft.id, weeks = WeekSet.of(17)))
        assertEquals(semester.copy(totalWeeks = 21), repo.activeSemester())
        assertFailsWith<IllegalArgumentException> {
            repo.addManualCourse("实验", sessions = listOf(draft.copy(weeks = WeekSet.EMPTY)))
        }
        assertEquals(1, repo.coursesWithSessions().size)
    }

    @Test
    fun `关闭打开时同步后离开页面仍然保存开关`() = runTest {
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        val page = repo.saveSyncPreference(this, source.id, false)
        page.cancel()
        page.join()
        assertEquals(false, repo.source(source.id)?.syncEnabled)
    }

    @Test
    fun `确认退出后离开页面仍会完成等待中的退出`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        val page = accounts.withSourceLock(source.id) {
            launch(start = CoroutineStart.UNDISPATCHED) { accounts.logout(source.id) }.also { it.cancel() }
        }
        page.join()
        assertEquals(AuthState.NOT_CONNECTED, repo.source(source.id)?.authState)
    }

    @Test
    fun `退出账号时等待来源锁的保活立即放弃读取`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(context), repo)
        val settings = SettingsStore(context)
        val logout = accounts.withSourceLock("school") {
            val pending = async(start = CoroutineStart.UNDISPATCHED) { accounts.prepareKeepAlive("school", settings) }
            testScheduler.runCurrent()
            assertEquals(false, pending.isCompleted)
            val leaving = async(start = CoroutineStart.UNDISPATCHED) { accounts.logout("school") }
            testScheduler.runCurrent()
            assertEquals(true, pending.isCompleted)
            assertNull(pending.await())
            leaving
        }
        logout.await()
    }

    @Test
    fun `恢复备份立即结束排队中的教务诊断`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        var started = false
        accounts.withSyncLock("school") {
            val diagnosis = async(start = CoroutineStart.UNDISPATCHED) {
                accounts.fetchSchedule("school", onDiagnosticStart = { started = true })
            }
            testScheduler.runCurrent()
            assertEquals(false, diagnosis.isCompleted)
            repo.markRestored()
            testScheduler.runCurrent()
            assertEquals(true, diagnosis.isCompleted)
            assertEquals(ProviderResult.Failure(ProviderError.Unknown("课表已从备份恢复，请重新诊断")), diagnosis.await())
        }
        assertEquals(false, started)
    }

    @Test
    fun `排队中的诊断不能在账号切换后开始读取`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        var started = false
        val pending = accounts.withSyncLock("school") {
            val diagnosis = async(start = CoroutineStart.UNDISPATCHED) {
                accounts.fetchSchedule("school", onDiagnosticStart = { started = true })
            }
            testScheduler.runCurrent()
            assertEquals(false, diagnosis.isCompleted)
            accounts.logout("school")
            testScheduler.runCurrent()
            assertEquals(true, diagnosis.isCompleted)
            diagnosis
        }
        assertEquals(true, pending.await() is ProviderResult.Failure)
        assertEquals(false, started)
    }

    @Test
    fun `退出已确认但凭据尚未清理时也禁止提交旧课表`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        val access = SchoolAccounts.Access(ProviderSession(emptyMap()), accounts.revision(source.id))
        val logout = accounts.withSourceLock(source.id) {
            assertEquals(true, accounts.isCurrent(source.id, access))
            val leaving = launch(start = CoroutineStart.UNDISPATCHED) { accounts.logout(source.id) }
            assertEquals(false, accounts.isCurrent(source.id, access))
            leaving
        }
        logout.join()
        assertEquals(AuthState.NOT_CONNECTED, repo.source(source.id)?.authState)
    }

    @Test
    fun `收到退出通知后充值请求立即结束且不等待凭据清理`() = runTest {
        val store = AuthStore(ApplicationProvider.getApplicationContext())
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), store, repo)
        val logout = accounts.withSourceLock("school") {
            val leaving = launch(start = CoroutineStart.UNDISPATCHED) { accounts.logout("school") }
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                accounts.createRecharge("school", "account", "wallet", "channel", 100)
            }
            assertEquals(true, request.isCompleted)
            assertEquals(ProviderResult.Failure(ProviderError.AuthExpired), request.await())
            leaving
        }
        logout.join()
        assertNull(store.rechargeAttempt("school", "account"))
    }

    @Test
    fun `退出通知到达时等待认证的校园卡查询立即结束`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val logout = accounts.withSourceLock("school") {
            val queries = listOf(
                async { accounts.wallets("school") },
                async { accounts.paymentCode("school") },
                async { accounts.rechargeOptions("school") },
                async { accounts.transactions("school", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 2), 0) },
            )
            testScheduler.runCurrent()
            assertEquals(false, queries.any { it.isCompleted })
            val leaving = launch(start = CoroutineStart.UNDISPATCHED) { accounts.logout("school") }
            testScheduler.runCurrent()
            assertEquals(true, queries.all { it.isCompleted })
            for (query in queries) assertEquals(ProviderResult.Failure(ProviderError.AuthExpired), query.await())
            leaving
        }
        logout.join()
        assertNull(accounts.cachedWallets("school"))
    }

    @Test
    fun `学校账号锁占用期间恢复课表也能结束旧同步`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val before = repo.restoreRevision
        accounts.withSourceLock("school") {
            val waiting = async {
                accounts.syncWhileCurrent("school", 0, before) {
                    accounts.withSourceLock("school") { error("旧同步不能继续认证") }
                }
            }
            testScheduler.runCurrent()
            assertEquals(false, waiting.isCompleted)
            repo.markRestored()
            testScheduler.runCurrent()
            assertEquals(true, waiting.isCompleted)
            assertEquals(SyncOutcome.ScheduleRestored, waiting.await())
        }
    }

    @Test
    fun `备份恢复和退出账号分别终止等待中的同步且保留自动跳过结果`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        accounts.withSyncLock("school") {
            val before = repo.restoreRevision
            val restoring = async { accounts.syncWhileCurrent("school", 0, before) { error("不应读取旧学期") } }
            testScheduler.runCurrent()
            assertEquals(false, restoring.isCompleted)
            repo.markRestored()
            testScheduler.runCurrent()
            assertEquals(true, restoring.isCompleted)
            assertEquals(SyncOutcome.ScheduleRestored, restoring.await())
            val leaving = async { accounts.syncWhileCurrent("school", 0, repo.restoreRevision) { error("不应读取旧账号") } }
            testScheduler.runCurrent()
            assertEquals(false, leaving.isCompleted)
            accounts.logout("school")
            testScheduler.runCurrent()
            assertEquals(true, leaving.isCompleted)
            assertEquals(SyncOutcome.SessionChanged, leaving.await())
        }
        assertNull(accounts.syncWhileCurrent("school", accounts.revision("school"), repo.restoreRevision) { null })
    }

    @Test
    fun `退出会取消正在持有账号锁的教务认证`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<Int>()
        val reading = async {
            accounts.readForAccount("school", 0) {
                accounts.withSourceLock("school") {
                    started.complete(Unit)
                    pending.await()
                }
            }
        }
        started.await()
        val logout = launch(start = CoroutineStart.UNDISPATCHED) { accounts.logout("school") }
        testScheduler.runCurrent()
        val cancelledBeforeResponse = reading.isCompleted
        pending.complete(1)
        logout.join()
        assertEquals(true, cancelledBeforeResponse)
        assertNull(reading.await())
    }

    @Test
    fun `退出只停止本账号正在执行的教务读取`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<Int>()
        val reading = async {
            accounts.withSyncLock("school") {
                accounts.readForAccount("school", 0) {
                    started.complete(Unit)
                    pending.await()
                }
            }
        }
        started.await()
        accounts.logout("other")
        assertEquals(false, reading.isCompleted)
        accounts.logout("school")
        pending.complete(1)
        assertNull(reading.await())
        assertNull(accounts.readForAccount("school", 0) { pending.await() })
        assertEquals(1, accounts.readForAccount("school", accounts.revision("school")) { pending.await() })
    }

    @Test
    fun `恢复课表会取消正在读取的旧学期并允许新同步`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val before = repo.restoreRevision
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<Int>()
        val reading = async {
            accounts.readForAccount("school", 0, before) {
                started.complete(Unit)
                pending.await()
            }
        }
        started.await()
        repo.markRestored()
        pending.complete(1)
        assertNull(reading.await())
        assertEquals(before + 1, repo.restoreRevision)
        assertNull(accounts.readForAccount("school", 0, before) { 1 })
        assertEquals(2, accounts.readForAccount("school", 0, repo.restoreRevision) { 2 })
    }

    @Test
    fun `导入前等待教务更新的自动分享不能读取恢复后的课表`() = runTest {
        sync(monday)
        val requests = ScheduleRequests(this)
        val opened = repo.restoreRevision
        val pending = CompletableDeferred<SyncOutcome>()
        requests.start("school", 0, opened) { pending.await() }
        val sharing = async(start = CoroutineStart.UNDISPATCHED) {
            requests.forForegroundSharing(repo, opened) { 0L }
        }
        val exporting = async(start = CoroutineStart.UNDISPATCHED) {
            requests.awaitCurrent(opened, checkNotNull(repo.restoreSignal(opened))) { 0L }
        }
        val backup = ScheduleBackup(db, repo, ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir)
        val output = java.io.StringWriter()
        backup.exportTo(output)
        backup.prepareImport(output.toString().reader()).use { backup.restore(it) }
        val releasedBeforeSync = kotlinx.coroutines.withTimeoutOrNull(1_000) { sharing.join() }
        val exportReleased = kotlinx.coroutines.withTimeoutOrNull(1_000) { exporting.join() }
        pending.complete(SyncOutcome.ScheduleRestored)
        assertNotNull(exportReleased)
        assertEquals(false, exporting.await())
        assertNotNull(releasedBeforeSync)
        assertNull(sharing.await())
        assertNull(requests.forForegroundSharing(repo, opened) { 0L })
        assertNotNull(requests.forForegroundSharing(repo, repo.restoreRevision) { 0L })
    }

    @Test
    fun `导入前发出的同步不能覆盖刚恢复的课程与个人修改`() = runTest {
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL)
        repo.upsertSource(source)
        val id = importWithOverride()
        val backup = ScheduleBackup(db, repo, ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir)
        val output = java.io.StringWriter()
        backup.exportTo(output)
        val before = repo.restoreRevision
        backup.prepareImport(output.toString().reader()).use { backup.restore(it) }
        writer.commitSync(source.id, remote().copy(courses = emptyList()), before)
        assertEquals(overriddenAt503(id), override(id))
        assertNull(repo.source(source.id)?.lastSyncTime)
        writer.commitSync(source.id, remote(monday.copy(location = "B201")), repo.restoreRevision)
        assertNotNull(repo.source(source.id)?.lastSyncTime)
        assertEquals("B201", db.sessions().getAll().single().location)
    }

    @Test
    fun `缺失凭据和会话时标记登录失效且保留主动退出状态`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        val expired = ProviderResult.Failure(ProviderError.AuthExpired)
        assertEquals(expired, accounts.access(source.id, fresh = true))
        assertEquals(AuthState.AUTH_EXPIRED, repo.source(source.id)?.authState)
        accounts.logout(source.id)
        assertEquals(expired, accounts.access(source.id))
        assertEquals(AuthState.NOT_CONNECTED, repo.source(source.id)?.authState)
    }

    @Test
    fun `课表诊断只在学校明确拒绝认证时标记失效`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        accounts.withSourceLock(source.id) {
            val wallets = listOf(CampusWallet("校园卡", "0.00", "元"))
            accounts.recordWallets(source.id, wallets)
            accounts.recordScheduleSession(source.id, null, ProviderResult.Failure(ProviderError.Network("连接中断")))
            assertEquals(AuthState.CONNECTED, repo.source(source.id)?.authState)
            assertEquals(wallets, accounts.cachedWallets(source.id)?.wallets)
            accounts.recordScheduleSession(source.id, null, ProviderResult.Failure(ProviderError.AuthExpired))
            assertEquals(AuthState.AUTH_EXPIRED, repo.source(source.id)?.authState)
            assertNull(accounts.cachedWallets(source.id))
        }
    }

    @Test
    fun `认证失效后同一账号的进行中请求不能恢复已登录状态`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED)
        repo.upsertSource(source)
        val access = SchoolAccounts.Access(ProviderSession(mapOf("session" to "previous")), accounts.revision(source.id))
        accounts.withSourceLock(source.id) {
            assertEquals(true, accounts.isCurrent(source.id, access))
            repo.setAuthState(source.id, AuthState.AUTH_EXPIRED)
            assertEquals(false, accounts.isCurrent(source.id, access))
        }
    }

    @Test
    fun `登录代次未变但会话已清除时拒绝旧教务响应`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        repo.upsertSource(ScheduleSource("school", "school", "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED))
        val access = SchoolAccounts.Access(ProviderSession(mapOf("session" to "previous")), accounts.revision("school"))
        accounts.withSourceLock("school") {
            assertEquals(false, accounts.canApplySchedule("school", access))
        }
    }

    @Test
    fun `退出学校账号清除诊断网页`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(context), repo)
        val file = context.filesDir.resolve("last-schedule.html")
        file.writeText("本次诊断")
        accounts.logout("school")
        assertEquals(false, file.exists())
    }

    @Test
    fun `诊断只等待同一来源的课表同步结束后才读取认证`() = runTest {
        val accounts = SchoolAccounts(ProviderRegistry(emptyList()), AuthStore(ApplicationProvider.getApplicationContext()), repo)
        val expired = ProviderResult.Failure(ProviderError.AuthExpired)
        val pending = accounts.withSyncLock("school") {
            val request = async(start = CoroutineStart.UNDISPATCHED) { accounts.fetchSchedule("school") }
            assertEquals(false, request.isCompleted)
            assertEquals(expired, accounts.fetchSchedule("other"))
            request
        }
        assertEquals(expired, pending.await())
    }

    @Test
    fun `重新登录清除上次同步时间并保留课表和同步开关`() = runTest {
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL, syncEnabled = false)
        repo.upsertSource(source)
        writer.commitSync(source.id, remote(monday))
        val previous = requireNotNull(repo.source(source.id))
        assertNotNull(previous.lastSyncTime)
        repo.recordLogin(source.id)
        assertEquals(previous.copy(lastSyncTime = null), repo.source(source.id))
        assertEquals("数据结构", db.courses().getAll().single().officialName)
    }

    @Test
    fun `同步写入失败时保留来源状态、学期和原有课表`() = runTest {
        val id = importWithOverride()
        val source = ScheduleSource("school", "school", "教务", SourceType.SCHOOL)
        val semester = Semester("term", source.id, null, "秋季", LocalDate.of(2026, 9, 7), 16, true)
        repo.upsertSource(source)
        repo.setActiveSemester(semester)
        val schedule = remote(monday.copy(weeks = WeekSet.range(1, 19)), name = "数据结构（双语）")
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_update BEFORE UPDATE ON session BEGIN SELECT RAISE(ABORT, '拒绝修改'); END",
            )
        }
        assertFailsWith<SQLiteConstraintException> { writer.commitSync(source.id, schedule) }
        assertEquals(source, repo.source(source.id))
        assertEquals(semester, repo.activeSemester())
        assertEquals("数据结构", db.courses().getAll().single().officialName)
        assertEquals(overriddenAt503(id), override(id))

        withContext(Dispatchers.IO) { db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_update") }
        val result = writer.commitSync(source.id, schedule)
        assertEquals(true, result.weeksGrown)
        assertEquals(semester.copy(totalWeeks = 19), repo.activeSemester())
        assertEquals(AuthState.CONNECTED, repo.source(source.id)?.authState)
        assertNotNull(repo.source(source.id)?.lastSyncTime)
        assertEquals("数据结构（双语）", db.courses().getAll().single().officialName)
        assertEquals(overriddenAt503(id), override(id))
    }

    @Test
    fun `重复保存同一教室不重写覆盖也不确认教务冲突`() = runTest {
        val id = importWithOverride()
        val conflicts = sync(monday.copy(location = "天山堂B201"))
        assertEquals(1, conflicts.size)
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_repeat BEFORE INSERT ON session_override BEGIN SELECT RAISE(ABORT, '重复保存覆盖'); END"
            )
        }
        assertEquals(false, repo.setOverride(SessionOverride(id, location = "A101")))
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(true, repo.clearOverride(id))
        assertEquals(false, repo.clearOverride(id))
        assertEquals(false, repo.setOverride(SessionOverride(id)))
        assertEquals(false, repo.setOverride(SessionOverride("missing", location = "A101")))
    }

    @Test
    fun `手动删除入口不能删除教务课和对应的个人覆盖`() = runTest {
        val session = importWithOverride()
        val school = db.courses().getAll().single()
        val sessions = repo.coursesWithSessions().single().sessions
        assertEquals(false, repo.deleteManualCourse(school.toModel(), sessions))
        assertEquals(false, repo.deleteManualCourse(school.toModel().copy(sourceId = "manual"), sessions))
        assertEquals(school, db.courses().byId(school.id))
        assertEquals(overriddenAt503(session), override(session))
    }

    @Test
    fun `确认删除期间新增排课时旧详情不能连带删除新安排`() = runTest {
        val draft = ManualSessionDraft(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 3, endPeriod = 4, weeks = WeekSet.of(7))
        repo.addManualCourse("自习", sessions = listOf(draft))
        val original = repo.coursesWithSessions().single()
        val row = db.sessions().getAll().single()
        db.sessions().insert(listOf(row.copy(id = "next", startPeriod = 5, endPeriod = 6)))
        assertEquals(false, repo.deleteManualCourse(original.course, original.sessions))
        assertEquals(2, db.sessions().getAll().size)
        val latest = repo.coursesWithSessions().single()
        assertEquals(true, repo.deleteManualCourse(latest.course, latest.sessions.reversed()))
    }

    @Test
    fun `旧详情不能删除修改后的手动课且最新详情只能删除一次`() = runTest {
        val draft = ManualSessionDraft(dayOfWeek = DayOfWeek.MONDAY, startPeriod = 3, endPeriod = 4, weeks = WeekSet.of(7))
        val id = repo.addManualCourse("自习", sessions = listOf(draft))
        val original = checkNotNull(db.courses().byId(id))
        val sameTime = original.copy(note = "带书")
        val sessions = repo.coursesWithSessions().single().sessions
        db.courses().update(sameTime)
        assertEquals(false, repo.deleteManualCourse(original.toModel(), sessions))
        assertEquals(sameTime, db.courses().byId(id))
        val changed = sameTime.copy(updatedAt = original.updatedAt + 1000)
        db.courses().update(changed)
        assertEquals(false, repo.deleteManualCourse(sameTime.toModel(), sessions))
        assertEquals(changed, db.courses().byId(id))
        assertEquals(true, repo.deleteManualCourse(changed.toModel(), sessions))
        assertNull(db.sessions().byId(draft.id))
        assertEquals(false, repo.deleteManualCourse(changed.toModel(), sessions))
    }

    @Test
    fun `旧详情页不能更改同一编号下其他来源课程的个人设置`() = runTest {
        sync(monday)
        val shown = db.courses().getAll().single()
        for (replacement in listOf(shown.copy(sourceId = "other"), shown.copy(sourceCourseId = "other"))) {
            db.courses().update(replacement)
            val course = shown.toModel()
            assertEquals(false, repo.setDisplayName(course, "旧名称"))
            assertEquals(false, repo.setNote(course, "旧备注"))
            assertEquals(false, repo.setColor(course, shown.colorIndex + 1))
            assertEquals(false, repo.setHidden(course, true))
            assertEquals(replacement, db.courses().byId(shown.id))
        }
    }

    @Test
    fun `重复保存课程个人设置不会更新课程记录`() = runTest {
        sync(monday)
        val course = db.courses().getAll().single()
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_unchanged BEFORE UPDATE ON course BEGIN SELECT RAISE(ABORT, '重复保存课程'); END"
            )
        }
        val shown = course.toModel()
        assertEquals(false, repo.setDisplayName(shown, " "))
        assertEquals(false, repo.setNote(shown, ""))
        assertEquals(false, repo.setColor(shown, course.colorIndex))
        assertEquals(false, repo.setHidden(shown, course.hidden))
        assertEquals(false, repo.setHidden(shown.copy(id = "missing"), true))
        assertEquals(course, db.courses().byId(course.id))
        withContext(Dispatchers.IO) { db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_unchanged") }
        assertEquals(true, repo.setDisplayName(shown, "数据结构课"))
        assertEquals(true, repo.setHidden(shown, true))
    }

    @Test
    fun `同时修改课程的不同字段时保留每次修改`() = runTest {
        sync(monday)
        val shown = db.courses().getAll().single().toModel()
        coroutineScope {
            launch { repo.setColor(shown, 3) }
            launch { repo.setHidden(shown, true) }
            launch { repo.setNote(shown, "带教材") }
            launch { repo.setDisplayName(shown, "数据结构课") }
        }
        val course = db.courses().getAll().single()
        assertEquals(3, course.colorIndex)
        assertEquals(true, course.hidden)
        assertEquals("带教材", course.note)
        assertEquals("数据结构课", course.displayName)
    }

    @Test
    fun `同一排课编号换到其他来源时旧的教室确认失效`() = runTest {
        val id = importWithOverride()
        val previous = sync(monday.copy(location = "天山堂B201")).single()
        val course = db.courses().getAll().single()
        db.courses().update(course.copy(sourceId = "other"))
        assertEquals(false, repo.useRemote(previous))
        assertEquals(false, repo.keepOverride(previous))
        assertEquals(overriddenAt503(id), override(id))
        assertEquals(true, repo.useRemote(pending().single()))
    }

    @Test
    fun `教务改了教室，本地覆盖留着，远端教室原地更新，冲突报出来并一直挂着`() = runTest {
        val id = importWithOverride()

        val conflicts = sync(monday.copy(location = "天山堂B201"))

        val expected = OverrideConflict(
            id, OverrideField.LOCATION, "数据结构", "周一 第 3-4 节 · 1-16 周",
            mine = "A101", remote = "天山堂B201", sourceId = "school",
            courseId = db.courses().getAll().single().id, sourceCourseId = "c1", sourceSessionId = "s1",
        )
        assertEquals(overriddenAt503(id), override(id))
        assertEquals("天山堂B201", db.sessions().byId(id)?.location)
        assertEquals("A101", shownLocation())
        assertEquals(listOf(expected), conflicts)
        // 关掉 App 再开、下一次同步课表没变，冲突照样从库里推得出来
        assertEquals(listOf(expected), pending())
        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(monday.copy(location = "天山堂B201"))))
        assertEquals(listOf(expected), pending())
    }

    @Test
    fun `教务改了节次，用户只改过教室：覆盖留着，不报冲突`() = runTest {
        val id = importWithOverride()

        val conflicts = sync(monday.copy(startPeriod = 5, endPeriod = 6))

        assertEquals(overriddenAt503(id), override(id))
        with(db.sessions().byId(id)!!) {
            assertEquals(5, startPeriod)
            assertEquals(6, endPeriod)
        }
        assertEquals(emptyList(), conflicts)
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `教务什么都没改：不动课表，本地覆盖原样`() = runTest {
        val id = importWithOverride()

        assertEquals(SyncOutcome.NoChanges, writer.commit(remote(monday)))
        assertEquals(overriddenAt503(id), override(id))
        assertEquals("天山堂A503", db.sessions().byId(id)?.location)
    }

    @Test
    fun `教务改了课名，这门课的上课安排和本地覆盖都留着`() = runTest {
        val id = importWithOverride()
        val courseId = db.sessions().byId(id)!!.courseId

        sync(monday, name = "数据结构（双语）")

        assertEquals("数据结构（双语）", db.courses().byId(courseId)?.officialName)
        assertEquals(listOf(id), db.sessions().byCourse(courseId).map { it.id })
        assertEquals(overriddenAt503(id), override(id))
    }

    @Test
    fun `改名和改教室同一次来，冲突里写新课名`() = runTest {
        importWithOverride()

        val conflict = sync(monday.copy(location = "天山堂B201"), name = "数据结构（双语）").single()

        assertEquals("数据结构（双语）", conflict.courseName)
    }

    @Test
    fun `用教务的：清掉那一项，一项不剩就整条删掉，课表改按教务的显示`() = runTest {
        val id = importWithOverride()
        sync(monday.copy(location = "天山堂B201"))
        assertEquals(1, pending().size)

        val choice = pending().single()
        assertEquals(true, repo.useRemote(choice))
        assertEquals(false, repo.useRemote(choice))

        assertNull(override(id))
        assertEquals("天山堂B201", shownLocation())
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `保留我的：覆盖不动，冲突没了；教务再改又要问`() = runTest {
        val id = importWithOverride()
        sync(monday.copy(location = "天山堂B201"))

        repo.keepOverride(pending().single())
        assertEquals("A101", shownLocation())
        assertEquals(emptyList(), pending())

        assertEquals("天山堂C303", sync(monday.copy(location = "天山堂C303")).single().remote)
        assertEquals("天山堂C303", pending().single().remote)
    }

    @Test
    fun `在详情里改了覆盖的教室，算拿过主意；只改教师的话教室的冲突还在`() = runTest {
        val id = importWithOverride()
        sync(monday.copy(location = "天山堂B201"))

        repo.setOverride(override(id)!!.copy(teacher = "王老师"))
        assertEquals(OverrideField.LOCATION, pending().single().field)

        repo.setOverride(override(id)!!.copy(location = "D404"))
        assertEquals(emptyList(), pending())
        assertEquals("王老师", override(id)?.teacher)
    }

    @Test
    fun `详情页修改教室或教师时不能写入同编号的新来源或新排课`() = runTest {
        val id = importWithOverride()
        val shown = repo.currentSchedule().sessions.single()
        val course = db.courses().getAll().single()
        db.courses().update(course.copy(sourceId = "other"))
        assertEquals(false, repo.setOverride(shown) { it.copy(location = "D404") })
        db.courses().update(course)
        val session = db.sessions().getAll().single()
        db.sessions().update(session.copy(sourceSessionId = "other"))
        assertEquals(false, repo.setOverride(shown) { it.copy(teacher = "周老师") })
        assertEquals(overriddenAt503(id), override(id))
    }

    @Test
    fun `点击保存后教务先完成调课仍提示确认教室`() = runTest {
        val id = importWithOverride()
        val shown = repo.currentSchedule().sessions.single()
        sync(monday.copy(location = "B202"))
        assertEquals(true, repo.setOverride(shown) { it.copy(location = "D404") })
        assertEquals("D404", shownLocation())
        assertEquals("天山堂A503", override(id)?.seen?.location)
        assertEquals(1, pending().size)
    }

    @Test
    fun `详情先后保存教室和教师保留两项修改`() = runTest {
        val id = importWithOverride()
        val shown = repo.currentSchedule().sessions.single()
        repo.setOverride(shown) { it.copy(location = "D404") }
        repo.setOverride(shown) { it.copy(teacher = "周老师") }
        assertEquals("D404", shownLocation())
        assertEquals("周老师", override(id)?.teacher)
    }

    @Test
    fun `旧冲突不能确认新教室或删除后来修改的覆盖`() = runTest {
        val id = importWithOverride()
        sync(monday.copy(location = "B201"))
        val stale = pending().single()
        sync(monday.copy(location = "C303"))
        repo.keepOverride(stale)
        assertEquals("C303", pending().singleOrNull()?.remote)
        repo.setOverride(override(id)!!.copy(location = "D404"))
        assertEquals(false, repo.useRemote(stale))
        assertEquals("D404", shownLocation())
    }

    @Test
    fun `同步删掉了那节课，冲突跟着没有；之后再点拿主意什么都不做`() = runTest {
        val id = importWithOverride()
        sync(monday.copy(location = "天山堂B201"))
        val stale = pending().single()

        sync()

        assertNull(db.sessions().byId(id))
        assertEquals(emptyList(), pending())
        repo.keepOverride(stale)
        assertEquals(false, repo.useRemote(stale))
        repo.setOverride(SessionOverride(id, location = "A101"))
        assertNull(override(id))
    }
}
