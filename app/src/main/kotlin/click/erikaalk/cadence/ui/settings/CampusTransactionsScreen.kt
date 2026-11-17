package click.erikaalk.cadence.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import click.erikaalk.cadence.designsystem.component.*
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.provider.*
import click.erikaalk.coloroskit.components.*
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun CampusTransactionsScreen(sourceId: String, onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val scroll = rememberScrollState()
    var month by remember { mutableStateOf(YearMonth.now(ZoneId.of("Asia/Shanghai"))) }
    var offset by remember(month) { mutableIntStateOf(0) }
    var records by remember(month) { mutableStateOf(emptyList<CampusTransaction>()) }
    var next by remember(month) { mutableStateOf<Int?>(null) }
    var total by remember(month) { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember(month) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(sourceId, month, offset, refresh) {
        loading = true
        error = null
        when (val result = graph.accounts.transactions(sourceId, month.atDay(1), month.atEndOfMonth(), offset)) {
            is ProviderResult.Failure -> error = when (val failure = result.error) {
                ProviderError.AuthExpired -> "校园卡认证失败，请重新登录学校账号"
                is ProviderError.ParseFailed -> failure.detail
                else -> "交易记录读取失败，请重试"
            }
            is ProviderResult.Success -> {
                val page = result.value
                if (offset > 0 && (total != page.total || page.records.any { incoming -> records.any { it.id == incoming.id } })) {
                    error = "交易记录已更新，请刷新"
                    next = null
                } else {
                    records = if (offset == 0) page.records else records + page.records
                    total = page.total
                    next = page.nextOffset
                }
            }
        }
        loading = false
    }
    CadencePage("交易记录", onBack = onBack, scrolledPx = { scroll.value.toFloat() }, snap = scroll) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            CardGroup {
                row { position -> MenuRow("月份", position, "${month.year}年${month.monthValue}月", buildList {
                    add(CoMenuItem("上个月") { month = month.minusMonths(1) })
                    if (month < YearMonth.now(ZoneId.of("Asia/Shanghai"))) add(CoMenuItem("下个月") { month = month.plusMonths(1) })
                }) }
                row { p -> CoListItem("刷新", p, enabled = !loading, onClick = { offset = 0; refresh++ }) }
            }
            CardGroup {
                records.forEach { record ->
                    row { p -> CoListItem(record.merchant.ifBlank { record.title }, p,
                        summary = Instant.ofEpochMilli(record.occurredAt).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("M月d日 HH:mm:ss")),
                        trailing = CoTrailing.Status("${BigDecimal.valueOf(record.amountMinor, 2).toPlainString()} 元", arrow = false)) }
                }
                if (loading) row { p -> CoListItem("正在读取…", p) }
                error?.let { message -> row { p -> CoListItem(message, p, onClick = { refresh++ }) } }
                if (!loading && error == null && records.isEmpty()) row { p -> CoListItem("暂无交易记录", p) }
                next?.let { value -> if (!loading) row { p -> CoListItem("加载更多", p, onClick = { offset = value }) } }
            }
        }
    }
}
