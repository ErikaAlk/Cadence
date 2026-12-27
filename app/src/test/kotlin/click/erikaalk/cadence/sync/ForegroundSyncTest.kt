package click.erikaalk.cadence.sync

import click.erikaalk.cadence.NavigationViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ForegroundSyncTest {
    @Test fun `旋转屏幕不重复同步而登录返回和进程重启重新检查`() {
        val navigation = NavigationViewModel()
        assertEquals(true, navigation.enterForeground())
        navigation.leaveForeground(changingConfigurations = true)
        assertEquals(false, navigation.enterForeground())
        navigation.leaveForeground(changingConfigurations = false)
        assertEquals(true, navigation.enterForeground())
        assertEquals(true, NavigationViewModel().enterForeground())
    }

    @Test fun `频繁返回前台时最多保留一项等待任务`() = runBlocking {
        val requests = ForegroundRequests()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val opened = mutableListOf<Long>()
        coroutineScope {
            requests.submit(this, 0) {
                started.complete(Unit)
                release.await()
                opened += it
            }
            started.await()
            repeat(100) { index -> requests.submit(this, index + 1L) { opened += it } }
            assertEquals(2, coroutineContext.job.children.count())
            release.complete(Unit)
        }
        assertEquals(listOf(0L, 100L), opened)
    }

    @Test fun `保活尚未完成时课表可以开始同步`() = runBlocking {
        val registering = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Long>()
        coroutineScope {
            ForegroundTasks().submit(this, 7L, register = {
                registering.complete(Unit)
                release.await()
            }, couple = {}) { started.complete(it) }
            registering.await()
            val revision = kotlinx.coroutines.withTimeoutOrNull(1_000) { started.await() }
            release.complete(Unit)
            assertEquals(7L, revision)
        }
    }

    @Test fun `网盘上传等待期间重新打开应用可以同步教务并按顺序上传`() = runBlocking {
        val tasks = ForegroundTasks()
        val uploading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val checked = CompletableDeferred<Long>()
        val order = mutableListOf<String>()
        coroutineScope {
            tasks.submit(this, 1, register = {}, couple = {
                uploading.complete(Unit)
                release.await()
                order += "上传1"
            }) { order += "教务1" }
            uploading.await()
            tasks.submit(this, 2, register = {}, couple = { order += "上传2" }) {
                order += "教务2"
                checked.complete(it)
            }
            val revision = kotlinx.coroutines.withTimeoutOrNull(1_000) { checked.await() }
            release.complete(Unit)
            assertEquals(2L, revision)
        }
        assertEquals(listOf("教务1", "教务2", "上传1", "上传2"), order)
    }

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
