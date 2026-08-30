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
 * 这里钉的是**门槛**不是当前值：正文和关键控件文字 4.5、控件边界和焦点指示 3。
 * 换色板、改品牌方向、加语义色族都要先过这一关，别等到真机上才发现三级文字看不见
 * （旧色板的 `labelTertiary` 是黑 30%，对浅色底只有 1.88:1，一直不合格）。
 */
class CadenceColorContrastTest {

    private val palettes = listOf("Light" to lightCadenceColors(), "Dark" to darkCadenceColors())

    private fun ratio(fg: Color, bg: Color): Double =
        ColorContrast.contrastRatio(fg.toArgb(), bg.toArgb())

    private fun assertAtLeast(min: Double, fg: Color, bg: Color, what: String) {
        val actual = ratio(fg, bg)
        assertTrue(actual >= min, "$what 只有 %.2f:1，要求至少 %.1f:1".format(actual, min))
    }

    @Test
    fun `正文与次要文字对背景达到 AA`() {
        palettes.forEach { (mode, c) ->
            listOf(
                "canvas" to c.canvas,
                "surface" to c.surface,
                "surfaceElevated" to c.surfaceElevated,
                "surfaceSunken" to c.surfaceSunken,
            ).forEach { (name, bg) ->
                assertAtLeast(4.5, c.text.primary, bg, "$mode text.primary 对 $name")
                assertAtLeast(4.5, c.text.secondary, bg, "$mode text.secondary 对 $name")
            }
        }
    }

    @Test
    fun `三级文字达到 3 比 1`() {
        // 三级只承载辅助信息（时间、单位），不承载完成任务必需的内容
        palettes.forEach { (mode, c) ->
            assertAtLeast(3.0, c.text.tertiary, c.canvas, "$mode text.tertiary 对 canvas")
        }
    }

    @Test
    fun `强调色文字对背景和 subtle 都达到 AA`() {
        palettes.forEach { (mode, c) ->
            assertAtLeast(4.5, c.accent.text, c.canvas, "$mode accent.text 对 canvas")
            assertAtLeast(4.5, c.accent.text, c.accent.subtle, "$mode accent.text 对 accent.subtle")
            assertAtLeast(4.5, c.accent.text, c.accent.subtleHover, "$mode accent.text 对 subtleHover")
        }
    }

    @Test
    fun `强调色边界与焦点指示达到 3 比 1`() {
        palettes.forEach { (mode, c) ->
            assertAtLeast(3.0, c.accent.border, c.canvas, "$mode accent.border 对 canvas")
            assertAtLeast(3.0, c.accent.focus, c.canvas, "$mode accent.focus 对 canvas")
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
    fun `语义色文字对背景和自己的 subtle 达到 AA`() {
        palettes.forEach { (mode, c) ->
            mapOf(
                "success" to c.semantic.success,
                "warning" to c.semantic.warning,
                "error" to c.semantic.error,
                "info" to c.semantic.info,
            ).forEach { (name, family) ->
                assertAtLeast(4.5, family.text, c.canvas, "$mode $name.text 对 canvas")
                assertAtLeast(4.5, family.text, family.subtle, "$mode $name.text 对 $name.subtle")
            }
        }
    }

    @Test
    fun `语义 solid 只承担状态图形，按 3 比 1 校验`() {
        // Cadence 不在 solid 上放正文：浅色 error.solid 配深字只有 4.39:1。
        // 破坏性动作走 error.text 文字加后果说明，没有红底按钮。
        palettes.forEach { (mode, c) ->
            listOf(
                "success" to c.semantic.success,
                "warning" to c.semantic.warning,
                "error" to c.semantic.error,
                "info" to c.semantic.info,
            ).forEach { (name, family) ->
                assertAtLeast(3.0, family.onSolid, family.solid, "$mode $name.solid 上的图形")
            }
        }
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
}
