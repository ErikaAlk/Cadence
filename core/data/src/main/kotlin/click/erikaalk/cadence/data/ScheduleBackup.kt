package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.SemesterEntity
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.WeekSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * 本地导出 / 导入。**不含任何认证信息**——只有课表本身和用户自己的设置。
 * 导入是全量替换，所以调用方必须先跟用户确认。
 */
class ScheduleBackup(private val db: CadenceDatabase, private val repo: ScheduleRepository) {

    private data class Snapshot(
        val courses: List<Course>,
        val sessions: List<CourseSession>,
        val overrides: List<SessionOverride>,
        val plans: List<PlanItem>,
        val semester: SemesterEntity?,
    )

    suspend fun export(): String = withContext(Dispatchers.Default) {
        // 同步可能同时改动多张表，读完同一份快照就释放事务，再序列化。
        val snapshot = db.withTransaction {
            Snapshot(
                db.courses().getAll().map { it.toModel() },
                db.sessions().getAll().map { it.toModel() },
                db.overrides().getAll().map { it.toModel() },
                db.plans().getAll().map { it.toModel() },
                db.semesters().activeNow(),
            )
        }
        val root = JSONObject()
        root.put("version", VERSION)

        val courses = JSONArray()
        snapshot.courses.forEach { c ->
            courses.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("sourceId", c.sourceId)
                    put("sourceCourseId", c.sourceCourseId ?: JSONObject.NULL)
                    put("officialName", c.officialName)
                    put("displayName", c.displayName ?: JSONObject.NULL)
                    put("colorIndex", c.colorIndex)
                    put("note", c.note ?: JSONObject.NULL)
                    put("hidden", c.hidden)
                },
            )
        }
        root.put("courses", courses)

        val sessions = JSONArray()
        snapshot.sessions.forEach { s ->
            sessions.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("courseId", s.courseId)
                    put("sourceSessionId", s.sourceSessionId ?: JSONObject.NULL)
                    put("dayOfWeek", s.dayOfWeek.value)
                    put("startPeriod", s.startPeriod)
                    put("endPeriod", s.endPeriod)
                    put("weeks", s.weeks.format())
                    put("teacher", s.teacher ?: JSONObject.NULL)
                    put("location", s.location ?: JSONObject.NULL)
                },
            )
        }
        root.put("sessions", sessions)

        val overrides = JSONArray()
        snapshot.overrides.forEach { o ->
            overrides.put(
                JSONObject().apply {
                    put("sessionId", o.sessionId)
                    put("dayOfWeek", o.dayOfWeek?.value ?: JSONObject.NULL)
                    put("startPeriod", o.startPeriod ?: JSONObject.NULL)
                    put("endPeriod", o.endPeriod ?: JSONObject.NULL)
                    put("weeks", o.weeks?.format() ?: JSONObject.NULL)
                    put("teacher", o.teacher ?: JSONObject.NULL)
                    put("location", o.location ?: JSONObject.NULL)
                    // 用户拿主意时教务的值：没拿主意的冲突导到别的手机上还在
                    put(
                        "seen",
                        JSONObject().apply {
                            put("dayOfWeek", o.seen.dayOfWeek?.value ?: JSONObject.NULL)
                            put("startPeriod", o.seen.startPeriod ?: JSONObject.NULL)
                            put("endPeriod", o.seen.endPeriod ?: JSONObject.NULL)
                            put("weeks", o.seen.weeks?.format() ?: JSONObject.NULL)
                            put("teacher", o.seen.teacher ?: JSONObject.NULL)
                            put("location", o.seen.location ?: JSONObject.NULL)
                        },
                    )
                },
            )
        }
        root.put("overrides", overrides)

        val plans = JSONArray()
        snapshot.plans.forEach { p ->
            plans.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("source", p.source)
                    put("sourceName", p.sourceName ?: JSONObject.NULL)
                    put("title", p.title)
                    put("note", p.note ?: JSONObject.NULL)
                    put("date", p.date.toString())
                    put("start", p.start?.toString() ?: JSONObject.NULL)
                    put("end", p.end?.toString() ?: JSONObject.NULL)
                    put("done", p.done)
                    put("edited", p.edited)
                    // 同一天的待办靠它排先后，导出再导入顺序不能变
                    put("createdAt", p.createdAt.toEpochMilli())
                    put("updatedAt", p.updatedAt.toEpochMilli())
                },
            )
        }
        root.put("plans", plans)

        snapshot.semester?.let { sem ->
            root.put(
                "semester",
                JSONObject().apply {
                    put("id", sem.id)
                    put("name", sem.name)
                    put("startEpochDay", sem.startEpochDay)
                    put("totalWeeks", sem.totalWeeks)
                },
            )
        }

        root.toString(2)
    }

    /**
     * 全量替换。先把整份文件解析完，再在一个事务里清库、写入、合并旧版的外部活动
     * （[ScheduleRepository.mergeExternalEvents]，v0.2.3 之前导出的文件里还是一次活动一门课）。
     * 解析不出来、写库撞上约束，都在这里抛异常，本地课表原封不动。
     */
    suspend fun import(json: String): Unit = withContext(Dispatchers.Default) {
        val root = JSONObject(json)
        if (root.get("version") != VERSION) throw JSONException("不支持的课表备份版本")
        val courses = root.records("courses")
        val sessions = root.records("sessions")
        val overrides = root.records("overrides", "sessionId")

        val parsedCourses = (0 until courses.length()).map { i ->
            val o = courses.getJSONObject(i)
            Course(
                id = o.getString("id"),
                sourceId = o.field<String>("sourceId"),
                sourceCourseId = o.optStringOrNull("sourceCourseId"),
                officialName = o.field<String>("officialName"),
                displayName = o.optStringOrNull("displayName"),
                colorIndex = if (o.has("colorIndex")) o.field<Int>("colorIndex") else 0,
                note = o.optStringOrNull("note"),
                hidden = if (o.has("hidden")) o.field<Boolean>("hidden") else false,
                createdAt = Instant.now(),
                updatedAt = Instant.now(),
            )
        }
        val parsedSessions = (0 until sessions.length()).map { i ->
            val o = sessions.getJSONObject(i)
            CourseSession(
                id = o.getString("id"),
                courseId = o.field<String>("courseId"),
                sourceSessionId = o.optStringOrNull("sourceSessionId"),
                dayOfWeek = DayOfWeek.of(o.field<Int>("dayOfWeek")),
                startPeriod = o.field<Int>("startPeriod"),
                endPeriod = o.field<Int>("endPeriod"),
                weeks = o.weeks("weeks"),
                teacher = o.optStringOrNull("teacher"),
                location = o.optStringOrNull("location"),
            )
        }
        val sessionsById = parsedSessions.associateBy { it.id }
        val parsedOverrides = (0 until overrides.length()).map { i ->
            val o = overrides.getJSONObject(i)
            val override = SessionOverride(
                sessionId = o.getString("sessionId"),
                dayOfWeek = o.optDayOrNull("dayOfWeek"),
                startPeriod = o.optIntOrNull("startPeriod"),
                endPeriod = o.optIntOrNull("endPeriod"),
                weeks = o.optWeeksOrNull("weeks"),
                teacher = o.optStringOrNull("teacher"),
                location = o.optStringOrNull("location"),
            )
            val seen = if (o.has("seen")) o.getJSONObject("seen") else null
            if (seen != null) {
                OverrideConflicts.requireSeen(
                    override.copy(
                        seen = OverrideSeen(
                            dayOfWeek = seen.optDayOrNull("dayOfWeek"),
                            startPeriod = seen.optIntOrNull("startPeriod"),
                            endPeriod = seen.optIntOrNull("endPeriod"),
                            weeks = seen.optWeeksOrNull("weeks"),
                            teacher = seen.optStringOrNull("teacher"),
                            location = seen.optStringOrNull("location"),
                        ),
                    ),
                )
            } else {
                // v0.2.4 之前导出的文件没有这一段：按文件里教务的值记下，导进来不带冲突
                OverrideConflicts.stamp(null, override, sessionsById.getValue(override.sessionId))
            }
        }
        val sources = parsedCourses.associate { it.id to it.sourceId }
        val overridesById = parsedOverrides.associateBy { it.sessionId }
        for (session in parsedSessions) {
            val source = sources[session.courseId] ?: continue // 缺少课程由数据库外键拒绝
            val local = overridesById[session.id]
            if (!canImportPeriods(source, session.startPeriod, session.endPeriod) ||
                (local != null && !canImportPeriods(
                    source, local.startPeriod ?: session.startPeriod, local.endPeriod ?: session.endPeriod,
                ))
            ) throw JSONException("备份中的上课节次与当前作息不符")
        }
        // 导出时没有学期就不写这一项，导入时也就不动本地的
        val parsedSemester = if (root.has("semester")) {
            val sem = root.getJSONObject("semester")
            ImportedSemester(
                name = sem.field<String>("name"),
                startDate = LocalDate.ofEpochDay(sem.integer("startEpochDay")),
                totalWeeks = sem.field<Int>("totalWeeks"),
            ).also {
                if (!Semester.supports(it.startDate, it.totalWeeks)) throw JSONException("学期日期或总周数超出范围")
            }
        } else null
        // v0.3.0 之前导出的文件没有计划：这一项不写就不动本地的（同上面的学期）
        val parsedPlans = if (root.has("plans")) {
            val plans = root.records("plans")
            (0 until plans.length()).map { i ->
                val o = plans.getJSONObject(i)
                val draft = PlanDraft(
                    title = o.field<String>("title"),
                    note = o.optStringOrNull("note"),
                    date = LocalDate.parse(o.field<String>("date")),
                    start = o.optStringOrNull("start")?.let { LocalTime.parse(it) },
                    end = o.optStringOrNull("end")?.let { LocalTime.parse(it) },
                )
                PlanItem(
                    id = o.getString("id"),
                    source = o.field<String>("source"),
                    sourceName = o.optStringOrNull("sourceName"),
                    title = draft.title,
                    note = draft.note,
                    date = draft.date,
                    start = draft.start,
                    end = draft.end,
                    done = o.field<Boolean>("done"),
                    edited = o.field<Boolean>("edited"),
                    createdAt = Instant.ofEpochMilli(o.integer("createdAt")),
                    updatedAt = Instant.ofEpochMilli(o.integer("updatedAt")),
                )
            }
        } else null

        db.withTransaction {
            db.courses().deleteByIds(db.courses().getAll().map { it.id })
            db.courses().upsert(parsedCourses.map { it.toEntity() })
            db.sessions().upsert(parsedSessions.map { it.toEntity() })
            parsedOverrides.forEach { db.overrides().upsert(it.toEntity()) }
            // 学期 ID 和来源还是本地那个，只换名字、开学日期和总周数
            parsedSemester?.let { sem ->
                db.semesters().activeNow()?.toModel()?.let { current ->
                    db.semesters().setActive(
                        current.copy(name = sem.name, startDate = sem.startDate, totalWeeks = sem.totalWeeks).toEntity(),
                    )
                }
            }
            parsedPlans?.let { plans ->
                db.plans().deleteAll()
                db.plans().upsert(plans.map { it.toEntity() })
            }
            repo.mergeExternalEvents()
        }
    }

    private data class ImportedSemester(val name: String, val startDate: LocalDate, val totalWeeks: Int)

    // 旧版编辑器允许手动课排到第 20 节。保留原始节次，不为它猜测上课时间。
    private fun canImportPeriods(source: String, start: Int, end: Int): Boolean =
        repo.supportsPeriods(source, start, end) ||
            (source == Course.SOURCE_MANUAL && start in 1..20 && end in start..20)

    private fun JSONObject.records(key: String, idKey: String = "id"): JSONArray {
        val records = getJSONArray(key)
        val ids = HashSet<String>()
        for (index in 0 until records.length()) {
            val id = records.getJSONObject(index).field<String>(idKey)
            if (id.isBlank() || !ids.add(id)) throw JSONException("$key 中的标识为空或重复")
        }
        return records
    }

    // JSONObject 的 getString、getInt 等会自动转换类型，导入时只接受导出格式。
    private inline fun <reified T> JSONObject.field(key: String): T =
        get(key) as? T ?: throw JSONException("$key 类型错误")

    private fun JSONObject.integer(key: String): Long = when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw JSONException("$key 必须是整数")
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else field<String>(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key)) null else field<Int>(key)

    /** 周次。空集合导出成空串，读回来仍是空集合：只有没这个键、或者是 null 才算没有。 */
    private fun JSONObject.optWeeksOrNull(key: String): WeekSet? = if (isNull(key)) null else weeks(key)

    private fun JSONObject.weeks(key: String): WeekSet {
        val text = field<String>(key)
        val weeks = WeekSet.parse(text)
        if (weeks.format() != text) throw JSONException("备份中的周次格式无效")
        return weeks
    }

    private fun JSONObject.optDayOrNull(key: String): DayOfWeek? = optIntOrNull(key)?.let { DayOfWeek.of(it) }

    private companion object {
        const val VERSION = 1
    }
}
