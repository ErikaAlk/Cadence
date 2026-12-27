package click.erikaalk.cadence.ui.settings

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeepAliveVisibilityTest {
    @Test fun `已开启的会话保活在切换登录方式后仍可关闭`() {
        assertTrue(showKeepAlive(accountLogin = true, enabled = true))
        assertFalse(showKeepAlive(accountLogin = true, enabled = false))
        assertTrue(showKeepAlive(accountLogin = false, enabled = false))
    }
}
