package click.erikaalk.cadence.designsystem

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 动效。**静态状态克制，状态之间柔和。**
 *
 * 动效用来解释"发生了什么"，不做入场表演：Hover 不夸张放大，
 * 主按钮不做 Glow 或弹跳。
 */
object CadenceMotion {

    /** Pressed、颜色反馈。 */
    const val IMMEDIATE = 120

    /** Toggle、Indicator、局部展开。 */
    const val SMALL = 180

    /** Sheet、Popover、页面内层级切换。 */
    const val MEDIUM = 260

    /** 重要空间转换。确有必要时才用。 */
    const val LARGE = 360

    /** 自然 Ease-out。 */
    val easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

/**
 * 系统的"减少动态效果"。为 true 时时长一律归零，
 * 但状态反馈本身必须保留——关掉动画不等于关掉反馈。
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

internal fun reducedMotionOf(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/** 取一个跟随"减少动态"设置的动画规格。组件不要自己写 `tween(300)`。 */
@Composable
@ReadOnlyComposable
fun <T> cadenceTween(durationMillis: Int): TweenSpec<T> = tween(
    durationMillis = if (LocalReducedMotion.current) 0 else durationMillis,
    easing = CadenceMotion.easing,
)
