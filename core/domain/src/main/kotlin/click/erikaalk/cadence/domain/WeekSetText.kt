package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.WeekSet

/**
 * 周次的中文说法。UI 和通知共用，避免两处各写一套。
 */
object WeekSetText {

    fun describe(weeks: WeekSet): String {
        if (weeks.isEmpty) return "无"
        val list = weeks.toList()
        val first = list.first()
        val last = list.last()
        val isContinuous = list.size == last - first + 1
        return when {
            isContinuous && list.size == 1 -> "第 $first 周"
            isContinuous -> "$first-$last 周"
            weeks == WeekSet.odd(first, last) -> "$first-$last 周 单周"
            weeks == WeekSet.even(first, last) -> "$first-$last 周 双周"
            else -> weeks.format() + " 周"
        }
    }
}
