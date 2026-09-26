package click.erikaalk.cadence.designsystem

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 库组件自带动效（弹簧、跟手、进出场），这里只剩页面级的转场和几处自绘内容的节拍。
 *
 * 二级页取 COUI 的 Activity 转场（设计库 spec 07 §7）：新页从右侧整屏推入、返回时向右退出，350ms。
 * **减少动态**（系统动画时长缩放设成 0）时位移归零、只留淡入淡出（全局 DESIGN.md 第 12 章）。
 */
object CadenceMotion {

    /** 二级页推入推出。 */
    const val PAGE = 350

    /** 颜色、透明度这类即时反馈；也是底栏换页之后缓一拍再做相邻周的那一拍。 */
    const val SHORT = 120

    /** 新页进入。 */
    val PageEnter: Easing = CubicBezierEasing(0.3f, 0.1f, 0.3f, 1f)

    /** 上层离开（返回）。 */
    val PageExit: Easing = CubicBezierEasing(0.25f, 0.1f, 0.3f, 1f)
}

/** 系统的「减少动态」。打开时位移和缩放归零，颜色和透明度照常。 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** 改它要进开发者选项或无障碍设置，回来时 Activity 早就重建了，所以读一次就够。 */
internal fun reducedMotionOf(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)
