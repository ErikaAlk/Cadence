package click.erikaalk.cadence.reminder

import click.erikaalk.cadence.data.CadenceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 唤醒策略。钉住的是 ColorOS 上踩过的坑：显示期间的刷新如果不走闹钟级 API，
 * 会被系统加窗口拖到十几分钟后，胶囊上的分钟数就不动了，上课了也不消失。
 */
class ReminderWakeTest {

    private val now = LocalDateTime.of(2026, 9, 2, 14, 0).atZone(ZoneOffset.UTC)
    private val classStart = now.plusMinutes(30)

    @Test
    fun `只有开启准点提醒且系统允许时才能显示倒计时`() {
        val settings = CadenceSettings(remindersEnabled = true, punctualReminders = true)
        val denied = settings.canRefreshOnTime(exact = false)
        assertEquals(false, denied)
        assertEquals("14:30", chipText(now, classStart, denied))
        assertEquals(Wake(now.plusMinutes(10), false), nextWake(now, classStart, null, denied))
        assertTrue(settings.canRefreshOnTime(exact = true))
        assertEquals(false, settings.copy(remindersEnabled = false).canRefreshOnTime(exact = true))
        assertEquals(false, settings.copy(punctualReminders = false).canRefreshOnTime(exact = true))
    }

    @Test
    fun `下课时刷新小组件且不推迟更早的课前提醒`() {
        val end = now.plusMinutes(15)
        assertEquals(Wake(end, true), nextWake(now, null, null, true, currentEndAt = end))
        assertEquals(Wake(end, false), nextWake(now, null, null, false, access = ReminderAccess.APP_BLOCKED, currentEndAt = end))
        val earlier = now.plusMinutes(5)
        assertEquals(Wake(earlier, true), nextWake(now, null, earlier, true, currentEndAt = end))
        assertNull(nextWake(now, null, null, true, currentEndAt = end, hasWidgets = { false }))
        assertEquals(Wake(classStart, true),
            nextWake(now, null, classStart, true, currentEndAt = end, hasWidgets = { false }))
    }

    @Test
    fun `连排课省去提醒后仍在该节开始时刷新小组件`() {
        val start = now.plusMinutes(5)
        val later = now.plusHours(2)
        assertEquals(Wake(start, true), nextWake(now, null, null, true, upcomingStartAt = start))
        assertEquals(Wake(start, true), nextWake(now, null, later, true, upcomingStartAt = start))
        assertEquals(Wake(start, true), nextWake(now, later, null, true, liveUpdate = false, upcomingStartAt = start))
        assertEquals(Wake(start, true), nextWake(now, null, start, true, upcomingStartAt = later))
    }

    @Test
    fun `通知被系统关闭时只保留上课时刻的刷新`() {
        for (access in listOf(ReminderAccess.APP_BLOCKED, ReminderAccess.CHANNEL_BLOCKED)) {
            val wake = nextWake(now, classStart, null, punctual = true, liveUpdate = true, access = access)
            assertEquals(access.name, Wake(classStart, true), wake)
        }
    }

    @Test
    fun `未获通知权限时不为尚未到达的提前提醒唤醒`() {
        val before = now.minusHours(3)
        for (access in listOf(ReminderAccess.APP_BLOCKED, ReminderAccess.CHANNEL_BLOCKED)) {
            assertNull(nextWake(before, null, now, punctual = true, access = access))
            for (punctual in listOf(true, false)) {
                val wake = nextWake(before, null, now, punctual, access = access, upcomingStartAt = classStart)
                assertEquals(Wake(classStart, punctual), wake)
            }
        }
    }

    @Test
    fun `普通通知由系统倒计时直到上课才唤醒`() {
        for (punctual in listOf(true, false)) {
            val wake = nextWake(now, classStart, null, punctual, liveUpdate = false)
            assertEquals(Wake(classStart, punctual), wake)
        }
    }

    @Test
    fun `显示期间每到整分钟刷新，而且刷新也是准点闹钟`() {
        val wake = nextWake(now.plusSeconds(20), activeHideAt = classStart, upcomingShowAt = null, punctual = true)
        assertEquals(now.plusMinutes(1), wake?.at)
        assertTrue("刷新必须走 setAlarmClock，否则 ColorOS 会给它加窗口", wake!!.punctual)
    }

    @Test
    fun `回拨后的倒计时刷新不会排到过去`() {
        val zone = ZoneId.of("America/New_York")
        val secondHour = Instant.parse("2026-11-01T06:43:12Z").atZone(zone)
        val hide = secondHour.plusMinutes(27).withSecond(0)
        val wake = nextWake(secondHour, hide, null, punctual = true)
        assertEquals(Instant.parse("2026-11-01T06:44:00Z"), wake?.at?.toInstant())
        assertEquals("27 min", chipText(secondHour, hide, punctual = true))
    }

    @Test
    fun `刷新不越过上课那一刻`() {
        val wake = nextWake(now.plusMinutes(29).plusSeconds(1), activeHideAt = classStart, upcomingShowAt = null, punctual = true)
        assertEquals(classStart, wake?.at)
    }

    @Test
    fun `关掉准点提醒后退回 10 分钟一次的普通闹钟`() {
        val wake = nextWake(now, activeHideAt = classStart, upcomingShowAt = null, punctual = false)
        assertEquals(now.plusMinutes(10), wake?.at)
        assertEquals(false, wake?.punctual)
    }

    @Test
    fun `没在显示时等下一条提醒出现`() {
        val showAt = now.plusHours(2)
        val wake = nextWake(now, activeHideAt = null, upcomingShowAt = showAt, punctual = true)
        assertEquals(showAt, wake?.at)
        assertTrue(wake!!.punctual)
    }

    @Test
    fun `没有任何提醒时不排闹钟`() {
        assertNull(nextWake(now, activeHideAt = null, upcomingShowAt = null, punctual = true))
    }

    @Test
    fun `闹钟晚到一点，胶囊上的分钟数不会少一分钟`() {
        assertEquals("30 min", chipText(now, classStart, punctual = true))
        assertEquals("30 min", chipText(now.plusNanos(300_000_000), classStart, punctual = true))
        assertEquals("29 min", chipText(now.plusMinutes(1), classStart, punctual = true))
        assertEquals("1 min", chipText(classStart.minusSeconds(1), classStart, punctual = true))
    }

    @Test
    fun `不能准时刷新时胶囊写上课时间`() {
        assertEquals("14:30", chipText(now, classStart, punctual = false))
    }

    @Test
    fun `标题带地点，没有地点就只有课名`() {
        assertEquals("中日文化对比 · 秦岭堂B201", reminderTitle("中日文化对比", "秦岭堂B201"))
        assertEquals("中日文化对比", reminderTitle("中日文化对比", null))
        assertEquals("中日文化对比", reminderTitle("中日文化对比", "  "))
    }
}
