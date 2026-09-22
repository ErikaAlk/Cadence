package click.erikaalk.cadence.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * 唤醒策略。钉住的是 ColorOS 上踩过的坑：显示期间的刷新如果不走闹钟级 API，
 * 会被系统加窗口拖到十几分钟后，胶囊上的分钟数就不动了，上课了也不消失。
 */
class ReminderWakeTest {

    private val now = LocalDateTime.of(2026, 9, 2, 14, 0)
    private val classStart = LocalDateTime.of(2026, 9, 2, 14, 30)

    @Test
    fun `显示期间每 5 分钟刷新，而且刷新也是准点闹钟`() {
        val wake = nextWake(now, activeHideAt = classStart, upcomingShowAt = null, punctual = true)
        assertEquals(now.plusMinutes(5), wake?.at)
        assertTrue("刷新必须走 setAlarmClock，否则 ColorOS 会给它加窗口", wake!!.punctual)
    }

    @Test
    fun `刷新不越过上课那一刻`() {
        val wake = nextWake(now.plusMinutes(27), activeHideAt = classStart, upcomingShowAt = null, punctual = true)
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
        val showAt = LocalDateTime.of(2026, 9, 2, 16, 0)
        val wake = nextWake(now, activeHideAt = null, upcomingShowAt = showAt, punctual = true)
        assertEquals(showAt, wake?.at)
        assertTrue(wake!!.punctual)
    }

    @Test
    fun `没有任何提醒时不排闹钟`() {
        assertNull(nextWake(now, activeHideAt = null, upcomingShowAt = null, punctual = true))
    }

    @Test
    fun `标题带地点，没有地点就只有课名`() {
        assertEquals("中日文化对比 · 秦岭堂B201", reminderTitle("中日文化对比", "秦岭堂B201"))
        assertEquals("中日文化对比", reminderTitle("中日文化对比", null))
        assertEquals("中日文化对比", reminderTitle("中日文化对比", "  "))
    }
}
