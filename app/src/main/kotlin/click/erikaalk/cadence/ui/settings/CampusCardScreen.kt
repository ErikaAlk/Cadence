package click.erikaalk.cadence.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import click.erikaalk.cadence.designsystem.component.*
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.provider.*
import click.erikaalk.cadence.ui.Format
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

@Composable
fun CampusCardScreen(sourceId: String?, bottomExtra: Dp, onLogin: () -> Unit, onTransactions: (String) -> Unit) {
    val graph = LocalContext.current.graph
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scroll = rememberScrollState()
    var snapshot by remember(sourceId) { mutableStateOf(sourceId?.let { graph.accounts.cachedWallets(it) }) }
    var walletError by remember(sourceId) { mutableStateOf<String?>(null) }
    var walletBusy by remember(sourceId) { mutableStateOf(false) }
    var autoCode by remember { mutableStateOf<Boolean?>(null) }
    var showCode by remember(sourceId) { mutableStateOf(false) }
    var refresh by remember(sourceId) { mutableIntStateOf(0) }
    var showRecharge by remember(sourceId) { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { showCode = false }
    LaunchedEffect(sourceId) {
        val enabled = graph.settings.current().campusCardAutoCode
        autoCode = enabled
        if (sourceId != null && enabled && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) showCode = true
    }
    LaunchedEffect(sourceId, refresh) {
        val source = sourceId ?: return@LaunchedEffect
        if (refresh == 0 && snapshot?.let { System.currentTimeMillis() - it.updatedAt < 60_000 } == true) return@LaunchedEffect
        walletBusy = true
        walletError = null
        when (val result = graph.accounts.wallets(source)) {
            is ProviderResult.Success -> snapshot = graph.accounts.cachedWallets(source)
            is ProviderResult.Failure -> walletError = cardError(result.error)
        }
        walletBusy = false
    }

    CadencePage(title = "校园卡", bottomExtra = bottomExtra, scrolledPx = { scroll.value.toFloat() }, snap = scroll) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            if (sourceId == null) {
                CardGroup {
                    row { p -> CoListItem("登录学校账号", p, trailing = CoTrailing.Arrow, onClick = onLogin) }
                }
            } else {
                CardGroup(footer = checkNotNull(graph.registry[sourceId]?.campusCard).transportNotice) {
                    row { p -> CoListItem("刷新余额", p, enabled = !walletBusy, onClick = { refresh++ },
                        summary = snapshot?.let { "${Format.ago(Instant.ofEpochMilli(it.updatedAt))}更新" },
                        trailing = if (walletBusy) CoTrailing.Status("正在读取…", arrow = false) else CoTrailing.None) }
                    snapshot?.wallets?.forEach { wallet ->
                        row { p -> CoListItem(wallet.name, p,
                            trailing = CoTrailing.Status("${wallet.balance} ${wallet.unit}", arrow = false),
                            onClick = { showCode = true }) }
                    }
                    if (snapshot?.wallets?.isEmpty() == true) row { p -> CoListItem("暂无钱包", p) }
                    walletError?.let { message -> row { p -> CoListItem(message, p) } }
                }
                CardGroup {
                    row { p -> CoListItem("充值", p, trailing = CoTrailing.Arrow, onClick = { showRecharge = true }) }
                    row { p -> CoListItem("交易记录", p, trailing = CoTrailing.Arrow, onClick = { onTransactions(sourceId) }) }
                    row { p -> CoListItem("显示付款码", p, trailing = CoTrailing.Arrow, onClick = { showCode = true }) }
                    row { p -> CoListItem("进入校园卡时显示付款码", p,
                        trailing = CoTrailing.Switch(autoCode == true, { enabled ->
                            autoCode = enabled
                            graph.scope.launch { graph.settings.setCampusCardAutoCode(enabled) }
                        }), enabled = autoCode != null) }
                }
            }
        }
    }
    if (showCode && sourceId != null) PaymentCodeDialog(sourceId, onDismiss = { showCode = false })
    if (showRecharge && sourceId != null) RechargeDialog(sourceId) { showRecharge = false }
}

@Composable
private fun RechargeDialog(sourceId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf<CampusRechargeOptions?>(null) }
    var walletId by rememberSaveable { mutableStateOf<String?>(null) }
    var channelId by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var paymentUrl by remember { mutableStateOf<String?>(null) }
    var confirmNew by remember { mutableStateOf(false) }
    var resumed by remember { mutableIntStateOf(0) }
    var arrived by remember { mutableStateOf<CampusTransaction?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("正在查询学校充值权限…") }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    LaunchedEffect(sourceId) {
        message = when (val result = graph.accounts.rechargeOptions(sourceId)) {
            is ProviderResult.Success -> {
                options = result.value
                if (walletId == null) walletId = result.value.wallets.firstOrNull()?.id
                if (channelId == null) channelId = result.value.channels.firstOrNull()?.id
                val attempt = result.value.accountKey.takeIf { it.isNotBlank() }?.let { graph.accounts.rechargeAttempt(sourceId, it) }
                submitted = attempt != null
                paymentUrl = attempt?.url
                if (attempt != null) "已有 ${java.math.BigDecimal.valueOf(attempt.amountMinor, 2).toPlainString()} 元充值请求，请核对支付和到账记录。" else result.value.message
            }
            is ProviderResult.Failure -> if (result.error is ProviderError.ParseFailed) (result.error as ProviderError.ParseFailed).detail else cardError(result.error)
        }
    }
    val wallet = options?.wallets?.singleOrNull { it.id == walletId }
    val decimal = amount.toBigDecimalOrNull()
    val minor = decimal?.takeIf { it.signum() > 0 && it.stripTrailingZeros().scale() <= 2 && it <= Long.MAX_VALUE.toBigDecimal().movePointLeft(2) }?.movePointRight(2)?.longValueExact()
    val valid = options?.available == true && wallet != null && channelId != null && minor != null && minor <= wallet.limitMinor
    LaunchedEffect(resumed, submitted, busy, options?.accountKey) {
        val key = options?.accountKey?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (!submitted || busy || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val attempt = graph.accounts.rechargeAttempt(sourceId, key) ?: return@LaunchedEffect
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.now(zone)
        val from = maxOf(Instant.ofEpochMilli(attempt.createdAt).atZone(zone).toLocalDate(), today.minusDays(30))
        var offset: Int? = 0
        while (offset != null) {
            when (val result = graph.accounts.transactions(sourceId, from, today, offset, 100)) {
                is ProviderResult.Failure -> return@LaunchedEffect
                is ProviderResult.Success -> {
                    if (result.value.accountKey != key) return@LaunchedEffect
                    val record = result.value.records.firstOrNull { it.kind == "RECHARGE" && it.amountMinor > 0 && it.occurredAt >= attempt.createdAt / 1000 * 1000 }
                    if (record != null) {
                        arrived = record
                        val time = Instant.ofEpochMilli(record.occurredAt).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"))
                        message = "查询到学校充值记录：$time，${java.math.BigDecimal.valueOf(record.amountMinor, 2).toPlainString()} 元。请在 Minto 核对记录并选择付款账户。"
                        return@LaunchedEffect
                    }
                    offset = result.value.nextOffset
                }
            }
        }
    }
    CoAlertDialog(onDismissRequest = onDismiss, dismissEnabled = !busy, title = "校园卡充值", message = message,
        buttons = listOf(CoDialogButton("关闭", enabled = !busy, onClick = {}),
            CoDialogButton("前往支付", enabled = valid && !submitted && !busy, dismissOnClick = false, onClick = {
                submitted = true
                busy = true
                scope.launch {
                    val browser = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://example.org"))
                    if (browser.resolveActivity(context.packageManager) == null) {
                        message = "请安装浏览器后再充值"
                        busy = false
                        submitted = false
                        return@launch
                    }
                    when (val result = graph.accounts.createRecharge(sourceId, requireNotNull(options).accountKey, requireNotNull(walletId), requireNotNull(channelId), requireNotNull(minor))) {
                        is ProviderResult.Success -> {
                            paymentUrl = result.value.url
                            message = "请在支付页面完成付款。到账记录可同步到 Minto，再选择付款账户。"
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(result.value.url)))
                            } else message = "支付地址已返回，请回到前台核对学校交易记录后继续操作。"
                        }
                        is ProviderResult.Failure -> message = "充值请求未确认成功，请先核对学校交易记录，避免重复付款。" + cardError(result.error)
                    }
                    busy = false
                }
            })),
        content = {
            Column(Modifier.fillMaxWidth().heightIn(max = CoTokens.Dialog.maxWidth).verticalScroll(rememberScrollState()).padding(horizontal = CoTokens.Dialog.paddingH)) {
                if (!submitted) {
                    options?.wallets?.forEach { value -> CoListItem(value.name, CoCardPosition.Full,
                        trailing = CoTrailing.Status(if (walletId == value.id) "已选择" else ""), onClick = { walletId = value.id }) }
                    CoTextField(amount, { amount = it }, label = "充值金额（元）", enabled = options?.available == true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        error = if (amount.isNotBlank() && !valid) "请输入不超过学校限额的金额，最多两位小数" else null)
                    wallet?.let { CadenceText("单笔限额 ${java.math.BigDecimal.valueOf(it.limitMinor, 2).toPlainString()} 元") }
                    options?.channels?.forEach { value -> CoListItem(value.name, CoCardPosition.Full,
                        trailing = CoTrailing.Status(if (channelId == value.id) "已选择" else ""), onClick = { channelId = value.id }) }
                } else {
                    paymentUrl?.let { url -> CoButton("继续支付", enabled = !busy, onClick = {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                    }) }
                    CoButton(if (arrived != null) "选择付款账户" else "同步到 Minto", enabled = !busy, onClick = {
                        val intent = context.packageManager.getLaunchIntentForPackage("click.erikaalk.minto")
                        if (intent == null) message = "请先安装 Minto 并设置校园卡自动记账"
                        else context.startActivity(intent.putExtra("campus_recharge", true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    })
                    CoButton("开始新的充值", enabled = !busy, type = CoButtonType.Transparent, onClick = { confirmNew = true })
                }
                Spacer(Modifier.height(CoTokens.Dialog.messageBottom))
            }
        })
    if (confirmNew) CoAlertDialog(onDismissRequest = { confirmNew = false }, title = "已核对上次充值？",
        message = "请确认上次订单已经完成或取消。付款结果尚未确定时再次充值，可能重复扣款。开始新的充值只清除本机保存的支付入口，不会取消学校订单。",
        buttons = listOf(CoDialogButton("取消", onClick = {}), CoDialogButton("已核对，继续", onClick = {
            scope.launch {
                graph.accounts.clearRechargeAttempt(sourceId, requireNotNull(options).accountKey)
                submitted = false
                paymentUrl = null
                message = "请选择充值金额和支付方式"
            }
        })))
}

@Composable
private fun PaymentCodeDialog(sourceId: String, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var payment by remember { mutableStateOf<CampusPaymentCode?>(null) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(sourceId, refresh) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
        payment = null
        bitmap = null
        error = null
        loading = true
        when (val result = graph.accounts.paymentCode(sourceId)) {
            is ProviderResult.Success -> {
                val image = withContext(Dispatchers.Default) {
                    val matrix = QRCodeWriter().encode(result.value.value, BarcodeFormat.QR_CODE, QR_PIXELS, QR_PIXELS)
                    val pixels = IntArray(QR_PIXELS * QR_PIXELS) { index ->
                        if (matrix[index % QR_PIXELS, index / QR_PIXELS]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                    }
                    Bitmap.createBitmap(pixels, QR_PIXELS, QR_PIXELS, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
                payment = result.value
                bitmap = image
            }
            is ProviderResult.Failure -> error = cardError(result.error)
        }
        loading = false
    }
    LaunchedEffect(payment) {
        val value = payment ?: return@LaunchedEffect
        delay((value.displayUntilMillis - System.currentTimeMillis()).coerceAtLeast(0))
        payment = null
        bitmap = null
        error = "付款码已收起，请重新获取"
    }
    CoAlertDialog(
        onDismissRequest = onDismiss,
        title = "校园卡付款码",
        placement = CoDialogPlacement.Center,
        buttons = listOf(
            CoDialogButton("关闭", onClick = {}),
            CoDialogButton("刷新付款码", enabled = !loading, dismissOnClick = false, onClick = { refresh++ }),
        ),
        content = {
            Column(Modifier.fillMaxWidth().padding(horizontal = CoTokens.Dialog.paddingH), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    bitmap?.let { Image(it, contentDescription = "校园卡付款二维码", modifier = Modifier.fillMaxSize()) }
                        ?: CadenceText(if (loading) "正在获取付款码…" else error.orEmpty(), maxLines = 4)
                }
                Spacer(Modifier.height(CoTokens.Dialog.messageBottom))
            }
        },
    )
}

private const val QR_PIXELS = 512
private fun cardError(error: ProviderError): String = when (error) {
    ProviderError.AuthExpired -> "校园卡认证失败，请重新登录学校账号"
    is ProviderError.Server -> "学校服务暂不可用（${error.code}）"
    is ProviderError.ParseFailed -> "校园卡响应无法读取，请稍后重试"
    else -> "校园卡读取失败，请重新获取"
}
