package click.erikaalk.cadence.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import click.erikaalk.cadence.model.ColorContrast

/**
 * 语义颜色角色。业务代码只认这里的名字，不认视觉名（`blue500` 这类），
 * 也不许自己 `copy(alpha = ...)` 临时造一个状态色——每个状态都有生成好的独立值。
 *
 * 三套体系互相独立：
 * - [CadenceColors] 的 Neutral 部分构成绝大部分界面，负责空间、结构和信息层级；
 * - [CadenceAccentColors] 负责品牌识别、当前选中和主要操作；
 * - [CadenceSemanticColors] 负责系统状态、结果和风险，**不受品牌色影响**。
 */
@Immutable
data class CadenceTextColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val disabled: Color,
    val inverse: Color,
)

@Immutable
data class CadenceSeparatorColors(
    val subtle: Color,
    val strong: Color,
)

/** 中性控件填充。也是行的 Pressed / Focus 底色。 */
@Immutable
data class CadenceFillColors(
    val control: Color,
    val hover: Color,
    val pressed: Color,
)

@Immutable
data class CadenceAccentColors(
    val primary: Color,
    val hover: Color,
    val pressed: Color,
    val subtle: Color,
    val subtleHover: Color,
    val text: Color,
    val border: Color,
    val focus: Color,
    /** Default / Hover / Pressed 三态共用，交互时文字不会突然反色。 */
    val onAccent: Color,
)

/**
 * 一个语义色族的完整角色。
 *
 * [solid] 只用于状态图形和强状态控件。**Cadence 不在 solid 上放文字**：
 * 浅色 error.solid 配深字只有 4.39:1，差 0.11 到 AA。破坏性动作按规范走
 * 「[text] 文字 + 写清后果」，本来就没有红底按钮，所以这个数字用不到。
 */
@Immutable
data class CadenceSemanticFamily(
    val solid: Color,
    val subtle: Color,
    val text: Color,
    val border: Color,
    val onSolid: Color,
)

@Immutable
data class CadenceSemanticColors(
    val success: CadenceSemanticFamily,
    val warning: CadenceSemanticFamily,
    val error: CadenceSemanticFamily,
    val info: CadenceSemanticFamily,
)

@Immutable
data class CadenceColors(
    val isDark: Boolean,
    /** 页面基础背景。 */
    val canvas: Color,
    /** 空间或交互上独立的区域。 */
    val surface: Color,
    /** 位于内容上方：Dialog、Sheet、悬浮条的实色回退。 */
    val surfaceElevated: Color,
    /** 视觉上内嵌：输入区、只读的诊断正文。 */
    val surfaceSunken: Color,
    val text: CadenceTextColors,
    val separator: CadenceSeparatorColors,
    val fill: CadenceFillColors,
    /** 控件边界。承担状态表达时至少 3:1。 */
    val border: Color,
    /** 浮层背后的压暗层。 */
    val scrim: Color,
    val accent: CadenceAccentColors,
    val semantic: CadenceSemanticColors,
    private val coursePalette: IntArray,
) {
    /** 稳定取色；越界自动回绕，不会因为脏数据崩掉。 */
    fun courseColor(index: Int): Color = Color(rawCourseColor(index))

    /** 色块上的字：黑白里按实测对比度挑，不许一律白字。 */
    fun onCourseColor(index: Int): Color = Color(ColorContrast.onColorFor(rawCourseColor(index)))

    /** 颜色的名字。读屏和颜色选择器要用，不能只靠色块本身表达选了哪一个。 */
    fun courseName(index: Int): String {
        val names = CadencePalette.COURSE_NAMES
        return names[((index % names.size) + names.size) % names.size]
    }

    private fun rawCourseColor(index: Int): Int {
        val size = coursePalette.size
        return coursePalette[((index % size) + size) % size]
    }

    /**
     * 非本周课程的底色。**不是实心块**——只留一层极淡的课程色。
     *
     * 深浅是程度差异，实心与否是类别差异，后者才一眼可辨。
     * 这层淡填充配 [dimmedCourseStroke] 的描边。
     */
    fun dimmedCourseFill(index: Int): Color = courseColor(index).copy(alpha = DIM_FILL_ALPHA)

    /** 非本周课程的描边：课程色本身，压到能看清轮廓又不抢眼。 */
    fun dimmedCourseStroke(index: Int): Color = courseColor(index).copy(alpha = DIM_STROKE_ALPHA)

    val paletteSize: Int get() = coursePalette.size

    companion object {
        const val DIM_FILL_ALPHA = 0.12f
        const val DIM_STROKE_ALPHA = 0.45f
    }
}

private fun family(values: IntArray) = CadenceSemanticFamily(
    solid = Color(values[0]),
    subtle = Color(values[1]),
    text = Color(values[2]),
    border = Color(values[3]),
    onSolid = Color(CadencePalette.ON_SOLID),
)

fun lightCadenceColors(): CadenceColors = CadenceColors(
    isDark = false,
    canvas = Color(CadencePalette.Light.CANVAS),
    surface = Color(CadencePalette.Light.SURFACE),
    surfaceElevated = Color(CadencePalette.Light.SURFACE_ELEVATED),
    surfaceSunken = Color(CadencePalette.Light.SURFACE_SUNKEN),
    text = CadenceTextColors(
        primary = Color(CadencePalette.Light.TEXT_PRIMARY),
        secondary = Color(CadencePalette.Light.TEXT_SECONDARY),
        tertiary = Color(CadencePalette.Light.TEXT_TERTIARY),
        disabled = Color(CadencePalette.Light.TEXT_DISABLED),
        inverse = Color(CadencePalette.Dark.TEXT_PRIMARY),
    ),
    separator = CadenceSeparatorColors(
        subtle = Color(CadencePalette.Light.SEPARATOR_SUBTLE),
        strong = Color(CadencePalette.Light.SEPARATOR_STRONG),
    ),
    fill = CadenceFillColors(
        control = Color(CadencePalette.Light.FILL_CONTROL),
        hover = Color(CadencePalette.Light.FILL_HOVER),
        pressed = Color(CadencePalette.Light.FILL_PRESSED),
    ),
    border = Color(CadencePalette.Light.BORDER),
    scrim = Color.Black.copy(alpha = 0.32f),
    accent = CadenceAccentColors(
        primary = Color(CadencePalette.AccentLight.PRIMARY),
        hover = Color(CadencePalette.AccentLight.HOVER),
        pressed = Color(CadencePalette.AccentLight.PRESSED),
        subtle = Color(CadencePalette.AccentLight.SUBTLE),
        subtleHover = Color(CadencePalette.AccentLight.SUBTLE_HOVER),
        text = Color(CadencePalette.AccentLight.TEXT),
        border = Color(CadencePalette.AccentLight.BORDER),
        focus = Color(CadencePalette.AccentLight.FOCUS),
        onAccent = Color(CadencePalette.AccentLight.ON_ACCENT),
    ),
    semantic = CadenceSemanticColors(
        success = family(CadencePalette.SemanticLight.SUCCESS),
        warning = family(CadencePalette.SemanticLight.WARNING),
        error = family(CadencePalette.SemanticLight.ERROR),
        info = family(CadencePalette.SemanticLight.INFO),
    ),
    coursePalette = CadencePalette.COURSE_LIGHT,
)

fun darkCadenceColors(): CadenceColors = CadenceColors(
    isDark = true,
    canvas = Color(CadencePalette.Dark.CANVAS),
    surface = Color(CadencePalette.Dark.SURFACE),
    surfaceElevated = Color(CadencePalette.Dark.SURFACE_ELEVATED),
    surfaceSunken = Color(CadencePalette.Dark.SURFACE_SUNKEN),
    text = CadenceTextColors(
        primary = Color(CadencePalette.Dark.TEXT_PRIMARY),
        secondary = Color(CadencePalette.Dark.TEXT_SECONDARY),
        tertiary = Color(CadencePalette.Dark.TEXT_TERTIARY),
        disabled = Color(CadencePalette.Dark.TEXT_DISABLED),
        inverse = Color(CadencePalette.Light.TEXT_PRIMARY),
    ),
    separator = CadenceSeparatorColors(
        subtle = Color(CadencePalette.Dark.SEPARATOR_SUBTLE),
        strong = Color(CadencePalette.Dark.SEPARATOR_STRONG),
    ),
    fill = CadenceFillColors(
        control = Color(CadencePalette.Dark.FILL_CONTROL),
        hover = Color(CadencePalette.Dark.FILL_HOVER),
        pressed = Color(CadencePalette.Dark.FILL_PRESSED),
    ),
    border = Color(CadencePalette.Dark.BORDER),
    scrim = Color.Black.copy(alpha = 0.48f),
    accent = CadenceAccentColors(
        primary = Color(CadencePalette.AccentDark.PRIMARY),
        hover = Color(CadencePalette.AccentDark.HOVER),
        pressed = Color(CadencePalette.AccentDark.PRESSED),
        subtle = Color(CadencePalette.AccentDark.SUBTLE),
        subtleHover = Color(CadencePalette.AccentDark.SUBTLE_HOVER),
        text = Color(CadencePalette.AccentDark.TEXT),
        border = Color(CadencePalette.AccentDark.BORDER),
        focus = Color(CadencePalette.AccentDark.FOCUS),
        onAccent = Color(CadencePalette.AccentDark.ON_ACCENT),
    ),
    semantic = CadenceSemanticColors(
        success = family(CadencePalette.SemanticDark.SUCCESS),
        warning = family(CadencePalette.SemanticDark.WARNING),
        error = family(CadencePalette.SemanticDark.ERROR),
        info = family(CadencePalette.SemanticDark.INFO),
    ),
    coursePalette = CadencePalette.COURSE_DARK,
)

val LocalCadenceColors = staticCompositionLocalOf { darkCadenceColors() }
