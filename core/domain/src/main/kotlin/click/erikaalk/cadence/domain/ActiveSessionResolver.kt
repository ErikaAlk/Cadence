package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.Schedule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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

/** 课表网格里的一格来源：本周上不上，决定它是正常显示还是淡化。 */
data class WeekGridEntry(
    val session: EffectiveSession,
    val activeThisWeek: Boolean,
)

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

    // ── 教学周 ──────────────────────────────────────────────

    /** 该日期属于第几教学周；学期外返回 null。 */
    fun teachingWeekOf(date: LocalDate): Int? {
        val s = semester ?: return null
        val diff = ChronoUnit.WEEKS.between(s.firstMonday, TeachingWeeks.mondayOf(date)).toInt()
        val week = diff + 1
        return if (week in 1..s.totalWeeks) week else null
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
     */
    fun weekGrid(week: Int): List<WeekGridEntry> =
        visibleSessions.map { WeekGridEntry(it, week in it.weeks) }

    // ── 某天 ────────────────────────────────────────────────

    /** 这一天真正要上的课，按开始时间排序。本周不上的、隐藏的都不在内。 */
    fun classesOn(date: LocalDate): List<ScheduledClass> {
        val week = teachingWeekOf(date) ?: return emptyList()
        return visibleSessions
            .asSequence()
            .filter { it.dayOfWeek == date.dayOfWeek && week in it.weeks }
            .mapNotNull { toScheduledClass(it, date, week) }
            .sortedWith(compareBy({ it.start }, { it.end }))
            .toList()
    }

    private fun toScheduledClass(session: EffectiveSession, date: LocalDate, week: Int): ScheduledClass? {
        val periods = schedule.periodsFor(session)
        val start = periods.startOf(session.startPeriod)
            ?: schedule.defaultPeriods.startOf(session.startPeriod)
            ?: return null
        val end = periods.endOf(session.endPeriod)
            ?: schedule.defaultPeriods.endOf(session.endPeriod)
            ?: return null
        return ScheduledClass(
            session = session,
            date = date,
            week = week,
            start = LocalDateTime.of(date, start),
            end = LocalDateTime.of(date, endOrLater(start, end)),
        )
    }

    /** 防御脏作息数据：结束时间早于开始时间时至少给一分钟，不要产生负长度的课。 */
    private fun endOrLater(start: LocalTime, end: LocalTime): LocalTime =
        if (end.isAfter(start)) end else start.plusMinutes(1)

    // ── 此刻 ────────────────────────────────────────────────

    /** 此刻正在上的课；课间或没课时为 null。 */
    fun currentClass(at: LocalDateTime): ScheduledClass? =
        classesOn(at.toLocalDate()).firstOrNull { it.isRunningAt(at) }

    fun isInClass(at: LocalDateTime): Boolean = currentClass(at) != null

    /** [from] 之后的下一节课；[horizonDays] 天内找不到就返回 null。 */
    fun nextClass(from: LocalDateTime, horizonDays: Int = DEFAULT_HORIZON_DAYS): ScheduledClass? =
        upcomingClasses(from, horizonDays).firstOrNull()

    /** [from] 之后的所有课，按时间排序。 */
    fun upcomingClasses(
        from: LocalDateTime,
        horizonDays: Int = DEFAULT_HORIZON_DAYS,
        limit: Int = Int.MAX_VALUE,
    ): List<ScheduledClass> {
        val result = mutableListOf<ScheduledClass>()
        var date = from.toLocalDate()
        val lastDate = date.plusDays(horizonDays.toLong())
        while (!date.isAfter(lastDate) && result.size < limit) {
            for (c in classesOn(date)) {
                if (c.start.isAfter(from)) {
                    result += c
                    if (result.size >= limit) break
                }
            }
            date = date.plusDays(1)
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
    }
}
