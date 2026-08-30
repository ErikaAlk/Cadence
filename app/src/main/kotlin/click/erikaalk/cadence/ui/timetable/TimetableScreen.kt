package click.erikaalk.cadence.ui.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import click.erikaalk.cadence.data.CadenceSettings
import click.erikaalk.cadence.data.OffWeekMode
import click.erikaalk.cadence.designsystem.CadenceShape
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.WeekGridEntry
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.ui.detail.CourseDetailSheet
import click.erikaalk.cadence.ui.settings.CurrentWeekDialog
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val CELL_HEIGHT = 56.dp
private val PERIOD_COLUMN_WIDTH = 32.dp
private val DAY_HEADER_HEIGHT = 44.dp

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd")
private val PERIOD_TIME = DateTimeFormatter.ofPattern("HH:mm")
private val PERIOD_TIME_STYLE =
    CadenceType.blockDetail.copy(fontSize = 9.sp, lineHeight = 11.sp)

/**
 * 课表页。整页优先给课程，不放统计、不放天气。
 */
@Composable
fun TimetableScreen(topInset: Dp, bottomInset: Dp) {
    val graph = LocalContext.current.graph
    val colors = cadenceColors

    val schedule by graph.repository.observeSchedule().collectAsStateWithLifecycle(initialValue = null)
    val settings by graph.settings.settings
        .collectAsStateWithLifecycle(initialValue = CadenceSettings())
    val offWeekMode = settings.offWeekMode

    val current = schedule ?: return
    val resolver = remember(current) { ActiveSessionResolver(current) }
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

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(top = topInset),
    ) {
        WeekHeader(
            week = pager.currentPage + 1,
            dates = resolver.datesOfWeek(pager.currentPage + 1),
            showBackToToday = pager.currentPage + 1 != todayWeek,
            onBackToToday = { jumpTo = todayWeek },
        )

        if (!settings.semesterConfirmed) {
            UnconfirmedSemesterBar(onClick = { askCurrentWeek = true })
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
    }

    if (askCurrentWeek) {
        CurrentWeekDialog(onDismiss = { askCurrentWeek = false })
    }

    detailSession?.let { session ->
        CourseDetailSheet(
            session = session,
            schedule = current,
            onDismiss = { detailSession = null },
        )
    }
}

/**
 * 开学日期还没核对过。
 *
 * 猜错的后果不是少一节课，是**整张表偏一周**——课程、教室、节次全对，
 * 只有周次错，自己很难发现。所以这条提示写足，并且点一下就能改掉。
 */
@Composable
private fun UnconfirmedSemesterBar(onClick: () -> Unit) {
    val colors = cadenceColors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = CadenceSpacing.l)
            .clip(RoundedCornerShape(CadenceShape.control))
            .background(colors.accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = CadenceSpacing.m, vertical = CadenceSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "开学日期没核对过，周次可能整体偏一周",
            style = CadenceType.footnote,
            color = colors.label,
            modifier = Modifier.weight(1f),
        )
        Text("去核对", style = CadenceType.footnote, color = colors.accent)
    }
}

@Composable
private fun WeekHeader(
    week: Int,
    dates: List<LocalDate>,
    showBackToToday: Boolean,
    onBackToToday: () -> Unit,
) {
    val colors = cadenceColors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = CadenceSpacing.l, vertical = CadenceSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text("第 $week 周", style = CadenceType.pageTitle, color = colors.label)
            if (dates.isNotEmpty()) {
                Text(
                    dates.first().format(MONTH_DAY) + " - " + dates.last().format(MONTH_DAY),
                    style = CadenceType.secondary,
                    color = colors.labelSecondary,
                )
            }
        }
        if (showBackToToday) {
            Text(
                "回到本周",
                style = CadenceType.body,
                color = colors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(CadenceShape.control))
                    .clickable(onClick = onBackToToday)
                    .padding(horizontal = CadenceSpacing.s, vertical = CadenceSpacing.xs),
            )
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

    Column {
        Row(Modifier.fillMaxWidth().height(DAY_HEADER_HEIGHT)) {
            Spacer(Modifier.width(PERIOD_COLUMN_WIDTH))
            DAY_NAMES.forEachIndexed { index, name ->
                val date = dates.getOrNull(index)
                val isToday = date == today
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isToday) {
                            Box(Modifier.size(4.dp).clip(CircleShape).background(colors.accent))
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            name,
                            style = CadenceType.footnote,
                            color = if (isToday) colors.accent else colors.label,
                        )
                    }
                    Text(
                        date?.format(MONTH_DAY).orEmpty(),
                        style = CadenceType.blockDetail,
                        color = colors.labelSecondary,
                    )
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.separator))

        // 底部留出悬浮条的高度，最后一节课不会被压在底栏下面
        Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = bottomInset)) {
            PeriodColumn(resolver, maxPeriod)
            DAY_NAMES.indices.forEach { index ->
                val day = DayOfWeek.of(index + 1)
                DayColumn(
                    modifier = Modifier.weight(1f),
                    entries = visible.filter { it.session.dayOfWeek == day },
                    maxPeriod = maxPeriod,
                    onSessionClick = onSessionClick,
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
private fun PeriodColumn(resolver: ActiveSessionResolver, maxPeriod: Int) {
    val periods = resolver.schedule.defaultPeriods
    Column(Modifier.width(PERIOD_COLUMN_WIDTH)) {
        (1..maxPeriod).forEach { n ->
            Column(
                Modifier.height(CELL_HEIGHT).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                PeriodTime(periods.startOf(n))
                Text("$n", style = CadenceType.body, color = cadenceColors.labelSecondary)
                PeriodTime(periods.endOf(n))
            }
        }
    }
}

@Composable
private fun PeriodTime(time: LocalTime?) {
    Text(
        time?.format(PERIOD_TIME).orEmpty(),
        style = PERIOD_TIME_STYLE,
        color = cadenceColors.labelTertiary,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun DayColumn(
    modifier: Modifier,
    entries: List<WeekGridEntry>,
    maxPeriod: Int,
    onSessionClick: (EffectiveSession) -> Unit,
) {
    val lanes = remember(entries) { assignLanes(entries.map { it.session }) }
    Box(modifier.height(CELL_HEIGHT * maxPeriod)) {
        // 节次分隔线画在最底层，课程块盖在上面
        (1 until maxPeriod).forEach { n ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .offset(y = CELL_HEIGHT * n)
                    .background(cadenceColors.separator),
            )
        }
        entries.forEach { entry ->
            CourseBlock(
                session = entry.session,
                active = entry.activeThisWeek,
                lane = lanes[entry.session.id] ?: LanePosition(0, 1),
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
    onClick: () -> Unit,
) {
    val colors = cadenceColors
    val shape = RoundedCornerShape(CadenceShape.control)
    // 本周实心、非本周空心。只靠颜色深浅区分不够——真机上淡色实心块照样像"这周有课"。
    val background = if (active) {
        colors.courseColor(session.course.colorIndex)
    } else {
        colors.dimmedCourseFill(session.course.colorIndex)
    }
    val onBackground = if (active) colors.onCourseColor(session.course.colorIndex) else colors.labelSecondary

    Box(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth(1f / lane.total)
            .laneOffset(lane)
            .offset(y = CELL_HEIGHT * (session.startPeriod - 1))
            .height(CELL_HEIGHT * session.periodCount)
            .padding(CadenceSpacing.gridGap / 2)
            .clip(shape)
            .background(background)
            .then(
                if (active) Modifier
                else Modifier.border(1.dp, colors.dimmedCourseStroke(session.course.colorIndex), shape),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        Column {
            Text(
                session.course.shownName,
                style = CadenceType.blockTitle,
                color = onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            session.location?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = CadenceType.blockDetail,
                    color = onBackground.copy(alpha = 0.8f),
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
