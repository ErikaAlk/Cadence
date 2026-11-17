package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.*
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Test
import kotlin.test.*

class LzuCampusTransactionsTest {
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
