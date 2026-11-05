package click.erikaalk.cadence.domain

import click.erikaalk.cadence.domain.TestSchedule.dateOf
import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.PlanItem
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanGridTest {

    private fun plan(
        id: String,
        date: LocalDate,
        start: LocalTime? = null,
        end: LocalTime? = null,
        done: Boolean = false,
        createdAt: Long = 0,
    ) = PlanItem(
        id = id,
        source = PlanItem.SOURCE_USER,
        title = id,
        date = date,
        start = start,
        end = end,
        done = done,
        createdAt = Instant.ofEpochMilli(createdAt),
        updatedAt = Instant.ofEpochMilli(createdAt),
    )

    private val wednesday = dateOf(3, DayOfWeek.WEDNESDAY)

    @Test
    fun `定了时间的计划按时间落到节次上，画在那一天那一列`() {
        val week = TestSchedule.resolver().planWeek(3, listOf(plan("复习", wednesday, LocalTime.of(14, 30), LocalTime.of(16, 10))))

        val entry = week.grid.single()
        assertEquals("复习", entry.plan.id)
        assertEquals(DayOfWeek.WEDNESDAY, entry.day)
        assertEquals(5, entry.startPeriod)
        assertEquals(6, entry.endPeriod)
        assertTrue(week.loose.isEmpty())
    }

    @Test
    fun `当天待办、午休和深夜的计划落不到格子上，放在那一天的待办行，一项都不丢`() {
        val week = TestSchedule.resolver().planWeek(
            3,
            listOf(
                plan("待办", wednesday),
                plan("午休", wednesday, LocalTime.of(12, 30), LocalTime.of(13, 30)),
                plan("深夜", wednesday, LocalTime.of(22, 0), LocalTime.of(23, 0)),
            ),
        )

        assertTrue(week.grid.isEmpty())
        // 定了时间的排前面，按时间；待办排最后
        assertEquals(listOf("午休", "深夜", "待办"), week.loose.getValue(DayOfWeek.WEDNESDAY).map { it.id })
    }

    @Test
    fun `别的周的计划不进这一周`() {
        val week = TestSchedule.resolver().planWeek(4, listOf(plan("复习", wednesday, LocalTime.of(14, 30), LocalTime.of(16, 10))))

        assertTrue(week.grid.isEmpty())
        assertTrue(week.loose.isEmpty())
    }

    @Test
    fun `放假那天的课没了，计划还在那天`() {
        val resolver = TestSchedule.resolver(adjustments = listOf(DayAdjustment(wednesday, classesOf = null, label = "放假")))

        val week = resolver.planWeek(3, listOf(plan("复习", wednesday, LocalTime.of(14, 30), LocalTime.of(16, 10))))

        assertEquals(DayOfWeek.WEDNESDAY, week.grid.single().day)
    }

    @Test
    fun `调休那天上别的日子的课，计划不跟着挪`() {
        val saturday = dateOf(3, DayOfWeek.SATURDAY)
        val resolver = TestSchedule.resolver(
            adjustments = listOf(DayAdjustment(saturday, classesOf = dateOf(3, DayOfWeek.MONDAY), label = "调休")),
        )

        val week = resolver.planWeek(3, listOf(plan("复习", saturday, LocalTime.of(14, 30), LocalTime.of(16, 10))))

        assertEquals(DayOfWeek.SATURDAY, week.grid.single().day)
    }

    @Test
    fun `学期外的日子哪一周都翻不到，但是读得出它不在学期里`() {
        val resolver = TestSchedule.resolver()
        val winter = plan("寒假", TestSchedule.semesterStart.plusWeeks(20), LocalTime.of(14, 30), LocalTime.of(16, 10))

        assertNull(resolver.teachingWeekOf(winter.date))
        (1..16).forEach { assertTrue(resolver.planWeek(it, listOf(winter)).grid.isEmpty()) }
    }

    @Test
    fun `计划页：之前没做完的在最前面，之前做完的不列，今天和以后的按天分组`() {
        val today = wednesday
        val agenda = planAgenda(
            listOf(
                plan("昨天没做完", today.minusDays(1)),
                plan("前天没做完", today.minusDays(2)),
                plan("昨天做完了", today.minusDays(1), done = true),
                plan("今天做完了", today, done = true),
                plan("今天晚上", today, LocalTime.of(19, 0), LocalTime.of(20, 0)),
                plan("明天", today.plusDays(1)),
            ),
            today,
        )

        assertEquals(listOf("前天没做完", "昨天没做完"), agenda.overdue.map { it.id })
        assertEquals(listOf(today, today.plusDays(1)), agenda.days.map { it.first })
        // 同一天里定了时间的排在待办前面
        assertEquals(listOf("今天晚上", "今天做完了"), agenda.days[0].second.map { it.id })
        assertEquals(listOf("明天"), agenda.days[1].second.map { it.id })
    }

    @Test
    fun `对外接口的日期和时间写错了报 IllegalArgumentException，它才能穿过 Binder`() {
        assertEquals(LocalDate.of(2026, 11, 9), PlanText.date("2026-11-09"))
        assertEquals(LocalTime.of(19, 5), PlanText.time("19:05"))
        assertEquals("19:05", PlanText.time(LocalTime.of(19, 5)))
        assertFailsWith<IllegalArgumentException> { PlanText.date("11月9日") }
        assertFailsWith<IllegalArgumentException> { PlanText.date("2026-02-30") }
        assertFailsWith<IllegalArgumentException> { PlanText.time("7:5") }
        assertFailsWith<IllegalArgumentException> { PlanText.time("25:00") }
        assertFailsWith<IllegalArgumentException> { PlanText.time("24:00") }
    }
}
