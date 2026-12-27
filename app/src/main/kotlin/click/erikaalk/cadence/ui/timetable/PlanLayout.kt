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

/** 按开始节次排序后，后续时段只可能与最后一组相交。 */
internal fun overlapGroups(spans: List<Span>): List<List<Span>> {
    val groups = mutableListOf<MutableList<Span>>()
    var end = Int.MIN_VALUE
    for (span in spans.sortedWith(compareBy({ it.startPeriod }, { it.key }))) {
        if (groups.isEmpty() || span.startPeriod > end) groups.add(mutableListOf())
        groups.last().add(span)
        end = maxOf(end, span.endPeriod)
    }
    return groups
}

/**
 * 同一组重叠课程或计划共用可用宽度，避免相邻课程按不同宽度划分后互相遮挡。
 *
 * - 这段时间没有课：计划占整格宽。几项计划重叠时互相并排。
 * - 撞上要上的课（我的本周课、TA 的课）：课让出右半格给计划，两边都留得住字。
 *   和它连着重叠的计划一起挪到右半格里并排：一项在右半格、一项占整格的话，后画的会盖住先画的。
 * - 非本周的空心块不算撞：那节课这周不上，计划直接盖上去。
 *
 * [dimmed] 参与课程分组，只有 [busy] 能让计划移到右边。
 */
internal class PlanColumnLayout(busy: List<Span>, plans: List<Span>, dimmed: List<Span> = emptyList()) {

    private val collisions = busy.filter { course -> plans.any { it.overlaps(course) } }.toSet()
    private val squeezed = if (collisions.isEmpty()) emptyList() else
        overlapGroups(busy + dimmed).filter { group -> group.any { it in collisions } }.flatten()

    val lanes: Map<String, PlanLane> = buildMap {
        for (group in overlapGroups(plans)) {
            val split = group.any { plan -> collisions.any { it.overlaps(plan) } }
            val left = if (split) HALF else 0f
            val width = (1f - left) / group.size
            group.forEachIndexed { index, plan ->
                put(plan.key, PlanLane(left + width * index, width))
            }
        }
    }

    /** 这段时间的课要不要让出右半格。 */
    fun squeezes(startPeriod: Int, endPeriod: Int): Boolean =
        squeezed.any { it.startPeriod <= endPeriod && startPeriod <= it.endPeriod }

    private fun Span.overlaps(other: Span) = startPeriod <= other.endPeriod && other.startPeriod <= endPeriod

    private companion object {
        const val HALF = 0.5f
    }
}
