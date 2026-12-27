package click.erikaalk.cadence.ui

import click.erikaalk.cadence.domain.PlanText
import click.erikaalk.cadence.model.PlanItem
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 界面上的时间和日期写法（全局 DESIGN.md 第 14 章）：
 * 过去的时间写刚刚、N 分钟前、N 小时前，再往前写「昨天」和日期（「9月21日」，跨年加年份）。
 * 日期里不加空格，数字和单位之间加空格。
 */
object Format {

    fun ago(then: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val elapsed = Duration.between(then, now)
        val today = now.atZone(zone).toLocalDate()
        val recorded = then.atZone(zone)
        val day = recorded.toLocalDate()
        return when {
            elapsed.isNegative -> date(day, today) + " " + PlanText.time(recorded.toLocalTime())
            elapsed.toMinutes() < 1 -> "刚刚"
            elapsed.toHours() < 1 -> "${elapsed.toMinutes()} 分钟前"
            day == today -> "${elapsed.toHours()} 小时前"
            day == today.minusDays(1) -> "昨天"
            else -> date(day, today)
        }
    }

    fun date(day: LocalDate, today: LocalDate = LocalDate.now()): String =
        if (day.year == today.year) "${day.monthValue}月${day.dayOfMonth}日" else "${day.year}年${day.monthValue}月${day.dayOfMonth}日"

    /** 日期加星期（「11月9日 周一」），计划排在哪天用它。今天、明天直接说。 */
    fun planDay(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
        today -> "今天 " + WEEKDAYS[day.dayOfWeek.value - 1]
        today.plusDays(1) -> "明天 " + WEEKDAYS[day.dayOfWeek.value - 1]
        else -> date(day, today) + " " + WEEKDAYS[day.dayOfWeek.value - 1]
    }

    /** 计划的时间（「19:00-20:30」），当天待办是 null。 */
    fun planTime(plan: PlanItem): String? {
        plan.unconfirmedTime?.let { return "${PlanText.time(it)}，结束时间待确认" }
        val start = plan.start ?: return null
        val end = plan.end ?: return null
        return PlanText.time(start) + "-" + PlanText.time(end)
    }

    /** 列表第二行：时间和内容的第一行，都没有是 null。 */
    fun planSummary(plan: PlanItem): String? =
        listOfNotNull(planTime(plan), plan.note?.lineSequence()?.firstOrNull())
            .joinToString(" ｜ ")
            .takeIf { it.isNotEmpty() }

    private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
}
