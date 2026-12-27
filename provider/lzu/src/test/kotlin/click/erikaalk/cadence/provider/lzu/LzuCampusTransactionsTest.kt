package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.*
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Test
import kotlin.test.*

class LzuCampusTransactionsTest {
    @Test fun `学校拒绝的新旧票据分别失效且退出后不能重新写入`() {
        val cache = LzuCampusCard.CardCache()
        val source = ProviderSession(emptyMap())
        fun ticket(token: String) = assertIs<ProviderResult.Success<LzuCampusCard.CardSession>>(
            LzuCampusCard.parseCardSession(
                MobileBody.decode("""{"code":1,"accNum":"001","token":"$token"}"""), source, cache.generation,
            ),
        ).value
        val old = ticket("first")
        val renewed = ticket("second")
        assertTrue(cache.store(old))
        cache.reject(old)
        assertNull(cache.current(source))
        assertTrue(cache.store(renewed))
        cache.reject(old)
        assertSame(renewed, cache.current(source))
        cache.reject(renewed)
        assertNull(cache.current(source))
        val pending = ticket("third")
        cache.clear()
        assertFalse(cache.store(pending))
        assertNull(cache.current(source))
    }

    @Test fun `校园卡请求有总时限且创建订单不自动重试`() {
        val card = LzuCampusCard(LzuMobile())
        for (client in listOf(card.client, card.paymentClient)) {
            assertEquals(35_000, client.callTimeoutMillis)
            assertFalse(client.followRedirects)
        }
        assertFalse(card.paymentClient.retryOnConnectionFailure)
    }

    @Test fun `充值预检失败不记录请求且限额内的订单仅记录一次`() {
        val options = CampusRechargeOptions(true, "", listOf(CampusRechargeWallet("1:2", "钱包", 1000)),
            listOf(CampusRechargeChannel("3:", "渠道")), "account")
        val recorded = mutableListOf<Long>()
        fun prepare(amount: Long, account: String = "account", wallet: String = "1:2", channel: String = "3:") =
            LzuCampusCard.prepareRecharge(options, account, wallet, channel, amount, "school") { recorded.add(amount) }

        assertIs<ProviderResult.Failure>(prepare(1001))
        assertIs<ProviderResult.Failure>(prepare(0))
        assertIs<ProviderResult.Failure>(prepare(1000, account = "other"))
        assertIs<ProviderResult.Failure>(prepare(1000, wallet = "1:3"))
        assertIs<ProviderResult.Failure>(prepare(1000, channel = "4:"))
        assertTrue(recorded.isEmpty())
        val order = assertIs<ProviderResult.Success<Map<String, String>>>(prepare(1000)).value
        assertEquals(listOf(1000L), recorded)
        assertEquals("10.00", order["MonTrans"])
        assertEquals("", order["ChildChannelId"])
    }

    private fun response(body: String) = Jsoup.parse("<EasyTong>$body</EasyTong>", "", Parser.xmlParser())

    @Test fun `兑换前校验校园卡票据和状态`() {
        fun ticket(body: String) = LzuCampusCard.parseTicket(kotlinx.serialization.json.Json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject)
        assertIs<ProviderResult.Success<*>>(ticket("""{"code":1,"data":"abc"}"""))
        for (body in listOf("""{"code":1,"data":true}""", """{"code":1}""", """{"code":1,"data":" "}""", "{}")) {
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(ticket(body)).error)
        }
    }

    @Test fun `校园卡会话必须有账户和可用于请求头的令牌`() {
        fun parseSession(body: String) = LzuCampusCard.parseCardSession(MobileBody.decode(body), ProviderSession(emptyMap()), 1)
        assertIs<ProviderResult.Success<*>>(parseSession("""{"code":1,"accNum":"001","token":"abc"}"""))
        for (body in listOf(
            """{"code":1,"accNum":"","token":"abc"}""", """{"code":1,"accNum":"a","token":[]}""",
            """{"code":1,"accNum":"a","token":"abc\r\n"}""", """{"code":1,"accNum":"a"}""", "[]",
        )) assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(parseSession(body)).error)
    }

    @Test fun `付款码只接受非空字符串且保留开头的零`() {
        val valid = LzuCampusCard.parsePaymentCode(MobileBody.decode("""{"code":1,"qRCode":"00123"}"""))
        assertEquals("00123", assertIs<ProviderResult.Success<CampusPaymentCode>>(valid).value.value)
        for (code in listOf("123", "true", "null", "[]", "{}", "\"  \"", "\"null\"")) {
            val result = LzuCampusCard.parsePaymentCode(MobileBody.decode("""{"code":1,"qRCode":$code}"""))
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(result).error)
        }
    }

    @Test fun `付款码缺字段时不触发重新登录`() {
        for (body in listOf("""{"code":1}""", """{"code":{}}""", "[]", "", "<html></html>")) {
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(LzuCampusCard.parsePaymentCode(MobileBody.decode(body))).error)
        }
        val expired = LzuCampusCard.parsePaymentCode(MobileBody.decode("""{"code":40014}"""))
        assertIs<ProviderError.AuthExpired>(assertIs<ProviderResult.Failure>(expired).error)
    }

    @Test fun `支付地址须包含有效主机并原样保留支付参数`() {
        val url = "https://example.org/path?id=a%2Bb&channel=3"
        for (body in listOf(
            """{"Code":1,"Url":"$url"}""",
            "<EasyTong><Code>1</Code><Url>https://example.org/path?id=a%2Bb&amp;channel=3</Url></EasyTong>",
        )) assertEquals(url, assertIs<ProviderResult.Success<CampusRechargePayment>>(LzuCampusCard.parsePayment(MobileBody.decode(body))).value.url)
        for (urlValue in listOf("https://", "https://bad host/", "http://account@example.org/", "https://example.org:99999/")) {
            val body = MobileBody.decode("""{"Code":1,"Url":"$urlValue"}""")
            assertIs<ProviderResult.Failure>(LzuCampusCard.parsePayment(body))
        }
    }

    @Test fun `支付响应字段类型不正确时返回解析失败`() {
        for (body in listOf("""{"Code":1,"Url":{}}""", """{"Code":[],"Url":"https://example.org"}""")) {
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(LzuCampusCard.parsePayment(MobileBody.decode(body))).error)
        }
    }

    @Test fun `账户标识缺失时终止查询`() {
        assertIs<ProviderResult.Failure>(LzuCampusCard.parseAccountId(response("<Code>1</Code>")))
        assertIs<ProviderResult.Failure>(LzuCampusCard.parseAccountId(response("")))
        assertEquals("123", assertIs<ProviderResult.Success<String>>(
            LzuCampusCard.parseAccountId(response("<Code>1</Code><EPID>123</EPID>"))).value)
    }

    @Test fun `钱包金额必须是数字且保留原有精度`() {
        fun wallets(amount: String) = LzuCampusCard.parseWallets(response(
            "<Code>1</Code><Table><WalletName>主钱包</WalletName><Unit>元</Unit><WalletMoney>$amount</WalletMoney></Table>"
        ))
        assertIs<ProviderResult.Failure>(wallets(""))
        assertIs<ProviderResult.Failure>(wallets("未知"))
        assertEquals("1.20", (wallets("1.20") as ProviderResult.Success).value.single().balance)
    }

    @Test fun `支付渠道字段类型错误时停止读取`() {
        fun channels(table: String) = LzuCampusCard.parseChannels(
            kotlinx.serialization.json.Json.parseToJsonElement("""{"Code":1,"Table":$table}""") as kotlinx.serialization.json.JsonObject
        )
        for (table in listOf(
            "[null]", """{"PayChannelId":{}}""",
            """{"PayChannelId":"000001","ChildChannelId":[]}""",
            """{"PayChannelId":"000001","ChildChannelId":true}""",
            """{"PayChannelId":"000001","ChildChannelId":1.5}""",
        )) {
            assertIs<ProviderResult.Failure>(channels(table))
        }
        assertIs<ProviderResult.Success<*>>(channels("""[{"PayChannelId":"000001"}]"""))
    }

    @Test fun `学校新增未知支付渠道时不给出可选支付名称`() {
        kotlin.test.assertNull(LzuCampusCard.rechargeChannelName("999999"))
    }

    @Test fun `学校商户区分餐饮直饮水和浴室`() {
        for (merchant in listOf("芝兰苑一楼", "紫芝苑三楼", "玉树苑二楼", "综合体二楼")) assertEquals("DINING", LzuCampusCard.merchantKind(merchant))
        assertEquals("WATER", LzuCampusCard.merchantKind("后勤直饮水机"))
        assertEquals("BATH", LzuCampusCard.merchantKind("学生公寓中心浴室"))
        assertEquals("UNKNOWN", LzuCampusCard.merchantKind("校园打印店"))
        assertEquals("UNKNOWN", LzuCampusCard.merchantKind("综合体育馆"))
        assertEquals("UNKNOWN", LzuCampusCard.merchantKind("芝兰苑打印店"))
    }
    private fun parse(money: String = "-20.98元", date: String = "17日", unit: String = "元", total: Int = 2, offset: Int = 0): ProviderResult<CampusTransactionPage> {
        val xml = """<EasyTong><Code>1</Code><AllRecSum>$total</AllRecSum><Row><Month>202611</Month><Table><BusinessName>校园商户</BusinessName><FeeCategory>1</FeeCategory><Day>$date</Day><Time>12:19:28</Time><TypeName>消费</TypeName><Money>$money</Money><PayRecNum>transaction-one</PayRecNum><Unit>$unit</Unit><UploadTime>20261117122000</UploadTime></Table></Row></EasyTong>"""
        return LzuCampusCard.parseTransactions(Jsoup.parse(xml, "", Parser.xmlParser()), "account-hash", offset)
    }
    @Test fun `真实金额格式精确到分并保留商户与分页`() {
        val page = assertIs<ProviderResult.Success<CampusTransactionPage>>(parse()).value
        assertEquals(-2098L, page.records.single().amountMinor)
        assertEquals("校园商户", page.records.single().merchant)
        assertEquals("CONSUMPTION", page.records.single().kind)
        assertEquals(1, page.nextOffset)
    }
    @Test fun `正额流水缺少交易类别时不能判定充值核对完成`() {
        val xml = """<EasyTong><AllRecSum>1</AllRecSum><Row><Month>202611</Month><Table><Day>17日</Day><Time>12:19:28</Time><Money>20.00元</Money><PayRecNum>credit</PayRecNum><Unit>元</Unit></Table></Row></EasyTong>"""
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        assertIs<ProviderResult.Failure>(LzuCampusCard.parseTransactions(doc, "account", 0))
    }

    @Test fun `异常分页仍保留同页可确认的充值记录`() {
        val credit = "<Table><Day>17日</Day><Time>12:19:28</Time><Money>20.00元</Money>" +
            "<PayRecNum>credit</PayRecNum><Unit>元</Unit><FeeCategory>2</FeeCategory></Table>"
        val broken = "<Table><Day>17日</Day><Time>12:19:29</Time><Money>-2.00元</Money>" +
            "<PayRecNum>other</PayRecNum><Unit>元</Unit></Table>"
        for (rows in listOf(credit + broken, broken + credit, credit + credit)) {
            val doc = response("<Code>1</Code><AllRecSum>2</AllRecSum><Row><Month>202611</Month>$rows</Row>")
            val failure = assertIs<ProviderResult.Failure>(LzuCampusCard.parseTransactions(doc, "account", 0))
            val credits = assertNotNull(assertIs<ProviderError.ParseFailed>(failure.error).credits)
            assertEquals("account", credits.accountKey)
            assertEquals("credit", credits.records.single().id)
            assertEquals(2000L, credits.records.single().amountMinor)
        }
    }
    @Test fun `金额多余有效小数与溢出明确失败`() {
        assertIs<ProviderResult.Failure>(parse("-1.239元"))
        assertIs<ProviderResult.Failure>(parse("-92233720368547758.09元"))
        assertIs<ProviderResult.Failure>(parse(unit = "美元"))
    }
    @Test fun `日期非法和分页截断明确失败`() {
        assertIs<ProviderResult.Failure>(parse(date = "31日"))
        assertIs<ProviderResult.Failure>(parse(total = 0))
    }
}
