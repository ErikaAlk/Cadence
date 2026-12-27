package click.erikaalk.cadence.ui.timetable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanLayoutTest {

    private fun span(key: String, start: Int, end: Int) = Span(key, start, end)

    @Test
    fun `标题只画放得下的整行`() {
        val bottoms = listOf(16f, 32f, 48f, 64f)

        assertEquals(48, wholeLinesHeight(bottoms, available = 48))
        assertEquals(32, wholeLinesHeight(bottoms, available = 47))
    }

    @Test
    fun `一行都放不下时也留着标题`() {
        assertEquals(16, wholeLinesHeight(listOf(16f, 32f), available = 10))
    }

    @Test
    fun `每行高度不一样时按实际的底边算：系统字号放大后单独一行和多行里的行距不同`() {
        assertEquals(42, wholeLinesHeight(listOf(20f, 42f, 64f), available = 50))
    }

    @Test
    fun `底边有小数时往上取整，不把这一行的底部裁掉`() {
        assertEquals(33, wholeLinesHeight(listOf(16.4f, 32.8f, 49.2f), available = 40))
    }

    @Test
    fun `全部放得下时高度就是最后一行的底边`() {
        assertEquals(32, wholeLinesHeight(listOf(16f, 32f), available = 100))
    }

    @Test
    fun `一行标题下面放得下开始和结束`() {
        assertEquals(2, detailLinesThatFit(titleHeight = 16, detailHeights = listOf(14, 14), available = 48))
    }

    @Test
    fun `两行标题下面只放得下开始时间，结束时间整行不画`() {
        assertEquals(1, detailLinesThatFit(titleHeight = 32, detailHeights = listOf(14, 14), available = 48))
    }

    @Test
    fun `标题占满了就不画时间`() {
        assertEquals(0, detailLinesThatFit(titleHeight = 48, detailHeights = listOf(14, 14), available = 48))
    }

    @Test
    fun `正好放满的那一行要画`() {
        assertEquals(2, detailLinesThatFit(titleHeight = 20, detailHeights = listOf(14, 14), available = 48))
        assertEquals(1, detailLinesThatFit(titleHeight = 21, detailHeights = listOf(14, 14), available = 48))
    }

    @Test
    fun `前一行放不下，后面矮的那一行也不画`() {
        assertEquals(0, detailLinesThatFit(titleHeight = 40, detailHeights = listOf(14, 4), available = 48))
    }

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
    fun `连着重叠的课程给计划让出相同宽度`() {
        val busy = listOf(span("乙", 2, 3), span("甲", 1, 2), span("丙", 3, 4), span("丁", 5, 6))
        val layout = PlanColumnLayout(busy, plans = listOf(span("计划", 4, 4)))
        assertTrue(layout.squeezes(1, 2))
        assertTrue(layout.squeezes(2, 3))
        assertTrue(layout.squeezes(3, 4))
        assertFalse(layout.squeezes(5, 6))
    }

    @Test
    fun `计划只遇到非本周课时仍占整格`() {
        val layout = PlanColumnLayout(listOf(span("甲", 1, 2)), listOf(span("计划", 3, 3)), listOf(span("乙", 2, 3)))
        assertFalse(layout.squeezes(1, 2))
        assertEquals(PlanLane(0f, 1f), layout.lanes["计划"])
    }

    @Test
    fun `没有计划的列什么都不动`() {
        val layout = PlanColumnLayout(busy = listOf(span("课", 1, 2)), plans = emptyList())

        assertTrue(layout.lanes.isEmpty())
        assertFalse(layout.squeezes(1, 2))
    }
}
