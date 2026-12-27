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
        coroutineScope {
            requests.submit(this) {
                started.complete(Unit)
                release.await()
                order += 1
            }
            started.await()
            requests.submit(this) { order += 2 }
            requests.submit(this) { order += 3 }
            release.complete(Unit)
        }
        assertEquals(listOf(1, 3), order)
    }
}
