package click.erikaalk.cadence.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
class CampusRechargePayment private constructor(val url: String) {
    override fun toString() = "CampusRechargePayment(redacted)"

    companion object {
        /** 校验新订单和本机留存的地址，支付参数按学校返回的原文打开。 */
        fun fromUrl(url: String?): CampusRechargePayment? {
            val parsed = url?.toHttpUrlOrNull() ?: return null
            val prefix = "${parsed.scheme}://"
            if (!url.startsWith(prefix) || url.getOrNull(prefix.length) == '/') return null
            if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
            return CampusRechargePayment(url)
        }
    }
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

/** 同页含不完整记录时，已识别的充值仅用于阻止重复支付。 */
class CampusCredits(val accountKey: String, val records: List<CampusTransaction>) {
    init {
        require(records.isNotEmpty() && records.all { it.kind == "RECHARGE" && it.id.isNotBlank() })
    }
    override fun toString() = "CampusCredits(redacted)"
}

data class CampusWalletSnapshot(val wallets: List<CampusWallet>, val updatedAt: Long)

data class CampusWallet(val name: String, val balance: String, val unit: String)

/** 付款凭证仅在当前页面内存中存在。 */
class CampusPaymentCode(val value: String, val displayUntilMillis: Long) {
    override fun toString() = "CampusPaymentCode(redacted)"
}
