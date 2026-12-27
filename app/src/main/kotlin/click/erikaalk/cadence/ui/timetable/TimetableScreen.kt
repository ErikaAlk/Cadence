package click.erikaalk.cadence.ui.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.CoupleSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceShape
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceClickable
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.CadenceIcon
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CadenceText
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.CourseAbbrev
import click.erikaalk.cadence.domain.PartnerCover
import click.erikaalk.cadence.domain.PartnerGridEntry
import click.erikaalk.cadence.domain.PlanGridEntry
import click.erikaalk.cadence.domain.PlanText
import click.erikaalk.cadence.domain.WeekGridEntry
import click.erikaalk.cadence.domain.partnerCover
import click.erikaalk.cadence.domain.planWeek
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.data.ScheduleProgress
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.ui.Format
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.cadence.ui.detail.CourseDetailSheet
import click.erikaalk.cadence.ui.detail.OverrideConflictSheet
import click.erikaalk.cadence.ui.plan.PlanSheetState
import click.erikaalk.cadence.ui.plan.PlanSheets
import click.erikaalk.cadence.ui.settings.syncStatus
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoButton
import click.erikaalk.coloroskit.components.CoButtonSize
import click.erikaalk.coloroskit.components.CoButtonType
import click.erikaalk.coloroskit.components.CoEmptyState
import click.erikaalk.coloroskit.components.CoMenuItem
import click.erikaalk.coloroskit.components.CoPopupMenu
import click.erikaalk.coloroskit.tokens.CoTokens
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

private val CELL_HEIGHT = 56.dp
private val PERIOD_COLUMN_WIDTH = 36.dp
private val DAY_HEADER_HEIGHT = 44.dp
private val TODAY_DOT = 4.dp

/** 网格线：和库的卡片分割线同一根（0.33dp）。 */
private val GRID_LINE = CoTokens.List.divider

/** 还不知道作息有几节时，骨架先按这个数画格子。 */
private const val SKELETON_PERIODS = 12

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 情侣课表开着时的三个颜色（课程色板下标）。
 *
 * 开着的时候**我的课不再各是各的颜色**：一屏上先要分出"谁的课"，
 * 我这边十一种颜色轮着来，TA 那边只有一种，看着像"我的课是彩色的、TA 的是一块粉"，
 * 反而读不出对照关系。所以我的课统一 [mine]、TA 的统一 [theirs]、
 * 两个人同一格都有课的用 [shared]。关掉情侣课表整份为 null，课程色照旧。
 */
private data class CoupleColors(val mine: Int, val theirs: Int, val shared: Int) {
    constructor(couple: CoupleSettings) : this(couple.myColor, couple.partnerColor, couple.sharedColor)
}
private val MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd")
private val PERIOD_TIME = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 网格尺寸跟随系统字号。写死 56dp 的话，字号放大到 1.6 倍时课名会被切掉。
 * 上限 1.6 是为了不让一屏放不下半天课。
 */
@Composable
private fun gridScale(): Float = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

/**
 * 课表页。整页优先给课程，不放统计、不放天气。平铺内容，白底（全局 DESIGN.md 第 3 章）。
 *
 * 顶栏是标准高度、不折叠：网格在星期表头**下面**滚，没有东西从顶栏后面经过，
 * 大标题收起和背景模糊在这一页都无从谈起，所以 `scrolledPx` 恒为 0。
 * 主题色在这一页只点一处：「今天」那一列。
 */
@Composable
fun TimetableScreen(
    /** 底下给悬浮底栏让出的高度。 */
    bottomExtra: Dp,
    onOpenSettings: () -> Unit,
    onOpenHiddenCourses: () -> Unit,
    /** 「去核对」开的那个弹窗住在根布局：设置页也要开它。 */
    onCheckCurrentWeek: () -> Unit,
    onOpenPlan: () -> Unit,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val colors = cadenceColors

    val timetable by graph.uiTimetable.collectAsStateWithLifecycle()
    val settings by graph.settings.settings
        .collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val partner by graph.couple.partner.collectAsStateWithLifecycle()
    // 别的应用写进来的计划也从这里到：它和课表同一个进程，写库之后这里自己就更新了
    val plans by graph.uiPlans.collectAsStateWithLifecycle()

    // 翻到第几周由分页器说了算，但顶栏要显示它，所以状态提到这一层。
    var week by remember { mutableStateOf<Int?>(null) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }
    var showConflicts by remember { mutableStateOf(false) }

    val snapshot = timetable
    val resolver = snapshot?.resolver
    val current = resolver?.schedule
    val currentPlans = plans
    // 打开 App 时的同步在后台跑，用户正看着这一页：教务改了覆盖过的值，得在这里看得到
    val conflicts = snapshot?.conflicts.orEmpty()
    val couple = settings.couple
    val coupleOn = couple.showOnTimetable
    val shownPartner = partner?.takeIf { coupleOn }
    val hasPartnerCourses = shownPartner?.firstMonday != null && shownPartner.sessions.isNotEmpty()
    val hasContent = current != null && currentPlans != null &&
        (current.sessions.isNotEmpty() || currentPlans.isNotEmpty() || hasPartnerCourses)
    val shown = week.takeIf { hasContent }
    val today = LocalToday.current
    val target = resolver?.displayWeekFor(today)

    val actions = buildList {
        // 没连情侣课表就不长这个心，多一个永远关着的开关只会让人以为坏了。
        // 实心 / 空心两个心配着颜色一起变，不让颜色单独承担开关状态；亮着时就用设置里 TA 那个颜色，和网格上的块对得上
        if (partner != null) {
            add(
                CoBarAction(
                    contentDescription = if (coupleOn) "收起 TA 的课" else "显示 TA 的课",
                    onClick = { scope.launch { graph.settings.setCoupleShown(!coupleOn) } },
                    icon = { tint ->
                        CadenceIcon(
                            if (coupleOn) DesignR.drawable.ic_cadence_heart else DesignR.drawable.ic_cadence_heart_outline,
                            tint = if (coupleOn) colors.courseColor(couple.partnerColor) else tint,
                        )
                    },
                ),
            )
        }
        // 文字不用图标：「回到本周」没有约定俗成的字形，画个日历带勾谁也认不出来
        if (shown != null && target != null && shown != target) {
            val label = if (resolver.isWithinSemester(today)) "回到本周" else "回到第 $target 周"
            add(CoBarAction(contentDescription = label, text = label, onClick = { jumpTo = target }))
        }
        add(CoBarAction(contentDescription = "计划", text = "计划", onClick = onOpenPlan))
    }

    CadencePage(
        title = shown?.let { "第 $it 周" } ?: "课表",
        scrolledPx = { 0f },
        largeTitle = false,
        grouped = false,
        actions = actions,
        bottomExtra = bottomExtra,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (current != null && !settings.semesterConfirmed(current.semester?.firstMonday)) {
                // 开学日期还没核对过。猜错的后果不是少一节课，是**整张表偏一周**——
                // 课程、教室、节次全对，只有周次错，自己很难发现。别为了"干净"把它去掉（不变量 10b）。
                ContextTip("开学日期还没核对，周次可能整体偏一周", "去核对", onCheckCurrentWeek)
            }
            if (conflicts.isNotEmpty()) {
                // 课表这时仍按覆盖显示，而覆盖的值多半已经过时（教务调了教室、时间）。
                // 不说清显示的是谁的，用户会照着旧教室去上课
                ContextTip("教务改了 ${conflicts.size} 处覆盖过的值，课表仍显示你的", "查看") { showConflicts = true }
            }
            if (resolver?.allCoursesHidden == true && currentPlans?.isEmpty() == true && !hasPartnerCourses) {
                ContextTip("课程已全部隐藏", "管理隐藏课程", onOpenHiddenCourses)
            }
            val bottomInset = padding.calculateBottomPadding()
            when {
                // Loading：先把结构撑起来，数据到了不跳位、不闪。计划也要等到：只有计划没有课的人，不该先闪一下“暂无课程”
                resolver == null || currentPlans == null -> TimetableSkeleton(bottomInset)

                !hasContent -> EmptyTimetable(bottomInset, onOpenSettings)

                else -> TimetableContent(
                    resolver = resolver,
                    plans = currentPlans,
                    offWeekMode = settings.offWeekMode,
                    partner = shownPartner,
                    coupleColors = shownPartner?.let { CoupleColors(couple) },
                    weekOffset = couple.weekOffset,
                    bottomInset = bottomInset,
                    jumpTo = jumpTo,
                    onJumped = { jumpTo = null },
                    onWeekChange = { week = it },
                )
            }
        }
    }

    if (showConflicts) OverrideConflictSheet(conflicts, onDismiss = { showConflicts = false })
}

@Composable
private fun EmptyTimetable(bottomInset: Dp, onOpenSettings: () -> Unit) {
    val graph = LocalContext.current.graph
    val sources by graph.uiSources.collectAsStateWithLifecycle()
    val running by graph.sync.running.collectAsStateWithLifecycle()
    if (sources.isEmpty()) return TimetableSkeleton(bottomInset)
    val message = emptyTimetableMessage(sources, running)
    CoEmptyState(
        title = message.title,
        subtitle = message.subtitle,
        actionText = "去设置",
        onAction = onOpenSettings,
        modifier = Modifier.fillMaxSize().padding(bottom = bottomInset),
    )
}

internal data class EmptyTimetableMessage(val title: String, val subtitle: String)

internal fun emptyTimetableMessage(
    sources: List<ScheduleSource>,
    running: Map<String, ScheduleProgress>,
): EmptyTimetableMessage {
    val schools = sources.filter { it.sourceType == SourceType.SCHOOL && it.enabled }
    val connected = schools.filter { it.authState == AuthState.CONNECTED }
    val progress = connected.firstNotNullOfOrNull { running[it.id] }
    if (progress != null) return EmptyTimetableMessage("正在同步课表", syncStatus(progress))
    val subtitle = when {
        connected.isNotEmpty() -> "在设置中选择学校，点击“立即同步”或手动添加课程"
        schools.any { it.authState == AuthState.AUTH_EXPIRED } -> "学校登录已失效，请在设置中重新登录"
        else -> "登录教务系统同步课表，或者手动添加"
    }
    return EmptyTimetableMessage("暂无课程", subtitle)
}

/** 列表顶部的上下文提示条（全局 DESIGN.md 11.3）：一句话 + 一个动作。 */
@Composable
private fun ContextTip(text: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = CadencePadding.page, vertical = CadenceGap.inline),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CadenceGap.group),
    ) {
        CadenceText(
            text,
            style = CadenceType.secondary,
            color = cadenceColors.textSecondary,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        CoButton(action, onClick = onAction, type = CoButtonType.Secondary, size = CoButtonSize.Small)
    }
}

@Composable
private fun TimetableContent(
    resolver: ActiveSessionResolver,
    plans: List<PlanItem>,
    offWeekMode: OffWeekMode,
    partner: PartnerSchedule?,
    coupleColors: CoupleColors?,
    weekOffset: Int,
    bottomInset: Dp,
    jumpTo: Int?,
    onJumped: () -> Unit,
    onWeekChange: (shown: Int) -> Unit,
) {
    val schedule = resolver.schedule
    val today = LocalToday.current
    val totalWeeks = resolver.totalWeeks.coerceAtLeast(1)
    val todayWeek = resolver.displayWeekFor(today)

    val plansByDate = remember(plans) { plans.groupBy { it.date } }
    val pager = rememberPagerState(initialPage = (todayWeek - 1).coerceIn(0, totalWeeks - 1)) { totalWeeks }
    // 跨周时只跟随原本停在本周的页面，保留正在翻阅的其他周。
    var previousWeek by remember(pager) { mutableStateOf(todayWeek) }
    LaunchedEffect(todayWeek) {
        val follow = pager.currentPage == previousWeek - 1 && !pager.isScrollInProgress
        previousWeek = todayWeek
        if (follow && pager.currentPage != todayWeek - 1) pager.scrollToPage(todayWeek - 1)
    }
    // 只记住点的是哪节课，内容每次从最新的课表里取：面板开着时改的显示名、颜色、隐藏都要立刻反映在面板上，
    // 记住点下去那一刻的对象的话，刚隐藏的课开关还显示关着，再拨一次也恢复不回来。
    // 隐藏的课照样在 schedule.sessions 里（只是 resolver 不让它出现在网格上），所以面板不会因为隐藏而关掉
    var detailSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val detailSession = detailSessionId?.let { id -> schedule.sessions.firstOrNull { it.id == id } }
    val planSheets = viewModel<PlanSheetState>(key = "timetable")

    // 停稳的那一页：没在滚、并且对齐了。分页器自带的 settledPage 不能用——拖动和松手后的惯性
    // 是两次 scroll，惯性一开始它就换成了 currentPage，惯性还在滑，下一周就开工了。
    // 顶栏的周次也跟它走：currentPage 在手指拖过半页时就变，换标题、长出「回到本周」都会挤进滑动中间那一帧。
    // 页码在 snapshotFlow 里读，**不在组合里读**，否则翻一页整个课表都要重组一遍。
    // 起始是 null：切到课表页时头一帧只做眼前这一周，左右两周等底栏那段过渡走完再做，
    // 别让三周挤在同一帧里、也别卡在动画中间。
    var restingPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pager, todayWeek) {
        snapshotFlow {
            pager.currentPage.takeIf { !pager.isScrollInProgress && pager.currentPageOffsetFraction == 0f }
        }.filterNotNull().collect {
            onWeekChange(it + 1)
            if (restingPage == null) delay(CadenceMotion.SHORT.toLong())
            restingPage = it
        }
    }

    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        try {
            pager.animateScrollToPage((target - 1).coerceIn(0, totalWeeks - 1))
        } finally {
            // 手势中断翻页后，下次点击同一周仍能再次跳转。
            onJumped()
        }
    }

    // 一周网格在 debug 包里现做一次要二三十毫秒（120Hz 一帧只有 8.3），所以**只在停着的时候做**：
    // 左右两周提前组合、排好、画好，手指一动那一帧就是现成的。
    HorizontalPager(
        state = pager,
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        // 手指一动，看得见的变成两页，再往外那一页也进了组合范围——它这时还在屏幕外，
        // 先给个空壳，停稳后再做，否则每次起手那一帧都得现做一整周。已经滑进屏幕的照做：
        // 快速连翻赶上了宁可顿一下，也不能让空白页滑出来。
        val ready by remember(page) {
            derivedStateOf {
                page == pager.currentPage ||
                    restingPage?.let { abs(page - it) <= 1 } == true ||
                    pager.layoutInfo.visiblePagesInfo.any { it.index == page }
            }
        }
        if (ready) {
            WeekPage(
                resolver = resolver,
                week = page + 1,
                today = today,
                plansByDate = plansByDate,
                offWeekMode = offWeekMode,
                partner = partner,
                coupleColors = coupleColors,
                weekOffset = weekOffset,
                bottomInset = bottomInset,
                onSessionClick = { session, date ->
                    detailSessionId = session.id
                    detailDate = date
                },
                onPlanClick = { planSheets.detail = it },
                onDayPlansClick = { planSheets.day = it },
            )
        } else {
            Spacer(Modifier.fillMaxSize())
        }
    }

    detailSession?.let { session ->
        val adjustments = remember(resolver, detailDate, session.id) {
            detailDate?.let { resolver.sessionAdjustments(it, session.id) }.orEmpty()
        }
        CourseDetailSheet(
            session = session,
            schedule = schedule,
            adjustments = adjustments,
            onDismiss = { detailSessionId = null },
        )
    }
    // 面板开着时这节课没了（同步删掉、删了这门课），记住的 ID 也清掉，免得以后同一个 ID 回来时面板自己弹出
    if (detailSessionId != null && detailSession == null) {
        LaunchedEffect(Unit) { detailSessionId = null }
    }
    PlanSheets(planSheets, plans)
}

/** 数据还没到时的骨架。只画结构，不画内容，也不放转圈——它比 Room 读一次还慢。 */
@Composable
private fun TimetableSkeleton(bottomInset: Dp) {
    val scale = gridScale()
    val line = cadenceColors.divider
    DayHeaderRow(dates = emptyList(), today = LocalToday.current, scale = scale, labels = emptyList())
    Box(Modifier.fillMaxWidth().height(GRID_LINE).background(line))
    Box(Modifier.fillMaxSize().padding(bottom = bottomInset).drawBehind {
        val step = (CELL_HEIGHT * scale).roundToPx()
        val divider = Size(size.width, GRID_LINE.roundToPx().toFloat())
        for (period in 1..SKELETON_PERIODS) {
            val bottom = minOf(size.height, (step * period).toFloat())
            if (bottom < divider.height) break
            drawRect(line, topLeft = Offset(0f, bottom - divider.height), size = divider)
            if (bottom == size.height) break
        }
    })
}

/** [labels] 与 [dates] 一一对应：校历改过的那天（放假、调休）用它替代日期。 */
@Composable
private fun DayHeaderRow(dates: List<LocalDate>, today: LocalDate, scale: Float, labels: List<String?>) {
    val colors = cadenceColors
    Row(Modifier.fillMaxWidth().height(DAY_HEADER_HEIGHT * scale)) {
        Spacer(Modifier.width(PERIOD_COLUMN_WIDTH * scale))
        DAY_NAMES.forEachIndexed { index, name ->
            val date = dates.getOrNull(index)
            val label = labels.getOrNull(index)
            val isToday = date == today
            val dateText = date?.format(MONTH_DAY)
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    // 一列一个语义节点，理由见 [CourseBlock]
                    .clearAndSetSemantics {
                        contentDescription = listOfNotNull(name, dateText, label, "今天".takeIf { isToday })
                            .joinToString("，")
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 这一页唯一的主题色：今天。既有圆点也有颜色，不让颜色单独承担"哪天是今天"
                    if (isToday) {
                        Box(Modifier.size(TODAY_DOT).clip(CircleShape).background(colors.accent))
                        Spacer(Modifier.width(CadenceGap.related))
                    }
                    CadenceText(
                        name,
                        style = CadenceType.gridTitle,
                        color = if (isToday) colors.accentText else colors.textPrimary,
                    )
                }
                CadenceText(label ?: dateText.orEmpty(), style = CadenceType.gridDetail, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun WeekPage(
    resolver: ActiveSessionResolver,
    week: Int,
    today: LocalDate,
    plansByDate: Map<LocalDate, List<PlanItem>>,
    offWeekMode: OffWeekMode,
    partner: PartnerSchedule?,
    coupleColors: CoupleColors?,
    weekOffset: Int,
    bottomInset: Dp,
    onSessionClick: (EffectiveSession, LocalDate?) -> Unit,
    onPlanClick: (PlanItem) -> Unit,
    onDayPlansClick: (LocalDate) -> Unit,
) {
    val colors = cadenceColors
    val schedule = resolver.schedule
    val dates = remember(week, resolver) { resolver.datesOfWeek(week) }
    val labels = remember(week, resolver) { dates.map { resolver.adjustmentOn(it)?.label } }
    val entries = remember(week, resolver) { resolver.weekGrid(week) }
    val mineByDay = remember(entries, offWeekMode) {
        entries.asSequence().filter { it.activeThisWeek || offWeekMode == OffWeekMode.DIM }.groupBy { it.day }
    }
    // 周次对齐在 resolver 里做，这里只管画。对方没填开学日期时它返回空。
    val partnerByDay = remember(week, partner, weekOffset, resolver) {
        partner?.let { resolver.partnerGrid(it, week, weekOffset) }?.groupBy { it.day }.orEmpty()
    }
    val planWeek = remember(week, plansByDate, resolver) { resolver.planWeek(week, plansByDate) }
    val plansByDay = remember(planWeek.grid) { planWeek.grid.groupBy { it.day } }
    val maxPeriod = schedule.maxPeriod.coerceAtLeast(1)
    val scroll = rememberScrollState()
    val scale = gridScale()

    Column {
        DayHeaderRow(
            dates = dates,
            today = today,
            scale = scale,
            labels = labels,
        )

        Box(Modifier.fillMaxWidth().height(GRID_LINE).background(colors.divider))

        // 只有这一周有落不到格子上的计划才长这一行，没有计划的人课表和原来一模一样
        if (planWeek.loose.isNotEmpty()) {
            LoosePlanRow(dates, planWeek.loose, scale, onDayPlansClick)
            Box(Modifier.fillMaxWidth().height(GRID_LINE).background(colors.divider))
        }

        Box(Modifier.fillMaxSize()) {
            // 底部留出悬浮条的高度，最后一节课不会被压在底栏下面
            Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = bottomInset)) {
                PeriodColumn(resolver, maxPeriod, scale)
                DAY_NAMES.indices.forEach { index ->
                    val day = DayOfWeek.of(index + 1)
                    DayColumn(
                        modifier = Modifier.weight(1f),
                        mine = mineByDay[day].orEmpty(),
                        theirs = partnerByDay[day].orEmpty(),
                        plans = plansByDay[day].orEmpty(),
                        coupleColors = coupleColors,
                        maxPeriod = maxPeriod,
                        scale = scale,
                        onSessionClick = { session -> onSessionClick(session, dates.getOrNull(index)) },
                        onPlanClick = onPlanClick,
                    )
                }
            }
            // 这一周确实没课。网格照画，位置不跳，只在上面写一句。
            // TA 有课就不算空——底下画着粉块却写"本周无课程"，那是自相矛盾。计划块也一样。
            if (mineByDay.isEmpty() && partnerByDay.isEmpty() && plansByDay.isEmpty()) {
                CadenceText(
                    "本周无课程",
                    style = CadenceType.secondary,
                    color = colors.textSecondary,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = EMPTY_WEEK_TOP),
                )
            }
        }
    }
}

private val EMPTY_WEEK_TOP = 40.dp

/**
 * 星期表头下面那一行：这一天落不到节次格子上的计划（当天待办、午休和深夜的），保证每一项都看得到。
 * 一格只有四十多 dp 宽：只有一项写标题，几项写数字，点开是这一天的全部计划。
 */
@Composable
private fun LoosePlanRow(
    dates: List<LocalDate>,
    loose: Map<DayOfWeek, List<PlanItem>>,
    scale: Float,
    onDayClick: (LocalDate) -> Unit,
) {
    val colors = cadenceColors
    Row(Modifier.fillMaxWidth().height(LOOSE_ROW_HEIGHT * scale)) {
        Box(Modifier.width(PERIOD_COLUMN_WIDTH * scale).fillMaxHeight(), contentAlignment = Alignment.Center) {
            CadenceText("待办", style = CadenceType.gridDetail, color = colors.textSecondary)
        }
        dates.forEach { date ->
            Box(Modifier.weight(1f).fillMaxHeight()) {
                loose[date.dayOfWeek]?.let { items ->
                    LoosePlanCell(items, DAY_NAMES[date.dayOfWeek.value - 1]) { onDayClick(date) }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.LoosePlanCell(items: List<PlanItem>, dayName: String, onClick: () -> Unit) {
    val colors = cadenceColors
    val open = items.count { !it.done }
    val text = when {
        items.size == 1 -> items.single().title
        open > 0 -> "$open 项"
        else -> "${items.size} 项"
    }
    Box(
        Modifier
            .matchParentSize()
            .padding(CadenceGap.grid / 2)
            .clip(CadenceShape.block)
            .background(if (open > 0) colors.planFill else colors.page)
            .then(if (open > 0) Modifier else Modifier.border(DIM_STROKE, colors.divider, CadenceShape.block))
            .cadenceClickable(onClick)
            .padding(horizontal = BLOCK_PADDING_H, vertical = BLOCK_PADDING_V)
            .clearAndSetSemantics {
                contentDescription = dayName + "，" + when {
                    open > 0 -> "没做完的计划 $open 项"
                    else -> "计划 ${items.size} 项，都做完了"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CadenceText(
            text,
            style = if (open > 0) CadenceType.gridDetail else CadenceType.gridDetail.copy(textDecoration = TextDecoration.LineThrough),
            color = if (open > 0) colors.textPrimary else colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center,
        )
    }
}

private val LOOSE_ROW_HEIGHT = 36.dp

/**
 * 节次栏。**上下两个时间夹着节次号**，和兰大自己的课程表一个读法：
 * 只给开始时间的话，课程块的下边缘对应几点全靠猜——一节课 45 分钟、
 * 课间 10 分钟，等高格子里那条边其实落在下一节的开始时间之前。
 */
@Composable
private fun PeriodColumn(resolver: ActiveSessionResolver, maxPeriod: Int, scale: Float) {
    val periods = resolver.schedule.defaultPeriods
    val colors = cadenceColors
    Column(Modifier.width(PERIOD_COLUMN_WIDTH * scale)) {
        (1..maxPeriod).forEach { n ->
            val start = periods.startOf(n)
            val end = periods.endOf(n)
            Column(
                Modifier
                    .height(CELL_HEIGHT * scale)
                    .fillMaxWidth()
                    // 读屏一节停一次，不是时间、节次、时间停三次
                    .clearAndSetSemantics {
                        contentDescription = if (start != null && end != null) {
                            "第 $n 节，${start.format(PERIOD_TIME)} 到 ${end.format(PERIOD_TIME)}"
                        } else {
                            "第 $n 节"
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                PeriodTime(start)
                CadenceText("$n", style = CadenceType.gridNumber, color = colors.textPrimary)
                PeriodTime(end)
            }
        }
    }
}

@Composable
private fun PeriodTime(time: LocalTime?) {
    CadenceText(
        time?.format(PERIOD_TIME).orEmpty(),
        style = CadenceType.gridDetail,
        color = cadenceColors.textSecondary,
        textAlign = TextAlign.Center,
    )
}

/** 排车道时只看"占了哪几节"，两边共用一套算法。 */
internal data class Span(val key: String, val startPeriod: Int, val endPeriod: Int)

@Composable
private fun DayColumn(
    modifier: Modifier,
    mine: List<WeekGridEntry>,
    theirs: List<PartnerGridEntry>,
    plans: List<PlanGridEntry>,
    coupleColors: CoupleColors?,
    maxPeriod: Int,
    scale: Float,
    onSessionClick: (EffectiveSession) -> Unit,
    onPlanClick: (PlanItem) -> Unit,
) {
    val cover = remember(mine, theirs) { partnerCover(mine, theirs) }
    // **两边各排各的车道。** 放一起排的话，TA 那天课满就会把我的一整列挤成半格宽，
    // 课名截成「计⋯天⋯」；分开排之后并排只发生在我自己的两节课之间（单双周同格），
    // 撞车的那格改成上下叠，见 [partnerCover]。
    val myLanes = remember(mine) {
        assignLanes(mine.map { Span(it.session.id, it.session.startPeriod, it.session.endPeriod) })
    }
    val theirLanes = remember(cover) {
        assignLanes(cover.map { Span(it.entry.session.id, it.entry.startPeriod, it.entry.endPeriod) })
    }
    val planLayout = remember(mine, cover, plans) {
        PlanColumnLayout(
            busy = mine.filter { it.activeThisWeek }.map { Span(it.session.id, it.session.startPeriod, it.session.endPeriod) } +
                cover.map { Span(it.entry.session.id, it.entry.startPeriod, it.entry.endPeriod) },
            plans = plans.map { Span(it.plan.id, it.startPeriod, it.endPeriod) },
            dimmed = mine.filterNot { it.activeThisWeek }.map { Span(it.session.id, it.session.startPeriod, it.session.endPeriod) },
        )
    }
    val cell = CELL_HEIGHT * scale
    val line = cadenceColors.divider

    Box(
        modifier
            .height(cell * maxPeriod)
            // 节次分隔线画在最底层，课程块盖在上面。一次画完，不是一条线一个 Box：
            // 那样一页七列要多出七十多个布局节点，翻到新的一周就得多做七十多份
            .drawBehind {
                val step = cell.toPx()
                val size = Size(size.width, GRID_LINE.toPx())
                for (n in 1 until maxPeriod) drawRect(line, topLeft = Offset(0f, step * n), size = size)
            },
    ) {
        mine.forEach { entry ->
            CourseBlock(
                entry = entry,
                colorIndex = coupleColors?.mine ?: entry.session.course.colorIndex,
                lane = myLanes[entry.session.id] ?: LanePosition(0, 1),
                cell = cell,
                squeezed = planLayout.squeezes(entry.session.startPeriod, entry.session.endPeriod),
                onClick = { onSessionClick(entry.session) },
            )
        }
        // **后画的在上面**：撞车那格由 TA 那块盖住我的，这一句就是"覆盖"本身。
        if (coupleColors != null) {
            cover.forEach { block ->
                PartnerBlock(
                    cover = block,
                    // 「一起上课」只算**这周真的都在上**的：盖住的是我那节非本周的空心块时，
                    // 我这会儿并没有课，涂成一起上课是在说一件没发生的事
                    colorIndex = if (block.covered.any { it.activeThisWeek }) {
                        coupleColors.shared
                    } else {
                        coupleColors.theirs
                    },
                    lane = theirLanes[block.entry.session.id] ?: LanePosition(0, 1),
                    cell = cell,
                    squeezed = planLayout.squeezes(block.entry.startPeriod, block.entry.endPeriod),
                    onSessionClick = onSessionClick,
                )
            }
        }
        // 计划画在最上面，位置由 [PlanColumnLayout] 算好：撞上要上的课时占右半格，谁也不盖住谁
        plans.forEach { entry ->
            PlanBlock(
                entry = entry,
                lane = planLayout.lanes.getValue(entry.plan.id),
                cell = cell,
                onClick = { onPlanClick(entry.plan) },
            )
        }
    }
}

/** 同一时段有多门课（常见于单双周）时并排放，不互相盖住。 */
internal data class LanePosition(val index: Int, val total: Int)

internal fun assignLanes(spans: List<Span>): Map<String, LanePosition> {
    val result = mutableMapOf<String, LanePosition>()
    for (group in overlapGroups(spans)) {
        group.forEachIndexed { i, b -> result[b.key] = LanePosition(i, group.size) }
    }
    return result
}

/**
 * TA 的一节课，整格宽，**画在我的课上面**。
 *
 * 撞车时它把我的那节完全盖住，颜色换成「一起上课」那个。被盖住的课并没有丢：
 * 点这一块可以查看被覆盖的每门课程。
 * TA 的课本身没有可改的东西，所以它自己不做成可点。
 */
@Composable
private fun BoxScope.PartnerBlock(
    cover: PartnerCover,
    colorIndex: Int,
    lane: LanePosition,
    cell: Dp,
    squeezed: Boolean,
    onSessionClick: (EffectiveSession) -> Unit,
) {
    val colors = cadenceColors
    val entry = cover.entry
    var choosing by remember(cover) { mutableStateOf(false) }
    val click = when (cover.covered.size) {
        0 -> Modifier
        1 -> Modifier.cadenceClickable({ onSessionClick(cover.covered.single().session) })
        else -> Modifier.cadenceClickable({ choosing = true })
    }
    val session = entry.session
    val onBackground = colors.onCourseColor(colorIndex)

    val label = buildString {
        append("TA 的课，").append(session.name)
        append("，").append(DAY_NAMES[entry.day.value - 1])
        append("，").append(session.startTime).append(" 到 ").append(session.endTime)
        session.location?.let { append("，").append(it) }
        append(coveredCourseDescription(cover.covered))
    }

    Box(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth(laneWidth(lane, squeezed))
            .laneOffset(lane)
            .offset(y = cell * (entry.startPeriod - 1))
            .height(cell * (entry.endPeriod - entry.startPeriod + 1))
            .padding(CadenceGap.grid / 2)
            .clip(CadenceShape.block)
            .background(colors.courseColor(colorIndex))
            .then(click)
            .padding(horizontal = BLOCK_PADDING_H, vertical = BLOCK_PADDING_V)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        if (cover.covered.size > 1) {
            CoPopupMenu(
                expanded = choosing,
                onDismissRequest = { choosing = false },
                items = coveredCourseItems(cover.covered, onSessionClick),
            )
        }
        Column {
            // 课名占满格子里所有能用的行。**不设 maxLines**：格子有 2-4 节高时
            // 下面空着一大片、课名却截成「高等⋯」，那一格就白画了。
            // 谁的课由颜色说，不再在课名前挂「TA · 」——四个字换不来一行课名。
            CadenceText(
                CourseAbbrev.of(session.name),
                style = CadenceType.gridTitle,
                color = onBackground,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                CadenceText(
                    CourseAbbrev.place(it),
                    style = CadenceType.gridDetail,
                    color = onBackground,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

private fun WeekGridEntry.coveredLabel() = buildString {
    append("第").append(session.startPeriod)
    if (session.endPeriod != session.startPeriod) append("-").append(session.endPeriod)
    append("节 ").append(session.course.shownName)
    if (!activeThisWeek) append("（非本周）")
}

internal fun coveredCourseItems(covered: List<WeekGridEntry>, onSessionClick: (EffectiveSession) -> Unit) =
    covered.map { entry -> CoMenuItem(entry.coveredLabel()) { onSessionClick(entry.session) } }

internal fun coveredCourseDescription(covered: List<WeekGridEntry>) = buildString {
    if (covered.isNotEmpty()) {
        append("，盖住了我的")
        covered.joinTo(this, "、") { it.coveredLabel() }
        append(if (covered.size == 1) "，点按查看课程" else "，点按选择课程")
    }
}

@Composable
private fun BoxScope.CourseBlock(
    entry: WeekGridEntry,
    /** 平时是课程自己的颜色；情侣课表开着时是"我的课"那一个，见 [CoupleColors]。 */
    colorIndex: Int,
    lane: LanePosition,
    cell: Dp,
    squeezed: Boolean,
    onClick: () -> Unit,
) {
    val colors = cadenceColors
    val shape = CadenceShape.block

    val session = entry.session
    val active = entry.activeThisWeek
    // 本周实心、非本周空心。只靠颜色深浅区分不够——真机上淡色实心块照样像"这周有课"。
    // 空心块上的字用正文色：次要色压在浅色的褐上只有 4.46:1（CourseColorContrastTest 钉着）
    val background = if (active) colors.courseColor(colorIndex) else colors.dimmedCourseFill(colorIndex)
    val onBackground = if (active) colors.onCourseColor(colorIndex) else colors.textPrimary

    val label = buildString {
        if (!active) append("非本周，")
        append(session.course.shownName)
        append("，").append(DAY_NAMES[entry.day.value - 1])
        append("，第 ").append(session.startPeriod).append("-").append(session.endPeriod).append(" 节")
        session.location?.takeIf { it.isNotBlank() }?.let { append("，").append(it) }
        session.teacher?.takeIf { it.isNotBlank() }?.let { append("，").append(it) }
    }

    Box(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth(laneWidth(lane, squeezed))
            .laneOffset(lane)
            .offset(y = cell * (session.startPeriod - 1))
            .height(cell * session.periodCount)
            .padding(CadenceGap.grid / 2)
            .clip(shape)
            .background(background)
            .then(if (!active) Modifier.border(DIM_STROKE, colors.dimmedCourseStroke(colorIndex), shape) else Modifier)
            // 按压蒙层和焦点描边都画在块里面：往外扩会压住相邻两格的课
            .cadenceClickable(onClick)
            .padding(horizontal = BLOCK_PADDING_H, vertical = BLOCK_PADDING_V)
            // **整块只留一个语义节点**：label 已经把课名、节次、地点、教师念全了，块里那两行字
            // 再各算一个节点纯属重复。只要开着任何无障碍服务（ColorOS 自带的 scengine、GKD 这类
            // 跳广告工具都算），滑动时节点树每帧都要重算，一页一百多个节点能占掉一帧的一半。
            // 放在 clickable 后面，按钮角色和点击都还在。
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Column {
            // 网格里写简称，详情页和提醒仍是全名，见 [CourseAbbrev]
            CadenceText(
                CourseAbbrev.of(session.course.shownName),
                style = CadenceType.gridTitle,
                color = onBackground,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                CadenceText(
                    CourseAbbrev.place(it),
                    style = CadenceType.gridDetail,
                    color = onBackground,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

/**
 * 课表上的一项计划。中性色实心块，和彩色的课程块一眼分开；做完了退成页底色加描边、标题划掉，
 * 还留在格子上：这一周做了什么翻回来看得到。
 *
 * 块的高度是盖到的节次，不是真实时长（不变量 7），所以真实时间写在块里。
 */
@Composable
private fun BoxScope.PlanBlock(entry: PlanGridEntry, lane: PlanLane, cell: Dp, onClick: () -> Unit) {
    val colors = cadenceColors
    val shape = CadenceShape.block
    val plan = entry.plan
    val time = Format.planTime(plan)
    val onBackground = if (plan.done) colors.textSecondary else colors.textPrimary
    Box(
        Modifier
            .align(Alignment.TopStart)
            .planLane(lane)
            .offset(y = cell * (entry.startPeriod - 1))
            .height(cell * (entry.endPeriod - entry.startPeriod + 1))
            .padding(CadenceGap.grid / 2)
            .clip(shape)
            .background(if (plan.done) colors.page else colors.planFill)
            .then(if (plan.done) Modifier.border(DIM_STROKE, colors.divider, shape) else Modifier)
            .cadenceClickable(onClick)
            .padding(horizontal = BLOCK_PADDING_H, vertical = BLOCK_PADDING_V)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull("计划", plan.title, DAY_NAMES[entry.day.value - 1], time, "已完成".takeIf { plan.done }).joinToString("，")
            },
    ) {
        PlanBlockLines(
            title = plan.title,
            // 上下两行写开始和结束，和左边节次栏一个读法：一格写不下「14:30-16:10」，折行会断在数字中间。
            // 半格宽连「14:30」都放不下，只留标题，点开看时间
            times = plan.start?.takeIf { lane.width >= 1f }?.let { start -> listOf(PlanText.time(start), PlanText.time(plan.end!!)) }.orEmpty(),
            titleStyle = if (plan.done) CadenceType.gridTitle.copy(textDecoration = TextDecoration.LineThrough) else CadenceType.gridTitle,
            color = onBackground,
        )
    }
}

/**
 * 计划块里的字从上往下摆：标题，然后是时间。放不下的整行不画（[wholeLinesHeight]、[detailLinesThatFit]）。
 *
 * 标题每行的位置要量，不能拿行高去乘：系统字号放大时行高不按比例放大，多行里的行距和单独一行的高度也不一样。
 */
@Composable
private fun PlanBlockLines(title: String, times: List<String>, titleStyle: TextStyle, color: Color) {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    Layout(
        content = {
            CadenceText(title, style = titleStyle, color = color, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
            times.forEach { CadenceText(it, style = CadenceType.gridDetail, color = color, overflow = TextOverflow.Clip) }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val measured = measurer.measure(title, titleStyle, constraints = Constraints(maxWidth = constraints.maxWidth))
        val bottoms = List(measured.lineCount) { measured.getLineBottom(it) }
        // 高度限在整行的底边上，多出来的行由 Clip 裁掉
        val titleLine = measurables[0].measure(loose.copy(maxHeight = wholeLinesHeight(bottoms, constraints.maxHeight)))
        val details = measurables.drop(1).map { it.measure(loose) }
        val shown = details.take(detailLinesThatFit(titleLine.height, details.map { it.height }, constraints.maxHeight))
        val lines = listOf(titleLine) + shown
        layout(lines.maxOf { it.width }, constraints.constrainHeight(lines.sumOf { it.height })) {
            var top = 0
            lines.forEach { line ->
                line.placeRelative(0, top)
                top += line.height
            }
        }
    }
}

private val BLOCK_PADDING_H = 3.dp
private val BLOCK_PADDING_V = 2.dp
private val DIM_STROKE = 1.dp

/** 并排时一条占多宽。这段时间有计划撞上来时，课让出右半格（[PlanColumnLayout]）。 */
private fun laneWidth(lane: LanePosition, squeezed: Boolean): Float = (if (squeezed) 0.5f else 1f) / lane.total

/** 把并排的第 n 条推到自己的位置上。 */
private fun Modifier.laneOffset(lane: LanePosition): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(placeable.width * lane.index, 0)
    }
}

/** 按比例放一项计划：宽度和左边距都是占整列的比例。 */
private fun Modifier.planLane(lane: PlanLane): Modifier = layout { measurable, constraints ->
    val width = (constraints.maxWidth * lane.width).roundToInt()
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) {
        placeable.placeRelative((constraints.maxWidth * lane.left).roundToInt(), 0)
    }
}
