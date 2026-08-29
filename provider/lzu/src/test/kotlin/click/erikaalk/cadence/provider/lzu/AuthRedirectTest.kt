package click.erikaalk.cadence.provider.lzu

import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthRedirectTest {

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
