package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.Semester
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * 测试用作息，节次时间刻意与设计需求 §27-§29 的例子对齐：
 * 1-2 节 08:30-10:10，3-4 节 10:30-12:10，5-6 节 14:30-16:10。
 */
object TestSchedule {

    val periods = PeriodSchedule(
        id = "test",
        name = "测试作息",
        periods = listOf(
            PeriodDefinition(1, LocalTime.of(8, 30), LocalTime.of(9, 15)),
            PeriodDefinition(2, LocalTime.of(9, 25), LocalTime.of(10, 10)),
            PeriodDefinition(3, LocalTime.of(10, 30), LocalTime.of(11, 15)),
            PeriodDefinition(4, LocalTime.of(11, 25), LocalTime.of(12, 10)),
            PeriodDefinition(5, LocalTime.of(14, 30), LocalTime.of(15, 15)),
            PeriodDefinition(6, LocalTime.of(15, 25), LocalTime.of(16, 10)),
            PeriodDefinition(7, LocalTime.of(16, 30), LocalTime.of(17, 15)),
            PeriodDefinition(8, LocalTime.of(17, 25), LocalTime.of(18, 10)),
        ),
    )

    /** 2026-09-07 是周一，作为第 1 教学周的周一。 */
    val semesterStart: LocalDate = LocalDate.of(2026, 9, 7)

    fun semester(totalWeeks: Int = 16) = Semester(
        id = "sem",
        sourceId = "lzu",
        remoteTermId = "2026-2027-1",
        name = "2026-2027 学年第一学期",
        startDate = semesterStart,
        totalWeeks = totalWeeks,
        active = true,
    )

    fun course(
        id: String,
        name: String = id,
        sourceId: String = "lzu",
        hidden: Boolean = false,
    ) = Course(
        id = id,
        sourceId = sourceId,
        sourceCourseId = id,
        officialName = name,
        hidden = hidden,
    )

    fun session(
        id: String,
        course: Course,
        day: DayOfWeek,
        startPeriod: Int,
        endPeriod: Int,
        weeks: WeekSet = WeekSet.range(1, 16),
        location: String? = "天山堂 A110",
        teacher: String? = "张三",
        override: SessionOverride? = null,
    ) = EffectiveSession(
        session = CourseSession(
            id = id,
            courseId = course.id,
            sourceSessionId = id,
            dayOfWeek = day,
            startPeriod = startPeriod,
            endPeriod = endPeriod,
            weeks = weeks,
            teacher = teacher,
            location = location,
        ),
        course = course,
        override = override,
    )

    fun schedule(
        vararg sessions: EffectiveSession,
        totalWeeks: Int = 16,
        adjustments: List<DayAdjustment> = emptyList(),
    ) = Schedule(
        semester = semester(totalWeeks),
        sessions = sessions.toList(),
        defaultPeriods = periods,
        adjustments = adjustments,
    )

    fun resolver(
        vararg sessions: EffectiveSession,
        totalWeeks: Int = 16,
        adjustments: List<DayAdjustment> = emptyList(),
    ) = ActiveSessionResolver(schedule(*sessions, totalWeeks = totalWeeks, adjustments = adjustments))

    /** 第 [week] 教学周的星期 [day]。 */
    fun dateOf(week: Int, day: DayOfWeek): LocalDate =
        semesterStart.plusWeeks((week - 1).toLong()).plusDays((day.value - 1).toLong())
}
