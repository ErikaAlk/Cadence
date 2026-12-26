package click.erikaalk.cadence.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentCodeVisibilityTest {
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
