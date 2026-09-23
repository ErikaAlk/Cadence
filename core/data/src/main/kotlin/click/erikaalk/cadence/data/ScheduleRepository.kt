package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.ActiveSessionResolver
import androidx.room.withTransaction
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.EventSlot
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.CourseWithSessions
import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.model.WeekSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.util.UUID

/**
 * 课表读写。UI / Widget / 提醒都从 [observeSchedule] 拿同一份数据，
 * 再交给 [ActiveSessionResolver] 判周次——不许谁自己去查表算。
 */
class ScheduleRepository(
    private val db: CadenceDatabase,
    private val defaultPeriods: PeriodSchedule,
    private val periodsBySource: Map<String, PeriodSchedule>,
    private val adjustments: List<DayAdjustment> = emptyList(),
) {

    fun observeSchedule(): Flow<Schedule> = combine(
        db.courses().observeAll(),
        db.sessions().observeAll(),
        db.overrides().observeAll(),
        db.semesters().observeActive(),
    ) { courses, sessions, overrides, semester ->
        buildSchedule(
            courses.map { it.toModel() },
            sessions.map { it.toModel() },
            overrides.map { it.toModel() },
            semester?.toModel(),
        )
    }

    fun observeResolver(): Flow<ActiveSessionResolver> = observeSchedule().map { ActiveSessionResolver(it) }

    suspend fun currentSchedule(): Schedule = observeSchedule().first()

    suspend fun currentResolver(): ActiveSessionResolver = ActiveSessionResolver(currentSchedule())

    private fun buildSchedule(
        courses: List<Course>,
        sessions: List<CourseSession>,
        overrides: List<SessionOverride>,
        semester: Semester?,
    ): Schedule {
        val courseById = courses.associateBy { it.id }
        val overrideById = overrides.associateBy { it.sessionId }
        val effective = sessions.mapNotNull { s ->
            val course = courseById[s.courseId] ?: return@mapNotNull null
            EffectiveSession(s, course, overrideById[s.id])
        }
        return Schedule(semester, effective, defaultPeriods, periodsBySource, adjustments)
    }

    // ── 课程与排课 ──────────────────────────────────────────

    suspend fun coursesWithSessions(): List<CourseWithSessions> {
        val sessions = db.sessions().getAll().map { it.toModel() }.groupBy { it.courseId }
        return db.courses().getAll().map { it.toModel() }
            .map { CourseWithSessions(it, sessions[it.id].orEmpty()) }
    }

    fun observeSources(): Flow<List<ScheduleSource>> =
        db.sources().observeAll().map { list -> list.map { it.toModel() } }

    suspend fun source(id: String): ScheduleSource? = db.sources().byId(id)?.toModel()

    suspend fun upsertSource(source: ScheduleSource) = db.sources().upsert(source.toEntity())

    suspend fun setAuthState(sourceId: String, state: click.erikaalk.cadence.model.AuthState) =
        db.sources().updateAuthState(sourceId, state.name)

    suspend fun setSyncEnabled(sourceId: String, enabled: Boolean) =
        db.sources().updateSyncEnabled(sourceId, enabled)

    suspend fun ensureSource(source: ScheduleSource) {
        if (db.sources().byId(source.id) == null) db.sources().upsert(source.toEntity())
    }

    // ── 用户自己改的东西（user-owned，同步永不覆盖）──────────

    suspend fun setDisplayName(courseId: String, displayName: String?) =
        updateCourse(courseId) { it.copy(displayName = displayName?.takeIf { n -> n.isNotBlank() }) }

    suspend fun setColor(courseId: String, colorIndex: Int) =
        updateCourse(courseId) { it.copy(colorIndex = colorIndex) }

    suspend fun setNote(courseId: String, note: String?) =
        updateCourse(courseId) { it.copy(note = note?.takeIf { n -> n.isNotBlank() }) }

    suspend fun setHidden(courseId: String, hidden: Boolean) =
        updateCourse(courseId) { it.copy(hidden = hidden) }

    private suspend fun updateCourse(courseId: String, transform: (Course) -> Course) {
        val current = db.courses().byId(courseId)?.toModel() ?: return
        val updated = transform(current).copy(updatedAt = Instant.now())
        db.courses().update(updated.toEntity())
    }

    // ── 本地覆盖 ────────────────────────────────────────────

    suspend fun setOverride(override: SessionOverride) {
        if (override.isEmpty) db.overrides().delete(override.sessionId)
        else db.overrides().upsert(override.toEntity())
    }

    suspend fun clearOverride(sessionId: String) = db.overrides().delete(sessionId)

    // ── 手动课程 ────────────────────────────────────────────

    suspend fun addManualCourse(
        officialName: String,
        displayName: String? = null,
        colorIndex: Int? = null,
        sessions: List<ManualSessionDraft>,
    ): String {
        val id = UUID.randomUUID().toString()
        val now = Instant.now()
        val course = Course(
            id = id,
            sourceId = Course.SOURCE_MANUAL,
            sourceCourseId = null,
            officialName = officialName,
            displayName = displayName,
            colorIndex = colorIndex ?: CoursePalette.assign(
                Course.SOURCE_MANUAL + "#name:" + officialName,
                usedColors(),
            ),
            createdAt = now,
            updatedAt = now,
        )
        db.courses().upsert(listOf(course.toEntity()))
        db.sessions().upsert(sessions.map { it.toSession(id).toEntity() })
        return id
    }

    /** 当前已经被占用的课程色，用来给新课程避开撞色。 */
    private suspend fun usedColors(): Set<Int> =
        db.courses().getAll().map { it.colorIndex }.toSet()

    suspend fun replaceManualSessions(courseId: String, sessions: List<ManualSessionDraft>) {
        val existing = db.sessions().byCourse(courseId).map { it.id }
        db.sessions().deleteByIds(existing)
        db.sessions().upsert(sessions.map { it.toSession(courseId).toEntity() })
    }

    // ── 别的应用加的活动（拾笺的讲座之类） ─────────────────────

    /**
     * 按 [key] 覆盖写一次活动：同一个 key 再写一遍就是改时间、改名字。存成手动课程
     * （不变量 5：同步永不删它），用户在 Cadence 里改过的显示名、颜色、隐藏照旧保留。
     */
    suspend fun putExternalEvent(key: String, title: String, location: String?, slot: EventSlot) {
        val id = externalCourseId(key)
        val now = Instant.now()
        val draft = ManualSessionDraft(
            id = id,
            dayOfWeek = slot.dayOfWeek,
            startPeriod = slot.startPeriod,
            endPeriod = slot.endPeriod,
            weeks = WeekSet.of(slot.week),
            location = location,
        )
        db.withTransaction {
            val existing = db.courses().byId(id)?.toModel()
            if (existing != null) {
                // upsert 是 REPLACE：先删后插，会连着把上课安排和用户的本地调整级联删掉。已有的只改名字
                db.courses().update(existing.copy(officialName = title, updatedAt = now).toEntity())
            } else {
                db.courses().upsert(listOf(Course(
                    id = id,
                    sourceId = Course.SOURCE_MANUAL,
                    sourceCourseId = key,
                    officialName = title,
                    colorIndex = CoursePalette.assign(Course.SOURCE_MANUAL + "#" + key, usedColors()),
                    createdAt = now,
                    updatedAt = now,
                ).toEntity()))
            }
            // 时段没变（只改了名字）就不动上课安排，用户对它的本地调整留着
            if (db.sessions().byCourse(id).map { it.toModel() } != listOf(draft.toSession(id))) {
                replaceManualSessions(id, listOf(draft))
            }
        }
    }

    /** 拿掉 [key] 那次活动，本来就没有返回 false。 */
    suspend fun deleteExternalEvent(key: String): Boolean {
        val id = externalCourseId(key)
        if (db.courses().byId(id) == null) return false
        deleteCourse(id)
        return true
    }

    suspend fun renameCourse(courseId: String, officialName: String) =
        updateCourse(courseId) { it.copy(officialName = officialName) }

    suspend fun deleteCourse(courseId: String) = db.courses().deleteByIds(listOf(courseId))

    // ── 学期 ────────────────────────────────────────────────

    suspend fun setActiveSemester(semester: Semester) = db.semesters().setActive(semester.toEntity())

    suspend fun activeSemester(): Semester? = db.semesters().activeNow()?.toModel()

    companion object {
        const val MANUAL_SOURCE_NAME = "手动添加"

        /** 别的应用加的活动用固定 ID：对外接口读出来的 class_id 就是「ext:应用包名:外部 ID@日期」。 */
        fun externalCourseId(key: String) = "ext:$key"

        fun manualSource() = ScheduleSource(
            id = Course.SOURCE_MANUAL,
            providerId = Course.SOURCE_MANUAL,
            displayName = MANUAL_SOURCE_NAME,
            sourceType = SourceType.MANUAL,
            authState = click.erikaalk.cadence.model.AuthState.NOT_REQUIRED,
        )
    }
}

/** 新建/编辑手动课程时，一次上课安排的草稿。 */
data class ManualSessionDraft(
    val id: String = UUID.randomUUID().toString(),
    val dayOfWeek: java.time.DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
    val weeks: click.erikaalk.cadence.model.WeekSet,
    val teacher: String? = null,
    val location: String? = null,
) {
    fun toSession(courseId: String) = CourseSession(
        id = id,
        courseId = courseId,
        sourceSessionId = null,
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        weeks = weeks,
        teacher = teacher,
        location = location,
    )
}
