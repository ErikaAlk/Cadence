package click.erikaalk.cadence.domain

import java.time.LocalDate
import java.time.LocalDateTime

/** 校历上的一天：上不上班，以及课表表头上替代日期的短名（放假、调休那天才有）。 */
data class CalendarDay(
    val date: LocalDate,
    val workday: Boolean,
    val label: String?,
)

/**
 * [from, to) 这段时间碰到的每一天在校历上是什么日子，按日期排序。
 *
 * 给别的应用读用（见 app 的 `ScheduleShareProvider`）：宿舍 HA 按第二天上不上班定当晚几点断电。
 * 放假调休只经 [ActiveSessionResolver] 判断（不变量 11）。[to] 是开区间，正好零点就不带那一天。
 */
fun ActiveSessionResolver.calendarDaysBetween(from: LocalDateTime, to: LocalDateTime): List<CalendarDay> {
    if (!to.isAfter(from)) return emptyList()
    val last = to.minusNanos(1).toLocalDate()
    return generateSequence(from.toLocalDate()) { it.plusDays(1) }
        .takeWhile { !it.isAfter(last) }
        .map { CalendarDay(it, isWorkday(it), adjustmentOn(it)?.label) }
        .toList()
}
