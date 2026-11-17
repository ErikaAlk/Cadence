package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString.Companion.toByteString
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class LzuCampusCard(private val mobile: LzuMobile) : CampusCardAdapter {
    override val transportNotice = "学校校园卡接口使用 HTTP，校园卡令牌、余额和付款码会明文传输。学校账号密码仅通过 HTTPS 发送。"
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).followRedirects(false).build()
    private val transport = MobileTransport(client)

    private class CardSession(val account: String, val token: String, val source: ProviderSession, val generation: Long) {
        val createdAt = System.nanoTime()
        val accountLock = Mutex()
        var epid: String? = null
    }
    private val exchangeLock = Mutex()
    private val cacheGuard = Any()
    private val generation = AtomicLong()
    @Volatile private var cached: CardSession? = null

    override fun clearSession() = synchronized(cacheGuard) {
        generation.incrementAndGet()
        cached = null
    }

    private suspend fun cardSession(session: ProviderSession): ProviderResult<CardSession> = exchangeLock.withLock {
        cached?.takeIf { it.source == session && it.generation == generation.get() &&
            System.nanoTime() - it.createdAt < TimeUnit.MINUTES.toNanos(5) }?.let {
            return@withLock ProviderResult.Success(it)
        }
        val version = generation.get()
        val result = exchange(session, version)
        synchronized(cacheGuard) {
            if (version != generation.get()) ProviderResult.Failure(ProviderError.AuthExpired)
            else {
                if (result is ProviderResult.Success) cached = result.value
                result
            }
        }
    }

    private suspend fun exchange(session: ProviderSession, version: Long): ProviderResult<CardSession> {
        if (!LzuMobile.hasSession(session)) return ProviderResult.Failure(ProviderError.AuthExpired)
        val ticket = mobile.request("/api/eusp-unify-terminal/app-user/getSt", session,
            query = mapOf("loginToken" to session.extras.getValue(LzuMobile.LOGIN), "serviceId" to "", "service" to ""))
        if (ticket is ProviderResult.Failure) return ticket
        val root = (ticket as ProviderResult.Success).value
        if (root.int("code") != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
        val response = post("ExchangeEtToken", mapOf("Time" to now(), "St" to root.text("data"), "ContentType" to "application/json"))
        if (response is ProviderResult.Failure) return response
        val value = Json.parseToJsonElement((response as ProviderResult.Success).value).jsonObject
        if (value.int("code") != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
        return ProviderResult.Success(CardSession(value.text("accNum"), value.text("token"), session, version))
    }

    private suspend fun <T> withCard(session: ProviderSession, block: suspend (CardSession) -> ProviderResult<T>): ProviderResult<T> {
        val initial = cardSession(session)
        if (initial is ProviderResult.Failure) return initial
        val card = (initial as ProviderResult.Success).value
        val result = block(card)
        if (result !is ProviderResult.Failure || result.error != ProviderError.AuthExpired) return result
        // 令牌被学校拒绝后重新兑换一次；网络错误不重复请求。
        exchangeLock.withLock { if (cached === card) cached = null }
        if (card.generation != generation.get()) return ProviderResult.Failure(ProviderError.AuthExpired)
        val renewed = cardSession(session)
        return when (renewed) {
            is ProviderResult.Failure -> renewed
            is ProviderResult.Success -> block(renewed.value)
        }
    }

    override suspend fun wallets(session: ProviderSession): ProviderResult<List<CampusWallet>> = withContext(Dispatchers.IO) {
        withCard(session) { card ->
        val epid = card.accountLock.withLock {
            card.epid?.let { return@withLock ProviderResult.Success(it) }
            val account = signed("GetAccInfo", card)
            if (account is ProviderResult.Failure) return@withLock account
            val info = xml((account as ProviderResult.Success).value)
            if (info.selectFirst("Code")!!.text() != "1") return@withLock ProviderResult.Failure(ProviderError.AuthExpired)
            ProviderResult.Success(info.selectFirst("EPID")!!.text().also { card.epid = it })
        }
        if (epid is ProviderResult.Failure) return@withCard epid
        val result = signed("GetWalletMoney", card, mapOf("EPID" to (epid as ProviderResult.Success).value))
        if (result is ProviderResult.Failure) return@withCard result
        val doc = xml((result as ProviderResult.Success).value)
        if (doc.selectFirst("Code")!!.text() != "1") return@withCard ProviderResult.Failure(ProviderError.AuthExpired)
        ProviderResult.Success(doc.select("EasyTong > Table").map { row ->
            val balance = row.selectFirst("WalletMoney")!!.text()
            balance.toBigDecimal()
            CampusWallet(row.selectFirst("WalletName")!!.text(), balance, row.selectFirst("Unit")!!.text())
        })
        }
    }

    override suspend fun paymentCode(session: ProviderSession): ProviderResult<CampusPaymentCode> = withContext(Dispatchers.IO) {
        withCard(session) { card ->
        val result = signed("getH5QRCode", card)
        if (result is ProviderResult.Failure) return@withCard result
        val root = Json.parseToJsonElement((result as ProviderResult.Success).value).jsonObject
        if (root.int("code") != 1) return@withCard ProviderResult.Failure(ProviderError.AuthExpired)
        ProviderResult.Success(CampusPaymentCode(root.text("qRCode").also { require(it.isNotBlank()) },
            System.currentTimeMillis() + DISPLAY_MILLIS))
        }
    }

    private suspend fun signed(path: String, session: CardSession, extra: Map<String, String> = emptyMap()): ProviderResult<String> {
        val values = (mapOf("AccNum" to session.account, "Time" to now()) + extra).toSortedMap()
        val signature = sign(values, session.token)
        return post(path, values + mapOf("Sign" to signature, "ContentType" to "application/json"), session.token)
    }

    private suspend fun post(path: String, values: Map<String, String>, token: String? = null): ProviderResult<String> {
        val form = FormBody.Builder()
        values.forEach { (key, value) -> form.add(key, value) }
        val builder = Request.Builder().url("$BASE/$path").post(form.build()).header("User-Agent", LzuMobile.USER_AGENT)
        token?.let { builder.header("Authorization", it) }
        return transport.execute(builder.build())
    }

    private fun xml(value: String) = Jsoup.parse(value, "", Parser.xmlParser())
    private fun now() = ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))

    companion object {
        private const val BASE = "http://app.lzu.edu.cn:8080/easytong_app"
        // 这是客户端展示期限，学校响应没有提供服务端有效期。
        private const val DISPLAY_MILLIS = 60_000L
        internal fun sign(values: Map<String, String>, token: String): String {
            val plain = values.toSortedMap().values.joinToString("|", postfix = "|") + token
            return MessageDigest.getInstance("MD5").digest(plain.toByteArray(Charsets.UTF_8)).toByteString().hex()
        }
    }
}
