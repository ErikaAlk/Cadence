package click.erikaalk.cadence

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceNavBar
import click.erikaalk.cadence.designsystem.component.FloatingTabBar
import click.erikaalk.cadence.designsystem.component.TabItem
import click.erikaalk.cadence.designsystem.rememberBackdrop
import click.erikaalk.cadence.designsystem.provideBackdrop
import click.erikaalk.cadence.sync.ForegroundSync
import click.erikaalk.cadence.ui.settings.CurrentWeekDialog
import click.erikaalk.cadence.ui.settings.SemesterDialog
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

private val TABS = listOf(
    TabItem("课表", DesignR.drawable.ic_cadence_timetable),
    TabItem("设置", DesignR.drawable.ic_cadence_settings),
)

private const val TAB_TIMETABLE = 0

/**
 * 提到根上的短决定弹窗。
 *
 * 提上来是因为**两件事都必须发生在根这一层**：Scrim 要盖住悬浮导航（全局 2.5 的层叠顺序，
 * 导航不能浮在 Scrim 之上），后方整页虚化要采到**整屏**——包括导航条本身，
 * 虚化里才看得见被推远的它，而不是让它凭空消失。
 *
 * 「本周是第几周」两个页面都能开（课表页的提示条、设置页的行），所以它本来也是共用状态。
 */
private enum class RootDialog { CurrentWeek, Semester }

/**
 * 根布局。
 *
 * **顶部页面导航长在各自的页面里**，不在这一层：两个页面的标题和操作都由页面自己的状态
 * 决定（课表是第几周、回不回得到本周、连没连情侣课表），提到根上就得为每一样再拉一条回调，
 * 而这里只有两个平级 Tab、没有导航栈，那条回调链换不来任何东西。
 *
 * 根这一层只管三件跨页面的事：一个共用的材质采样源、量出来的导航条高度、
 * 以及浮在导航之上的 Toast 宿主。
 */
@Composable
private fun CadenceRoot() {
    var tab by remember { mutableStateOf(TAB_TIMETABLE) }
    val colors = cadenceColors
    val density = LocalDensity.current
    var rootDialog by remember { mutableStateOf<RootDialog?>(null) }
    // 两个采样源，职责不同：
    // - content：只包页面内容，给顶栏和悬浮导航用。悬浮层必须在采样范围之外，否则会采到自己，
    //   所以它挂在页面内容上，由页面自己 provideBackdrop，不在这里包。
    // - screen：把页面和两条悬浮层一起包进去，给弹窗用。这样弹窗后方的虚化里
    //   还看得见被推远的导航条。
    val backdrop = rememberBackdrop()
    val screenBackdrop = rememberBackdrop()
    val snackbar = remember { SnackbarHostState() }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // 导航条高度**量出来**，不拿常量算：系统字号放大时它会长高，
    // 照常量留白会让最后一节课被挡住。
    var navBarHeight by remember { mutableStateOf(CadenceNavBar.height) }
    val contentBottomInset = CadenceNavBar.contentBottomInset(navBarHeight, navInset)
    val toastBottomInset = CadenceNavBar.toastBottomInset(navBarHeight, navInset)

    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        Box(Modifier.fillMaxSize().provideBackdrop(screenBackdrop)) {
            if (tab == TAB_TIMETABLE) {
                TimetableScreen(
                    backdrop = backdrop,
                    topInset = topInset,
                    bottomInset = contentBottomInset,
                    onOpenSettings = { tab = 1 },
                    onCheckCurrentWeek = { rootDialog = RootDialog.CurrentWeek },
                )
            } else {
                SettingsScreen(
                    backdrop = backdrop,
                    topInset = topInset,
                    bottomInset = contentBottomInset,
                    snackbar = snackbar,
                    onOpenCurrentWeek = { rootDialog = RootDialog.CurrentWeek },
                    onOpenSemester = { rootDialog = RootDialog.Semester },
                )
            }

            FloatingTabBar(
                tabs = TABS,
                selectedIndex = tab,
                onSelect = { tab = it },
                backdrop = backdrop,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = CadenceNavBar.sideMargin)
                    .padding(bottom = navInset + CadenceNavBar.bottomMargin)
                    .onSizeChanged { navBarHeight = with(density) { it.height.toDp() } },
            )
        }

        // 弹窗画在悬浮导航**之后**：Scrim 要盖住导航，导航不能浮在它之上。
        // 两个都常驻在树上（靠 visible 控制），关闭动画才有东西可以退场。
        CurrentWeekDialog(
            visible = rootDialog == RootDialog.CurrentWeek,
            backdrop = screenBackdrop,
            onDismiss = { rootDialog = null },
        )
        SemesterDialog(
            visible = rootDialog == RootDialog.Semester,
            backdrop = screenBackdrop,
            onDismiss = { rootDialog = null },
        )

        // Toast 在最上面（全局 2.5 的层叠顺序），所以宿主放在最后，
        // 不放在页面里——放页面里会被导航盖住，也会跟着内容滚出屏幕。
        SnackbarHost(
            snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = CadenceSpacing.Padding.pageX)
                .padding(bottom = toastBottomInset),
        )
    }
}
