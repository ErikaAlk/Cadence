package click.erikaalk.cadence.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import click.erikaalk.cadence.model.ColorContrast

/**
 * 全项目**唯一**允许写十六进制的地方。取值见 docs/设计规范.md。
 * 页面里要颜色一律从 [LocalCadenceColors] 拿，不许自己 Color(0xFF...)。
 */
object CadenceHex {

    // ── 主题色：电光蔚蓝。整个 App 只有这一个源，其余状态全部推导 ──
    const val ACCENT_DARK = 0xFF3D7BFF.toInt()
    const val ACCENT_LIGHT = 0xFF376FE6.toInt()

    // ── 语义色（Apple 系统色）──
    const val BLUE_DARK = 0xFF0A84FF.toInt()
    const val BLUE_LIGHT = 0xFF007AFF.toInt()
    const val GREEN_DARK = 0xFF30D158.toInt()
    const val GREEN_LIGHT = 0xFF34C759.toInt()
    const val ORANGE_DARK = 0xFFFF9F0A.toInt()
    const val ORANGE_LIGHT = 0xFFFF9500.toInt()

    /** 红只表示破坏性动作，不给任何课程用。 */
    const val RED_DARK = 0xFFFF453A.toInt()
    const val RED_LIGHT = 0xFFFF3B30.toInt()

    /** 课程色板，11 色，不含红。顺序即 colorIndex，改动会让已有课程换色。 */
    val COURSE_DARK = intArrayOf(
        0xFFFF9F0A.toInt(), // 0 orange
        0xFFFFD60A.toInt(), // 1 yellow
        0xFF30D158.toInt(), // 2 green
        0xFF66D4CF.toInt(), // 3 mint
        0xFF40C8E0.toInt(), // 4 teal
        0xFF64D2FF.toInt(), // 5 cyan
        0xFF0A84FF.toInt(), // 6 blue
        0xFF5E5CE6.toInt(), // 7 indigo
        0xFFBF5AF2.toInt(), // 8 purple
        0xFFFF375F.toInt(), // 9 pink
        0xFFAC8E68.toInt(), // 10 brown
    )

    val COURSE_LIGHT = intArrayOf(
        0xFFFF9500.toInt(),
        0xFFFFCC00.toInt(),
        0xFF34C759.toInt(),
        0xFF00C7BE.toInt(),
        0xFF30B0C7.toInt(),
        0xFF32ADE6.toInt(),
        0xFF007AFF.toInt(),
        0xFF5856D6.toInt(),
        0xFFAF52DE.toInt(),
        0xFFFF2D55.toInt(),
        0xFFA2845E.toInt(),
    )

    val COURSE_NAMES = listOf(
        "橙", "黄", "绿", "薄荷", "青碧", "天青", "蓝", "靛", "紫", "粉", "褐",
    )
}

@Immutable
data class CadenceColors(
    val isDark: Boolean,
    val accent: Color,
    val accentHover: Color,
    val accentPressed: Color,
    val accentSubtle: Color,
    val onAccent: Color,
    val destructive: Color,
    val success: Color,
    val warning: Color,
    val info: Color,
    val label: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val fill: Color,
    val separator: Color,
    val background: Color,
    val surface: Color,
    private val coursePalette: IntArray,
) {
    /** 稳定取色；越界自动回绕，不会因为脏数据崩掉。 */
    fun courseColor(index: Int): Color = Color(rawCourseColor(index))

    /** 色块上的字：黑白里按实测对比度挑，不许一律白字。 */
    fun onCourseColor(index: Int): Color = Color(ColorContrast.onColorFor(rawCourseColor(index)))

    private fun rawCourseColor(index: Int): Int {
        val size = coursePalette.size
        return coursePalette[((index % size) + size) % size]
    }

    /**
     * 非本周课程的底色。**不是实心块**——只留一层极淡的课程色。
     *
     * 原来是朝 surface 混 62%，还是个实心色块，真机上很容易被看成"这周有课"。
     * 现在靠"空心 vs 实心"区分：这层淡填充配 [dimmedCourseStroke] 的描边。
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

private fun mix(color: Int, towards: Int, ratio: Double) = Color(ColorContrast.blend(color, towards, ratio))

fun darkCadenceColors(): CadenceColors {
    val accent = CadenceHex.ACCENT_DARK
    return CadenceColors(
        isDark = true,
        accent = Color(accent),
        accentHover = mix(accent, ColorContrast.WHITE, 0.14),
        accentPressed = mix(accent, ColorContrast.BLACK, 0.14),
        accentSubtle = Color(accent).copy(alpha = 0.24f),
        onAccent = Color(ColorContrast.onColorFor(accent)),
        destructive = Color(CadenceHex.RED_DARK),
        success = Color(CadenceHex.GREEN_DARK),
        warning = Color(CadenceHex.ORANGE_DARK),
        info = Color(CadenceHex.BLUE_DARK),
        label = Color.White,
        labelSecondary = Color.White.copy(alpha = 0.60f),
        labelTertiary = Color.White.copy(alpha = 0.30f),
        fill = Color.White.copy(alpha = 0.08f),
        separator = Color.White.copy(alpha = 0.12f),
        background = Color(0xFF000000),
        surface = Color(0xFF1C1C1E),
        coursePalette = CadenceHex.COURSE_DARK,
    )
}

fun lightCadenceColors(): CadenceColors {
    val accent = CadenceHex.ACCENT_LIGHT
    return CadenceColors(
        isDark = false,
        accent = Color(accent),
        accentHover = mix(accent, ColorContrast.WHITE, 0.14),
        accentPressed = mix(accent, ColorContrast.BLACK, 0.14),
        accentSubtle = Color(accent).copy(alpha = 0.20f),
        onAccent = Color.White,
        destructive = Color(CadenceHex.RED_LIGHT),
        success = Color(CadenceHex.GREEN_LIGHT),
        warning = Color(CadenceHex.ORANGE_LIGHT),
        info = Color(CadenceHex.BLUE_LIGHT),
        label = Color.Black,
        labelSecondary = Color.Black.copy(alpha = 0.60f),
        labelTertiary = Color.Black.copy(alpha = 0.30f),
        fill = Color.Black.copy(alpha = 0.05f),
        separator = Color.Black.copy(alpha = 0.10f),
        background = Color(0xFFF2F2F7),
        surface = Color(0xFFFFFFFF),
        coursePalette = CadenceHex.COURSE_LIGHT,
    )
}

val LocalCadenceColors = staticCompositionLocalOf { darkCadenceColors() }
