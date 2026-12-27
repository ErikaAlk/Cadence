package click.erikaalk.cadence.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 查询和返回给调用方的上课、下课时刻必须一致。 */
data class ClassInterval(val lesson: ScheduledClass, val start: Instant, val end: Instant)

private val byTime = compareBy<ClassInterval>({ it.start }, { it.end }, { it.lesson.start }, { it.lesson.end })

/** 回拨时取第一次出现的钟点。整天被跳过或起止倒置的课程没有可用区间。 */
private fun ScheduledClass.intervalIn(zone: ZoneId): ClassInterval? {
    val begins = start.atZone(zone)
    if (begins.toLocalDate() != date) return null
    val starts = begins.toInstant()
    val ends = end.atZone(zone).toInstant()
    if (starts >= ends) return null
    return ClassInterval(this, starts, ends)
}

internal fun ActiveSessionResolver.intervalsOn(date: LocalDate, zone: ZoneId): List<ClassInterval> =
    lessonsOn(date).mapNotNullTo(mutableListOf()) { it.intervalIn(zone) }.apply { sortWith(byTime) }

/**
 * [from, to) 这段时间里真正要上的课：和这段时间有重叠的都算，按开始时间排序。
 *
 * 给别的应用读课表用（见 app 的 `ScheduleShareProvider`）。逐天走 [ActiveSessionResolver.lessonsOn]，
 * 所以周次、单双周、隐藏课程的判断和课表页、提醒是同一处（不变量 1、6）。
 */
fun ActiveSessionResolver.classesBetween(from: Instant, to: Instant, zone: ZoneId): List<ClassInterval> {
    val semester = schedule.semester ?: return emptyList()
    // 只遍历可能落在本学期内的日期，边界包含所有合法时区偏移。
    val first = maxOf(from, semester.firstMonday.atStartOfDay().toInstant(ZoneOffset.MAX))
    val until = minOf(to, semester.lastDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.MIN))
    if (first >= until) return emptyList()
    val out = mutableListOf<ClassInterval>()
    for (date in datesInZone(first, until, zone)) {
        for (lesson in lessonsOn(date)) {
            val interval = lesson.intervalIn(zone) ?: continue
            if (interval.start < to && interval.end > from) out += interval
        }
    }
    out.sortWith(byTime)
    return out
}

fun ActiveSessionResolver.classesBetween(from: LocalDateTime, to: LocalDateTime): List<ScheduledClass> =
    classesBetween(from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC), ZoneOffset.UTC).map { it.lesson }
