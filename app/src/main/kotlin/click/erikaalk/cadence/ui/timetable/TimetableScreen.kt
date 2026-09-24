package click.erikaalk.cadence.ui.timetable

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.core.designsystem.R as DesignR
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.CoupleSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.designsystem.CadenceBackdrop
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.FocusRingPlacement
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing
import click.erikaalk.cadence.designsystem.component.CadenceHeader
import click.erikaalk.cadence.designsystem.component.CadenceIconButton
import click.erikaalk.cadence.designsystem.component.CadencePageHeader
import click.erikaalk.cadence.designsystem.component.EmptyState
import click.erikaalk.cadence.designsystem.component.InlineBanner
import click.erikaalk.cadence.designsystem.provideBackdrop
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.CourseAbbrev
import click.erikaalk.cadence.domain.PartnerCover
import click.erikaalk.cadence.domain.PartnerGridEntry
import click.erikaalk.cadence.domain.WeekGridEntry
import click.erikaalk.cadence.domain.partnerCover
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.ui.detail.CourseDetailSheet
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Android 的触控下限。 */
private val TOUCH_TARGET = 48.dp

private val CELL_HEIGHT = 56.dp
private val PERIOD_COLUMN_WIDTH = 36.dp
private val DAY_HEADER_HEIGHT = 44.dp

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
 * 课表页。整页优先给课程，不放统计、不放天气。
 *
 * 顶栏在这一页是**定态**：标题（第几周）常驻条里，材质一直不开。
 * 网格是在星期表头**下面**滚的，没有任何东西从条后面经过——那种情况下开一层材质
 * 只是白糊一道。所以 `materialAlpha` 恒 0、`titleFollow` 恒 1，这不是"没做"，
 * 是这一页本来就没有需要分隔的两层。
 *
 * 周次和日期不再单独占一块：条里写着第几周，星期表头每一列自己就带着日期，
 * 上面再挂一行「09-01 - 09-07」是同一件事说两遍。
 */
@Composable
fun TimetableScreen(
    backdrop: CadenceBackdrop,
    topInset: Dp,
    bottomInset: Dp,
    onOpenSettings: () -> Unit,
    /** 「去核对」开的那个弹窗住在根布局：它的 Scrim 要盖住悬浮导航。 */
    onCheckCurrentWeek: () -> Unit,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)
    val settings by graph.settings.settings
        .collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val partner by graph.couple.partner.collectAsStateWithLifecycle()

    // 条高量出来，不拿常量算：系统字号放大时它会长高，照常量垫会让星期表头钻到条后面
    var headerHeight by remember(topInset) { mutableStateOf(topInset + CadenceHeader.minHeight) }

    // 翻到第几周由分页器说了算，但顶栏要显示它，所以状态提到这一层。
    // 提上来的只有三个数，不提 lambda——把回调塞进 state 才是真的绕。
    var week by remember { mutableStateOf<Int?>(null) }
    var todayWeek by remember { mutableStateOf<Int?>(null) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }

    val current = schedule
    val couple = settings.couple
    val coupleOn = couple.showOnTimetable
    val shownPartner = partner?.takeIf { coupleOn }

    Box(Modifier.fillMaxSize()) {
        // 采样源只包页面内容：顶栏和悬浮导航都在它外面，否则材质会采到自己
        Box(Modifier.fillMaxSize().provideBackdrop(backdrop)) {
            Column(Modifier.fillMaxSize().padding(top = headerHeight)) {
                if (current != null && !settings.semesterConfirmed) {
                    // 开学日期还没核对过。猜错的后果不是少一节课，是**整张表偏一周**——
                    // 课程、教室、节次全对，只有周次错，自己很难发现。所以这条提示写足，
                    // 并且点一下就能改掉。别为了"干净"把它去掉。
                    InlineBanner(
                        text = "开学日期没核对过，周次可能整体偏一周",
                        actionLabel = "去核对",
                        onClick = onCheckCurrentWeek,
                        modifier = Modifier.padding(
                            horizontal = CadenceSpacing.Padding.pageX,
                            vertical = CadenceSpacing.Gap.control,
                        ),
                    )
                }
                when {
                    // Loading：先把结构撑起来，数据到了不跳位、不闪
                    current == null -> TimetableSkeleton(bottomInset)

                    current.sessions.isEmpty() -> EmptyState(
                        text = "还没有课程",
                        actionLabel = "去设置添加",
                        onAction = onOpenSettings,
                        modifier = Modifier.padding(top = CadenceSpacing.Gap.section),
                    )

                    else -> TimetableContent(
                        schedule = current,
                        offWeekMode = settings.offWeekMode,
                        partner = shownPartner,
                        coupleColors = shownPartner?.let { CoupleColors(couple) },
                        weekOffset = couple.weekOffset,
                        bottomInset = bottomInset,
                        jumpTo = jumpTo,
                        onJumped = { jumpTo = null },
                        onWeekChange = { shown, today -> week = shown; todayWeek = today },
                    )
                }
            }
        }

        CadencePageHeader(
            title = week?.let { "第 $it 周" } ?: "课表",
            // 定态：这一页没有东西从条后面过，也没有会滚走的大标题
            materialAlpha = { 0f },
            titleFollow = { 1f },
            backdrop = backdrop,
            topInset = topInset,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
            // **永远传一个非空的 actions**，哪怕这一刻里面什么都不画：条靠"有没有按钮"
            // 决定自己是 48 还是 56，而这两个按钮是跟着状态来去的（翻到别的周才有「回到本周」）。
            // 传 null 会让条在 48 和 56 之间跳，整张网格跟着上下弹 8dp。
            actions = {
                // 没连情侣课表就不长这个心，多一个永远关着的开关只会让人以为坏了
                if (partner != null) {
                    CoupleToggle(
                        on = coupleOn,
                        colorIndex = couple.partnerColor,
                        onClick = { scope.launch { graph.settings.setCoupleShown(!coupleOn) } },
                    )
                }
                val shown = week
                val today = todayWeek
                if (shown != null && today != null && shown != today) {
                    BackToTodayAction(onClick = { jumpTo = today })
                }
            },
        )
    }
}

/**
 * 「回到本周」。
 *
 * 这一个是**文字**不是图标：条里另一个操作（情侣课表）有实心/空心一对现成的图形，
 * 「回到本周」没有任何约定俗成的字形，画个日历带勾谁也认不出来。
 * 命中区仍然按 48dp 起算，视觉上只是一行字。
 */
@Composable
private fun BackToTodayAction(onClick: () -> Unit) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    Text(
        "回到本周",
        style = CadenceType.button,
        color = colors.accent.text,
        modifier = Modifier
            .cadenceFocusRing(interaction, CadenceRadius.smallShape)
            .clip(CadenceRadius.smallShape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .defaultMinSize(minWidth = TOUCH_TARGET, minHeight = TOUCH_TARGET)
            .wrapContentSize(Alignment.Center)
            .padding(horizontal = CadenceSpacing.Gap.inline),
    )
}

@Composable
private fun TimetableContent(
    schedule: Schedule,
    offWeekMode: OffWeekMode,
    partner: PartnerSchedule?,
    coupleColors: CoupleColors?,
    weekOffset: Int,
    bottomInset: Dp,
    jumpTo: Int?,
    onJumped: () -> Unit,
    onWeekChange: (shown: Int, today: Int) -> Unit,
) {
    val resolver = remember(schedule) { ActiveSessionResolver(schedule) }
    // 按值记住：同一天里重组拿到的是同一个对象。LocalDate 在 Compose 眼里不稳定、按引用比，
    // 每次 now() 一个新实例，这一层一重组（回到前台时课表会重发一遍），三页网格就得跟着全部重做
    val today = LocalDate.now().let { remember(it) { it } }
    val totalWeeks = resolver.totalWeeks.coerceAtLeast(1)
    val todayWeek = resolver.displayWeekFor(today)

    val pager = rememberPagerState(initialPage = (todayWeek - 1).coerceIn(0, totalWeeks - 1)) { totalWeeks }
    var detailSession by remember { mutableStateOf<EffectiveSession?>(null) }

    // 停稳的那一页：没在滚、并且对齐了。分页器自带的 settledPage 不能用——拖动和松手后的惯性
    // 是两次 scroll，惯性一开始它就换成了 currentPage，惯性还在滑，下一周就开工了。
    // 顶栏的周次也跟它走：currentPage 在手指拖过半页时就变，换标题、长出「回到本周」都会挤进滑动中间那一帧。
    // 页码在 snapshotFlow 里读，**不在组合里读**，否则翻一页整个课表都要重组一遍。
    // 起始是 null：切到课表页时头一帧只做眼前这一周，左右两周等底栏那段颜色过渡走完再做，
    // 别让三周挤在同一帧里、也别卡在动画中间。
    var restingPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pager, todayWeek) {
        snapshotFlow {
            pager.currentPage.takeIf { !pager.isScrollInProgress && pager.currentPageOffsetFraction == 0f }
        }.filterNotNull().collect {
            onWeekChange(it + 1, todayWeek)
            if (restingPage == null) delay(CadenceMotion.IMMEDIATE.toLong())
            restingPage = it
        }
    }

    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        pager.animateScrollToPage((target - 1).coerceIn(0, totalWeeks - 1))
        onJumped()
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
                offWeekMode = offWeekMode,
                partner = partner,
                coupleColors = coupleColors,
                weekOffset = weekOffset,
                bottomInset = bottomInset,
                onSessionClick = { detailSession = it },
            )
        } else {
            Spacer(Modifier.fillMaxSize())
        }
    }

    detailSession?.let { session ->
        CourseDetailSheet(
            session = session,
            schedule = schedule,
            onDismiss = { detailSession = null },
        )
    }
}

/** 数据还没到时的骨架。只画结构，不画内容，也不放转圈——它比 Room 读一次还慢。 */
@Composable
private fun TimetableSkeleton(bottomInset: Dp) {
    val scale = gridScale()
    DayHeaderRow(dates = emptyList(), today = LocalDate.now(), scale = scale, labels = emptyList())
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(cadenceColors.separator.subtle))
    Column(Modifier.fillMaxSize().padding(bottom = bottomInset)) {
        repeat(SKELETON_PERIODS) {
            Box(Modifier.fillMaxWidth().height(CELL_HEIGHT * scale)) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(cadenceColors.separator.subtle),
                )
            }
        }
    }
}

/**
 * 「看不看 TA 的课」就摆在课表页顶栏上，一下点得到。
 *
 * 这个开关设置里也有一份，但真要用它的时刻是正看着课表、想把 TA 的课收掉的时候——
 * 那时还得翻两层设置就等于没有。实心/空心两个心配着颜色一起变，
 * 不让颜色单独承担开关状态。
 */
@Composable
private fun CoupleToggle(on: Boolean, colorIndex: Int, onClick: () -> Unit) {
    val colors = cadenceColors
    CadenceIconButton(
        icon = if (on) DesignR.drawable.ic_cadence_heart else DesignR.drawable.ic_cadence_heart_outline,
        contentDescription = if (on) "正在显示 TA 的课，点一下收起" else "显示 TA 的课",
        onClick = onClick,
        // 亮着时就用设置里 TA 那个颜色，和网格上的块对得上
        tint = if (on) colors.courseColor(colorIndex) else colors.text.tertiary,
    )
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
                    // 今天既有圆点也有颜色，不让颜色单独承担"哪天是今天"
                    if (isToday) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(colors.accent.primary))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        name,
                        style = CadenceType.gridDetail,
                        color = if (isToday) colors.accent.text else colors.text.primary,
                    )
                }
                Text(label ?: dateText.orEmpty(), style = CadenceType.gridTime, color = colors.text.secondary)
            }
        }
    }
}

@Composable
private fun WeekPage(
    resolver: ActiveSessionResolver,
    week: Int,
    today: LocalDate,
    offWeekMode: OffWeekMode,
    partner: PartnerSchedule?,
    coupleColors: CoupleColors?,
    weekOffset: Int,
    bottomInset: Dp,
    onSessionClick: (EffectiveSession) -> Unit,
) {
    val colors = cadenceColors
    val schedule = resolver.schedule
    val dates = resolver.datesOfWeek(week)
    val entries = remember(week, schedule) { resolver.weekGrid(week) }
    val visible = entries.filter { it.activeThisWeek || offWeekMode == OffWeekMode.DIM }
    // 周次对齐在 resolver 里做，这里只管画。对方没填开学日期时它返回空。
    val partnerEntries = remember(week, partner, weekOffset, resolver) {
        partner?.let { resolver.partnerGrid(it, week, weekOffset) }.orEmpty()
    }
    val maxPeriod = schedule.maxPeriod.coerceAtLeast(1)
    val scroll = rememberScrollState()
    val scale = gridScale()

    Column {
        DayHeaderRow(
            dates = dates,
            today = today,
            scale = scale,
            labels = dates.map { resolver.adjustmentOn(it)?.label },
        )

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.separator.subtle))

        Box(Modifier.fillMaxSize()) {
            // 底部留出悬浮条的高度，最后一节课不会被压在底栏下面
            Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = bottomInset)) {
                PeriodColumn(resolver, maxPeriod, scale)
                DAY_NAMES.indices.forEach { index ->
                    val day = DayOfWeek.of(index + 1)
                    DayColumn(
                        modifier = Modifier.weight(1f),
                        mine = visible.filter { it.day == day },
                        theirs = partnerEntries.filter { it.session.dayOfWeek == day },
                        coupleColors = coupleColors,
                        maxPeriod = maxPeriod,
                        scale = scale,
                        onSessionClick = onSessionClick,
                    )
                }
            }
            // 这一周确实没课。网格照画，位置不跳，只在上面写一句。
            // TA 有课就不算空——底下画着粉块却写"本周没有课程"，那是自相矛盾。
            if (visible.isEmpty() && partnerEntries.isEmpty()) {
                Text(
                    "本周没有课程",
                    style = CadenceType.secondary,
                    color = colors.text.tertiary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = CadenceSpacing.space10),
                )
            }
        }
    }
}

/**
 * 节次栏。**上下两个时间夹着节次号**，和兰大自己的课程表一个读法：
 * 只给开始时间的话，课程块的下边缘对应几点全靠猜——一节课 45 分钟、
 * 课间 10 分钟，等高格子里那条边其实落在下一节的开始时间之前。
 */
@Composable
private fun PeriodColumn(resolver: ActiveSessionResolver, maxPeriod: Int, scale: Float) {
    val periods = resolver.schedule.defaultPeriods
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
                Text("$n", style = CadenceType.gridDetail, color = cadenceColors.text.secondary)
                PeriodTime(end)
            }
        }
    }
}

@Composable
private fun PeriodTime(time: LocalTime?) {
    Text(
        time?.format(PERIOD_TIME).orEmpty(),
        style = CadenceType.gridTime,
        color = cadenceColors.text.tertiary,
        textAlign = TextAlign.Center,
    )
}

/** 排车道时只看"占了哪几节"，两边共用一套算法。 */
private data class Span(val key: String, val startPeriod: Int, val endPeriod: Int)

@Composable
private fun DayColumn(
    modifier: Modifier,
    mine: List<WeekGridEntry>,
    theirs: List<PartnerGridEntry>,
    coupleColors: CoupleColors?,
    maxPeriod: Int,
    scale: Float,
    onSessionClick: (EffectiveSession) -> Unit,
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
    val cell = CELL_HEIGHT * scale
    val separator = cadenceColors.separator.subtle

    Box(
        modifier
            .height(cell * maxPeriod)
            // 节次分隔线画在最底层，课程块盖在上面。一次画完，不是一条线一个 Box：
            // 那样一页七列要多出七十多个布局节点，翻到新的一周就得多做七十多份
            .drawBehind {
                val step = cell.toPx()
                val line = Size(size.width, 0.5.dp.toPx())
                for (n in 1 until maxPeriod) drawRect(separator, topLeft = Offset(0f, step * n), size = line)
            },
    ) {
        mine.forEach { entry ->
            CourseBlock(
                session = entry.session,
                active = entry.activeThisWeek,
                colorIndex = coupleColors?.mine ?: entry.session.course.colorIndex,
                lane = myLanes[entry.session.id] ?: LanePosition(0, 1),
                cell = cell,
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
                    onClick = block.covered.firstOrNull()?.let { under -> { onSessionClick(under.session) } },
                )
            }
        }
    }
}

/** 同一时段有多门课（常见于单双周）时并排放，不互相盖住。 */
private data class LanePosition(val index: Int, val total: Int)

private fun assignLanes(spans: List<Span>): Map<String, LanePosition> {
    val sorted = spans.sortedWith(compareBy({ it.startPeriod }, { it.key }))
    val result = mutableMapOf<String, LanePosition>()
    val groups = mutableListOf<MutableList<Span>>()
    for (b in sorted) {
        val group = groups.firstOrNull { g ->
            g.any { it.startPeriod <= b.endPeriod && b.startPeriod <= it.endPeriod }
        }
        if (group == null) groups += mutableListOf(b) else group += b
    }
    for (group in groups) {
        group.forEachIndexed { i, b -> result[b.key] = LanePosition(i, group.size) }
    }
    return result
}

/**
 * TA 的一节课，整格宽，**画在我的课上面**。
 *
 * 撞车时它把我的那节完全盖住，颜色换成「一起上课」那个。被盖住的课并没有丢：
 * 点这一块打开的就是底下我自己那节课的详情（[onClick]）。
 * TA 的课本身没有可改的东西，所以它自己不做成可点。
 */
@Composable
private fun BoxScope.PartnerBlock(
    cover: PartnerCover,
    colorIndex: Int,
    lane: LanePosition,
    cell: Dp,
    onClick: (() -> Unit)?,
) {
    val colors = cadenceColors
    val entry = cover.entry
    val session = entry.session
    val background = colors.courseColor(colorIndex)
    val onBackground = colors.onCourseColor(colorIndex)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = CadenceRadius.smallShape

    val label = buildString {
        append("TA 的课，").append(session.name)
        append("，").append(session.startTime).append(" 到 ").append(session.endTime)
        session.location?.let { append("，").append(it) }
        // 盖住了什么必须念出来：屏幕上那节课这时是看不见的
        cover.covered.firstOrNull()?.let {
            append("，盖住了我的").append(it.session.course.shownName)
            append("，点一下看我的这节课")
        }
    }

    Box(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth(1f / lane.total)
            .laneOffset(lane)
            .offset(y = cell * (entry.startPeriod - 1))
            .height(cell * (entry.endPeriod - entry.startPeriod + 1))
            .padding(CadenceSpacing.gridGap / 2)
            .cadenceFocusRing(
                focused = focused && onClick != null,
                shape = shape,
                colors = colors,
                placement = FocusRingPlacement.Inside,
                onColoredSurface = true,
            )
            .clip(shape)
            .background(background)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 3.dp, vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Column {
            // 课名占满格子里所有能用的行。**不设 maxLines**：格子有 2-4 节高时
            // 下面空着一大片、课名却截成「高等⋯」，那一格就白画了。
            // 谁的课由颜色说，不再在课名前挂「TA · 」——四个字换不来一行课名。
            Text(
                CourseAbbrev.of(session.name),
                style = CadenceType.gridTitle,
                color = onBackground,
                overflow = TextOverflow.Clip,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                Text(
                    CourseAbbrev.place(it),
                    style = CadenceType.gridDetail,
                    color = onBackground,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

@Composable
private fun BoxScope.CourseBlock(
    session: EffectiveSession,
    active: Boolean,
    /** 平时是课程自己的颜色；情侣课表开着时是"我的课"那一个，见 [CoupleColors]。 */
    colorIndex: Int,
    lane: LanePosition,
    cell: Dp,
    onClick: () -> Unit,
) {
    val colors = cadenceColors
    val shape = CadenceRadius.smallShape
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    // 本周实心、非本周空心。只靠颜色深浅区分不够——真机上淡色实心块照样像"这周有课"。
    val background = if (active) {
        colors.courseColor(colorIndex)
    } else {
        colors.dimmedCourseFill(colorIndex)
    }
    val onBackground = if (active) colors.onCourseColor(colorIndex) else colors.text.secondary

    val label = buildString {
        if (!active) append("非本周，")
        append(session.course.shownName)
        append("，第 ").append(session.startPeriod).append("-").append(session.endPeriod).append(" 节")
        session.location?.takeIf { it.isNotBlank() }?.let { append("，").append(it) }
        session.teacher?.takeIf { it.isNotBlank() }?.let { append("，").append(it) }
    }

    Box(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth(1f / lane.total)
            .laneOffset(lane)
            .offset(y = cell * (session.startPeriod - 1))
            .height(cell * session.periodCount)
            .padding(CadenceSpacing.gridGap / 2)
            // 焦点环画在块里面：往外扩会压住相邻两格的课。彩色填充上走双色环，
            // 内圈那道浅色把课程色和外圈分开——单色环压在同色系的块上分不出边界。
            .cadenceFocusRing(
                focused = focused,
                shape = shape,
                colors = colors,
                placement = FocusRingPlacement.Inside,
                onColoredSurface = active,
            )
            .clip(shape)
            .background(background)
            .then(
                if (!active) {
                    Modifier.border(1.dp, colors.dimmedCourseStroke(colorIndex), shape)
                } else {
                    Modifier
                },
            )
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp)
            // **整块只留一个语义节点**：label 已经把课名、节次、地点、教师念全了，块里那两行字
            // 再各算一个节点纯属重复。只要开着任何无障碍服务（ColorOS 自带的 scengine、GKD 这类
            // 跳广告工具都算），滑动时节点树每帧都要重算，一页一百多个节点能占掉一帧的一半。
            // 放在 clickable 后面，按钮角色和点击都还在。
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Column {
            // 网格里写简称，详情页和提醒仍是全名，见 [CourseAbbrev]
            Text(
                CourseAbbrev.of(session.course.shownName),
                style = CadenceType.gridTitle,
                color = onBackground,
                overflow = TextOverflow.Clip,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                Text(
                    CourseAbbrev.place(it),
                    style = CadenceType.gridDetail,
                    color = onBackground,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

/** 把并排的第 n 条推到自己的位置上。 */
private fun Modifier.laneOffset(lane: LanePosition): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(placeable.width * lane.index, 0)
    }
}
