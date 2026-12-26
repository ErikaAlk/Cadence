package click.erikaalk.cadence.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * 表结构。存的都是原始类型，不用 TypeConverter——
 * 周次是 Long 位集、星期是 1..7、日期是 epochDay，读写两端各一个映射函数就够了，
 * 比一堆转换器好排查。
 */

@Entity(tableName = "course")
data class CourseEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val sourceCourseId: String?,
    val officialName: String,
    // ↓ user-owned，同步永不覆盖
    val displayName: String?,
    val colorIndex: Int,
    val note: String?,
    val hidden: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "session",
    foreignKeys = [
        ForeignKey(
            entity = CourseEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("courseId")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val courseId: String,
    val sourceSessionId: String?,
    val dayOfWeek: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    val weeksBits: Long,
    val teacher: String?,
    val location: String?,
    val note: String?,
)

/**
 * 本地覆盖。字段为 null = 这一项不覆盖。
 * `seen*` 是用户就那一项拿主意时教务的值（`OverrideSeen`），冲突从它推出来，不另存冲突表。
 */
@Entity(
    tableName = "session_override",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class OverrideEntity(
    @PrimaryKey val sessionId: String,
    val dayOfWeek: Int?,
    val startPeriod: Int?,
    val endPeriod: Int?,
    val weeksBits: Long?,
    val teacher: String?,
    val location: String?,
    // ↓ 第 2 版加的，见 CadenceDatabase.MIGRATION_1_2
    val seenDayOfWeek: Int?,
    val seenStartPeriod: Int?,
    val seenEndPeriod: Int?,
    val seenWeeksBits: Long?,
    val seenTeacher: String?,
    val seenLocation: String?,
)

@Entity(tableName = "semester")
data class SemesterEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val remoteTermId: String?,
    val name: String,
    val startEpochDay: Long,
    val totalWeeks: Int,
    val active: Boolean,
)

@Entity(tableName = "source")
data class SourceEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val displayName: String,
    val sourceType: String,
    val enabled: Boolean,
    val syncEnabled: Boolean,
    val lastSyncTime: Long?,
    val authState: String,
)

/** 计划的一项，第 3 版加的。日期是 epochDay，时间是当天第几分钟，都是 null 就是当天的待办。 */
@Entity(tableName = "plan_item", indices = [Index("epochDay")])
data class PlanEntity(
    @PrimaryKey val id: String,
    val source: String,
    val sourceName: String?,
    val title: String,
    val note: String?,
    val epochDay: Long,
    val startMinute: Int?,
    val endMinute: Int?,
    val done: Boolean,
    val edited: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

// ── 映射 ────────────────────────────────────────────────────

fun PlanEntity.toModel() = PlanItem(
    id = id,
    source = source,
    sourceName = sourceName,
    title = title,
    note = note,
    date = LocalDate.ofEpochDay(epochDay),
    start = startMinute?.takeUnless { it == endMinute }?.let { LocalTime.ofSecondOfDay(it * 60L) },
    end = endMinute?.takeUnless { it == startMinute }?.let { LocalTime.ofSecondOfDay(it * 60L) },
    unconfirmedTime = startMinute?.takeIf { it == endMinute }?.let { LocalTime.ofSecondOfDay(it * 60L) },
    done = done,
    edited = edited,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)

fun PlanItem.toEntity() = PlanEntity(
    id = id,
    source = source,
    sourceName = sourceName,
    title = title,
    note = note,
    epochDay = date.toEpochDay(),
    startMinute = (start ?: unconfirmedTime)?.let { it.toSecondOfDay() / 60 },
    endMinute = (end ?: unconfirmedTime)?.let { it.toSecondOfDay() / 60 },
    done = done,
    edited = edited,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
)

fun CourseEntity.toModel() = Course(
    id = id,
    sourceId = sourceId,
    sourceCourseId = sourceCourseId,
    officialName = officialName,
    displayName = displayName,
    colorIndex = colorIndex,
    note = note,
    hidden = hidden,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)

fun Course.toEntity() = CourseEntity(
    id = id,
    sourceId = sourceId,
    sourceCourseId = sourceCourseId,
    officialName = officialName,
    displayName = displayName,
    colorIndex = colorIndex,
    note = note,
    hidden = hidden,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
)

fun SessionEntity.toModel() = CourseSession(
    id = id,
    courseId = courseId,
    sourceSessionId = sourceSessionId,
    dayOfWeek = DayOfWeek.of(dayOfWeek),
    startPeriod = startPeriod,
    endPeriod = endPeriod,
    weeks = WeekSet(weeksBits),
    teacher = teacher,
    location = location,
    note = note,
)

fun CourseSession.toEntity() = SessionEntity(
    id = id,
    courseId = courseId,
    sourceSessionId = sourceSessionId,
    dayOfWeek = dayOfWeek.value,
    startPeriod = startPeriod,
    endPeriod = endPeriod,
    weeksBits = weeks.bits,
    teacher = teacher,
    location = location,
    note = note,
)

fun OverrideEntity.toModel() = SessionOverride(
    sessionId = sessionId,
    dayOfWeek = dayOfWeek?.let { DayOfWeek.of(it) },
    startPeriod = startPeriod,
    endPeriod = endPeriod,
    weeks = weeksBits?.let { WeekSet(it) },
    teacher = teacher,
    location = location,
    seen = OverrideSeen(
        dayOfWeek = seenDayOfWeek?.let { DayOfWeek.of(it) },
        startPeriod = seenStartPeriod,
        endPeriod = seenEndPeriod,
        weeks = seenWeeksBits?.let { WeekSet(it) },
        teacher = seenTeacher,
        location = seenLocation,
    ),
)

fun SessionOverride.toEntity() = OverrideEntity(
    sessionId = sessionId,
    dayOfWeek = dayOfWeek?.value,
    startPeriod = startPeriod,
    endPeriod = endPeriod,
    weeksBits = weeks?.bits,
    teacher = teacher,
    location = location,
    seenDayOfWeek = seen.dayOfWeek?.value,
    seenStartPeriod = seen.startPeriod,
    seenEndPeriod = seen.endPeriod,
    seenWeeksBits = seen.weeks?.bits,
    seenTeacher = seen.teacher,
    seenLocation = seen.location,
)

fun SemesterEntity.toModel() = Semester(
    id = id,
    sourceId = sourceId,
    remoteTermId = remoteTermId,
    name = name,
    startDate = LocalDate.ofEpochDay(startEpochDay),
    totalWeeks = totalWeeks,
    active = active,
)

fun Semester.toEntity() = SemesterEntity(
    id = id,
    sourceId = sourceId,
    remoteTermId = remoteTermId,
    name = name,
    startEpochDay = startDate.toEpochDay(),
    totalWeeks = totalWeeks,
    active = active,
)

fun SourceEntity.toModel() = ScheduleSource(
    id = id,
    providerId = providerId,
    displayName = displayName,
    sourceType = runCatching { SourceType.valueOf(sourceType) }.getOrDefault(SourceType.SCHOOL),
    enabled = enabled,
    syncEnabled = syncEnabled,
    lastSyncTime = lastSyncTime?.let { Instant.ofEpochMilli(it) },
    authState = runCatching { AuthState.valueOf(authState) }.getOrDefault(AuthState.NOT_CONNECTED),
)

fun ScheduleSource.toEntity() = SourceEntity(
    id = id,
    providerId = providerId,
    displayName = displayName,
    sourceType = sourceType.name,
    enabled = enabled,
    syncEnabled = syncEnabled,
    lastSyncTime = lastSyncTime?.toEpochMilli(),
    authState = authState.name,
)
