package click.erikaalk.cadence.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CourseDao {
    @Query("SELECT * FROM course")
    fun observeAll(): Flow<List<CourseEntity>>

    @Query("SELECT * FROM course")
    suspend fun getAll(): List<CourseEntity>

    @Query("SELECT * FROM course WHERE id = :id")
    suspend fun byId(id: String): CourseEntity?

    /** 只用来写新行。改已有的行用 [update]：REPLACE 先删后插，这门课的上课安排连同本地覆盖会被级联删掉。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(courses: List<CourseEntity>)

    @Update
    suspend fun update(course: CourseEntity)

    @Query("DELETE FROM course WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM session")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM session")
    suspend fun getAll(): List<SessionEntity>

    @Query("SELECT * FROM session WHERE courseId = :courseId")
    suspend fun byCourse(courseId: String): List<SessionEntity>

    @Query("SELECT * FROM session WHERE id = :id")
    suspend fun byId(id: String): SessionEntity?

    /** 只用来写新行。改已有的行用 [update]。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(sessions: List<SessionEntity>)

    /** 原地改一行。upsert 是 REPLACE（先删后插），会把这次上课安排的本地覆盖级联删掉。 */
    @Update
    suspend fun update(session: SessionEntity)

    @Query("DELETE FROM session WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface OverrideDao {
    @Query("SELECT * FROM session_override")
    fun observeAll(): Flow<List<OverrideEntity>>

    @Query("SELECT * FROM session_override")
    suspend fun getAll(): List<OverrideEntity>

    @Query("SELECT * FROM session_override WHERE sessionId = :sessionId")
    suspend fun bySession(sessionId: String): OverrideEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(override: OverrideEntity)

    @Query("DELETE FROM session_override WHERE sessionId = :sessionId")
    suspend fun delete(sessionId: String)
}

@Dao
interface SemesterDao {
    @Query("SELECT * FROM semester WHERE active = 1 LIMIT 1")
    fun observeActive(): Flow<SemesterEntity?>

    @Query("SELECT * FROM semester WHERE active = 1 LIMIT 1")
    suspend fun activeNow(): SemesterEntity?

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

    @Query("SELECT * FROM source WHERE id = :id")
    suspend fun byId(id: String): SourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: SourceEntity)

    @Query("UPDATE source SET authState = :state WHERE id = :id")
    suspend fun updateAuthState(id: String, state: String)

    @Query("UPDATE source SET lastSyncTime = :time WHERE id = :id")
    suspend fun updateLastSync(id: String, time: Long)

    @Query("UPDATE source SET syncEnabled = :enabled WHERE id = :id")
    suspend fun updateSyncEnabled(id: String, enabled: Boolean)
}

@Database(
    entities = [
        CourseEntity::class,
        SessionEntity::class,
        OverrideEntity::class,
        SemesterEntity::class,
        SourceEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class CadenceDatabase : RoomDatabase() {
    abstract fun courses(): CourseDao
    abstract fun sessions(): SessionDao
    abstract fun overrides(): OverrideDao
    abstract fun semesters(): SemesterDao
    abstract fun sources(): SourceDao

    companion object {
        const val NAME = "cadence.db"

        /** 建库放在这里，:app 就不用把 Room 拉进自己的 classpath。 */
        fun create(context: android.content.Context): CadenceDatabase =
            androidx.room.Room.databaseBuilder(context, CadenceDatabase::class.java, NAME).build()
    }
}
