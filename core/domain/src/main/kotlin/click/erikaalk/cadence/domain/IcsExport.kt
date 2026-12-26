package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Schedule
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 把课表导出成 .ics。两个用途，两边的要求都得满足：
 *
 * 1. **导进手机日历**——标准 RFC 5545 就行。
 * 2. **导进别的课表 App**（轻屿课表的「.ics 日历导入」走的是 WakeUp 那套约定）。
 *    第 2 条挑剔得多，而且**不满足时不报错，只说"未识别到可导入课程"**。
 *    修改前核对轻屿课表的 `IcsImportModel` 和旧版 `ics_import_service.dart`。
 *
 * - **`DESCRIPTION` 的第一行必须是「第 N-M 节」**。它拿
 *   `第\s*(\d+)\s*-\s*(\d+)\s*节` 只匹配 *第一行*，匹配不上整条丢掉。
 *   v0.1.16 把「教师：」放在第一行，结果一条都认不出来。
 * - 第二行地点、第三行教师（它管这叫 Format A），并拿事件的 `LOCATION` 字段做裁决。
 *   所以**别在中间插「第 N 周」这类行**，会顶掉地点和教师。
 * - **周次靠 `RRULE` 的 `UNTIL` 和 `INTERVAL` 还原**，不是靠事件条数。
 *   逐周展开、不带 RRULE 的话，在它那里会变成 N 门只上一周的同名课。
 *   所以这里把上课日期压成若干**等差段**：连续段 `INTERVAL=1`，
 *   单周/双周段 `INTERVAL=2`，压不成一段的（1-3,5,7-9）拆成几条事件。
 * - 时间写 UTC（结尾 `Z`）。它认 `Z` 并转本地；写本地时间则要附整段 VTIMEZONE，
 *   漏了会在跨时区的日历里整体平移。
 *
 * 周次判断仍然只走 [ActiveSessionResolver]，这里只是把它给出的日期压成段。
 */
object IcsExport {

    /** RFC 5545 要求 CRLF，不是 LF。 */
    private const val CRLF = "\r\n"

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun build(
        schedule: Schedule,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val resolver = ActiveSessionResolver(schedule)
        val semester = schedule.semester
        val out = StringBuilder()

        out.fold("BEGIN:VCALENDAR")
        out.fold("VERSION:2.0")
        out.fold("PRODID:-//Cadence//Timetable//CN")
        out.fold("CALSCALE:GREGORIAN")
        out.fold("METHOD:PUBLISH")
        out.fold("X-WR-CALNAME:" + escape(semester?.name ?: "课表"))

        val stamp = STAMP.format(now)
        // 与对外查询共用实际起止时刻，classesBetween 会把范围限制在当前学期。
        val occurrences = resolver.classesBetween(Instant.MIN, Instant.MAX, zone)
        for (group in occurrences.groupBy { it.lesson.session.id }.values) {
            for (run in runsOf(group)) {
                val first = run.first().lesson
                // 平常的课 UID 照旧按周次，重新导入时日历认得出是同一条；
                // 调休那天的课带实际日期——它的周次是被换过来那天的，会和原位那节撞
                val key = if (resolver.adjustmentOn(first.date) == null) "-w" + first.week else "-" + first.date
                out.fold("BEGIN:VEVENT")
                out.fold("UID:" + escape(first.session.id) + key + "@cadence.erikaalk.click")
                out.fold("DTSTAMP:" + stamp)
                out.fold("DTSTART:" + STAMP.format(run.first().start))
                out.fold("DTEND:" + STAMP.format(run.first().end))
                if (run.size > 1) {
                    val interval = ChronoUnit.WEEKS.between(first.date, run[1].lesson.date)
                    // UNTIL 取最后一次的开始时刻，RFC 里是闭区间，正好落在最后一次上
                    out.fold(
                        "RRULE:FREQ=WEEKLY;INTERVAL=" + interval +
                            ";UNTIL=" + STAMP.format(run.last().start),
                    )
                }
                out.fold("SUMMARY:" + escape(first.course.shownName))
                first.session.location?.takeIf { it.isNotBlank() }
                    ?.let { out.fold("LOCATION:" + escape(it)) }
                out.fold("DESCRIPTION:" + escape(describe(first)))
                out.fold("END:VEVENT")
            }
        }

        out.fold("END:VCALENDAR")
        return out.toString()
    }

    /** 保留节次、地点、教师的行序。轻屿会过滤空行，缺一项时还要标明另一项的名称。 */
    private fun describe(c: ScheduledClass): String = buildString {
        append("第 ").append(c.session.startPeriod).append('-').append(c.session.endPeriod).append(" 节")
        val location = c.session.location?.takeIf { it.isNotBlank() }?.lines()?.joinToString(" ")
        val teacher = c.session.teacher?.takeIf { it.isNotBlank() }?.lines()?.joinToString(" ")
        val note = c.course.note?.takeIf { it.isNotBlank() }
        if (location == null && teacher == null && note == null) return@buildString
        append('\n')
        if (location != null) {
            if (teacher == null) append("地点：")
            append(location)
        }
        if (teacher == null && note == null) return@buildString
        append('\n')
        if (teacher != null) {
            if (location == null) append("教师：")
            append(teacher)
        }
        note?.lineSequence()?.forEach { line ->
            append('\n')
            if (line.isNotEmpty()) append("备注：").append(line)
        }
    }

    /**
     * 把一门课的全部上课日期切成若干**等差段**，公差只允许 1 或 2
     * （每周 / 隔周，正好是 `RRULE` 能表达的两种）。
     *
     * 贪心就够：1-3,5,7-9 切成 [1,2,3] 和 [5,7,9]，两条事件，语义不丢。
     * 追求最少段数得上动态规划，而多切一条事件的代价只是日历里多一行。
     *
     * 公差按**实际日期**算，不按 `week`：调休那天上的是别的星期的课，`week` 是被换过来那天的周次，
     * 拿它算会把周六补的课并进周三的 RRULE，放假那天的课又冒出来。
     */
    private fun runsOf(sorted: List<ClassInterval>): List<List<ClassInterval>> {
        val runs = mutableListOf<MutableList<ClassInterval>>()
        var step = 0
        for (c in sorted) {
            val run = runs.lastOrNull()
            val gap = if (run == null) 0 else weeksBetween(run.last(), c) ?: 0
            val extend = when {
                run == null -> false
                run.size == 1 -> gap == 1 || gap == 2
                else -> gap == step
            }
            if (extend && run != null) {
                if (run.size == 1) step = gap
                run += c
            } else {
                runs += mutableListOf(c)
                step = 0
            }
        }
        return runs
    }

    /** UTC 重复事件的开始和结束都必须相隔整周，夏令时切换时分段。 */
    private fun weeksBetween(a: ClassInterval, b: ClassInterval): Int? {
        val days = ChronoUnit.DAYS.between(a.lesson.date, b.lesson.date)
        if (days != 7L && days != 14L) return null
        if (a.start.plus(days, ChronoUnit.DAYS) != b.start || a.end.plus(days, ChronoUnit.DAYS) != b.end) return null
        return (days / 7).toInt()
    }

    /** TEXT 字段的转义。反斜杠必须**先**换，否则会把后面补出来的反斜杠再转一次。 */
    private fun escape(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\r\n", "\\n")
        .replace("\r", "\\n")
        .replace("\n", "\\n")

    /**
     * 按 RFC 5545 折行：一行不超过 75 个**字节**，续行以一个空格开头。
     *
     * 中文一个字三字节，一门课名加教室很容易超——宽容的日历看不出区别，
     * 严格的解析器会直接把超长行丢掉。按字节切，不按字符切，
     * 而且不能把一个 UTF-8 字符切成两半。
     */
    private fun StringBuilder.fold(line: String) {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_OCTETS) {
            append(line).append(CRLF)
            return
        }
        var offset = 0
        var limit = MAX_OCTETS
        while (offset < bytes.size) {
            var end = minOf(offset + limit, bytes.size)
            // 退到字符边界：0b10xxxxxx 是 UTF-8 的续字节，不能停在那儿
            while (end > offset && end < bytes.size && (bytes[end].toInt() and 0xC0) == 0x80) end--
            if (offset > 0) append(' ')
            append(String(bytes, offset, end - offset, Charsets.UTF_8)).append(CRLF)
            offset = end
            // 续行开头那个空格自己也占一个字节
            limit = MAX_OCTETS - 1
        }
    }

    private const val MAX_OCTETS = 75
}
