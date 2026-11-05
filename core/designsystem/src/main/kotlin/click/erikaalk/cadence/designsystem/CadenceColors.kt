package click.erikaalk.cadence.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import click.erikaalk.cadence.model.ColorContrast
import click.erikaalk.coloroskit.tokens.CoTokens

/**
 * 语义色角色表。**页面只认这里的名字**，不认色阶也不认十六进制，也不许自己 `copy(alpha = …)` 造状态色。
 *
 * 中性色、错误色逐项取设计库的 token（[CoTokens.Color]），强调色取 [CadenceThemeColor]，深浅两套由库给；
 * 只有课程色板是 Cadence 自己的（[CadencePalette]），那是内容色，不是界面色。
 *
 * 颜色克制（全局 DESIGN.md 第 4 章）：页面是中性色，主题色每屏只点一处；红只给删除和错误；
 * 其余颜色来自内容本身——在这里就是课程块。
 */
@Immutable
data class CadenceColors(
    val isDark: Boolean,

    /** 平铺页底（Background）：课表网格。白，暗色纯黑。 */
    val page: Color,
    /** 卡片页底（BackgroundWithCard）：设置、详情。灰，暗色纯黑。 */
    val pageGrouped: Color,

    /** 标题、正文。 */
    val textPrimary: Color,
    /** 摘要、元信息、分组标题、页脚。 */
    val textSecondary: Color,
    /** 禁用、节次时间这类弱辅助。**不许承载完成任务必需的信息。** */
    val textTertiary: Color,

    /** 网格线、卡片内分割线。 */
    val divider: Color,

    /** 主题色本身：「今天」那一点、控件选中态。 */
    val accent: Color,
    /** 可点文字、「今天」的字。 */
    val accentText: Color,
    /** 键盘焦点描边（主题色文字 40%）。 */
    val focusOutline: Color,

    /** 删除类按钮、输入错误。 */
    val error: Color,

    /** 课表上计划块的底色：中性色实心块，和彩色的课程块一眼分开。字用 [textPrimary]。 */
    val planFill: Color,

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
     * 深浅是程度差异，实心与否是类别差异，后者才一眼可辨（真机上淡色实心块照样像"这周有课"）。
     * 这层淡填充配 [dimmedCourseStroke] 的描边，字用 [textSecondary]。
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

private fun colors(dark: Boolean): CadenceColors {
    val c = CoTokens.Color
    val t = CadenceThemeColor
    return CadenceColors(
        isDark = dark,
        page = c.bg.of(dark),
        pageGrouped = c.bgGrouped.of(dark),
        textPrimary = c.label1.of(dark),
        textSecondary = c.label2.of(dark),
        textTertiary = c.label3.of(dark),
        divider = c.divider.of(dark),
        accent = t.primary.of(dark),
        accentText = t.primaryText.of(dark),
        focusOutline = t.focusOutline.of(dark),
        error = c.error.of(dark),
        planFill = c.fillSolid.of(dark),
        coursePalette = if (dark) CadencePalette.COURSE_DARK else CadencePalette.COURSE_LIGHT,
    )
}

private val LIGHT = colors(dark = false)
private val DARK = colors(dark = true)

fun lightCadenceColors(): CadenceColors = LIGHT

fun darkCadenceColors(): CadenceColors = DARK

val LocalCadenceColors = staticCompositionLocalOf { LIGHT }
