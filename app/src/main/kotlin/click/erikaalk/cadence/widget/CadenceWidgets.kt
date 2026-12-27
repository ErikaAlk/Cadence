package click.erikaalk.cadence.widget

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import click.erikaalk.cadence.MainActivity
import click.erikaalk.cadence.R
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.coloroskit.tokens.CoTokens
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.ClassInterval
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.reminder.canRefreshOnTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 强调色：主题色的文字那一档（设计库 `primaryText`）。
 *
 * Glance 1.2.0 的 `ColorProvider` 只有「单色」和「资源」两个工厂，没有 day/night 版，
 * 所以走颜色资源，深浅由 `values-night` 切。值是设计库 token 的镜像，改一处要改两处。
 */
@SuppressLint("RestrictedApi")
private val accentText = ColorProvider(R.color.widget_accent)

/**
 * 小组件**不许**自己算周次单双周，一律走 [ActiveSessionResolver]。
 */
private suspend fun resolverOf(context: Context): ActiveSessionResolver =
    context.graph.repository.currentResolver()

// ── 刷新 ────────────────────────────────────────────────────

/** 要求刷新的次数，变一次就重新读一遍课表。 */
private val refreshRequests = MutableStateFlow(0)

/** 课表、设置或时间变了，在 `updateAll` 之前调，两个小组件都会重新读数据。 */
fun requestWidgetReload() {
    refreshRequests.update { it + 1 }
}

/**
 * 小组件当前该画的数据。Glance 画完之后会话还会留几十秒，这期间 `updateAll` 只重组、
 * 不重跑 `provideGlance`，所以数据要在组合里跟着 [refreshRequests] 重新读。
 * [first] 是会话开始时读的，[firstRequest] 是读它之前的刷新次数。
 */
@androidx.compose.runtime.Composable
private fun <T> latest(first: T, firstRequest: Int, load: suspend () -> T): T {
    val request by refreshRequests.collectAsState()
    val data by produceState(first, request) {
        if (request != firstRequest) value = load()
    }
    return data
}

// ── 下一节课 ────────────────────────────────────────────────

private class NextClassContent(
    val next: ClassInterval?,
    val current: ClassInterval?,
    val tomorrow: Boolean,
    val countdown: RemoteViews?,
)

class NextClassWidget : GlanceAppWidget() {
    private suspend fun load(context: Context): NextClassContent {
        val resolver = resolverOf(context)
        val now = ZonedDateTime.now()
        val instant = now.toInstant()
        // 今天的课上完了（或者本来就没课）就看明天
        val (day, classes) = resolver.agendaAt(now)
        val tomorrow = day != now.toLocalDate()
        val next = classes.firstOrNull { it.start > instant }
        val current = classes.firstOrNull { it.start <= instant && instant < it.end }
        // 倒计时走到上课那一刻要换成下一节，靠准点的提醒闹钟来刷新；没有它就只写上课时间
        val countdown = next?.takeIf { !tomorrow }
            ?.takeIf { context.graph.settings.current().canRefreshOnTime(context.graph.reminders.canScheduleExact()) }
            ?.let { countdownViews(context, it.start) }
        return NextClassContent(next, current, tomorrow, countdown)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val request = refreshRequests.value
        val first = load(context)

        provideContent {
            val content = latest(first, request) { load(context) }
            val next = content.next
            val current = content.current
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(CoTokens.Radius.xl)
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    when {
                        content.tomorrow && next != null -> ClassLine(next, prefix = "明天")
                        content.tomorrow -> Placeholder("明天无课程")
                        next != null -> ClassLine(next, prefix = null, countdown = content.countdown)
                        current != null -> ClassLine(current, prefix = "进行中")
                    }
                }
            }
        }
    }
}

/** 到 [start] 的倒计时。系统自己走时，小组件不刷新它也准。 */
private fun countdownViews(context: Context, start: Instant): RemoteViews {
    val startMillis = start.toEpochMilli()
    val base = SystemClock.elapsedRealtime() + startMillis - System.currentTimeMillis()
    return RemoteViews(context.packageName, R.layout.widget_countdown).apply {
        setChronometer(R.id.widget_countdown, base, "还有 %s", true)
    }
}

@androidx.compose.runtime.Composable
private fun ClassLine(target: ClassInterval, prefix: String?, countdown: RemoteViews? = null) {
    Column {
        if (prefix != null) {
            Text(
                prefix,
                style = TextStyle(color = accentText, fontSize = CadenceType.caption.fontSize),
            )
        }
        Text(
            target.lesson.course.shownName,
            maxLines = 1,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = CadenceType.body.fontSize,
                fontWeight = FontWeight.Medium,
            ),
        )
        Spacer(GlanceModifier.height(2.dp()))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                target.start.atZone(ZoneId.systemDefault()).format(TIME),
                style = TextStyle(
                    color = accentText,
                    fontSize = CadenceType.secondary.fontSize,
                    fontWeight = FontWeight.Medium,
                ),
            )
            target.lesson.session.location?.takeIf { it.isNotBlank() }?.let {
                Spacer(GlanceModifier.width(6.dp()))
                Text(
                    it,
                    maxLines = 1,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = CadenceType.secondary.fontSize,
                    ),
                )
            }
        }
        if (countdown != null) AndroidRemoteViews(countdown)
    }
}

@androidx.compose.runtime.Composable
private fun Placeholder(text: String) {
    Text(
        text,
        style = TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = CadenceType.secondary.fontSize,
        ),
    )
}

/** 首个小组件加入或最后一个移除时，重新核对上课和下课的刷新需求。 */
abstract class ScheduleWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) = reschedule(context)

    override fun onDisabled(context: Context) = reschedule(context)

    private fun reschedule(context: Context) {
        val pending = goAsync()
        val graph = context.graph
        graph.scope.launch {
            try {
                graph.bootstrap()
                graph.reminders.reschedule()
            } finally {
                pending.finish()
            }
        }
    }
}

class NextClassWidgetReceiver : ScheduleWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextClassWidget()
}

// ── 今日课程 ────────────────────────────────────────────────

private class TodayContent(
    val now: ZonedDateTime,
    val day: LocalDate,
    val week: Int?,
    val classes: List<ClassInterval>,
) {
    val tomorrow: Boolean get() = day != now.toLocalDate()
}

class TodayWidget : GlanceAppWidget() {
    private suspend fun load(context: Context): TodayContent {
        val resolver = resolverOf(context)
        val now = ZonedDateTime.now()
        // 今天的课上完了（或者本来就没课）就换成明天的
        val (day, classes) = resolver.agendaAt(now, MAX_ROWS)
        return TodayContent(now, day, resolver.teachingWeekOf(day), classes)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val request = refreshRequests.value
        val first = load(context)

        provideContent {
            val content = latest(first, request) { load(context) }
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(CoTokens.Radius.xl)
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    Text(
                        buildString {
                            if (content.tomorrow) append("明天 · ")
                            append(DAY_NAMES[content.day.dayOfWeek.value - 1])
                            content.week?.let { append(" · 第 ").append(it).append(" 周") }
                        },
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = CadenceType.caption.fontSize,
                        ),
                    )
                    Spacer(GlanceModifier.height(6.dp()))
                    if (content.classes.isEmpty()) {
                        Placeholder("无课程")
                    } else {
                        content.classes.forEach { item ->
                            Row(
                                GlanceModifier.padding(bottom = 4.dp()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.start.atZone(content.now.zone).format(TIME),
                                    style = TextStyle(
                                        color = if (item.end <= content.now.toInstant()) {
                                            GlanceTheme.colors.onSurfaceVariant
                                        } else {
                                            accentText
                                        },
                                        fontSize = CadenceType.caption.fontSize,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                )
                                Spacer(GlanceModifier.width(8.dp()))
                                Text(
                                    item.lesson.course.shownName,
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = CadenceType.secondary.fontSize,
                                    ),
                                )
                                item.lesson.session.location?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(GlanceModifier.width(6.dp()))
                                    Text(
                                        it,
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = GlanceTheme.colors.onSurfaceVariant,
                                            fontSize = CadenceType.caption.fontSize,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val MAX_ROWS = 6
    }
}

class TodayWidgetReceiver : ScheduleWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

private fun Int.dp() = androidx.compose.ui.unit.Dp(this.toFloat())
