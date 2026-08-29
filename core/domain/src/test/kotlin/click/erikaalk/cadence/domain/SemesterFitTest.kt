package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SemesterFitTest {

    private fun schedule(weeks: List<WeekSet> = emptyList()) = NormalizedSchedule(
        sourceId = "lzu",
        semester = null,
        courses = weeks.mapIndexed { i, w ->
            NormalizedCourse(
                sourceCourseId = null,
                officialName = "课$i",
                sessions = listOf(
                    NormalizedSession(
                        sourceSessionId = null,
                        dayOfWeek = DayOfWeek.MONDAY,
                        startPeriod = 1,
                        endPeriod = 2,
                        weeks = w,
                    ),
                ),
            )
        },
        periodSchedule = null,
    )

    /** 真实课表就是这样：多数课 4-19 周，而首次启动默认 16 周。 */
    @Test
    fun `取所有课里最大的那个周次`() {
        val s = schedule(listOf(WeekSet.range(1, 18), WeekSet.range(4, 19), WeekSet.of(listOf(9, 11))))
        assertEquals(19, SemesterFit.lastWeekOf(s))
    }

    @Test
    fun `没有课就没有周次`() {
        assertNull(SemesterFit.lastWeekOf(schedule()))
    }
}
