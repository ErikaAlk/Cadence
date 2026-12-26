package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 拾笺把「没课的同学参加」的讲座加进课表：落到第几周星期几第几节，而且放进去以后
 * 课表真的只在那一天、那个时段显示它。作息见 [TestSchedule]（3-4 节 10:30-12:10）。
 */
class EventSlotTest {

    @Test
    fun `原日期仍上课或多个补课日使用同一课表时不重复添加活动`() {
        val ordinary = TestSchedule.resolver(adjustments = nationalDay.take(1))
        assertNull(ordinary.eventSlot(at(holidayTuesday, 10, 30), at(holidayTuesday, 12)))
        val duplicate = TestSchedule.resolver(
            adjustments = nationalDay + DayAdjustment(makeUpSunday.minusDays(1), holidayTuesday, "补课"),
        )
        assertNull(duplicate.eventSlot(at(makeUpSunday, 10, 30), at(makeUpSunday, 12)))
    }

    private val lectureDay = TestSchedule.dateOf(3, THURSDAY)
    private val makeUpSunday = TestSchedule.dateOf(2, SUNDAY)
    private val holidayTuesday = TestSchedule.dateOf(5, TUESDAY)
    private val nationalDay = listOf(
        DayAdjustment(makeUpSunday, holidayTuesday, "调休"),
        DayAdjustment(holidayTuesday, null, "国庆"),
    )
    private val resolver = TestSchedule.resolver(adjustments = nationalDay)

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = LocalDateTime.of(date, LocalTime.of(hour, minute))

    /** 按算出来的格子放一节手动课，看课表哪天显示它。 */
    private fun placed(slot: EventSlot): Map<LocalDate, ScheduledClass> {
        val lecture = TestSchedule.course("ext", "前沿交叉讲座", sourceId = "manual")
        val session = TestSchedule.session("ext", lecture, slot.dayOfWeek, slot.startPeriod, slot.endPeriod,
            weeks = WeekSet.of(slot.week))
        val r = TestSchedule.resolver(session, adjustments = nationalDay)
        return (0L until 16 * 7L).map { TestSchedule.semesterStart.plusDays(it) }
            .mapNotNull { day -> r.classesOn(day).singleOrNull()?.let { day to it } }
            .toMap()
    }

    @Test
    fun `十点半到十二点的讲座落在那天的3-4节，只在那天显示`() {
        val slot = resolver.eventSlot(at(lectureDay, 10, 30), at(lectureDay, 12))!!

        assertEquals(EventSlot(3, THURSDAY, 3, 4), slot)
        val shown = placed(slot)
        assertEquals(setOf(lectureDay), shown.keys)
        assertEquals(at(lectureDay, 10, 30), shown.getValue(lectureDay).start)
    }

    @Test
    fun `调休那天的活动挂在被换过来那天的周次上，照样只在调休那天显示`() {
        val slot = resolver.eventSlot(at(makeUpSunday, 14, 30), at(makeUpSunday, 16))!!

        assertEquals(EventSlot(5, TUESDAY, 5, 6), slot)
        assertEquals(setOf(makeUpSunday), placed(slot).keys)
    }

    @Test
    fun `放假那天、学期外、跨天、盖不到任何一节的都放不进去`() {
        assertNull(resolver.eventSlot(at(holidayTuesday, 10, 30), at(holidayTuesday, 12)))
        val beforeTerm = TestSchedule.semesterStart.minusDays(3)
        assertNull(resolver.eventSlot(at(beforeTerm, 10, 30), at(beforeTerm, 12)))
        assertNull(resolver.eventSlot(at(lectureDay, 22), at(lectureDay.plusDays(1), 1)))
        assertNull("午休时段没有节次", resolver.eventSlot(at(lectureDay, 12, 20), at(lectureDay, 14)))
        assertNull(resolver.eventSlot(at(lectureDay, 12), at(lectureDay, 10, 30)))
    }

    @Test
    fun `被换过来那天自己照常上课时不放，免得两天都显示`() {
        val odd = listOf(DayAdjustment(makeUpSunday, TestSchedule.dateOf(5, TUESDAY), "调休"))
        val r = TestSchedule.resolver(adjustments = odd)
        assertNull(r.eventSlot(at(makeUpSunday, 10, 30), at(makeUpSunday, 12)))
    }
}
