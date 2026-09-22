package click.erikaalk.cadence.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import click.erikaalk.cadence.model.ColorContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 色板的对比度契约。
 *
 * 这里钉的是**门槛**不是当前值：正文 4.5、控件边界和状态图形 3。
 * 换色板、改品牌方向、加语义色族都要先过这一关，别等到真机上才发现三级文字看不见
 * （旧色板的三级文字是黑 30%，对浅色底只有 1.88:1，一直不合格）。
 *
 * 关键的一条是**文字承载面集合**：全局 2.1 要求每个文字 Token 在**全部**会承载文字的
 * 面上逐一达标，不能只对 canvas 校验一次。只对 canvas 验过的色板，放到 `fill.control`
 * 或某个 `subtle` 上就掉到 4 出头——正好是"看着还行、实际不合格"的区间。
 */
class CadenceColorContrastTest {

    private val palettes = listOf("Light" to lightCadenceColors(), "Dark" to darkCadenceColors())

    /**
     * 文字承载面集合。全局 2.1 的默认集合：四个 Surface 层级 + `fill.control`
     * + 全部 `accent.subtle` 与 `semantic.*.subtle`。
     *
     * **`fill.hover`、`fill.pressed` 和 `accent.subtleHover` 不在里面**，
     * 所以这三个面上不放 `text.tertiary`——整行 Pressed 时行内辅助文字提升为
     * `text.secondary`（`SettingRow` 就是这么做的）。
     */
    private fun CadenceColors.textBearingSurfaces(): List<Pair<String, Color>> = listOf(
        "canvas" to canvas,
        "surface" to surface,
        "surfaceElevated" to surfaceElevated,
        "surfaceSunken" to surfaceSunken,
        "fill.control" to fill.control,
        "accent.subtle" to accent.subtle,
        "success.subtle" to semantic.success.subtle,
        "warning.subtle" to semantic.warning.subtle,
        "error.subtle" to semantic.error.subtle,
        "info.subtle" to semantic.info.subtle,
    )

    /** 控件边界和状态图形要落在哪些面上。 */
    private fun CadenceColors.controlSurfaces(): List<Pair<String, Color>> = listOf(
        "canvas" to canvas,
        "surface" to surface,
        "surfaceElevated" to surfaceElevated,
        "surfaceSunken" to surfaceSunken,
        "fill.control" to fill.control,
    )

    private fun ratio(fg: Color, bg: Color): Double =
        ColorContrast.contrastRatio(fg.toArgb(), bg.toArgb())

    private fun assertAtLeast(min: Double, fg: Color, bg: Color, what: String) {
        val actual = ratio(fg, bg)
        assertTrue(actual >= min, "$what 只有 %.2f:1，要求至少 %.1f:1".format(actual, min))
    }

    @Test
    fun `三档文字在全部文字承载面上都达到 AA`() {
        palettes.forEach { (mode, c) ->
            c.textBearingSurfaces().forEach { (name, bg) ->
                assertAtLeast(4.5, c.text.primary, bg, "$mode text.primary 对 $name")
                assertAtLeast(4.5, c.text.secondary, bg, "$mode text.secondary 对 $name")
                // 三级也是 4.5：全局把它算作普通文本，不是"辅助信息可以看不清"
                assertAtLeast(4.5, c.text.tertiary, bg, "$mode text.tertiary 对 $name")
            }
        }
    }

    @Test
    fun `强调色文字在全部文字承载面上达到 AA`() {
        palettes.forEach { (mode, c) ->
            c.textBearingSurfaces().forEach { (name, bg) ->
                assertAtLeast(4.5, c.accent.text, bg, "$mode accent.text 对 $name")
            }
            // subtleHover 不在保证集合里，但选中行的强调文字确实会落在它上面，单独钉住
            assertAtLeast(4.5, c.accent.text, c.accent.subtleHover, "$mode accent.text 对 subtleHover")
        }
    }

    @Test
    fun `控件边界在全部承载面上达到 3 比 1`() {
        // 只有填充、没有边界，且填充与相邻 Surface 不足 3:1 的控件不成立。
        // 分段项和课程色圆点就是靠它把边界画出来的。
        palettes.forEach { (mode, c) ->
            c.controlSurfaces().forEach { (name, bg) ->
                assertAtLeast(3.0, c.border, bg, "$mode border 对 $name")
            }
        }
    }

    @Test
    fun `强调色边界与焦点指示达到 3 比 1`() {
        palettes.forEach { (mode, c) ->
            listOf("canvas" to c.canvas, "surface" to c.surface, "surfaceElevated" to c.surfaceElevated)
                .forEach { (name, bg) ->
                    assertAtLeast(3.0, c.accent.border, bg, "$mode accent.border 对 $name")
                    assertAtLeast(3.0, c.accent.focus, bg, "$mode accent.focus 对 $name")
                }
        }
    }

    @Test
    fun `onAccent 在三态都可读且不变色`() {
        palettes.forEach { (mode, c) ->
            assertAtLeast(4.5, c.accent.onAccent, c.accent.primary, "$mode onAccent 对 primary")
            assertAtLeast(4.5, c.accent.onAccent, c.accent.hover, "$mode onAccent 对 hover")
            assertAtLeast(4.5, c.accent.onAccent, c.accent.pressed, "$mode onAccent 对 pressed")
        }
    }

    @Test
    fun `语义色文字对 Surface 和自己的 subtle 达到 AA`() {
        palettes.forEach { (mode, c) ->
            families(c).forEach { (name, family) ->
                listOf(
                    "canvas" to c.canvas,
                    "surface" to c.surface,
                    "surfaceElevated" to c.surfaceElevated,
                    "$name.subtle" to family.subtle,
                ).forEach { (bgName, bg) ->
                    assertAtLeast(4.5, family.text, bg, "$mode $name.text 对 $bgName")
                }
            }
        }
    }

    @Test
    fun `onSolid 在四个色族上都达到 AA`() {
        // onSolid 逐族算，不是全套一个墨色：浅色 error.solid 上墨字只有 3.78:1，
        // 那一族用白字。红要更强就用 error.text 或 error.border，别压暗 solid。
        palettes.forEach { (mode, c) ->
            families(c).forEach { (name, family) ->
                assertAtLeast(4.5, family.onSolid, family.solid, "$mode $name.solid 上的字")
            }
        }
    }

    @Test
    fun `浅色 warning solid 的例外由自己的 border 补足`() {
        // 登记在案的标定例外：浅色 warning.solid 对 canvas 只有 1.89:1，
        // 琥珀色在浅底上没法同时"像警告"又够 3:1。它可以作大面积填充，
        // 作状态图形时必须加 border 描边。
        palettes.forEach { (mode, c) ->
            assertAtLeast(3.0, c.semantic.warning.border, c.canvas, "$mode warning.border 对 canvas")
        }
        val light = lightCadenceColors()
        assertTrue(
            ratio(light.semantic.warning.solid, light.canvas) < 3.0,
            "浅色 warning.solid 要是自己够 3:1 了，就该把这条例外删掉而不是留着",
        )
    }

    @Test
    fun `每个课程色上的字都达到 AA`() {
        palettes.forEach { (mode, c) ->
            (0 until c.paletteSize).forEach { i ->
                assertAtLeast(
                    4.5,
                    c.onCourseColor(i),
                    c.courseColor(i),
                    "$mode 课程色 ${c.courseName(i)}(#$i) 上的字",
                )
            }
        }
    }

    @Test
    fun `课程色板是 11 格且深浅两套不同`() {
        // 槽位数与 CoursePalette.SIZE 必须一致，改一个就要改另一个
        assertEquals(11, lightCadenceColors().paletteSize)
        assertEquals(11, darkCadenceColors().paletteSize)
        // Light 与 Dark 是两套映射，不是同一组值
        val light = lightCadenceColors()
        val dark = darkCadenceColors()
        assertTrue(
            (0 until light.paletteSize).all { light.courseColor(it) != dark.courseColor(it) },
            "课程色板深浅两套不能共用同一批值",
        )
        assertTrue(
            light.accent.primary != dark.accent.primary,
            "accent.primary 深浅两套不能共用同一个值",
        )
    }

    private fun families(c: CadenceColors) = listOf(
        "success" to c.semantic.success,
        "warning" to c.semantic.warning,
        "error" to c.semantic.error,
        "info" to c.semantic.info,
    )
}
