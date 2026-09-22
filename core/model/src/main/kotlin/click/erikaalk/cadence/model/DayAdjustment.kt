package click.erikaalk.cadence.model

import java.time.LocalDate

/**
 * 校历对某一天的改动。教务课表只按「第几周星期几」排，放假、调休不会跟着改，由这里补上。
 *
 * - [classesOf] 为 null：放假，这天不上课。
 * - 否则这天上 [classesOf] 那天的课（调休补课），周次也按那天算。
 */
data class DayAdjustment(
    val date: LocalDate,
    val classesOf: LocalDate?,
    /** 课表表头上替代日期显示的短名，比如「国庆」「调休」。 */
    val label: String,
)
