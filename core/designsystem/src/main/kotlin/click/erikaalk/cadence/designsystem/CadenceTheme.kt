package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import click.erikaalk.coloroskit.CoTheme
import click.erikaalk.coloroskit.CoThemeColor

/**
 * 这套主题对齐的全局设计规范版本（全局 DESIGN.md 第 17 章要求每个项目记录）。
 * **跨项目的视觉对比只在这个值一致时才验收**；没有做实际迁移就不许抬这个号。
 *
 * 2026-09-25 从 `2026.09.05-material-contract` 迁到设计库 coloros-ui-kit。
 */
const val CADENCE_DESIGN_SYSTEM_REVISION = "2026.09.24-coloros17"

/**
 * 主题色：COUI 蓝（设计库默认那支）。启动图标本来就是这一路蓝（#3D7BFF），不另标一套。
 * **每屏只点一处**（全局 DESIGN.md 第 4 章）：课表页是「今天」那一列，设置页只有控件选中态。
 * 课程块、标题、图标主体都不许用它。
 */
val CadenceThemeColor = CoThemeColor.Blue

/**
 * 主题入口：外面是设计库的 [CoTheme]（深色、越界回弹、库组件的全部 token），
 * 里面加上 Cadence 自己的语义色（课程色板）和「减少动态」开关。
 *
 * 界面只用库的组件和 token；这个模块里剩下的是库里没有的**课表域内容**：
 * 课程色板、色板选择器，以及自绘可点元素的按压反馈。
 */
@Composable
fun CadenceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { reducedMotionOf(context) }
    CoTheme(dark = darkTheme, themeColor = CadenceThemeColor) {
        CompositionLocalProvider(
            LocalCadenceColors provides if (darkTheme) darkCadenceColors() else lightCadenceColors(),
            LocalReducedMotion provides reducedMotion,
            content = content,
        )
    }
}

/** 取当前主题色板。 */
val cadenceColors: CadenceColors
    @Composable @ReadOnlyComposable get() = LocalCadenceColors.current
