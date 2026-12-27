package click.erikaalk.cadence.ui.timetable

import click.erikaalk.cadence.data.ScheduleProgress
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmptyTimetableTest {
    private val school = ScheduleSource("school", "school", "学校", SourceType.SCHOOL, authState = AuthState.CONNECTED)

    @Test fun `尚无课程时展示本校同步进度`() {
        val running = mapOf(school.id to ScheduleProgress.Weeks(8, 20))
        val message = emptyTimetableMessage(listOf(school), running)
        assertEquals("正在同步课表", message.title)
        assertEquals("已读取 8/20 周", message.subtitle)
        assertEquals("暂无课程", emptyTimetableMessage(listOf(school.copy(id = "other")), running).title)
    }

    @Test fun `已登录时提供同步入口提示且登录失效时忽略旧进度`() {
        assertFalse("登录" in emptyTimetableMessage(listOf(school), emptyMap()).subtitle)
        val expired = school.copy(authState = AuthState.AUTH_EXPIRED)
        val running = mapOf(school.id to ScheduleProgress.Waiting)
        assertTrue("重新登录" in emptyTimetableMessage(listOf(expired), running).subtitle)
        assertTrue("登录教务系统" in emptyTimetableMessage(emptyList(), emptyMap()).subtitle)
    }
}
