package click.erikaalk.cadence.ui.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.share.AccessClient
import click.erikaalk.cadence.share.AccessClients
import click.erikaalk.cadence.share.AccessScope
import click.erikaalk.cadence.share.AppAccess
import click.erikaalk.cadence.ui.SubPageLayer
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 列表行首的应用图标（全局 DESIGN.md 第 13 章的四档之一）。 */
private val LIST_ICON = 36.dp

private class Listing(val clients: AccessClients, val icons: Map<String, ImageBitmap>)

/**
 * 应用授权：一张卡列出全部应用，行尾是总开关；点进去逐项改（[AppAccessDetail]）。
 * 应用靠图标和名字辨认，包名放在详情页的页头里。
 */
@Composable
internal fun AppAccessScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val access = AppAccess.get(context)
    val scroll = rememberScrollState()
    var listing by remember { mutableStateOf<Listing?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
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
        listing = withContext(Dispatchers.IO) {
            val clients = access.clients()
            Listing(clients, clients.items.associate { it.packageName to access.icon(it.packageName) })
        }
    }

    fun change(app: AccessClient, scopes: Set<AccessScope>, allow: Boolean) {
        // 立刻返回上一页时也要存完
        graph.scope.launch(Dispatchers.IO) {
            access.set(app, scopes, allow)
            withContext(Dispatchers.Main) { revision++ }
        }
    }

    val current = listing
    val detail = current?.clients?.items?.find { it.packageName == opened }
    BackHandler(enabled = detail != null) { opened = null }

    Box(if (detail != null) Modifier.clearAndSetSemantics { } else Modifier) {
        CadencePage("应用授权", scrolledPx = { scroll.value.toFloat() }, snap = scroll, onBack = onBack) { padding ->
            val (items, complete) = current?.clients ?: return@CadencePage
            if (items.isEmpty()) {
                CoEmptyState(
                    title = if (complete) "暂无可授权的应用" else "开启“读取应用列表”权限",
                    modifier = Modifier.fillMaxSize().padding(padding),
                    subtitle = "Cadence 需要使用此权限以找到可授权的应用".takeIf { !complete },
                    actionText = "前往设置".takeIf { !complete },
                    onAction = { context.openAppSettings(context.packageName) },
                )
            } else Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
                CardGroup {
                    items.forEach { app ->
                        row { position ->
                            AppRow(app, current.icons.getValue(app.packageName), position, onOpen = { opened = app.packageName }, onToggle = { allow ->
                                change(app, app.scopes, allow)
                                // 还缺系统权限的那几项光在这里打开不会生效，进去逐项前往系统设置
                                if (allow && app.scopes.any(app::needsSystemGrant)) opened = app.packageName
                            })
                        }
                    }
                }
                if (!complete) CardGroup {
                    row { position ->
                        CoListItem("读取应用列表", position, summary = "可能有应用没有列出",
                            trailing = CoTrailing.Status("未允许"), onClick = { context.openAppSettings(context.packageName) })
                    }
                }
            }
        }
    }
    SubPageLayer(detail) { app ->
        AppAccessDetail(
            app,
            icon = { current?.icons?.get(app.packageName)?.let { Image(it, contentDescription = null, Modifier.fillMaxSize()) } },
            onBack = { opened = null },
            onChange = { permission, allow -> change(app, setOf(permission), allow) },
        )
    }
}

/**
 * 一个应用一行：拨开关全部允许或全部撤销，点其余位置进去逐项改，中间一条竖线把两个动作分开。
 * 第二行写已经允许的权限；一项都没允许时写打开后会允许哪些。
 */
@Composable
private fun AppRow(app: AccessClient, icon: ImageBitmap, position: CoCardPosition, onToggle: (Boolean) -> Unit, onOpen: () -> Unit) {
    val shown = app.granted.ifEmpty { app.scopes }
    CoListItem(
        app.name, position,
        summary = AccessScope.entries.filter { it in shown }.joinToString("、") { it.title },
        leading = { Image(icon, contentDescription = null, Modifier.size(LIST_ICON)) },
        trailing = CoTrailing.Custom {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(CoTokens.List.divider, CoTokens.List.arrowHeight).background(cadenceColors.divider))
                CoSwitch(
                    app.granted.isNotEmpty(), onToggle,
                    Modifier.padding(start = CoTokens.List.switchGap).semantics { contentDescription = "允许${app.name}的全部权限" },
                )
            }
        },
        onClick = onOpen,
    )
}

/**
 * 一个应用的权限，逐项开关，立即生效：每一行已经写明给出去的是什么，随时能拨回来。
 * 旧版客户端缺系统权限时 Cadence 放行了也没用，那一行改成去系统设置。
 */
@Composable
private fun AppAccessDetail(
    app: AccessClient, icon: @Composable () -> Unit, onBack: () -> Unit, onChange: (AccessScope, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    CadencePage("应用授权", scrolledPx = { scroll.value.toFloat() }, onBack = onBack, largeTitle = false) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
            CoAppInfoHeader(app.name, app.packageName, icon = icon)
            CardGroup(footer = listOfNotNull(
                "学校登录凭据和付款码不会提供给该应用。".takeIf { AccessScope.CAMPUS in app.scopes },
                "关闭权限后，该应用已经读取或写入的内容会保留。",
            ).joinToString("")) {
                AccessScope.entries.filter { it in app.scopes }.forEach { permission ->
                    row { position ->
                        if (app.needsSystemGrant(permission)) CoListItem(
                            permission.title, position, summary = "需要先在系统设置中允许",
                            trailing = CoTrailing.Status("前往设置"),
                            onClick = {
                                onChange(permission, true)
                                context.openAppSettings(app.packageName)
                            },
                        ) else CoListItem(
                            permission.title, position, summary = permission.detail,
                            trailing = CoTrailing.Switch(permission in app.granted) { onChange(permission, it) },
                        )
                    }
                }
            }
        }
    }
}

private fun Context.openAppSettings(pkg: String) =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
