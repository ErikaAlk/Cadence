package click.erikaalk.cadence.provider

interface AccountAdapter {
    suspend fun login(username: String, password: String): ProviderResult<ProviderSession>
}

interface CampusCardAdapter {
    val transportNotice: String
    fun clearSession()
    suspend fun wallets(session: ProviderSession): ProviderResult<List<CampusWallet>>
    suspend fun paymentCode(session: ProviderSession): ProviderResult<CampusPaymentCode>
}

data class CampusWalletSnapshot(val wallets: List<CampusWallet>, val updatedAt: Long)

data class CampusWallet(val name: String, val balance: String, val unit: String)

/** 付款凭证仅在当前页面内存中存在。 */
class CampusPaymentCode(val value: String, val displayUntilMillis: Long) {
    override fun toString() = "CampusPaymentCode(redacted)"
}
