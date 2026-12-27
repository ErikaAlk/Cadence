package click.erikaalk.cadence.provider

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderLogTest {
    @Test
    fun `认证信息在写入请求记录前整行隐藏`() {
        val secret = UUID.randomUUID().toString()
        val messages = listOf(
            "Authorization: Bearer $secret",
            "Cookie: SESSION=x; another=$secret",
            "Set-Cookie: short=$secret; Path=/",
            "gateway_token=$secret",
            "login_token: $secret",
            """{"pwd":"$secret"}""",
            "password=$secret",
            "会话;jsessionid=$secret",
        )
        for (message in messages) {
            ProviderLog.d("教务", "$message\n读取课表完成")
            val record = ProviderLog.recent().last()
            assertFalse(secret in record)
            assertTrue("读取课表完成" in record)
        }
    }
}
