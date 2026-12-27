package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString.Companion.toByteString
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class LzuCampusCard(private val mobile: LzuMobile) : CampusCardAdapter {
    override val transportNotice = "学校校园卡接口使用 HTTP，校园卡令牌、余额和付款码会明文传输。学校账号密码仅通过 HTTPS 发送。"
    internal val client by lazy { LzuHttp.defaultClient() }
    private val transport by lazy { MobileTransport(client) }
    internal val paymentClient by lazy { client.newBuilder().retryOnConnectionFailure(false).build() }
    private val paymentTransport by lazy { MobileTransport(paymentClient) }

    internal class CardSession(val account: String, val token: String, val source: ProviderSession, val generation: Long) {
        val createdAt = System.nanoTime()
        val accountLock = Mutex()
        var epid: String? = null
    }
    internal class CardCache {
        @Volatile var generation = 0L
            private set
        private var cached: CardSession? = null

        @Synchronized fun clear() {
            generation++
            cached = null
        }

        @Synchronized fun current(source: ProviderSession): CardSession? = cached?.takeIf {
            it.source == source && System.nanoTime() - it.createdAt < TimeUnit.MINUTES.toNanos(5)
        }

        @Synchronized fun store(card: CardSession): Boolean {
            if (generation != card.generation) return false
            cached = card
            return true
        }

        @Synchronized fun reject(card: CardSession) {
            if (cached === card) cached = null
        }
    }

    private val exchangeLock = Mutex()
    private val cache = CardCache()

    override fun clearSession() = cache.clear()

    private suspend fun cardSession(session: ProviderSession, version: Long = cache.generation): ProviderResult<CardSession> =
        exchangeLock.withLock {
            val current = cache.current(session)
            if (version != cache.generation) return@withLock ProviderResult.Failure(ProviderError.AuthExpired)
            if (current != null) return@withLock ProviderResult.Success(current)
            val result = exchange(session, version)
            if (version != cache.generation || result is ProviderResult.Success && !cache.store(result.value)) {
                return@withLock ProviderResult.Failure(ProviderError.AuthExpired)
            }
            result
        }

    private suspend fun exchange(session: ProviderSession, version: Long): ProviderResult<CardSession> {
        if (!LzuMobile.hasSession(session)) return ProviderResult.Failure(ProviderError.AuthExpired)
        val login = session.extras[LzuMobile.LOGIN]?.takeIf { it.isUsableToken() }
            ?: return ProviderResult.Failure(ProviderError.AuthExpired)
        val ticket = mobile.request("/api/eusp-unify-terminal/app-user/getSt", session,
            query = mapOf("loginToken" to login, "serviceId" to "", "service" to ""))
        if (ticket is ProviderResult.Failure) return ticket
        val credential = parseTicket((ticket as ProviderResult.Success).value)
        if (credential is ProviderResult.Failure) return credential
        val response = post("ExchangeEtToken", mapOf("Time" to now(), "St" to (credential as ProviderResult.Success).value, "ContentType" to "application/json"))
        if (response is ProviderResult.Failure) return response
        return parseCardSession((response as ProviderResult.Success).value, session, version)
    }

    private suspend fun <T> withCard(session: ProviderSession, block: suspend (CardSession) -> ProviderResult<T>): ProviderResult<T> {
        val version = cache.generation
        suspend fun read(card: CardSession): ProviderResult<T> {
            val result = block(card)
            if (result is ProviderResult.Failure && result.error == ProviderError.AuthExpired) cache.reject(card)
            return result
        }
        val initial = cardSession(session, version)
        if (initial is ProviderResult.Failure) return initial
        val result = read((initial as ProviderResult.Success).value)
        if (result !is ProviderResult.Failure || result.error != ProviderError.AuthExpired) return result
        return when (val renewed = cardSession(session, version)) {
            is ProviderResult.Failure -> renewed
            is ProviderResult.Success -> read(renewed.value)
        }
    }

    private suspend fun accountId(card: CardSession, refresh: Boolean = false): ProviderResult<String> =
        card.accountLock.withLock {
            if (!refresh) card.epid?.let { return@withLock ProviderResult.Success(it) }
            val account = signedXml("GetAccInfo", card)
            if (account is ProviderResult.Failure) return@withLock account
            val parsed = parseAccountId((account as ProviderResult.Success).value)
            if (parsed is ProviderResult.Success) card.epid = parsed.value
            parsed
        }

    override suspend fun wallets(session: ProviderSession): ProviderResult<List<CampusWallet>> = withContext(Dispatchers.IO) {
        withCard(session) { card ->
            val epid = accountId(card)
            if (epid is ProviderResult.Failure) return@withCard epid
            val result = signedXml("GetWalletMoney", card, mapOf("EPID" to (epid as ProviderResult.Success).value))
            if (result is ProviderResult.Failure) return@withCard result
            parseWallets((result as ProviderResult.Success).value)
        }
    }

    override suspend fun paymentCode(session: ProviderSession): ProviderResult<CampusPaymentCode> = withContext(Dispatchers.IO) {
        withCard(session) { card ->
            val result = signed("getH5QRCode", card)
            if (result is ProviderResult.Failure) return@withCard result
            parsePaymentCode((result as ProviderResult.Success).value)
        }
    }

    override suspend fun rechargeOptions(session: ProviderSession): ProviderResult<CampusRechargeOptions> = withContext(Dispatchers.IO) {
        withCard(session) { card ->
            val result = signedXml("GetSelfTransferParams", card)
            if (result is ProviderResult.Failure) return@withCard result
            val doc = (result as ProviderResult.Success).value
            val code = doc.selectFirst("Code")?.text()
            if (code in setOf("40004", "40014", "40015")) return@withCard ProviderResult.Failure(ProviderError.AuthExpired)
            if (code != "1") return@withCard mobileParseFailure(doc.selectFirst("Msg")?.text() ?: "无法读取学校充值设置")
            if (doc.selectFirst("IsSelf")?.text() != "1") return@withCard ProviderResult.Success(CampusRechargeOptions(false, "学校未为当前账户开通自助充值"))
            val authority = signedXml("GetAccRechargeAuthority", card)
            if (authority is ProviderResult.Failure) return@withCard authority
            val permissions = (authority as ProviderResult.Success).value
            if (permissions.selectFirst("Code")?.text() != "1") return@withCard mobileParseFailure(permissions.selectFirst("Msg")?.text() ?: "无法读取充值权限")
            if (permissions.selectFirst("Authority")?.text() != "1") return@withCard ProviderResult.Success(CampusRechargeOptions(false, "学校不允许当前账户自助充值"))
            rechargeChoices(card)
        }
    }

    private suspend fun rechargeChoices(card: CardSession): ProviderResult<CampusRechargeOptions> {
        val account = accountId(card, refresh = true)
        if (account is ProviderResult.Failure) return account
        val epid = (account as ProviderResult.Success).value
        val walletsResult = signedXml("GetBankTransferWallet", card, mapOf("CardAccNum" to "0", "EPID" to epid))
        if (walletsResult is ProviderResult.Failure) return walletsResult
        val walletsDoc = (walletsResult as ProviderResult.Success).value
        if (walletsDoc.selectFirst("Code")?.text() != "1") return mobileParseFailure("无法读取充值钱包")
        val wallets = mutableListOf<CampusRechargeWallet>()
        for (row in walletsDoc.select("EasyTong > Table")) {
            val name = row.selectFirst("CardName")?.text().orEmpty()
            if (!name.contains("CPU", ignoreCase = true)) continue
            val cardId = row.selectFirst("CardAccNum")?.text()?.takeIf { it.isNotBlank() } ?: return mobileParseFailure("充值钱包缺少卡片编号")
            val walletId = row.selectFirst("WalletNum")?.text()?.takeIf { it.isNotBlank() } ?: return mobileParseFailure("充值钱包缺少编号")
            val limitResult = signedXml("GetRechargeLimit", card, mapOf("CardAccNum" to cardId, "WalletNum" to walletId, "EPID" to epid))
            if (limitResult is ProviderResult.Failure) return limitResult
            val limitDoc = (limitResult as ProviderResult.Success).value
            if (limitDoc.selectFirst("Code")?.text() != "1") return mobileParseFailure("无法读取学校充值限额")
            val limit = limitDoc.selectFirst("OneLimit")?.text()?.toBigDecimalOrNull() ?: return mobileParseFailure("学校充值限额无效")
            if (limit.signum() <= 0 || limit.stripTrailingZeros().scale() > 2 || limit > Long.MAX_VALUE.toBigDecimal().movePointLeft(2)) return mobileParseFailure("学校充值限额无效")
            wallets += CampusRechargeWallet("$cardId:$walletId", name, limit.movePointRight(2).longValueExact())
        }
        if (wallets.size > 1) return mobileParseFailure("学校充值钱包不唯一，请核对学校设置")
        val channelsResult = signed("getPayTypeFromAggregate", card, mapOf("EPID" to epid, "PayOrigin" to "1"), includeAccount = false)
        if (channelsResult is ProviderResult.Failure) return channelsResult
        val channelsBody = (channelsResult as ProviderResult.Success).value
        val channels: List<CampusRechargeChannel>
        if (channelsBody.json != null) {
            val parsed = parseChannels(channelsBody.json)
            if (parsed is ProviderResult.Failure) return parsed
            channels = (parsed as ProviderResult.Success).value
        } else {
            val channelsDoc = channelsBody.xml ?: return mobileParseFailure("支付渠道响应格式无效")
            if (channelsDoc.selectFirst("Code")?.text() != "1") return mobileParseFailure("学校支付渠道不可用：" + channelsDoc.selectFirst("Msg")?.text().orEmpty())
            val values = mutableListOf<CampusRechargeChannel>()
            for (row in channelsDoc.select("EasyTong > Table")) {
                val channel = row.selectFirst("PayChannelId")?.text() ?: return mobileParseFailure("学校支付渠道缺少编号")
                val name = rechargeChannelName(channel) ?: return mobileParseFailure("学校返回未支持的支付渠道")
                values += CampusRechargeChannel(channel + ":" + row.selectFirst("ChildChannelId")?.text().orEmpty(), name)
            }
            channels = values
        }
        return ProviderResult.Success(CampusRechargeOptions(wallets.isNotEmpty() && channels.isNotEmpty(),
            if (wallets.isEmpty()) "学校未提供可充值钱包" else if (channels.isEmpty()) "学校未提供可用支付渠道" else "请选择充值金额和支付方式", wallets, channels,
            MessageDigest.getInstance("SHA-256").digest(("lzu:" + card.account).toByteArray()).toByteString().hex()))
    }

    override suspend fun createRecharge(
        session: ProviderSession, accountKey: String, walletId: String, channelId: String, amountMinor: Long,
        beforeSend: () -> Unit,
    ): ProviderResult<CampusRechargePayment> = withContext(Dispatchers.IO) {
        // 创建支付订单只发送一次，认证失败和网络结果未知均不重发。
        val sessionResult = cardSession(session)
        if (sessionResult is ProviderResult.Failure) return@withContext sessionResult
        val card = (sessionResult as ProviderResult.Success).value
        val choices = rechargeChoices(card)
        if (choices is ProviderResult.Failure) return@withContext choices
        val options = (choices as ProviderResult.Success).value
        val order = prepareRecharge(options, accountKey, walletId, channelId, amountMinor, requireNotNull(card.epid), beforeSend)
        if (order is ProviderResult.Failure) return@withContext order
        val result = signed("hzsunPayByOtherType", card, (order as ProviderResult.Success).value)
        if (result is ProviderResult.Failure) return@withContext result
        parsePayment((result as ProviderResult.Success).value)
    }

    override suspend fun transactions(session: ProviderSession, from: LocalDate, to: LocalDate, offset: Int, count: Int): ProviderResult<CampusTransactionPage> = withContext(Dispatchers.IO) {
        require(!to.isBefore(from) && count in 1..100 && offset in 0..(Int.MAX_VALUE - count))
        withCard(session) { card ->
            val epid = accountId(card)
            if (epid is ProviderResult.Failure) return@withCard epid
            val result = signedXml("GetDealRec", card, mapOf(
                "BeginDate" to from.format(DateTimeFormatter.BASIC_ISO_DATE), "EndDate" to to.format(DateTimeFormatter.BASIC_ISO_DATE),
                "CardAccNum" to "-1", "WalletNum" to "0", "TypeNum" to "-1", "BeginRecNum" to (offset + 1).toString(),
                "Count" to count.toString(), "EPID" to (epid as ProviderResult.Success).value,
            ))
            if (result is ProviderResult.Failure) return@withCard result
            val doc = (result as ProviderResult.Success).value
            val status = doc.selectFirst("Code")?.text()
            if (status in setOf("40004", "40014", "40015")) return@withCard ProviderResult.Failure(ProviderError.AuthExpired)
            if (status != "1") return@withCard mobileParseFailure("校园卡交易接口返回状态 $status")
            val accountKey = MessageDigest.getInstance("SHA-256").digest(("lzu:" + card.account).toByteArray()).toByteString().hex()
            parseTransactions(doc, accountKey, offset)
        }
    }

    private suspend fun signedXml(path: String, session: CardSession, extra: Map<String, String> = emptyMap()): ProviderResult<Document> {
        val result = signed(path, session, extra)
        if (result is ProviderResult.Failure) return result
        val document = (result as ProviderResult.Success).value.xml ?: return mobileParseFailure("校园卡响应格式无效")
        return ProviderResult.Success(document)
    }

    private suspend fun signed(path: String, session: CardSession, extra: Map<String, String> = emptyMap(), includeAccount: Boolean = true): ProviderResult<MobileBody> {
        val values = (mapOf("Time" to now()) + (if (includeAccount) mapOf("AccNum" to session.account) else emptyMap()) + extra).toSortedMap()
        val signature = sign(values, session.token)
        return post(path, values + mapOf("Sign" to signature, "ContentType" to "application/json"), session.token)
    }

    private suspend fun post(path: String, values: Map<String, String>, token: String? = null): ProviderResult<MobileBody> {
        val form = FormBody.Builder()
        values.forEach { (key, value) -> form.add(key, value) }
        val encoded = form.build()
        val body = if (path == "hzsunPayByOtherType") object : RequestBody() {
            override fun contentType() = encoded.contentType()
            override fun contentLength() = encoded.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: okio.BufferedSink) = encoded.writeTo(sink)
        } else encoded
        val builder = Request.Builder().url("$BASE/$path").post(body).header("User-Agent", LzuMobile.USER_AGENT)
        token?.let { builder.header("Authorization", it) }
        return (if (path == "hzsunPayByOtherType") paymentTransport else transport).execute(builder.build())
    }

    private fun now() = CardTime.request.format(Instant.now())

    companion object {
        private object CardTime {
            val zone = ZoneId.of("Asia/Shanghai")
            val request = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", java.util.Locale.ROOT).withZone(zone)
        }

        internal fun parseTicket(root: JsonObject): ProviderResult<String> {
            val status = root.intOrNull("code") ?: return mobileParseFailure("校园卡票据响应缺少状态码")
            if (status != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val ticket = root.requiredText("data") ?: return mobileParseFailure("学校未返回有效校园卡票据")
            return ProviderResult.Success(ticket)
        }

        internal fun parseCardSession(body: MobileBody, session: ProviderSession, version: Long): ProviderResult<CardSession> {
            val value = body.json ?: return mobileParseFailure("校园卡认证响应格式无效")
            val status = value.intOrNull("code") ?: return mobileParseFailure("校园卡认证响应缺少状态码")
            if (status != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val account = value.requiredText("accNum") ?: return mobileParseFailure("学校未返回校园卡账户")
            val token = value.requiredText("token")?.takeIf { it.isUsableToken() }
                ?: return mobileParseFailure("学校未返回有效校园卡凭据")
            return ProviderResult.Success(CardSession(account, token, session, version))
        }

        internal fun parsePaymentCode(body: MobileBody): ProviderResult<CampusPaymentCode> {
            val root = body.json ?: return mobileParseFailure("付款码响应格式无效")
            val status = root.intOrNull("code") ?: return mobileParseFailure("付款码响应缺少状态码")
            if (status != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val code = root.requiredText("qRCode") ?: return mobileParseFailure("学校未返回有效付款码")
            return ProviderResult.Success(CampusPaymentCode(code, System.currentTimeMillis() + DISPLAY_MILLIS))
        }

        internal fun parsePayment(body: MobileBody): ProviderResult<CampusRechargePayment> {
            val paymentUrl: String?
            if (body.json != null) {
                val response = body.json
                if (((response["Code"] ?: response["code"]) as? JsonPrimitive)?.contentOrNull != "1")
                    return mobileParseFailure("学校未返回有效订单状态，请核对支付记录")
                paymentUrl = (response["Url"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            } else {
                val response = body.xml ?: return mobileParseFailure("学校未返回有效订单状态，请核对支付记录")
                if (response.selectFirst("Code")?.text() != "1") return mobileParseFailure(response.selectFirst("Msg")?.text() ?: "学校未创建充值订单")
                paymentUrl = response.selectFirst("Url")?.text()
            }
            val payment = CampusRechargePayment.fromUrl(paymentUrl)
                ?: return mobileParseFailure("学校未返回有效支付地址，请核对订单状态后再操作")
            return ProviderResult.Success(payment)
        }

        internal fun prepareRecharge(
            options: CampusRechargeOptions, accountKey: String, walletId: String, channelId: String,
            amountMinor: Long, epid: String, beforeSend: () -> Unit,
        ): ProviderResult<Map<String, String>> {
            if (options.accountKey != accountKey) return ProviderResult.Failure(ProviderError.AuthExpired)
            val wallet = options.wallets.singleOrNull { it.id == walletId } ?: return mobileParseFailure("充值钱包已改变，请重新选择")
            if (!options.available || options.channels.none { it.id == channelId } || amountMinor !in 1..wallet.limitMinor)
                return mobileParseFailure("充值金额或支付渠道无效")
            val (cardId, walletNum) = walletId.split(":", limit = 2)
            val (channel, child) = channelId.split(":", limit = 2)
            val fields = mapOf("CardAccNum" to cardId, "EPID" to epid,
                "InEWalletNum" to walletNum, "MonTrans" to java.math.BigDecimal.valueOf(amountMinor, 2).toPlainString(),
                "ChildChannelId" to child, "PayChannelId" to channel,
                "Url" to "http://app.lzu.edu.cn:8080/easytong_webapp/#/rechargeResult?cardAccNum=$cardId&isOtherPay=true")
            beforeSend()
            return ProviderResult.Success(fields)
        }

        internal fun parseChannels(root: JsonObject): ProviderResult<List<CampusRechargeChannel>> {
            val code = ((root["Code"] ?: root["code"]) as? JsonPrimitive)?.contentOrNull
                ?: return mobileParseFailure("学校支付渠道缺少状态")
            if (code != "1") return mobileParseFailure("学校支付渠道不可用（$code）：" +
                ((root["Msg"] ?: root["msg"]) as? JsonPrimitive)?.contentOrNull.orEmpty())
            val table = root["Table"]
            val rows = when (table) {
                is JsonArray -> table
                is JsonObject -> listOf(table)
                null, JsonNull -> emptyList()
                else -> return mobileParseFailure("学校支付渠道列表无效")
            }
            return ProviderResult.Success(rows.map { item ->
                val row = item as? JsonObject ?: return mobileParseFailure("学校支付渠道记录无效")
                val channel = (row["PayChannelId"] as? JsonPrimitive)?.contentOrNull
                    ?: return mobileParseFailure("学校支付渠道缺少编号")
                val name = rechargeChannelName(channel) ?: return mobileParseFailure("学校返回未支持的支付渠道")
                val child = when (val value = row["ChildChannelId"]) {
                    null, JsonNull -> ""
                    is JsonPrimitive -> if (value.isString || value.longOrNull != null) value.content
                        else return mobileParseFailure("学校支付子渠道编号无效")
                    else -> return mobileParseFailure("学校支付子渠道编号无效")
                }
                CampusRechargeChannel("$channel:$child", name)
            })
        }

        // 渠道编号与名称来自学校公开 static/config.js。
        internal fun rechargeChannelName(id: String): String? = when (id) {
            "000001" -> "支付宝"
            "000002" -> "微信"
            "000004" -> "银联"
            "000005" -> "一码通"
            "000006" -> "建设银行"
            "000008" -> "威富通"
            "000009" -> "农业银行"
            "000010" -> "翼支付"
            "000011" -> "建行e码通"
            "000012" -> "招商银行"
            "000013" -> "银联商业服务"
            "000014" -> "工银融e联"
            "000015" -> "钉钉"
            else -> null
        }
        private const val BASE = "http://app.lzu.edu.cn:8080/easytong_app"
        // 这是客户端展示期限，学校响应没有提供服务端有效期。
        private const val DISPLAY_MILLIS = 60_000L
        internal fun sign(values: Map<String, String>, token: String): String {
            val plain = values.toSortedMap().values.joinToString("|", postfix = "|") + token
            return MessageDigest.getInstance("MD5").digest(plain.toByteArray(Charsets.UTF_8)).toByteString().hex()
        }

        internal fun parseAccountId(info: org.jsoup.nodes.Document): ProviderResult<String> {
            responseFailure(info)?.let { return it }
            val id = info.selectFirst("EPID")?.text()?.takeIf { it.isNotBlank() }
                ?: return mobileParseFailure("校园卡账户缺少学校标识")
            return ProviderResult.Success(id)
        }

        private fun responseFailure(doc: org.jsoup.nodes.Document): ProviderResult.Failure? =
            when (doc.selectFirst("EasyTong > Code")?.text()) {
                "1" -> null
                "40004", "40014", "40015" -> ProviderResult.Failure(ProviderError.AuthExpired)
                else -> mobileParseFailure("校园卡接口未返回有效状态")
            }

        internal fun parseWallets(doc: org.jsoup.nodes.Document): ProviderResult<List<CampusWallet>> {
            responseFailure(doc)?.let { return it }
            return ProviderResult.Success(doc.select("EasyTong > Table").map { row ->
                val balance = row.selectFirst("WalletMoney")?.text()?.takeIf { it.toBigDecimalOrNull() != null }
                    ?: return mobileParseFailure("校园卡余额无效")
                val name = row.selectFirst("WalletName")?.text()?.takeIf { it.isNotBlank() }
                    ?: return mobileParseFailure("校园卡钱包缺少名称")
                val unit = row.selectFirst("Unit")?.text()?.takeIf { it.isNotBlank() }
                    ?: return mobileParseFailure("校园卡余额缺少单位")
                CampusWallet(name, balance, unit)
            })
        }

        internal fun parseTransactions(doc: Document, accountKey: String, offset: Int): ProviderResult<CampusTransactionPage> {
            val total = doc.selectFirst("AllRecSum")?.text()?.toIntOrNull()
            val records = mutableListOf<CampusTransaction>()
            var error: String? = null
            for (month in doc.select("EasyTong > Row")) {
                val value = month.selectFirst("Month")?.text().orEmpty()
                if (!TransactionRules.month.matches(value)) {
                    error = "校园卡交易月份无效"
                    continue
                }
                val yearMonth = YearMonth.of(value.take(4).toInt(), value.takeLast(2).toInt())
                for (row in month.select("Table")) {
                    when (val result = parseTransaction(row, yearMonth)) {
                        is ProviderResult.Success -> records += result.value
                        is ProviderResult.Failure -> error = (result.error as ProviderError.ParseFailed).detail
                    }
                }
            }
            val count = offset.toLong() + records.size
            if (total == null) error = "校园卡交易响应缺少总记录数"
            else if (error == null && (count > total || records.map { it.id }.toSet().size != records.size ||
                    (records.isEmpty() && offset < total))) error = "校园卡交易分页返回不完整"
            if (error != null) {
                val credits = records.filter { it.kind == "RECHARGE" }.distinct()
                val evidence = if (credits.isEmpty()) null else CampusCredits(accountKey, credits)
                return ProviderResult.Failure(ProviderError.ParseFailed(error, evidence))
            }
            val size = checkNotNull(total)
            return ProviderResult.Success(CampusTransactionPage(accountKey, records, size, count.toInt().takeIf { it < size }))
        }

        private object TransactionRules {
            val month = Regex("[0-9]{4}(0[1-9]|1[0-2])")
            val time = Regex("([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]")
            val bath = listOf("浴室", "澡堂", "洗浴", "洗衣")
            val water = listOf("直饮水", "饮用水", "饮水机", "开水房")
            val dining = listOf(
                Regex("(芝兰苑|玉树苑|紫芝苑|嘉禾苑|桃李食园)([一二三四五六123456]楼)?(餐厅)?"),
                Regex("综合体[一二三四1234]楼"),
                Regex(".*(食堂|餐厅|餐饮)([一二三四五六123456]楼)?"),
            )
        }

        private fun parseTransaction(row: Element, month: YearMonth): ProviderResult<CampusTransaction> {
            val id = row.selectFirst("PayRecNum")?.text()?.takeIf { it.isNotBlank() }
                ?: return mobileParseFailure("校园卡交易缺少唯一编号")
            val day = row.selectFirst("Day")?.text()?.removeSuffix("日")?.toIntOrNull()?.takeIf(month::isValidDay)
                ?: return mobileParseFailure("校园卡交易日期无效")
            val unit = row.selectFirst("Unit")?.text()
            if (unit != "元") return mobileParseFailure("校园卡交易币种无效")
            val amount = row.selectFirst("Money")?.text()?.removeSuffix(unit)?.toBigDecimalOrNull()
                ?: return mobileParseFailure("校园卡交易金额无效")
            if (amount.stripTrailingZeros().scale() > 2 || amount.abs() > Long.MAX_VALUE.toBigDecimal().movePointLeft(2))
                return mobileParseFailure("校园卡交易金额超出支持范围")
            val timeText = row.selectFirst("Time")?.text().orEmpty()
            if (!TransactionRules.time.matches(timeText)) return mobileParseFailure("校园卡交易时间无效")
            val at = month.atDay(day).atTime(LocalTime.parse(timeText)).atZone(CardTime.zone).toInstant()
            val kind = when (row.selectFirst("FeeCategory")?.text()) {
                null, "" -> return mobileParseFailure("校园卡交易缺少类别")
                "1" -> "CONSUMPTION"
                "2" -> "RECHARGE"
                "3" -> "SUBSIDY"
                "4" -> "TRANSFER"
                else -> "OTHER"
            }
            val merchant = row.selectFirst("BusinessName")?.text().orEmpty()
            return ProviderResult.Success(CampusTransaction(
                id, at.toEpochMilli(), amount.movePointRight(2).longValueExact(), kind,
                row.selectFirst("TypeName")?.text().orEmpty(), row.selectFirst("UploadTime")?.text().orEmpty(),
                merchant, merchantKind(merchant),
            ))
        }

        internal fun merchantKind(name: String): String = when {
            TransactionRules.bath.any(name::contains) -> "BATH"
            TransactionRules.water.any(name::contains) -> "WATER"
            TransactionRules.dining.any { it.matches(name) } -> "DINING"
            else -> "UNKNOWN"
        }
    }
}
