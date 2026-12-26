package click.erikaalk.cadence.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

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
fun ActiveSessionResolver.calendarDaysBetween(from: Instant, to: Instant, zone: ZoneId): List<CalendarDay> =
    datesInZone(from, to, zone).map { CalendarDay(it, isWorkday(it), adjustmentOn(it)?.label) }

fun ActiveSessionResolver.calendarDaysBetween(from: LocalDateTime, to: LocalDateTime): List<CalendarDay> =
    calendarDaysBetween(from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

/** 在偏移量变化处切分区间。回拨时同一天只算一次，跨越国际日期变更线时跳过不存在的日期。 */
internal fun datesInZone(from: Instant, to: Instant, zone: ZoneId): Set<LocalDate> {
    val dates = sortedSetOf<LocalDate>()
    val rules = zone.rules
    var start = from
    while (start < to) {
        val offset = rules.getOffset(start)
        val end = minOf(to, rules.nextTransition(start)?.instant ?: to)
        val first = LocalDateTime.ofInstant(start, offset).toLocalDate().toEpochDay()
        val last = LocalDateTime.ofInstant(end.minusNanos(1), offset).toLocalDate().toEpochDay()
        for (day in first..last) dates += LocalDate.ofEpochDay(day)
        start = end
    }
    return dates
}
