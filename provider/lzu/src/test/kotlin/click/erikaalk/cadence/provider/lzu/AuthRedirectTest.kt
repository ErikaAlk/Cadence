package click.erikaalk.cadence.provider.lzu

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthRedirectTest {
    @Test
    fun `已经请求过的入口在发送网络请求前结束`() = kotlinx.coroutines.runBlocking {
        val jar = SessionJar(ProviderSession(emptyMap()))
        val home = LzuEndpoints.HOME.toHttpUrl()
        assertTrue(jar.recordRequest(home))
        assertEquals(null, LzuHttp().get(requireNotNull(home.resolve("#top")).toString(), jar))
    }

    @Test
    fun `无效的课表入口会给手动同步提供具体原因`() = kotlinx.coroutines.runBlocking {
        val failure = LzuHttp().get("课表入口", SessionJar(ProviderSession(emptyMap())))
        assertEquals(ProviderResult.Failure(ProviderError.ParseFailed("教务页面地址无效")), failure)
    }

    @Test
    fun `网页保活只接受有效的网页会话并排除带移动凭据的记录`() {
        val auth = LzuAuthAdapter()
        val cookies = mapOf(LzuAuthAdapter.SESSION_COOKIE to "session", "theme" to "light")
        val web = requireNotNull(auth.extractSession(cookies))
        assertEquals("session", auth.keepAliveCookie(web))
        assertEquals(null, auth.keepAliveCookie(web.copy(extras = mapOf(LzuMobile.GATEWAY to "mobile"))))
        assertEquals(null, auth.keepAliveCookie(web.copy(cookies = mapOf(LzuAuthAdapter.SESSION_COOKIE to " "))))
        assertEquals(null, auth.keepAliveCookie(web.copy(cookies = emptyMap())))
    }

    @Test
    fun `同会话跳回原页面时停止且允许换发会话后回到原地址`() {
        val redirects = RedirectVisits()
        val home = LzuEndpoints.HOME.toHttpUrl()
        val menu = requireNotNull(home.resolve("menu.do?term=1"))
        assertTrue(redirects.enter(home, "a"))
        assertTrue(redirects.enter(menu, "a"))
        assertFalse(redirects.enter(requireNotNull(home.resolve("#top")), "a"))
        assertTrue(redirects.enter(home, "b"))
        assertFalse(redirects.enter(home, "b"))
        assertTrue(redirects.enter(requireNotNull(menu.resolve("?term=2")), "a"))
    }

    @Test
    fun `网页只在页面头部声明编码时保留中文课表和原始页面`() {
        val http = LzuHttp()
        val plain = "text/html".toMediaType()
        for (meta in listOf(
            """<meta charset="UTF-8">""",
            """<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=utf-8">""",
        )) {
            val html = """<head>$meta</head><a href="/academic/current.do">本学期课表</a>"""
            assertEquals(html, http.decodePage(html.toByteArray().toResponseBody(plain)))
            val gbk = "text/html; charset=GBK".toMediaType()
            assertEquals(html, http.decodePage(html.toByteArray(charset("GBK")).toResponseBody(gbk)))
        }
        val commented = """<!-- <meta charset="utf-8"> --><title>个人课表</title>"""
        assertEquals(commented, http.decodePage(commented.toByteArray(charset("GBK")).toResponseBody(plain)))
    }

    @Test
    fun `网页编码参数支持大小写引号及其他参数`() {
        val http = LzuHttp()
        val title = "高等数学（2）"
        for (type in listOf("text/html; Charset=UTF-8", """text/html; charset="UTF-8"; version=1""")) {
            assertEquals(title, http.decodePage(title.toByteArray().toResponseBody(type.toMediaType())))
        }
        val gbk = charset("GBK")
        for (type in listOf(null, "text/html", "text/html; charset=GBK")) {
            assertEquals(title, http.decodePage(title.toByteArray(gbk).toResponseBody(type?.toMediaType())))
        }
    }

    @Test
    fun `登录结果只认教务站点的实际页面`() {
        val auth = LzuAuthAdapter()
        assertTrue(auth.isLoginComplete(LzuEndpoints.HOME))
        assertFalse(auth.isLoginComplete(LzuEndpoints.LOGIN_URL))
        assertFalse(auth.isLoginComplete("https://sso.lzu.edu.cn/?service=" + LzuEndpoints.HOME))
        assertFalse(auth.isLoginComplete(LzuEndpoints.BASE + "/?next=/academic/index_frame.jsp"))
    }

    @Test
    fun `教务会话限定在原站点的加密连接`() {
        assertTrue(LzuEndpoints.HOME.toHttpUrl().isAcademicOrigin())
        for (url in listOf("http://jwk.lzu.edu.cn/", "https://jwk.lzu.edu.cn:8443/", "https://jwk.lzu.edu.cn.example.org/")) {
            assertFalse(url.toHttpUrl().isAcademicOrigin())
        }
    }


    @Test
    fun `跳到统一身份认证才算失效`() {
        assertTrue(isAuthRedirect("https://sso.lzu.edu.cn/login?service=x".toHttpUrl()))
    }

    /**
     * 回归点：兰大的登录入口本身就在教务域的 `/academic/login/lzu/` 下面，
     * 已登录的会话经过它是正常跳转。把它算成失效，同步会在第一跳就报「登录已失效」。
     */
    @Test
    fun `教务域内含 login 的路径不算失效`() {
        assertFalse(
            isAuthRedirect(
                "https://jwk.lzu.edu.cn/academic/login/lzu/loginIds6Valid.jsp".toHttpUrl(),
            ),
        )
    }

    @Test
    fun `教务域的普通页面不算失效`() {
        assertFalse(isAuthRedirect("https://jwk.lzu.edu.cn/academic/index.jsdo".toHttpUrl()))
    }
}
