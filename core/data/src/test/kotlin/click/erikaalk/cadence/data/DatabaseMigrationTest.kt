package click.erikaalk.cadence.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.LocalDate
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
 * 数据库升级。第 1 版的库按当时 Room 生成的建表语句原样建出来，再用 App 自己的 [CadenceDatabase.create] 打开：
 * 迁移照跑，Room 打开时还会拿第 2 版的表结构核对一遍，列名、类型、可空性有一处对不上就报错。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        context.deleteDatabase(CadenceDatabase.NAME)
    }

    @AfterTest
    fun tearDown() {
        context.deleteDatabase(CadenceDatabase.NAME)
    }

    /** 第 1 版的库：v0.2.4 及以前装的都是这个样子（取自当时 Room 生成的 CadenceDatabase_Impl）。 */
    private fun createVersion1(seed: SQLiteDatabase.() -> Unit) {
        val file = context.getDatabasePath(CadenceDatabase.NAME).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `course` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `sourceCourseId` TEXT, `officialName` TEXT NOT NULL, `displayName` TEXT, `colorIndex` INTEGER NOT NULL, `note` TEXT, `hidden` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `session` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `sourceSessionId` TEXT, `dayOfWeek` INTEGER NOT NULL, `startPeriod` INTEGER NOT NULL, `endPeriod` INTEGER NOT NULL, `weeksBits` INTEGER NOT NULL, `teacher` TEXT, `location` TEXT, `note` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`courseId`) REFERENCES `course`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_courseId` ON `session` (`courseId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `session_override` (`sessionId` TEXT NOT NULL, `dayOfWeek` INTEGER, `startPeriod` INTEGER, `endPeriod` INTEGER, `weeksBits` INTEGER, `teacher` TEXT, `location` TEXT, PRIMARY KEY(`sessionId`), FOREIGN KEY(`sessionId`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE TABLE IF NOT EXISTS `semester` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `remoteTermId` TEXT, `name` TEXT NOT NULL, `startEpochDay` INTEGER NOT NULL, `totalWeeks` INTEGER NOT NULL, `active` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `source` (`id` TEXT NOT NULL, `providerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `syncEnabled` INTEGER NOT NULL, `lastSyncTime` INTEGER, `authState` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'd302cc5545c0114e98583f94a694dd6f')")
            db.seed()
            db.version = 1
        }
    }

    @Test
    fun `第 1 版的覆盖升级后按教务现在的值记下覆盖着的项，没有冲突`() = runTest {
        val weeks = WeekSet.range(1, 16).bits
        createVersion1 {
            execSQL("INSERT INTO course VALUES ('math', 'lzu', 'math', '高等数学', NULL, 3, NULL, 0, 0, 0)")
            execSQL("INSERT INTO session VALUES ('s1', 'math', 'math-1', 1, 3, 4, $weeks, '张三', '天山堂 A110', NULL)")
            execSQL("INSERT INTO session VALUES ('s2', 'math', 'math-2', 3, 5, 6, $weeks, NULL, NULL, NULL)")
            // s1 只覆盖了教室；s2 挪到了周四、只改了开始节次，教室覆盖了而教务没填
            execSQL("INSERT INTO session_override VALUES ('s1', NULL, NULL, NULL, NULL, NULL, '天山堂 A101')")
            execSQL("INSERT INTO session_override VALUES ('s2', 4, 7, NULL, NULL, NULL, '天山堂 B202')")
        }

        val db = CadenceDatabase.create(context)
        try {
            val overrides = db.overrides().getAll().map { it.toModel() }.associateBy { it.sessionId }
            assertEquals("天山堂 A101", overrides.getValue("s1").location)
            assertEquals(OverrideSeen(location = "天山堂 A110"), overrides.getValue("s1").seen)
            assertEquals(
                OverrideSeen(dayOfWeek = DayOfWeek.WEDNESDAY, startPeriod = 5, endPeriod = 6, location = null),
                overrides.getValue("s2").seen,
            )

            val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
            val schedule = ScheduleRepository(db, periods, emptyMap()).currentSchedule()
            assertEquals(2, schedule.sessions.size)
            assertEquals(emptyList(), OverrideConflicts.pending(schedule.sessions))
        } finally {
            db.close()
        }
    }

    /** 第 2 版的库：v0.2.5、v0.2.6 装的都是这个样子。和第 1 版比只有 `session_override` 多了 `seen*`。 */
    private fun createVersion2(seed: SQLiteDatabase.() -> Unit) {
        val file = context.getDatabasePath(CadenceDatabase.NAME).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `course` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `sourceCourseId` TEXT, `officialName` TEXT NOT NULL, `displayName` TEXT, `colorIndex` INTEGER NOT NULL, `note` TEXT, `hidden` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `session` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `sourceSessionId` TEXT, `dayOfWeek` INTEGER NOT NULL, `startPeriod` INTEGER NOT NULL, `endPeriod` INTEGER NOT NULL, `weeksBits` INTEGER NOT NULL, `teacher` TEXT, `location` TEXT, `note` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`courseId`) REFERENCES `course`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_courseId` ON `session` (`courseId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `session_override` (`sessionId` TEXT NOT NULL, `dayOfWeek` INTEGER, `startPeriod` INTEGER, `endPeriod` INTEGER, `weeksBits` INTEGER, `teacher` TEXT, `location` TEXT, `seenDayOfWeek` INTEGER, `seenStartPeriod` INTEGER, `seenEndPeriod` INTEGER, `seenWeeksBits` INTEGER, `seenTeacher` TEXT, `seenLocation` TEXT, PRIMARY KEY(`sessionId`), FOREIGN KEY(`sessionId`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE TABLE IF NOT EXISTS `semester` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `remoteTermId` TEXT, `name` TEXT NOT NULL, `startEpochDay` INTEGER NOT NULL, `totalWeeks` INTEGER NOT NULL, `active` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `source` (`id` TEXT NOT NULL, `providerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `syncEnabled` INTEGER NOT NULL, `lastSyncTime` INTEGER, `authState` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'version-2')")
            db.seed()
            db.version = 2
        }
    }

    @Test
    fun `第 2 版的库升级后多一张空的计划表，课表和覆盖一点不动，新表能读写`() = runTest {
        val weeks = WeekSet.range(1, 16).bits
        createVersion2 {
            execSQL("INSERT INTO course VALUES ('math', 'lzu', 'math', '高等数学', '高数', 3, '带计算器', 1, 0, 0)")
            execSQL("INSERT INTO session VALUES ('s1', 'math', 'math-1', 1, 3, 4, $weeks, '张三', '天山堂 A110', NULL)")
            execSQL("INSERT INTO session_override VALUES ('s1', NULL, NULL, NULL, NULL, NULL, '天山堂 A101', NULL, NULL, NULL, NULL, NULL, '天山堂 A110')")
        }

        val db = CadenceDatabase.create(context)
        try {
            val course = db.courses().getAll().single().toModel()
            assertEquals("高数", course.displayName)
            assertEquals("带计算器", course.note)
            assertEquals(true, course.hidden)
            assertEquals("天山堂 A101", db.overrides().getAll().single().toModel().location)
            assertEquals(emptyList(), db.plans().getAll())

            val plans = PlanRepository(db)
            val day = LocalDate.of(2026, 11, 9)
            plans.add(PlanDraft("复习", null, day, LocalTime.of(19, 0), LocalTime.of(20, 0)))
            assertEquals("复习", plans.between(day, day.plusDays(1)).single().title)
        } finally {
            db.close()
        }
    }
}
