package click.erikaalk.cadence.domain

import java.time.DayOfWeek
import java.time.LocalDateTime

/** 别的应用（拾笺）加进课表的一次活动，落在课表上是第几周星期几的第几到第几节。 */
data class EventSlot(
    val week: Int,
    val dayOfWeek: DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
)

/**
 * 把 [start, end) 这次活动落到课表格子上；放不进去返回 null，调用方就别加。
 *
 * 课表只认「第几周星期几第几节」（不变量 7、8），所以这里反着走一遍 [ActiveSessionResolver.classesOn]：
 * - 学期外、放假那天放不进去（放了也不显示）。
 * - 调休那天上的是别的日子的课，活动就挂在「被换过来那天」的周次和星期上。被换过来那天自己放假，
 *   活动只会在调休这天出现；那天要是照常上课，挂上去会两天都显示，不放。
 * - 节次按时间实质重叠算（[click.erikaalk.cadence.model.PeriodSchedule.periodsCovering]），
 *   和情侣课表按时间落格是同一套。一节都盖不到（午休、深夜）就放不进去。
 * - 跨天的不放。
 */
fun ActiveSessionResolver.eventSlot(start: LocalDateTime, end: LocalDateTime): EventSlot? {
    if (!end.isAfter(start) || end.toLocalDate() != start.toLocalDate()) return null
    val date = start.toLocalDate()
    if (!isWithinSemester(date)) return null
    val source = when (val adjustment = adjustmentOn(date)) {
        null -> date
        else -> adjustment.classesOf?.takeIf { adjustmentOn(it) != null } ?: return null
    }
    val week = teachingWeekOf(source) ?: return null
    val periods = schedule.defaultPeriods.periodsCovering(start.toLocalTime(), end.toLocalTime())
        ?: return null
    return EventSlot(week, source.dayOfWeek, periods.first, periods.last)
}
