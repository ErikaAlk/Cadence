package click.erikaalk.cadence.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ScheduleEditsTest {

    private val log = mutableListOf<String>()

    private fun TestScope.edits() = ScheduleEdits(
        backgroundScope,
        object : SchedulePostCommit {
            override suspend fun onScheduleChanged() {
                log += "后处理"
            }
        },
    )

    @Test
    fun `写完库接着走后处理链`() = runTest {
        edits().commit { log += "改颜色" }.join()
        assertEquals(listOf("改颜色", "后处理"), log)
    }

    @Test
    fun `按调用的顺序写，前一次写得慢也不会被后一次抢先`() = runTest {
        val edits = edits()
        val first = edits.commit {
            delay(100)
            log += "改成红色"
        }
        val second = edits.commit { log += "改成蓝色" }
        listOf(first, second).forEach { it.join() }
        assertEquals(listOf("改成红色", "后处理", "改成蓝色", "后处理"), log)
    }
}
