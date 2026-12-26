package click.erikaalk.cadence.domain

import java.time.LocalDateTime

/**
 * [from, to) 这段时间里真正要上的课：和这段时间有重叠的都算，按开始时间排序。
 *
 * 给别的应用读课表用（见 app 的 `ScheduleShareProvider`）。逐天走 [ActiveSessionResolver.classesOn]，
 * 所以周次、单双周、隐藏课程的判断和课表页、提醒是同一处（不变量 1、6）。
 */
fun ActiveSessionResolver.classesBetween(from: LocalDateTime, to: LocalDateTime): List<ScheduledClass> {
    if (!to.isAfter(from)) return emptyList()
    val out = mutableListOf<ScheduledClass>()
    var date = from.toLocalDate()
    val last = to.minusNanos(1).toLocalDate()
    while (!date.isAfter(last)) {
        classesOn(date).filterTo(out) { it.end.isAfter(from) && it.start.isBefore(to) }
        if (date == last) break
        date = date.plusDays(1)
    }
    return out
}
