package click.erikaalk.cadence.ui.timetable

/** 一项计划在这一列里的位置，都是占列宽的比例。 */
internal data class PlanLane(val left: Float, val width: Float)

/**
 * 一列里的计划怎么摆。规则只有一条：**计划和真的要上的课都得看得见。**
 *
 * - 这段时间没有课：计划占整格宽。几项计划重叠时互相并排。
 * - 撞上要上的课（我的本周课、TA 的课）：课让出右半格给计划，两边都留得住字。
 * - 非本周的空心块不算撞：那节课这周不上，计划直接盖上去。
 *
 * [busy] 只传真的要上的课，空心块别传。
 */
internal class PlanColumnLayout(busy: List<Span>, plans: List<Span>) {

    private val clashing = plans.filter { p -> busy.any { it.overlaps(p) } }

    val lanes: Map<String, PlanLane> = run {
        val lanes = assignLanes(plans)
        plans.associate { plan ->
            val lane = lanes.getValue(plan.key)
            val share = 1f / lane.total
            plan.key to if (plan in clashing) {
                PlanLane(left = HALF + HALF * share * lane.index, width = HALF * share)
            } else {
                PlanLane(left = share * lane.index, width = share)
            }
        }
    }

    /** 这段时间的课要不要让出右半格。 */
    fun squeezes(startPeriod: Int, endPeriod: Int): Boolean =
        clashing.any { it.startPeriod <= endPeriod && startPeriod <= it.endPeriod }

    private fun Span.overlaps(other: Span) = startPeriod <= other.endPeriod && other.startPeriod <= endPeriod

    private companion object {
        const val HALF = 0.5f
    }
}
