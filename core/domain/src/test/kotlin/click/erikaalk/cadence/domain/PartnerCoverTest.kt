package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PartnerSession
import click.erikaalk.cadence.model.WeekSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * TA 的课全画，撞车的盖在我的上面。
 *
 * 盖住的那节要跟着报出来（[PartnerCover.covered]）：上面那块是只读的镜像，
 * 点它得能打开底下我自己那节课的详情，不然那节课就真的没入口了。
 */
class PartnerCoverTest {

    private fun mine(id: String, startPeriod: Int, endPeriod: Int, active: Boolean = true) =
        WeekGridEntry(
            session = TestSchedule.session(
                id = id,
                course = TestSchedule.course(id),
                day = DayOfWeek.TUESDAY,
                startPeriod = startPeriod,
                endPeriod = endPeriod,
            ),
            activeThisWeek = active,
        )

    private fun theirs(id: String, startPeriod: Int, endPeriod: Int) = PartnerGridEntry(
        session = PartnerSession(
            id = id,
            name = id,
            dayOfWeek = DayOfWeek.TUESDAY,
            startTime = LocalTime.of(8, 0),
            endTime = LocalTime.of(9, 40),
            weeks = WeekSet.range(1, 16),
        ),
        day = DayOfWeek.TUESDAY,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
    )

    @Test
    fun `我空着的时段照常画 TA 的课`() {
        val cover = partnerCover(listOf(mine("m", 1, 2)), listOf(theirs("t", 3, 4)))
        assertEquals(listOf("t"), cover.map { it.entry.session.id })
        assertTrue(cover.single().covered.isEmpty())
    }

    @Test
    fun `撞车时 TA 那块照画，并带上被盖住的我的课`() {
        val cover = partnerCover(listOf(mine("m", 3, 4)), listOf(theirs("t", 4, 5)))
        assertEquals(setOf("m"), cover.single().covered.map { it.session.id }.toSet())
    }

    @Test
    fun `只擦边的不算盖住`() {
        val cover = partnerCover(listOf(mine("m", 1, 2)), listOf(theirs("t", 3, 3)))
        assertTrue(cover.single().covered.isEmpty())
    }

    @Test
    fun `TA 课满的一天，每一节都画得出来`() {
        val cover = partnerCover(listOf(mine("m", 9, 10)), (1..4).map { theirs("t$it", it * 2 - 1, it * 2) })
        assertEquals(4, cover.size)
        assertTrue(cover.all { it.covered.isEmpty() })
    }

    @Test
    fun `一块盖住我连着的两节课时，两节都报出来`() {
        val cover = partnerCover(
            listOf(mine("m1", 1, 2), mine("m2", 3, 4)),
            listOf(theirs("t", 2, 3)),
        )
        assertEquals(listOf("m1", "m2"), cover.single().covered.map { it.session.id })
    }

    @Test
    fun `同时盖住本周课和淡化课程时优先打开本周课`() {
        val entries = listOf(mine("other", 1, 2, false), mine("a", 1, 2), mine("b", 2, 3))
        val cover = partnerCover(entries, listOf(theirs("t", 1, 2))).single()
        assertEquals(listOf("a", "b", "other"), cover.covered.map { it.session.id })
    }

    @Test
    fun `淡化的非本周课也算被盖住`() {
        val cover = partnerCover(listOf(mine("m", 3, 4, active = false)), listOf(theirs("t", 3, 4)))
        assertEquals(listOf("m"), cover.single().covered.map { it.session.id })
    }
}
