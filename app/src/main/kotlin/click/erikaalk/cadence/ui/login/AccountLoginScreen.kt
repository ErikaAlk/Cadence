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
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlinx.coroutines.launch

@Composable
fun AccountLoginScreen(sourceId: String, onBack: () -> Unit, onConnected: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    fun canLogin() = !busy && username.isNotBlank() && password.isNotEmpty()
    fun login() {
        if (!canLogin()) return
        val account = username.trim()
        val secret = password
        busy = true
        error = null
        focus.clearFocus()
        scope.launch {
            when (val result = graph.accounts.login(sourceId, account, secret)) {
                is ProviderResult.Success -> { password = ""; onConnected() }
                is ProviderResult.Failure -> error = when (val reason = result.error) {
                    ProviderError.AuthExpired -> "学校未通过登录验证，请核对账号和密码"
                    is ProviderError.Network -> "无法连接学校，请检查网络后重试"
                    is ProviderError.Server -> "学校服务暂时无法使用（${reason.code}），请稍后重试"
                    is ProviderError.ParseFailed -> reason.detail
                    is ProviderError.Unknown -> "未能完成登录，请稍后重试"
                }
            }
            busy = false
        }
    }

    CadencePage(title = "学校账号登录", onBack = onBack, scrolledPx = { scroll.value.toFloat() }, snap = scroll) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            CoCard {
                Column(Modifier.padding(CoTokens.List.paddingH)) {
                    CoTextField(username, { username = it; error = null }, label = "学校账号", enabled = !busy,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
                    CoTextField(password, { password = it; error = null }, label = "学校密码", enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { login() }),
                        visualTransformation = PasswordVisualTransformation(), error = error)
                }
            }
            CardGroup(footer = "账号密码通过 HTTPS 发给学校，在本机使用 Android Keystore 加密保存。开启云端备份后，账号密码和登录会话会随备份一起使用恢复密钥加密。同步时自动重新登录，退出登录会删除本机凭据。") {
                row { p ->
                    CoListItem(if (busy) "正在登录…" else "登录", p, enabled = canLogin(), onClick = ::login)
                }
            }
        }
    }
}
