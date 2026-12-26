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
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.Closeable
import java.io.File
import java.io.InterruptedIOException
import java.io.Reader
import java.io.Writer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONException

/** 文件备份只包含课程、覆盖、计划和学期，不包含凭据。调用方负责关闭传入的流。 */
class ScheduleBackup(
    private val db: CadenceDatabase,
    private val repo: ScheduleRepository,
    private val cacheDir: File,
) {
    /** 在同一事务内按主键翻页，使各表来自同一时刻。目标应为本机文件。 */
    suspend fun exportTo(writer: Writer) {
        val out = JsonWriter(writer)
        db.withTransaction {
            out.beginObject().name("version").value(VERSION)
            out.records("courses", db.courses()::backupPage, { it.id }) { row ->
                name("sourceId").value(row.sourceId)
                name("sourceCourseId").value(row.sourceCourseId)
                name("officialName").value(row.officialName)
                name("displayName").value(row.displayName)
                name("colorIndex").value(row.colorIndex)
                name("note").value(row.note)
                name("hidden").value(row.hidden)
            }
            out.records("sessions", db.sessions()::backupPage, { it.id }) { row ->
                name("courseId").value(row.courseId)
                name("sourceSessionId").value(row.sourceSessionId)
                name("dayOfWeek").value(row.dayOfWeek)
                name("startPeriod").value(row.startPeriod)
                name("endPeriod").value(row.endPeriod)
                name("weeks").value(WeekSet(row.weeksBits).format())
                name("teacher").value(row.teacher)
                name("location").value(row.location)
                name("note").value(row.note)
            }
            out.records("overrides", db.overrides()::backupPage, { it.sessionId }, "sessionId") { row ->
                name("dayOfWeek").value(row.dayOfWeek)
                name("startPeriod").value(row.startPeriod)
                name("endPeriod").value(row.endPeriod)
                name("weeks").value(row.weeksBits?.let { WeekSet(it).format() })
                name("teacher").value(row.teacher)
                name("location").value(row.location)
                name("seen").beginObject()
                name("dayOfWeek").value(row.seenDayOfWeek)
                name("startPeriod").value(row.seenStartPeriod)
                name("endPeriod").value(row.seenEndPeriod)
                name("weeks").value(row.seenWeeksBits?.let { WeekSet(it).format() })
                name("teacher").value(row.seenTeacher)
                name("location").value(row.seenLocation)
                endObject()
            }
            out.records("plans", db.plans()::backupPage, { it.id }) { row ->
                val plan = row.toModel()
                name("source").value(plan.source)
                name("sourceName").value(plan.sourceName)
                name("title").value(plan.title)
                name("note").value(plan.note)
                name("date").value(plan.date.toString())
                name("start").value(plan.start?.toString())
                name("end").value(plan.end?.toString())
                name("done").value(plan.done)
                name("edited").value(plan.edited)
                name("createdAt").value(row.createdAt)
                name("updatedAt").value(row.updatedAt)
            }
            db.semesters().activeNow()?.let { semester ->
                out.name("semester").beginObject()
                out.name("id").value(semester.id)
                out.name("name").value(semester.name)
                out.name("startEpochDay").value(semester.startEpochDay)
                out.name("totalWeeks").value(semester.totalWeeks)
                out.endObject()
            }
            out.endObject()
            out.flush()
        }
    }

    private suspend fun <T> JsonWriter.records(
        key: String,
        fetch: suspend (String, Int) -> List<T>,
        id: (T) -> String,
        idKey: String = "id",
        write: JsonWriter.(T) -> Unit,
    ) {
        name(key).beginArray()
        var after = ""
        do {
            val page = fetch(after, PAGE_SIZE)
            for (row in page) {
                currentCoroutineContext().ensureActive()
                after = id(row)
                beginObject().name(idKey).value(after)
                write(row)
                endObject()
            }
        } while (page.size == PAGE_SIZE)
        endArray()
    }

    /** 每个数组各自暂存，允许任意字段顺序。并发导入不共享文件。 */
    class PreparedImport internal constructor() : Closeable {
        internal val sections = mutableMapOf<String, FileChannel>()
        internal var semester: JsonObject? = null

        override fun close() {
            sections.values.forEach { it.close() }
        }
    }

    /** 不持有数据库事务等待外部文件。取消或读取失败时自动清理已写入的片段。 */
    fun prepareImport(reader: Reader, cacheDir: File = this.cacheDir): PreparedImport {
        val prepared = PreparedImport()
        var completed = false
        try {
            reader.strictJson().let { input ->
                if (input.peek() != JsonToken.BEGIN_OBJECT) throw JSONException("课表备份格式错误")
                input.beginObject()
                val found = mutableSetOf<String>()
                while (input.hasNext()) {
                    checkInterrupted()
                    val key = input.nextName()
                    if (key !in FIELDS) {
                        input.skipValue()
                        continue
                    }
                    if (!found.add(key)) throw JSONException("课表备份字段重复")
                    when (key) {
                        "version" -> if (input.peek() != JsonToken.NUMBER || input.nextString() != VERSION.toString()) {
                            throw JSONException("不支持的课表备份版本")
                        }
                        "semester" -> prepared.semester = input.record()
                        else -> {
                            if (input.peek() != JsonToken.BEGIN_ARRAY) throw JSONException("备份中的列表格式错误")
                            input.beginArray()
                            // Android 打开后就解除目录项，进程终止时由系统释放，不遗留课表内容。
                            val channel = FileChannel.open(
                                cacheDir.resolve("cadence-$key-${UUID.randomUUID()}").toPath(),
                                StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,
                                StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE,
                            )
                            prepared.sections[key] = channel
                            val out = JsonWriter(Channels.newWriter(channel, Charsets.UTF_8.newEncoder(), -1).buffered())
                            out.beginArray()
                            while (input.hasNext()) {
                                checkInterrupted()
                                out.jsonValue(input.record().toString())
                            }
                            out.endArray().flush()
                            channel.position(0)
                            input.endArray()
                        }
                    }
                }
                input.endObject()
                if (input.peek() != JsonToken.END_DOCUMENT || !found.containsAll(REQUIRED)) {
                    throw JSONException("课表备份不完整")
                }
            }
            checkInterrupted()
            completed = true
            return prepared
        } finally {
            if (!completed) prepared.close()
        }
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("已取消读取课表")
    }

    /** 按外键依赖顺序逐条检查和写入，任何错误均使整个事务撤销。 */
    suspend fun restore(prepared: PreparedImport) {
        db.withTransaction {
            db.courses().deleteAll()
            prepared.each("courses") { row ->
                val id = row.id()
                if (db.courses().byId(id) != null) duplicate()
                val now = Instant.now()
                val course = Course(
                    id = id,
                    sourceId = row.text("sourceId"),
                    sourceCourseId = row.optionalText("sourceCourseId"),
                    officialName = row.text("officialName"),
                    displayName = row.optionalText("displayName"),
                    colorIndex = if (row.has("colorIndex")) row.int("colorIndex") else 0,
                    note = row.optionalText("note"),
                    hidden = if (row.has("hidden")) row.boolean("hidden") else false,
                    createdAt = now,
                    updatedAt = now,
                )
                db.courses().upsert(listOf(course.toEntity()))
            }
            prepared.each("sessions") { row ->
                val id = row.id()
                if (db.sessions().byId(id) != null) duplicate()
                val session = CourseSession(
                    id = id,
                    courseId = row.text("courseId"),
                    sourceSessionId = row.optionalText("sourceSessionId"),
                    dayOfWeek = DayOfWeek.of(row.int("dayOfWeek")),
                    startPeriod = row.int("startPeriod"),
                    endPeriod = row.int("endPeriod"),
                    weeks = row.weeks("weeks"),
                    teacher = row.optionalText("teacher"),
                    location = row.optionalText("location"),
                    note = row.optionalText("note"),
                )
                checkPeriods(session, null)
                db.sessions().upsert(listOf(session.toEntity()))
            }
            prepared.each("overrides") { row ->
                val id = row.id("sessionId")
                if (db.overrides().bySession(id) != null) duplicate()
                val session = db.sessions().byId(id)?.toModel() ?: throw NoSuchElementException("找不到覆盖对应的课程安排")
                val local = row.overrideFor(session)
                checkPeriods(session, local)
                db.overrides().upsert(local.toEntity())
            }
            prepared.semester?.let { sem ->
                val name = sem.text("name")
                val start = LocalDate.ofEpochDay(sem.long("startEpochDay"))
                val weeks = sem.int("totalWeeks")
                if (!Semester.supports(start, weeks)) throw JSONException("学期日期或总周数超出范围")
                db.semesters().activeNow()?.let { current ->
                    db.semesters().setActive(current.copy(name = name, startEpochDay = start.toEpochDay(), totalWeeks = weeks))
                }
            }
            // v0.3.0 之前没有计划，保留本地已有计划。明确的空列表仍会清空计划。
            if ("plans" in prepared.sections) {
                db.plans().deleteAll()
                prepared.each("plans") { row ->
                    val id = row.id()
                    if (db.plans().byId(id) != null) duplicate()
                    db.plans().upsert(listOf(row.plan(id).toEntity()))
                }
            }
            repo.mergeExternalEvents()
        }
    }

    private suspend fun PreparedImport.each(key: String, consume: suspend (JsonObject) -> Unit) {
        Channels.newReader(sections.getValue(key), Charsets.UTF_8.newDecoder(), -1).buffered().use { reader ->
            val input = reader.strictJson()
            input.beginArray()
            while (input.hasNext()) {
                currentCoroutineContext().ensureActive()
                consume(input.record())
            }
            input.endArray()
            if (input.peek() != JsonToken.END_DOCUMENT) throw JSONException("备份暂存文件损坏")
        }
    }

    private fun JsonObject.overrideFor(session: CourseSession): SessionOverride {
        val local = SessionOverride(
            sessionId = session.id,
            dayOfWeek = optionalInt("dayOfWeek")?.let(DayOfWeek::of),
            startPeriod = optionalInt("startPeriod"),
            endPeriod = optionalInt("endPeriod"),
            weeks = optionalWeeks(),
            teacher = optionalText("teacher"),
            location = optionalText("location"),
        )
        if (!has("seen")) return OverrideConflicts.stamp(null, local, session)
        val seen = get("seen") as? JsonObject ?: throw JSONException("课程覆盖格式错误")
        return OverrideConflicts.requireSeen(local.copy(seen = OverrideSeen(
            dayOfWeek = seen.optionalInt("dayOfWeek")?.let(DayOfWeek::of),
            startPeriod = seen.optionalInt("startPeriod"),
            endPeriod = seen.optionalInt("endPeriod"),
            weeks = seen.optionalWeeks(),
            teacher = seen.optionalText("teacher"),
            location = seen.optionalText("location"),
        )))
    }

    private fun JsonObject.plan(id: String): PlanItem {
        val draft = PlanDraft(
            title = text("title"),
            note = optionalText("note"),
            date = LocalDate.parse(text("date")),
            start = optionalText("start")?.let(LocalTime::parse),
            end = optionalText("end")?.let(LocalTime::parse),
        )
        return PlanItem(
            id = id,
            source = text("source"),
            sourceName = optionalText("sourceName"),
            title = draft.title,
            note = draft.note,
            date = draft.date,
            start = draft.start,
            end = draft.end,
            done = boolean("done"),
            edited = boolean("edited"),
            createdAt = Instant.ofEpochMilli(long("createdAt")),
            updatedAt = Instant.ofEpochMilli(long("updatedAt")),
        )
    }

    private suspend fun checkPeriods(session: CourseSession, local: SessionOverride?) {
        val source = db.courses().byId(session.courseId)?.sourceId ?: return // 外键约束检查缺失课程
        val start = local?.startPeriod ?: session.startPeriod
        val end = local?.endPeriod ?: session.endPeriod
        // 旧版编辑器允许手动课排到第 20 节。
        if (source == Course.SOURCE_MANUAL && start in 1..20 && end in start..20) return
        if (!repo.supportsPeriods(source, start, end)) throw JSONException("备份中的上课节次与当前作息不符")
    }

    private fun Reader.strictJson() = JsonReader(this).apply { strictness = Strictness.STRICT }

    private fun JsonReader.record(): JsonObject {
        if (peek() != JsonToken.BEGIN_OBJECT) throw JSONException("备份记录格式错误")
        return JsonParser.parseReader(this).asJsonObject
    }

    private fun duplicate(): Nothing = throw JSONException("备份记录标识重复")
    private fun JsonObject.id(key: String = "id") = text(key).takeIf { it.isNotBlank() }
        ?: throw JSONException("备份记录标识为空")
    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.asString
        ?: throw JSONException("$key 必须是文本")
    private fun JsonObject.boolean(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean
        ?: throw JSONException("$key 必须是布尔值")
    private fun JsonObject.long(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asString?.toLongOrNull()
        ?: throw JSONException("$key 必须是整数")
    private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asString?.toIntOrNull()
        ?: throw JSONException("$key 必须是整数")
    private fun JsonObject.absent(key: String) = !has(key) || get(key).isJsonNull
    private fun JsonObject.optionalText(key: String) = if (absent(key)) null else text(key).takeIf { it.isNotEmpty() }
    private fun JsonObject.optionalInt(key: String) = if (absent(key)) null else int(key)
    private fun JsonObject.optionalWeeks() = if (absent("weeks")) null else weeks("weeks")
    private fun JsonObject.weeks(key: String): WeekSet {
        val raw = text(key)
        val weeks = WeekSet.parse(raw)
        if (weeks.format() != raw) throw JSONException("备份中的周次格式无效")
        return weeks
    }

    private companion object {
        const val VERSION = 1
        const val PAGE_SIZE = 64
        val REQUIRED = setOf("version", "courses", "sessions", "overrides")
        val FIELDS = REQUIRED + setOf("plans", "semester")
    }
}
