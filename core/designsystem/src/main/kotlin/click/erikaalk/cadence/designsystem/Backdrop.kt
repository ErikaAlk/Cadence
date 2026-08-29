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
 * 悬浮控件底下的**真背景模糊**。
 *
 * `Modifier.blur()` 糊的是元素自己，不是它背后的东西，所以做不了这个效果。
 * 这里的做法和 Android 上通行的一样，两层 GraphicsLayer：
 *
 * 1. 页面内容先录进 [Backdrop.content] 这一层，然后原样画出来（不带任何效果）；
 * 2. 悬浮条在自己的位置上，把那一层**平移到自己脚下**再录进第二层，
 *    第二层挂着 [BlurEffect]，画出来就是"背后那块被高斯模糊过"。
 *
 * 模糊靠 RenderEffect，**只有 API 31+ 有**；更早的系统自动退回不透明度更高的纯色，
 * 不会崩，只是没有磨砂感。
 */
class Backdrop internal constructor(
    internal val content: GraphicsLayer,
    internal val blurred: GraphicsLayer,
) {
    internal var barOffset by mutableStateOf(Offset.Zero)

    companion object {
        /** 有没有真模糊。设置页要显示状态时也可以问它。 */
        val isBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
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
fun Modifier.blurBackdrop(backdrop: Backdrop, radius: Dp = 24.dp): Modifier = this
    .onGloballyPositioned { backdrop.barOffset = it.positionInRoot() }
    .drawBehind {
        if (!Backdrop.isBlurSupported) return@drawBehind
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
