package click.erikaalk.cadence.model

/**
 * 一个学期的完整课表：多个来源合并之后的结果。
 *
 * 作息按来源分（[periodsBySource]），因为不同学校/校区作息不同；
 * 课表网格本身只按 periodNumber 等高排列，不认识具体时间。
 */
data class Schedule(
    val semester: Semester?,
    val sessions: List<EffectiveSession>,
    val defaultPeriods: PeriodSchedule,
    val periodsBySource: Map<String, PeriodSchedule> = emptyMap(),
    /** 校历上的放假与调休，见 [DayAdjustment]。 */
    val adjustments: List<DayAdjustment> = emptyList(),
) {
    fun periodsFor(sourceId: String): PeriodSchedule = periodsBySource[sourceId] ?: defaultPeriods

    fun periodsFor(session: EffectiveSession): PeriodSchedule = periodsFor(session.course.sourceId)

    /** 网格需要画多少行。 */
    val maxPeriod: Int
        get() = maxOf(
            defaultPeriods.maxPeriod,
            periodsBySource.values.maxOfOrNull { it.maxPeriod } ?: 0,
            sessions.maxOfOrNull { it.endPeriod } ?: 0,
        )

    companion object {
        fun empty(periods: PeriodSchedule) = Schedule(null, emptyList(), periods)
    }
}
