package click.erikaalk.cadence.domain

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 查询和返回给调用方的上课、下课时刻必须一致。 */
data class ClassInterval(val lesson: ScheduledClass, val start: Instant, val end: Instant)

/**
 * [from, to) 这段时间里真正要上的课：和这段时间有重叠的都算，按开始时间排序。
 *
 * 给别的应用读课表用（见 app 的 `ScheduleShareProvider`）。逐天走 [ActiveSessionResolver.classesOn]，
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
        for (lesson in classesOn(date)) {
            val start = lesson.start.atZone(zone).toInstant()
            val end = lesson.end.atZone(zone).toInstant()
            if (start < end && start < to && end > from) out += ClassInterval(lesson, start, end)
        }
    }
    out.sortWith(compareBy({ it.start }, { it.end }))
    return out
}

fun ActiveSessionResolver.classesBetween(from: LocalDateTime, to: LocalDateTime): List<ScheduledClass> =
    classesBetween(from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC), ZoneOffset.UTC).map { it.lesson }
