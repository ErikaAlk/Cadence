package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderSession
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话罐。青果的跳转链会中途换 `JSESSIONID`——换了不存回本地的话，
 * 下次同步还拿着作废的那个去请求，表现是"刚同步过，一会儿又说登录失效"。
 */
class SessionJarTest {
    @Test
    fun `同次响应先清除再恢复相同会话时保留已读地址`() {
        val jar = jar("JSESSIONID" to "old", "other" to "abc")
        val first = jar.header()
        val url = LzuEndpoints.HOME.toHttpUrl()
        assertTrue(jar.recordRequest(url))
        jar.absorb(listOf("JSESSIONID=; Max-Age=0", "JSESSIONID=old; Path=/academic"))
        assertTrue(jar.alreadyRequested(url.toString()))
        assertSame(first, jar.header())
        assertNull(jar.refreshed())
        jar.absorb(listOf("JSESSIONID=old", "JSESSIONID=new"))
        assertTrue(jar.recordRequest(url))
        assertEquals("JSESSIONID=new; other=abc", jar.header())
    }

    @Test
    fun `多页共用请求头直到会话换发或过期`() {
        val jar = jar("JSESSIONID" to "old", "other" to "abc")
        val first = jar.header()
        jar.absorb(listOf("JSESSIONID=old; Path=/academic"))
        assertSame(first, jar.header())
        jar.absorb(listOf("JSESSIONID=new; Path=/academic"))
        assertEquals("JSESSIONID=new; other=abc", jar.header())
        jar.absorb(listOf("JSESSIONID=deleted; Max-Age=0"))
        assertEquals("other=abc", jar.header())
    }

    @Test
    fun `过期会话即使带有非空值也要清除`() {
        val jar = jar("JSESSIONID" to "old")
        jar.absorb(listOf("JSESSIONID=deleted; Max-Age=0; Path=/academic"))
        assertEquals("", jar.header())
        assertTrue(jar.refreshed()!!.cookies.isEmpty())
    }

    @Test
    fun `不接收其他站点的会话`() {
        val jar = jar("JSESSIONID" to "old")
        jar.absorb(listOf("JSESSIONID=new; Domain=example.org"))
        assertNull(jar.refreshed())
    }


    private fun jar(vararg cookies: Pair<String, String>) =
        SessionJar(ProviderSession(cookies.toMap()))

    @Test
    fun `没换会话就不用回写`() {
        val jar = jar("JSESSIONID" to "old")
        jar.absorb(listOf("JSESSIONID=old; Path=/academic; HttpOnly"))
        assertNull(jar.refreshed())
    }

    @Test
    fun `服务端换发的会话要能交回去存`() {
        val jar = jar("JSESSIONID" to "old")
        jar.absorb(listOf("JSESSIONID=new; Path=/academic; HttpOnly"))
        assertEquals(mapOf("JSESSIONID" to "new"), jar.refreshed()?.cookies)
    }

    @Test
    fun `后续请求带的是换发之后的那个`() {
        val jar = jar("JSESSIONID" to "old")
        jar.absorb(listOf("JSESSIONID=new; Path=/academic"))
        assertEquals("JSESSIONID=new", jar.header())
    }

    @Test
    fun `属性段不会被当成 cookie 收进来`() {
        val jar = jar("JSESSIONID" to "abc")
        jar.absorb(listOf("JSESSIONID=abc; Path=/academic; HttpOnly; Secure"))
        assertEquals("JSESSIONID=abc", jar.header())
    }

    @Test
    fun `空值是删除这条 cookie`() {
        val jar = jar("JSESSIONID" to "abc", "other" to "x")
        jar.absorb(listOf("other=; Path=/"))
        assertEquals("JSESSIONID=abc", jar.header())
        assertTrue(jar.refreshed()?.cookies?.containsKey("other") == false)
    }

    @Test
    fun `extras 原样带着走`() {
        val session = ProviderSession(mapOf("JSESSIONID" to "old"), mapOf("studentId" to "123"))
        val jar = SessionJar(session)
        jar.absorb(listOf("JSESSIONID=new"))
        assertEquals(mapOf("studentId" to "123"), jar.refreshed()?.extras)
    }
}
