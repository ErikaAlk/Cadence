package click.erikaalk.cadence.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.connectedCardSourceId
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.ui.login.LoginActivity
import click.erikaalk.cadence.designsystem.component.*
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.data.SchoolAccounts.RechargeCheck
import click.erikaalk.cadence.data.SchoolAccounts.RechargeReview
import click.erikaalk.cadence.data.RechargeHistory
import click.erikaalk.cadence.provider.*
import click.erikaalk.cadence.ui.rememberTimeAgo
import click.erikaalk.cadence.ui.schoolServiceMessage
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

internal fun shouldOpenPaymentCode(sourceId: String?, enabled: Boolean, started: Boolean, handled: Boolean) =
    sourceId != null && enabled && started && !handled

internal fun CampusWalletSnapshot.isRecent(now: Long) = now - updatedAt in 0L until 60_000L

@Composable
fun CampusCardScreen(
    bottomExtra: Dp,
    onTransactions: (String) -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val sources by graph.uiSources.collectAsStateWithLifecycle()
    val cardSource = sources.firstOrNull { graph.registry[it.providerId]?.campusCard != null }
    val sourceId = connectedCardSourceId(cardSource)
    val loginExpired = cardSource?.authState == AuthState.AUTH_EXPIRED
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scroll = rememberScrollState()
    var snapshot by remember(sourceId) { mutableStateOf(sourceId?.let { graph.accounts.cachedWallets(it) }) }
    var walletError by remember(sourceId) { mutableStateOf<String?>(null) }
    var walletBusy by remember(sourceId) { mutableStateOf(false) }
    var autoCode by remember { mutableStateOf<Boolean?>(null) }
    var autoCodeHandled by rememberSaveable { mutableStateOf(false) }
    var showCode by remember(sourceId) { mutableStateOf(false) }
    var refresh by remember(sourceId) { mutableIntStateOf(0) }
    var rechargeSourceId by rememberSaveable { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        autoCodeHandled = true
        showCode = false
    }
    LaunchedEffect(sourceId, loginExpired) {
        if (loginExpired) rechargeSourceId = null
        if (sourceId == null) return@LaunchedEffect
        val enabled = graph.settings.current().campusCardAutoCode
        autoCode = enabled
        if (shouldOpenPaymentCode(sourceId, enabled, lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED), autoCodeHandled)) {
            showCode = true
        }
        autoCodeHandled = true
    }
    LaunchedEffect(sourceId, refresh) {
        val source = sourceId ?: return@LaunchedEffect
        if (refresh == 0 && snapshot?.isRecent(System.currentTimeMillis()) == true) return@LaunchedEffect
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
            if (cardSource == null) return@Column
            if (sourceId == null) {
                CardGroup {
                    row { p ->
                        CoListItem(
                            if (loginExpired) "重新登录学校账号" else "登录学校账号",
                            p,
                            trailing = CoTrailing.Arrow,
                            onClick = { context.startActivity(LoginActivity.intent(context, cardSource.providerId)) },
                        )
                    }
                }
            } else {
                CardGroup(footer = checkNotNull(graph.registry[sourceId]?.campusCard).transportNotice) {
                    row { p -> CoListItem("刷新余额", p, enabled = !walletBusy, onClick = { refresh++ },
                        summary = snapshot?.let { "${rememberTimeAgo(Instant.ofEpochMilli(it.updatedAt))}更新" },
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
                    row { p -> CoListItem("充值", p, trailing = CoTrailing.Arrow, onClick = { rechargeSourceId = sourceId }) }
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
    if (sourceId != null && rechargeSourceId == sourceId) key(sourceId) {
        RechargeDialog(sourceId, onTransactions = {
            rechargeSourceId = null
            onTransactions(sourceId)
        }) { rechargeSourceId = null }
    }
}

@Composable
private fun RechargeDialog(sourceId: String, onTransactions: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var options by remember { mutableStateOf<CampusRechargeOptions?>(null) }
    var channelId by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf<RechargeCheck?>(null) }
    var review by remember { mutableStateOf<RechargeReview?>(null) }
    var continueRequest by remember { mutableStateOf<RechargeCheck?>(null) }
    var confirmNew by remember { mutableStateOf(false) }
    var resumed by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var optionsBusy by remember { mutableStateOf(true) }
    var checkingReview by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("正在读取充值信息…") }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        checked = null
        review = null
        continueRequest = null
        confirmNew = false
        resumed++
    }
    LaunchedEffect(sourceId, reload) {
        optionsBusy = true
        message = when (val result = graph.accounts.rechargeOptions(sourceId)) {
            is ProviderResult.Success -> {
                options = result.value
                if (channelId == null) channelId = result.value.channels.firstOrNull()?.id
                val attempt = result.value.accountKey.takeIf { it.isNotBlank() }?.let { graph.accounts.rechargeAttempt(sourceId, it) }
                submitted = attempt != null
                if (attempt != null) "已有 ${java.math.BigDecimal.valueOf(attempt.amountMinor, 2).toPlainString()} 元充值请求，请核对支付和到账记录。"
                else if (result.value.available) "" else result.value.message
            }
            is ProviderResult.Failure -> if (result.error is ProviderError.ParseFailed) (result.error as ProviderError.ParseFailed).detail else cardError(result.error)
        }
        optionsBusy = false
    }
    val wallet = options?.wallets?.singleOrNull()
    val decimal = amount.toBigDecimalOrNull()
    val minor = decimal?.takeIf { it.signum() > 0 && it.stripTrailingZeros().scale() <= 2 && it <= Long.MAX_VALUE.toBigDecimal().movePointLeft(2) }?.movePointRight(2)?.longValueExact()
    val valid = options?.available == true && wallet != null && channelId != null && minor != null && minor <= wallet.limitMinor
    LaunchedEffect(resumed, submitted, busy, options?.accountKey) {
        val key = options?.accountKey?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (!submitted || busy || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val requested = continueRequest
        continueRequest = null
        checked = null
        review = null
        checkingReview = true
        message = "正在核对充值记录…"
        val attempt = graph.accounts.rechargeCheck(sourceId, key)
        if (attempt == null) {
            message = "充值请求已变化，请重新打开充值。"
            checkingReview = false
            return@LaunchedEffect
        }
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.now(zone)
        val from = Instant.ofEpochMilli(attempt.createdAt).atZone(zone).toLocalDate()
        if (from > today) {
            message = "请核对手机日期后重新查询充值记录。"
            checkingReview = false
            return@LaunchedEffect
        }
        val history = RechargeHistory(key, from, today, attempt)
        var resultCheck = attempt
        while (!history.complete) {
            val result = graph.accounts.transactions(sourceId, history.start, history.end, history.offset, 100)
            val updated = graph.accounts.recordRechargeReceipts(sourceId, history, result)
            if (updated == null || !updated.accepted) {
                message = when {
                    updated == null -> "充值请求已变化，请重新打开充值。"
                    result is ProviderResult.Failure -> "充值记录读取失败，请核对上次支付结果。"
                    else -> "账户或交易记录发生变化，请重新核对。"
                }
                checkingReview = false
                return@LaunchedEffect
            }
            resultCheck = updated.check
        }
        if (today != java.time.LocalDate.now(zone)) {
            message = "日期已变化，请重新核对充值记录。"
            checkingReview = false
            return@LaunchedEffect
        }
        val receipts = resultCheck.receipts
        if (receipts != null) {
            message = "正在核对 Minto 记账记录…"
            val status = graph.accounts.reviewRecharge(sourceId, key, resultCheck, history, graph.rechargeReviews)
            if (status == null) {
                message = "充值请求已变化，请重新打开充值。"
                checkingReview = false
                return@LaunchedEffect
            }
            checkingReview = false
            if (!status.cleared) {
                checked = status.check
                review = status
                val time = Instant.ofEpochMilli(receipts.earliestAt).atZone(zone)
                    .format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm:ss"))
                val money = java.math.BigDecimal.valueOf(attempt.amountMinor, 2).toPlainString()
                val progress = if (status.incomplete) {
                    "学校有多笔同额充值，部分历史流水暂时无法核对。"
                } else if (status.total > 1) {
                    "学校有 ${status.total} 笔 $money 元充值，Minto 已核对 ${status.confirmed} 笔。"
                } else {
                    "学校有一笔同额充值记录，$time 到账 $money 元。"
                }
                message = progress + when {
                    status.unavailable > 0 -> "暂时无法读取 Minto 回执。打开 Minto 后返回，系统会自动重试。"
                    status.incomplete -> "请查看交易记录，避免重复付款。"
                    else -> "请在 Minto 核对剩余记录并选择付款账户。"
                }
                return@LaunchedEffect
            }
            submitted = false
            confirmNew = false
            amount = ""
            message = "Minto 已核对全部 ${status.confirmed} 笔充值记录。"
        } else {
            checked = resultCheck
            message = "请核对上次支付和到账记录后继续充值。"
            if (requested != null && requested.sameRequest(resultCheck) &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                resultCheck.paymentUrl?.let { url ->
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                }
            }
        }
        checkingReview = false
    }
    val amountError = when {
        amount.isBlank() -> null
        minor == null -> "请输入大于零的金额，最多两位小数"
        wallet != null && minor > wallet.limitMinor -> "金额超过单笔充值限额"
        else -> null
    }
    val buttons = buildList {
        add(CoDialogButton("关闭", enabled = !busy, onClick = {}))
        if (checkingReview || (submitted && optionsBusy)) {
            // 查询期间保留关闭操作。
        } else if (!submitted || busy) {
            add(CoDialogButton("前往支付", role = CoDialogButtonRole.Recommended,
                enabled = valid && !optionsBusy && !busy, loading = busy, dismissOnClick = false, onClick = {
                focus.clearFocus()
                busy = true
                scope.launch {
                    val browser = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://example.org"))
                    if (browser.resolveActivity(context.packageManager) == null) {
                        message = "请安装浏览器后再充值"
                        busy = false
                        submitted = false
                        return@launch
                    }
                    val key = requireNotNull(options).accountKey
                    when (val result = graph.accounts.createRecharge(sourceId, key, requireNotNull(wallet).id, requireNotNull(channelId), requireNotNull(minor))) {
                        is ProviderResult.Success -> {
                            submitted = true
                            message = "请在支付页面完成付款。到账记录可同步到 Minto，再选择付款账户。"
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(result.value.url)))
                            } else message = "支付地址已返回，请回到前台核对学校交易记录后继续操作。"
                        }
                        is ProviderResult.Failure -> {
                            val pending = graph.accounts.rechargeAttempt(sourceId, key)
                            submitted = pending != null
                            message = if (pending != null) "请先核对学校交易记录，避免重复付款。"
                            else "充值请求未发送。" + ((result.error as? ProviderError.ParseFailed)?.detail ?: cardError(result.error))
                        }
                    }
                    busy = false
                }
            }))
            if (!optionsBusy && options?.available != true) {
                removeAt(lastIndex)
                add(CoDialogButton("重新读取", dismissOnClick = false, onClick = { reload++ }))
            }
        } else {
            val verified = checked
            if (verified == null) {
                add(CoDialogButton("重新核对", dismissOnClick = false, onClick = { resumed++ }))
            } else if (verified.paymentUrl != null) {
                add(CoDialogButton("继续支付", role = CoDialogButtonRole.Recommended, dismissOnClick = false, onClick = {
                    continueRequest = verified
                    checked = null
                    resumed++
                }))
            }
            if (verified?.receipts != null) {
                add(CoDialogButton("查看交易记录", onClick = onTransactions))
            }
            val mintoAction = when {
                (review?.unavailable ?: 0) > 0 -> "打开 Minto"
                verified?.receipts != null -> "选择付款账户"
                else -> "同步到 Minto"
            }
            add(CoDialogButton(mintoAction, dismissOnClick = false, onClick = {
                val intent = context.packageManager.getLaunchIntentForPackage("click.erikaalk.minto")
                if (intent == null) message = "请先安装 Minto 并设置校园卡自动记账"
                else context.startActivity(intent.putExtra("campus_recharge", true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }))
            add(CoDialogButton("开始新的充值", enabled = verified != null && !optionsBusy,
                dismissOnClick = false, onClick = { confirmNew = true }))
        }
    }
    CoAlertDialog(onDismissRequest = onDismiss, dismissEnabled = !busy, title = "校园卡充值", message = message.takeIf { it.isNotBlank() },
        buttons = buttons,
        content = {
            if (optionsBusy || checkingReview) {
                Box(Modifier.fillMaxWidth().padding(vertical = CoTokens.Dialog.messageBottom), contentAlignment = Alignment.Center) { CoLoading() }
            } else if (options?.available == true && (!submitted || busy)) {
                Column(Modifier.fillMaxWidth().heightIn(max = CoTokens.Choice.listMaxHeight).verticalScroll(rememberScrollState())) {
                    Column(Modifier.padding(horizontal = CoTokens.Choice.paddingH, vertical = CoTokens.Choice.paddingV)) {
                        CoTextField(amount, { amount = it }, label = "充值金额（元）", enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }), error = amountError)
                        wallet?.let { CadenceText("单笔限额 ${java.math.BigDecimal.valueOf(it.limitMinor, 2).toPlainString()} 元",
                            style = CadenceType.caption, color = cadenceColors.textSecondary,
                            modifier = Modifier.padding(top = CoTokens.Choice.summaryTop)) }
                    }
                    RechargeSectionTitle("支付方式")
                    Column(Modifier.semantics { selectableGroup() }) {
                        options?.channels?.forEach { value -> CoChoiceItem(value.name, channelId == value.id,
                            enabled = !busy, onClick = { focus.clearFocus(); channelId = value.id }) }
                    }
                    Spacer(Modifier.height(CoTokens.Dialog.messageBottom))
                }
            }
        })
    if (confirmNew) CoAlertDialog(onDismissRequest = { confirmNew = false }, title = "已核对上次充值？",
        message = "请确认上次订单已经完成或取消。付款结果尚未确定时再次充值，可能重复扣款。开始新的充值只清除本机保存的支付入口，不会取消学校订单。",
        buttons = listOf(CoDialogButton("取消", onClick = {}), CoDialogButton("已核对，继续", onClick = {
            scope.launch {
                val previous = checked ?: return@launch
                if (!graph.accounts.clearReviewedRecharge(sourceId, requireNotNull(options).accountKey, previous)) {
                    checked = null
                    message = "充值请求已变化，请重新打开充值。"
                    return@launch
                }
                submitted = false
                checked = null
                amount = ""
                message = ""
            }
        })))
}

@Composable
private fun RechargeSectionTitle(text: String) {
    CadenceText(text, style = CadenceType.caption, color = cadenceColors.textSecondary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = CoTokens.Choice.paddingH, vertical = CoTokens.Choice.paddingV).semantics { heading() })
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
internal fun cardError(error: ProviderError): String = when (error) {
    ProviderError.AuthExpired -> "校园卡认证失败，请重新登录学校账号"
    is ProviderError.Server -> error.schoolServiceMessage()
    is ProviderError.Network -> if (error.timedOut) "校园卡请求超时，请稍后重试" else "无法连接学校，请检查网络"
    is ProviderError.ParseFailed -> "校园卡响应无法读取，请稍后重试"
    is ProviderError.Unknown -> "校园卡读取失败，请重新获取"
}
