package click.erikaalk.cadence.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.core.designsystem.R
import click.erikaalk.cadence.designsystem.CadenceBackdrop
import click.erikaalk.cadence.designsystem.CadenceElevation
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColorTween
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceShadow
import click.erikaalk.cadence.designsystem.cadenceTransformTween
import click.erikaalk.cadence.designsystem.dialogBackdropMaterial
import click.erikaalk.cadence.designsystem.dialogPanelMaterial

/** 面板进入时从多低的位置上来。参考页面用的是 8 个 CSS 像素，这里取同量级的 8dp。 */
private val PANEL_RISE = 8.dp

/** 面板进入时的起始缩放。 */
private const val PANEL_START_SCALE = 0.97f

/** 弹窗面板的最大宽度。再宽就不像"打断一下"，而像半个页面。 */
private val PANEL_MAX_WIDTH = 360.dp

/**
 * 短决定弹窗。**用于需要中断当前流程的短决定，不代替普通页面。**
 *
 * ## 为什么不用 `androidx.compose.ui.window.Dialog` / `AlertDialog`
 *
 * 那两个都会新开一个系统窗口，而窗口之间取不到彼此的画面，**后方整页虚化就做不出来**。
 * 参考页面确认的表现是两层：面板自己的材质，加上后方整页的虚化——少一层不算实现。
 * 所以这里画在同一个 Composition 里，压在 `layer.dialog` 上，
 * 系统返回键由 [BackHandler] 接管，点遮罩和点关闭按钮走同一条关闭路径。
 *
 * ## 遮罩必须盖住悬浮导航
 *
 * 调用方要把它放在根 Box 的**最后**（全局 2.5 的层叠顺序：导航不能浮在 Scrim 之上）。
 * [backdrop] 要用**整屏那一份**采样源，虚化里才看得见被推远的导航条，
 * 而不是让它凭空消失。
 *
 * ## 哪些浮层不走这里
 *
 * 长内容 Sheet（课程详情、手动添加课程、情侣课表）和长文本弹窗（解析诊断）
 * 留在实色 `surfaceElevated` 上，理由见 `CadenceMaterial` 的说明。
 * 另外，**开在 `ModalBottomSheet` 里面的弹窗也不能用它**：Sheet 有自己的窗口，
 * 画在主 Composition 里的东西会跑到它后面去。那几个继续用 `AlertDialog`。
 *
 * ## 动效
 *
 * 淡入淡出 + 轻微上移和缩放，进出用全局 2.7 的两条曲线，时长 `motion.medium`。
 * 减少动态时位移和缩放时长归零、只留 100ms 的淡入淡出——关掉动画不等于关掉反馈。
 */
@Composable
fun CadenceDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    backdrop: CadenceBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = visible, onBack = onDismiss)

    val colors = cadenceColors
    val density = LocalDensity.current
    val fadeInSpec = cadenceColorTween<Float>(CadenceMotion.MEDIUM, CadenceMotion.enter)
    val fadeOutSpec = cadenceColorTween<Float>(CadenceMotion.MEDIUM, CadenceMotion.exit)
    val transformSpec = cadenceTransformTween<Float>(
        CadenceMotion.MEDIUM,
        if (visible) CadenceMotion.enter else CadenceMotion.exit,
    )
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = transformSpec,
        label = "dialogPanel",
    )

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(animationSpec = fadeInSpec),
        exit = fadeOut(animationSpec = fadeOutSpec),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // 第一层：后方整页虚化 + 遮罩。点它关闭。
            Box(
                Modifier
                    .fillMaxSize()
                    .dialogBackdropMaterial(backdrop)
                    .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            )

            // 第二层：面板自己的材质。它不是遮罩变厚，是另一个角色。
            Column(
                Modifier
                    .padding(CadenceSpacing.Padding.pageX)
                    .widthIn(max = PANEL_MAX_WIDTH)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val scale = PANEL_START_SCALE + (1f - PANEL_START_SCALE) * progress
                        scaleX = scale
                        scaleY = scale
                        translationY = with(density) { (1f - progress) * PANEL_RISE.toPx() }
                    }
                    .cadenceShadow(CadenceElevation.level2, CadenceRadius.largeShape, colors.isDark)
                    .clip(CadenceRadius.largeShape)
                    .dialogPanelMaterial(backdrop, CadenceRadius.largeShape)
                    // 点面板不该关闭：遮罩在它底下，不吃掉这些点击就会穿透过去
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(CadenceSpacing.Padding.container)
                    .semantics { paneTitle = title },
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(title, style = CadenceType.title, color = colors.text.primary)
                    CadenceIconButton(
                        icon = R.drawable.ic_cadence_close,
                        contentDescription = "关闭",
                        onClick = onDismiss,
                    )
                }
                // 面板已经有自己的内边距了，里面的行不再另外缩进。
                // 由这里注入而不是让调用方自己 provide：那样 LocalRowInset 就得变成公开 API，
                // 而它是行和 Card 之间的约定，不该让页面知道。
                CompositionLocalProvider(LocalRowInset provides 0.dp) { content() }
            }
        }
    }
}
