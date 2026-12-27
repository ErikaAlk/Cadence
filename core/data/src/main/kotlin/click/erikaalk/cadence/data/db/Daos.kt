package click.erikaalk.cadence.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface CourseDao {
    @Query("SELECT * FROM course")
    fun observeAll(): Flow<List<CourseEntity>>

    @Query("SELECT * FROM course")
    suspend fun getAll(): List<CourseEntity>

    @Query("SELECT * FROM course WHERE sourceId = :sourceId")
    suspend fun bySource(sourceId: String): List<CourseEntity>

    @Query("SELECT * FROM course WHERE id > :after ORDER BY id LIMIT :limit")
    suspend fun backupPage(after: String, limit: Int): List<CourseEntity>

    @Query("DELETE FROM course")
    suspend fun deleteAll()

    @Query("SELECT * FROM course WHERE id = :id")
    suspend fun byId(id: String): CourseEntity?

    @Query("SELECT sourceId FROM course WHERE id = :id")
    suspend fun sourceIdOf(id: String): String?

    @Query("SELECT DISTINCT colorIndex FROM course")
    suspend fun usedColorIndices(): List<Int>

    @Query("DELETE FROM course WHERE id = :courseId AND NOT EXISTS (SELECT 1 FROM session WHERE courseId = :courseId)")
    suspend fun deleteIfEmpty(courseId: String)

    /** 旧版外部活动只有一次上课安排，且与课程共用同一个 ID。 */
    @Query("""
        SELECT c.* FROM course c JOIN session s ON s.id = c.id AND s.courseId = c.id
        WHERE c.sourceId = :sourceId AND substr(c.id, 1, length(:prefix)) = :prefix
          AND instr(substr(c.id, length(:prefix) + 1), ':') > 1
          AND NOT EXISTS (SELECT 1 FROM session other WHERE other.courseId = c.id AND other.id <> c.id)
        ORDER BY substr(c.id, length(:prefix) + 1, instr(substr(c.id, length(:prefix) + 1), ':') - 1),
                 c.officialName, c.createdAt, c.id
        LIMIT 128 OFFSET :preserved
    """)
    suspend fun legacyEvents(sourceId: String, prefix: String, preserved: Int): List<CourseEntity>

    /** 新课程编号冲突时终止事务，修改已有课程用 [update]。 */
    @Insert
    suspend fun insert(courses: List<CourseEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRestored(course: CourseEntity): Long

    @Update
    suspend fun update(course: CourseEntity)

    @Update
    suspend fun updateAll(courses: List<CourseEntity>)

    @Query("DELETE FROM course WHERE id = :id AND sourceId = :source AND createdAt = :created AND updatedAt = :updated")
    suspend fun deleteIfCurrent(id: String, source: String, created: Long, updated: Long): Int

    @Query("DELETE FROM course WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM session")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM session")
    suspend fun getAll(): List<SessionEntity>

    @Query("SELECT * FROM session WHERE courseId IN (SELECT id FROM course WHERE sourceId = :sourceId)")
    suspend fun bySource(sourceId: String): List<SessionEntity>

    @Query("SELECT * FROM session WHERE id > :after ORDER BY id LIMIT :limit")
    suspend fun backupPage(after: String, limit: Int): List<SessionEntity>

    @Query("SELECT * FROM session WHERE courseId = :courseId")
    suspend fun byCourse(courseId: String): List<SessionEntity>

    @Query("SELECT * FROM session WHERE id = :id")
    suspend fun byId(id: String): SessionEntity?

    /** 新排课编号冲突时终止事务，保留原安排及本地覆盖。 */
    @Insert
    suspend fun insert(sessions: List<SessionEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRestored(session: SessionEntity): Long

    /** 原地修改，保留本地覆盖。 */
    @Update
    suspend fun update(session: SessionEntity)

    @Update
    suspend fun updateAll(sessions: List<SessionEntity>)

    @Query("UPDATE session SET courseId = :target WHERE courseId IN (:courseIds)")
    suspend fun moveLegacyEvents(courseIds: List<String>, target: String)

    @Query("DELETE FROM session WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface OverrideDao {
    @Query("SELECT * FROM session_override")
    fun observeAll(): Flow<List<OverrideEntity>>

    @Query("SELECT * FROM session_override")
    suspend fun getAll(): List<OverrideEntity>

    @Query("""
        SELECT o.* FROM session_override o
        JOIN session s ON s.id = o.sessionId
        JOIN course c ON c.id = s.courseId
        WHERE c.sourceId = :sourceId
    """)
    suspend fun bySource(sourceId: String): List<OverrideEntity>

    @Query("SELECT * FROM session_override WHERE sessionId > :after ORDER BY sessionId LIMIT :limit")
    suspend fun backupPage(after: String, limit: Int): List<OverrideEntity>

    @Query("SELECT * FROM session_override WHERE sessionId = :sessionId")
    suspend fun bySession(sessionId: String): OverrideEntity?

    @Query("SELECT * FROM session_override WHERE sessionId IN (:sessionIds)")
    suspend fun bySessions(sessionIds: List<String>): List<OverrideEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(override: OverrideEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRestored(override: OverrideEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInherited(overrides: List<OverrideEntity>)

    @Query("DELETE FROM session_override WHERE sessionId = :sessionId")
    suspend fun delete(sessionId: String): Int
}

@Dao
interface SemesterDao {
    @Query("SELECT * FROM semester WHERE active = 1 LIMIT 1")
    fun observeActive(): Flow<SemesterEntity?>

    @Query("SELECT * FROM semester WHERE active = 1 LIMIT 1")
    suspend fun activeNow(): SemesterEntity?

    @Query("UPDATE semester SET totalWeeks = :weeks WHERE id = :id AND active = 1 AND totalWeeks < :weeks")
    suspend fun extendActive(id: String, weeks: Int): Int

    @Query("SELECT * FROM semester")
    fun observeAll(): Flow<List<SemesterEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(semester: SemesterEntity)

    @Query("UPDATE semester SET active = 0")
    suspend fun clearActive()

    @Transaction
    suspend fun setActive(semester: SemesterEntity) {
        clearActive()
        upsert(semester.copy(active = true))
    }
}

@Dao
interface SourceDao {
    @Query("SELECT * FROM source")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM source")
    suspend fun getAll(): List<SourceEntity>

    @Query("SELECT * FROM source WHERE sourceType = :type AND authState = :state")
    suspend fun byTypeAndAuth(type: String, state: String): List<SourceEntity>

    @Query("SELECT id FROM source")
    suspend fun ids(): List<String>

    @Query("SELECT * FROM source WHERE id = :id")
    suspend fun byId(id: String): SourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: SourceEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(sources: List<SourceEntity>)

    @Query("UPDATE source SET authState = :state WHERE id = :id")
    suspend fun updateAuthState(id: String, state: String)

    @Query("UPDATE source SET authState = :state, lastSyncTime = NULL WHERE id = :id")
    suspend fun recordLogin(id: String, state: String)

    @Query("UPDATE source SET authState = :state, lastSyncTime = :time WHERE id = :id")
    suspend fun recordSuccessfulSync(id: String, state: String, time: Long)

    @Query("UPDATE source SET syncEnabled = :enabled WHERE id = :id")
    suspend fun updateSyncEnabled(id: String, enabled: Boolean)
}

@Dao
interface PlanDao {
    @Query("SELECT * FROM plan_item")
    fun observeAll(): Flow<List<PlanEntity>>

    @Query("SELECT * FROM plan_item")
    suspend fun getAll(): List<PlanEntity>

    @Query("SELECT * FROM plan_item WHERE id > :after ORDER BY id LIMIT :limit")
    suspend fun backupPage(after: String, limit: Int): List<PlanEntity>

    @Query("SELECT * FROM plan_item WHERE epochDay >= :from AND epochDay < :until")
    suspend fun between(from: Long, until: Long): List<PlanEntity>

    @Query("SELECT * FROM plan_item WHERE epochDay < :until AND (epochDay >= :from OR done = 0)")
    suspend fun includingOverdue(from: Long, until: Long): List<PlanEntity>

    @Query("SELECT * FROM plan_item WHERE id = :id")
    suspend fun byId(id: String): PlanEntity?

    /** 这张表没有子表，REPLACE 不会级联删掉什么。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plans: List<PlanEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRestored(plan: PlanEntity): Long

    @Query("DELETE FROM plan_item WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM plan_item")
    suspend fun deleteAll()
}

@Database(
    entities = [
        CourseEntity::class,
        SessionEntity::class,
        OverrideEntity::class,
        SemesterEntity::class,
        SourceEntity::class,
        PlanEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class CadenceDatabase : RoomDatabase() {
    abstract fun courses(): CourseDao
    abstract fun sessions(): SessionDao
    abstract fun overrides(): OverrideDao
    abstract fun semesters(): SemesterDao
    abstract fun sources(): SourceDao
    abstract fun plans(): PlanDao

    companion object {
        const val NAME = "cadence.db"

        /**
         * 建库放在这里，:app 就不用把 Room 拉进自己的 classpath。
         * 每次升版本都要写迁移、加进这里。**不许用 fallbackToDestructiveMigration**：那会清掉整张课表和用户的设置。
         */
        fun create(context: android.content.Context): CadenceDatabase =
            androidx.room.Room.databaseBuilder(context, CadenceDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()

        /** 第 3 版：加计划。只多一张新表，原来的课表一点不动。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `plan_item` (`id` TEXT NOT NULL, `source` TEXT NOT NULL, `sourceName` TEXT, " +
                        "`title` TEXT NOT NULL, `note` TEXT, `epochDay` INTEGER NOT NULL, `startMinute` INTEGER, `endMinute` INTEGER, " +
                        "`done` INTEGER NOT NULL, `edited` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_item_epochDay` ON `plan_item` (`epochDay`)")
            }
        }

        /**
         * 第 2 版：本地覆盖记下用户拿主意时教务的值（`seen*`），覆盖冲突从它推出来。
         *
         * 已有的覆盖按教务现在的值补，只补覆盖着的项：第 1 版的库没记用户拿主意时教务是什么，能拿到的只有现在的值。
         * v0.2.3 及以前，教务一改那节课，同步就整行 REPLACE、把覆盖级联删掉，留下来的覆盖教务之后都没改过，
         * 补上的就是当时的值；只有装过 v0.2.4、这期间教务又改了覆盖过的那一项的，那一次冲突升级后看不出来。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "`seenDayOfWeek` INTEGER",
                    "`seenStartPeriod` INTEGER",
                    "`seenEndPeriod` INTEGER",
                    "`seenWeeksBits` INTEGER",
                    "`seenTeacher` TEXT",
                    "`seenLocation` TEXT",
                ).forEach { db.execSQL("ALTER TABLE `session_override` ADD COLUMN $it") }
                db.execSQL(
                    """
                    UPDATE `session_override` SET
                        `seenDayOfWeek` = CASE WHEN `dayOfWeek` IS NULL THEN NULL
                            ELSE (SELECT s.`dayOfWeek` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END,
                        `seenStartPeriod` = CASE WHEN `startPeriod` IS NULL AND `endPeriod` IS NULL THEN NULL
                            ELSE (SELECT s.`startPeriod` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END,
                        `seenEndPeriod` = CASE WHEN `startPeriod` IS NULL AND `endPeriod` IS NULL THEN NULL
                            ELSE (SELECT s.`endPeriod` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END,
                        `seenWeeksBits` = CASE WHEN `weeksBits` IS NULL THEN NULL
                            ELSE (SELECT s.`weeksBits` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END,
                        `seenTeacher` = CASE WHEN `teacher` IS NULL THEN NULL
                            ELSE (SELECT s.`teacher` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END,
                        `seenLocation` = CASE WHEN `location` IS NULL THEN NULL
                            ELSE (SELECT s.`location` FROM `session` s WHERE s.`id` = `session_override`.`sessionId`) END
                    """.trimIndent(),
                )
            }
        }
    }
}
