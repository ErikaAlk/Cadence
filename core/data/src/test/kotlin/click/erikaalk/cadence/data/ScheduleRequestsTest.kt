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
    @Test fun `刚完成的学校登录只供同来源首次读取使用且退出后失效`() {
        val logins = RecentSchoolLogins()
        logins.record("school", 100)
        assertEquals(false, logins.consume("other", 150))
        assertEquals(true, logins.consume("school", 200))
        assertEquals(false, logins.consume("school", 201))
        logins.record("school", 500)
        logins.clear("school")
        assertEquals(false, logins.consume("school", 501))
        logins.record("school", 1_000)
        assertEquals(false, logins.consume("school", 31_000))
    }

    @Test fun `同账号共享正在执行的任务且离开页面不取消读取`() = runTest {
        val requests = ScheduleRequests(this)
        val gate = CompletableDeferred<SyncOutcome>()
        val first = requests.start("school", 1, 0, gate::await)
        val page = async(start = CoroutineStart.UNDISPATCHED) { first.await() }
        page.cancelAndJoin()
        val second = requests.start("school", 1, 0, gate::await)
        val another = requests.start("school", 2, 0, gate::await)
        val other = requests.start("other", 1, 0, gate::await)
        val restored = requests.start("school", 1, 1, gate::await)
        assertNotSame(first, restored)
        assertEquals(setOf("school", "other"), requests.running.value.keys)
        assertEquals(ScheduleProgress.Waiting, requests.running.value["school"])
        requests.progress("school", 1, 1, ScheduleProgress.Weeks(5, 20))
        requests.progress("school", 1, 0, ScheduleProgress.Refreshing)
        assertEquals(ScheduleProgress.Weeks(5, 20), requests.running.value["school"])
        gate.complete(SyncOutcome.NoChanges)
        assertSame(first, second)
        assertNotSame(first, another)
        assertNotSame(first, other)
        assertSame(SyncOutcome.NoChanges, first.await())
        another.await()
        other.await()
        restored.await()
        assertEquals(emptyMap(), requests.running.value)
        assertNotSame(first, requests.start("school", 1, 0, gate::await))
    }
}
