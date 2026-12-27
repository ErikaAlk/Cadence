package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.EnumSet
import java.util.Locale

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

        /** 已找到课表时，保留该页供诊断，停止继续寻找入口。 */
        data class NotASchedule(
            val reason: String,
            val tableFound: Boolean = false,
            val loginRequired: Boolean = false,
        ) : Outcome
    }

    fun parse(html: String): Outcome = parse(Jsoup.parse(html))

    internal fun parse(doc: Document): Outcome {
        val title = doc.title()
        loginPage(doc, title)?.let { return it }
        if (LzuProvider.ScheduleLabels.isOtherSchedule(title.filterNot(Char::isWhitespace))) {
            return Outcome.NotASchedule("网页标题指向其他课表")
        }

        var excluded = false
        fun eligible(table: ScheduleTable): Boolean {
            if (table.captions.none(LzuProvider.ScheduleLabels::isOtherSchedule)) return true
            excluded = true
            return false
        }
        // 编号也可能只标在历史表上。明确排除它之后，仍需核对同页其他表的学期。
        val (marked, other) = doc.getElementsByTag("table").partition { it.id() == "timetable" }
        val candidates = marked.asSequence().map { ScheduleTable(it, personal = true) }
            .filter(::eligible).ifEmpty {
                other.asSequence().map { ScheduleTable(it, personal = false) }.filter {
                    it.dayColumns.size >= MIN_DAY_COLUMNS && it.hasPeriodColumn() && eligible(it)
                }
            }
        var selected: ScheduleTable? = null
        for (candidate in candidates) {
            if (selected != null) return Outcome.NotASchedule("页面包含多张课表，无法确定个人课表", tableFound = true)
            selected = candidate
        }
        val table = selected ?: return Outcome.NotASchedule(
            if (excluded) "表格标题指向其他课表" else "页面里没有找到含星期和节次的课表表格",
        )
        if (excluded && table.captions.none(LzuProvider.ScheduleLabels::isCurrentSchedule)) {
            return Outcome.NotASchedule("页面包含多张课表，无法确定本学期课表", tableFound = true)
        }

        val headers = table.headers
        if (headers.any { it.hasMergedSpan("colspan") || it.hasMergedSpan("rowspan") }) {
            return Outcome.NotASchedule("课表表头跨越多行或多列，无法确定上课日期", tableFound = true)
        }
        val dayColumns = table.dayColumns
        if (dayColumns.size < MIN_DAY_COLUMNS || dayColumns.values.toSet().size != dayColumns.size ||
            dayColumns.keys.first() > 1 || dayColumns.keys.first() + dayColumns.size != headers.size
        ) {
            return Outcome.NotASchedule("课表星期列缺失或重复", tableFound = true)
        }
        if (table.personal && !table.hasPeriodColumn()) {
            return Outcome.NotASchedule("个人课表缺少节次列", tableFound = true)
        }

        val cells = when (val grid = readGrid(table.rows, dayColumns)) {
            null -> return Outcome.NotASchedule("课表缺少有效节次行或星期列不完整", tableFound = true)
            is Grid.NoonCourse -> {
                val day = grid.day.getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE)
                return Outcome.NotASchedule("${day}中午课程尚未配置作息", tableFound = true)
            }
            is Grid.Valid -> grid.cells
        }
        if (cells.isEmpty()) return Outcome.NoCourses

        val byName = LinkedHashMap<String, MutableList<NormalizedSession>>()
        val weeksByText = mutableMapOf<String, WeekSet>()
        for (cell in cells) {
            var hasCourse = false
            for (lines in cell.groups) {
                if (lines.all(::isNoise)) continue
                val entries = splitEntries(lines, weeksByText)
                    ?: return Outcome.NotASchedule("${cell.label()}的课程周次无效", tableFound = true)
                if (entries.isEmpty()) return Outcome.NotASchedule("${cell.label()}的课程无法识别", tableFound = true)
                for (entry in entries) {
                    if (entry.name.isBlank() || entry.name.equals("null", ignoreCase = true)) {
                        return Outcome.NotASchedule("${cell.label()}缺少课程名称", tableFound = true)
                    }
                    val sessions = byName.getOrPut(entry.name) { mutableListOf() }
                    for (range in cell.periods) sessions += NormalizedSession(
                        sourceSessionId = null,
                        dayOfWeek = cell.day,
                        startPeriod = range.first,
                        endPeriod = range.last,
                        weeks = entry.weeks,
                        teacher = entry.teacher,
                        location = entry.location,
                    )
                }
                hasCourse = true
            }
            if (!hasCourse) return Outcome.NotASchedule("${cell.label()}缺少课程信息", tableFound = true)
        }

        return Outcome.Parsed(
            byName.map { (name, sessions) ->
                // 这套页面拿不到稳定的课程/排课 ID，跨次匹配交给 DiffEngine 的相似度打分。
                NormalizedCourse(
                    sourceCourseId = null,
                    officialName = name,
                    sessions = normalizeSessions(sessions),
                )
            },
        )
    }

    /**
     * 同一天、同一节次、同地点同教师，只是周次不同——合成一条，周次取并集。
     *
     * 教务按"排课记录"逐条列：形势与政策(1) 在周四 3-4 节那一格里写了两段，
     * 一段第9周、一段第11周。照搬会在同一格画两个窄块，挤得看不清，
     * 而这两段本来就是同一门课的同一个时段。
     *
     * 地点或教师不一样就**不合**——那是真的两次不同安排。
     */
    internal fun normalizeSessions(sessions: Collection<NormalizedSession>): List<NormalizedSession> {
        if (sessions.size < 2) return sessions.toList()
        // 每个星期几只排一次时，没有同一时段可供合并。
        if (sessions.size <= 7) {
            val days = EnumSet.noneOf(DayOfWeek::class.java)
            if (sessions.all { days.add(it.dayOfWeek) }) return sessions.sortedBy { it.dayOfWeek }
        }
        val slots = mergeSameSlot(sessions)
        if (slots.size == 1) return slots
        return mergePeriodsAndWeeks(slots)
    }

    private fun mergeAcrossWeeks(sessions: List<NormalizedSession>): List<NormalizedSession> {
        // 同星期、同周次的重叠和连排已合并，只有同一天出现不同周次才需要逐节比较。
        if ((1 until sessions.size).none { index ->
                val previous = sessions[index - 1]
                val current = sessions[index]
                previous.dayOfWeek == current.dayOfWeek && previous.weeks != current.weeks
            }) return sessions
        val groups = sessions.groupBy { Triple(it.dayOfWeek, it.teacher, it.location) }
        val replacements = mutableMapOf<NormalizedSession, List<NormalizedSession>>()
        for (group in groups.values.asSequence().flatMap(::continuousBlocks)) {
            val occupied = mutableMapOf<Int, WeekSet>()
            var needsMerge = false
            for (session in group) {
                // 同组按起始节次排序，前一节有共同上课周时也构成连排。
                val previous = session.startPeriod - 1
                if (previous !in LzuPeriods.longBreaksAfter &&
                    ((occupied[previous] ?: WeekSet.EMPTY) intersect session.weeks).isNotEmpty
                ) needsMerge = true
                for (period in session.startPeriod..session.endPeriod) {
                    val weeks = occupied[period] ?: WeekSet.EMPTY
                    if ((weeks intersect session.weeks).isNotEmpty) needsMerge = true
                    occupied[period] = weeks + session.weeks
                }
            }
            if (!needsMerge) continue
            // 只有原记录明确跨过午休或晚饭时，才在对应周次连接两侧课时。
            val acrossBreak = LzuPeriods.longBreaksAfter.associateWith { period ->
                group.fold(WeekSet.EMPTY) { total, session ->
                    if (period in session.startPeriod until session.endPeriod) total + session.weeks else total
                }
            }
            // 同时段可能已经合并了多个周段，个人修改需要匹配最初的分段。
            val original = group.flatMap { it.beforeWeekMerge.ifEmpty { listOf(it) } }
            val merged = mutableListOf<NormalizedSession>()
            for ((start, weeks) in occupied) {
                // 前一节没有课的周次从这里开始，逐节分出结束的周次。
                var ongoing = weeks - (acrossBreak[start - 1] ?: occupied[start - 1] ?: WeekSet.EMPTY)
                var end = start
                while (ongoing.isNotEmpty) {
                    val next = acrossBreak[end] ?: occupied[end + 1] ?: WeekSet.EMPTY
                    val ending = ongoing - next
                    if (ending.isNotEmpty) {
                        merged += group.first().copy(
                            startPeriod = start, endPeriod = end, weeks = ending,
                            originalPeriods = emptyList(), beforeWeekMerge = original,
                        )
                    }
                    ongoing = ongoing intersect next
                    end++
                }
            }
            group.forEach { replacements[it] = emptyList() }
            replacements[group.first()] = merged.sortedWith(compareBy({ it.weeks.firstWeek() }, { it.startPeriod }))
        }
        return if (replacements.isEmpty()) sessions else sessions.flatMap { replacements[it] ?: listOf(it) }
    }

    // 独立时段分别保留原排课，恢复某一段的个人修改时只拆分它所在的连排。
    private fun continuousBlocks(sessions: List<NormalizedSession>): List<List<NormalizedSession>> {
        if (sessions.size < 2 || sessions.all { it.weeks == sessions.first().weeks }) return emptyList()
        val sorted = sessions.sortedBy { it.startPeriod }
        val blocks = mutableListOf<List<NormalizedSession>>()
        var start = 0
        var endPeriod = sorted.first().endPeriod
        for (index in 1 until sorted.size) {
            val session = sorted[index]
            if (session.startPeriod > endPeriod + 1 ||
                session.startPeriod == endPeriod + 1 && endPeriod in LzuPeriods.longBreaksAfter
            ) {
                if (index - start > 1) blocks += sorted.subList(start, index)
                start = index
            }
            endPeriod = maxOf(endPeriod, session.endPeriod)
        }
        if (sorted.size - start > 1) blocks += sorted.subList(start, sorted.size)
        return blocks
    }

    private data class Slot(
        val day: DayOfWeek,
        val start: Int,
        val end: Int,
        val teacher: String?,
        val location: String?,
    )

    private fun mergeSameSlot(sessions: Collection<NormalizedSession>): List<NormalizedSession> {
        val bySlot = sessions.groupBy { Slot(it.dayOfWeek, it.startPeriod, it.endPeriod, it.teacher, it.location) }
        return bySlot.values.map { group ->
            val first = group.first()
            if (group.size == 1) return@map first
            val parts = group.distinctBy { it.weeks }
            if (parts.size == 1) return@map first
            val weeks = parts.fold(WeekSet.EMPTY) { total, part -> total + part.weeks }
            val disjoint = parts.sumOf { it.weeks.count } == weeks.count
            val segments = if (disjoint) parts else {
                // 按原记录的交集拆出互不重叠的周段，便于同步时还原个人修改。
                val ranges = mutableListOf(weeks)
                for (part in parts) {
                    for (index in ranges.indices) {
                        val range = ranges[index]
                        val shared = range intersect part.weeks
                        if (shared.isEmpty || shared == range) continue
                        ranges[index] = shared
                        ranges += range - shared
                    }
                }
                ranges.sortedBy { it.firstWeek() }.map { first.copy(weeks = it) }
            }
            first.copy(weeks = weeks, beforeWeekMerge = segments)
        }
    }

    /**
     * 大节课表把连排的两小节写成**两行**（没有 rowspan），同一堂课于是被读成
     * 「第1节」「第2节」两条。相邻或重叠且其余字段都一样的合并回一条，
     * 否则课表画成两块、提醒也会响两遍。
     */
    private fun mergePeriodsAndWeeks(sessions: List<NormalizedSession>): List<NormalizedSession> {
        // 周次要参与排序：同一格里单双周两门课时，(3节,第9周) 和 (4节,第9周)
        // 得挨在一起才合得上，否则会剩下四条各一节的碎片。
        val sorted = sessions.sortedWith(
            compareBy<NormalizedSession>({ it.dayOfWeek }, { it.weeks.bits }, { it.teacher }, { it.location }, { it.startPeriod })
                .thenByDescending { it.endPeriod },
        )
        // 已按星期排序，每天只有一次课时无需检查连排或跨周重叠。
        if ((1 until sorted.size).none { sorted[it - 1].dayOfWeek == sorted[it].dayOfWeek }) return sorted
        // 先还原各自的连排时段，重叠时保留这些边界，供同步匹配已有的个人修改。
        return mergeAcrossWeeks(mergePeriods(sorted, combineOverlaps = false))
    }

    private fun mergePeriods(sorted: List<NormalizedSession>, combineOverlaps: Boolean): List<NormalizedSession> {
        val out = mutableListOf<NormalizedSession>()
        var extending = false
        var needsOverlapPass = false
        for (s in sorted) {
            val last = out.lastOrNull()
            val sameGroup = last != null &&
                last.dayOfWeek == s.dayOfWeek &&
                last.weeks == s.weeks &&
                last.teacher == s.teacher &&
                last.location == s.location
            val overlaps = sameGroup && s.startPeriod <= last.endPeriod
            if (overlaps && !combineOverlaps) needsOverlapPass = true
            val continues = sameGroup && (combineOverlaps && overlaps ||
                s.startPeriod == last.endPeriod + 1 && last.endPeriod !in LzuPeriods.longBreaksAfter)
            if (continues) {
                // 同一起点的整段排在前面。后面的分段恰好拼回整段时，保留原节次和周段。
                if (last.startPeriod == s.startPeriod && last.endPeriod == s.endPeriod && s.originalPeriods.isNotEmpty()) {
                    out[out.lastIndex] = if (s.beforeWeekMerge.isEmpty() && last.beforeWeekMerge.isNotEmpty()) {
                        s.copy(beforeWeekMerge = last.beforeWeekMerge.map { it.copy(originalPeriods = s.originalPeriods) })
                    } else s
                    extending = false
                    continue
                }
                // 完全落在连排内的重复记录不能抹掉先前的分段。
                val contained = s.endPeriod <= last.endPeriod
                val previous = if (extending || contained && last.originalPeriods.isNotEmpty()) {
                    last.originalPeriods
                } else listOf(last.startPeriod..last.endPeriod)
                val original = previous + listOf(s.startPeriod..s.endPeriod)
                val end = maxOf(last.endPeriod, s.endPeriod)
                val left = last.beforeWeekMerge
                val right = s.beforeWeekMerge
                val parts = when {
                    left.isEmpty() && right.isEmpty() -> emptyList()
                    contained && right.isEmpty() -> left
                    left.all { it.startPeriod == last.startPeriod && it.endPeriod == last.endPeriod } &&
                        right.all { it.startPeriod == s.startPeriod && it.endPeriod == s.endPeriod } &&
                        left.map { it.weeks }.toSet() == right.map { it.weeks }.toSet() ->
                        left.map { it.copy(endPeriod = end, originalPeriods = original) }
                    // 连排两侧按不同周次分段，分别保存原来的时段和周次。
                    s.startPeriod == last.endPeriod + 1 -> left.ifEmpty { listOf(last) } + right.ifEmpty { listOf(s) }
                    else -> emptyList()
                }
                out[out.lastIndex] = last.copy(endPeriod = end, originalPeriods = original, beforeWeekMerge = parts)
            } else {
                out += s
            }
            extending = continues
        }
        return if (needsOverlapPass) mergePeriods(out, combineOverlaps = true) else out
    }

    // ── 找表 ────────────────────────────────────────────────

    private fun loginPage(doc: Document, title: String): Outcome.NotASchedule? {
        val loginTitle = "统一身份认证" in title || "登录" in title
        val password = doc.selectFirst("input[type=password]")
        if (!loginTitle && password == null) return null
        val confirmed = loginTitle && "密码" !in title && password?.closest("form") != null
        return Outcome.NotASchedule("落到了登录页，会话可能已失效", loginRequired = confirmed)
    }

    private class ScheduleTable(private val element: Element, val personal: Boolean) {
        val captions get() = element.children().asSequence().filter { it.normalName() == "caption" }
            .map { it.text().filterNot(Char::isWhitespace) }
        private val allRows = directRows(element)
        val headers = allRows.firstOrNull()?.let(::directCells).orEmpty()
        val dayColumns = readDayColumns(headers)
        val rows = if (allRows.isEmpty()) emptyList() else allRows.subList(1, allRows.size)
    }

    // 日历也有完整的星期表头。识别出节次列后，才能把空白单元格解释为没有课程。
    private fun ScheduleTable.hasPeriodColumn(): Boolean {
        if (0 in dayColumns) return false
        val header = headers.first().text()
        val labeled = header.contains("节次") || header.contains("课节") ||
            (header.isBlank() && personal)
        return rows.any { row ->
            if (row.parent()?.normalName() == "tfoot") return@any false
            val label = directCells(row).firstOrNull()?.text()?.trim() ?: return@any false
            PERIOD_TOKEN.containsMatchIn(label) ||
                ((labeled || CLOCK.containsMatchIn(label)) && parsePeriods(label) != null)
        }
    }

    /**
     * 只要这张表**自己的**行，不要嵌套表格里的。
     *
     * 页面是 `<table class="content_tab">` 套着 `<table id="timetable">`，
     * 而 Jsoup 的 `select("tr")` 是**递归**的：外层表格于是也"看得见"星期表头，
     * 排在前面还会被优先选中；再加上 `select("th, td")` 同样递归，
     * 外层那几个单元格把列索引整体顶偏 3 列——课全排错天，表头行还被当成数据行
     * 读出「周四」「周五」这种课名（v0.1.8 就是这么错的）。
     */
    private fun directRows(table: Element): List<Element> =
        table.children().flatMap { child ->
            when (child.normalName()) {
                "tr" -> listOf(child)
                "thead", "tbody", "tfoot" ->
                    child.children().filter { it.normalName() == "tr" }
                else -> emptyList()
            }
        }

    private fun directCells(row: Element): List<Element> =
        row.children().filter { it.normalName() == "th" || it.normalName() == "td" }

    private fun Element.hasMergedSpan(attribute: String) =
        hasAttr(attribute) && attr(attribute).trim().toIntOrNull() != 1

    /** 表头里第几列对应星期几。 */
    private fun readDayColumns(headers: List<Element>): Map<Int, DayOfWeek> {
        val out = LinkedHashMap<Int, DayOfWeek>()
        headers.forEachIndexed { index, cell ->
            dayOf(cell.text())?.let { out[index] = it }
        }
        return out
    }

    /**
     * 表头文本 → 星期几。刻意收紧：去掉「星期/周/礼拜」前缀后必须只剩一个字，
     * 否则「第一节」这种行首标题会被当成周一，整张表就错位了。
     */
    private fun dayOf(text: String): DayOfWeek? {
        val t = text.filterNot(Char::isWhitespace)
        if (t.isEmpty() || t.length > 10) return null
        if (t.length == 1) return CN_DAYS[t]
        val stripped = when {
            t.startsWith("星期") || t.startsWith("礼拜") -> t.drop(2)
            t.startsWith("周") -> t.drop(1)
            else -> return EN_DAYS[t.removeSuffix(".").uppercase(Locale.ROOT)]
        }
        val day = stripped.singleOrNull() ?: return null
        return CN_DAYS[stripped] ?: day.digitToIntOrNull()?.takeIf { it in 1..7 }?.let(DayOfWeek::of)
    }

    // ── 还原网格 ────────────────────────────────────────────

    private sealed interface Grid {
        data class Valid(val cells: List<GridCell>) : Grid
        data class NoonCourse(val day: DayOfWeek) : Grid
    }

    private data class GridCell(
        val day: DayOfWeek,
        val periods: List<IntRange>,
        val groups: List<List<String>>,
    ) {
        fun label(): String {
            val dayName = day.getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE)
            val numbers = periods.joinToString("、") { if (it.first == it.last) "${it.first}" else "${it.first}至${it.last}" }
            return "${dayName}第${numbers}节"
        }
    }

    private fun isPeriodLabel(text: String): Boolean {
        val label = text.replace(CLOCK_SPAN, " ").trim()
        return PERIOD_TOKEN.matches(label) || PERIOD_RANGE.matches(label.removePrefix("第").trimStart())
    }

    /**
     * 按 rowspan 还原成虚拟网格。occupied[列] = 还要被上面那个格子占几行，
     * 否则跨小节的课会把它右边的列整体错位一格。
     */
    private fun readGrid(rows: List<Element>, dayColumns: Map<Int, DayOfWeek>): Grid? {
        val out = mutableListOf<GridCell>()
        val occupied = HashMap<Int, Int>()
        val spanning = HashMap<Int, Int>()
        var rowPeriod = 0
        val lastDayColumn = dayColumns.keys.max()

        for (row in rows) {
            if (row.parent()?.normalName() == "tfoot") continue
            val cells = directCells(row)
            // 空行和整行说明也占用表格行，不能让上面的跨行单元格延伸到后面的课程。
            val fullRow = cells.singleOrNull()?.takeIf { (it.attr("colspan").trim().toIntOrNull() ?: 1) > lastDayColumn }
            if (cells.isEmpty() || fullRow != null) {
                if (occupied.values.any { it > 0 }) return null
                if (fullRow != null) {
                    if (fullRow.hasMergedSpan("rowspan") || isPeriodLabel(fullRow.text())) return null
                    for (lines in cellGroups(fullRow)) {
                        if (isPeriodLabel(lines.first())) return null
                        if (lines.any(COURSE_TITLE::matches) && lines.any(::isWeeks)) return null
                    }
                }
                continue
            }

            var column = 0
            var periodsHere: List<IntRange>? = null
            fun rowPeriods() = periodsHere ?: listOf((rowPeriod + 1)..(rowPeriod + 1))
            var noon = false
            var continued = false

            fun skipOccupied() {
                while ((occupied[column] ?: 0) > 0) {
                    spanning[column]?.let { index ->
                        continued = true
                        out[index] = out[index].copy(periods = out[index].periods + rowPeriods())
                    }
                    occupied[column] = occupied.getValue(column) - 1
                    if (occupied[column] == 0) spanning.remove(column)
                    column++
                }
            }

            skipOccupied()
            for (cell in cells) {
                val day = dayColumns[column]
                val width = if (cell.hasAttr("colspan")) {
                    cell.attr("colspan").trim().toIntOrNull()?.takeIf { it in 1..(lastDayColumn - column + 1) }
                        ?: return null
                } else 1
                if (day == null) {
                    if (width != 1 || cell.hasMergedSpan("rowspan")) return null
                    // 非星期列：多半是节次表头，从里面取节次号
                    val label = cell.text()
                    if (label.contains("中午")) noon = true
                    if (periodsHere == null) periodsHere = parsePeriods(label)
                } else {
                    val span = if (cell.hasAttr("rowspan")) {
                        cell.attr("rowspan").trim().toIntOrNull()?.takeIf { it in 1..rows.size } ?: return null
                    } else 1
                    val content = if (cell.hasText()) cellGroups(cell) else emptyList()
                    if (noon && content.any { lines ->
                            lines.any { COURSE_TITLE.matches(it) || isWeeks(it) || isWeekRange(it) }
                        }) {
                        return if (width == 1) Grid.NoonCourse(day) else null
                    }
                    val groups = if (noon) emptyList() else content
                    // 合并的空白格可跨多个星期。有课的格子必须能确定唯一的上课日。
                    if (width > 1 && groups.isNotEmpty()) return null
                    for (index in column until column + width) {
                        if ((occupied[index] ?: 0) > 0) return null
                        if (span > 1) occupied[index] = span - 1
                    }
                    if (groups.isNotEmpty()) {
                        // 跨行课程只追加实际列出的节次。
                        if (span > 1) spanning[column] = out.size
                        out += GridCell(day, rowPeriods(), groups)
                    }
                }
                column += width
                skipOccupied()
            }
            if (noon) {
                if (continued) return null
                continue
            }
            if (column != lastDayColumn + 1) return null
            // 空行同样决定整张表是否可信，跨行排课也不能补出页面缺失的节次。
            val periods = rowPeriods()
            if (periods.any { it.isEmpty() || LzuPeriods.schedule[it.first] == null || LzuPeriods.schedule[it.last] == null }) return null
            if (continued && periods.first().first != rowPeriod + 1) return null
            rowPeriod = periods.last().last
        }
        return if (rowPeriod > 0 && occupied.values.none { it > 0 }) Grid.Valid(out) else null
    }

    /**
     * 行首的节次说明。支持「第1节」「1」「1-2节」「一、二节」。
     * 未标节次时按行序推算，明确标注但内容损坏时拒绝导入。
     *
     * ⚠ 大节课表里这一格长这样：「第1节 08:30 ⋮ 09:15」。
     * **必须先把时间抠掉**，否则 08 / 30 / 09 / 15 全被当成节次号，
     * 一行直接变成「1-15 节」，整张表跟着废掉。
     */
    private fun parsePeriods(text: String): List<IntRange>? {
        val t = text.replace(CLOCK_SPAN, " ")
        // 「中午1节」「中午2节」在兰大作息里没有对应编号，交给上层跳过
        if (t.contains("中午")) return null

        if (DECIMAL_NUMBER.containsMatchIn(t)) return listOf(IntRange.EMPTY)
        val labeled = '节' in t
        val listed = LIST_SIGN_REGEX.containsMatchIn(t)
        if (listed) {
            for (item in t.split(LIST_SIGN_REGEX)) {
                val valid = if (labeled) PERIOD_NUMBER.containsMatchIn(item)
                    else PERIOD_RANGE.matches(item.trim().removePrefix("第").trimStart())
                if (!valid) return listOf(IntRange.EMPTY)
            }
        } else if (!labeled && '第' in t && !PERIOD_RANGE.matches(t.substringAfter('第').trim())) {
            return listOf(IntRange.EMPTY)
        }

        val remainder = PERIOD_RANGE.replace(t, "")
        if (RANGE_SIGN.containsMatchIn(remainder) || (labeled && !PERIOD_NUMBER.containsMatchIn(t))) {
            return listOf(IntRange.EMPTY)
        }

        if (labeled) {
            val outside = PERIOD_TOKEN.replace(t, "")
            if ('第' in outside || '节' in outside || PERIOD_NUMBER.containsMatchIn(outside)) {
                return listOf(IntRange.EMPTY)
            }
        }
        fun number(value: String) = value.toIntOrNull() ?: CN_DIGITS[value] ?: 0
        val ranges = PERIOD_RANGE.findAll(t).map { match ->
            val start = number(match.groupValues[1])
            val end = match.groups[2]?.value?.let(::number) ?: start
            start..end
        }.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (range in ranges) {
            if (range.isEmpty()) return listOf(IntRange.EMPTY)
            val previous = merged.lastOrNull()
            // 无“节”字时，多段编号必须由列表标点分开，避免把 3X4 当成两节课。
            if (previous != null && !labeled && !listed) return listOf(IntRange.EMPTY)
            if (previous != null && range.first <= previous.last) {
                merged[merged.lastIndex] = previous.first..maxOf(previous.last, range.last)
            } else {
                merged += range
            }
        }
        return merged.ifEmpty { null }
    }

    /** 在原有 DOM 上读取文本。换行分隔字段，水平线分隔课程。 */
    private fun cellGroups(cell: Element): List<List<String>> = buildList {
        val text = StringBuilder()
        fun finishGroup() {
            val lines = text.lines().map { it.replace(NBSP, ' ').trim() }.filter { it.isNotEmpty() }
            if (lines.isNotEmpty()) add(lines)
            text.clear()
        }
        cell.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when {
                    node is TextNode -> text.append(node.wholeText)
                    node.normalName() == "hr" -> finishGroup()
                    node.normalName() == "br" || node is Element && node.isBlock -> text.append('\n')
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.isBlock) text.append('\n')
            }
        })
        finishGroup()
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
    private fun splitEntries(raw: List<String>, weeksByText: MutableMap<String, WeekSet>): List<Entry>? {
        val lines = if (raw.any { it.startsWith("单双周") || it.isWeekLabel() }) normalizeWeekLabels(raw) ?: return null else raw
        val entries = mutableListOf<Entry>()
        var name: String? = null
        var teacher: String? = null
        var location: String? = null
        var weeks: WeekSet? = null

        fun flush() {
            val n = name?.let { cleanName(it) }
            if (n != null) {
                entries += Entry(
                    n,
                    teacher?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) },
                    location?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) },
                    weeks ?: WeekSet.range(1, DEFAULT_TOTAL_WEEKS),
                )
            }
            name = null
            teacher = null
            location = null
            weeks = null
        }

        var index = 0
        while (index < lines.size) {
            var line = lines[index++]
            val weekField = if (':' in line || '：' in line) WEEK_FIELD.find(line) else null
            if (weekField != null) {
                line = line.drop(weekField.value.length).trim()
                if (!isWeeks(line) && !WEEK_EXPRESSION.matches(line.weekSpacing())) return null
            }
            if (':' in line || '：' in line) {
                val label = COURSE_FIELD.find(line)
                if (label != null) {
                    val field = label.groupValues[1]
                    val value = line.drop(label.value.length).trim().ifEmpty {
                        val next = lines.getOrNull(index)
                        if (next != null && isFieldValue(field, next) &&
                            !(field.endsWith("教师") && weeks != null && location != null &&
                                followedBySchedule(lines, index + 1))
                        ) {
                            index++
                            next
                        } else ""
                    }
                    when (field) {
                        "课程名称", "课名" -> {
                            if (name != null) flush()
                            name = value
                        }
                        "教师", "任课教师", "授课教师" -> teacher = value
                        else -> location = value
                    }
                    continue
                }
            }
            // 带书名号的课程标题可能同时含有“周”和学分数字。
            if (COURSE_TITLE.matches(line)) {
                if (name != null) flush()
                name = line
                continue
            }
            // 「讲课学时」这类是学时类型，既不是课名也不是教师。不滤掉的话：
            // 它会被当成同格下一门课的课名，真正的第二门课就跟着错位了。
            if (isNoise(line)) continue
            val next = lines.getOrNull(index)
            // 占位文字也占用一个字段，避免把同格下一门课的短标题当成教师。
            if (name != null && line.equals("null", ignoreCase = true)) {
                if (teacher == null && weeks == null && (location != null || next == null || !isTeacher(next))) {
                    teacher = line
                    continue
                }
                if (location == null) {
                    location = line
                    continue
                }
            }
            val paired = isWeekPair(line, next, explicit = weekField != null)
            val weekLine = weekField != null || paired || isWeeks(line) || CANCELLATION.containsMatchIn(line)
            // 前一门缺少教师时，短课名也像人名。后一组同时给出周次和教室才划分新课。
            if (!weekLine && name != null && weeks != null && location != null && teacher == null &&
                isTeacher(line) && followedBySchedule(lines, index)
            ) flush()
            val fillsSlot = weekLine ||
                name == null ||
                (location == null && isLocation(line)) ||
                (teacher == null && isTeacher(line))
            // 填不进、而当前这门课已经有名字和周次了，那它就是同格第二门课的课名
            if (!fillsSlot && name != null && weeks != null) flush()

            when {
                weekLine -> {
                    val start = index
                    if (paired) index++
                    index = afterExclusions(lines, index)
                    val text = if (index == start) line else lines.subList(start, index).joinToString("", prefix = line)
                    val parsed = weeksByText.getOrPut(text) { parseWeeks(text) }
                    if (parsed.isEmpty) return null
                    weeks = (weeks ?: WeekSet.EMPTY) + parsed
                }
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

    private fun isFieldValue(field: String, line: String): Boolean {
        val title = field == "课程名称" || field == "课名"
        if (COURSE_TITLE.matches(line)) return title
        if (COURSE_FIELD.containsMatchIn(line) || WEEK_FIELD.containsMatchIn(line) ||
            isWeeks(line) || isWeekRange(line) || isNoise(line)
        ) return false
        return when {
            // 明确标注课名时，“实验室安全教育”等标题也可能包含地点词。
            title -> cleanName(line).let { !isLocation(it) || !NUMBER.containsMatchIn(it) }
            field.endsWith("教师") -> isTeacher(line)
            else -> isLocation(line) || line.equals("null", ignoreCase = true)
        }
    }

    private fun afterExclusions(lines: List<String>, start: Int): Int {
        var index = start
        while (index < lines.size && EXCLUDED_WEEKS.matches(lines[index].weekSpacing())) index++
        return index
    }

    private fun followedBySchedule(lines: List<String>, index: Int): Boolean {
        val next = lines.getOrNull(index) ?: return false
        val teacher = COURSE_FIELD.find(next)?.takeIf { it.groupValues[1].endsWith("教师") }
        val weekIndex = when {
            COURSE_TITLE.matches(next) -> return false
            teacher != null -> {
                val separate = next.drop(teacher.value.length).isBlank() &&
                    lines.getOrNull(index + 1)?.let { isFieldValue("教师", it) } == true
                index + if (separate) 2 else 1
            }
            isWeeks(next) || isWeekRange(next) -> index
            isTeacher(next) -> index + 1
            else -> return false
        }
        val week = lines.getOrNull(weekIndex) ?: return false
        val roomIndex = when {
            isWeekPair(week, lines.getOrNull(weekIndex + 1)) -> weekIndex + 2
            isWeeks(week) -> weekIndex + 1
            else -> return false
        }
        val room = lines.getOrNull(afterExclusions(lines, roomIndex)) ?: return false
        val label = COURSE_FIELD.find(room)?.groupValues?.get(1) ?: return isLocation(room)
        return label.endsWith("地点") || label.endsWith("教室")
    }

    private val WEEK_MODIFIERS = setOf("单周", "双周", "全周")
    private val PARITY_FIELD = Regex("""^单双周[\s　]*[:：]""")

    private fun String.isWeekLabel() = (endsWith('：') || endsWith(':')) && WEEK_FIELD.matches(this)

    private fun normalizeWeekLabels(lines: List<String>): List<String>? {
        val result = ArrayList<String>(lines.size)
        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            if (line.isWeekLabel()) {
                val value = lines.getOrNull(index++) ?: return null
                result += line + value
                continue
            }
            val label = PARITY_FIELD.find(line)
            if (label == null) {
                result += line
                continue
            }
            val value = line.drop(label.value.length).trim().ifEmpty { lines.getOrNull(index++) ?: return null }
            val modifier = if (value.length == 1) value + "周" else value
            if (modifier !in WEEK_MODIFIERS) return null
            result += modifier
        }
        return result
    }
    private val SEPARATE_MODIFIER = Regex("""(?:[（(]\s*[单双全]周?\s*[）)]|[单双全]周\s*[:：])""")

    private fun isWeekModifier(line: String) =
        line in WEEK_MODIFIERS || SEPARATE_MODIFIER.matches(line.weekSpacing())

    private fun isWeekPair(line: String, next: String?, explicit: Boolean = false): Boolean =
        next != null && ((isWeekModifier(line) && isWeekRange(next, line.endsWith(':') || line.endsWith('：'))) ||
            (isWeekModifier(next) && isWeekRange(line, explicit)))

    private fun String.weekSpacing(): String = replace('\u3000', ' ')
    private val WEEK_FIELD = Regex("""^(?:(?:上课|教学)周次?|周次)\s*[:：]\s*""")

    private fun isWeekRange(raw: String, explicit: Boolean = false): Boolean {
        val text = raw.weekSpacing()
        val line = text.replaceFirst(WEEK_FIELD, "")
        return (explicit || line != text || '周' in line || WEEK_RANGE_SEPARATOR.containsMatchIn(line) ||
            LIST_SIGN_REGEX.containsMatchIn(line)) &&
            WEEK_EXPRESSION.matches(line) && NUMBER.containsMatchIn(line) &&
            '单' !in line && '双' !in line && '全' !in line
    }

    private fun isWeeks(line: String): Boolean =
        (line.startsWith("全周") && (MODIFIER_LABEL.matchesAt(line.weekSpacing(), 0) ||
            line.replace(PAREN_GROUP, "").trim() == "全周")) ||
        (WEEK_MARKER.containsMatchIn(line.weekSpacing()) && NUMBER.containsMatchIn(line)) ||
            line.contains("单周") || line.contains("双周")

    private fun isLocation(line: String): Boolean =
        LOCATION_KEYWORD.containsMatchIn(line) || ROOM_CODE.matches(line.trim())

    /** 一格里可能挂着好几位老师：「赵继泽,徐灿,关剑月,王云华」，按人名逐个看。 */
    private fun isTeacher(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        if (NUMBER.containsMatchIn(t)) return false
        if (LOCATION_KEYWORD.containsMatchIn(t)) return false
        val names = t.split(',', '，', '、', '/', '／', ';', '；', ' ', '　', '\t').filter { it.isNotBlank() }
        if (names.isEmpty() || names.size > MAX_TEACHERS) return false
        return names.all { it.length <= MAX_NAME_LENGTH }
    }

    /** 「讲课学时」「实验学时」这类是学时类型，不是内容。 */
    private fun isNoise(line: String): Boolean {
        if ("学时" !in line) return false
        return HOURS_NOTE.matches(line.weekSpacing()) || (NOISE.matches(line) && !isWeeks(line))
    }

    /** 课名在页面上带着尖括号和学分：`<<线性代数 I>>;3` → `线性代数 I`。 */
    private fun cleanName(raw: String): String {
        val trimmed = raw.trim()
        val withoutCredit = trimmed.substringBefore(';').substringBefore('；').trim()
        return withoutCredit
            .trimStart('<', '《', '〈')
            .trimEnd('>', '》', '〉')
            .trim()
    }

    /**
     * 周次文本 → [WeekSet]。页面上是「4-19周全周」「5-19周单周」「1-18周双周」
     * 「第9周」这几种写法。
     */
    fun parseWeeks(text: String): WeekSet {
        if ('定' in text && UNDECIDED_WEEKS.containsMatchIn(text)) return WeekSet.EMPTY
        // 备注里的日期、星期和标点不参与周次分组，停课说明交给后续校验。
        val spaced = text.weekSpacing()
        var invalidList = false
        val normalized = spaced.replace(PAREN_GROUP) { match ->
            val content = match.value.drop(1).dropLast(1).trim()
            if (WEEK_EXPRESSION.matches(content) || CANCELLATION.containsMatchIn(content)) match.value else {
                // “单周（1、待定、5）”里的列表是排课范围，不能当作备注删去。
                val labeledWeek = content.startsWith('第') && content.endsWith('周')
                if (labeledWeek || (WEEK_LIST_ITEM.containsMatchIn(content) &&
                    WEEK_LIST_LABEL.containsMatchIn(spaced.take(match.range.first)))
                ) invalidList = true
                " "
            }
        }
        if (invalidList) return WeekSet.EMPTY
        if (EMPTY_WEEK_ITEM.containsMatchIn(normalized)) return WeekSet.EMPTY
        val schedule = if ("学时" in normalized) normalized.replace(TEACHING_HOURS, "") else normalized
        if (INCOMPLETE_MODIFIER.containsMatchIn(schedule)) return WeekSet.EMPTY
        return scheduledWeeks(schedule.replace(MODIFIER_LABEL, "$1"))
    }

    private fun scheduledWeeks(text: String): WeekSet {
        if (!CANCELLATION.containsMatchIn(text)) return includedWeeks(text)
        var excluded = WeekSet.EMPTY
        for (note in EXCLUDED_WEEKS.findAll(text)) {
            val weeks = includedWeeks(note.groups[1]?.value ?: note.groupValues[2])
            if (weeks.isEmpty) return WeekSet.EMPTY
            excluded += weeks
        }
        val schedule = text.replace(EXCLUDED_WEEKS, "")
        if (CANCELLATION.containsMatchIn(schedule)) return WeekSet.EMPTY
        return includedWeeks(schedule) - excluded
    }

    private fun includedWeeks(text: String): WeekSet {
        var result = WeekSet.EMPTY
        val firstNumber = NUMBER.find(text)?.range?.first ?: return parseWeekGroup(text)
        val prefix = text.take(firstNumber)
        val groups = text.drop(firstNumber).trimEnd().replace(WEEK_PREFIX, "$1")
        for ((index, group) in groups.split(WEEK_SEPARATOR).withIndex()) {
            val part = if (index == 0) prefix + group else group
            val weeks = parseWeekGroup(part)
            if (weeks.isEmpty) return WeekSet.EMPTY
            result += weeks
        }
        return result
    }

    private fun parseWeekGroup(text: String): WeekSet {
        // 只把数字和范围挑出来。别走"逐个删修饰词"那条路：「4-19周全周」删完剩
        // 「4-19全」，WeekSet.parse 整串匹配不上，会静默退化成默认的 1-16 周。
        val ranges = text.replace(PAREN_GROUP) { match ->
            val content = match.value.drop(1).dropLast(1).trim()
            val hasRange = WEEK_RANGE_SEPARATOR.containsMatchIn(content)
            val explicitList = NUMBER.containsMatchIn(content) &&
                text.take(match.range.first).trim() in WEEK_MODIFIERS
            if (content == "单" || content == "双" ||
                WEEK_EXPRESSION.matches(content) && (explicitList || '周' in content || hasRange)
            ) content else ""
        }.replace(WEEK_RANGE_SEPARATOR, "-")
        if (DECIMAL_NUMBER.containsMatchIn(ranges)) return WeekSet.EMPTY
        // 去掉括号备注和学时后，列表里剩下的每项都应有周数或明确的单双周标记。
        if (LIST_SIGN_REGEX.containsMatchIn(ranges) && ranges.split(LIST_SIGN_REGEX).any {
                it.isNotBlank() && !NUMBER.containsMatchIn(it) && !isWeekModifier(it.trim())
            }) return WeekSet.EMPTY
        val odd = '单' in ranges
        val even = '双' in ranges
        val tokens = mutableListOf<String>()
        val remainder = WEEK_TOKEN.replace(ranges) {
            tokens += it.value
            ""
        }
        if (RANGE_SIGN.containsMatchIn(remainder)) return WeekSet.EMPTY
        val set = if (tokens.isEmpty() && (odd || even || ranges.trim() == "全周")) WeekSet.range(1, DEFAULT_TOTAL_WEEKS)
            else WeekSet.parseInput(tokens)
        return when {
            odd && !even -> set intersect WeekSet.odd(1, WeekSet.MAX_WEEK)
            even && !odd -> set intersect WeekSet.even(1, WeekSet.MAX_WEEK)
            else -> set
        }
    }

    private const val MIN_DAY_COLUMNS = 5
    private const val MAX_TEACHERS = 8
    private const val MAX_NAME_LENGTH = 6
    private const val DEFAULT_TOTAL_WEEKS = 16
    private const val NBSP = ' '
    private const val DIGIT = "[0-9０-９]"
    private val NUMBER = Regex("$DIGIT+")
    private val COURSE_TITLE = Regex("""(?:<<.+>>|《.+》|〈.+〉)\s*(?:[;；].*)?""")
    private val COURSE_FIELD = Regex("""^(课程名称|课名|(?:任课|授课)?教师|(?:上课)?(?:教室|地点))[\s　]*[:：]""")
    private val UNDECIDED_WEEKS = Regex("""^(?:[单双全]周\s*)?[（(]?\s*(?:周次\s*[:：]?\s*)?[待未]定""")
    private val MODIFIER_LABEL = Regex("""([单双全]周)\s*[:：]\s*""")
    private val INCOMPLETE_MODIFIER = Regex("""[单双全]周\s*[:：](?!\s*[(（]?\s*第?\s*$DIGIT)""")
    // 「1,3,5周」共用一个标记，只有完整周次之后才开始下一组。
    private val WEEK_PREFIX = Regex("""([,，、;；]\s*[单双全]周)\s+(?=第?\s*$DIGIT)""")
    private val WEEK_SEPARATOR = Regex("""(?<=[周单双）)])(?:\s*[,，、;；]\s*(?=(?:[单双全]周(?:\s*[(（]\s*)?)?第?\s*$DIGIT)|\s+(?=第?\s*$DIGIT))""")
    private val CLOCK = Regex("""$DIGIT{1,2}(?:\s*[:：]\s*$DIGIT{2}){1,2}""")
    private const val CHINESE_PERIOD = "[一二三四五六七八九十]+"
    private val PERIOD_NUMBER = Regex("""$CHINESE_PERIOD|$NUMBER""")
    private val PERIOD_TOKEN = Regex("""第?\s*(?:$PERIOD_NUMBER)(?:\s*节?\s*[-–—－~～至、,，]\s*第?\s*(?:$PERIOD_NUMBER))*\s*节""")
    private val PERIOD_RANGE = Regex("""($PERIOD_NUMBER)(?:\s*节?\s*[-–—－~～至]\s*第?\s*($PERIOD_NUMBER))?""")
    private const val RANGE_SIGN_PATTERN = "[-–—－~～至]"
    private val CLOCK_SPAN = Regex("""(?:[,，;；]\s*)?$CLOCK(?:\s*(?:[-–—－]{2}|$RANGE_SIGN_PATTERN)\s*$CLOCK)?""")
    private val RANGE_SIGN = Regex(RANGE_SIGN_PATTERN)
    private val WEEK_RANGE_SEPARATOR = Regex("""(?<=$DIGIT)\s*周?\s*$RANGE_SIGN_PATTERN\s*第?\s*(?=$DIGIT)""")
    private const val LIST_SIGN = "[,，、;；]"
    private val WEEK_LIST_LABEL = Regex("""[单双全]周\s*[:：]?\s*$""")
    private val WEEK_LIST_ITEM = Regex("""(?:^|$LIST_SIGN)\s*第?\s*$NUMBER\s*周?\s*(?:$LIST_SIGN|$)""")
    private val LIST_SIGN_REGEX = Regex(LIST_SIGN)
    private val WEEK_MARKER = Regex("""$DIGIT\s*(?:(?:$RANGE_SIGN_PATTERN|$LIST_SIGN)\s*)?周|[）)]\s*周|周次|周\s*[:：]?\s*第?\s*$DIGIT|全周""")
    private val WEEK_TOKEN = Regex("""$NUMBER(?:-$NUMBER)?""")
    private val EMPTY_WEEK_ITEM = Regex("""(?:^|[（(：:])\s*$LIST_SIGN|$LIST_SIGN\s*(?:$LIST_SIGN|周|[）)]|$)""")
    private val DECIMAL_NUMBER = Regex("""$DIGIT\s*[.．]\s*$DIGIT""")
    private val WEEK_EXPRESSION = Regex("""[0-9０-９\s第周单双全至,，、;；.．–—－~～-]+""")
    private const val CANCELLATION_SUFFIX = "(?:停课|除外|不上课|不排课)"
    private const val EXCLUSION = "(?:不含|不包括)"
    private val CANCELLATION = Regex("""$CANCELLATION_SUFFIX|$EXCLUSION(?=[^（）()]*周)""")
    private val EXCLUDED_RANGE = """第?\s*$NUMBER(?:\s*周?\s*[,，、;；至–—－~～-]\s*第?\s*$NUMBER)*\s*周"""
    private val EXCLUDED_WEEKS = Regex(
        """[（(]\s*(?:($EXCLUDED_RANGE)\s*$CANCELLATION_SUFFIX|(?:停课\s*[:：]|$EXCLUSION\s*[:：]?)\s*($EXCLUDED_RANGE))\s*[）)]""",
    )
    private val TEACHING_HOURS = Regex("""(?:共\s*)?$NUMBER(?:[.．]$NUMBER)?\s*学时|学时\s*[:：]\s*$NUMBER(?:[.．]$NUMBER)?""")
    private val HOURS_NOTE = Regex("""(?:总|讲课|实验|理论|实践|周)?\s*(?:$TEACHING_HOURS)""")
    private val NOISE = Regex("^\\S{0,6}学时$")
    private val PAREN_GROUP = Regex("[（(][^）)]*[）)]")
    // 不要往里加「体育」这种既是地点又是课名的词：「体育选修」会被当成教室，
    // 同格的第二门课就永远拆不出来了。
    private val LOCATION_KEYWORD = Regex("楼|堂|馆|教室|实验室|机房|中心|校区|操场")
    private const val ROOM_LETTER = "[A-Za-zＡ-Ｚａ-ｚ]"
    private val ROOM_CODE = Regex("$ROOM_LETTER?$DIGIT{3,4}$ROOM_LETTER?")

    private val CN_DIGITS = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
        "十一" to 11, "十二" to 12,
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

    private val EN_DAYS = buildMap {
        for (day in DayOfWeek.values()) {
            put(day.name, day)
            put(day.name.take(3), day)
        }
        put("TUES", DayOfWeek.TUESDAY)
        put("THUR", DayOfWeek.THURSDAY)
        put("THURS", DayOfWeek.THURSDAY)
    }
}
