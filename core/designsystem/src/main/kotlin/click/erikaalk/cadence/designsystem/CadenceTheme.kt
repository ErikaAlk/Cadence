package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 这套主题对齐的全局设计规范版本。
 *
 * 全局 10.1 要求每个项目记录它，并且**同一设备上的跨项目视觉对比只在版本一致时验收**。
 * 改主题前先确认 `~\.claude\DESIGN.md` 顶上的版本号还是这个值，
 * 变了就整套重新过一遍色板、字号和材质，别只挑眼前这一处改。
 */
const val CADENCE_DESIGN_SYSTEM_REVISION = "2026.09.05-material-contract"

/**
 * 主题入口。颜色、字号、间距、圆角、材质、动效六组 Token 都从这里进 Composition，
 * 业务组件只消费语义角色，不散写十六进制、sp、dp 和动画时长。
 *
 * Light 与 Dark 是[两套独立映射][lightCadenceColors]，不是反色。
 */
@Composable
fun CadenceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = remember(darkTheme) { if (darkTheme) darkCadenceColors() else lightCadenceColors() }
    val context = LocalContext.current
    val reducedMotion = remember(context) { reducedMotionOf(context) }

    CompositionLocalProvider(
        LocalCadenceColors provides colors,
        LocalReducedMotion provides reducedMotion,
        LocalContentColor provides colors.text.primary,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialScheme(),
            typography = cadenceTypography,
            content = content,
        )
    }
}

/** 取当前主题色板。 */
val cadenceColors: CadenceColors
    @Composable @ReadOnlyComposable get() = LocalCadenceColors.current

/**
 * 把语义角色桥接到 Material3，让 AlertDialog、ModalBottomSheet、Switch、
 * OutlinedTextField、Snackbar 这些原生控件直接落在我们的色板上。
 *
 * 优先用框架原生控件加语义主题映射，不重造基础交互。
 */
private fun CadenceColors.toMaterialScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        // primary 在 Material3 里同时充当"填充色"和"强调文字色"。这里指向 accent.text：
        // TextButton、光标、聚焦边框这些默认拿 primary 当前景色，用 accent.primary
        // 在浅色 canvas 上只有 3.06:1，不够正文 AA。需要填充时由调用方显式传 accent.primary。
        primary = accent.text,
        onPrimary = text.inverse,
        primaryContainer = accent.subtle,
        onPrimaryContainer = accent.text,

        background = canvas,
        onBackground = text.primary,

        // Dialog / Sheet 这些浮层走 surface 系列，所以指到 surfaceElevated
        surface = surfaceElevated,
        onSurface = text.primary,
        surfaceVariant = fill.control,
        onSurfaceVariant = text.secondary,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = surface,
        surfaceContainer = surfaceElevated,
        surfaceContainerHigh = surfaceElevated,
        surfaceContainerHighest = surfaceElevated,

        error = semantic.error.text,
        onError = semantic.error.onSolid,
        errorContainer = semantic.error.subtle,
        onErrorContainer = semantic.error.text,

        // outline 是原生控件的**边界**（OutlinedTextField 的框就是它），
        // 按全局 2.1 至少 3:1，所以指到 border 而不是 separator.strong——
        // 后者是分隔线的角色，浅色下对 surface 只有 1.9:1，画出来等于没有边界。
        outline = border,
        outlineVariant = separator.subtle,
        scrim = scrim,

        inverseSurface = text.primary,
        inverseOnSurface = text.inverse,
    )
}

// 全局 9.2：原生 Material 控件的可见文字仍要映射到本文 Token，
// 不能以"原生默认字号"为由跳过。AlertDialog 的标题走 headlineSmall，别漏。
private val cadenceTypography = Typography(
    displayLarge = CadenceType.pageTitle,
    displayMedium = CadenceType.pageTitle,
    displaySmall = CadenceType.pageTitle,
    headlineLarge = CadenceType.pageTitle,
    headlineMedium = CadenceType.title,
    headlineSmall = CadenceType.title,
    titleLarge = CadenceType.pageTitle,
    titleMedium = CadenceType.title,
    titleSmall = CadenceType.sectionTitle,
    bodyLarge = CadenceType.body,
    bodyMedium = CadenceType.body,
    bodySmall = CadenceType.secondary,
    labelLarge = CadenceType.button,
    labelMedium = CadenceType.secondary,
    labelSmall = CadenceType.caption,
)
