package click.erikaalk.cadence.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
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
