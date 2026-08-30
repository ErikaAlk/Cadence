package click.erikaalk.cadence.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 自绘 Surface 的阴影。
 *
 * 只有 Floating / Elevated Surface 才有阴影，普通 Surface 靠与 Canvas 的背景差建立层级。
 * **Border 与 Shadow 不同时出现。**
 *
 * 全局规范给的是 CSS 写法（`0 4 16 rgba(0,0,0,.14)`）。Compose 的 `shadow()` 不吃
 * 偏移和模糊半径，只吃一个 elevation，所以这里把模糊半径折算成 elevation，
 * 透明度原样落到 ambient / spot 上。
 */
@Immutable
data class CadenceShadow(
    val elevation: Dp,
    private val lightAlpha: Float,
    private val darkAlpha: Float,
) {
    fun color(isDark: Boolean): Color = Color.Black.copy(alpha = if (isDark) darkAlpha else lightAlpha)
}

object CadenceElevation {

    /** `0 1 3`。轻微抬起。 */
    val level1 = CadenceShadow(elevation = 2.dp, lightAlpha = 0.10f, darkAlpha = 0.28f)

    /** `0 4 16`。Dialog、Sheet、悬浮导航条。 */
    val level2 = CadenceShadow(elevation = 8.dp, lightAlpha = 0.14f, darkAlpha = 0.32f)
}

fun Modifier.cadenceShadow(shadow: CadenceShadow, shape: Shape, isDark: Boolean): Modifier =
    shadow(
        elevation = shadow.elevation,
        shape = shape,
        ambientColor = shadow.color(isDark),
        spotColor = shadow.color(isDark),
    )
