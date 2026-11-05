package click.erikaalk.cadence.ui.timetable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanLayoutTest {

    private fun span(key: String, start: Int, end: Int) = Span(key, start, end)

    @Test
    fun `这段时间没课，计划占整格宽`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 1, 2)), plans = listOf(span("计划", 3, 4)))

        assertEquals(PlanLane(left = 0f, width = 1f), layout.lanes["计划"])
        assertFalse(layout.squeezes(1, 2))
    }

    @Test
    fun `撞上要上的课，计划占右半格，课让出右半格，谁也不盖住谁`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 3, 4)), plans = listOf(span("计划", 4, 5)))

        assertEquals(PlanLane(left = 0.5f, width = 0.5f), layout.lanes["计划"])
        assertTrue(layout.squeezes(3, 4))
    }

    @Test
    fun `一节课只让和计划重叠的那一节：别的课照旧整格宽`() {
        val layout = PlanColumnLayout(busy = listOf(span("上午", 1, 2), span("下午", 5, 6)), plans = listOf(span("计划", 5, 5)))

        assertFalse(layout.squeezes(1, 2))
        assertTrue(layout.squeezes(5, 6))
    }

    @Test
    fun `几项计划重叠时互相并排`() {
        val layout = PlanColumnLayout(busy = emptyList(), plans = listOf(span("a", 3, 4), span("b", 4, 5)))

        assertEquals(PlanLane(left = 0f, width = 0.5f), layout.lanes["a"])
        assertEquals(PlanLane(left = 0.5f, width = 0.5f), layout.lanes["b"])
    }

    @Test
    fun `撞课的几项计划在右半格里再并排`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 3, 4)), plans = listOf(span("a", 3, 3), span("b", 3, 4)))

        assertEquals(PlanLane(left = 0.5f, width = 0.25f), layout.lanes["a"])
        assertEquals(PlanLane(left = 0.75f, width = 0.25f), layout.lanes["b"])
    }

    @Test
    fun `两项计划连着重叠、只有一项撞课，一起挪到右半格，谁也不盖住谁`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 1, 2)), plans = listOf(span("a", 2, 3), span("b", 3, 4)))

        val a = layout.lanes.getValue("a")
        val b = layout.lanes.getValue("b")
        assertEquals(PlanLane(left = 0.5f, width = 0.25f), a)
        assertEquals(PlanLane(left = 0.75f, width = 0.25f), b)
        assertTrue(a.left + a.width <= b.left)
    }

    @Test
    fun `没有计划的列什么都不动`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 1, 2)), plans = emptyList())

        assertTrue(layout.lanes.isEmpty())
        assertFalse(layout.squeezes(1, 2))
    }
}
