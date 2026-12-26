package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 导出的 .ics 既要能进手机日历，也要能被轻屿课表的「.ics 日历导入」认出来。
 * 后者不满足时**不报错**，只说"未识别到可导入课程"，所以只能靠测试钉住。
 */
class IcsExportTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Instant = Instant.parse("2026-09-10T02:00:00Z")

    private val math = TestSchedule.course("math", "高等数学")

    @Test
    fun `夏令时结束前后按当地上课时间分别重复`() {
        val session = TestSchedule.session("winter", math, DayOfWeek.MONDAY, 1, 2, weeks = WeekSet.of(7, 8, 9, 10))
        val lines = unfold(IcsExport.build(TestSchedule.schedule(session), now, ZoneId.of("America/New_York")))
        assertEquals(listOf("DTSTART:20261019T123000Z", "DTSTART:20261102T133000Z"),
            lines.filter { it.startsWith("DTSTART:") })
        assertEquals(listOf("RRULE:FREQ=WEEKLY;INTERVAL=1;UNTIL=20261026T123000Z",
            "RRULE:FREQ=WEEKLY;INTERVAL=1;UNTIL=20261109T133000Z"),
            lines.filter { it.startsWith("RRULE:") })
    }

    @Test
    fun `当地跳过一整天时不在次日补出日历事件`() {
        val session = TestSchedule.session("fri", math, DayOfWeek.FRIDAY, 1, 2, weeks = WeekSet.of(1))
        val schedule = TestSchedule.schedule(session).copy(
            semester = TestSchedule.semester(1).copy(startDate = LocalDate.of(2011, 12, 26)),
        )
        assertEquals(0, eventCount(IcsExport.build(schedule, now, ZoneId.of("Pacific/Apia"))))
    }

    @Test
    fun `调快时钟导致节次结束早于开始时只保留其他有效周的事件`() {
        val session = TestSchedule.session("sun", math, DayOfWeek.SUNDAY, 1, 1, weeks = WeekSet.of(1, 2))
        val schedule = TestSchedule.schedule(session).copy(
            semester = TestSchedule.semester(2).copy(startDate = LocalDate.of(2026, 3, 2)),
            defaultPeriods = TestSchedule.periods.copy(periods = listOf(
                PeriodDefinition(1, LocalTime.of(2, 30), LocalTime.of(3, 15)),
            )),
        )
        val calendar = IcsExport.build(schedule, now, ZoneId.of("America/New_York"))
        assertEquals(1, eventCount(calendar))
        assertEquals("20260315T063000Z", field(calendar, "DTSTART"))
        assertEquals("20260315T071500Z", field(calendar, "DTEND"))
    }

    @Test
    fun `独立回车也应转为日历文本换行`() {
        val course = math.copy(note = "带教材\r带计算器")
        val ics = build(TestSchedule.session("s", course, DayOfWeek.MONDAY, 1, 2))
        assertTrue(field(ics, "DESCRIPTION").endsWith("备注：带教材\\n备注：带计算器"))
    }

    private fun build(vararg sessions: click.erikaalk.cadence.model.EffectiveSession) =
        IcsExport.build(TestSchedule.schedule(*sessions), now = now, zone = zone)

    private fun eventCount(ics: String) = ics.split("BEGIN:VEVENT").size - 1

    /** 折行还原成逻辑行，跟对方的 `_unfoldLines` 一个做法。 */
    private fun unfold(ics: String): List<String> {
        val out = mutableListOf<String>()
        for (line in ics.split("\r\n")) {
            if (line.startsWith(" ") && out.isNotEmpty()) out[out.lastIndex] += line.substring(1)
            else out += line
        }
        return out
    }

    private fun field(ics: String, key: String): String =
        unfold(ics).first { it.startsWith("$key:") }.removePrefix("$key:")

    // ── 轻屿课表那边的硬要求 ────────────────────────────────

    @Test
    fun `DESCRIPTION 第一行必须是节次，这是它认不出课程的根因`() {
        val ics = build(TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4))
        val first = field(ics, "DESCRIPTION").split("\\n").first()
        assertTrue(first, Regex("""第\s*(\d+)\s*-\s*(\d+)\s*节""").containsMatchIn(first))
        assertEquals("第 3-4 节", first)
    }

    @Test
    fun `DESCRIPTION 第二行地点、第三行教师，中间不许插别的`() {
        val ics = build(TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4))
        val lines = field(ics, "DESCRIPTION").split("\\n")
        assertEquals("天山堂 A110", lines[1])
        assertEquals("张三", lines[2])
    }

    @Test
    fun `日历缺少教师或地点时备注有独立标记并保持字段位置`() {
        val course = math.copy(note = "带教材")
        fun description(location: String?, teacher: String?) = field(
            build(TestSchedule.session("s", course, DayOfWeek.TUESDAY, 3, 4, location = location, teacher = teacher)),
            "DESCRIPTION",
        ).split("\\n")
        assertEquals(listOf("第 3-4 节", "地点：教学楼 A101", "", "备注：带教材"), description("教学楼 A101", null))
        assertEquals(listOf("第 3-4 节", "", "教师：杨老师", "备注：带教材"), description(null, "杨老师"))
        assertEquals(listOf("第 3-4 节", "", "", "备注：带教材"), description(null, null))
        assertEquals(listOf("第 3-4 节", "教学楼 A101", "杨老师", "备注：带教材"), description("教学楼 A101", "杨老师"))
    }

    @Test
    fun `连续周次压成一条带 RRULE 的事件，不是每周一条`() {
        val ics = build(
            TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4, weeks = WeekSet.range(1, 16)),
        )
        assertEquals(1, eventCount(ics))
        assertTrue(ics, ics.contains("RRULE:FREQ=WEEKLY;INTERVAL=1;UNTIL=20261222T023000Z"))
    }

    @Test
    fun `单周次用 INTERVAL 等于 2`() {
        val ics = build(
            TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4, weeks = WeekSet.of(1, 3, 5)),
        )
        assertEquals(1, eventCount(ics))
        assertTrue(ics, ics.contains("RRULE:FREQ=WEEKLY;INTERVAL=2;UNTIL=20261006T023000Z"))
    }

    @Test
    fun `压不成一段的周次拆成几条事件，不退回逐周展开`() {
        val ics = build(
            TestSchedule.session(
                "s1", math, DayOfWeek.TUESDAY, 3, 4,
                weeks = WeekSet.of(1, 2, 3, 5, 7, 9),
            ),
        )
        assertEquals(2, eventCount(ics))
    }

    @Test
    fun `调休补的课单独成条，放假那天不会被 RRULE 补回来`() {
        // 第 5 周周三放假，那周周六上周三的课：实际日期是 09-30、10-10、10-14，不是每周三
        val s = TestSchedule.session("s1", math, DayOfWeek.WEDNESDAY, 1, 2, weeks = WeekSet.of(4, 5, 6))
        val adjustments = listOf(
            DayAdjustment(TestSchedule.dateOf(5, DayOfWeek.WEDNESDAY), null, "国庆"),
            DayAdjustment(TestSchedule.dateOf(5, DayOfWeek.SATURDAY), TestSchedule.dateOf(5, DayOfWeek.WEDNESDAY), "调休"),
        )
        val ics = IcsExport.build(TestSchedule.schedule(s, adjustments = adjustments), now = now, zone = zone)
        assertEquals(3, eventCount(ics))
        assertFalse(ics, ics.contains("RRULE"))
        assertTrue(ics, ics.contains("DTSTART:20261010T003000Z"))
        assertFalse(ics, ics.contains("DTSTART:20261007"))
    }

    @Test
    fun `调休补的课和原位那节 UID 不撞`() {
        // 第 2 周周日补上第 2 周周二的课，周二本身照常上：两条事件、周次都是 2
        val s = TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 1, 2, weeks = WeekSet.of(2))
        val adjustments = listOf(
            DayAdjustment(TestSchedule.dateOf(2, DayOfWeek.SUNDAY), TestSchedule.dateOf(2, DayOfWeek.TUESDAY), "调休"),
        )
        val ics = IcsExport.build(TestSchedule.schedule(s, adjustments = adjustments), now = now, zone = zone)
        val uids = unfold(ics).filter { it.startsWith("UID:") }
        assertEquals(2, uids.size)
        assertEquals(uids.toSet().size, uids.size)
        assertTrue(uids.toString(), "UID:s1-w2@cadence.erikaalk.click" in uids)
    }

    @Test
    fun `只上一周的课不带 RRULE`() {
        val ics = build(
            TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4, weeks = WeekSet.of(9)),
        )
        assertEquals(1, eventCount(ics))
        assertFalse(ics, ics.contains("RRULE"))
    }

    // ── 通用的日历格式 ──────────────────────────────────────

    @Test
    fun `时间写成 UTC，10 点半的课在东八区导出成 0230Z`() {
        val ics = build(
            TestSchedule.session("s1", math, DayOfWeek.TUESDAY, 3, 4, weeks = WeekSet.of(1)),
        )
        assertTrue(ics, ics.contains("DTSTART:20260908T023000Z"))
        assertTrue(ics, ics.contains("DTEND:20260908T041000Z"))
    }

    @Test
    fun `换行是 CRLF，RFC 5545 只认这个`() {
        val ics = build(TestSchedule.session("s1", math, DayOfWeek.MONDAY, 1, 2))
        assertFalse("有裸 LF", Regex("(?<!\\r)\\n").containsMatchIn(ics))
    }

    @Test
    fun `长行按字节折到 75 以内，且不会把一个汉字劈成两半`() {
        val long = TestSchedule.course("long", "非常非常非常非常长的一门课程名称用来撑爆折行阈值试试看")
        val ics = build(
            TestSchedule.session(
                "s1", long, DayOfWeek.MONDAY, 1, 2,
                weeks = WeekSet.of(1),
                location = "一个同样很长的教学楼名称加上房间号 A-1234",
            ),
        )
        for (line in ics.split("\r\n")) {
            assertTrue("超长：$line", line.toByteArray(Charsets.UTF_8).size <= 75)
        }
        // 折回来必须还是原来那串字，字符没被劈坏
        assertEquals(long.officialName, field(ics, "SUMMARY"))
    }

    @Test
    fun `逗号和分号要转义，否则日历会把一行读成好几个字段`() {
        val tricky = TestSchedule.course("t", "算法,导论;上")
        val ics = build(TestSchedule.session("s1", tricky, DayOfWeek.MONDAY, 1, 2, weeks = WeekSet.of(1)))
        assertTrue(ics, ics.contains("SUMMARY:算法\\,导论\\;上"))
    }
}
