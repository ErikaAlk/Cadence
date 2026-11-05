package click.erikaalk.cadence.ui.timetable

import kotlin.math.ceil

/** 一项计划在这一列里的位置，都是占列宽的比例。 */
internal data class PlanLane(val left: Float, val width: Float)

/**
 * 放得下的整行一共多高。[lineBottoms] 是从上往下每一行底边的位置。
 * 至少留第一行：再矮也得留着标题。
 */
internal fun wholeLinesHeight(lineBottoms: List<Float>, available: Int): Int =
    ceil(lineBottoms.lastOrNull { it <= available } ?: lineBottoms.first()).toInt()

/**
 * 标题下面放得下几行时间。块的高度是节次，字有多少由标题长短和系统字号决定，
 * 一节高的块常常放不下全部的字：放不下的那一行和它后面的都不画，不留半截字。
 */
internal fun detailLinesThatFit(titleHeight: Int, detailHeights: List<Int>, available: Int): Int {
    var used = titleHeight
    return detailHeights.takeWhile { height ->
        used += height
        used <= available
    }.size
}

/**
 * 一列里的计划怎么摆。规则只有一条：**计划和真的要上的课都得看得见。**
 *
 * - 这段时间没有课：计划占整格宽。几项计划重叠时互相并排。
 * - 撞上要上的课（我的本周课、TA 的课）：课让出右半格给计划，两边都留得住字。
 *   和它连着重叠的计划一起挪到右半格里并排：一项在右半格、一项占整格的话，后画的会盖住先画的。
 * - 非本周的空心块不算撞：那节课这周不上，计划直接盖上去。
 *
 * [busy] 只传真的要上的课，空心块别传。
 */
internal class PlanColumnLayout(busy: List<Span>, plans: List<Span>) {

    private val clashing: Set<Span> = buildSet {
        addAll(plans.filter { p -> busy.any { it.overlaps(p) } })
        // 一直扩到连着重叠的全部计划，和 assignLanes 分的组是同一批
        do {
            val joined = plans.filter { p -> p !in this && any { it.overlaps(p) } }
            addAll(joined)
        } while (joined.isNotEmpty())
    }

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
