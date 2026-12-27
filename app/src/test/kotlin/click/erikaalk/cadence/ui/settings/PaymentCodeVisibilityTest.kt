package click.erikaalk.cadence.ui.settings

import click.erikaalk.cadence.connectedCardSourceId
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.CampusWalletSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentCodeVisibilityTest {
    @Test
    fun `余额只在更新时间之后的一分钟内复用`() {
        val snapshot = CampusWalletSnapshot(emptyList(), 100_000L)
        assertTrue(snapshot.isRecent(100_000L))
        assertTrue(snapshot.isRecent(159_999L))
        assertFalse(snapshot.isRecent(160_000L))
        assertFalse(snapshot.isRecent(99_999L))
    }

    @Test
    fun `获取付款码区分请求超时和访问过频并隐藏网络细节`() {
        val timeout = cardError(ProviderError.Network("private", timedOut = true))
        assertTrue(timeout.contains("超时"))
        assertFalse(timeout.contains("private"))
        assertTrue(cardError(ProviderError.Network("private")).contains("检查网络"))
        assertTrue(cardError(ProviderError.Server(429)).contains("请求过于频繁"))
        assertTrue(cardError(ProviderError.Server(504)).contains("超时"))
    }

    @Test
    fun `只有登录有效的学校来源可以读取余额和展示付款码`() {
        val school = ScheduleSource("school", "school", "教务", SourceType.SCHOOL)
        for (state in AuthState.entries) {
            val id = connectedCardSourceId(school.copy(authState = state))
            assertEquals(state.name, if (state == AuthState.CONNECTED) school.id else null, id)
        }
    }

    @Test
    fun `已处理的自动展示不因来源恢复而重复触发`() {
        assertTrue(shouldOpenPaymentCode("school", enabled = true, started = true, handled = false))
        assertFalse(shouldOpenPaymentCode(null, enabled = true, started = true, handled = true))
        assertFalse(shouldOpenPaymentCode("school", enabled = true, started = true, handled = true))
    }

    @Test
    fun `后台或未开启自动展示时不显示`() {
        assertFalse(shouldOpenPaymentCode("school", enabled = true, started = false, handled = false))
        assertFalse(shouldOpenPaymentCode("school", enabled = false, started = true, handled = false))
    }
}
