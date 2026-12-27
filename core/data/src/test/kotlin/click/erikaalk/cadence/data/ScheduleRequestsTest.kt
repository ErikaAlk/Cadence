package click.erikaalk.cadence.data

import kotlinx.coroutines.CompletableDeferred
import click.erikaalk.cadence.provider.ProviderError
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertEquals

class ScheduleRequestsTest {
    @Test fun `读取期间切回前台时排队的请求复用同账号同备份版本的失败结果`() = runTest {
        val requests = ScheduleRequests(this)
        val gate = CompletableDeferred<SyncOutcome>()
        val first = requests.start("school", 1, 2, gate::await)
        val queued = checkNotNull(requests.onOpen(2))
        val otherRestore = requests.onOpen(3)
        val failure = SyncOutcome.Failed(ProviderError.Server(503, scheduleWeek = 19))
        gate.complete(failure)
        first.await()
        assertSame(first, queued("school", 1))
        assertSame(failure, queued("school", 1)?.await())
        assertEquals(null, queued("school", 2))
        assertEquals(null, queued("other", 1))
        assertEquals(null, otherRestore)
        assertEquals(null, requests.onOpen(2))
        assertNotSame(first, requests.start("school", 1, 2, gate::await))
    }

    @Test fun `诊断期间学校指定的间隔对同一账号的自动同步生效`() {
        val window = ScheduleRetryWindow()
        window.recordFailure("school", 2, ProviderError.Server(503, retryAfterSeconds = 30), 500)
        window.recordFailure("school", 2, ProviderError.Network("timeout"), 600)
        assertEquals(true, window.waiting("school", 2, 30_499))
        assertEquals(false, window.waiting("school", 2, 30_500))
        assertEquals(false, window.waiting("school", 3, 800))
    }

    @Test fun `学校指定的等待时间按账号隔离并在成功后结束`() {
        val window = ScheduleRetryWindow()
        val limited = SyncOutcome.Failed(ProviderError.Server(429, scheduleWeek = 4, retryAfterSeconds = 90))
        window.record("school", 1, limited, 100)
        assertEquals(true, window.waiting("school", 1, 90_099))
        assertEquals(false, window.waiting("school", 1, 90_100))
        assertEquals(false, window.waiting("other", 1, 101))
        assertEquals(false, window.waiting("school", 2, 101))
        window.record("school", 1, null, 120)
        assertEquals(true, window.waiting("school", 1, 121))
        window.record("school", 1, SyncOutcome.NoChanges, 130)
        assertEquals(false, window.waiting("school", 1, 131))
        window.record("school", 1, SyncOutcome.Failed(ProviderError.Server(503)), 140)
        assertEquals(false, window.waiting("school", 1, 141))
    }

    @Test fun `连续收到不同等待时间时自动同步遵守尚未结束的最长限制`() {
        val window = ScheduleRetryWindow()
        window.recordFailure("school", 1, ProviderError.Server(429, retryAfterSeconds = 90), 100)
        window.recordFailure("school", 1, ProviderError.Server(503, retryAfterSeconds = 5), 200)
        assertEquals(true, window.waiting("school", 1, 90_099))
        window.recordFailure("school", 1, ProviderError.Server(503, retryAfterSeconds = 80), 90_099)
        assertEquals(true, window.waiting("school", 1, 100_000))
        window.recordFailure("school", 2, ProviderError.Server(429, retryAfterSeconds = 1), 101_000)
        assertEquals(true, window.waiting("school", 2, 101_999))
        assertEquals(false, window.waiting("school", 2, 102_000))
    }

    @Test fun `分享只等待当前账号和当前恢复版本已经发起的同步`() = runTest {
        val requests = ScheduleRequests(this)
        val old = CompletableDeferred<SyncOutcome>()
        val current = CompletableDeferred<SyncOutcome>()
        requests.start("school", 1, 2, old::await)
        requests.start("beforeRestore", 2, 1, old::await)
        val restored = CompletableDeferred<Unit>()
        assertEquals(true, requests.awaitCurrent(2, restored) { 2 })
        requests.start("school", 2, 2, current::await)
        val sharing = async(start = CoroutineStart.UNDISPATCHED) { requests.awaitCurrent(2, restored) { 2 } }
        assertEquals(false, sharing.isCompleted)
        requests.start("later", 2, 2, old::await)
        current.complete(SyncOutcome.NoChanges)
        assertEquals(true, sharing.await())
        requests.progress("school", 1, 2, ScheduleProgress.Refreshing)
        assertEquals(setOf("beforeRestore", "later"), requests.running.value.keys)
        old.complete(SyncOutcome.SessionChanged)
    }

    @Test fun `课表提交后导出无需继续等待提醒刷新且同步任务仍被复用`() = runTest {
        val requests = ScheduleRequests(this)
        val refresh = CompletableDeferred<SyncOutcome>()
        val sync = requests.start("school", 1, 2, refresh::await)
        val restored = CompletableDeferred<Unit>()
        requests.progress("school", 1, 2, ScheduleProgress.Updating)
        val export = async(start = CoroutineStart.UNDISPATCHED) { requests.awaitCurrent(2, restored) { 1 } }
        requests.progress("school", 0, 2, ScheduleProgress.Refreshing)
        testScheduler.runCurrent()
        assertEquals(false, export.isCompleted)
        requests.progress("school", 1, 2, ScheduleProgress.Refreshing)
        testScheduler.runCurrent()
        assertEquals(true, export.isCompleted)
        assertEquals(true, export.await())
        assertEquals(true, requests.awaitCurrent(2, restored) { 1 })
        assertEquals(false, sync.isCompleted)
        assertSame(sync, requests.start("school", 1, 2, refresh::await))
        restored.complete(Unit)
        assertEquals(false, requests.awaitCurrent(2, restored) { 1 })
        refresh.complete(SyncOutcome.NoChanges)
        sync.await()
    }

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

    @Test fun `迟到的旧账号和恢复前请求不能抢占或清除当前进度`() = runTest {
        val requests = ScheduleRequests(this)
        val current = CompletableDeferred<SyncOutcome>()
        val active = requests.start("school", 2, 2, current::await)
        val progress = ScheduleProgress.Weeks(7, 16)
        requests.progress("school", 2, 2, progress)
        for ((account, restore) in listOf(1L to 2L, 2L to 1L)) {
            val previous = requests.start("school", account, restore) { error("过期请求不能再次读取课表") }
            requests.progress("school", account, restore, ScheduleProgress.Authenticating)
            assertEquals(progress, requests.running.value["school"])
            assertSame(if (restore < 2) SyncOutcome.ScheduleRestored else SyncOutcome.SessionChanged, previous.await())
            assertEquals(progress, requests.running.value["school"])
        }
        current.complete(SyncOutcome.NoChanges)
        active.await()
        assertEquals(emptyMap(), requests.running.value)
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
