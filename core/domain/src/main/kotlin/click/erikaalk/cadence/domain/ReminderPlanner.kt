package click.erikaalk.cadence.domain

import java.time.Duration
import java.time.LocalDateTime

/**
 * 一条提醒：[showAt] 出现，[hideAt]（= 目标课开始）消失。
 */
data class ReminderPlan(
    val target: ScheduledClass,
    val showAt: LocalDateTime,
    /** 触发这条"提前 5 分钟"规则的当前课；正常提前 30 分钟时为 null。 */
    val blockedBy: ScheduledClass? = null,
) {
    val hideAt: LocalDateTime get() = target.start
    val isEarlyExit: Boolean get() = blockedBy != null
}

/**
 * Cadence 的提醒规则，只有一条核心原则：
 * **不在用户正在上课时首次打断他。**
 *
 * - 正常：下一节课开始前 30 分钟提醒。
 * - 如果那个时刻用户正在上另一门课：改成当前这门课下课前 5 分钟。
 * - 判断条件只看"提前 30 分钟那个时刻是否落在某节课中"，
 *   不是"今天前面上过课就提前"（见设计需求 §29）。
 * - 目标课一开始，提醒立即结束；上课期间不显示任何提醒。
 */
object ReminderPlanner {

    val NORMAL_LEAD: Duration = Duration.ofMinutes(30)
    val BEFORE_CLASS_ENDS: Duration = Duration.ofMinutes(5)

    /**
     * 算出 [target] 这节课的提醒出现时刻。
     *
     * [candidates] 是用来判断"那一刻是否在上课"的课程集合，通常是目标课当天
     * 加前一天的课（跨零点的情况）。目标课自身会被排除。
     */
    fun showTimeFor(target: ScheduledClass, candidates: List<ScheduledClass>): ReminderPlan {
        val normal = target.start.minus(NORMAL_LEAD)

        // 只看这一刻是否正好卡在某节课里面。前面上过课但已经下课了，不算。
        val blocking = candidates
            .asSequence()
            .filter { it.id != target.id }
            .filter { it.isRunningAt(normal) }
            .maxByOrNull { it.end }

        val raw = if (blocking != null) blocking.end.minus(BEFORE_CLASS_ENDS) else normal

        // 防御：无论如何提醒都必须早于目标课开始，否则就白提醒了。
        val showAt = if (raw.isBefore(target.start)) raw else target.start.minusMinutes(1)
        return ReminderPlan(target, showAt, blocking)
    }

    /**
     * 从 [from] 起 [horizonDays] 天内所有课的提醒计划，按出现时刻排序。
     */
    fun plan(
        resolver: ActiveSessionResolver,
        from: LocalDateTime,
        horizonDays: Int = 7,
    ): List<ReminderPlan> =
        resolver.upcomingClasses(from, horizonDays)
            .map { target ->
                val sameDay = resolver.classesOn(target.date)
                val dayBefore = resolver.classesOn(target.date.minusDays(1))
                showTimeFor(target, sameDay + dayBefore)
            }
            .sortedBy { it.showAt }

    /**
     * 现在应该展示哪条提醒（流体云 / 通知）。
     *
     * 已经到了 showAt、还没到目标课开始时间，就是它。没有就返回 null——
     * 上课期间不显示"正在上课"，用户知道自己在上什么课。
     */
    fun activeReminderAt(
        resolver: ActiveSessionResolver,
        now: LocalDateTime,
        horizonDays: Int = 2,
    ): ReminderPlan? =
        plan(resolver, now.minusHours(12), horizonDays)
            .filter { !now.isBefore(it.showAt) && now.isBefore(it.hideAt) }
            .minByOrNull { it.target.start }

    /** 下一次需要唤醒设备的时刻：最近一条还没到 showAt 的提醒。 */
    fun nextWakeUp(
        resolver: ActiveSessionResolver,
        now: LocalDateTime,
        horizonDays: Int = 7,
    ): ReminderPlan? =
        plan(resolver, now, horizonDays).firstOrNull { it.showAt.isAfter(now) }
}
