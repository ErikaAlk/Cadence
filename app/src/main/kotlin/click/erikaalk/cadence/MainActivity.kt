package click.erikaalk.cadence

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.ui.login.LoginActivity
import click.erikaalk.cadence.ui.settings.CampusCardScreen
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceIcon
import click.erikaalk.cadence.sync.ForegroundSync
import click.erikaalk.cadence.ui.LocalSnackBar
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.cadence.ui.rememberToday
import click.erikaalk.cadence.ui.SnackBar
import click.erikaalk.cadence.ui.SubPage
import click.erikaalk.cadence.ui.SubPageLayer
import click.erikaalk.cadence.ui.manual.ManualCourseEditor
import click.erikaalk.cadence.ui.plan.PlanScreen
import click.erikaalk.cadence.ui.settings.CoupleScreen
import click.erikaalk.cadence.ui.settings.CurrentWeekDialog
import click.erikaalk.cadence.ui.settings.HiddenCoursesScreen
import click.erikaalk.cadence.ui.settings.RemindersScreen
import click.erikaalk.cadence.ui.settings.SemesterSheet
import click.erikaalk.cadence.ui.settings.SettingsScreen
import click.erikaalk.cadence.ui.settings.SourceScreen
import click.erikaalk.cadence.ui.timetable.TimetableScreen
import click.erikaalk.coloroskit.components.CoFloatingNavigationBar
import click.erikaalk.coloroskit.components.CoNavItem
import click.erikaalk.coloroskit.components.CoSnackBarHost
import click.erikaalk.coloroskit.components.CoSnackBarState
import click.erikaalk.coloroskit.tokens.CoTokens

internal fun connectedCardSourceId(source: ScheduleSource?) =
    source?.takeIf { it.authState == AuthState.CONNECTED }?.id

internal class NavigationViewModel : ViewModel() {
    val page = mutableStateOf<SubPage?>(null)
    private val syncing = mutableMapOf<String, SubPage.Source>()

    fun open(next: SubPage) {
        page.value = if (next is SubPage.Source) syncing[next.sourceId] ?: next else next
    }

    suspend fun sync(source: SubPage.Source, request: suspend (String) -> click.erikaalk.cadence.data.SyncOutcome) {
        if (source.sourceId in syncing) return
        syncing[source.sourceId] = source
        try {
            source.sync(request)
        } finally {
            syncing.remove(source.sourceId)
        }
    }

    private var started = false

    fun enterForeground(): Boolean {
        if (started) return false
        started = true
        return true
    }

    fun leaveForeground(changingConfigurations: Boolean) {
        if (!changingConfigurations) started = false
    }
}

/** 主界面使用课表、校园卡和设置三个底栏页面。 */
class MainActivity : ComponentActivity() {
    private val navigation by viewModels<NavigationViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CadenceTheme {
                CadenceRoot()
            }
        }
    }

    /** 打开就同步：教务会话只有几十分钟，只有此刻它才可能还活着。 */
    override fun onStart() {
        super.onStart()
        if (navigation.enterForeground()) ForegroundSync.trigger(this)
    }

    override fun onStop() {
        navigation.leaveForeground(isChangingConfigurations)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        val appGraph = graph
        appGraph.scope.launch { appGraph.reminders.refreshAccess() }
    }

}

private enum class Tab(val label: String, val icon: Int, val iconSelected: Int) {
    Timetable("课表", DesignR.drawable.ic_cadence_timetable, DesignR.drawable.ic_cadence_timetable_filled),
    CampusCard("校园卡", DesignR.drawable.ic_cadence_card, DesignR.drawable.ic_cadence_card_filled),
    Settings("设置", DesignR.drawable.ic_cadence_settings, DesignR.drawable.ic_cadence_settings_filled),
}

/** 「本周是第几周」「学期」两个页面都能开（课表页的提示条、设置页的行），所以提到根上。 */
private enum class RootDialog { CurrentWeek, Semester }

/**
 * 根布局：当前 tab 的页面 + 底部悬浮导航（未选中线框、选中实心）
 * + 盖在上面的二级页 + 最上层的 Snackbar。
 *
 * 页面自己带顶栏（设计库 `CoTopBar`），这里只告诉它们底下要给悬浮栏让出多少：
 * 栏高 56 + 距导航条 8（系统导航条和列表末尾 32 由页面自己加）。
 */
@Composable
private fun CadenceRoot() {
    val context = LocalContext.current
    val graph = context.graph
    val sources by graph.uiSources.collectAsStateWithLifecycle()
    val cardSource = sources.firstOrNull { graph.registry[it.providerId]?.campusCard != null }
    var tab by rememberSaveable { mutableStateOf(Tab.Timetable) }
    val navigation = viewModel<NavigationViewModel>()
    var page by navigation.page
    var rootDialog by rememberSaveable { mutableStateOf<RootDialog?>(null) }
    val snackState = remember { CoSnackBarState() }
    val rootScope = rememberCoroutineScope()
    val snackBar = remember { SnackBar(snackState, rootScope) }
    val bar = CoTokens.FloatingNavBar
    val barRoom = bar.height + bar.toNavBar

    BackHandler(enabled = page != null) { page = null }

    CompositionLocalProvider(LocalSnackBar provides snackBar, LocalToday provides rememberToday()) {
        Box(Modifier.fillMaxSize().background(cadenceColors.page)) {
            // 被二级页盖住时，读屏和键盘焦点都不该走到底下这一层
            Box(if (page != null) Modifier.clearAndSetSemantics { } else Modifier) {
                when (tab) {
                    Tab.Timetable -> TimetableScreen(
                        bottomExtra = barRoom,
                        onOpenSettings = { tab = Tab.Settings },
                        onCheckCurrentWeek = { rootDialog = RootDialog.CurrentWeek },
                        onOpenPlan = { page = SubPage.Plan },
                    )

                    Tab.Settings -> SettingsScreen(
                        bottomExtra = barRoom,
                        onOpen = navigation::open,
                        onOpenCurrentWeek = { rootDialog = RootDialog.CurrentWeek },
                        onOpenSemester = { rootDialog = RootDialog.Semester },
                    )
                    Tab.CampusCard -> CampusCardScreen(
                        sourceId = connectedCardSourceId(cardSource),
                        loginExpired = cardSource?.authState == AuthState.AUTH_EXPIRED,
                        bottomExtra = barRoom,
                        onTransactions = { sourceId -> page = SubPage.CardTransactions(sourceId) },
                        onLogin = {
                            cardSource?.let { context.startActivity(LoginActivity.intent(context, it.providerId)) }
                        },
                    )
                }
                CoFloatingNavigationBar(
                    items = Tab.entries.map { t ->
                        CoNavItem(t.label) { selected, tint ->
                            CadenceIcon(if (selected) t.iconSelected else t.icon, tint = tint)
                        }
                    },
                    selectedIndex = tab.ordinal,
                    onSelect = { tab = Tab.entries[it] },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            SubPageLayer(page) { shown ->
                val back = { page = null }
                when (shown) {
                    SubPage.Plan -> PlanScreen(onBack = back)
                    is SubPage.Source -> SourceScreen(page = shown, onBack = back)
                    is SubPage.CardTransactions -> click.erikaalk.cadence.ui.settings.CampusTransactionsScreen(shown.sourceId, back)
                    SubPage.Reminders -> RemindersScreen(onBack = back)
                    SubPage.Couple -> CoupleScreen(onBack = back)
                    is SubPage.ManualCourse -> ManualCourseEditor(shown, onDone = back)
                    SubPage.HiddenCourses -> HiddenCoursesScreen(onBack = back)
                }
            }

            CoSnackBarHost(snackState, Modifier.align(Alignment.BottomCenter))
        }

        when (rootDialog) {
            RootDialog.CurrentWeek -> CurrentWeekDialog(
                onDismiss = { rootDialog = null },
                onPickDate = { rootDialog = RootDialog.Semester },
            )
            RootDialog.Semester -> SemesterSheet(onDismiss = { rootDialog = null })
            null -> Unit
        }
    }
}
