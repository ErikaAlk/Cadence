package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PlanItem
import java.time.DayOfWeek
import java.time.LocalDate

/** 一项计划在网格上占第几到第几节、画在哪一列。 */
data class PlanGridEntry(
    val plan: PlanItem,
    val day: DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
)

/**
 * 第 N 周的计划怎么摆。
 *
 * [grid] 按时间落到节次格子上；[loose] 落不到格子上的（当天待办、午休和深夜那些一节都盖不到的），
 * 按星期分好，画在星期表头下面那一行，保证 NanoMuse 排进来的每一项都看得到。
 */
data class PlanWeek(
    val grid: List<PlanGridEntry>,
    val loose: Map<DayOfWeek, List<PlanItem>>,
)

/** 同一天里定了时间的按时间排，待办排在后面。 */
val PLAN_ORDER: Comparator<PlanItem> =
    compareBy<PlanItem>({ it.date }, { !it.isTimed }, { it.start }, { it.createdAt }, { it.id })

/**
 * 这项计划盖到第几到第几节，落不到格子上是 null。
 *
 * 和情侣课表按时间落格是同一套（[click.erikaalk.cadence.model.PeriodSchedule.periodsCovering]）。
 * 课表不按真实时长绘制（不变量 7），所以格子上画的是盖到的节次，真实时间写在块里。
 */
fun ActiveSessionResolver.planPeriods(plan: PlanItem): IntRange? {
    val start = plan.start ?: return null
    val end = plan.end ?: return null
    return schedule.defaultPeriods.periodsCovering(start, end)
}

/**
 * 第 [week] 周的计划。日期直接用 [ActiveSessionResolver.datesOfWeek] 取：计划排在真实日期上，
 * 调休、放假都不挪它，这里不看校历。
 */
fun ActiveSessionResolver.planWeek(week: Int, plans: List<PlanItem>): PlanWeek =
    planWeek(week, plans.groupBy { it.date })

fun ActiveSessionResolver.planWeek(week: Int, byDate: Map<LocalDate, List<PlanItem>>): PlanWeek {
    val grid = mutableListOf<PlanGridEntry>()
    val loose = mutableMapOf<DayOfWeek, List<PlanItem>>()
    for (date in datesOfWeek(week)) {
        val items = byDate[date] ?: continue
        val rest = mutableListOf<PlanItem>()
        for (plan in items.sortedWith(PLAN_ORDER)) {
            val periods = planPeriods(plan)
            if (periods == null) rest += plan
            else grid += PlanGridEntry(plan, date.dayOfWeek, periods.first, periods.last)
        }
        if (rest.isNotEmpty()) loose[date.dayOfWeek] = rest
    }
    return PlanWeek(grid, loose)
}

/** 计划页按什么顺序列：之前没做完的（[overdue]）在前，今天和以后的按天分组（[days]）。 */
data class PlanAgenda(
    val overdue: List<PlanItem>,
    val days: List<Pair<LocalDate, List<PlanItem>>>,
)

/**
 * 以前的日子里已经完成的不再列，课表上翻回那一周还看得到；没做完的不能悄悄过期，全都留在最前面。
 */
fun planAgenda(plans: List<PlanItem>, today: LocalDate): PlanAgenda {
    val sorted = plans.sortedWith(PLAN_ORDER)
    return PlanAgenda(
        overdue = sorted.filter { it.date.isBefore(today) && !it.done },
        days = sorted.filter { !it.date.isBefore(today) }.groupBy { it.date }.toList(),
    )
}
