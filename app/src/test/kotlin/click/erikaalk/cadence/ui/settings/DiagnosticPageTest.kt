package click.erikaalk.cadence.ui.settings

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import java.time.DayOfWeek
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.NavigationViewModel
import click.erikaalk.cadence.ui.SubPage
import click.erikaalk.cadence.ui.login.loginMessage
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.data.ScheduleProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

class DiagnosticPageTest {
    @Test fun `网页读取进度仅显示当前序号`() {
        assertEquals("正在读取第 3 个网页…", syncStatus(ScheduleProgress.Page(3)))
    }

    @Test fun `分周读取完成后进入汇总且尚未更新本地课表`() {
        assertEquals("已读取 19/20 周", syncStatus(ScheduleProgress.Weeks(19, 20)))
        assertEquals("正在汇总课表…", syncStatus(ScheduleProgress.Weeks(20, 20)))
        assertEquals("正在更新课表…", syncStatus(ScheduleProgress.Updating))
    }

    @Test fun `自动同步成功后清除上次手动同步失败提示`() {
        val school = SubPage.Source("school")
        val failure = SyncOutcome.Failed(ProviderError.Network(java.net.ConnectException()))
        val previous = java.time.Instant.EPOCH
        school.observeSuccess(previous)
        school.result = failure
        school.observeSuccess(previous)
        assertEquals(failure, school.result)
        school.observeSuccess(previous.plusSeconds(1))
        assertEquals(null, school.result)
        school.result = SyncOutcome.NoChanges
        school.observeSuccess(previous.plusSeconds(2))
        assertEquals(SyncOutcome.NoChanges, school.result)
    }

    @Test fun `同步完成前重新打开同一学校仍能收到本次结果`() = runBlocking {
        val navigation = NavigationViewModel()
        val school = SubPage.Source("school")
        navigation.open(school)
        navigation.sync(school) {
            navigation.page.value = null
            navigation.open(SubPage.Source("other"))
            assertEquals("other", (navigation.page.value as SubPage.Source).sourceId)
            navigation.open(SubPage.Source("school"))
            SyncOutcome.NoChanges
        }
        assertEquals(SyncOutcome.NoChanges, (navigation.page.value as SubPage.Source).result)
        navigation.open(SubPage.Source("school"))
        assertEquals(null, (navigation.page.value as SubPage.Source).result)
    }

    @Test fun `读取课表中断时指出请求的周次且隐藏网络细节`() {
        for (error in listOf(
            ProviderError.Network("private", timedOut = true, scheduleWeek = 8),
            ProviderError.Network("private", scheduleWeek = 8),
            ProviderError.Server(503, scheduleWeek = 8),
        )) {
            val message = describeSchedule(ProviderResult.Failure(error))
            assertTrue(message.contains("第 8 周"))
            assertFalse(message.contains("private"))
        }
    }

    @Test fun `区分学校响应超时和限制访问频率并保留状态码`() {
        val limited = ProviderError.Server(429, scheduleWeek = 5, retryAfterSeconds = 90)
        val detail = describeSchedule(ProviderResult.Failure(limited))
        assertTrue(detail.contains("第 5 周"))
        assertTrue(detail.contains("90 秒后"))
        assertTrue(limited.loginMessage().contains("90 秒后"))
        for ((code, reason) in listOf(408 to "超时", 504 to "超时", 429 to "请求过于频繁", 503 to "暂时不可用")) {
            val message = describeSchedule(ProviderResult.Failure(ProviderError.Server(code, scheduleWeek = 12)))
            assertTrue(message.contains("第 12 周"))
            assertTrue(message.contains(code.toString()))
            assertTrue(message.contains(reason))
            val login = ProviderError.Server(code).loginMessage()
            assertTrue(login.contains(reason))
            assertTrue(login.contains(code.toString()))
            assertFalse(login.contains("周"))
        }
    }

    @Test fun `诊断区分学校请求超时与普通断网`() {
        for (error in listOf(java.net.SocketTimeoutException(), java.io.InterruptedIOException("timeout"))) {
            val timeout = ProviderResult.Failure(ProviderError.Network(error))
            assertTrue(describeSchedule(timeout).contains("超时"))
        }
        val disconnected = ProviderResult.Failure(ProviderError.Network(java.net.ConnectException()))
        assertFalse(describeSchedule(disconnected).contains("超时"))
        assertFalse(ProviderError.Network(java.io.InterruptedIOException("interrupted")).timedOut)
    }

    @Test fun `重新登录清除已有结果且拒绝迟到的同步结果`() = runBlocking {
        val page = SubPage.Source("school")
        page.sync { SyncOutcome.NoChanges }
        assertEquals(SyncOutcome.NoChanges, page.result)
        page.loginSucceeded()
        assertEquals(null, page.result)
        page.sync {
            page.loginSucceeded()
            SyncOutcome.SessionChanged
        }
        assertEquals(null, page.result)
        page.sync { SyncOutcome.NoChanges }
        assertEquals(SyncOutcome.NoChanges, page.result)
    }

    @Test fun `教务页面重新读取导航状态时保留同一份诊断且关闭时取消任务`() = runBlocking {
        val navigation = NavigationViewModel()
        val source = SubPage.Source("school")
        navigation.page.value = source
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        source.startDiagnostic(this) { progress ->
            progress("正在读取课表…")
            started.complete(Unit)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                stopped.complete(Unit)
            }
        }
        started.await()
        val retained = navigation.page.value as SubPage.Source
        assertEquals("正在读取课表…", retained.diagnostic?.text)
        retained.dismissDiagnostic()
        stopped.await()
        assertEquals(null, source.diagnostic)
        val report = describeSchedule(ProviderResult.Failure(ProviderError.AuthExpired))
        retained.startDiagnostic(this) { report }
        kotlinx.coroutines.yield()
        assertEquals(report, (navigation.page.value as SubPage.Source).diagnostic?.text)
        retained.dismissDiagnostic()
        assertEquals(null, source.diagnostic)
    }

    @Test fun `报告中的星期单节课和单双周与变更明细一致`() {
        val session = NormalizedSession(null, DayOfWeek.SUNDAY, 3, 3, WeekSet.even(2, 16), location = "教学楼")
        val course = NormalizedCourse(null, "大学物理", listOf(session))
        val report = describeSchedule(ProviderResult.Success(NormalizedSchedule("school", null, listOf(course))))
        assertTrue("  周日 第 3 节 · 2-16 周 双周 · 教学楼" in report.lines())
    }

    @Test fun `诊断区分课程门数和合并后的时段数`() {
        val monday = NormalizedSession(null, DayOfWeek.MONDAY, 1, 2, WeekSet.range(1, 16))
        val course = NormalizedCourse(null, "大学物理", listOf(monday, monday.copy(dayOfWeek = DayOfWeek.FRIDAY)))
        val report = describeSchedule(ProviderResult.Success(NormalizedSchedule("school", null, listOf(course))))
        assertTrue("共 1 门课程，2 个上课时段" in report.lines())
    }

    @Test fun `诊断保留具体数据错误和登录状态提示`() {
        val detail = "读取第 8 周时，课程节次格式无效"
        val report = describeSchedule(ProviderResult.Failure(ProviderError.ParseFailed(detail)))
        assertEquals("$detail。请核对学校课表，本地课表没有改动。", report)
        val changed = "登录状态已变更，请重新诊断"
        assertEquals(changed, describeSchedule(ProviderResult.Failure(ProviderError.Unknown(changed))))
    }

    @Test fun `诊断报告列出第 20 门之后的课程`() {
        val courses = (1..23).map { NormalizedCourse(null, "课程第${it}门", emptyList()) }
        val report = describeSchedule(ProviderResult.Success(NormalizedSchedule("school", null, courses)))
        for (course in courses) assertTrue(course.officialName in report.lines())
    }

    @Test fun `没有网页的诊断不能沿用前一次的副本`() {
        val dir = Files.createTempDirectory(Files.createDirectories(Path.of("build", "diagnostics")), "report")
        val page = dir.resolve("last-schedule.html")
        try {
            dumpPage(dir.toFile(), "上次诊断")
            assertEquals("上次诊断", Files.readString(page))
            assertEquals("", dumpPage(dir.toFile()))
            assertFalse(Files.exists(page))
        } finally {
            Files.deleteIfExists(page)
            Files.delete(dir)
        }
    }
}
