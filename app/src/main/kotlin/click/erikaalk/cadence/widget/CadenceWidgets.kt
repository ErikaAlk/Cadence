package click.erikaalk.cadence.widget

import android.content.Context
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
import click.erikaalk.cadence.R
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.ScheduledClass
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.reminder.remainingText
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 强调色。走 `accent.text` 这个角色——小组件底色跟随系统，深浅两套都得能读，
 * 而 `accent.primary` 是填充色，压在浅色底上只有 3.06:1。
 *
 * Glance 1.2.0 的 `ColorProvider` 只有「单色」和「资源」两个工厂，没有 day/night 版，
 * 所以走颜色资源，深浅由 `values-night` 切。值是 CadencePalette 的镜像，改一处要改两处。
 */
private val accentText = ColorProvider(R.color.cadence_widget_accent)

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
        // 今天的课上完了（或者本来就没课）就看明天
        val day = resolver.agendaDayAt(now)
        val tomorrow = day != now.toLocalDate()
        val classes = resolver.classesOn(day)
        val next = classes.firstOrNull { it.start.isAfter(now) }
        val current = classes.firstOrNull { it.isRunningAt(now) }

        provideContent {
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(CadenceRadius.large)
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    when {
                        tomorrow && next != null -> ClassLine(next, now, prefix = "明天")
                        tomorrow -> Placeholder("明天无课程")
                        next != null -> ClassLine(next, now, prefix = null)
                        current != null -> ClassLine(current, now, prefix = "进行中")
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
                style = TextStyle(color = accentText, fontSize = CadenceType.caption.fontSize),
            )
        }
        Text(
            target.course.shownName,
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
                target.start.format(TIME),
                style = TextStyle(
                    color = accentText,
                    fontSize = CadenceType.secondary.fontSize,
                    fontWeight = FontWeight.Medium,
                ),
            )
            target.session.location?.takeIf { it.isNotBlank() }?.let {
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
        if (prefix == null) {
            Text(
                remainingText(now, target.start),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = CadenceType.caption.fontSize,
                ),
            )
        }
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

class NextClassWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextClassWidget()
}

// ── 今日课程 ────────────────────────────────────────────────

class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val resolver = resolverOf(context)
        val now = LocalDateTime.now()
        // 今天的课上完了（或者本来就没课）就换成明天的
        val day = resolver.agendaDayAt(now)
        val tomorrow = day != now.toLocalDate()
        val week = resolver.teachingWeekOf(day)
        val classes = resolver.classesOn(day)

        provideContent {
            GlanceTheme {
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(CadenceRadius.large)
                        .padding(12.dp())
                        .clickable(actionStartActivity<MainActivity>()),
                ) {
                    Text(
                        buildString {
                            if (tomorrow) append("明天 · ")
                            append(DAY_NAMES[day.dayOfWeek.value - 1])
                            if (week != null) append(" · 第 ").append(week).append(" 周")
                        },
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = CadenceType.caption.fontSize,
                        ),
                    )
                    Spacer(GlanceModifier.height(6.dp()))
                    if (classes.isEmpty()) {
                        Placeholder("无课程")
                    } else {
                        classes.take(MAX_ROWS).forEach { item ->
                            Row(
                                GlanceModifier.padding(bottom = 4.dp()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.start.format(TIME),
                                    style = TextStyle(
                                        // 上过的课退到次级灰，不是只靠颜色——它同时排在更早的位置
                                        color = if (item.end.isBefore(now)) {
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
                                    item.course.shownName,
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = CadenceType.secondary.fontSize,
                                    ),
                                )
                                item.session.location?.takeIf { it.isNotBlank() }?.let {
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

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

private fun Int.dp() = androidx.compose.ui.unit.Dp(this.toFloat())
