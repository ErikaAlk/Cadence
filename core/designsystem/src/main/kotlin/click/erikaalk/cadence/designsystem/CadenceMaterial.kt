package click.erikaalk.cadence.designsystem

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * 材质层级。
 *
 * Android 这边只有一层真材质：悬浮导航条底下的背景模糊。页面底层用 `canvas` 实色
 * （没有 Mica 这种系统底材），浮层压暗交给 Dialog / Sheet 自己的 scrim。
 *
 * **一个视觉区域只有一个主要材质层级**：不要 Canvas、Card、Button、Tab 全部玻璃化。
 * 材质也不能成为文字可读的前提——不支持时按语义实色回退，功能一样成立。
 */
object CadenceMaterial {

    /** 有没有真模糊。RenderEffect 是 API 31 起才有的。 */
    val isBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /**
     * 悬浮条的模糊半径。
     *
     * 24dp 试过，太大：在 3.5x 的屏上等于 84px，背后的课程块被抹成一片均匀色，
     * 看着像半透明纯色而不是模糊。12dp 能让色块的轮廓还留一点形状。
     */
    val floatingBlurRadius = 12.dp

    /**
     * 压在模糊之上的那层底色。
     *
     * 纯模糊在深色背景上等于没有，而且文字压在花花绿绿的课程块上会看不清。
     * 没有模糊能力时直接给接近不透明的实色，不做降级提示。
     */
    fun floatingScrim(colors: CadenceColors): Color {
        val alpha = when {
            !isBlurSupported -> if (colors.isDark) 0.94f else 0.96f
            colors.isDark -> 0.62f
            else -> 0.72f
        }
        return colors.surfaceElevated.copy(alpha = alpha)
    }
}

/**
 * 悬浮控件底下的**真背景模糊**。
 *
 * `Modifier.blur()` 糊的是元素自己，不是它背后的东西，所以做不了这个效果。
 * 这里的做法和 Android 上通行的一样，两层 GraphicsLayer：
 *
 * 1. 页面内容先录进 [Backdrop.content] 这一层，然后原样画出来（不带任何效果）；
 * 2. 悬浮条在自己的位置上，把那一层**平移到自己脚下**再录进第二层，
 *    第二层挂着 [BlurEffect]，画出来就是"背后那块被高斯模糊过"。
 */
class Backdrop internal constructor(
    internal val content: GraphicsLayer,
    internal val blurred: GraphicsLayer,
) {
    internal var barOffset by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val content = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return remember(content, blurred) { Backdrop(content, blurred) }
}

/**
 * 挂在**页面内容**上：把内容录一份留给悬浮条采样，同时照常画出来。
 */
fun Modifier.provideBackdrop(backdrop: Backdrop): Modifier = drawWithContent {
    backdrop.content.record(this, layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
        // record 给的是另一个 DrawScope。把外层 ContentDrawScope 的画布临时换成
        // 这一层的画布，drawContent() 才会画进层里而不是画到屏幕上。
        val outer = this@drawWithContent.drawContext
        val original = outer.canvas
        outer.canvas = drawContext.canvas
        this@drawWithContent.drawContent()
        outer.canvas = original
    }
    drawLayer(backdrop.content)
}

/**
 * 挂在**悬浮条**上：画出它背后那块被模糊过的内容。
 * 必须和 [provideBackdrop] 处在同一个根布局下，位置才对得上。
 */
fun Modifier.blurBackdrop(
    backdrop: Backdrop,
    radius: Dp = CadenceMaterial.floatingBlurRadius,
): Modifier = this
    .onGloballyPositioned { backdrop.barOffset = it.positionInRoot() }
    .drawBehind {
        if (!CadenceMaterial.isBlurSupported) return@drawBehind
        val r = radius.toPx()
        backdrop.blurred.renderEffect = BlurEffect(r, r, TileMode.Clamp)
        backdrop.blurred.record(
            this,
            layoutDirection,
            IntSize(size.width.toInt(), size.height.toInt()),
        ) {
            // 把整页内容挪到"悬浮条左上角对齐原点"，录下来的就正好是它脚下那块
            translate(-backdrop.barOffset.x, -backdrop.barOffset.y) {
                drawLayer(backdrop.content)
            }
        }
        drawLayer(backdrop.blurred)
    }
