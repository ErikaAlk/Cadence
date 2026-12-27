package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

/**
 * 解析器的行为约定。用的是照青果教务结构写的样例页面，
 * 拿到真实页面后应当把真实结构补成新的 fixture，而不是改这些断言去迁就代码。
 */
class LzuScheduleParserTest {
    @Test
    fun `仅有表头或数据行缺列不能清空本地课表`() {
        val head = "<table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th></tr>"
        for (row in listOf("", "<tr><td>第1节</td><td>高数</td></tr>")) {
            assertTrue(LzuScheduleParser.parse(page(head + row + "</table>")) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test
    fun `合并的空白星期列保留后续课程位置并检查跨行占用`() {
        fun merged(width: String, content: String = "&nbsp;") = page("""
            <table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th></tr>
            <tr><td>第1节</td><td colspan="$width" rowspan="2">$content</td><td>高数<br>1-8周</td><td colspan="2"></td></tr>
            <tr><td>第2节</td><td></td><td>物理<br>1-8周</td><td></td></tr></table>
        """)
        val courses = parsed(merged("2")).associateBy { it.officialName }
        assertEquals(DayOfWeek.WEDNESDAY, courses.getValue("高数").sessions.single().dayOfWeek)
        assertEquals(DayOfWeek.THURSDAY, courses.getValue("物理").sessions.single().dayOfWeek)
        for (width in listOf("0", "1", "3", "x", "2147483647")) {
            assertTrue(LzuScheduleParser.parse(merged(width)) is LzuScheduleParser.Outcome.NotASchedule)
        }
        assertTrue(LzuScheduleParser.parse(merged("2", "英语")) is LzuScheduleParser.Outcome.NotASchedule)
        val overflow = gridHtml.replaceFirst("<td>&nbsp;", "<td colspan='2'>&nbsp;")
        assertTrue(LzuScheduleParser.parse(overflow) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test
    fun `课表尾注不参与节次计算`() {
        val withNote = gridHtml.replace("</table>", "<tr><td colspan='8'>说明：第5-6节请提前到场</td></tr><tfoot><tr><td>备注</td></tr></tfoot></table>")
        assertEquals(parsed(gridHtml), parsed(withNote))
    }

    @Test
    fun `整行说明跨入课程行时不能忽略被占用的星期列`() {
        for (span in listOf("0", "2", "x")) {
            val note = "<tr><td colspan='8' rowspan='$span'>说明</td></tr>"
            val damaged = gridHtml.replaceFirst("</tr>", "</tr>$note")
            val result = LzuScheduleParser.parse(damaged)
            assertTrue(result is LzuScheduleParser.Outcome.NotASchedule && result.tableFound)
        }
    }

    @Test
    fun `整行合并导致节次或课程缺少星期时保留原课表`() {
        for (label in listOf(
            "第5-6节", "第五节 14:00-14:45", "5-6",
            "第5-6节<br>工程制图<br>1-8周", "《工程制图》<br>第1-8周",
        )) {
            val damaged = gridHtml.replace("</table>", "<tr><td colspan='8'>$label</td></tr></table>")
            assertTrue(label, LzuScheduleParser.parse(damaged) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test
    fun `网页中午行出现课程时保留完整的原课表`() {
        for (lesson in listOf("工程制图<br>1-8周", "《工程制图》；2<br>第1-8周")) {
            val noon = "<tr><td>中午1节</td><td>$lesson</td><td colspan='6'></td></tr>"
            val outcome = LzuScheduleParser.parse(gridHtml.replace("</table>", "$noon</table>"))
            assertTrue(outcome is LzuScheduleParser.Outcome.NotASchedule &&
                outcome.tableFound && "中午" in outcome.reason && "星期一" in outcome.reason)
        }
    }

    @Test
    fun `中午行不占用下午的节次`() {
        val courses = parsed(page("""
            <table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th></tr>
            <tr><td>第4节</td><td></td><td></td><td></td><td></td><td></td></tr>
            <tr><td>中午1节</td><td>午间安排</td><td></td><td></td><td></td><td></td></tr>
            <tr><td></td><td>高数<br>1-8周</td><td></td><td></td><td></td><td></td></tr></table>
        """))
        assertEquals("高数", courses.single().officialName)
        assertEquals(5, courses.single().sessions.single().startPeriod)
    }


    private fun page(body: String) = "<html><head><title>学生个人课表</title></head><body>$body</body></html>"

    @Test
    fun `星期列损坏或部分单元格无法识别时拒绝整张表`() {
        for (html in listOf(
            gridHtml.replace("星期三", "未知"),
            gridHtml.replace("星期三", "星期二"),
            gridHtml.replace("<th>星期三", "<th colspan='2'>星期三"),
            gridHtml.replace("<th>星期三", "<th rowspan='2'>星期三"),
            gridHtml.replace("<th>节次", "<th colspan='2'>节次"),
            gridHtml.replace("<td>第1-2节", "<td rowspan='2'>第1-2节"),
            gridHtml.replace("<td>第3-4节", "<td rowspan='0'>第3-4节"),
            gridHtml.replace("<td>第3-4节", "<td rowspan='x'>第3-4节"),
            gridHtml.replace("星期日", "未知"),
            gridHtml.replaceFirst("第1-2节</td>", "第1-2节</td><td></td>"),
            gridHtml.replaceFirst("&nbsp;", "第9周<br>讲课学时"),
        )) {
            assertTrue(LzuScheduleParser.parse(html) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test fun `学校课表节次列标题留空时可识别纯编号且不误认日历`() {
        val numbered = gridHtml.replace("<th>节次</th>", "<th></th>")
            .replace("第1-2节", "1-2").replace("第3-4节", "3-4")
        assertEquals(parsed(gridHtml), parsed(numbered.replace("<table border", "<table id='timetable' border")))
        val calendar = page("""
            <table><tr><th></th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th></tr>
            <tr><td>1</td><td>7</td><td>8</td><td>9</td><td>10</td><td>11</td></tr></table>
        """)
        assertTrue(LzuScheduleParser.parse(calendar) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test fun `星期日历不能清空课表或挡住后面的课程表`() {
        val calendar = """
            <table>
              <tr><th>日期</th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th><th>周六</th><th>周日</th></tr>
              <tr><td>备注</td><td></td><td></td><td></td><td></td><td></td><td></td><td></td></tr>
            </table>
        """.trimIndent()
        assertTrue(LzuScheduleParser.parse(page(calendar)) is LzuScheduleParser.Outcome.NotASchedule)
        assertEquals(parsed(gridHtml), parsed(gridHtml.replaceFirst("<body>", "<body>$calendar")))
    }

    @Test fun `星期表头允许全角空格和带前缀的数字并拒绝重复前缀`() {
        for (label in listOf("星　期　一", "周　１", "星期1", "礼拜 １")) {
            assertEquals(label, parsed(gridHtml), parsed(gridHtml.replace("星期一", label)))
        }
        for (label in listOf("1", "星期周一", "礼拜周一", "周８", "星期１节")) {
            assertTrue(label, LzuScheduleParser.parse(gridHtml.replace("星期一", label)) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test fun `英文星期支持完整名称和缩写并排除相同开头的无关词语`() {
        val chinese = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
        fun headers(names: List<String>) = chinese.zip(names).fold(gridHtml) { html, (day, label) ->
            html.replace(day, label)
        }
        val full = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val short = listOf("MON.", "Tues", "Wed", "Thurs.", "Fri", "Sat", "Sun")
        assertEquals(parsed(gridHtml), parsed(headers(full)))
        assertEquals(parsed(gridHtml), parsed(headers(short)))
        assertTrue(LzuScheduleParser.parse(gridHtml.replace("星期一", "Money")) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test fun `标题明确属于其他课表时继续查找个人课表`() {
        val personal = gridHtml.replaceFirst("<table border", "<table id='timetable' border")
        for (label in listOf(
            "教 师 课 表", "教室课程表", "课表（班级）", "上学期个人课表", "学生历史课表",
            "行政班课程表", "本学期课表（教学班）", "教学班本学期课表",
            "上个学期个人课表", "学生课表（下一个学期）", "以往学期课表", "往年学生课表",
            "上学年个人课表", "我的课表（下一学年）", "上一学年第二学期学生课表", "以往学年课表",
            "教务系统 - 上学期个人课表", "综合教务管理平台｜查询历史学生课表", "我的课表（下学期） - 教务系统",
        )) {
            for (html in listOf(
                personal.replace("学生个人课表", label),
                gridHtml.replaceFirst("<tr>", "<caption>$label</caption><tr>"),
            )) {
                val result = LzuScheduleParser.parse(html)
                assertTrue(result is LzuScheduleParser.Outcome.NotASchedule && !result.tableFound)
            }
        }
        assertEquals(parsed(gridHtml), parsed(gridHtml.replace("学生个人课表", "2026-2027学年上学期个人课表")))
        assertEquals(parsed(gridHtml), parsed(gridHtml.replace("学生个人课表", "教务系统 - 2026-2027学年上学期个人课表")))
    }

    @Test fun `同页的空白表不能替代标明的个人课表`() {
        val blank = """<table><tr><th>节次</th><th>周一</th><th>周二</th><th>周三</th><th>周四</th><th>周五</th><th>周六</th><th>周日</th></tr>
            <tr><td>第1节</td><td></td><td></td><td></td><td></td><td></td><td></td><td></td></tr></table>"""
        val personal = gridHtml.replaceFirst("<table border", "<table id='timetable' border")
        val both = personal.replaceFirst("<body>", "<body>$blank")
        assertEquals(parsed(gridHtml), parsed(both))
        for (html in listOf(
            gridHtml.replaceFirst("<body>", "<body>$blank"),
            gridHtml.replaceFirst("</body>", "$blank</body>"),
        )) {
            val ambiguous = LzuScheduleParser.parse(html)
            assertTrue(ambiguous is LzuScheduleParser.Outcome.NotASchedule && ambiguous.tableFound)
        }
        val damaged = both.replace("星期三", "未知").replace("星期四", "未知").replace("星期五", "未知")
        val failure = LzuScheduleParser.parse(damaged)
        assertTrue(failure is LzuScheduleParser.Outcome.NotASchedule && failure.tableFound)
        for (html in listOf("<table id='timetable'></table>", both + personal)) {
            val result = LzuScheduleParser.parse(html)
            assertTrue(result is LzuScheduleParser.Outcome.NotASchedule && result.tableFound)
        }
    }

    @Test fun `同页明确标注本学期和历史课表时只读取本学期`() {
        val grid = gridHtml.substringAfter("<body>").substringBefore("</body>")
        val markedOld = grid.replaceFirst("<table ", "<table id='timetable' ")
            .replaceFirst("<tr>", "<caption>上学期个人课表</caption><tr>")
            .replace("工程制图", "历史排课")
        val unmarkedCurrent = grid.replaceFirst("<tr>", "<caption>本学期个人课表</caption><tr>")
        assertEquals(parsed(gridHtml), parsed(page(markedOld + unmarkedCurrent)))
        assertEquals(parsed(gridHtml), parsed(page(unmarkedCurrent + markedOld)))
        val unclear = LzuScheduleParser.parse(page(markedOld + grid))
        assertTrue(unclear is LzuScheduleParser.Outcome.NotASchedule && unclear.tableFound)
        for (table in listOf(grid, grid.replaceFirst("<table ", "<table id='timetable' "))) {
            val current = table.replaceFirst("<tr>", "<caption>本学期个人课表</caption><tr>")
            val old = table.replaceFirst("<tr>", "<caption>上学期个人课表</caption><tr>")
                .replace("工程制图", "历史排课")
            assertEquals(parsed(gridHtml), parsed(page(old + current)))
            assertEquals(parsed(gridHtml), parsed(page(current + old)))
            val unspecified = LzuScheduleParser.parse(page(old + table))
            assertTrue(unspecified is LzuScheduleParser.Outcome.NotASchedule && unspecified.tableFound)
            for (other in listOf(table, current)) {
                val result = LzuScheduleParser.parse(page(old + current + other))
                assertTrue(result is LzuScheduleParser.Outcome.NotASchedule && result.tableFound)
            }
        }
    }

    @Test fun `课表内的周次错误保留具体星期和节次`() {
        val result = LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", "第61周"))
        assertTrue(result is LzuScheduleParser.Outcome.NotASchedule)
        val failure = result as LzuScheduleParser.Outcome.NotASchedule
        assertTrue(failure.tableFound)
        assertEquals("星期一第1至2节的课程周次无效", failure.reason)
        val menu = LzuScheduleParser.parse(page("<a>课表</a>")) as LzuScheduleParser.Outcome.NotASchedule
        assertTrue(!menu.tableFound)
    }

    @Test fun `书名号课名前已标注的周次教师和教室保持有效`() {
        val html = gridHtml.replace("工程制图<br>赵六<br>1-8周<br>齐云楼302",
            "周次：1-8周<br>教师：赵六<br>教室：齐云楼302<br>《工程制图》；2")
        assertEquals(parsed(gridHtml), parsed(html))
    }

    @Test fun `周次范围缺少端点或重复分隔符时不导入`() {
        for (weeks in listOf("1--16周", "1-3-5周", "第1-周", "第1周至", "第～8周", "单周（第1至周）")) {
            val outcome = LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", weeks))
            assertTrue(weeks, outcome is LzuScheduleParser.Outcome.NotASchedule && outcome.tableFound)
        }
    }

    @Test fun `有空项或小数的周次列表不能拆成有效周次`() {
        val invalid = listOf(
            "1,3,周", "，１、３周", "第1周、", "双周（2、4、）", "单周（、3、5）",
            "1,,3周", "第1周、 ，第3周", "1.5周", "单周（１．５）", "双周（2、、6）",
            "1,X,3周", "第1周、第X周、第3周", "1、待定、5周", "第1周、未定",
            "单周（1、X、5）", "双周（2，待定，６）", "全周（1、未定）", "单周（待定、5）",
            "单周（第X周）", "双周（第 2 周至第 X 周）", "全周（第？周）",
            "1-16周（第X周）", "1-8周（第2周至第？周）", "1-16周（第3、X周）",
        )
        for (weeks in invalid) {
            val outcome = LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", weeks))
            assertTrue(weeks, outcome is LzuScheduleParser.Outcome.NotASchedule && outcome.tableFound)
        }
    }

    @Test fun `周次字段为空或待定时不能按整学期导入`() {
        val incomplete = listOf(
            "周次：", "周次：null", "上课周次: 待定", "教学周：暂无", "周次：<br>教室：A101",
            "单周：", "双周: 待定", "全周：暂无", "单周：<br>教室：A101", "双周：<br>待定",
            "1-5周<br>单双周：待定", "1-5周<br>单双周：1",
            "周次：待定（单周）", "教学周：双周（待定）", "上课周次：全周（未定）",
        )
        for (weeks in incomplete) {
            val outcome = LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", weeks))
            assertTrue(weeks, outcome is LzuScheduleParser.Outcome.NotASchedule && outcome.tableFound)
        }
        for (weeks in listOf("周次：<br>1-5周<br>单周", "上课周次：<br>1、3、5", "教学周：1-5周(单)", "1-5周单周（教室待定）")) {
            val courses = parsed(gridHtml.replaceFirst("1-16周", weeks))
            assertEquals(WeekSet.of(1, 3, 5), courses.single { it.officialName.startsWith("高等数学") }.sessions.single().weeks)
        }
    }

    @Test fun `显式周次超界时拒绝整份课表`() {
        for (weeks in listOf("第0周", "第61周", "1,61周", "1-61周", "第9周<br>第61周")) {
            assertTrue(weeks, LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", weeks)) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test fun `同一排课分行列出的周次都保留`() {
        val math = parsed(gridHtml.replaceFirst("1-16周", "第9周<br>第11周"))
            .single { it.officialName.startsWith("高等数学") }.sessions.single()
        assertEquals(WeekSet.parse("9,11"), math.weeks)
    }

    @Test fun `中文范围符号和两端带周字的课表保留中间周次`() {
        for (weeks in listOf(
            "第１　周　至　第５　周", "１　～　５周", "１　～　５<br>全周",
            "1-6周（第　6　周　停课）", "1-6周<br>（第　6　周　停课）", "1-5周 共　10　学时",
        )) {
            val course = parsed(gridHtml.replaceFirst("1-16周", weeks)).single { it.officialName.startsWith("高等数学") }
            assertEquals(weeks, WeekSet.range(1, 5), course.sessions.single().weeks)
        }
        for (text in listOf("1～16周", "1—16周", "第1周至第16周", "第 1 周 至 第 16 周", "1－16周")) {
            val math = parsed(gridHtml.replaceFirst("1-16周", text + "双周"))
                .single { it.officialName.startsWith("高等数学") }.sessions.single()
            assertEquals(text, WeekSet.even(1, 16), math.weeks)
        }
    }

    @Test fun `括号中的明确停课周从上课周次扣除`() {
        for ((text, expected) in listOf(
            "1-10周（第8周停课）" to "1-7,9-10",
            "1-10周（第8周不上课）" to "1-7,9-10",
            "1-10周<br>单周<br>（第3、5周不排课）" to "1,7,9",
            "1-10周（停课：第8周）" to "1-7,9-10",
            "1-10周（不含第8周）" to "1-7,9-10",
            "1-10周<br>（不包括：第3周至第5周）" to "1-2,6-10",
            "1-10周单周（不含第３、５周）" to "1,7,9",
            "1-10周<br>单周<br>（停课：第３周、第５周）" to "1,7,9",
            "1-10周<br>(停课: 3-5周)<br>（第7周除外）" to "1-2,6,8-10",
            "1-10周<br>（第8周停课）" to "1-7,9-10",
            "1-10周<br>单周<br>(第3、5周除外)" to "1,7,9",
            "1-10周<br>（第3周停课）<br>（第9周除外）" to "1-2,4-8,10",
            "1-10周单周(第3、5周除外)" to "1,7,9",
            "1-4周、7-9周（第2周至第3周停课）（第8周停课）" to "1,4,7,9",
        )) {
            val course = parsed(gridHtml.replaceFirst("1-16周", text)).single { it.officialName.startsWith("高等数学") }
            assertEquals(text, WeekSet.parse(expected), course.sessions.single().weeks)
        }
        for (text in listOf("1-16周（第61周停课）", "1-16周（第3-周停课）", "1-16周（停课待定）", "1-16周<br>第8周停课")) {
            assertTrue(text, LzuScheduleParser.parse(gridHtml.replaceFirst("1-16周", text)) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test fun `分行说明停课范围未定时不导入该表`() {
        for (note in listOf(
            "停课待定", "（停课）", "节假日除外", "（第3-周停课）", "（第1-16周停课）",
            "（第X周不上课）", "（第3-周不排课）", "（第1-16周不上课）",
            "（不含第X周）", "（不包括第3-周）", "（不含第1-16周）",
            "（停课：第3周、第X周）", "（停课：3）", "（停课：第3周除外）", "（停课：第3-周）",
        )) {
            val html = gridHtml.replaceFirst("1-16周", "1-16周<br>$note")
            assertTrue(note, LzuScheduleParser.parse(html) is LzuScheduleParser.Outcome.NotASchedule)
        }
    }

    @Test fun `同行的学时总数不能增加周次或遮住上课周`() {
        for ((text, expected) in listOf(
            "1-16周 32学时" to "1-16",
            "第9周2学时" to "9",
            "第9周 共 2 学时" to "9",
            "第9周 共 2.5 学时" to "9",
            "第9周，学时：2" to "9",
            "1-7周单周 8学时，8-12周双周 6学时" to "1,3,5,7,8,10,12",
        )) {
            val course = parsed(gridHtml.replaceFirst("1-16周", text)).single { it.officialName.startsWith("高等数学") }
            assertEquals(text, WeekSet.parse(expected), course.sessions.single().weeks)
        }
    }

    @Test fun `括号内的周次范围参与排课且不混入学时`() {
        for ((text, expected) in listOf(
            "单周（1-5周）" to "1,3,5",
            "单周（1、3、7）" to "1,3,7",
            "双周（４，８）" to "4,8",
            "双周（6）" to "6",
            "单周（1、3），双周（6、10）" to "1,3,6,10",
            "单周（1-5周），双周（6-10周）" to "1,3,5,6,8,10",
            "单周 (1-5)；双周 (6-10)" to "1,3,5,6,8,10",
            "双周(6-10)" to "6,8,10",
            "（第3周至第5周）" to "3-5",
            "第9周（2学时）" to "9",
            "第9周（2）" to "9",
            "第9周（10.15 上课）" to "9",
            "第9周（10月15日，周一上课）" to "9",
            "1-8周（9月开课，周三实验）" to "1-8",
            "1-8周（双语教学）" to "1-8",
            "1-8周（第2单元）" to "1-8",
            "1-8周（不含实验学时）" to "1-8",
            "1-5周单周（第2单元）" to "1,3,5",
            "1-5周单周（第3周课堂讨论）" to "1,3,5",
            "1-8周（单）（双语教学）" to "1,3,5,7",
            "1-8周（双周）（单元实践）" to "2,4,6,8",
        )) {
            val course = parsed(gridHtml.replaceFirst("1-16周", text)).single { it.officialName.startsWith("高等数学") }
            assertEquals(text, WeekSet.parse(expected), course.sessions.single().weeks)
        }
    }

    @Test fun `分行显示的单双周只适用于相邻范围`() {
        for ((text, expected) in listOf(
            "1-5周<br>单周" to "1,3,5",
            "1-5周<br>（单周）" to "1,3,5",
            "1-5周<br>单双周：单周" to "1,3,5",
            "单双周: 双周<br>第6周至第10周" to "6,8,10",
            "周次：2、3、4、5<br>单双周：双" to "2,4",
            "1-5周<br>单双周：全周" to "1-5",
            "1-5周<br>单双周：<br>单周" to "1,3,5",
            "1-5周<br>(单)" to "1,3,5",
            "（双）<br>第6周至第10周" to "6,8,10",
            "双周：<br>6-10周" to "6,8,10",
            "单周：<br>1、3、5" to "1,3,5",
            "单周<br>1、3、5" to "1,3,5",
            "２，３，４，５<br>双周" to "2,4",
            "单双周：单<br>1,2,3,4" to "1,3",
            "单双周：单<br>周次：<br>1-5周" to "1,3,5",
            "（双）<br>教学周：<br>2、3、4" to "2,4",
            "全周<br>上课周次：<br>7" to "7",
            "全周<br>2、4、7" to "2,4,7",
            "双周:<br>2,3,4,5" to "2,4",
            "全周：<br>6" to "6",
            "周次：1-5周<br>（单周）" to "1,3,5",
            "上课周次: 6-10<br>双周" to "6,8,10",
            "周次：1、2、3、4、5<br>单周" to "1,3,5",
            "教学周：<br>2,3,4,5<br>（双）" to "2,4",
            "（单）<br>教学周：第1周至第5周" to "1,3,5",
            "1-5周<br>（单周）<br>6-10周<br>（双周）" to "1,3,5,6,8,10",
            "1-5<br>单周" to "1,3,5",
            "全周<br>1-5周" to "1-5",
            "1-5周<br>全周" to "1-5",
            "全周" to "1-16",
            "全周 32学时" to "1-16",
            "全周 （第3周停课）" to "1-2,4-16",
            "全周（双语教学）" to "1-16",
            "双周<br>第6周至第10周" to "6,8,10",
            "1-5周<br>单周<br>6-10周<br>双周" to "1,3,5,6,8,10",
            "单周<br>1-5周<br>双周<br>6-10周" to "1,3,5,6,8,10",
        )) {
            val math = parsed(gridHtml.replaceFirst("1-16周", text))
                .single { it.officialName.startsWith("高等数学") }.sessions.single()
            assertEquals(text, WeekSet.parse(expected), math.weeks)
        }
    }

    @Test fun `同一行各段周次分别应用单双周`() {
        for ((text, expected) in listOf(
            "1-5周单周，6-10周双周" to "1,3,5,6,8,10",
            "1-5周单周；双周 6-10周" to "1,3,5,6,8,10",
            "单周 1-5周，双周 第6周至第10周" to "1,3,5,6,8,10",
            "单周：1-5周，双周：6-10周" to "1,3,5,6,8,10",
            "单周: 第1至5周；双周: 第6至10周" to "1,3,5,6,8,10",
            "单周：（1、3、5），双周：（6、10）" to "1,3,5,6,10",
            "1-5周单周 6-10周双周" to "1,3,5,6,8,10",
            "1-5周 单周 6-10周 双周" to "1,3,5,6,8,10",
            "第2周 3-7周（单）" to "2,3,5,7",
            "单周 1-5周" to "1,3,5",
            "1-5（单）周" to "1,3,5",
            "第2周、3-7周（单）" to "2,3,5,7",
            "1-4周(双), 5-7周全周" to "2,4,5,6,7",
        )) {
            val math = parsed(gridHtml.replaceFirst("1-16周", text))
                .single { it.officialName.startsWith("高等数学") }.sessions.single()
            assertEquals(text, WeekSet.parse(expected), math.weeks)
        }
    }

    @Test fun `网页教师教室中的空值占位文字不进入课表`() {
        fun session(teacher: String, room: String) = parsed(
            gridHtml.replace("赵六", teacher).replace("齐云楼302", room),
        ).single { it.officialName == "工程制图" }.sessions.single()
        val teacherMissing = session("NULL", "齐云楼302")
        assertEquals(null, teacherMissing.teacher)
        assertEquals("齐云楼302", teacherMissing.location)
        val roomMissing = session("赵六", "null")
        assertEquals("赵六", roomMissing.teacher)
        assertEquals(null, roomMissing.location)
        val bothMissing = session("null", "NULL")
        assertEquals(null, bothMissing.teacher)
        assertEquals(null, bothMissing.location)
        val shared = gridHtml.replace("赵六<br>1-8周<br>齐云楼302", "null<br>1-8周<br>null<br>英语<br>王老师<br>9-16周<br>A101")
        val courses = parsed(shared).associateBy { it.officialName }
        assertEquals(WeekSet.range(1, 8), courses.getValue("工程制图").sessions.single().weeks)
        assertEquals("王老师", courses.getValue("英语").sessions.single().teacher)
    }

    @Test fun `网页课程名为空或只有占位文字时保留原课表`() {
        for (title in listOf("null", " NULL ", "《null》；2", "《 》；2", "；3")) {
            val result = LzuScheduleParser.parse(gridHtml.replace("工程制图", title))
            assertTrue(title, result is LzuScheduleParser.Outcome.NotASchedule && result.tableFound)
        }
    }

    @Test fun `网页节次须在作息范围内且跨行完整`() {
        for (html in listOf(
            gridHtml.replace("第3-4节", "第13节"),
            gridHtml.replace("<td>工程制图", "<td rowspan='2'>工程制图"),
            gridHtml.replace("<td>工程制图", "<td rowspan='0'>工程制图"),
        )) assertTrue(LzuScheduleParser.parse(html) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test fun `缺损节次不能按行号补齐或只保留末尾数字`() {
        for (label in listOf(
            "第3--4节", "第三至节", "第3-4-5节", "第X节", "第-4节", "3～", "第３－节", "第１３节",
            "第3节、第X节", "第X节、第4节", "第3、、4节", "第3节、第", "第3节、4", "3、X、4节",
            "3.5", "３．５", "3、X、4", "3、、4", "3，", "、4", "第3、4、",
            "第3节、、第4节", "第3节， ，第4节", "第3节、X、第4节", "、第3节", "第3节、",
            "第", "第X", "第X4", "第3X4", "上午 第X4", "第3至第4X",
            "3X4", "3？4", "３Ｘ４", "3X第4", "三？四", "上午 3X4",
        )) {
            assertTrue(label, LzuScheduleParser.parse(gridHtml.replace("第3-4节", label)) is LzuScheduleParser.Outcome.NotASchedule)
        }
        val labels = listOf(
            "第3-4节 10:30:00 至 12:10:00", "３－４，１０：３０：００～１２：１０：００",
            "第3-4节 10:30-12:10", "3-4 10:30 至 12:10", "第 3 节 至 第 4 节",
            "第3-4节，10:30-12:10", "3-4，10:30 至 12:10",
            "第3-4节 10:30——12:10", "第3-4节 10:30--12:10",
            "第３－４节 １０：３０～１２：１０", "３～４ １０：３０ 至 １２：１０",
            "上午 第3至第4", "第３－４", "3至第4",
            "上午 3-4", "3-4 10:30 ⋮ 12:10",
        )
        for (label in labels) {
            assertEquals(label, parsed(gridHtml), parsed(gridHtml.replace("第3-4节", label)))
        }
        val separate = parsed(gridHtml.replace("第3-4节", "第3、4节"))
        for (label in listOf("3、4", "第３，４", "三、四 10:30-12:10")) {
            assertEquals(label, separate, parsed(gridHtml.replace("第3-4节", label)))
        }
    }

    @Test fun `分散节次保留间隔并合并相邻部分`() {
        for ((label, expected) in listOf(
            "第1、3节" to listOf(1..1, 3..3),
            "第1，3，5节" to listOf(1..1, 3..3, 5..5),
            "第三至五、七、八节" to listOf(3..5, 7..8),
            "第3节至第5节" to listOf(3..5),
            "第3节、第5节" to listOf(3..3, 5..5),
            "第1-3、3-4节" to listOf(1..4),
            "第1-4、2、6节" to listOf(1..4, 6..6),
        )) {
            val course = parsed(gridHtml.replace("第3-4节", label)).single { it.officialName == "工程制图" }
            assertEquals(label, expected, course.sessions.map { it.startPeriod..it.endPeriod })
        }
    }

    @Test fun `中文节次保留完整编号和连排范围`() {
        for ((label, periods) in listOf(
            "一、二节" to 1..2, "第十一节" to 11..11, "第十一至十二节" to 11..12,
            "第九、十、十一节" to 9..11, "第九～十一节" to 9..11,
        )) {
            val course = parsed(gridHtml.replace("第3-4节", label)).single { it.officialName == "工程制图" }
            val session = course.sessions.single()
            assertEquals(label, periods, session.startPeriod..session.endPeriod)
        }
    }

    @Test fun `普通课名含周字和数字仍保留原名及周次`() {
        for (title in listOf("周易（2）", "周期信号分析1", "牙周病学（2）")) {
            val html = gridHtml.replace("高等数学（同济版）A（2）", title).replaceFirst("1-16周", "3-6周")
            val session = parsed(html).single { it.officialName == title }.sessions.single()
            assertEquals("李四", session.teacher)
            assertEquals(WeekSet.range(3, 6), session.weeks)
        }
    }

    @Test fun `网页中的全角周次保留单双周停课和课程原名`() {
        val html = gridHtml.replaceFirst("1-16周", "１～７周单周、８－１２周双周（第１０周停课） １２学时")
            .replace("A（2）", "Ａ（２）").replace("C102", "Ｃ１０２")
        val course = parsed(html).single { it.officialName == "高等数学（同济版）Ａ（２）" }
        assertEquals(WeekSet.of(1, 3, 5, 7, 8, 12), course.sessions.single().weeks)
        assertEquals("天山堂Ｃ１０２", course.sessions.single().location)
        val invalid = gridHtml.replaceFirst("1-16周", "１－６１周")
        assertTrue(LzuScheduleParser.parse(invalid) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test fun `带学分的周易课名不参与周次计算`() {
        val html = gridHtml.replace("高等数学（同济版）A（2）", "&lt;&lt;周易&gt;&gt;;2")
        val session = parsed(html).single { it.officialName == "周易" }.sessions.single()
        assertEquals("李四", session.teacher)
        assertEquals(WeekSet.range(1, 16), session.weeks)
    }

    private val gridHtml = page(
        """
        <table border="1">
          <tr>
            <th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th>
            <th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th>
          </tr>
          <tr>
            <td>第1-2节</td>
            <td>高等数学（同济版）A（2）<br>李四<br>1-16周<br>天山堂C102</td>
            <td>&nbsp;</td>
            <td>&nbsp;</td>
            <td>大学物理<br>王五<br>1-16周(单)<br>天山堂A110</td>
            <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td>
          </tr>
          <tr>
            <td>第3-4节</td>
            <td>&nbsp;</td>
            <td>工程制图<br>赵六<br>1-8周<br>齐云楼302</td>
            <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td>
          </tr>
        </table>
        """.trimIndent(),
    )

    private fun parsed(html: String): List<click.erikaalk.cadence.model.NormalizedCourse> {
        val outcome = LzuScheduleParser.parse(html)
        assertTrue("应当解析成功，实际是 $outcome", outcome is LzuScheduleParser.Outcome.Parsed)
        return (outcome as LzuScheduleParser.Outcome.Parsed).courses
    }

    @Test
    fun `解析出三门课`() {
        val courses = parsed(gridHtml)
        assertEquals(3, courses.size)
        assertEquals(
            setOf("高等数学（同济版）A（2）", "大学物理", "工程制图"),
            courses.map { it.officialName }.toSet(),
        )
    }

    @Test
    fun `星期与节次落到正确的位置`() {
        val math = parsed(gridHtml).single { it.officialName.startsWith("高等数学") }.sessions.single()
        assertEquals(DayOfWeek.MONDAY, math.dayOfWeek)
        assertEquals(1, math.startPeriod)
        assertEquals(2, math.endPeriod)
    }

    @Test
    fun `教师与教室按特征认出来而不是按顺序`() {
        val math = parsed(gridHtml).single { it.officialName.startsWith("高等数学") }.sessions.single()
        assertEquals("李四", math.teacher)
        assertEquals("天山堂C102", math.location)
    }

    @Test
    fun `课程名称标注保留完整标题并分开同格课程`() {
        val html = gridHtml.replace("大学物理<br>王五<br>1-16周(单)<br>天山堂A110",
            "课程名称：大学物理<br>教师：王五<br>1-16周(单)<br>课名:《周易》;2<br>教师：赵六<br>1-16周(双)")
        val courses = parsed(html)
        val physics = courses.single { it.officialName == "大学物理" }.sessions.single()
        val other = courses.single { it.officialName == "周易" }.sessions.single()
        assertEquals("王五", physics.teacher)
        assertEquals(WeekSet.odd(1, 16), physics.weeks)
        assertEquals("赵六", other.teacher)
        assertEquals(WeekSet.even(1, 16), other.weeks)
        val teacherFirst = html.replace("课程名称：大学物理<br>教师：王五", "教师：王五<br>课程名称：大学物理")
        assertEquals(physics, parsed(teacherFirst).single { it.officialName == "大学物理" }.sessions.single())
        val split = html.replace("课程名称：大学物理", "课程名称：<br>大学物理")
            .replace("课名:《周易》;2", "课名:<br>《周易》;2")
        assertEquals(courses, parsed(split))
        for (title in listOf("实验室安全教育", "实验室安全教育；2")) {
            val safety = split.replace("大学物理", title)
            assertEquals(physics, parsed(safety).single { it.officialName == "实验室安全教育" }.sessions.single())
        }
        for (next in listOf("1-16周", "周次：1、3、5", "教室：A101", "课名：其他课程", "A101", "天山堂C102")) {
            val missing = html.replace("课名:《周易》;2", "课名：<br>$next")
            assertTrue(next, LzuScheduleParser.parse(missing) is LzuScheduleParser.Outcome.NotASchedule)
        }
        assertTrue(LzuScheduleParser.parse(html.replace("课名:《周易》;2", "课名：")) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test
    fun `教师与教室带字段名时按标注识别并只显示字段值`() {
        val courseCount = parsed(gridHtml).size
        for (lines in listOf(
            "任课教师：李四<br>1-16周<br>上课地点：C102",
            "教室: C102<br>1-16周<br>授课教师: 李四",
            "1-16周<br>教师：李四<br>地点：C102",
            "任课教师：<br>李四<br>1-16周<br>上课地点：<br>C102",
            "教室:<br>C102<br>1-16周<br>授课教师:<br>李四",
        )) {
            val html = gridHtml.replace("李四<br>1-16周<br>天山堂C102", lines)
            val courses = parsed(html)
            assertEquals(courseCount, courses.size)
            val math = courses.single { it.officialName.startsWith("高等数学") }.sessions.single()
            assertEquals("李四", math.teacher)
            assertEquals("C102", math.location)
        }
        val empty = gridHtml.replace("李四<br>1-16周<br>天山堂C102", "任课教师：<br>1-16周<br>教室：null")
        val math = parsed(empty).single { it.officialName.startsWith("高等数学") }.sessions.single()
        assertEquals(null, math.teacher)
        assertEquals(null, math.location)
    }

    @Test
    fun `同格多位教师使用全角间隔时不拆出额外课程`() {
        for (separator in listOf("　", "；", ";", "／")) {
            val teachers = listOf("王晓明", "赵小芳", "刘鹏").joinToString(separator)
            val html = gridHtml.replace("王五<br>1-16周(单)<br>天山堂A110", "1-16周(单)<br>天山堂A110<br>$teachers")
            val courses = parsed(html)
            assertEquals(teachers, courses.single { it.officialName == "大学物理" }.sessions.single().teacher)
            assertTrue(courses.none { it.officialName == teachers })
        }
    }

    @Test
    fun `单周标记生效`() {
        val physics = parsed(gridHtml).single { it.officialName == "大学物理" }.sessions.single()
        assertEquals(WeekSet.odd(1, 16), physics.weeks)
        assertEquals(DayOfWeek.THURSDAY, physics.dayOfWeek)
    }

    @Test
    fun `第二行的课不会被第一行挤错星期`() {
        val drawing = parsed(gridHtml).single { it.officialName == "工程制图" }.sessions.single()
        assertEquals(DayOfWeek.TUESDAY, drawing.dayOfWeek)
        assertEquals(3, drawing.startPeriod)
        assertEquals(4, drawing.endPeriod)
        assertEquals(WeekSet.range(1, 8), drawing.weeks)
    }

    @Test
    fun `rowspan 跨两行时节次要跟着扩到 1 到 4`() {
        val html = page(
            """
            <table>
              <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
              <tr><td>第1-2节</td>
                  <td rowspan="2">实验课<br>孙七<br>1-16周<br>物理实验中心</td>
                  <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td></tr>
              <tr><td>第3-4节</td>
                  <td>制图<br>周八<br>1-16周<br>齐云楼101</td>
                  <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td></tr>
            </table>
            """.trimIndent(),
        )
        val courses = parsed(html)
        val lab = courses.single { it.officialName == "实验课" }.sessions.single()
        assertEquals(1, lab.startPeriod)
        assertEquals(4, lab.endPeriod)
        val shortLastRow = parsed(html.replace("第3-4节", "第3节"))
        assertEquals(3, shortLastRow.single { it.officialName == "实验课" }.sessions.single().endPeriod)
        val missing = html.replace("第3-4节", "第5-6节")
        assertTrue(LzuScheduleParser.parse(missing) is LzuScheduleParser.Outcome.NotASchedule)
        val nextRow = "<tr><td>第3-4节"
        for (gap in listOf("<tr></tr>", "<tr><td colspan='6'>说明</td></tr>")) {
            val interrupted = html.replace(nextRow, gap + nextRow)
            assertTrue(LzuScheduleParser.parse(interrupted) is LzuScheduleParser.Outcome.NotASchedule)
            assertEquals(courses, parsed(html.replace("</table>", gap + "</table>")))
        }
        // 被 rowspan 顶掉一格之后，第二行的课仍然要落在星期二
        val drawing = courses.single { it.officialName == "制图" }.sessions.single()
        assertEquals(DayOfWeek.TUESDAY, drawing.dayOfWeek)
    }

    @Test fun `分隔线后的独立学时说明不影响有效课程`() {
        for (note in listOf("讲课学时", "总学时：32", "共 32 学时", "实验学时: 16", "学时：2.5")) {
            for (separator in listOf("<hr>", "<br>")) {
                val annotated = gridHtml.replace("天山堂C102", "天山堂C102$separator$note")
                assertEquals(note, parsed(gridHtml), parsed(annotated))
            }
        }
        val noCourse = gridHtml.replace("高等数学（同济版）A（2）<br>李四<br>1-16周<br>天山堂C102", "讲课学时<hr>实验学时")
        assertTrue(LzuScheduleParser.parse(noCourse) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test fun `前一门课未列教师时按后续完整排课区分短课名`() {
        for (second in listOf(
            "英语<br>1-16周(双)", "英语<br>钱七<br>1-16周(双)",
            "英语<br>1-16周<br>双周", "英语<br>双周<br>1-16周",
            "英语<br>钱七<br>1-16<br>双周",
            "英语<br>授课教师：钱七<br>周次：1-16周(双)",
            "英语<br>任课教师：<br>钱七<br>上课周次：1-16周(双)",
        )) {
            val html = gridHtml.replace(
                "工程制图<br>赵六<br>1-8周<br>齐云楼302",
                "制图<br>1-16周(单)<br>齐云楼302<br>$second<br>天山堂A110",
            )
            val courses = parsed(html).associateBy { it.officialName }
            val drawing = courses.getValue("制图").sessions.single()
            val english = courses.getValue("英语").sessions.single()
            val blankTeacher = html.replace("齐云楼302<br>英语", "齐云楼302<br>教师：<br>英语")
            assertEquals(courses, parsed(blankTeacher).associateBy { it.officialName })
            val labeledRoom = html.replace("天山堂A110", "上课地点：A110")
            val withRoom = parsed(labeledRoom).single { it.officialName == "英语" }.sessions.single()
            assertEquals("A110", withRoom.location)
            assertEquals(null, drawing.teacher)
            assertEquals(WeekSet.odd(1, 16), drawing.weeks)
            assertEquals(WeekSet.even(1, 16), english.weeks)
            assertEquals("天山堂A110", english.location)
            assertEquals(if ("钱七" in second) "钱七" else null, english.teacher)
        }
        val labeled = gridHtml.replace(
            "工程制图<br>赵六<br>1-8周<br>齐云楼302",
            "制图<br>1-8周<br>齐云楼302<br>赵六<br>《英语》<br>9-16周<br>天山堂A110",
        )
        assertEquals("赵六", parsed(labeled).single { it.officialName == "制图" }.sessions.single().teacher)
    }

    @Test fun `同格短课名和全角教室编号分别保留`() {
        for (room in listOf("Ａ１１０", "３０２", "A１１０Ｂ", "１２３４a")) {
            val html = gridHtml.replace(
                "工程制图<br>赵六<br>1-8周<br>齐云楼302",
                "制图<br>1-8周<br>齐云楼302<br>英语<br>9-16周<br>$room",
            )
            val courses = parsed(html).associateBy { it.officialName }
            assertEquals(null, courses.getValue("制图").sessions.single().teacher)
            assertEquals(room, courses.getValue("英语").sessions.single().location)
        }
    }

    @Test fun `分隔线后的短课名不被当作上一门课的教师`() {
        val html = gridHtml.replace(
            "高等数学（同济版）A（2）<br>李四<br>1-16周<br>天山堂C102",
            "<div>高数<br>1-16周(单)</div><hr class='divider'><p>线代<br>1-16周(双)</p>",
        )
        val courses = parsed(html)
        assertEquals(WeekSet.odd(1, 16), courses.single { it.officialName == "高数" }.sessions.single().weeks)
        assertEquals(WeekSet.even(1, 16), courses.single { it.officialName == "线代" }.sessions.single().weeks)
        assertTrue(LzuScheduleParser.parse(html.replace("1-16周(双)", "第61周")) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test
    fun `一格里的单双周两门课要拆开`() {
        val html = page(
            """
            <table>
              <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
              <tr><td>第5-6节</td>
                  <td>体育<br>赵六<br>1-16周(单)<br>风雨操场<br>
                      体育选修<br>钱七<br>1-16周(双)<br>体育馆</td>
                  <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td></tr>
            </table>
            """.trimIndent(),
        )
        val courses = parsed(html)
        assertEquals(2, courses.size)
        val pe = courses.single { it.officialName == "体育" }.sessions.single()
        val elective = courses.single { it.officialName == "体育选修" }.sessions.single()
        assertEquals(WeekSet.odd(1, 16), pe.weeks)
        assertEquals(WeekSet.even(1, 16), elective.weeks)
        assertEquals("风雨操场", pe.location)
        assertEquals("体育馆", elective.location)
    }

    @Test
    fun `不连续周次`() {
        assertEquals(WeekSet.parse("1-3,5,7-9"), LzuScheduleParser.parseWeeks("1-3,5,7-9周"))
    }

    @Test
    fun `认证页直接返回登录表单时停止寻找课表`() {
        val html = """
            <html><head><title>兰州大学统一身份认证</title></head>
            <body><form><input type="password" name="pw"></form></body></html>
        """.trimIndent()
        fun requiresLogin(text: String) = (LzuScheduleParser.parse(text) as LzuScheduleParser.Outcome.NotASchedule).loginRequired
        assertTrue(requiresLogin(html))
        assertTrue(requiresLogin(html.replace("统一身份认证", "教务系统登录")))
        assertTrue(!requiresLogin(html.replace("兰州大学统一身份认证", "修改密码")))
        assertTrue(!requiresLogin(html.replace("兰州大学统一身份认证", "修改登录密码")))
        assertTrue(!requiresLogin(html.replace("type=\"password\"", "type=\"text\"")))
    }

    @Test
    fun `本学期没课与解析失败要分得开`() {
        val html = page(
            """
            <table>
              <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
              <tr><td>第1-2节</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td></tr>
            </table>
            """.trimIndent(),
        )
        assertEquals(LzuScheduleParser.Outcome.NoCourses, LzuScheduleParser.parse(html))
        val invalid = html.replace("第1-2节", "第13节")
        assertTrue(LzuScheduleParser.parse(invalid) is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test
    fun `页面里没有课表表格时明确报结构不认识`() {
        val outcome = LzuScheduleParser.parse(page("<div>系统维护中</div>"))
        assertTrue(outcome is LzuScheduleParser.Outcome.NotASchedule)
    }

    @Test
    fun `节次表头不会被当成星期列`() {
        // 「第一节」里含「一」，收紧前会被认成星期一，整张表错位
        val html = page(
            """
            <table>
              <tr><th>第一节</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th></tr>
              <tr><td>第1-2节</td>
                  <td>高数<br>李四<br>1-16周<br>天山堂C102</td>
                  <td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td><td>&nbsp;</td></tr>
            </table>
            """.trimIndent(),
        )
        val session = parsed(html).single().sessions.single()
        assertEquals(DayOfWeek.MONDAY, session.dayOfWeek)
    }
}
