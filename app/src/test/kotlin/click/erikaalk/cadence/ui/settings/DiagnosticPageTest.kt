package click.erikaalk.cadence.ui.settings

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DiagnosticPageTest {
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
