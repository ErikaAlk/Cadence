package click.erikaalk.cadence.model

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 学期。所有教学周计算都基于它，不许假设每学期 16 周或每年同一天开学。
 */
data class Semester(
    val id: String,
    val sourceId: String,
    val remoteTermId: String?,
    val name: String,
    /** 第 1 教学周内的任意一天；周次按该日期所在周的周一起算。 */
    val startDate: LocalDate,
    val totalWeeks: Int,
    val active: Boolean,
) {
    /** 第 1 教学周的周一。 */
    val firstMonday: LocalDate
        get() = startDate.minusDays((startDate.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())

    /** 最后一个教学日（第 totalWeeks 周的周日）。 */
    val lastDay: LocalDate
        get() = firstMonday.plusWeeks(totalWeeks.toLong()).minusDays(1)

    companion object {
        /** 整个学期都需要能换算成系统闹钟使用的毫秒时间戳，预留首周和时区边界。 */
        fun supports(start: LocalDate, weeks: Int): Boolean {
            if (weeks !in 1..WeekSet.MAX_WEEK) return false
            val days = Long.MAX_VALUE / 86_400_000L
            return start.toEpochDay() in (-days + 8)..(days - weeks * 7 - 1)
        }
    }
}
