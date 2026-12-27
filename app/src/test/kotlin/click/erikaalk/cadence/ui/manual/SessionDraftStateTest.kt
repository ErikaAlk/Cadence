package click.erikaalk.cadence.ui.manual

import click.erikaalk.cadence.model.WeekSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionDraftStateTest {
    @Test
    fun `相同排课只允许填写一次且不同周次地点教师可分别保存`() {
        val form = ManualCourseDraft(16)
        val second = SessionDraftState(16)
        form.sessions.add(second)
        assertNull(form.validatedSessions())
        assertEquals(ManualCourseDraft.Duplicate(0, 1), form.duplicate)
        second.location = "A101"
        assertEquals(2, form.validatedSessions()?.size)
        assertNull(form.duplicate)
        form.sessions.first().location = " A101 "
        assertNull(form.validatedSessions())
        second.teacher = "李老师"
        assertEquals(2, form.validatedSessions()?.size)
        second.teacher = ""
        second.mode = WeekMode.ODD
        form.sessions.first().mode = WeekMode.EVEN
        assertEquals(2, form.validatedSessions()?.size)
    }

    @Test
    fun `每次添加都默认覆盖整个学期且未修改`() {
        for (length in listOf(1, 8, 19, WeekSet.MAX_WEEK)) {
            val draft = SessionDraftState(length)
            assertFalse(draft.touched)
            assertEquals(WeekSet.range(1, length), draft.toDraftOrNull()?.weeks)
            draft.toWeek = 16
            assertTrue(draft.touched)
        }
    }

    @Test
    fun `自定义周次有误时阻止保存`() {
        val draft = SessionDraftState(19)
        draft.mode = WeekMode.CUSTOM
        draft.custom = "1-3,七"
        assertNull(draft.toDraftOrNull())
        assertNotNull(draft.weeksError)
        draft.custom = "1-3,7"
        assertEquals(WeekSet.of(1, 2, 3, 7), draft.toDraftOrNull()?.weeks)
        draft.custom = "１～３、７"
        assertEquals(WeekSet.of(1, 2, 3, 7), draft.toDraftOrNull()?.weeks)
    }
}
