package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.DayOfWeek

/**
 * 兰大课表页面解析。
 *
 * 刻意**不**按固定的行列位置取值，而是：
 * 1. 找出哪张表的表头含有星期（≥5 天）——页面上还有别的表格；
 * 2. 用 rowspan 还原成虚拟网格，一门连排两小节的课就是一个 rowspan=2 的格子；
 * 3. 格子里的几行文本按**特征**分类（哪行像周次、哪行像教室），而不是按顺序。
 *
 * 这么写是因为教务页面改版通常只动列顺序和样式，很少改这些特征；
 * 按位置取值的解析器改一次版就全废。
 *
 * ⚠ 这套规则照青果教务系统的通用结构写，**尚未拿真实登录态验证过**
 *   （没有账号，未登录时所有路径都 302 到登录页，看不到真实 HTML）。
 *   第一次真机登录后用设置里的「解析诊断」核对一次，见 README。
 */
object LzuScheduleParser {

    sealed interface Outcome {
        data class Parsed(val courses: List<NormalizedCourse>) : Outcome

        /** 页面确实是课表，但这个学期没有课——正常情况，不是失败。 */
        data object NoCourses : Outcome

        /** 页面根本不像课表：多半被跳到登录页，或者学校改版了。 */
        data class NotASchedule(val reason: String) : Outcome
    }

    fun parse(html: String): Outcome {
        val doc = Jsoup.parse(html)
        if (looksLikeLoginPage(doc)) return Outcome.NotASchedule("落到了登录页，会话可能已失效")

        val table = findScheduleTable(doc)
            ?: return Outcome.NotASchedule("页面里没有找到含星期表头的课表表格")

        val dayColumns = readDayColumns(table)
        if (dayColumns.size < MIN_DAY_COLUMNS) {
            return Outcome.NotASchedule("表头里只认出 " + dayColumns.size + " 个星期列")
        }

        val cells = readGrid(table, dayColumns)
        if (cells.isEmpty()) return Outcome.NoCourses

        val byName = LinkedHashMap<String, MutableList<NormalizedSession>>()
        for (cell in cells) {
            for (entry in splitEntries(cell.lines)) {
                byName.getOrPut(entry.name) { mutableListOf() } += NormalizedSession(
                    sourceSessionId = null,
                    dayOfWeek = cell.day,
                    startPeriod = cell.startPeriod,
                    endPeriod = cell.endPeriod,
                    weeks = entry.weeks,
                    teacher = entry.teacher,
                    location = entry.location,
                )
            }
        }
        if (byName.isEmpty()) return Outcome.NoCourses

        return Outcome.Parsed(
            byName.map { (name, sessions) ->
                // 这套页面拿不到稳定的课程/排课 ID，跨次匹配交给 DiffEngine 的相似度打分。
                NormalizedCourse(sourceCourseId = null, officialName = name, sessions = sessions)
            },
        )
    }

    // ── 找表 ────────────────────────────────────────────────

    private fun looksLikeLoginPage(doc: Document): Boolean {
        val title = doc.title()
        if (title.contains("统一身份认证") || title.contains("登录")) return true
        return doc.select("input[type=password]").isNotEmpty()
    }

    private fun findScheduleTable(doc: Document): Element? =
        doc.select("table")
            .map { it to countDayHeaders(it) }
            .filter { it.second >= MIN_DAY_COLUMNS }
            .maxByOrNull { it.second }
            ?.first

    private fun countDayHeaders(table: Element): Int =
        headerRowOf(table)?.select("th, td")?.count { dayOf(it.text()) != null } ?: 0

    private fun headerRowOf(table: Element): Element? = table.select("tr").firstOrNull()

    /** 表头里第几列对应星期几。 */
    private fun readDayColumns(table: Element): Map<Int, DayOfWeek> {
        val headerRow = headerRowOf(table) ?: return emptyMap()
        val out = LinkedHashMap<Int, DayOfWeek>()
        headerRow.select("th, td").forEachIndexed { index, cell ->
            dayOf(cell.text())?.let { out[index] = it }
        }
        return out
    }

    /**
     * 表头文本 → 星期几。刻意收紧：去掉「星期/周/礼拜」前缀后必须只剩一个字，
     * 否则「第一节」这种行首标题会被当成周一，整张表就错位了。
     */
    private fun dayOf(text: String): DayOfWeek? {
        val t = text.trim().replace(NBSP, ' ').replace(" ", "")
        if (t.isEmpty() || t.length > 6) return null
        val stripped = t.removePrefix("星期").removePrefix("礼拜").removePrefix("周")
        if (stripped.length == 1) CN_DAYS[stripped]?.let { return it }
        for ((token, day) in EN_DAYS) {
            if (t.startsWith(token, ignoreCase = true)) return day
        }
        return null
    }

    // ── 还原网格 ────────────────────────────────────────────

    private data class GridCell(
        val day: DayOfWeek,
        val startPeriod: Int,
        val endPeriod: Int,
        val lines: List<String>,
    )

    /**
     * 按 rowspan 还原成虚拟网格。occupied[列] = 还要被上面那个格子占几行，
     * 否则跨小节的课会把它右边的列整体错位一格。
     */
    private fun readGrid(table: Element, dayColumns: Map<Int, DayOfWeek>): List<GridCell> {
        val rows = table.select("tr").drop(1)
        val out = mutableListOf<GridCell>()
        val occupied = HashMap<Int, Int>()
        var rowPeriod = 0

        for (row in rows) {
            val cells = row.select("th, td")
            if (cells.isEmpty()) continue

            var column = 0
            var periodsHere: IntRange? = null

            fun skipOccupied() {
                while ((occupied[column] ?: 0) > 0) {
                    occupied[column] = occupied.getValue(column) - 1
                    column++
                }
            }

            skipOccupied()
            for (cell in cells) {
                val day = dayColumns[column]
                if (day == null) {
                    // 非星期列：多半是节次表头，从里面取节次号
                    if (periodsHere == null) periodsHere = parsePeriods(cell.text())
                } else {
                    val span = cell.attr("rowspan").toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val lines = cellLines(cell)
                    if (lines.isNotEmpty()) {
                        val start = periodsHere?.first ?: (rowPeriod + 1)
                        val rowLast = periodsHere?.last ?: start
                        // 一行本身占几节（兰大常见是一行两小节），rowspan 才好换算成节次
                        val periodsPerRow = rowLast - start + 1
                        val end = rowLast + (span - 1) * periodsPerRow
                        out += GridCell(day, start, maxOf(start, end), lines)
                    }
                    if (span > 1) occupied[column] = span - 1
                }
                column++
                skipOccupied()
            }
            rowPeriod = periodsHere?.last ?: (rowPeriod + 1)
        }
        return out
    }

    /**
     * 行首的节次说明。支持「第1节」「1」「1-2节」「一、二节」。
     * 认不出返回 null，由行序兜底。
     */
    private fun parsePeriods(text: String): IntRange? {
        val nums = NUMBER.findAll(text).mapNotNull { it.value.toIntOrNull() }
        val fromCn = CN_PERIOD.findAll(text).mapNotNull { CN_DIGITS[it.value] }
        val all = (nums + fromCn).filter { it in 1..MAX_PERIOD }.toList()
        if (all.isEmpty()) return null
        return all.min()..all.max()
    }

    /**
     * 一个格子里的若干行。先把 br / hr / 段落收尾换成真换行再取文本——
     * Jsoup 的 text() 会把换行压成空格，那样课名和教师就粘一起了。
     */
    private fun cellLines(cell: Element): List<String> {
        val withBreaks = cell.html()
            .replace(BR, LINE_BREAK)
            .replace(HR, LINE_BREAK)
            .replace(BLOCK_END, LINE_BREAK)
        return Jsoup.parse(withBreaks).wholeText()
            .split('\n')
            .map { it.replace(NBSP, ' ').trim() }
            .filter { it.isNotEmpty() }
    }

    // ── 一格里可能有好几门课 ────────────────────────────────

    private data class Entry(
        val name: String,
        val teacher: String?,
        val location: String?,
        val weeks: WeekSet,
    )

    /**
     * 单双周共用一格时，一个格子里会有两门课。
     * 判据：已经收到过周次之后，又冒出一行不像教师/教室/周次的文本，那就是下一门课的课名。
     */
    private fun splitEntries(lines: List<String>): List<Entry> {
        val entries = mutableListOf<Entry>()
        var name: String? = null
        var teacher: String? = null
        var location: String? = null
        var weeks: WeekSet? = null

        fun flush() {
            val n = name?.takeIf { it.isNotBlank() }
            if (n != null) {
                entries += Entry(n, teacher, location, weeks ?: WeekSet.range(1, DEFAULT_TOTAL_WEEKS))
            }
            name = null
            teacher = null
            location = null
            weeks = null
        }

        for (line in lines) {
            // 这一行能不能填进当前这门课还空着的位置
            val fillsSlot = isWeeks(line) ||
                name == null ||
                (location == null && isLocation(line)) ||
                (teacher == null && isTeacher(line))
            // 填不进、而当前这门课已经有名字和周次了，那它就是同格第二门课的课名
            if (!fillsSlot && name != null && weeks != null) flush()

            when {
                isWeeks(line) -> weeks = parseWeeks(line)
                name == null -> name = line
                location == null && isLocation(line) -> location = line
                teacher == null && isTeacher(line) -> teacher = line
                location == null -> location = line
                else -> Unit
            }
        }
        flush()
        return entries
    }

    private fun isWeeks(line: String): Boolean =
        (line.contains('周') && NUMBER.containsMatchIn(line)) ||
            line.contains("单周") || line.contains("双周")

    private fun isLocation(line: String): Boolean =
        LOCATION_KEYWORD.containsMatchIn(line) || ROOM_CODE.matches(line.trim())

    private fun isTeacher(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty() || t.length > MAX_TEACHER_LENGTH) return false
        if (NUMBER.containsMatchIn(t)) return false
        return !LOCATION_KEYWORD.containsMatchIn(t)
    }

    /**
     * 周次文本 → [WeekSet]。支持「1-16周」「1-16周(单)」「单周」「1-3,5,7-9周」。
     */
    fun parseWeeks(text: String): WeekSet {
        val odd = text.contains('单')
        val even = text.contains('双')
        val cleaned = text
            .replace(PAREN_GROUP, "")
            .replace("周", "")
            .replace("单", "")
            .replace("双", "")
        var set = WeekSet.parse(cleaned)
        if (set.isEmpty) set = WeekSet.range(1, DEFAULT_TOTAL_WEEKS)
        if (odd && !even) set = WeekSet.of(set.toList().filter { it % 2 == 1 })
        if (even && !odd) set = WeekSet.of(set.toList().filter { it % 2 == 0 })
        return set
    }

    private const val MIN_DAY_COLUMNS = 5
    private const val MAX_PERIOD = 20
    private const val MAX_TEACHER_LENGTH = 12
    private const val DEFAULT_TOTAL_WEEKS = 16
    private const val NBSP = ' '
    private const val LINE_BREAK = "\n"

    private val BR = Regex("(?i)<br\\s*/?>")
    private val HR = Regex("(?i)<hr\\s*/?>")
    private val BLOCK_END = Regex("(?i)</(p|div|li)>")
    private val NUMBER = Regex("\\d+")
    private val CN_PERIOD = Regex("[一二三四五六七八九十]")
    private val PAREN_GROUP = Regex("[（(][^）)]*[）)]")
    // 不要往里加「体育」这种既是地点又是课名的词：「体育选修」会被当成教室，
    // 同格的第二门课就永远拆不出来了。
    private val LOCATION_KEYWORD = Regex("楼|堂|馆|教室|实验室|机房|中心|校区|操场")
    private val ROOM_CODE = Regex("[A-Za-z]?\\d{3,4}[A-Za-z]?")

    private val CN_DIGITS = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
    )

    private val CN_DAYS = mapOf(
        "一" to DayOfWeek.MONDAY,
        "二" to DayOfWeek.TUESDAY,
        "三" to DayOfWeek.WEDNESDAY,
        "四" to DayOfWeek.THURSDAY,
        "五" to DayOfWeek.FRIDAY,
        "六" to DayOfWeek.SATURDAY,
        "日" to DayOfWeek.SUNDAY,
        "天" to DayOfWeek.SUNDAY,
    )

    private val EN_DAYS = listOf(
        "Mon" to DayOfWeek.MONDAY,
        "Tue" to DayOfWeek.TUESDAY,
        "Wed" to DayOfWeek.WEDNESDAY,
        "Thu" to DayOfWeek.THURSDAY,
        "Fri" to DayOfWeek.FRIDAY,
        "Sat" to DayOfWeek.SATURDAY,
        "Sun" to DayOfWeek.SUNDAY,
    )
}
