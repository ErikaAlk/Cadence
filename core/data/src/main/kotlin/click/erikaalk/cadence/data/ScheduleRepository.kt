package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.CourseEntity
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.ActiveSessionResolver
import androidx.room.withTransaction
import click.erikaalk.cadence.domain.CoursePalette
import click.erikaalk.cadence.domain.EventSlot
import click.erikaalk.cadence.domain.eventSlot
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.TeachingWeeks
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
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.model.WeekSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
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

    private class RestoreState(val revision: Long) {
        val changed = CompletableDeferred<Unit>()
    }
    @Volatile private var restoreState = RestoreState(0)
    internal val restoreRevision get() = restoreState.revision
    internal fun restoreSignal(expected: Long): Deferred<Unit>? =
        restoreState.takeIf { it.revision == expected }?.changed

    internal fun markRestored() {
        val previous = restoreState
        restoreState = RestoreState(previous.revision + 1)
        previous.changed.complete(Unit)
    }

    // 一次提交可能同时修改四张表。每次从同一个事务读取，避免拼出新旧混合的课表。
    private val schedules = db.invalidationTracker
        .createFlow("course", "session", "session_override", "semester")
        .conflate()
        .map { currentSchedule() }
    private val resolvers = schedules.map { ActiveSessionResolver(it) }

    fun observeSchedule(): Flow<Schedule> = schedules

    fun observeResolver(): Flow<ActiveSessionResolver> = resolvers

    suspend fun currentSchedule(): Schedule = db.withTransaction {
        val semester = db.semesters().activeNow()?.toModel()
        val rows = db.sessions().getAll()
        if (rows.isEmpty()) return@withTransaction Schedule(semester, emptyList(), defaultPeriods, periodsBySource, adjustments)
        val courses = db.courses().getAll().associateBy({ it.id }, { it.toModel() })
        val overrides = db.overrides().getAll().associateBy({ it.sessionId }, { it.toModel() })
        val effective = rows.mapNotNull { row ->
            val course = courses[row.courseId] ?: return@mapNotNull null
            EffectiveSession(row.toModel(), course, overrides[row.id])
        }
        Schedule(semester, effective, defaultPeriods, periodsBySource, adjustments)
    }

    suspend fun currentResolver(): ActiveSessionResolver = ActiveSessionResolver(currentSchedule())

    /** 计划和校历只用学期、作息与调休，无需读取课程和个人覆盖。 */
    fun calendarResolver(semester: Semester?) =
        ActiveSessionResolver(Schedule(semester, emptyList(), defaultPeriods, periodsBySource, adjustments))

    // ── 课程与排课 ──────────────────────────────────────────

    suspend fun coursesWithSessions(sourceId: String? = null): List<CourseWithSessions> = db.withTransaction {
        coursesWithSessionsInTransaction(sourceId)
    }

    internal suspend fun coursesWithSessionsInTransaction(sourceId: String?): List<CourseWithSessions> {
        check(db.inTransaction()) { "课程与排课必须在同一事务中读取" }
        val courses = if (sourceId == null) db.courses().getAll() else db.courses().bySource(sourceId)
        if (courses.isEmpty()) return emptyList()
        val rows = if (sourceId == null) db.sessions().getAll() else db.sessions().bySource(sourceId)
        val sessions = rows.groupBy({ it.courseId }, { it.toModel() })
        return courses.map { CourseWithSessions(it.toModel(), sessions[it.id].orEmpty()) }
    }

    private val sources =
        db.sources().observeAll().map { list -> list.map { it.toModel() } }

    fun observeSources(): Flow<List<ScheduleSource>> = sources

    suspend fun currentSources(): List<ScheduleSource> = db.sources().getAll().map { it.toModel() }

    suspend fun connectedSchools(): List<ScheduleSource> =
        db.sources().byTypeAndAuth(SourceType.SCHOOL.name, AuthState.CONNECTED.name).map { it.toModel() }

    suspend fun sourceIds(): Set<String> = db.sources().ids().toSet()

    suspend fun source(id: String): ScheduleSource? = db.sources().byId(id)?.toModel()

    suspend fun upsertSource(source: ScheduleSource) = db.sources().upsert(source.toEntity())

    /** 仅用于用户主动登录。自动续期保留上次同步时间。 */
    suspend fun recordLogin(sourceId: String) =
        db.sources().recordLogin(sourceId, AuthState.CONNECTED.name)

    suspend fun setAuthState(sourceId: String, state: AuthState) =
        db.sources().updateAuthState(sourceId, state.name)

    fun saveSyncPreference(scope: CoroutineScope, sourceId: String, enabled: Boolean) =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { setSyncEnabled(sourceId, enabled) }
        }

    suspend fun setSyncEnabled(sourceId: String, enabled: Boolean) =
        db.sources().updateSyncEnabled(sourceId, enabled)

    suspend fun ensureSources(sources: List<ScheduleSource>) {
        if (sources.isNotEmpty()) db.sources().insertMissing(sources.map { it.toEntity() })
    }

    // ── 用户自己改的东西（user-owned，同步永不覆盖）──────────

    suspend fun setDisplayName(shown: Course, displayName: String?) =
        updateCourse(shown) { it.copy(displayName = displayName?.takeIf { n -> n.isNotBlank() }) }

    suspend fun setColor(shown: Course, colorIndex: Int) =
        updateCourse(shown) { it.copy(colorIndex = colorIndex) }

    suspend fun setNote(shown: Course, note: String?) =
        updateCourse(shown) { it.copy(note = note?.takeIf { n -> n.isNotBlank() }) }

    suspend fun setHidden(shown: Course, hidden: Boolean) =
        updateCourse(shown) { it.copy(hidden = hidden) }

    private suspend fun currentCourse(shown: Course) = db.courses().byId(shown.id)?.takeIf {
        it.sourceId == shown.sourceId && it.sourceCourseId == shown.sourceCourseId
    }

    private suspend fun updateCourse(shown: Course, transform: (Course) -> Course) = db.withTransaction {
        val current = currentCourse(shown)?.toModel() ?: return@withTransaction false
        val updated = transform(current)
        if (updated == current) return@withTransaction false
        db.courses().update(updated.copy(updatedAt = Instant.now()).toEntity())
        true
    }

    // ── 本地覆盖 ────────────────────────────────────────────
    // 课表显示的值变了，调用方要走后处理链（不变量 10）：提醒标题、小组件上都有教室。见 CadenceGraph。

    /**
     * 保存覆盖时记录用户看到的教务值。排队期间的教务变更仍需确认。
     */
    internal suspend fun setOverride(override: SessionOverride) = setOverride(override.sessionId, null) { override }

    suspend fun setOverride(shown: EffectiveSession, edit: (SessionOverride) -> SessionOverride) =
        setOverride(shown.id, shown, edit)

    private suspend fun setOverride(
        sessionId: String, shown: EffectiveSession?, edit: (SessionOverride) -> SessionOverride,
    ) = db.withTransaction {
        val remote = db.sessions().byId(sessionId)?.toModel() ?: return@withTransaction false
        if (shown != null && (remote.courseId != shown.course.id ||
                remote.sourceSessionId != shown.session.sourceSessionId || currentCourse(shown.course) == null)
        ) return@withTransaction false
        val previous = db.overrides().bySession(sessionId)?.toModel()
        val override = edit(previous ?: SessionOverride(sessionId))
        require(override.sessionId == sessionId)
        val stamped = OverrideConflicts.stamp(previous, override, shown?.session ?: remote)
        if (stamped == previous || previous == null && stamped.isEmpty) return@withTransaction false
        val periods = stamped.resolvePeriods(remote)
        require((periods.startPeriod ?: remote.startPeriod) in 1..(periods.endPeriod ?: remote.endPeriod)) {
            "结束节次不能早于开始节次"
        }
        stamped.weeks?.lastWeek()?.let { growTotalWeeks(it) }
        writeOverride(stamped)
        true
    }

    suspend fun clearOverride(shown: EffectiveSession) = db.withTransaction {
        val expected = shown.override ?: return@withTransaction false
        if (db.overrides().bySession(shown.id)?.toModel() != expected) return@withTransaction false
        if (db.sessions().byId(shown.id)?.toModel() != shown.session) return@withTransaction false
        if (shown.session.courseId != shown.course.id || currentCourse(shown.course) == null) return@withTransaction false
        db.overrides().delete(shown.id) > 0
    }

    /**
     * 冲突里选“保留我的”：覆盖值不动，记下教务这一项现在的值，这条冲突就没了。课表显示的值不变，不用走后处理链。
     * 冲突是从点下去之前的课表推出来的，这之间同步可能已经删掉这节课、别处可能已经清掉这一项，那就什么都不做。
     */
    suspend fun keepOverride(conflict: OverrideConflict) = resolve(conflict) { current, remote ->
        OverrideConflicts.keepMine(current, conflict.field, remote)
    }

    /** 冲突里选“用教务的”：清掉这一项覆盖，一项都不剩就整条删掉。课表显示的值变了，调用方要走后处理链。 */
    suspend fun useRemote(conflict: OverrideConflict) = resolve(conflict) { current, _ ->
        OverrideConflicts.useRemote(current, conflict.field)
    }

    private suspend fun resolve(
        conflict: OverrideConflict,
        decide: (SessionOverride, CourseSession) -> SessionOverride,
    ) = db.withTransaction {
        val remote = db.sessions().byId(conflict.sessionId)?.toModel() ?: return@withTransaction false
        val current = db.overrides().bySession(remote.id)?.toModel() ?: return@withTransaction false
        val course = db.courses().byId(remote.courseId)?.toModel() ?: return@withTransaction false
        val session = EffectiveSession(remote, course, current)
        if (!OverrideConflicts.isPending(session, conflict)) return@withTransaction false
        writeOverride(decide(current, remote))
        true
    }

    private suspend fun writeOverride(override: SessionOverride) {
        if (override.isEmpty) db.overrides().delete(override.sessionId)
        else db.overrides().upsert(override.toEntity())
    }

    // ── 手动课程 ────────────────────────────────────────────

    internal fun supportsPeriods(sourceId: String, start: Int, end: Int): Boolean {
        val periods = periodsBySource[sourceId] ?: defaultPeriods
        return start > 0 && start <= end &&
            (periods.startOf(start) ?: defaultPeriods.startOf(start)) != null &&
            (periods.endOf(end) ?: defaultPeriods.endOf(end)) != null
    }

    suspend fun addManualCourse(
        officialName: String,
        displayName: String? = null,
        colorIndex: Int? = null,
        sessions: List<ManualSessionDraft>,
    ): String = db.withTransaction {
        require(sessions.isNotEmpty()) { "请至少添加一次上课安排" }
        require(sessions.all { it.weeks.isNotEmpty }) { "每次上课安排都需要选择周次" }
        require(sessions.all { supportsPeriods(Course.SOURCE_MANUAL, it.startPeriod, it.endPeriod) }) {
            "上课节次超出作息范围"
        }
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
        db.courses().insert(listOf(course.toEntity()))
        db.sessions().insert(sessions.map { it.toSession(id).toEntity() })
        growTotalWeeks(sessions.maxOf { checkNotNull(it.weeks.lastWeek()) })
        id
    }

    /** 按界面实际显示的颜色去重，保留旧课表的原始编号。 */
    internal suspend fun usedColors(): MutableSet<Int> =
        db.courses().usedColorIndices().mapTo(mutableSetOf()) { it.mod(CoursePalette.SIZE) }

    // ── 别的应用加的活动（拾笺的讲座、晚自习） ─────────────────────

    enum class EventWrite { OUTSIDE_SCHEDULE, UNCHANGED, CHANGED }

    /**
     * 按 [externalId] 覆盖写 [app] 的一次活动：同一个 ID 再写一遍就是改时间、改名字、改地点。
     *
     * 一次活动是一次上课安排，ID 固定是 [externalSessionId]（对外接口读回来的 class_id 就是它拼上日期）。
     * 同一个应用、同一个名字的活动并成一门手动课程 [externalCourseId]：拾笺的晚自习一周写一次，
     * 一次一门的话课表里是几十门同名的课，颜色各不相同，隐藏也只能一周一周地隐藏。
     * 手动课程同步永不删（不变量 5）；用户给这门课改的显示名、颜色、备注、隐藏，再写也不会改回去。
     */
    suspend fun putExternalEvent(
        app: String, externalId: String, title: String, location: String?, start: LocalDateTime, end: LocalDateTime,
    ): EventWrite = db.withTransaction {
        val slot = calendarResolver(activeSemester()).eventSlot(start, end) ?: return@withTransaction EventWrite.OUTSIDE_SCHEDULE
        putExternalEvent(app, externalId, title, location, slot)
    }

    internal suspend fun putExternalEvent(app: String, externalId: String, title: String, location: String?, slot: EventSlot): EventWrite {
        val sessionId = externalSessionId(app, externalId)
        val courseId = externalCourseId(app, title)
        val draft = ManualSessionDraft(
            id = sessionId,
            dayOfWeek = slot.dayOfWeek,
            startPeriod = slot.startPeriod,
            endPeriod = slot.endPeriod,
            weeks = WeekSet.of(slot.week),
            location = location,
        )
        return db.withTransaction {
            // 旧版的数据先并好再写：先写的那一周要是带着自己的设置建出新课，合并时其余几周的设置就用不上了
            val merged = processLegacyEvents(LegacyAction.MERGE)
            val existing = db.sessions().byId(sessionId)?.toModel()
            val session = draft.toSession(courseId).copy(note = existing?.note)
            val target = externalCourse(app, courseId)
            if (existing == session) return@withTransaction if (merged) EventWrite.CHANGED else EventWrite.UNCHANGED
            // 改了名字的活动从原来那门课挪出来
            val previous = existing?.courseId?.takeIf { it != courseId }?.let { checkNotNull(externalCourse(app, it)) }
            if (target == null) {
                val now = Instant.now()
                db.courses().insert(listOf(Course(
                    id = courseId,
                    sourceId = Course.SOURCE_MANUAL,
                    sourceCourseId = "$app#$title",
                    officialName = title,
                    // 挪到一门新课时，用户给原来那门改的东西跟过来：改个名字不该让隐藏了的课冒出来
                    displayName = previous?.displayName,
                    colorIndex = previous?.colorIndex
                        ?: CoursePalette.assign("${Course.SOURCE_MANUAL}#$app#$title", usedColors()),
                    note = previous?.note,
                    hidden = previous?.hidden ?: false,
                    createdAt = now,
                    updatedAt = now,
                ).toEntity()))
            }
            if (existing == null) {
                db.sessions().insert(listOf(session.toEntity()))
            } else {
                // 改名只移动所属课程。时段或地点变化时移除过期的本地调整，保留本次备注。
                if (existing.copy(courseId = courseId) != session) db.overrides().delete(sessionId)
                db.sessions().update(session.toEntity())
            }
            previous?.let { db.courses().deleteIfEmpty(it.id) }
            EventWrite.CHANGED
        }
    }

    data class EventDeletion(val merged: Boolean, val deleted: Boolean)

    /** 最后一次活动删除后清理课程。即使目标不存在，也要报告旧数据是否已合并。 */
    suspend fun deleteExternalEvent(app: String, externalId: String): EventDeletion = db.withTransaction {
        // 同上：删掉的那一周要是最早加进来的，合并后的颜色、显示名照样从它取
        val merged = processLegacyEvents(LegacyAction.MERGE)
        val session = db.sessions().byId(externalSessionId(app, externalId))
            ?: return@withTransaction EventDeletion(merged, false)
        checkNotNull(externalCourse(app, session.courseId))
        db.sessions().deleteByIds(listOf(session.id))
        db.courses().deleteIfEmpty(session.courseId)
        EventDeletion(merged, true)
    }

    /** 备份中的排课编号可以和外部活动相同，写入前核对所属课程。旧文件可能缺少 sourceCourseId。 */
    private suspend fun externalCourse(app: String, id: String) = db.courses().byId(id)?.also { course ->
        require(course.belongsToApp(app)) { "活动编号与原有课程的来源不一致" }
    }

    private fun CourseEntity.belongsToApp(app: String): Boolean =
        sourceId == Course.SOURCE_MANUAL && id.startsWith(externalCourseId(app, "")) &&
            (sourceCourseId == null || sourceCourseId == id.removePrefix(EXTERNAL_PREFIX))

    /**
     * v0.2.3 之前一次活动存成一门课（课程 ID 和那次上课安排的 ID 相同）。按应用和名字并进 [putExternalEvent]
     * 现在用的那门课，返回动没动过。启动、导入文件时跑，[putExternalEvent]、[deleteExternalEvent] 动手之前也先跑一遍，
     * 所以拾笺赶在启动合并之前写进来，结果也一样。没有旧数据就什么都不做。
     *
     * 几门旧课的用户设置合成一份：颜色、创建时间取最早加进来的那门，显示名、备注取最早写过的，
     * 全部隐藏了才隐藏（只隐藏过其中一周的，合起来不该把整门课藏掉）。上课安排原地挪过去，本地覆盖留着。
     */
    suspend fun mergeExternalEvents(rejectConflicts: Boolean = false): Boolean =
        db.withTransaction { processLegacyEvents(if (rejectConflicts) LegacyAction.RESTORE else LegacyAction.MERGE) }

    class EventSourceConflict(val title: String) : IllegalArgumentException("旧活动的来源不一致")

    internal suspend fun checkEventExport() {
        processLegacyEvents(LegacyAction.CHECK_EXPORT)
    }

    private enum class LegacyAction { MERGE, RESTORE, CHECK_EXPORT }

    /** 在调用方的事务内检查归属。导出只检查，合并时才移动排课。 */
    private suspend fun processLegacyEvents(action: LegacyAction): Boolean {
        var changed = false
        var merging: String? = null
        var preserved = 0
        while (true) {
            // 查询已按应用、课程名、创建时间、ID 排序。同一组跨页时，接着补全本次新建的课程。
            val page = db.courses().legacyEvents(Course.SOURCE_MANUAL, EXTERNAL_PREFIX, preserved)
            if (page.isEmpty()) return changed
            val groups = page.groupBy { it.id.removePrefix(EXTERNAL_PREFIX).substringBefore(':') to it.officialName }
            for ((key, candidates) in groups) {
                val (app, title) = key
                val courseId = externalCourseId(app, title)
                val existing = db.courses().byId(courseId)
                val members = if (existing != null && !existing.belongsToApp(app)) emptyList() else {
                    // 旧版来源编号为「包名:外部编号」，部分旧文件缺少该字段。
                    candidates.filter { it.sourceCourseId == null || it.sourceCourseId.startsWith("$app:") }
                }
                if (members.size != candidates.size) {
                    // 下一页只跳过仍留在表中的旧记录。
                    if (action != LegacyAction.MERGE) throw EventSourceConflict(title)
                    preserved += candidates.size - members.size
                    if (members.isEmpty()) continue
                }
                if (action == LegacyAction.CHECK_EXPORT) {
                    preserved += members.size
                    continue
                }
                if (existing == null || merging == courseId) {
                    val group = (existing ?: members.first()).copy(
                        id = courseId,
                        sourceCourseId = "$app#$title",
                        displayName = existing?.displayName ?: members.firstNotNullOfOrNull { it.displayName },
                        note = existing?.note ?: members.firstNotNullOfOrNull { it.note },
                        hidden = existing?.hidden != false && members.all { it.hidden },
                        updatedAt = maxOf(existing?.updatedAt ?: Long.MIN_VALUE, members.maxOf { it.updatedAt }),
                    )
                    if (existing == null) db.courses().insert(listOf(group)) else db.courses().update(group)
                    merging = courseId
                }
                val ids = members.map { it.id }
                db.sessions().moveLegacyEvents(ids, courseId)
                db.courses().deleteByIds(ids)
                changed = true
            }
        }
    }

    suspend fun deleteManualCourse(expected: Course, sessions: List<CourseSession>): Boolean = db.withTransaction {
        // 修改时间只精确到毫秒，恢复备份也可能保留相同时间。
        if (!expected.isManual || db.courses().byId(expected.id) != expected.toEntity()) return@withTransaction false
        val current = db.sessions().byCourse(expected.id)
        if (current.size != sessions.size) return@withTransaction false
        val expectedRows = sessions.mapTo(hashSetOf()) { it.toEntity() }
        if (!expectedRows.containsAll(current)) return@withTransaction false
        db.courses().deleteByIds(listOf(expected.id))
        true
    }

    // ── 学期 ────────────────────────────────────────────────

    suspend fun setActiveSemester(semester: Semester) = db.semesters().setActive(semester.toEntity())

    suspend fun activeSemester(): Semester? = db.semesters().activeNow()?.toModel()

    /** 启动时在同一事务中完成旧活动合并和学期初始化，返回是否合并了活动。 */
    suspend fun initializeSchedule(): Boolean = db.withTransaction {
        val merged = processLegacyEvents(LegacyAction.MERGE)
        growTotalWeeks(0)
        merged
    }

    /** 旧备份缺少学期时补足排课所需周数，已有的开学日期不变。 */
    suspend fun ensureSemester(minimumWeeks: Int = 0) = db.withTransaction<Unit> {
        growTotalWeeks(minimumWeeks)
    }

    /** 面板打开期间可能发生同步。只把相对初始表单改过的字段写入最新学期。 */
    suspend fun saveSemester(
        original: Semester?,
        name: String,
        startDate: LocalDate,
        totalWeeks: Int,
    ): Boolean = editSemester(original?.id) { latest ->
        if (original == null) {
            Semester(UUID.randomUUID().toString(), "local", null, name, startDate, totalWeeks, true)
        } else {
            checkNotNull(latest)
            if (name != original.name && latest.name != original.name && name != latest.name) return@editSemester null
            if (startDate != original.firstMonday && latest.firstMonday != original.firstMonday &&
                TeachingWeeks.mondayOf(startDate) != latest.firstMonday
            ) return@editSemester null
            latest.copy(
                name = if (name == original.name) latest.name else name,
                // 面板显示第一周的周一，数据库里的原始日期也可能是这周的其他日期。
                startDate = if (startDate == original.firstMonday) latest.startDate else startDate,
                totalWeeks = when {
                    totalWeeks == original.totalWeeks || totalWeeks == latest.totalWeeks -> latest.totalWeeks
                    latest.totalWeeks < original.totalWeeks -> return@editSemester null
                    latest.totalWeeks > original.totalWeeks && totalWeeks < latest.totalWeeks -> return@editSemester null
                    else -> totalWeeks
                },
            )
        }
    }

    suspend fun setSemesterStart(original: Semester, startDate: LocalDate): Boolean =
        editSemester(original.id) { latest ->
            checkNotNull(latest)
            if (latest.firstMonday != original.firstMonday || latest.totalWeeks < original.totalWeeks) {
                return@editSemester null
            }
            if (startDate == latest.firstMonday) latest else latest.copy(startDate = startDate)
        }

    private suspend fun editSemester(expectedId: String?, edit: (Semester?) -> Semester?): Boolean = db.withTransaction {
        val latest = activeSemester()
        if (latest?.id != expectedId) return@withTransaction false
        val updated = edit(latest) ?: return@withTransaction false
        if (!Semester.supports(updated.startDate, updated.totalWeeks)) return@withTransaction false
        if (updated != latest) setActiveSemester(updated)
        true
    }

    /** 在写入上课安排的同一个事务里扩展学期，保留开学日期和用户已设的总周数下限。 */
    internal suspend fun growTotalWeeks(maxWeek: Int): Boolean {
        val semester = activeSemester()
        if (semester == null) {
            val monday = TeachingWeeks.mondayOf(LocalDate.now())
            check(saveSemester(null, "当前学期", monday, maxOf(DEFAULT_TOTAL_WEEKS, maxWeek)))
            return true
        }
        if (maxWeek <= semester.totalWeeks) return false
        require(Semester.supports(semester.startDate, maxWeek)) { "延长后的学期超出日期范围" }
        check(db.semesters().extendActive(semester.id, maxWeek) == 1)
        return true
    }

    companion object {
        const val DEFAULT_TOTAL_WEEKS = 16
        const val MANUAL_SOURCE_NAME = "手动添加"

        private const val EXTERNAL_PREFIX = "ext:"

        /** 别的应用加的一次活动用固定 ID：对外接口读出来的 class_id 就是「ext:应用包名:外部 ID@日期」，不能变。 */
        fun externalSessionId(app: String, externalId: String) = "$EXTERNAL_PREFIX$app:$externalId"

        /** 同一个应用、同一个名字的活动并成的那门课。包名里没有 #，和上面的 ID 撞不上。 */
        fun externalCourseId(app: String, title: String) = "$EXTERNAL_PREFIX$app#$title"

        fun manualSource() = ScheduleSource(
            id = Course.SOURCE_MANUAL,
            providerId = Course.SOURCE_MANUAL,
            displayName = MANUAL_SOURCE_NAME,
            sourceType = SourceType.MANUAL,
            authState = AuthState.NOT_REQUIRED,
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
