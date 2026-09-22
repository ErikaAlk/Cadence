package click.erikaalk.cadence.model

import java.time.LocalTime

/**
 * 一个小节的作息定义。核心模型只认识 periodNumber，具体几点上课由这里给。
 * 不要把 45 分钟、两小节一堂课之类的规则写进其他任何地方。
 */
data class PeriodDefinition(
    val periodNumber: Int,
    val startTime: LocalTime,
    val endTime: LocalTime,
)

/**
 * 一套作息。每个 source / 校区可以有自己的一套，冬夏作息不同也只是换一套。
 */
data class PeriodSchedule(
    val id: String,
    val name: String,
    val periods: List<PeriodDefinition>,
) {
    private val byNumber: Map<Int, PeriodDefinition> = periods.associateBy { it.periodNumber }

    val size: Int get() = periods.size
    val maxPeriod: Int get() = periods.maxOfOrNull { it.periodNumber } ?: 0

    operator fun get(periodNumber: Int): PeriodDefinition? = byNumber[periodNumber]

    fun startOf(periodNumber: Int): LocalTime? = byNumber[periodNumber]?.startTime
    fun endOf(periodNumber: Int): LocalTime? = byNumber[periodNumber]?.endTime

    /**
     * 与 [from, to) **实质重叠**的节次区间；一节都盖不到时返回 null。
     *
     * 给「按时间把别人的课摆进我的格子」用（情侣课表）。对方多半是另一所学校，
     * 节次号对不上，只有时间是两边都成立的。
     *
     * 「实质」这两个字是必须的：两校作息普遍差二三十分钟，只要沾一分钟就算盖到的话，
     * 对方连着的两节课会各自往前多吃一格、彼此重叠，画出来就是两个半格宽的窄条
     * ——真机上兰大 09:25-10:10 那一节被对方 10:00 开始的课蹭到 10 分钟，
     * 就足以让它整天的课都错位分车道。所以要求盖到 **这一节的三分之一**；
     * 对方那节课本身比这还短时按它自己的长度算，别把一节小课整个筛掉。
     */
    fun periodsCovering(from: LocalTime, to: LocalTime): IntRange? {
        val span = minutesBetween(from, to)
        val hit = periods.filter {
            val overlap = minutesBetween(maxOf(from, it.startTime), minOf(to, it.endTime))
            overlap > 0 && overlap >= minOf(minutesBetween(it.startTime, it.endTime) / 3, span)
        }.map { it.periodNumber }
        return if (hit.isEmpty()) null else hit.min()..hit.max()
    }

    private fun minutesBetween(from: LocalTime, to: LocalTime): Int =
        (to.toSecondOfDay() - from.toSecondOfDay()) / 60
}
