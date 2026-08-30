package click.erikaalk.cadence

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.designsystem.Backdrop
import click.erikaalk.cadence.designsystem.CadenceElevation
import click.erikaalk.cadence.designsystem.CadenceMaterial
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.blurBackdrop
import click.erikaalk.cadence.designsystem.cadenceColorTween
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceShadow
import click.erikaalk.cadence.designsystem.provideBackdrop
import click.erikaalk.cadence.designsystem.rememberBackdrop
import click.erikaalk.cadence.sync.ForegroundSync
import click.erikaalk.cadence.ui.settings.SettingsScreen
import click.erikaalk.cadence.ui.timetable.TimetableScreen

/**
 * 单 Activity。底栏只有课表和设置两个页面，不加第三个。
 */
class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        setContent {
            CadenceTheme {
                CadenceRoot()
            }
        }
    }

    /** 打开就同步：教务会话只有几十分钟，只有此刻它才可能还活着。 */
    override fun onStart() {
        super.onStart()
        ForegroundSync.trigger(this)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    TIMETABLE("课表", DesignR.drawable.ic_cadence_timetable),
    SETTINGS("设置", DesignR.drawable.ic_cadence_settings),
}

// 全局 4.6 给的是定值，不是建议值
private val BAR_HEIGHT = 64.dp
private val BAR_INNER_PADDING = 8.dp
private val BAR_ITEM_MIN_WIDTH = 88.dp
private val BAR_ITEM_PADDING_X = 16.dp
private val BAR_SIDE_MARGIN = 16.dp
private val BAR_BOTTOM_MARGIN = 8.dp
private val BAR_ICON_SIZE = 24.dp

@Composable
private fun CadenceRoot() {
    var tab by remember { mutableStateOf(Tab.TIMETABLE) }
    val colors = cadenceColors
    val backdrop = rememberBackdrop()

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 内容一路铺到屏幕底，悬浮条压在上面；页面自己留出这么多底部内边距，
    // 最后一行才不会被挡住。公式来自全局 4.6：条高 + 8 + Safe Area + 16。
    val contentBottomInset = BAR_HEIGHT + BAR_BOTTOM_MARGIN + navInset + CadenceSpacing.space4

    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        Box(Modifier.fillMaxSize().provideBackdrop(backdrop)) {
            when (tab) {
                Tab.TIMETABLE -> TimetableScreen(
                    topInset = topInset,
                    bottomInset = contentBottomInset,
                    onOpenSettings = { tab = Tab.SETTINGS },
                )

                Tab.SETTINGS -> SettingsScreen(topInset = topInset, bottomInset = contentBottomInset)
            }
        }

        FloatingTabBar(
            selected = tab,
            onSelect = { tab = it },
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = BAR_SIDE_MARGIN, vertical = 0.dp)
                .padding(bottom = navInset + BAR_BOTTOM_MARGIN),
        )
    }
}

/**
 * 悬浮导航条。
 *
 * 宽度由两个导航项决定，不是通栏加圆角——那样不算悬浮。
 * 圆角走胶囊语义（[CadenceRadius.full]），这是"容器 10dp"之外唯一的例外。
 * 底下是真高斯模糊，不支持时按 [CadenceMaterial.floatingScrim] 退回实色。
 * 整条只有这一层材质，内部不再套第二层胶囊。
 *
 * 阴影走 `elevation.2`，**不再另加描边**：Border 与 Shadow 不同时出现。
 */
@Composable
private fun FloatingTabBar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val colors = cadenceColors
    Row(
        modifier
            .height(BAR_HEIGHT)
            .cadenceShadow(CadenceElevation.level2, CadenceRadius.full, colors.isDark)
            .clip(CadenceRadius.full)
            .blurBackdrop(backdrop)
            .background(CadenceMaterial.floatingScrim(colors))
            .padding(BAR_INNER_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Tab.entries.forEach { entry ->
            TabItem(
                tab = entry,
                selected = entry == selected,
                onClick = { onSelect(entry) },
            )
        }
    }
}

@Composable
private fun TabItem(
    tab: Tab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = cadenceColors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.accent.text else colors.text.secondary,
        animationSpec = cadenceColorTween(CadenceMotion.IMMEDIATE),
        label = "tabTint",
    )
    Column(
        Modifier
            .widthIn(min = BAR_ITEM_MIN_WIDTH)
            .fillMaxHeight()
            .clip(CadenceRadius.full)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = BAR_ITEM_PADDING_X)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(tab.icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(BAR_ICON_SIZE),
        )
        Text(
            tab.label,
            style = CadenceType.caption,
            color = tint,
            modifier = Modifier.padding(top = CadenceSpacing.Gap.related),
        )
    }
}
