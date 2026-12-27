package click.erikaalk.cadence.ui.login

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import click.erikaalk.cadence.data.SchoolAccounts
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlinx.coroutines.launch

/** 输入仅保存在登录页内存中，旋转时沿用同一次认证请求。 */
internal class AccountLoginViewModel : ViewModel() {
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    val canLogin get() = !busy && !connected && username.isNotBlank() && password.isNotEmpty()

    fun login(accounts: SchoolAccounts, sourceId: String) {
        if (!canLogin) return
        val account = username.trim()
        val secret = password
        busy = true
        error = null
        viewModelScope.launch {
            when (val result = accounts.login(sourceId, account, secret)) {
                is ProviderResult.Success -> {
                    password = ""
                    connected = true
                }
                is ProviderResult.Failure -> error = when (val reason = result.error) {
                    ProviderError.AuthExpired -> "学校未通过登录验证，请核对账号和密码"
                    is ProviderError.Network -> if (reason.timedOut) "学校登录请求超时，请稍后重试"
                        else "无法连接学校，请检查网络后重试"
                    is ProviderError.Server -> "学校服务暂时无法使用（${reason.code}），请稍后重试"
                    is ProviderError.ParseFailed -> reason.detail
                    is ProviderError.Unknown -> "未能完成登录，请稍后重试"
                }
            }
            busy = false
        }
    }
}

@Composable
fun AccountLoginScreen(sourceId: String, onBack: () -> Unit, onConnected: () -> Unit) {
    val graph = LocalContext.current.graph
    val form = viewModel<AccountLoginViewModel>(key = sourceId)
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    if (form.connected) LaunchedEffect(form) { onConnected() }
    fun login() {
        if (!form.canLogin) return
        focus.clearFocus()
        form.login(graph.accounts, sourceId)
    }

    CadencePage(title = "学校账号登录", onBack = onBack, scrolledPx = { scroll.value.toFloat() }, snap = scroll) { padding ->
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(padding)) {
            CoCard {
                Column(Modifier.padding(CoTokens.List.paddingH)) {
                    CoTextField(form.username, { form.username = it; form.error = null }, label = "学校账号", enabled = !form.busy,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
                    CoTextField(form.password, { form.password = it; form.error = null }, label = "学校密码", enabled = !form.busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { login() }),
                        visualTransformation = PasswordVisualTransformation(), error = form.error)
                }
            }
            CardGroup(footer = "账号密码通过 HTTPS 发给学校，在本机使用 Android Keystore 加密保存。开启云端备份后，账号密码和登录会话会随备份一起使用恢复密钥加密。同步时自动重新登录，退出登录会删除本机凭据。") {
                row { p ->
                    CoListItem(if (form.busy) "正在登录…" else "登录", p, enabled = form.canLogin, onClick = ::login)
                }
            }
        }
    }
}
