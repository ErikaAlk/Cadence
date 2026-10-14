package click.erikaalk.cadence.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideField
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.OverrideSeen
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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 导出 / 导入里的本地覆盖：没拿主意的冲突跟着文件走，旧版导出的文件导进来不带冲突。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScheduleBackupTest {

    private lateinit var db: CadenceDatabase
    private lateinit var repo: ScheduleRepository
    private lateinit var backup: ScheduleBackup

    @BeforeTest
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
        repo = ScheduleRepository(db, periods, emptyMap())
        backup = ScheduleBackup(db)
    }

    @AfterTest
    fun tearDown() = db.close()

    private suspend fun pending() = OverrideConflicts.pending(repo.currentSchedule().sessions)

    @Test
    fun `没拿主意的冲突导出再导入还在`() = runTest {
        db.courses().upsert(listOf(Course("math", "lzu", "math", "高等数学").toEntity()))
        db.sessions().upsert(listOf(CourseSession("s1", "math", "math-1", DayOfWeek.MONDAY, 3, 4, WeekSet.range(1, 16), "张三", "天山堂 B202").toEntity()))
        db.overrides().upsert(SessionOverride("s1", location = "天山堂 A101", seen = OverrideSeen(location = "天山堂 A110")).toEntity())
        val before = pending()
        assertEquals(1, before.size)

        backup.import(backup.export())

        assertEquals(before, pending())
    }

    @Test
    fun `周次是空集合的也能原样导出再导入，不当成没有`() = runTest {
        db.courses().upsert(listOf(Course("math", "lzu", "math", "高等数学").toEntity()))
        db.sessions().upsert(listOf(CourseSession("s1", "math", "math-1", DayOfWeek.MONDAY, 3, 4, WeekSet.EMPTY, "张三", "天山堂 B202").toEntity()))
        val override = SessionOverride("s1", weeks = WeekSet.EMPTY, location = "A101", seen = OverrideSeen(weeks = WeekSet.EMPTY, location = "天山堂 A110"))
        db.overrides().upsert(override.toEntity())

        backup.import(backup.export())

        assertEquals(override, db.overrides().bySession("s1")!!.toModel())
        assertEquals(OverrideField.LOCATION, pending().single().field)
    }

    @Test
    fun `旧版导出的文件没有记下的教务值，按文件里教务的值补上，导进来不带冲突`() = runTest {
        backup.import(
            """
            {"version": 1,
             "courses": [{"id": "math", "sourceId": "lzu", "sourceCourseId": "math", "officialName": "高等数学", "displayName": null, "colorIndex": 3, "note": null, "hidden": false}],
             "sessions": [{"id": "s1", "courseId": "math", "sourceSessionId": "math-1", "dayOfWeek": 1, "startPeriod": 3, "endPeriod": 4, "weeks": "1-16", "teacher": "张三", "location": "天山堂 B202"}],
             "overrides": [{"sessionId": "s1", "dayOfWeek": null, "startPeriod": null, "endPeriod": null, "weeks": null, "teacher": null, "location": "天山堂 A101"}]}
            """.trimIndent(),
        )

        val override = db.overrides().bySession("s1")!!.toModel()
        assertEquals("天山堂 A101", override.location)
        assertEquals(OverrideSeen(location = "天山堂 B202"), override.seen)
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `文件里的覆盖对不上任何一节课，导入失败，原来的课表一点没动`() = runTest {
        db.courses().upsert(listOf(Course("old", "lzu", "old", "大学英语").toEntity()))

        val result = runCatching {
            backup.import(
                """
                {"version": 1, "courses": [], "sessions": [],
                 "overrides": [{"sessionId": "missing", "location": "天山堂 A101"}]}
                """.trimIndent(),
            )
        }

        assertIs<NoSuchElementException>(result.exceptionOrNull())
        assertEquals(listOf("old"), db.courses().getAll().map { it.id })
    }

    @Test
    fun `文件解析得通、写库写到一半失败，整个导入撤回，原来的课表一点没动`() = runTest {
        db.courses().upsert(listOf(Course("old", "lzu", "old", "大学英语").toEntity()))

        // 新格式的覆盖自带记下的值，解析时不查对应的那节课；写进库时外键对不上才失败，这时课程已经换过一遍了
        val result = runCatching {
            backup.import(
                """
                {"version": 1,
                 "courses": [{"id": "math", "sourceId": "lzu", "sourceCourseId": "math", "officialName": "高等数学", "colorIndex": 3, "hidden": false}],
                 "sessions": [{"id": "s1", "courseId": "math", "dayOfWeek": 1, "startPeriod": 3, "endPeriod": 4, "weeks": "1-16"}],
                 "overrides": [{"sessionId": "missing", "location": "天山堂 A101", "seen": {"location": null}}]}
                """.trimIndent(),
            )
        }

        assertTrue(result.isFailure)
        assertEquals(listOf("old"), db.courses().getAll().map { it.id })
    }

    @Test
    fun `文件里覆盖了星期却没记下当时教务的值，导入失败，不让坏数据进库`() = runTest {
        db.courses().upsert(listOf(Course("old", "lzu", "old", "大学英语").toEntity()))

        val result = runCatching {
            backup.import(
                """
                {"version": 1,
                 "courses": [{"id": "math", "sourceId": "lzu", "sourceCourseId": "math", "officialName": "高等数学", "colorIndex": 3, "hidden": false}],
                 "sessions": [{"id": "s1", "courseId": "math", "dayOfWeek": 1, "startPeriod": 3, "endPeriod": 4, "weeks": "1-16"}],
                 "overrides": [{"sessionId": "s1", "dayOfWeek": 2, "seen": {"location": null}}]}
                """.trimIndent(),
            )
        }

        assertIs<IllegalStateException>(result.exceptionOrNull())
        assertEquals(listOf("old"), db.courses().getAll().map { it.id })
    }
}
