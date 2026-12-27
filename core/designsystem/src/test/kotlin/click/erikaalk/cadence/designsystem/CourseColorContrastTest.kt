package click.erikaalk.cadence.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import click.erikaalk.cadence.model.ColorContrast
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 色板契约。界面色（中性、主题、错误）归设计库管，它们的对比度是库的契约，这里只钉两件事：
 * 界面色**确实**全部来自设计库（没有第二份），以及课程色板上的字够读。
 *
 * 半透明的颜色按**合成后**的结果算：库的文字色是黑 / 白叠透明度，非本周的课程块是 12% 的课程色，
 * 只拿色值本身去比会高估对比度。
 */
class CourseColorContrastTest {

    private val palettes = listOf("Light" to lightCadenceColors(), "Dark" to darkCadenceColors())

    private fun ratio(fg: Color, bg: Color): Double =
        ColorContrast.contrastRatio(fg.compositeOver(bg).toArgb(), bg.toArgb())

    private fun assertAtLeast(min: Double, fg: Color, bg: Color, what: String) {
        val actual = ratio(fg, bg)
        assertTrue(actual >= min, "$what 只有 %.2f:1，要求至少 %.1f:1".format(actual, min))
    }

    @Test
    fun `选择器勾选旧编号当前显示的颜色`() {
        for ((_, colors) in palettes) {
            for (index in listOf(Int.MIN_VALUE, -1, 0, colors.paletteSize, Int.MAX_VALUE)) {
                val selected = colors.swatchIndex(index)
                assertTrue(selected in 0 until colors.paletteSize)
                assertEquals(colors.courseColor(index), colors.courseColor(selected))
                assertEquals(colors.courseName(index), colors.courseName(selected))
            }
        }
    }

    @Test
    fun `界面的中性色和主题色全部来自设计库`() {
        val c = CoTokens.Color
        val t = CadenceThemeColor
        listOf(false to lightCadenceColors(), true to darkCadenceColors()).forEach { (dark, colors) ->
            assertEquals(c.bg.of(dark), colors.page)
            assertEquals(c.bgGrouped.of(dark), colors.pageGrouped)
            assertEquals(c.label1.of(dark), colors.textPrimary)
            assertEquals(c.label2.of(dark), colors.textSecondary)
            assertEquals(c.label3.of(dark), colors.textTertiary)
            assertEquals(c.divider.of(dark), colors.divider)
            assertEquals(c.error.of(dark), colors.error)
            assertEquals(c.fillSolid.of(dark), colors.planFill)
            assertEquals(t.primary.of(dark), colors.accent)
            assertEquals(t.primaryText.of(dark), colors.accentText)
            assertEquals(t.focusOutline.of(dark), colors.focusOutline)
        }
    }

    @Test
    fun `计划块上的字达到 AA，做完的那种白底次要色也够`() {
        palettes.forEach { (name, colors) ->
            assertAtLeast(4.5, colors.textPrimary, colors.planFill, "$name 计划块上的标题")
            // 做完的计划块是页底色加描边，字退到次要色
            assertAtLeast(4.5, colors.textSecondary, colors.page, "$name 做完的计划块上的标题")
        }
    }

    @Test
    fun `每个课程色上的字都达到 AA`() {
        palettes.forEach { (mode, c) ->
            (0 until c.paletteSize).forEach { i ->
                assertAtLeast(4.5, c.onCourseColor(i), c.courseColor(i), "$mode 课程色 ${c.courseName(i)}(#$i) 上的字")
            }
        }
    }

    @Test
    fun `非本周课程块上的字达到 AA`() {
        // 块是 12% 的课程色压在白底（深色是纯黑）上，字用正文色。次要色在浅色的褐上只有 4.46，所以不用它
        palettes.forEach { (mode, c) ->
            (0 until c.paletteSize).forEach { i ->
                val fill = c.dimmedCourseFill(i).compositeOver(c.page)
                assertAtLeast(4.5, c.textPrimary, fill, "$mode 非本周 ${c.courseName(i)}(#$i) 上的字")
            }
        }
    }

    @Test
    fun `课程色板是 11 格且深浅两套不同`() {
        // 槽位数与 CoursePalette.SIZE 必须一致，改一个就要改另一个
        assertEquals(11, lightCadenceColors().paletteSize)
        assertEquals(11, darkCadenceColors().paletteSize)
        val light = lightCadenceColors()
        val dark = darkCadenceColors()
        assertTrue(
            (0 until light.paletteSize).all { light.courseColor(it) != dark.courseColor(it) },
            "课程色板深浅两套不能共用同一批值",
        )
    }
}
