package click.erikaalk.cadence.widget

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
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
import click.erikaalk.cadence.designsystem.CadenceHex
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.ScheduledClass
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.reminder.remainingText
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

// 这一支蓝在浅色与深色小组件底上对比度都过得去（3.9 / 4.4）
private val accent = ColorProvider(Color(CadenceHex.ACCENT_DARK))

/**
 * 小组件**不许**自己算周次单双周，一律走 [ActiveSessionResolver]。
 */
private suspend fun resolverOf(context: Context): ActiveSessionResolver =
    context.graph.repository.currentResolver()

// ── 下一节课 ────────────────────────────────────────────────

class NextClassWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val resolver = resolverOf(context)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val todayClasses = resolver.classesOn(today)
        val next = todayClasses.firstOrNull { it.start.isAfter(now) }
        val current = todayClasses.firstOrNull { it.isRunningAt(now) }

        provideContent {
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(16.dp())
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    when {
                        next != null -> ClassLine(next, now, prefix = null)
                        current != null -> ClassLine(current, now, prefix = "进行中")
                        todayClasses.isEmpty() -> Placeholder("今天没课")
                        else -> Placeholder("今天课程结束")
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun ClassLine(target: ScheduledClass, now: LocalDateTime, prefix: String?) {
    Column {
        if (prefix != null) {
            Text(
                prefix,
                style = TextStyle(color = accent, fontSize = 11.sp),
            )
        }
        Text(
            target.course.shownName,
            maxLines = 1,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
        Spacer(GlanceModifier.height(2.dp()))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                target.start.format(TIME),
                style = TextStyle(color = accent, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
            target.session.location?.takeIf { it.isNotBlank() }?.let {
                Spacer(GlanceModifier.width(6.dp()))
                Text(
                    it,
                    maxLines = 1,
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                )
            }
        }
        if (prefix == null) {
            Text(
                remainingText(now, target.start),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun Placeholder(text: String) {
    Text(
        text,
        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
    )
}

class NextClassWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextClassWidget()
}

// ── 今日课程 ────────────────────────────────────────────────

class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val resolver = resolverOf(context)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val week = resolver.teachingWeekOf(today)
        val classes = resolver.classesOn(today)

        provideContent {
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(16.dp())
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    Text(
                        buildString {
                            append(DAY_NAMES[today.dayOfWeek.value - 1])
                            if (week != null) append(" · 第 ").append(week).append(" 周")
                        },
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 11.sp,
                        ),
                    )
                    Spacer(GlanceModifier.height(6.dp()))
                    if (classes.isEmpty()) {
                        Placeholder("今天没课")
                    } else {
                        classes.take(MAX_ROWS).forEach { item ->
                            Row(
                                GlanceModifier.padding(bottom = 4.dp()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.start.format(TIME),
                                    style = TextStyle(
                                        color = if (item.end.isBefore(now)) {
                                            GlanceTheme.colors.onSurfaceVariant
                                        } else {
                                            accent
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                )
                                Spacer(GlanceModifier.width(8.dp()))
                                Text(
                                    item.course.shownName,
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = 13.sp,
                                    ),
                                )
                                item.session.location?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(GlanceModifier.width(6.dp()))
                                    Text(
                                        it,
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = GlanceTheme.colors.onSurfaceVariant,
                                            fontSize = 12.sp,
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

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

private fun Int.dp() = androidx.compose.ui.unit.Dp(this.toFloat())
