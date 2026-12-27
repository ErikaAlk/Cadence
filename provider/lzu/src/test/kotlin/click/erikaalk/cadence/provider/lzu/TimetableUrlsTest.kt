package click.erikaalk.cadence.provider.lzu

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimetableUrlsTest {

    private val base = "https://jwk.lzu.edu.cn/academic/manager/coursearrange/courseArrange.do"

    /** 「个人课表」是个 JS 按钮，地址只出现在 onclick 里，选择器抓不到。 */
    @Test
    fun `从 JS 里捞得出课表地址`() {
        val html = """
            <input type="button" value="个人课表"
              onclick="window.open('showTimetable.do?id=1056334&yearid=46&termid=2&timetableType=STUDENT&sectionType=BASE')">
        """.trimIndent()
        val urls = timetableUrlsIn(html, base)
        assertEquals(
            listOf(
                "https://jwk.lzu.edu.cn/academic/manager/coursearrange/showTimetable.do" +
                    "?id=1056334&yearid=46&termid=2&timetableType=STUDENT&sectionType=BASE",
            ),
            urls,
        )
    }

    @Test
    fun `HTML 实体的参数分隔符要还原`() {
        val html = """<a href="showTimetable.do?id=1&amp;yearid=46">课表</a>"""
        assertTrue(timetableUrlsIn(html, base).single().endsWith("showTimetable.do?id=1&yearid=46"))
    }

    @Test
    fun `长脚本后仍可找到相对课表链接`() {
        val script = "x".repeat(32_768)
        val html = """<script>const data="$script";window.open("../showTimetable.do?id=2")</script>"""
        assertEquals(listOf("https://jwk.lzu.edu.cn/academic/manager/showTimetable.do?id=2"), timetableUrlsIn(html, base))
    }

    @Test
    fun `同一页面不同锚点只请求一次且保留不同学期的参数`() {
        val links = listOf("$base?term=1#a", "$base?term=1#b", "$base?term=2", "$base?term=2#c", "https://example.org/")
        assertEquals(listOf("$base?term=1", "$base?term=2"), links.sameSite())
    }

    @Test
    fun `没有课表地址就返回空`() {
        assertEquals(emptyList(), timetableUrlsIn("<html><body>没有</body></html>", base))
    }
}
