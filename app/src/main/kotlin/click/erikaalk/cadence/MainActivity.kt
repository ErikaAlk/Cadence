package click.erikaalk.cadence

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import click.erikaalk.cadence.designsystem.Backdrop
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.blurBackdrop
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.provideBackdrop
import click.erikaalk.cadence.sync.ForegroundSync
import click.erikaalk.cadence.designsystem.rememberBackdrop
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

private enum class Tab(val label: String, val glyph: String) {
    TIMETABLE("课表", "▦"),
    SETTINGS("设置", "⚙"),
}

private val BAR_HEIGHT = 56.dp
private val BAR_SIDE_MARGIN = 24.dp
private val BAR_BOTTOM_MARGIN = 8.dp

@Composable
private fun CadenceRoot() {
    var tab by remember { mutableStateOf(Tab.TIMETABLE) }
    val colors = cadenceColors
    val backdrop = rememberBackdrop()

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 内容一路铺到屏幕底，悬浮条压在上面；页面自己留出这么多底部内边距，
    // 最后一行才不会被挡住。
    val contentBottomInset = navInset + BAR_BOTTOM_MARGIN + BAR_HEIGHT + CadenceSpacing.s

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Box(Modifier.fillMaxSize().provideBackdrop(backdrop)) {
            when (tab) {
                Tab.TIMETABLE -> TimetableScreen(topInset = topInset, bottomInset = contentBottomInset)
                Tab.SETTINGS -> SettingsScreen(topInset = topInset, bottomInset = contentBottomInset)
            }
        }

        FloatingTabBar(
            selected = tab,
            onSelect = { tab = it },
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = BAR_SIDE_MARGIN,
                    end = BAR_SIDE_MARGIN,
                    bottom = navInset + BAR_BOTTOM_MARGIN,
                ),
        )
    }
}

/**
 * 悬浮底栏：胶囊形，底下是真高斯模糊的页面内容。
 *
 * 圆角这里刻意不走"容器 10dp"那条——悬浮条就该是胶囊，
 * 这是设计规范里记着的唯一一处例外。
 */
@Composable
private fun FloatingTabBar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val colors = cadenceColors
    val shape = RoundedCornerShape(BAR_HEIGHT / 2)

    // 模糊之上还要压一层半透明底色：纯模糊在纯黑背景上等于没有，
    // 而且文字压在花花绿绿的课程块上会看不清。
    val scrim = if (Backdrop.isBlurSupported) {
        colors.surface.copy(alpha = if (colors.isDark) 0.62f else 0.72f)
    } else {
        colors.surface.copy(alpha = if (colors.isDark) 0.94f else 0.96f)
    }

    Row(
        modifier
            .fillMaxWidth()
            .height(BAR_HEIGHT)
            .clip(shape)
            .blurBackdrop(backdrop)
            .background(scrim)
            .border(0.5.dp, colors.separator, shape),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        Tab.entries.forEach { entry ->
            TabItem(
                tab = entry,
                selected = entry == selected,
                onClick = { onSelect(entry) },
                modifier = Modifier.weight(1f).fillMaxSize(),
            )
        }
    }
}

@Composable
private fun TabItem(
    tab: Tab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = cadenceColors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.labelSecondary,
        label = "tabTint",
    )
    Column(
        modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(tab.glyph, style = CadenceType.body, color = tint)
        Text(tab.label, style = CadenceType.footnote, color = tint)
    }
}
