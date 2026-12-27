package click.erikaalk.cadence.ui.settings

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderError

class DiagnosticPageTest {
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
