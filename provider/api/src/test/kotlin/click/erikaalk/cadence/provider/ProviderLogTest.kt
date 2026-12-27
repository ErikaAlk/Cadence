package click.erikaalk.cadence.provider

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderLogTest {
    @Test fun `未开启诊断且没有系统日志出口时跳过请求计时`() {
        assertEquals(null, ProviderLog.timedRequestLogger("教务"))
        val record = ProviderLog.requestLogger("教务") { error("没有接收方时无需读取计时器") }
        record("读取课表")
    }

    @Test fun `最慢请求独立于最近记录且只保留脱敏文本`() = runBlocking {
        val report = ProviderLog.captureReport {
            val log = ProviderLog.requestLogger("教务") { 100L }
            withContext(Dispatchers.IO) { log("读取校历 Cookie=private") }
            val weekly = ProviderLog.requestLogger("教务") { 20L }
            repeat(60) { weekly("第 ${it + 1} 周") }
        }
        assertEquals(60, report.lines.size)
        assertEquals(1, report.omitted)
        assertEquals(61, report.timedRequests)
        assertEquals("教务  第 1 周 20 毫秒", report.lines.first())
        assertEquals("教务  读取校历 Cookie=<redacted> 100 毫秒", report.slowest)
        val next = ProviderLog.captureReport { ProviderLog.d("教务", "开始") }
        assertEquals(null, next.slowest)
        assertEquals(0, next.omitted)
        assertEquals(0, next.timedRequests)
    }

    @Test
    fun `诊断标出警告并脱敏`() = runBlocking {
        val (_, lines) = ProviderLog.capture {
            ProviderLog.w("教务", "认证失效 Cookie=private")
        }
        assertEquals(listOf("教务  警告 · 认证失效 Cookie=<redacted>"), lines)
    }

    @Test
    fun `并发诊断各自保留请求且不混入其他任务`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val first = async {
            ProviderLog.capture {
                ProviderLog.d("甲", "开始")
                started.complete(Unit)
                finish.await()
                withContext(Dispatchers.IO) { ProviderLog.d("甲", "结束") }
            }.second
        }
        started.await()
        ProviderLog.d("其他", "自动同步")
        val second = ProviderLog.capture { ProviderLog.d("乙", "完成") }.second
        finish.complete(Unit)
        assertEquals(listOf("乙  完成"), second)
        assertEquals(listOf("甲  开始", "甲  结束"), first.await())
    }

    @Test
    fun `跨线程回调归入发起请求的诊断并限制记录数量`() = runBlocking {
        val (_, lines) = ProviderLog.capture {
            val log = ProviderLog.requestLogger("课表")
            val (_, other) = ProviderLog.capture {
                withContext(Dispatchers.IO) { repeat(65) { log("请求 $it") } }
            }
            assertTrue(other.isEmpty())
        }
        assertEquals(60, lines.size)
        assertEquals("课表  请求 5", lines.first())
    }

    @Test
    fun `认证信息在写入请求记录前整行隐藏`() = runBlocking {
        val secret = UUID.randomUUID().toString()
        val messages = listOf(
            "Authorization: Bearer $secret",
            "Cookie: SESSION=x; another=$secret",
            "Set-Cookie: short=$secret; Path=/",
            "gateway_token=$secret",
            "login_token: $secret",
            "extras={mobile_login_token=$secret}",
            """{"mobile_gateway_token":"$secret"}""",
            """{"pwd":"$secret"}""",
            "password=$secret",
            "教务Cookie：$secret",
            "学校登录　Authorization　： Bearer $secret",
            "mobile_gateway_token＝$secret",
            "学校账号密码：$secret",
            "会话;jsessionid=$secret",
            "表单 St=$secret",
            "Sign=$secret",
            """{"service_ticket":"$secret"}""",
            "sessionId=$secret",
            "session_id=$secret",
            "请求签名：$secret",
            "登录票据：$secret",
        )
        for (message in messages) {
            val record = ProviderLog.capture { ProviderLog.d("教务", "$message\n读取课表完成") }.second.single()
            assertFalse(secret in record)
            assertTrue("读取课表完成" in record)
        }
    }
}
