package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.WeekSet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 跟轻屿课表互通的格式。这里钉住的每一条都是对方代码里的**硬要求**，
 * 改坏了不会报错，只会让对方那边"什么都没拉到"。
 */
class MikcbFormatTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val exportedAt: Instant = Instant.parse("2026-09-10T02:00:00Z")

    private val math = TestSchedule.course("math", "高等数学")

    private fun encoded(vararg sessions: click.erikaalk.cadence.model.EffectiveSession): JsonObject =
        Json.parseToJsonElement(
            MikcbFormat.encode(
                TestSchedule.schedule(*sessions),
                profileName = "阿离",
                exportedAt = exportedAt,
                zone = zone,
            ),
        ).jsonObject

    // ── 导出 ────────────────────────────────────────────────

    @Test
    fun `导出的包能原样读回来，星期节次周次都不丢`() {
        val weeks = WeekSet.of(1, 3, 5, 9)
        val json = MikcbFormat.encode(
            TestSchedule.schedule(
                TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4, weeks = weeks),
            ),
            profileName = "阿离",
            exportedAt = exportedAt,
            zone = zone,
        )
        val back = MikcbFormat.decode(json, zone)

        assertEquals("阿离", back.name)
        assertEquals(TestSchedule.semesterStart, back.firstMonday)
        assertEquals(1, back.sessions.size)
        val s = back.sessions.first()
        assertEquals("高等数学", s.name)
        assertEquals(DayOfWeek.TUESDAY, s.dayOfWeek)
        assertEquals(LocalTime.of(10, 30), s.startTime)
        assertEquals(LocalTime.of(12, 10), s.endTime)
        assertEquals(weeks, s.weeks)
    }

    @Test
    fun `八个列表键必须都在，少一个对方从文件导入就整包拒收`() {
        val root = encoded(TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2))
        for (key in listOf(
            "courses", "tasks", "scheduleItems", "exams",
            "timeSchemes", "scheduleDateRules", "locationTimeGroups", "profiles",
        )) {
            assertTrue(key + " 缺了", root[key] is JsonArray)
        }
    }

    @Test
    fun `不能带 backupType full，那会被当成整包备份拒收`() {
        val root = encoded(TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2))
        assertNull(root["backupType"])
        assertEquals("mikcb", root["app"]?.jsonPrimitive?.content)
        assertEquals("1", root["schemaVersion"]?.jsonPrimitive?.content)
        assertEquals("transfer", root["packageType"]?.jsonPrimitive?.content)
    }

    @Test
    fun `开学日期写成毫秒时间戳，不是 ISO 字符串`() {
        val root = encoded(TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2))
        val millis = root["settings"]!!.jsonObject["semesterStartDate"]!!.jsonPrimitive.content.toLong()
        assertEquals(
            TestSchedule.semesterStart,
            Instant.ofEpochMilli(millis).atZone(zone).toLocalDate(),
        )
    }

    @Test
    fun `teacher 和 location 没有时给空串，给 null 会让对方整条课解析失败`() {
        val root = encoded(
            TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2, teacher = null, location = null),
        )
        val course = (root["courses"] as JsonArray).first().jsonObject
        assertEquals("", course["teacher"]?.jsonPrimitive?.content)
        assertEquals("", course["location"]?.jsonPrimitive?.content)
    }

    @Test
    fun `隐藏的课不导出`() {
        val hidden = TestSchedule.course("secret", "不想让人看见", hidden = true)
        val root = encoded(
            TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2),
            TestSchedule.session("s2", hidden, DayOfWeek.TUESDAY, 1, 2),
        )
        assertEquals(1, (root["courses"] as JsonArray).size)
    }

    @Test
    fun `节次表从第一节起连续铺满，对方按下标当节次号`() {
        val root = encoded(TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2))
        val sections = root["settings"]!!.jsonObject["sections"] as JsonArray
        assertEquals(TestSchedule.periods.maxPeriod, sections.size)
        assertEquals("08:30", sections.first().jsonObject["startTime"]?.jsonPrimitive?.content)
    }

    // ── 导入 ────────────────────────────────────────────────

    @Test
    fun `customWeeks 非空时压过 startWeek endWeek 和单双周`() {
        val back = MikcbFormat.decode(
            partnerJson(
                """"startWeek":1,"endWeek":16,"isOddWeek":true,"customWeeks":[2,4,6]""",
            ),
            zone,
        )
        assertEquals(WeekSet.of(2, 4, 6), back.sessions.single().weeks)
    }

    @Test
    fun `没有 customWeeks 时按起止周加单双周算`() {
        val back = MikcbFormat.decode(
            partnerJson(""""startWeek":1,"endWeek":8,"isOddWeek":true"""),
            zone,
        )
        assertEquals(WeekSet.of(1, 3, 5, 7), back.sessions.single().weeks)
    }

    @Test
    fun `停课周要扣掉，扣在最后一步`() {
        val back = MikcbFormat.decode(
            partnerJson(""""customWeeks":[1,2,3],"suspendedWeeks":[2]"""),
            zone,
        )
        assertEquals(WeekSet.of(1, 3), back.sessions.single().weeks)
    }

    @Test
    fun `一条课坏了只跳过这一条，不让整份课表崩掉`() {
        val json = """
            {"app":"mikcb","schemaVersion":1,"settings":{"semesterWeekCount":18},
             "courses":[
               {"id":"a","name":"好的","teacher":"","location":"","dayOfWeek":1,
                "startTime":"08:00","endTime":"09:40","customWeeks":[1]},
               {"id":"b","name":"缺时间的","teacher":"","location":"","dayOfWeek":1}
             ]}
        """.trimIndent()
        val back = MikcbFormat.decode(json, zone)
        assertEquals(1, back.sessions.size)
        assertEquals("好的", back.sessions.single().name)
    }

    @Test
    fun `不是轻屿课表的文件就报错，不要装作读到了空课表`() {
        val wrongApp = """{"app":"other","schemaVersion":1,"settings":{},"courses":[]}"""
        val wrongVersion = """{"app":"mikcb","schemaVersion":2,"settings":{},"courses":[]}"""
        val fullBackup =
            """{"app":"mikcb","schemaVersion":1,"backupType":"full","settings":{},"courses":[]}"""
        val fractionalVersion = """{"app":"mikcb","schemaVersion":1.9,"settings":{},"courses":[]}"""
        for (bad in listOf("不是 JSON", wrongApp, wrongVersion, fractionalVersion, fullBackup)) {
            val failure = runCatching { MikcbFormat.decode(bad, zone) }.exceptionOrNull()
            assertNotNull("应当报错：$bad", failure)
        }
    }

    @Test
    fun `缺少课表结构或全部课程损坏时不能当成空课表`() {
        for (body in listOf(
            """"settings":{}""",
            """"courses":[]""",
            """"settings":[],"courses":[]""",
            """"settings":{},"courses":{}""",
            """"settings":{},"courses":[{}]""",
            """"settings":{},"courses":[{"name":"晚课","dayOfWeek":2,"startTime":"23:59","endTime":"23:00"}]""",
        )) {
            val json = """{"app":"mikcb","schemaVersion":1,$body}"""
            assertTrue(body, runCatching { MikcbFormat.decode(json, zone) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun `对方没填开学日期时 firstMonday 为空，宁可不显示也不猜`() {
        val back = MikcbFormat.decode(
            """{"app":"mikcb","schemaVersion":1,"settings":{},"courses":[]}""",
            zone,
        )
        assertNull(back.firstMonday)
        assertEquals(MikcbFormat.DEFAULT_PARTNER_NAME, back.name)
    }

    /** 对方那份文件的最小形态，只留下这条测试关心的字段。 */
    private fun partnerJson(courseFields: String): String = """
        {"app":"mikcb","schemaVersion":1,
         "profileName":"小鹿",
         "settings":{"semesterWeekCount":20,"semesterStartDate":1788969600000},
         "courses":[{"id":"x","name":"线性代数","teacher":"李四","location":"逸夫楼 201",
                     "dayOfWeek":3,"startTime":"14:30","endTime":"16:10",$courseFields}]}
    """.trimIndent()
}
