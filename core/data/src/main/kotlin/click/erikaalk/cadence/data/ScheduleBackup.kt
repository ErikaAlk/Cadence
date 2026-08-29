package click.erikaalk.cadence.data

import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant

/**
 * 本地导出 / 导入。**不含任何认证信息**——只有课表本身和用户自己的设置。
 * 导入是全量替换，所以调用方必须先跟用户确认。
 */
class ScheduleBackup(private val db: CadenceDatabase) {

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
                },
            )
        }
        root.put("overrides", overrides)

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

    /** 全量替换。解析不出来就抛异常，调用方要保住现有数据、不要清库。 */
    suspend fun import(json: String) {
        val root = JSONObject(json)
        val courses = root.optJSONArray("courses") ?: JSONArray()
        val sessions = root.optJSONArray("sessions") ?: JSONArray()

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

        // 解析全部成功之后再动数据库
        val existing = db.courses().getAll().map { it.id }
        db.courses().deleteByIds(existing)
        db.courses().upsert(parsedCourses.map { it.toEntity() })
        db.sessions().upsert(parsedSessions.map { it.toEntity() })

        val overrides = root.optJSONArray("overrides") ?: JSONArray()
        for (i in 0 until overrides.length()) {
            val o = overrides.getJSONObject(i)
            db.overrides().upsert(
                SessionOverride(
                    sessionId = o.getString("sessionId"),
                    dayOfWeek = if (o.isNull("dayOfWeek")) null else DayOfWeek.of(o.getInt("dayOfWeek")),
                    startPeriod = if (o.isNull("startPeriod")) null else o.getInt("startPeriod"),
                    endPeriod = if (o.isNull("endPeriod")) null else o.getInt("endPeriod"),
                    weeks = o.optStringOrNull("weeks")?.let { WeekSet.parse(it) },
                    teacher = o.optStringOrNull("teacher"),
                    location = o.optStringOrNull("location"),
                ).toEntity(),
            )
        }

        root.optJSONObject("semester")?.let { sem ->
            val current = db.semesters().activeNow()
            db.semesters().setActive(
                (
                    current?.copy(
                        name = sem.optString("name", current.name),
                        startEpochDay = sem.optLong("startEpochDay", current.startEpochDay),
                        totalWeeks = sem.optInt("totalWeeks", current.totalWeeks),
                    ) ?: return@let
                    ),
            )
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private companion object {
        const val VERSION = 1
    }
}
