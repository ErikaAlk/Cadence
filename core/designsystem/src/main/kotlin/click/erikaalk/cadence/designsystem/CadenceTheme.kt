package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 间距走 8dp 网格；课程块之间 2dp 是密度例外，仅此一处。
 */
object CadenceSpacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** 课程块之间的缝。 */
    val gridGap = 2.dp
}

object CadenceShape {
    val control = 6.dp
    val container = 10.dp
}

/**
 * 字号档位。数值来自 docs/设计规范.md，别在页面里写死 sp。
 */
object CadenceType {
    val pageTitle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    val sectionTitle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal)
    val bodyEmphasis = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val secondary = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal)
    val footnote = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal)
    val blockTitle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 13.sp)
    val blockDetail = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Normal, lineHeight = 12.sp)
    val bigNumber = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
}

private val cadenceTypography = Typography(
    titleLarge = CadenceType.pageTitle,
    titleMedium = CadenceType.sectionTitle,
    bodyLarge = CadenceType.body,
    bodyMedium = CadenceType.body,
    bodySmall = CadenceType.secondary,
    labelSmall = CadenceType.footnote,
)

@Composable
fun CadenceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) darkCadenceColors() else lightCadenceColors()
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            background = colors.background,
            onBackground = colors.label,
            surface = colors.surface,
            onSurface = colors.label,
            surfaceVariant = colors.fill,
            onSurfaceVariant = colors.labelSecondary,
            error = colors.destructive,
            outline = colors.separator,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            background = colors.background,
            onBackground = colors.label,
            surface = colors.surface,
            onSurface = colors.label,
            surfaceVariant = colors.fill,
            onSurfaceVariant = colors.labelSecondary,
            error = colors.destructive,
            outline = colors.separator,
        )
    }

    CompositionLocalProvider(
        LocalCadenceColors provides colors,
        LocalContentColor provides colors.label,
    ) {
        MaterialTheme(colorScheme = scheme, typography = cadenceTypography, content = content)
    }
}

/** 取当前主题色板。 */
val cadenceColors: CadenceColors
    @Composable @ReadOnlyComposable get() = LocalCadenceColors.current
