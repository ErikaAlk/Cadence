package click.erikaalk.cadence.ui.timetable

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.component.EmptyState
import click.erikaalk.cadence.designsystem.component.InlineBanner
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.WeekGridEntry
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.ui.detail.CourseDetailSheet
import click.erikaalk.cadence.ui.settings.CurrentWeekDialog
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Android 的触控下限。 */
private val TOUCH_TARGET = 48.dp

private val CELL_HEIGHT = 56.dp
private val PERIOD_COLUMN_WIDTH = 36.dp
private val DAY_HEADER_HEIGHT = 44.dp

/** 还不知道作息有几节时，骨架先按这个数画格子。 */
private const val SKELETON_PERIODS = 12

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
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
 */
@Composable
fun TimetableScreen(topInset: Dp, bottomInset: Dp, onOpenSettings: () -> Unit) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors

    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)
    val settings by graph.settings.settings
        .collectAsStateWithLifecycle(initialValue = CadenceSettings())

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .padding(top = topInset),
    ) {
        val current = schedule
        when {
            // Loading：先把结构撑起来，数据到了不跳位、不闪
            current == null -> TimetableSkeleton(bottomInset)

            current.sessions.isEmpty() -> {
                WeekHeader(week = null, dates = emptyList(), showBackToToday = false, onBackToToday = {})
                EmptyState(
                    text = "还没有课程",
                    actionLabel = "去设置添加",
                    onAction = onOpenSettings,
                    modifier = Modifier.padding(top = CadenceSpacing.Gap.section),
                )
            }

            else -> TimetableContent(
                schedule = current,
                offWeekMode = settings.offWeekMode,
                semesterConfirmed = settings.semesterConfirmed,
                bottomInset = bottomInset,
            )
        }
    }
}

@Composable
private fun TimetableContent(
    schedule: Schedule,
    offWeekMode: OffWeekMode,
    semesterConfirmed: Boolean,
    bottomInset: Dp,
) {
    val resolver = remember(schedule) { ActiveSessionResolver(schedule) }
    val today = LocalDate.now()
    val totalWeeks = resolver.totalWeeks.coerceAtLeast(1)
    val todayWeek = resolver.displayWeekFor(today)

    val pager = rememberPagerState(initialPage = (todayWeek - 1).coerceIn(0, totalWeeks - 1)) { totalWeeks }
    var detailSession by remember { mutableStateOf<EffectiveSession?>(null) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }
    var askCurrentWeek by remember { mutableStateOf(false) }

    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        pager.animateScrollToPage((target - 1).coerceIn(0, totalWeeks - 1))
        jumpTo = null
    }

    WeekHeader(
        week = pager.currentPage + 1,
        dates = resolver.datesOfWeek(pager.currentPage + 1),
        showBackToToday = pager.currentPage + 1 != todayWeek,
        onBackToToday = { jumpTo = todayWeek },
    )

    if (!semesterConfirmed) {
        // 开学日期还没核对过。猜错的后果不是少一节课，是**整张表偏一周**——
        // 课程、教室、节次全对，只有周次错，自己很难发现。所以这条提示写足，
        // 并且点一下就能改掉。别为了"干净"把它去掉。
        InlineBanner(
            text = "开学日期没核对过，周次可能整体偏一周",
            actionLabel = "去核对",
            onClick = { askCurrentWeek = true },
            modifier = Modifier.padding(horizontal = CadenceSpacing.Padding.pageX),
        )
    }

    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
        WeekPage(
            resolver = resolver,
            week = page + 1,
            today = today,
            offWeekMode = offWeekMode,
            bottomInset = bottomInset,
            onSessionClick = { detailSession = it },
        )
    }

    if (askCurrentWeek) {
        CurrentWeekDialog(onDismiss = { askCurrentWeek = false })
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
    WeekHeader(week = null, dates = emptyList(), showBackToToday = false, onBackToToday = {})
    DayHeaderRow(dates = emptyList(), today = LocalDate.now(), scale = scale)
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

@Composable
private fun WeekHeader(
    week: Int?,
    dates: List<LocalDate>,
    showBackToToday: Boolean,
    onBackToToday: () -> Unit,
) {
    val colors = cadenceColors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                horizontal = CadenceSpacing.Padding.pageX,
                vertical = CadenceSpacing.Gap.control,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                if (week != null) "第 $week 周" else "课表",
                style = CadenceType.pageTitle,
                color = colors.text.primary,
            )
            if (dates.isNotEmpty()) {
                Text(
                    dates.first().format(MONTH_DAY) + " - " + dates.last().format(MONTH_DAY),
                    style = CadenceType.secondary,
                    color = colors.text.secondary,
                )
            }
        }
        if (showBackToToday) {
            Text(
                "回到本周",
                style = CadenceType.button,
                color = colors.accent.text,
                modifier = Modifier
                    .clip(CadenceRadius.smallShape)
                    .clickable(role = Role.Button, onClick = onBackToToday)
                    // 命中区不小于 48dp，视觉上仍然只是一行字
                    .defaultMinSize(minWidth = TOUCH_TARGET, minHeight = TOUCH_TARGET)
                    .wrapContentSize(Alignment.Center)
                    .padding(horizontal = CadenceSpacing.Gap.inline),
            )
        }
    }
}

@Composable
private fun DayHeaderRow(dates: List<LocalDate>, today: LocalDate, scale: Float) {
    val colors = cadenceColors
    Row(Modifier.fillMaxWidth().height(DAY_HEADER_HEIGHT * scale)) {
        Spacer(Modifier.width(PERIOD_COLUMN_WIDTH * scale))
        DAY_NAMES.forEachIndexed { index, name ->
            val date = dates.getOrNull(index)
            val isToday = date == today
            Column(
                Modifier.weight(1f).fillMaxHeight(),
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
                Text(
                    date?.format(MONTH_DAY).orEmpty(),
                    style = CadenceType.gridTime,
                    color = colors.text.secondary,
                )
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
    bottomInset: Dp,
    onSessionClick: (EffectiveSession) -> Unit,
) {
    val colors = cadenceColors
    val schedule = resolver.schedule
    val dates = resolver.datesOfWeek(week)
    val entries = remember(week, schedule) { resolver.weekGrid(week) }
    val visible = entries.filter { it.activeThisWeek || offWeekMode == OffWeekMode.DIM }
    val maxPeriod = schedule.maxPeriod.coerceAtLeast(1)
    val scroll = rememberScrollState()
    val scale = gridScale()

    Column {
        DayHeaderRow(dates = dates, today = today, scale = scale)

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.separator.subtle))

        Box(Modifier.fillMaxSize()) {
            // 底部留出悬浮条的高度，最后一节课不会被压在底栏下面
            Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = bottomInset)) {
                PeriodColumn(resolver, maxPeriod, scale)
                DAY_NAMES.indices.forEach { index ->
                    val day = DayOfWeek.of(index + 1)
                    DayColumn(
                        modifier = Modifier.weight(1f),
                        entries = visible.filter { it.session.dayOfWeek == day },
                        maxPeriod = maxPeriod,
                        scale = scale,
                        onSessionClick = onSessionClick,
                    )
                }
            }
            // 这一周确实没课。网格照画，位置不跳，只在上面写一句。
            if (visible.isEmpty()) {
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
            Column(
                Modifier.height(CELL_HEIGHT * scale).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                PeriodTime(periods.startOf(n))
                Text("$n", style = CadenceType.gridDetail, color = cadenceColors.text.secondary)
                PeriodTime(periods.endOf(n))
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

@Composable
private fun DayColumn(
    modifier: Modifier,
    entries: List<WeekGridEntry>,
    maxPeriod: Int,
    scale: Float,
    onSessionClick: (EffectiveSession) -> Unit,
) {
    val lanes = remember(entries) { assignLanes(entries.map { it.session }) }
    val cell = CELL_HEIGHT * scale
    Box(modifier.height(cell * maxPeriod)) {
        // 节次分隔线画在最底层，课程块盖在上面
        (1 until maxPeriod).forEach { n ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .offset(y = cell * n)
                    .background(cadenceColors.separator.subtle),
            )
        }
        entries.forEach { entry ->
            CourseBlock(
                session = entry.session,
                active = entry.activeThisWeek,
                lane = lanes[entry.session.id] ?: LanePosition(0, 1),
                cell = cell,
                onClick = { onSessionClick(entry.session) },
            )
        }
    }
}

/** 同一时段有多门课（常见于单双周）时并排放，不互相盖住。 */
private data class LanePosition(val index: Int, val total: Int)

private fun assignLanes(sessions: List<EffectiveSession>): Map<String, LanePosition> {
    val sorted = sessions.sortedWith(compareBy({ it.startPeriod }, { it.id }))
    val result = mutableMapOf<String, LanePosition>()
    val groups = mutableListOf<MutableList<EffectiveSession>>()
    for (s in sorted) {
        val group = groups.firstOrNull { g ->
            g.any { it.startPeriod <= s.endPeriod && s.startPeriod <= it.endPeriod }
        }
        if (group == null) groups += mutableListOf(s) else group += s
    }
    for (group in groups) {
        group.forEachIndexed { i, s -> result[s.id] = LanePosition(i, group.size) }
    }
    return result
}

@Composable
private fun BoxScope.CourseBlock(
    session: EffectiveSession,
    active: Boolean,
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
        colors.courseColor(session.course.colorIndex)
    } else {
        colors.dimmedCourseFill(session.course.colorIndex)
    }
    val onBackground = if (active) colors.onCourseColor(session.course.colorIndex) else colors.text.secondary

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
            .clip(shape)
            .background(background)
            .then(
                when {
                    focused -> Modifier.border(2.dp, colors.accent.focus, shape)
                    !active -> Modifier.border(1.dp, colors.dimmedCourseStroke(session.course.colorIndex), shape)
                    else -> Modifier
                },
            )
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        Column {
            Text(
                session.course.shownName,
                style = CadenceType.gridTitle,
                color = onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = CadenceType.gridDetail,
                    color = onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
