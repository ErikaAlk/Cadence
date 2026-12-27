package click.erikaalk.cadence.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ForegroundSyncTest {
    @Test fun `前台同步期间再次触发只保留最后一轮`() = runBlocking {
        val requests = ForegroundRequests()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        var revision = 0L
        val opened = mutableListOf<Long>()
        coroutineScope {
            requests.submit(this, revision) {
                started.complete(Unit)
                release.await()
                order += 1
            }
            started.await()
            requests.submit(this, revision) { order += 2 }
            requests.submit(this, revision) {
                order += 3
                opened += it
            }
            revision++
            release.complete(Unit)
        }
        assertEquals(listOf(1, 3), order)
        assertEquals(listOf(0L), opened)
        coroutineScope { requests.submit(this, revision) { opened += it } }
        assertEquals(listOf(0L, 1L), opened)
    }
}
