package click.erikaalk.cadence.ui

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
        val day = then.atZone(zone).toLocalDate()
        return when {
            elapsed.toMinutes() < 1 -> "刚刚"
            elapsed.toHours() < 1 -> "${elapsed.toMinutes()} 分钟前"
            day == today -> "${elapsed.toHours()} 小时前"
            day == today.minusDays(1) -> "昨天"
            else -> date(day, today)
        }
    }

    fun date(day: LocalDate, today: LocalDate = LocalDate.now()): String =
        if (day.year == today.year) "${day.monthValue}月${day.dayOfMonth}日" else "${day.year}年${day.monthValue}月${day.dayOfMonth}日"
}
