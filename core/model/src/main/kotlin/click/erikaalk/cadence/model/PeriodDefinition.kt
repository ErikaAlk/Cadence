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
}
