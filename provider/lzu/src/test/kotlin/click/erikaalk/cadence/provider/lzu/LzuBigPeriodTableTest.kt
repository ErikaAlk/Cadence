package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.NormalizedCourse
import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 照真实的「大节课表」写的（2026 秋，用户截图逐格抄的）。
 *
 * 这张表的四个特征以前都会把解析器带沟里：
 * 节次格里带时间、课名裹在 `<<>>;学分` 里、每格末尾有一行「讲课学时」、
 * 连排两小节写成两行而不是 rowspan。
 */
class LzuBigPeriodTableTest {

    private fun cell(name: String, room: String, teacher: String, weeks: String) =
        "$name<br>$room<br>$teacher<br>$weeks<br>讲课学时"

    private val html = buildString {
        append("<html><body><table>")
        append("<tr><td></td><th>周一</th><th>周二</th><th>周三</th><th>周四</th>")
        append("<th>周五</th><th>周六</th><th>周日</th></tr>")
        // 第 1 节和第 2 节是同一堂课，页面上原样重复两行
        for (period in 1..2) {
            val time = if (period == 1) "08:30<br>⋮<br>09:15" else "09:25<br>⋮<br>10:10"
            append("<tr><td>第" + period + "节<br>" + time + "</td>")
            append("<td></td>")
            append("<td>")
            append(cell("&lt;&lt;计算物理基础（含实验）I&gt;&gt;;3", "天山堂C301厅", "赵继泽", "4-19周全周"))
            append("</td>")
            append("<td>")
            append(
                cell(
                    "&lt;&lt;计算物理基础（含实验）I&gt;&gt;;3",
                    "天山堂A407",
                    "赵继泽,徐灿,关剑月,王云华",
                    "5-19周单周",
                ),
            )
            append("</td>")
            append("<td></td><td></td><td></td><td></td></tr>")
        }
        // 同一格里两门课（只有周次不同），而且跨第 3、4 两行——真实页面就是这样
        for (period in 3..4) {
            val time = if (period == 3) "10:30<br>⋮<br>11:15" else "11:25<br>⋮<br>12:10"
            append("<tr><td>第" + period + "节<br>" + time + "</td>")
            append("<td></td><td></td><td></td>")
            append("<td>")
            append(cell("&lt;&lt;形势与政策(1)&gt;&gt;;1", "天山堂C301厅", "张静敏", "第9周"))
            append("<br>")
            append(cell("&lt;&lt;形势与政策(1)&gt;&gt;;1", "天山堂C301厅", "张静敏", "第11周"))
            append("</td>")
            append("<td></td><td></td><td></td></tr>")
        }
        append("</table></body></html>")
    }

    private val parsed: List<NormalizedCourse> by lazy {
        val outcome = LzuScheduleParser.parse(html)
        assertTrue(outcome is LzuScheduleParser.Outcome.Parsed, "解析结果是 $outcome")
        outcome.courses
    }

    @Test
    fun `教室在教师之前且未填写时保留教师姓名`() {
        val result = LzuScheduleParser.parse(html.replace("天山堂C301厅", "null"))
        assertTrue(result is LzuScheduleParser.Outcome.Parsed)
        val course = result.courses.single { it.officialName.startsWith("计算物理") }
        val session = course.sessions.single { it.dayOfWeek == DayOfWeek.TUESDAY }
        assertEquals("赵继泽", session.teacher)
        assertEquals(null, session.location)
    }

    private fun course(name: String) =
        parsed.firstOrNull { it.officialName == name }.also { assertNotNull(it, "没有解析出「$name」，实际有：" + parsed.map { c -> c.officialName }) }!!

    /**
     * 真实页面是 `<table class="content_tab">` 套着 `<table id="timetable">`。
     * Jsoup 的 `select("tr")` / `select("th, td")` 都是递归的，外层表格于是也
     * "看得见"星期表头、还排在前面被优先选中；外层那几个单元格又把列索引整体顶偏，
     * 课全排错天、表头行被当成数据行读出「周四」「周五」这种课名。
     */
    @Test
    fun `外层布局表格不会顶偏列`() {
        val inner = html.substringAfter("<body>").substringBefore("</body>")
        val wrapped = "<html><body><table class=\"content_tab\"><tr><td>" +
            "<table><tr><td>2026 秋 学生课表</td></tr></table>" +
            "<table><tr><td>班级：2026物理学基地2班</td></tr></table>" +
            inner +
            "</td></tr></table></body></html>"
        val outcome = LzuScheduleParser.parse(wrapped)
        assertTrue(outcome is LzuScheduleParser.Outcome.Parsed, "解析结果是 $outcome")
        assertEquals(
            parsed.map { it.officialName to it.sessions },
            outcome.courses.map { it.officialName to it.sessions },
        )
    }

    @Test
    fun `课名脱掉尖括号和学分`() {
        assertEquals(
            listOf("计算物理基础（含实验）I", "形势与政策(1)"),
            parsed.map { it.officialName },
        )
    }

    /** 每格末尾那行「讲课学时」以前会变成一门课。 */
    @Test
    fun `学时那行不算课程`() {
        assertTrue(parsed.none { it.officialName.contains("学时") })
    }

    /** 节次格里的 08:30 以前会被当成节次号，一行读成「1-15 节」。 */
    @Test
    fun `连排两小节合成一条 1 到 2 节`() {
        val session = course("计算物理基础（含实验）I").sessions
            .first { it.dayOfWeek == DayOfWeek.TUESDAY }
        assertEquals(1, session.startPeriod)
        assertEquals(2, session.endPeriod)
    }

    /**
     * 节次格不带「节」字、只有编号和时间的时候（`1` + `08:30` + `09:15`），
     * 宽松兜底会把 08 / 30 / 09 / 15 也当成节次号，一行读成「1-15 节」。
     */
    @Test
    fun `节次格里的时间不算节次号`() {
        val loose = buildString {
            append("<html><body><table>")
            append("<tr><td></td><th>周一</th><th>周二</th><th>周三</th><th>周四</th>")
            append("<th>周五</th><th>周六</th><th>周日</th></tr>")
            append("<tr><td>1<br>08:30<br>⋮<br>09:15</td>")
            append("<td>")
            append(cell("&lt;&lt;线性代数 I&gt;&gt;;3", "天山堂A603", "李振华", "4-19周全周"))
            append("</td>")
            append("<td></td><td></td><td></td><td></td><td></td><td></td></tr>")
            append("</table></body></html>")
        }
        val outcome = LzuScheduleParser.parse(loose)
        assertTrue(outcome is LzuScheduleParser.Outcome.Parsed, "解析结果是 $outcome")
        val session = outcome.courses.single().sessions.single()
        assertEquals(1, session.startPeriod)
        assertEquals(1, session.endPeriod)
    }

    @Test
    fun `全周和单周分得开`() {
        val sessions = course("计算物理基础（含实验）I").sessions
        val tue = sessions.first { it.dayOfWeek == DayOfWeek.TUESDAY }
        val wed = sessions.first { it.dayOfWeek == DayOfWeek.WEDNESDAY }
        assertEquals((4..19).toList(), tue.weeks.toList())
        assertEquals(listOf(5, 7, 9, 11, 13, 15, 17, 19), wed.weeks.toList())
    }

    @Test
    fun `多个老师都留住`() {
        val wed = course("计算物理基础（含实验）I").sessions
            .first { it.dayOfWeek == DayOfWeek.WEDNESDAY }
        assertEquals("赵继泽,徐灿,关剑月,王云华", wed.teacher)
        assertEquals("天山堂A407", wed.location)
    }

    /**
     * 教务按"排课记录"逐条列：这门课在同一格里写了两段（第9周、第11周），
     * 还跨第 3、4 两行——原始数据是四条。同地点同教师只是周次不同，
     * 合成一条 3-4 节、周次 {9,11}，别在一格里画两个窄块。
     */
    @Test
    fun `同格不同周次的同一门课合成一条`() {
        val sessions = course("形势与政策(1)").sessions
        assertEquals(1, sessions.size, "实际：" + sessions.map { it.startPeriod to it.weeks.toList() })
        assertEquals(listOf(9, 11), sessions[0].weeks.toList())
        val parts = sessions.single().beforeWeekMerge
        assertEquals(listOf(9, 11), parts.map { it.weeks.toList().single() })
        assertTrue(parts.all { it.startPeriod == 3 && it.endPeriod == 4 })
        assertEquals(3, sessions[0].startPeriod)
        assertEquals(4, sessions[0].endPeriod)
    }

    /** 地点不一样就是两次不同安排，不能合。 */
    @Test
    fun `同格但地点不同的两条不合并`() {
        val other = buildString {
            append("<html><body><table>")
            append("<tr><td></td><th>周一</th><th>周二</th><th>周三</th><th>周四</th>")
            append("<th>周五</th><th>周六</th><th>周日</th></tr>")
            append("<tr><td>第3节<br>10:30<br>⋮<br>11:15</td>")
            append("<td></td><td></td><td></td>")
            append("<td>")
            append(cell("&lt;&lt;形势与政策(1)&gt;&gt;;1", "天山堂C301厅", "张静敏", "第9周"))
            append("<br>")
            append(cell("&lt;&lt;形势与政策(1)&gt;&gt;;1", "天山堂A501", "张静敏", "第11周"))
            append("</td>")
            append("<td></td><td></td><td></td></tr>")
            append("</table></body></html>")
        }
        val outcome = LzuScheduleParser.parse(other)
        assertTrue(outcome is LzuScheduleParser.Outcome.Parsed, "解析结果是 $outcome")
        val sessions = outcome.courses.single().sessions.sortedBy { it.weeks.firstWeek() }
        assertEquals(2, sessions.size)
        assertEquals("天山堂C301厅", sessions[0].location)
        assertEquals("天山堂A501", sessions[1].location)
    }
}
