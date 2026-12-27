package click.erikaalk.cadence.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertEquals

class ScheduleRequestsTest {
    @Test fun `同账号共享正在执行的任务且离开页面不取消读取`() = runTest {
        val requests = ScheduleRequests(this)
        val gate = CompletableDeferred<SyncOutcome>()
        val first = requests.start("school", 1, gate::await)
        val page = async(start = CoroutineStart.UNDISPATCHED) { first.await() }
        page.cancelAndJoin()
        val second = requests.start("school", 1, gate::await)
        val another = requests.start("school", 2, gate::await)
        val other = requests.start("other", 1, gate::await)
        assertEquals(setOf("school", "other"), requests.running.value)
        gate.complete(SyncOutcome.NoChanges)
        assertSame(first, second)
        assertNotSame(first, another)
        assertNotSame(first, other)
        assertSame(SyncOutcome.NoChanges, first.await())
        another.await()
        other.await()
        assertEquals(emptySet(), requests.running.value)
        assertNotSame(first, requests.start("school", 1, gate::await))
    }
}
