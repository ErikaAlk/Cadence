package click.erikaalk.cadence.ui.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.share.AccessClient
import click.erikaalk.cadence.share.AccessClients
import click.erikaalk.cadence.share.AccessScope
import click.erikaalk.cadence.share.AppAccess
import click.erikaalk.cadence.share.AccessDialog
import click.erikaalk.coloroskit.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppAccessScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val access = AppAccess.get(context)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var clients by remember { mutableStateOf<AccessClients?>(null) }
    var pending by remember { mutableStateOf<Pair<AccessClient, AccessScope>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val requestList = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    LaunchedEffect(Unit) {
        if (!asked && !access.canListApps()) {
            asked = true
            requestList.launch(AppAccess.LIST_APPS)
        }
    }
    LifecycleResumeEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { revision++ }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        revision++
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(revision) {
        val current = withContext(Dispatchers.IO) { access.clients() }
        clients = current
        if (pending?.first !in current.items) pending = null
    }
    CadencePage("应用授权", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
        val (items, complete) = clients ?: return@CadencePage
        if (items.isEmpty()) {
            CoEmptyState(
                title = "暂无可授权的应用",
                modifier = Modifier.fillMaxSize().padding(padding),
                subtitle = "请允许 Cadence 读取应用列表".takeIf { !complete },
                actionText = "前往设置".takeIf { !complete },
                onAction = { context.openAppSettings(context.packageName) },
            )
        } else Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            items.forEach { app ->
                key(app.identity) {
                    CardGroup(title = app.name, footer = app.packageName) {
                        app.scopes.forEach { permission ->
                            row { position ->
                                CoListItem(permission.title, position, enabled = !saving,
                                    trailing = CoTrailing.Switch(permission in app.granted) { pending = app to permission })
                            }
                        }
                    }
                }
            }
            if (!complete) CardGroup {
                row { position ->
                    CoListItem("读取应用列表", position, summary = "未允许，可能有应用没有列出",
                        trailing = CoTrailing.Arrow, onClick = { context.openAppSettings(context.packageName) })
                }
            }
        }
    }
    pending?.let { (app, permission) ->
        val allow = permission !in app.granted
        AccessDialog(app, permission, allow, saving, onCancel = { pending = null }) {
            saving = true
            scope.launch {
                withContext(Dispatchers.IO) { access.set(app, permission, allow) }
                if (allow && app.needsSystemGrant(permission)) context.openAppSettings(app.packageName)
                pending = null
                saving = false
                revision++
            }
        }
    }
}

private fun Context.openAppSettings(pkg: String) =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
