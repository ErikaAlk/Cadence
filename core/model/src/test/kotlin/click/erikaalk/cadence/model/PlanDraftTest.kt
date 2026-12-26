package click.erikaalk.cadence.model

import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PlanDraftTest {

    private val day = LocalDate.of(2026, 11, 9)

    @Test
    fun `合规矩的内容能建出来`() {
        assertEquals("复习", PlanDraft("复习", null, day).title)
        assertEquals(LocalTime.of(19, 0), PlanDraft("复习", "第三章", day, LocalTime.of(19, 0), LocalTime.of(20, 0)).start)
    }

    @Test
    fun `定时计划必须能按整分钟存取`() {
        val start = LocalTime.of(9, 30)
        val end = start.plusMinutes(1)
        assertFailsWith<IllegalArgumentException> { PlanDraft("早读", null, day, start.plusSeconds(1), end) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("早读", null, day, start, end.plusNanos(1)) }
        assertEquals(end, PlanDraft("早读", null, day, start, end).end)
    }

    @Test
    fun `不合规矩的内容当场报错`() {
        assertFailsWith<IllegalArgumentException> { PlanDraft("  ", null, day) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("字".repeat(PlanDraft.MAX_TITLE + 1), null, day) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", "字".repeat(PlanDraft.MAX_NOTE + 1), day) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", null, LocalDate.of(999999, 1, 1)) }
        // 只给一头的时间说不清是待办还是定了时间
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", null, day, LocalTime.of(19, 0), null) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", null, day, null, LocalTime.of(19, 0)) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", null, day, LocalTime.of(19, 0), LocalTime.of(19, 0)) }
        assertFailsWith<IllegalArgumentException> { PlanDraft("复习", null, day, LocalTime.of(20, 0), LocalTime.of(19, 0)) }
    }
}
