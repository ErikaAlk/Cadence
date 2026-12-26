package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LzuMobileLiveTest {
    @Test fun `真实学校接口能解密空凭据并返回参数校验结果`() = runBlocking {
        assumeTrue(System.getenv("CADENCE_LIVE_TESTS") == "1")
        val response = LzuMobile().request("/api/eusp-unify-terminal/app-user/login", body = buildJsonObject {
            put("app_os", 2); put("name", ""); put("pwd", "")
        })
        val result = assertIs<ProviderResult.Success<*>>(response).value as kotlinx.serialization.json.JsonObject
        assertEquals(0, result.intOrNull("code"))
        val message = checkNotNull(result.requiredText("message"))
        assertTrue(message.contains("账号不能为空"))
        assertTrue(message.contains("密码不能为空"))
    }
}
