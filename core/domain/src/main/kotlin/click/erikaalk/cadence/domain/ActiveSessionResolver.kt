package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.PartnerSession
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.Semester
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * 一节真正会发生的课：某个 session 落在某个具体日期上。
 */
data class ScheduledClass(
    val session: EffectiveSession,
    val date: LocalDate,
    val week: Int,
    val start: LocalDateTime,
    val end: LocalDateTime,
) {
    val course get() = session.course
    val id: String get() = "${session.id}@$date"

    fun isRunningAt(at: LocalDateTime): Boolean = !at.isBefore(start) && at.isBefore(end)
}

/**
 * 叠加显示的 TA 的一节课，已经对齐到我的周次和节次行。
 *
 * [startPeriod]..[endPeriod] 是**我的**节次号：对方多半是另一所学校，
 * 他的「第 3 节」和我的不是同一段时间，所以按时间重新落格，不照抄节次号。
 *
 * [day] 是画在哪一列。调休那天画的是被换过来那天的课，不一定等于
 * [PartnerSession.dayOfWeek]，和 [WeekGridEntry.day] 是同一个道理。
 */
data class PartnerGridEntry(
    val session: PartnerSession,
    val day: DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
)

/**
 * 课表网格里的一格来源：本周上不上，决定它是正常显示还是淡化。
 * [day] 是画在哪一列——调休那天上的是别的星期的课，不一定等于 `session.dayOfWeek`。
 */
data class WeekGridEntry(
    val session: EffectiveSession,
    val activeThisWeek: Boolean,
    val day: DayOfWeek = session.dayOfWeek,
)

/** [partnerCover] 的一块：TA 的一节课，以及它盖住的我的课。 */
data class PartnerCover(
    val entry: PartnerGridEntry,
    /** 被它整块盖在下面的我的课。空的话这一格本来就只有 TA 有课。 */
    val covered: List<WeekGridEntry>,
)

/**
 * **TA 的课全画，撞车的那节盖在我的上面。**
 *
 * 早先的做法是 TA 只填我的空格、撞车只在我的块上点一个点。那样"我们俩这节都有课"
 * 能看出来，"TA 这节上的是什么"看不出来——而情侣课表要回答的正是后者。
 * 所以撞车的格子由 TA 那块顶上去，颜色换成「一起上课」那个，我的课名让位。
 *
 * 不分车道是故意的：并排会把两边一起挤成半格宽，课名截成「计⋯天⋯」，
 * 两个人的课都读不出来。盖住之后至少上面那层是完整的，
 * 底下那节还能点开看（[covered]）。
 */
fun partnerCover(mine: List<WeekGridEntry>, theirs: List<PartnerGridEntry>): List<PartnerCover> {
    fun clash(t: PartnerGridEntry, m: WeekGridEntry) =
        t.startPeriod <= m.session.endPeriod && m.session.startPeriod <= t.endPeriod
    if (theirs.isEmpty()) return emptyList()
    val ordered = mine.sortedByDescending { it.activeThisWeek }
    return theirs.map { t -> PartnerCover(t, ordered.filter { clash(t, it) }) }
}

/**
 * 教学周与日期之间的换算。**日期 ↔ 周次的算术只许写在这里**，
 * 见 CLAUDE.md 不变量 1；[ActiveSessionResolver] 自己也走它。
 */
object TeachingWeeks {

    /** [date] 所在周的周一。 */
    fun mondayOf(date: LocalDate): LocalDate =
        date.minusDays((date.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())

    /**
     * 要让 [date] 落在第 [week] 教学周，第 1 教学周的周一得是哪天。
     *
     * 设置里的"本周是第几周"用它反算开学日期：教务页面上当前周次是直接写着的，
     * 而开学日期要自己往回数，让用户填前者错得少得多。
     */
    fun firstMondayFor(date: LocalDate, week: Int): LocalDate =
        mondayOf(date).minusWeeks((week - 1).toLong())
}

/**
 * **全项目唯一的"这天到底有哪些课"判定。**
 *
 * Timetable / Widget / ReminderEngine / 流体云 全部从这里取数。
 * 任何模块自己写单双周判断都是 bug，见 CLAUDE.md 不变量 1。
 */
class ActiveSessionResolver(val schedule: Schedule) {

    private val semester = schedule.semester

    /** 隐藏的课程不参与任何计算，连网格都不画。 */
    private val visibleSessions: List<EffectiveSession> =
        schedule.sessions.filter { !it.course.hidden }
    val allCoursesHidden: Boolean get() = schedule.sessions.isNotEmpty() && visibleSessions.isEmpty()
    private val byDay = visibleSessions.groupBy { it.dayOfWeek }

    private val adjustments: Map<LocalDate, DayAdjustment> = schedule.adjustments.associateBy { it.date }

    // ── 教学周 ──────────────────────────────────────────────

    /** 该日期属于第几教学周；学期外返回 null。 */
    fun teachingWeekOf(date: LocalDate): Int? {
        val s = semester ?: return null
        return weekOn(s.firstMonday, date, 0, s.totalWeeks)
    }

    fun isWithinSemester(date: LocalDate): Boolean = teachingWeekOf(date) != null

    /** 第 [week] 教学周的周一到周日。 */
    fun datesOfWeek(week: Int): List<LocalDate> {
        val s = semester ?: return emptyList()
        val monday = s.firstMonday.plusWeeks((week - 1).toLong())
        return (0..6).map { monday.plusDays(it.toLong()) }
    }

    fun mondayOfWeek(week: Int): LocalDate? =
        semester?.firstMonday?.plusWeeks((week - 1).toLong())

    val totalWeeks: Int get() = semester?.totalWeeks ?: 0

    /**
     * 当前应该默认显示第几周：学期内就是当周；
     * 开学前显示第 1 周，学期结束后显示最后一周。
     */
    fun displayWeekFor(date: LocalDate): Int {
        val s = semester ?: return 1
        teachingWeekOf(date)?.let { return it }
        return if (date.isBefore(s.firstMonday)) 1 else s.totalWeeks
    }

    // ── 网格 ────────────────────────────────────────────────

    /**
     * 第 [week] 周的网格数据，**含**本周不上的课（[WeekGridEntry.activeThisWeek] = false），
     * 由 UI 决定淡化还是隐藏。除网格外的任何地方都不许用 activeThisWeek = false 的那些。
     *
     * 校历改过的那几天按 [classesOn] 来：放假那天原来的课全部算不上，
     * 调休那天画的是被换过来的课。
     */
    fun weekGrid(week: Int): List<WeekGridEntry> {
        val dates = datesOfWeek(week)
        if (dates.isEmpty()) return visibleSessions.map { WeekGridEntry(it, week in it.weeks) }
        return dates.flatMap { date ->
            val usual = byDay[date.dayOfWeek].orEmpty()
            if (date !in adjustments) {
                usual.map { WeekGridEntry(it, week in it.weeks) }
            } else {
                val held = classesOn(date).map { it.session }
                held.map { WeekGridEntry(it, true, date.dayOfWeek) } +
                    (usual - held.toSet()).map { WeekGridEntry(it, false, date.dayOfWeek) }
            }
        }
    }

    /**
     * TA 的课在我的第 [week] 周网格里落在哪儿。
     *
     * **周次对齐走日期，不走偏移量。** 两个人开学日期不同是常态，
     * 换算成同一个周一再算回对方的教学周，比让用户填一个"差几周"准，
     * 换学期时也不用重新填。对方没填开学日期就无法对齐，返回空——
     * 猜一个偏移会让整张表悄悄错开一周，那正是不变量 10b 里说的那种错法。
     *
     * [weekOffset] 是**用户自己在设置里挪的**那几周，默认 0。它加在算出来的周次上，
     * 只为救"对方那份文件里的开学日期填错了"这种情况——程序仍然一周都不猜。
     *
     * **校历对 TA 一样生效**：对方那份文件里只有「第几周星期几」，放假调休它也不知道
     * （`scheduleDateRules` 是换作息用的，不是节假日），所以和我这边走同一张校历——
     * 放假那天 TA 的课不画，调休那天画的是被换过来那天的课，周次同样按那天算。
     *
     * 只返回对方**本周确实要上**的课：叠加层没有"淡化非本周"这一说，
     * 那是自己课表才有的信息，别人的非本周课只会让格子更挤。
     */
    fun partnerGrid(
        partner: PartnerSchedule,
        week: Int,
        weekOffset: Int = 0,
    ): List<PartnerGridEntry> {
        val theirMonday = partner.firstMonday ?: return emptyList()
        val periods = schedule.defaultPeriods
        return datesOfWeek(week).flatMap { date ->
            val adjustment = adjustments[date]
            val source = if (adjustment == null) date else adjustment.classesOf ?: return@flatMap emptyList()
            val theirWeek = weekOn(theirMonday, source, weekOffset, partner.totalWeeks)
                ?: return@flatMap emptyList()
            partner.sessionsOn(source.dayOfWeek).mapNotNull { s ->
                if (theirWeek !in s.weeks) return@mapNotNull null
                val range = periods.periodsCovering(s.startTime, s.endTime) ?: return@mapNotNull null
                PartnerGridEntry(s, date.dayOfWeek, range.first, range.last)
            }
        }
    }

    private fun weekOn(
        firstMonday: LocalDate,
        date: LocalDate,
        weekOffset: Int,
        totalWeeks: Int,
    ): Int? {
        val week = ChronoUnit.WEEKS.between(firstMonday, TeachingWeeks.mondayOf(date)) + 1 + weekOffset
        return if (week in 1L..totalWeeks.toLong()) week.toInt() else null
    }

    // ── 某天 ────────────────────────────────────────────────

    /** 校历对这天的改动（放假或调休）；平常日子是 null。 */
    fun adjustmentOn(date: LocalDate): DayAdjustment? = adjustments[date]

    /** 从原定日期查看时，只列出校历中这门课实际安排的补课。 */
    fun sessionAdjustments(date: LocalDate, sessionId: String): List<DayAdjustment> {
        val change = adjustmentOn(date) ?: return emptyList()
        fun heldOn(day: LocalDate) = lessonsOn(day).any { it.session.id == sessionId }
        if (change.classesOf != null && heldOn(date)) return listOf(change)
        return adjustments.values.filter { it.classesOf == date && heldOn(it.date) }
            .sortedBy { it.date }
            .ifEmpty { if (change.classesOf == null) listOf(change) else emptyList() }
    }

    /** 一次性活动只能写入恰好在指定日期出现一次的教学日。 */
    internal fun uniqueTeachingDate(date: LocalDate): LocalDate? {
        if (!isWithinSemester(date)) return null
        val source = if (date in adjustments) adjustments[date]?.classesOf ?: return null else date
        if (source != date && source !in adjustments) return null
        if (adjustments.values.any { it.date != date && it.classesOf == source && isWithinSemester(it.date) }) {
            return null
        }
        return source
    }

    /**
     * 按校历这天上不上班：平常周一到周五上班、周末休息；放假那天休息，调休补班那天上班（哪怕是周末）。
     * 只看校历，和学期、有没有课都无关。
     */
    fun isWorkday(date: LocalDate): Boolean {
        val adjustment = adjustments[date] ?: return date.dayOfWeek !in WEEKEND
        return adjustment.classesOf != null
    }

    /**
     * 这一天真正要上的课，按开始时间排序。本周不上的、隐藏的、放假的都不在内；
     * 调休那天上的是被换过来那天的课，周次也按那天算。
     */
    fun classesOn(date: LocalDate): List<ScheduledClass> =
        lessonsOn(date).toMutableList().apply { sortWith(compareBy({ it.start }, { it.end })) }

    /** 调用方按本地钟点或实际时刻排序，跨时区查询无需先按钟点排一次。 */
    internal fun lessonsOn(date: LocalDate): Sequence<ScheduledClass> {
        val adjustment = adjustments[date]
        if (adjustment != null && !isWithinSemester(date)) return emptySequence()
        val source = if (adjustment == null) date else adjustment.classesOf ?: return emptySequence()
        val sessions = byDay[source.dayOfWeek] ?: return emptySequence()
        val week = teachingWeekOf(source) ?: return emptySequence()
        return sessions
            .asSequence()
            .filter { week in it.weeks }
            .mapNotNull { toScheduledClass(it, date, week) }
    }

    /**
     * 小组件该显示哪天：今天还有没下课的就是今天；今天的课上完了（或者本来就没课）就是明天。
     */
    fun agendaDayAt(at: LocalDateTime): LocalDate = agendaAt(at).first

    fun agendaAt(at: LocalDateTime, maxRows: Int = Int.MAX_VALUE): Pair<LocalDate, List<ScheduledClass>> {
        val (day, intervals) = agendaAt(at.atZone(ZoneOffset.UTC), maxRows)
        return day to intervals.map { it.lesson }
    }

    fun agendaAt(at: ZonedDateTime, maxRows: Int = Int.MAX_VALUE): Pair<LocalDate, List<ClassInterval>> {
        require(maxRows > 0)
        val today = at.toLocalDate()
        val now = at.toInstant()
        val classes = intervalsOn(today, at.zone)
        if (classes.any { it.end > now }) {
            if (classes.size <= maxRows) return today to classes
            // 按开始时间排列的课可能彼此重叠，优先移除已经结束的课程。
            var excess = classes.size - maxRows
            val rows = classes.asSequence().filter { item ->
                if (excess > 0 && item.end <= now) {
                    excess--
                    false
                } else true
            }.take(maxRows).toList()
            return today to rows
        }
        val tomorrow = today.plusDays(1).atStartOfDay(at.zone).toLocalDate()
        val next = intervalsOn(tomorrow, at.zone)
        return tomorrow to if (next.size > maxRows) next.take(maxRows) else next
    }

    private fun toScheduledClass(session: EffectiveSession, date: LocalDate, week: Int): ScheduledClass? {
        val periods = schedule.periodsFor(session)
        val start = periods.startOf(session.startPeriod)
            ?: schedule.defaultPeriods.startOf(session.startPeriod)
            ?: return null
        val end = periods.endOf(session.endPeriod)
            ?: schedule.defaultPeriods.endOf(session.endPeriod)
            ?: return null
        val startAt = date.atTime(start)
        return ScheduledClass(
            session = session,
            date = date,
            week = week,
            start = startAt,
            end = if (end.isAfter(start)) date.atTime(end) else startAt.plusMinutes(1),
        )
    }

    // ── 此刻 ────────────────────────────────────────────────

    /** 此刻正在上的课；课间或没课时为 null。 */
    fun currentClass(at: LocalDateTime): ScheduledClass? =
        classesOn(at.toLocalDate()).firstOrNull { it.isRunningAt(at) }

    fun isInClass(at: LocalDateTime): Boolean = currentClass(at) != null

    /** [from] 之后的下一节课。[horizonDays] 为 null 时一直查到学期结束。 */
    fun nextClass(from: LocalDateTime, horizonDays: Int? = DEFAULT_HORIZON_DAYS): ScheduledClass? =
        upcomingClasses(from, horizonDays, limit = 1).firstOrNull()

    fun nextClass(from: ZonedDateTime, horizonDays: Int? = DEFAULT_HORIZON_DAYS): ClassInterval? {
        val now = from.toInstant()
        for (date in classDatesFrom(from.toLocalDate(), horizonDays)) {
            intervalsOn(date, from.zone).firstOrNull { it.start > now }?.let { return it }
        }
        return null
    }

    internal fun classDatesFrom(today: LocalDate, horizonDays: Int?): Sequence<LocalDate> {
        val term = semester ?: return emptySequence()
        if (visibleSessions.isEmpty() || !Semester.supports(term.startDate, term.totalWeeks)) return emptySequence()
        val first = maxOf(today, term.firstMonday)
        val end = term.lastDay
        if (first > end || (horizonDays != null && horizonDays < 0)) return emptySequence()
        val last = horizonDays?.let { minOf(end, today.plusDays(it.toLong())) } ?: end
        if (first > last) return emptySequence()
        // 调休日可能借用其他星期的课，交给 classesOn 按校历处理。
        return generateSequence(first) { if (it < last) it.plusDays(1) else null }
            .filter { it.dayOfWeek in byDay || it in adjustments }
    }

    /** [from] 之后的所有课，按时间排序。 */
    fun upcomingClasses(
        from: LocalDateTime,
        horizonDays: Int? = DEFAULT_HORIZON_DAYS,
        limit: Int = Int.MAX_VALUE,
    ): List<ScheduledClass> {
        if (limit <= 0) return emptyList()
        val result = mutableListOf<ScheduledClass>()
        for (date in classDatesFrom(from.toLocalDate(), horizonDays)) {
            for (c in classesOn(date)) {
                if (c.start.isAfter(from)) {
                    result += c
                    if (result.size >= limit) return result
                }
            }
        }
        return result
    }

    /** 今天的课是不是都上完了（今天有课，但没有一节在 [at] 之后开始）。 */
    fun todayFinished(at: LocalDateTime): Boolean {
        val today = classesOn(at.toLocalDate())
        return today.isNotEmpty() && today.none { it.end.isAfter(at) }
    }

    companion object {
        const val DEFAULT_HORIZON_DAYS = 14
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    }
}
