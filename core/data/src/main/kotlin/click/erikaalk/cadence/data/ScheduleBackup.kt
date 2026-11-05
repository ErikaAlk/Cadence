package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import org.json.JSONArray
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

    suspend fun export(): String {
        val root = JSONObject()
        root.put("version", VERSION)

        val courses = JSONArray()
        db.courses().getAll().map { it.toModel() }.forEach { c ->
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
        db.sessions().getAll().map { it.toModel() }.forEach { s ->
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
        db.overrides().getAll().map { it.toModel() }.forEach { o ->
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
        db.plans().getAll().map { it.toModel() }.forEach { p ->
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

        db.semesters().activeNow()?.let { sem ->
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

        return root.toString(2)
    }

    /**
     * 全量替换。先把整份文件解析完，再在一个事务里清库、写入、合并旧版的外部活动
     * （[ScheduleRepository.mergeExternalEvents]，v0.2.3 之前导出的文件里还是一次活动一门课）。
     * 解析不出来、写库撞上约束，都在这里抛异常，本地课表原封不动。
     */
    suspend fun import(json: String) {
        val root = JSONObject(json)
        val courses = root.optJSONArray("courses") ?: JSONArray()
        val sessions = root.optJSONArray("sessions") ?: JSONArray()
        val overrides = root.optJSONArray("overrides") ?: JSONArray()

        val parsedCourses = (0 until courses.length()).map { i ->
            val o = courses.getJSONObject(i)
            Course(
                id = o.getString("id"),
                sourceId = o.getString("sourceId"),
                sourceCourseId = o.optStringOrNull("sourceCourseId"),
                officialName = o.getString("officialName"),
                displayName = o.optStringOrNull("displayName"),
                colorIndex = o.optInt("colorIndex", 0),
                note = o.optStringOrNull("note"),
                hidden = o.optBoolean("hidden", false),
                createdAt = Instant.now(),
                updatedAt = Instant.now(),
            )
        }
        val parsedSessions = (0 until sessions.length()).map { i ->
            val o = sessions.getJSONObject(i)
            CourseSession(
                id = o.getString("id"),
                courseId = o.getString("courseId"),
                sourceSessionId = o.optStringOrNull("sourceSessionId"),
                dayOfWeek = DayOfWeek.of(o.getInt("dayOfWeek")),
                startPeriod = o.getInt("startPeriod"),
                endPeriod = o.getInt("endPeriod"),
                weeks = WeekSet.parse(o.optString("weeks")),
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
            val seen = o.optJSONObject("seen")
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
        // 导出时没有学期就不写这一项，导入时也就不动本地的
        val parsedSemester = root.optJSONObject("semester")?.let { sem ->
            ImportedSemester(
                name = sem.getString("name"),
                startDate = LocalDate.ofEpochDay(sem.getLong("startEpochDay")),
                totalWeeks = sem.getInt("totalWeeks"),
            )
        }
        // v0.3.0 之前导出的文件没有计划：这一项不写就不动本地的（同上面的学期）
        val parsedPlans = root.optJSONArray("plans")?.let { plans ->
            (0 until plans.length()).map { i ->
                val o = plans.getJSONObject(i)
                val draft = PlanDraft(
                    title = o.getString("title"),
                    note = o.optStringOrNull("note"),
                    date = LocalDate.parse(o.getString("date")),
                    start = o.optStringOrNull("start")?.let { LocalTime.parse(it) },
                    end = o.optStringOrNull("end")?.let { LocalTime.parse(it) },
                )
                PlanItem(
                    id = o.getString("id"),
                    source = o.getString("source"),
                    sourceName = o.optStringOrNull("sourceName"),
                    title = draft.title,
                    note = draft.note,
                    date = draft.date,
                    start = draft.start,
                    end = draft.end,
                    done = o.getBoolean("done"),
                    edited = o.getBoolean("edited"),
                    createdAt = Instant.ofEpochMilli(o.getLong("createdAt")),
                    updatedAt = Instant.ofEpochMilli(o.getLong("updatedAt")),
                )
            }
        }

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

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key)) null else getInt(key)

    /** 周次。空集合导出成空串，读回来仍是空集合：只有没这个键、或者是 null 才算没有。 */
    private fun JSONObject.optWeeksOrNull(key: String): WeekSet? = if (isNull(key)) null else WeekSet.parse(getString(key))

    private fun JSONObject.optDayOrNull(key: String): DayOfWeek? = optIntOrNull(key)?.let { DayOfWeek.of(it) }

    private companion object {
        const val VERSION = 1
    }
}
