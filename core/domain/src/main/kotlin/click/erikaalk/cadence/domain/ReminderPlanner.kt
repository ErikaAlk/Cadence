package click.erikaalk.cadence.domain

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 一条提醒：[showAt] 出现，[hideAt]（= 目标课开始）消失。
 */
data class ReminderPlan(
    val target: ScheduledClass,
    val showAt: ZonedDateTime,
    val hideAt: ZonedDateTime,
    /** 触发这条"提前 5 分钟"规则的当前课；正常提前 30 分钟时为 null。 */
    val blockedBy: ScheduledClass? = null,
) {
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
    private val maxLead = NORMAL_LEAD.plus(BEFORE_CLASS_ENDS)

    private fun showTimeFor(target: ClassInterval, normal: Instant, candidates: List<ClassInterval>, zone: ZoneId): ReminderPlan? {
        // 比较实际时刻，回拨时同一个钟点出现两次，也只会命中实际在上的课。
        var blocking: ClassInterval? = null
        val next = target.lesson.session
        for (candidate in candidates) {
            // intervalsOn 已按实际开始时刻排序，后续课程不会占用这个提醒时刻。
            if (candidate.start > normal) break
            if (normal >= candidate.end) continue
            // 同一堂课可能分行排课，各行周次不同。只在当天实际连排时省去课中提醒。
            val current = candidate.lesson.session
            if (candidate.lesson.date == target.lesson.date &&
                current.course.id == next.course.id && current.endPeriod + 1 == next.startPeriod &&
                current.location.orEmpty().trim() == next.location.orEmpty().trim() &&
                current.teacher.orEmpty().trim() == next.teacher.orEmpty().trim()
            ) return null
            if (blocking == null || candidate.end > blocking.end) blocking = candidate
        }

        val raw = if (blocking != null) blocking.end.minus(BEFORE_CLASS_ENDS) else normal

        // 防御：无论如何提醒都必须早于目标课开始，否则就白提醒了。
        val showAt = if (raw < target.start) raw else target.start.minusSeconds(60)
        return ReminderPlan(target.lesson, showAt.atZone(zone), target.start.atZone(zone), blocking?.lesson)
    }

    /** 按上课时刻遍历。每次命中后可收窄查询上限，长假期间也能查到下一节课。 */
    private inline fun forUpcoming(
        resolver: ActiveSessionResolver,
        from: ZonedDateTime,
        horizonDays: Int?,
        latestStart: () -> Instant?,
        onClass: (Instant) -> Unit = {},
        onRunning: (Instant) -> Unit = {},
        visit: (ReminderPlan) -> Unit,
    ) {
        val zone = from.zone
        val now = from.toInstant()
        for (date in resolver.classDatesFrom(from.toLocalDate(), horizonDays)) {
            val limit = latestStart()
            // 午夜过后可能回拨到前一天。按这一天首次出现的真实时刻判断查询上限。
            if (limit != null && date.atStartOfDay(zone).toInstant() > limit) return
            val classes = resolver.intervalsOn(date, zone)
            for (target in classes) {
                if (target.start <= now) {
                    if (now < target.end) onRunning(target.end)
                    continue
                }
                val latest = latestStart()
                if (latest != null && target.start > latest) return
                onClass(target.start)
                val normal = target.start.minus(NORMAL_LEAD)
                val normalDate = normal.atZone(zone).toLocalDate()
                val candidates = if (normalDate == date) classes else resolver.intervalsOn(normalDate, zone)
                visit(showTimeFor(target, normal, candidates, zone) ?: continue)
            }
        }
    }

    /**
     * 从 [from] 起 [horizonDays] 天内所有课的提醒计划，按出现时刻排序。
     */
    fun plan(
        resolver: ActiveSessionResolver,
        from: ZonedDateTime,
        horizonDays: Int = 7,
    ): List<ReminderPlan> = buildList {
        forUpcoming(resolver, from, horizonDays, { null }) { add(it) }
        sortBy { it.showAt }
    }

    /**
     * 现在应该展示哪条提醒（流体云 / 通知）。
     *
     * 已经到了 showAt、还没到目标课开始时间，就是它。没有就返回 null——
     * 上课期间不显示"正在上课"，用户知道自己在上什么课。
     */
    fun activeReminderAt(
        resolver: ActiveSessionResolver,
        now: ZonedDateTime,
        horizonDays: Int = 2,
    ): ReminderPlan? {
        val latest = now.toInstant().plus(maxLead)
        forUpcoming(resolver, now, horizonDays, { latest }) { plan ->
            if (plan.showAt <= now) return plan
        }
        return null
    }

    /** 默认查到学期末，避免隔周课或长假让提醒中断。 */
    fun nextWakeUp(
        resolver: ActiveSessionResolver,
        now: ZonedDateTime,
        horizonDays: Int? = null,
    ): ReminderPlan? = findWindow(resolver, now, horizonDays, includeActive = false).next

    data class Window(
        val active: ReminderPlan?,
        val next: ReminderPlan?,
        val nextStart: ZonedDateTime?,
        val currentEnd: ZonedDateTime?,
    )

    /** 当前已有提醒时，等它结束再安排下一条。连排课没有第二条提醒，仍需刷新小组件。 */
    fun window(resolver: ActiveSessionResolver, now: ZonedDateTime, notificationsAllowed: Boolean = true): Window =
        findWindow(resolver, now, horizonDays = null, includeActive = true, notificationsAllowed = notificationsAllowed)

    private fun findWindow(
        resolver: ActiveSessionResolver,
        now: ZonedDateTime,
        horizonDays: Int?,
        includeActive: Boolean,
        notificationsAllowed: Boolean = true,
    ): Window {
        var earliest: ReminderPlan? = null
        var latest: Instant? = null
        var nextStart: ZonedDateTime? = null
        var currentEnd: ZonedDateTime? = null
        forUpcoming(resolver, now, horizonDays, { latest }, onClass = {
            if (includeActive && nextStart == null) nextStart = it.atZone(now.zone)
            if (!notificationsAllowed) return Window(null, null, nextStart, currentEnd)
        }, onRunning = { end ->
            val previous = currentEnd
            if (includeActive && (previous == null || end < previous.toInstant())) currentEnd = end.atZone(now.zone)
        }) { plan ->
            if (includeActive && plan.showAt <= now) return Window(plan, null, nextStart, currentEnd)
            val current = earliest
            if (plan.showAt > now && (current == null || plan.showAt < current.showAt)) {
                earliest = plan
                latest = plan.showAt.toInstant().plus(maxLead)
            }
        }
        return Window(null, earliest, nextStart, currentEnd)
    }
}
