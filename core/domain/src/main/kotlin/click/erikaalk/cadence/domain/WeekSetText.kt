package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.WeekSet

/**
 * 周次的中文说法。UI 和通知共用，避免两处各写一套。
 */
object WeekSetText {

    fun describe(weeks: WeekSet): String {
        val first = weeks.firstWeek() ?: return "无"
        val last = checkNotNull(weeks.lastWeek())
        val count = weeks.count
        val completeAlternating = last - first == 2 * (count - 1)
        return when {
            count == 1 -> "第 $first 周"
            count == last - first + 1 -> "$first-$last 周"
            completeAlternating && weeks.isOddOnly() -> "$first-$last 周 单周"
            completeAlternating && weeks.isEvenOnly() -> "$first-$last 周 双周"
            else -> weeks.format() + " 周"
        }
    }
}
