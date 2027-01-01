package click.erikaalk.cadence.share

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.coloroskit.components.CoAlertDialog
import click.erikaalk.coloroskit.components.CoDialogButton
import click.erikaalk.coloroskit.components.CoDialogButtonRole
import click.erikaalk.coloroskit.tokens.CoTokens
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
            var request by remember { mutableStateOf<Pair<AccessClient, ImageBitmap>?>(null) }
            var saving by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                val app = withContext(Dispatchers.IO) { access.find(pkg) }
                when {
                    app == null || !app.connected || permission !in app.scopes -> finish()
                    permission in app.granted -> { setResult(RESULT_OK); finish() }
                    else -> request = app to withContext(Dispatchers.IO) { access.icon(pkg) }
                }
            }
            request?.let { (app, icon) ->
                CadenceTheme {
                    AccessDialog(app, icon, permission, saving, onCancel = { finish() }) {
                        saving = true
                        scope.launch {
                            if (withContext(Dispatchers.IO) { access.set(app, setOf(permission), true) }) setResult(RESULT_OK)
                            finish()
                        }
                    }
                }
            }
        }
    }
}

/** 别的应用主动申请一项权限时弹出。应用名可以随便起，所以把图标和包名一起给出来供核对。 */
@Composable
private fun AccessDialog(
    app: AccessClient, icon: ImageBitmap, scope: AccessScope, saving: Boolean,
    onCancel: () -> Unit, onConfirm: () -> Unit,
) {
    CoAlertDialog(
        onDismissRequest = onCancel, dismissEnabled = !saving,
        title = "允许“${app.name}”${scope.title}吗？",
        message = "${scope.detail}。可以随时在“设置 - 应用授权”中撤销。",
        buttons = listOf(
            CoDialogButton("取消", enabled = !saving, onClick = {}),
            CoDialogButton("允许", CoDialogButtonRole.Recommended, enabled = !saving, dismissOnClick = false, onClick = onConfirm),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = CoTokens.Dialog.paddingH).padding(bottom = CoTokens.Dialog.messageBottom),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(icon, contentDescription = null, Modifier.size(24.dp))
            CadenceText(app.packageName, Modifier.weight(1f, fill = false), CadenceType.caption, cadenceColors.textSecondary)
        }
    }
}
