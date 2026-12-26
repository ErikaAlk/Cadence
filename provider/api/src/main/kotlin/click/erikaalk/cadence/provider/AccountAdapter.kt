package click.erikaalk.cadence.provider

import java.time.LocalDate

interface AccountAdapter {
    suspend fun login(username: String, password: String): ProviderResult<ProviderSession>
}

interface CampusCardAdapter {
    val transportNotice: String
    fun clearSession()
    suspend fun wallets(session: ProviderSession): ProviderResult<List<CampusWallet>>
    suspend fun paymentCode(session: ProviderSession): ProviderResult<CampusPaymentCode>
    suspend fun rechargeOptions(session: ProviderSession): ProviderResult<CampusRechargeOptions>
    /** 预检通过后、发送订单前调用一次 beforeSend。记录保存失败时不得发送订单。 */
    suspend fun createRecharge(
        session: ProviderSession, accountKey: String, walletId: String, channelId: String, amountMinor: Long,
        beforeSend: () -> Unit,
    ): ProviderResult<CampusRechargePayment>
    suspend fun transactions(session: ProviderSession, from: LocalDate, to: LocalDate, offset: Int, count: Int): ProviderResult<CampusTransactionPage>
}

data class CampusRechargeOptions(val available: Boolean, val message: String,
    val wallets: List<CampusRechargeWallet> = emptyList(), val channels: List<CampusRechargeChannel> = emptyList(), val accountKey: String = "")
data class CampusRechargeWallet(val id: String, val name: String, val limitMinor: Long)
data class CampusRechargeChannel(val id: String, val name: String)
class CampusRechargePayment(val url: String) {
    override fun toString() = "CampusRechargePayment(redacted)"
}

data class CampusTransaction(
    val id: String,
    val occurredAt: Long,
    val amountMinor: Long,
    val kind: String,
    val title: String,
    val postedAt: String,
    val merchant: String,
    val merchantKind: String,
)

data class CampusTransactionPage(val accountKey: String, val records: List<CampusTransaction>, val total: Int, val nextOffset: Int?)

data class CampusWalletSnapshot(val wallets: List<CampusWallet>, val updatedAt: Long)

data class CampusWallet(val name: String, val balance: String, val unit: String)

/** 付款凭证仅在当前页面内存中存在。 */
class CampusPaymentCode(val value: String, val displayUntilMillis: Long) {
    override fun toString() = "CampusPaymentCode(redacted)"
}
