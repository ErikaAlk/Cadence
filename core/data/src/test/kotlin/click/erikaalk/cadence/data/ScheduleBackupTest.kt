package click.erikaalk.cadence.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.ScheduleRepository.Companion.externalCourseId
import click.erikaalk.cadence.data.ScheduleRepository.Companion.externalSessionId
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.domain.OverrideField
import click.erikaalk.cadence.domain.PLAN_ORDER
import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 从文件导入：要么整份生效（连同旧版外部活动的合并），要么本地课表原封不动；本地覆盖记下的教务值跟着文件走。
 * 真的 SQLite，外键和级联删除照跑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScheduleBackupTest {

    private lateinit var db: CadenceDatabase
    private lateinit var repo: ScheduleRepository
    private lateinit var backup: ScheduleBackup

    private suspend fun ScheduleBackup.export(): String =
        java.io.StringWriter().also { exportTo(it) }.toString()

    private suspend fun ScheduleBackup.import(json: String) = prepareImport(json.reader()).use { restore(it) }

    private val app = "top.shijian.app"
    private val week7 = externalSessionId(app, "task-1")
    private val week8 = externalSessionId(app, "task-2")

    @BeforeTest
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        val periods = PeriodSchedule("p", "作息", (1..12).map { PeriodDefinition(it, LocalTime.of(7 + it, 0), LocalTime.of(7 + it, 45)) })
        repo = ScheduleRepository(db, periods, emptyMap())
        backup = ScheduleBackup(db, repo, ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir)
    }

    @AfterTest
    fun tearDown() = db.close()

    /** 本地已有一门教务课、一节课、这节课的本地覆盖和当前学期。 */
    private suspend fun seedLocal() {
        db.courses().insert(listOf(Course(
            id = "c1",
            sourceId = "school",
            sourceCourseId = "k1",
            officialName = "数据结构",
            displayName = "数构",
            colorIndex = 2,
            createdAt = Instant.ofEpochMilli(1_000),
            updatedAt = Instant.ofEpochMilli(1_000),
        ).toEntity()))
        db.sessions().insert(listOf(
            CourseSession("s1", "c1", "r1", DayOfWeek.MONDAY, 3, 4, WeekSet.range(1, 16), "张老师", "天山堂A503").toEntity(),
        ))
        repo.setOverride(SessionOverride("s1", location = "A101"))
        repo.setActiveSemester(Semester("sem", "local", null, "2026 秋", LocalDate.of(2026, 9, 7), 19, active = true))
    }

    /** 导入 [json] 抛出 [T]，之后本地课程、上课安排、本地覆盖、学期都和导入前一样。 */
    private suspend inline fun <reified T : Throwable> assertRejectedAndUntouched(json: String) {
        if (db.courses().byId("c1") == null) seedLocal()
        val courses = db.courses().getAll()
        val sessions = db.sessions().getAll()
        val overrides = db.overrides().getAll()
        val semester = db.semesters().activeNow()

        assertFailsWith<T> { backup.import(json) }

        assertEquals(courses, db.courses().getAll(), "本地课程变了")
        assertEquals(sessions, db.sessions().getAll(), "上课安排变了")
        assertEquals(overrides, db.overrides().getAll(), "本地覆盖变了")
        assertEquals(semester, db.semesters().activeNow(), "学期变了")
    }

    /** 一份能解析的文件：一门手动课程、一节课，[overrides]、[semester]、[sessionCourseId] 由各条测试换成坏的。 */
    private fun file(
        overrides: String = "[]",
        semester: String = """{ "id": "x", "name": "别的学期", "startEpochDay": 20000, "totalWeeks": 16 }""",
        sessionCourseId: String = "c2",
    ) = """
        {
          "version": 1,
          "courses": [
            { "id": "c2", "sourceId": "manual", "sourceCourseId": null, "officialName": "线性代数",
              "displayName": null, "colorIndex": 4, "note": null, "hidden": false }
          ],
          "sessions": [
            { "id": "s2", "courseId": "$sessionCourseId", "sourceSessionId": null, "dayOfWeek": 2,
              "startPeriod": 1, "endPeriod": 2, "weeks": "1-16", "teacher": null, "location": null }
          ],
          "overrides": $overrides,
          "semester": $semester
        }
    """.trimIndent()

    @Test
    fun `本机保留的冲突旧活动在写备份前报告且不改变课程`() = runTest {
        val item = Course(week7, Course.SOURCE_MANUAL, "other.app:task-1", "晚自习").toEntity()
        db.courses().insert(listOf(item))
        val session = CourseSession(week7, week7, null, DayOfWeek.THURSDAY, 9, 11, WeekSet.of(7)).toEntity()
        db.sessions().insert(listOf(session))
        val writer = java.io.StringWriter()
        val conflict = assertFailsWith<ScheduleRepository.EventSourceConflict> { backup.exportTo(writer) }
        assertEquals("晚自习", conflict.title)
        assertEquals("", writer.toString())
        assertEquals(listOf(item), db.courses().getAll())
        assertEquals(listOf(session), db.sessions().getAll())
    }

    @Test
    fun `导出兼容的单次旧活动时不修改本地课程`() = runTest {
        val item = Course(week7, Course.SOURCE_MANUAL, "$app:task-1", "晚自习").toEntity()
        db.courses().insert(listOf(item))
        db.sessions().insert(listOf(CourseSession(week7, week7, null, DayOfWeek.THURSDAY, 9, 11, WeekSet.of(7)).toEntity()))
        val exported = backup.export()
        assertEquals(listOf(item), db.courses().getAll())
        backup.import(exported)
        assertEquals(externalCourseId(app, "晚自习"), db.sessions().byId(week7)?.courseId)
    }

    @Test
    fun `旧活动编号与来源应用不一致时拒绝恢复`() = runTest {
        val json = JSONObject(file())
        json.getJSONArray("courses").getJSONObject(0).put("id", week7).put("sourceCourseId", "other.app:task-1")
        json.getJSONArray("sessions").getJSONObject(0).put("id", week7).put("courseId", week7)
        assertRejectedAndUntouched<IllegalArgumentException>(json.toString())
    }

    @Test
    fun `旧活动与教务课程的目标编号冲突时保留原有课表`() = runTest {
        val json = JSONObject(file())
        val courses = json.getJSONArray("courses")
        val original = courses.getJSONObject(0).put("id", week7)
        courses.put(JSONObject(original.toString())
            .put("id", externalCourseId(app, "线性代数")).put("sourceId", "school"))
        json.getJSONArray("sessions").getJSONObject(0).put("id", week7).put("courseId", week7)
        assertRejectedAndUntouched<IllegalArgumentException>(json.toString())
    }

    @Test
    fun `恢复不同开学周后需要重新核对日期`() = runTest {
        seedLocal()
        val settings = SettingsStore(ApplicationProvider.getApplicationContext())
        val original = checkNotNull(repo.activeSemester()).firstMonday
        settings.confirmSemester(original.plusDays(2))
        assertEquals(true, settings.current().semesterConfirmed(original))
        backup.import(file())
        assertEquals(false, settings.current().semesterConfirmed(checkNotNull(repo.activeSemester()).firstMonday))
    }

    @Test
    fun `恢复的学期能翻到排课和本地覆盖的最后一周`() = runTest {
        val schedule = JSONObject(file())
        schedule.getJSONArray("sessions").getJSONObject(0).put("weeks", "1,19")
        backup.import(schedule.toString())
        assertEquals(19, repo.activeSemester()?.totalWeeks)
        schedule.getJSONArray("overrides").put(JSONObject().put("sessionId", "s2").put("weeks", "23"))
        backup.import(schedule.toString())
        assertEquals(23, repo.activeSemester()?.totalWeeks)
        assertEquals(20000L, repo.activeSemester()?.startDate?.toEpochDay())
        schedule.getJSONObject("semester").put("totalWeeks", 26)
        backup.import(schedule.toString())
        assertEquals(26, repo.activeSemester()?.totalWeeks)
    }

    @Test
    fun `旧备份未写学期时按排课扩展并保留已有开学日期`() = runTest {
        val schedule = JSONObject(file())
        schedule.remove("semester")
        schedule.getJSONArray("sessions").getJSONObject(0).put("weeks", "19")
        backup.import(schedule.toString())
        assertEquals(19, repo.activeSemester()?.totalWeeks)
        repo.setActiveSemester(checkNotNull(repo.activeSemester()).copy(startDate = monday, totalWeeks = 17))
        backup.import(schedule.toString())
        assertEquals(monday, repo.activeSemester()?.startDate)
        assertEquals(19, repo.activeSemester()?.totalWeeks)
    }

    @Test
    fun `首次启动前导入也会恢复学期且默认初始化不能覆盖`() = runTest {
        backup.import(file())
        assertEquals(20000L, db.semesters().activeNow()?.startEpochDay)
        assertEquals(false, repo.saveSemester(null, "当前学期", monday, 16))
        assertEquals("别的学期", repo.activeSemester()?.name)
    }

    private suspend fun pending() = OverrideConflicts.pending(repo.currentSchedule().sessions)

    private val monday = LocalDate.of(2026, 11, 9)

    private fun allPlans() = PlanRepository(db).observeAll()

    @Test
    fun `文件跨页导出后按依赖顺序恢复并保留单次安排的备注`() = runTest {
        seedLocal()
        val course = db.courses().byId("c1")!!
        val session = db.sessions().byId("s1")!!
        val local = db.overrides().bySession("s1")!!
        val range = 2..140
        db.courses().insert(range.map { course.copy(id = "c$it") })
        db.sessions().insert(range.map { session.copy(id = "s$it", courseId = "c$it", note = "备注$it") })
        range.forEach { db.overrides().upsert(local.copy(sessionId = "s$it")) }
        PlanRepository(db).add(PlanDraft("计划", null, monday))
        val plan = db.plans().getAll().single()
        db.plans().upsert(range.map { plan.copy(id = "p$it", title = "计划$it") })
        val dir = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val path = java.io.File.createTempFile("schedule-", ".json", dir)
        try {
            path.bufferedWriter().use { backup.exportTo(it) }
            path.bufferedReader().use { reader ->
                backup.prepareImport(reader).use { prepared ->
                    db.courses().deleteAll()
                    db.plans().deleteAll()
                    backup.restore(prepared)
                }
            }
        } finally {
            path.delete()
        }
        assertEquals(140, db.courses().getAll().size)
        assertEquals(140, db.sessions().getAll().size)
        assertEquals(140, db.overrides().getAll().size)
        assertEquals(140, db.plans().getAll().size)
        assertEquals("备注140", db.sessions().byId("s140")?.note)
        assertEquals("计划140", db.plans().byId("p140")?.title)
    }

    @Test
    fun `并行准备的文件互不覆盖且顶层字段可以任意排序`() = runTest {
        val root = JSONObject(file(overrides = """[{"sessionId":"s2","location":"新教室"}]"""))
        val reordered = """
            {"overrides":${root.getJSONArray("overrides")},"sessions":${root.getJSONArray("sessions")},
             "扩展":{"extra":[1,2,3]},"courses":${root.getJSONArray("courses")},"version":1}
        """.trimIndent()
        backup.prepareImport(reordered.reader()).use { first ->
            backup.prepareImport(file().reader()).use { second ->
                backup.restore(second)
                assertEquals(null, db.overrides().bySession("s2"))
                backup.restore(first)
                assertEquals("新教室", db.overrides().bySession("s2")?.location)
            }
        }
    }

    @Test
    fun `课程和覆盖的重复字段及标量中的嵌套对象不能替换课表`() = runTest {
        for (invalid in listOf(
            file().replace(""""id": "c2"""", """"id":"c3","id":"c2""""),
            file(overrides = """[{"sessionId":"s2","seen":{"teacher":"甲","teacher":"乙"}}]"""),
            file(overrides = """[{"sessionId":"s2","seen":{"teacher":{"name":"甲"}}}]"""),
            file().replace(""""officialName": "线性代数"""", """"officialName":["线性代数"]"""),
        )) {
            assertRejectedAndUntouched<JSONException>(invalid)
        }
    }

    @Test
    fun `课表文件中的来源或正式课名为空时保留原课表`() = runTest {
        for (blank in listOf("", "　 ")) {
            assertRejectedAndUntouched<JSONException>(file().replace("manual", blank))
            assertRejectedAndUntouched<JSONException>(file().replace("线性代数", blank))
        }
    }

    @Test
    fun `单条异常长文本在准备阶段被拒绝`() = runTest {
        val prefix = """{"courses":[{"id":"c2","officialName":" """
        val data = prefix + "x".repeat(16 * 1024 * 1024) + """"}],"sessions":[],"overrides":[],"version":1}"""
        assertFailsWith<JSONException> { backup.prepareImport(data.reader()).use {} }
    }

    @Test
    fun `超长扩展字段名不能累计占用内存`() = runTest {
        val data = file().replaceFirst("{", "{\"" + "x".repeat(257) + "\":true,")
        assertFailsWith<JSONException> { backup.prepareImport(data.reader()).use {} }
    }

    @Test
    fun `保留长备注并跳过扩展字段的嵌套列表`() = runTest {
        val note = "一二三四".repeat(32 * 1024)
        val extra = "[1,2,3],".repeat(20_000) + "[]"
        val data = file().replace(""""note": null""", """"note":"$note","extra":[$extra]""")
        backup.import(data)
        assertEquals(note, db.courses().byId("c2")?.note)
    }

    @Test
    fun `主动清空的教师和教室导入后仍然为空`() = runTest {
        seedLocal()
        repo.setOverride(SessionOverride("s1", teacher = "", location = ""))
        backup.import(backup.export())
        val restored = repo.currentSchedule().sessions.single()
        assertEquals("", restored.teacher)
        assertEquals("", restored.location)
        assertEquals("张老师", restored.override?.seen?.teacher)
    }

    @Test
    fun `准备备份前已经取消的线程不会写入数据`() = runTest {
        seedLocal()
        val reader = file().reader()
        val cancelled = java.util.concurrent.FutureTask {
            Thread.currentThread().interrupt()
            assertFailsWith<java.io.InterruptedIOException> { backup.prepareImport(reader).use {} }
        }
        Thread(cancelled).start()
        cancelled.get()
        assertEquals("数据结构", db.courses().byId("c1")?.officialName)
    }

    @Test
    fun `重复字段或尾部损坏不会替换本地课表且清理暂存数据`() = runTest {
        seedLocal()
        val dir = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val before = dir.listFiles()!!.toSet()
        for (invalid in listOf(file() + "{}", file().dropLast(1), file().dropLast(1) + ""","version":1}""")) {
            assertFailsWith<Exception> { backup.import(invalid) }
            assertEquals(before, dir.listFiles()!!.toSet())
            assertEquals("数据结构", db.courses().byId("c1")?.officialName)
        }
    }

    @Test
    fun `同次恢复复用课程来源且下次恢复重新核对作息`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val lookups = java.util.concurrent.atomic.AtomicInteger()
        val database = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java)
            .setQueryCallback({ sql, _ ->
                if (sql.startsWith("SELECT sourceId FROM course", ignoreCase = true)) lookups.incrementAndGet()
            }, java.util.concurrent.Executor { it.run() })
            .build()
        try {
            val periods = PeriodSchedule("p", "作息", listOf(PeriodDefinition(1, LocalTime.NOON, LocalTime.of(12, 45))))
            val importer = ScheduleBackup(database, ScheduleRepository(database, periods, emptyMap()), context.cacheDir)
            val root = JSONObject(file())
            val rows = root.getJSONArray("sessions")
            rows.put(JSONObject(rows.getJSONObject(0).toString()).put("id", "s3").put("dayOfWeek", 4))
            importer.import(root.toString())
            assertEquals(0, lookups.get())
            root.getJSONArray("courses").getJSONObject(0).put("sourceId", "school")
            assertFailsWith<org.json.JSONException> { importer.import(root.toString()) }
            assertEquals("manual", database.courses().sourceIdOf("c2"))
            assertEquals(1, lookups.get())
        } finally {
            database.close()
        }
    }

    @Test
    fun `旧版手动课程保留超出当前作息的节次并能再次导入`() = runTest {
        val root = JSONObject(file())
        root.getJSONArray("sessions").getJSONObject(0).put("startPeriod", 13).put("endPeriod", 20)
        backup.import(root.toString())
        backup.import(backup.export())
        val restored = repo.currentSchedule().sessions.single()
        assertEquals(13, restored.startPeriod)
        assertEquals(20, restored.endPeriod)
    }

    @Test
    fun `超出作息的节次不能覆盖原课表`() = runTest {
        val root = JSONObject(file())
        root.getJSONArray("sessions").getJSONObject(0).put("startPeriod", 999).put("endPeriod", 999)
        assertRejectedAndUntouched<JSONException>(root.toString())
        assertRejectedAndUntouched<JSONException>(file(overrides = """[{"sessionId":"s2","startPeriod":4,"endPeriod":3}]"""))
    }

    @Test
    fun `超出周次和时间戳范围的学期不能替换课表`() = runTest {
        for ((key, value) in listOf("totalWeeks" to 0, "totalWeeks" to Int.MAX_VALUE, "startEpochDay" to LocalDate.MAX.toEpochDay())) {
            val root = JSONObject(file())
            root.getJSONObject("semester").put(key, value)
            assertRejectedAndUntouched<JSONException>(root.toString())
        }
    }

    @Test
    fun `损坏的周次不能让课程从课表中消失`() = runTest {
        for (weeks in listOf("bad", "1-16,无效", "1-2147483647")) {
            val root = JSONObject(file())
            root.getJSONArray("sessions").getJSONObject(0).put("weeks", weeks)
            assertRejectedAndUntouched<JSONException>(root.toString())
        }
    }

    @Test
    fun `无关文件或结构错误不能覆盖本地课表`() = runTest {
        assertRejectedAndUntouched<JSONException>("{}")
        for (key in listOf("version", "courses", "sessions", "overrides", "plans", "semester")) {
            assertRejectedAndUntouched<JSONException>(JSONObject(file()).put(key, false).toString())
        }
        assertRejectedAndUntouched<JSONException>(JSONObject(file()).put("version", 2).toString())
        assertRejectedAndUntouched<JSONException>(file(overrides = """[{"sessionId":"s2","seen":[]}]"""))
        val badCourse = JSONObject(file())
        badCourse.getJSONArray("courses").getJSONObject(0).put("hidden", "false")
        assertRejectedAndUntouched<JSONException>(badCourse.toString())
    }

    @Test
    fun `同一份备份中重复的标识不能覆盖另一条记录`() = runTest {
        seedLocal()
        PlanRepository(db).add(PlanDraft("本地的", null, monday))
        val json = backup.export()
        for (key in listOf("courses", "sessions", "overrides", "plans")) {
            val root = JSONObject(json)
            root.getJSONArray(key).apply { put(getJSONObject(0)) }
            assertRejectedAndUntouched<JSONException>(root.toString())
        }
    }

    @Test
    fun `情侣课表读取到上限时检查后面是否还有内容`() {
        val content = "课".repeat(4 * 1024 * 1024)
        assertEquals(content, content.reader().use { it.readPartnerText() })
        assertFailsWith<java.io.IOException> { (content + "表").reader().use { it.readPartnerText() } }
    }

    @Test
    fun `目录响应返回时任务已经取消则禁止发送课表`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val couple = CoupleRepository(context, SettingsStore(context), AuthStore(context))
        val restored = CompletableDeferred<Unit>()
        launch {
            cancel()
            assertFailsWith<CancellationException> { couple.uploadInterruption(0L, restored) }
        }.join()
    }

    @Test
    fun `网盘验证仅接受成功响应且区分账号错误`() {
        for (status in listOf(200, 207)) assertEquals(null, CoupleRepository.connectionFailure(status))
        for (status in listOf(401, 403)) assertEquals("账号或应用密码不对", CoupleRepository.connectionFailure(status))
        for (status in listOf(301, 302, 304, 307, 308, 429, 503)) {
            assertEquals("坚果云返回 $status", CoupleRepository.connectionFailure(status))
        }
    }

    @Test
    fun `网盘目录创建仅接受成功和目录已存在`() {
        for (status in listOf(200, 201, 204, 405)) {
            assertEquals(null, CoupleRepository.folderFailure(status))
        }
        for (status in listOf(301, 401, 403, 409, 429, 500, 507)) {
            assertEquals("无法准备课表目录，坚果云返回 $status", CoupleRepository.folderFailure(status))
        }
    }

    @Test
    fun `网盘槽位无效时保留原账号和槽位`() = runTest {
        val settings = SettingsStore(ApplicationProvider.getApplicationContext())
        settings.setCoupleAccount("原账号", 2, "原课表")
        val original = settings.current().couple
        for (slot in listOf(0, 3)) {
            assertFailsWith<IllegalArgumentException> {
                settings.setCoupleAccount("新账号", slot, "新课表")
            }
            assertEquals(original, settings.current().couple)
        }
    }

    @Test
    fun `情侣课表可以保存界面允许的全部周次偏移`() = runTest {
        val settings = SettingsStore(ApplicationProvider.getApplicationContext())
        for (offset in listOf(11, -11, 20, -20, 21, -21, 0)) {
            settings.setCoupleWeekOffset(offset)
            assertEquals(offset.coerceIn(-20, 20), settings.current().couple.weekOffset)
        }
    }

    @Test
    fun `断开网盘后迟到的验证不能恢复旧连接`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("原账号", 2, "课表")
        val expected = couple.connectionRevision
        couple.disconnect()
        val disconnected = couple.connectionRevision
        assertEquals("网盘连接已更改，本次验证已取消",
            couple.saveConnection(expected, "原账号", java.util.UUID.randomUUID().toString(), 1, "课表"))
        assertEquals(disconnected, couple.connectionRevision)
        assertEquals(false, settings.current().couple.connected)
    }

    @Test
    fun `确认断开后离开页面也会清除网盘连接设置`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val disconnect = launch(start = CoroutineStart.UNDISPATCHED) { couple.disconnect() }
        disconnect.cancel()
        disconnect.join()
        assertEquals(false, settings.current().couple.connected)
    }

    @Test
    fun `手动和自动上传依次读取教务课表且排队时断开连接不会继续读取`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            couple.push(repo.restoreSignal(repo.restoreRevision)) {
                started.complete(Unit)
                release.await()
                repo.currentSchedule()
            }
        }
        started.await()
        var reads = 0
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            couple.push(repo.restoreSignal(repo.restoreRevision)) { reads++; repo.currentSchedule() }
        }
        couple.disconnect()
        val stopped = withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) {
                first.join()
                second.join()
                true
            }
        }
        release.complete(Unit)
        assertEquals(true, stopped)
        assertEquals("网盘连接已更改，本次上传已取消", first.await())
        assertEquals("网盘连接已更改，本次上传已取消", second.await())
        assertEquals(0, reads)
    }

    @Test
    fun `读取课表后恢复备份时手动上传在读取凭据前取消`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val result = couple.push(repo.restoreSignal(repo.restoreRevision)) {
            val schedule = repo.currentSchedule()
            repo.markRestored()
            schedule
        }
        assertEquals("课表已恢复，本次上传已取消", result)
    }

    @Test
    fun `前台教务完成前断开网盘时旧任务取消传输`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val openedAt = repo.restoreRevision
        val connection = couple.connectionRevision
        val partner = couple.partnerRevision
        couple.disconnect()
        val upload = couple.push(repo.restoreSignal(openedAt), connection) { repo.currentSchedule() }
        assertEquals("网盘连接已更改，本次上传已取消", upload)
        assertEquals(null, couple.pull(partner, automatic = true))
    }

    @Test
    fun `等待教务同步期间断开网盘后取消原上传`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val result = couple.push(repo.restoreSignal(repo.restoreRevision)) {
            couple.disconnect()
            repo.currentSchedule()
        }
        assertEquals("网盘连接已更改，本次上传已取消", result)
    }

    @Test
    fun `等待教务期间导入对方课表后跳过首次连接和自动拉取`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        settings.setCoupleAccount("本机验收", 1, "课表")
        val connection = couple.connectionRevision
        val partner = couple.partnerRevision
        val text = couple.exportForPartner(repo.currentSchedule())
        assertEquals(null, couple.importFromText(text))
        assertEquals(true, settings.current().couple.autoPull)
        assertEquals(connection, couple.connectionRevision)
        assertEquals(null, couple.pull(partner, automatic = true))
        assertEquals("绑定或课表已更改，本次更新已取消", couple.pull(partner))
    }

    @Test
    fun `慢文件不能覆盖后导入的课表或恢复已解除的绑定`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        val first = couple.exportForPartner(repo.currentSchedule())
        val newer = JSONObject(first).put("profileName", "新课表").toString()
        assertNotNull(couple.importFromFile {
            check(couple.importFromText(newer) == null)
            first
        })
        assertEquals("新课表", couple.partner.value?.name)
        assertNotNull(couple.importFromFile {
            couple.forgetPartner()
            first
        })
        assertEquals(null, couple.partner.value)
        assertEquals(0L, settings.current().couple.updatedAt)
        val reopened = CoupleRepository(context, settings, AuthStore(context))
        reopened.restore()
        assertEquals(null, reopened.partner.value)
    }

    @Test
    fun `情侣课表缓存无法写入时保留原有状态`() = runTest {
        seedLocal()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val couple = CoupleRepository(context, settings, AuthStore(context))
        val text = couple.exportForPartner(repo.currentSchedule())
        val path = context.filesDir.resolve("partner-timetable.mikcb")
        check(path.mkdir())
        try {
            assertNotNull(couple.importFromText(text))
            assertEquals(null, couple.partner.value)
            assertEquals(0L, settings.current().couple.updatedAt)
        } finally {
            check(path.delete())
        }
        assertEquals(null, couple.importFromText(text))
        val saved = assertNotNull(couple.partner.value)
        val updatedAt = settings.current().couple.updatedAt
        assertNotNull(couple.importFromText("""{"app":"mikcb","schemaVersion":1,"settings":{}}"""))
        assertEquals(saved, couple.partner.value)
        assertEquals(updatedAt, settings.current().couple.updatedAt)
        val reopened = CoupleRepository(context, settings, AuthStore(context))
        reopened.restore()
        assertEquals(assertNotNull(couple.partner.value), reopened.partner.value)
    }

    @Test
    fun `计划导出再导入，内容、时间、完成状态和本人改过的标记都还在`() = runTest {
        val plans = PlanRepository(db)
        val app = "io.github.nanomuse.app"
        plans.applyFromApp(
            app,
            "nanoMuse",
            listOf(
                PlanWrite.Put("study", PlanDraft("复习高数", "第三章", monday, LocalTime.of(19, 0), LocalTime.of(20, 30))),
                PlanWrite.Put("todo", PlanDraft("交报告", null, monday)),
            ),
        )
        val originals = allPlans().first().associateBy { it.id }
        plans.edit(originals.getValue(PlanRepository.externalId(app, "study")), PlanDraft("我改的", "第三章", monday, LocalTime.of(19, 0), LocalTime.of(20, 30)))
        plans.setDone(originals.getValue(PlanRepository.externalId(app, "todo")), true)
        plans.add(PlanDraft("本人加的", null, monday.plusDays(1)))
        val exported = backup.export()

        db.plans().deleteAll()
        backup.import(exported)

        val after = allPlans().first().sortedBy { it.title }
        assertEquals(listOf("交报告", "我改的", "本人加的"), after.map { it.title })
        assertEquals(listOf(true, false, false), after.map { it.done })
        assertEquals(listOf(false, true, false), after.map { it.edited })
        assertEquals("nanoMuse", after[1].sourceName)
        assertEquals(LocalTime.of(20, 30), after[1].end)
        assertEquals(PlanRepository.externalId(app, "study"), after[1].id)
        assertEquals(null, after[0].start)
    }

    @Test
    fun `同一天的待办导出再导入，先后顺序不变`() = runTest {
        val plans = PlanRepository(db)
        val titles = (1..8).map { "待办$it" }
        // ID 故意和写入顺序相反：顺序丢了的话，创建时间一样时靠 ID 排出来的是倒的
        plans.applyFromApp("io.github.nanomuse.app", "nanoMuse", titles.mapIndexed { i, title -> PlanWrite.Put("t${9 - i}", PlanDraft(title, null, monday)) })
        val exported = backup.export()

        db.plans().deleteAll()
        backup.import(exported)

        assertEquals(titles, allPlans().first().sortedWith(PLAN_ORDER).map { it.title })
    }

    @Test
    fun `导入是整份替换，文件里的计划顶掉本地的`() = runTest {
        seedLocal()
        PlanRepository(db).add(PlanDraft("本地的", null, monday))
        val json = JSONObject(file()).put(
            "plans",
            JSONArray().put(
                JSONObject().put("id", "x").put("source", "user").put("title", "文件里的").put("date", "2026-11-10")
                    .put("done", false).put("edited", false).put("createdAt", 1_000).put("updatedAt", 1_000),
            ),
        ).toString()

        backup.import(json)

        assertEquals(listOf("文件里的"), allPlans().first().map { it.title })
    }

    @Test
    fun `旧版文件没有计划这一项，导入不动本地的计划`() = runTest {
        seedLocal()
        PlanRepository(db).add(PlanDraft("本地的", null, monday))

        backup.import(file())

        assertEquals(listOf("本地的"), allPlans().first().map { it.title })
    }

    @Test
    fun `旧计划只剩一个分钟时能备份恢复并重新设置时间`() = runTest {
        val plans = PlanRepository(db)
        val draft = PlanDraft("早读", "第二章", monday)
        val id = plans.add(draft)
        val row = checkNotNull(db.plans().byId(id)).copy(startMinute = 570, endMinute = 570)
        db.plans().upsert(listOf(row))
        val exported = backup.export()
        db.plans().deleteAll()
        backup.import(exported)

        assertEquals(row, db.plans().byId(id))
        val stored = allPlans().first().single()
        assertEquals(draft, stored.draft)
        assertEquals(false, stored.isTimed)
        assertEquals(LocalTime.of(9, 30), stored.unconfirmedTime)
        plans.setDone(stored, true)
        assertEquals(570, db.plans().byId(id)?.startMinute)
        val fixed = draft.copy(start = LocalTime.of(9, 30), end = LocalTime.of(10, 0))
        plans.edit(stored, fixed)
        assertEquals(fixed, allPlans().first().single().draft)
        assertEquals(null, allPlans().first().single().unconfirmedTime)
    }

    @Test
    fun `直接恢复旧版同分钟备份并按原格式再次导出`() = runTest {
        val item = JSONObject().put("id", "p").put("source", "user").put("title", "早读").put("date", "2026-09-10")
            .put("start", "09:30").put("end", "09:30")
            .put("done", false).put("edited", false).put("createdAt", 0).put("updatedAt", 0)
        val json = JSONObject(file()).put("plans", JSONArray().put(item)).toString()
        backup.import(json)
        assertEquals(LocalTime.of(9, 30), allPlans().first().single().unconfirmedTime)
        val saved = JSONObject(backup.export()).getJSONArray("plans").getJSONObject(0)
        assertEquals("09:30", saved.getString("start"))
        assertEquals("09:30", saved.getString("end"))
    }

    @Test
    fun `起止相等但包含秒数仍拒绝导入`() = runTest {
        val item = JSONObject().put("id", "p").put("source", "user").put("title", "早读").put("date", "2026-09-10")
            .put("start", "09:30:01").put("end", "09:30:01")
            .put("done", false).put("edited", false).put("createdAt", 0).put("updatedAt", 0)
        assertRejectedAndUntouched<IllegalArgumentException>(JSONObject(file()).put("plans", JSONArray().put(item)).toString())
    }

    @Test
    fun `计划起止在同一分钟内时拒绝导入并保留原课表与计划`() = runTest {
        PlanRepository(db).add(PlanDraft("原计划", null, monday))
        val local = allPlans().first()
        val item = JSONObject().put("id", "p").put("source", "user").put("title", "早读").put("date", "2026-09-10")
            .put("start", "09:30:01").put("end", "09:30:59").put("done", false).put("edited", false)
            .put("createdAt", 0).put("updatedAt", 0)
        val json = JSONObject(file()).put("plans", JSONArray().put(item)).toString()
        assertRejectedAndUntouched<IllegalArgumentException>(json)
        assertEquals(local, allPlans().first())
    }

    @Test
    fun `计划里有坏数据，导入失败，本地课表和计划原封不动`() = runTest {
        PlanRepository(db).add(PlanDraft("本地的", null, monday))
        val json = JSONObject(file()).put(
            "plans",
            JSONArray().put(
                // 结束早于开始：规矩不过
                JSONObject().put("id", "x").put("source", "user").put("title", "坏的").put("date", "2026-11-10")
                    .put("start", "20:00").put("end", "19:00").put("done", false).put("edited", false)
                    .put("createdAt", 1_000).put("updatedAt", 1_000),
            ),
        ).toString()

        assertRejectedAndUntouched<IllegalArgumentException>(json)

        assertEquals(listOf("本地的"), allPlans().first().map { it.title })
    }

    @Test
    fun `本地覆盖里有坏数据，导入失败，本地课表原封不动`() = runTest {
        assertRejectedAndUntouched<DateTimeException>(file(overrides = """
            [{ "sessionId": "s2", "dayOfWeek": 9, "startPeriod": null, "endPeriod": null,
               "weeks": null, "teacher": null, "location": "A102" }]
        """))
    }

    @Test
    fun `本地覆盖缺了上课安排 ID，导入失败，本地课表原封不动`() = runTest {
        assertRejectedAndUntouched<JSONException>(file(overrides = """[{ "location": "A102" }]"""))
    }

    @Test
    fun `旧版文件里的本地覆盖对不上任何一节课，补不了教务的值，导入失败，本地课表原封不动`() = runTest {
        assertRejectedAndUntouched<NoSuchElementException>(file(overrides = """[{ "sessionId": "missing", "location": "A102" }]"""))
    }

    @Test
    fun `本地覆盖改了星期却没带当时教务的值，导入失败，不让坏数据进库`() = runTest {
        // 放进库里的话，课表页一推冲突就报错，整张课表打不开
        assertRejectedAndUntouched<IllegalStateException>(file(overrides = """
            [{ "sessionId": "s2", "dayOfWeek": 3, "seen": { "location": null } }]
        """))
    }

    @Test
    fun `学期里有坏数据，导入失败，本地课表原封不动`() = runTest {
        assertRejectedAndUntouched<JSONException>(file(
            semester = """{ "id": "x", "name": "别的学期", "startEpochDay": 20000, "totalWeeks": "很多" }""",
        ))
    }

    @Test
    fun `解析都过了、写库时撞上外键，导入失败，本地课表原封不动`() = runTest {
        // 上课安排指向文件里没有的课，解析挑不出来，要靠事务回滚
        assertRejectedAndUntouched<SQLiteConstraintException>(file(sessionCourseId = "missing"))
    }

    @Test
    fun `单端覆盖与当时的排课倒置时拒绝导入`() = runTest {
        val local = """[{"sessionId":"s2","endPeriod":2,"seen":{"startPeriod":4,"endPeriod":5}}]"""
        assertRejectedAndUntouched<JSONException>(file(overrides = local))
    }

    @Test
    fun `单端节次覆盖与调课冲突时备份仍可往返`() = runTest {
        val local = """[{"sessionId":"s2","startPeriod":4,"seen":{"startPeriod":3,"endPeriod":5}}]"""
        backup.import(file(overrides = local))
        val before = pending().single()
        assertEquals("第 4-5 节", before.mine)
        assertEquals("第 1-2 节", before.remote)
        backup.import(backup.export())
        assertEquals(before, pending().single())
        assertEquals(null, checkNotNull(db.overrides().bySession("s2")).endPeriod)
    }

    @Test
    fun `没拿主意的冲突导出再导入还在`() = runTest {
        seedLocal()
        // 教务把教室从 A503 改成了 B202，用户覆盖的 A101 还没拿主意
        db.sessions().update(db.sessions().byId("s1")!!.copy(location = "天山堂B202"))
        val before = pending()
        assertEquals(1, before.size)

        backup.import(backup.export())

        assertEquals(before, pending())
    }

    @Test
    fun `周次是空集合的也能原样导出再导入，不当成没有`() = runTest {
        db.courses().insert(listOf(Course("c1", "school", "k1", "数据结构").toEntity()))
        db.sessions().insert(listOf(CourseSession("s1", "c1", "r1", DayOfWeek.MONDAY, 3, 4, WeekSet.EMPTY, "张老师", "天山堂B202").toEntity()))
        val override = SessionOverride("s1", weeks = WeekSet.EMPTY, location = "A101", seen = OverrideSeen(weeks = WeekSet.EMPTY, location = "天山堂A503"))
        db.overrides().upsert(override.toEntity())

        backup.import(backup.export())

        assertEquals(override, db.overrides().bySession("s1")!!.toModel())
        assertEquals(OverrideField.LOCATION, pending().single().field)
    }

    @Test
    fun `旧版文件导入后，别的应用加的活动已经并成一门课`() = runTest {
        seedLocal()
        // v0.2.3 之前导出的文件：一次活动一门课，课程 ID 和上课安排 ID 相同；本地覆盖还没有记下的教务值
        val json = """
            {
              "version": 1,
              "courses": [
                { "id": "c1", "sourceId": "school", "sourceCourseId": "k1", "officialName": "数据结构",
                  "displayName": null, "colorIndex": 2, "note": null, "hidden": false },
                { "id": "$week7", "sourceId": "manual", "sourceCourseId": "$app:task-1", "officialName": "晚自习",
                  "displayName": null, "colorIndex": 3, "note": "带教材", "hidden": false },
                { "id": "$week8", "sourceId": "manual", "sourceCourseId": "$app:task-2", "officialName": "晚自习",
                  "displayName": "自习", "colorIndex": 7, "note": null, "hidden": true }
              ],
              "sessions": [
                { "id": "s1", "courseId": "c1", "sourceSessionId": "r1", "dayOfWeek": 1,
                  "startPeriod": 3, "endPeriod": 4, "weeks": "1-16", "teacher": "张老师", "location": "天山堂B202" },
                { "id": "$week7", "courseId": "$week7", "sourceSessionId": null, "dayOfWeek": 4,
                  "startPeriod": 9, "endPeriod": 11, "weeks": "7", "teacher": null, "location": null },
                { "id": "$week8", "courseId": "$week8", "sourceSessionId": null, "dayOfWeek": 4,
                  "startPeriod": 9, "endPeriod": 11, "weeks": "8", "teacher": null, "location": null }
              ],
              "overrides": [
                { "sessionId": "s1", "dayOfWeek": null, "startPeriod": null, "endPeriod": null,
                  "weeks": null, "teacher": null, "location": "A101" },
                { "sessionId": "$week8", "dayOfWeek": null, "startPeriod": null, "endPeriod": null,
                  "weeks": null, "teacher": null, "location": "A101" }
              ],
              "semester": { "id": "old", "name": "2025 秋", "startEpochDay": ${LocalDate.of(2025, 9, 1).toEpochDay()}, "totalWeeks": 18 }
            }
        """.trimIndent()

        backup.import(json)

        val group = externalCourseId(app, "晚自习")
        assertEquals(listOf("c1", group), db.courses().getAll().map { it.id }.sorted())
        assertEquals(listOf(week7, week8), db.sessions().byCourse(group).map { it.id }.sorted())
        assertEquals("A101", db.overrides().bySession(week8)?.location)
        // 旧文件没有记下的教务值：按文件里教务的值补上，导进来不带冲突
        assertEquals(OverrideSeen(location = "天山堂B202"), db.overrides().bySession("s1")!!.toModel().seen)
        assertEquals(emptyList(), pending())
        // 学期改成文件里的，ID 还是本地那个
        with(db.semesters().activeNow()!!.toModel()) {
            assertEquals("sem", id)
            assertEquals("2025 秋", name)
            assertEquals(LocalDate.of(2025, 9, 1), startDate)
            assertEquals(18, totalWeeks)
        }
    }
}
