package click.erikaalk.cadence.share

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppAccessActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = callingPackage
        val permission = AccessScope.entries.singleOrNull { it.permission == intent.getStringExtra("permission") }
        if (pkg == null || permission == null) {
            finish()
            return
        }
        val access = AppAccess.get(this)
        enableEdgeToEdge()
        setContent {
            var client by remember { mutableStateOf<AccessClient?>(null) }
            var saving by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                val app = withContext(Dispatchers.IO) { access.find(pkg) }
                when {
                    app == null || !app.connected || permission !in app.scopes -> finish()
                    permission in app.granted -> { setResult(RESULT_OK); finish() }
                    else -> client = app
                }
            }
            client?.let { app ->
                CadenceTheme {
                    AccessDialog(app, permission, true, saving, onCancel = { finish() }) {
                        saving = true
                        scope.launch {
                            if (withContext(Dispatchers.IO) { access.set(app, permission, true) }) setResult(RESULT_OK)
                            finish()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccessDialog(
    app: AccessClient, scope: AccessScope, allow: Boolean, saving: Boolean,
    onCancel: () -> Unit, onConfirm: () -> Unit,
) {
    val openSettings = allow && app.needsSystemGrant(scope)
    val effect = when {
        openSettings -> "该应用${scope.detail}请在系统设置中打开它的“${scope.title}”权限。"
        allow -> "授权后，应用${scope.detail}可在 Cadence 的“设置 → 应用授权”中撤销。"
        else -> "撤销后，该应用将无法继续${scope.title}。已保存的数据会保留。"
    }
    CoAlertDialog(
        onDismissRequest = onCancel, dismissEnabled = !saving,
        title = if (allow) "允许${app.name}${scope.title}？" else "撤销${app.name}的授权？",
        message = "${app.packageName}\n$effect",
        buttons = listOf(
            CoDialogButton("取消", enabled = !saving, onClick = {}),
            CoDialogButton(if (openSettings) "前往设置" else if (allow) "允许" else "撤销授权",
                if (allow) CoDialogButtonRole.Recommended else CoDialogButtonRole.Danger,
                enabled = !saving, dismissOnClick = false, onClick = onConfirm),
        ),
    )
}
