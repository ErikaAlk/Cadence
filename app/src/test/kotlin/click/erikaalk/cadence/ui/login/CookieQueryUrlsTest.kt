package click.erikaalk.cadence.ui.login

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CookieQueryUrlsTest {

    @Test
    fun `登录完成页的同名会话最后写入`() {
        val current = "https://a.example.edu/academic/home"
        val login = "https://a.example.edu/login"
        val urls = cookieQueryUrls(listOf("a.example.edu"), listOf(current, login))
        assertEquals(listOf("https://a.example.edu", login, current), urls)
    }

    /**
     * 这条盯的是真实 bug：教务的 JSESSIONID 是 `Path=/academic`，
     * 只查 `https://jwk.lzu.edu.cn` 拿不到，登录成功也存不下会话。
     */
    @Test
    fun `带路径的同域地址要查`() {
        val urls = cookieQueryUrls(
            domains = listOf("jwk.lzu.edu.cn"),
            pageUrls = listOf("https://jwk.lzu.edu.cn/academic/index.jsdo"),
        )
        assertTrue("https://jwk.lzu.edu.cn/academic/index.jsdo" in urls)
        assertTrue("https://jwk.lzu.edu.cn" in urls)
    }

    @Test
    fun `跨域地址要剔掉`() {
        val urls = cookieQueryUrls(
            domains = listOf("jwk.lzu.edu.cn"),
            pageUrls = listOf("https://sso.lzu.edu.cn/login?service=x"),
        )
        assertFalse(urls.any { it.contains("sso.lzu.edu.cn") })
    }

    @Test
    fun `根路径排在带路径前面`() {
        val urls = cookieQueryUrls(
            domains = listOf("a.example.edu"),
            pageUrls = listOf("https://a.example.edu/deep/page"),
        )
        assertEquals(listOf("https://a.example.edu", "https://a.example.edu/deep/page"), urls)
    }

    @Test
    fun `重复和无法解析的地址不会进查询集`() {
        val urls = cookieQueryUrls(
            domains = listOf("a.example.edu"),
            pageUrls = listOf("https://a.example.edu", "about:blank", "not a url"),
        )
        assertEquals(listOf("https://a.example.edu"), urls)
    }
}
