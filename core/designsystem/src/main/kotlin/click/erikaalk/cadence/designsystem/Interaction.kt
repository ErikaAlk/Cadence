package click.erikaalk.cadence.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import click.erikaalk.coloroskit.material.pressMaskTargets
import click.erikaalk.coloroskit.tokens.CoTokens
import click.erikaalk.coloroskit.tokens.LocalCoDark
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 库组件之外、自己画的可点元素（课程块、色板圆点）用它，**别裸用 `clickable`**：
 * 那样没有按压蒙层也没有焦点，键盘和辅助技术看不见焦点在哪。
 *
 * 状态照全局 DESIGN.md 11.1：按压叠 12%（弹簧 (0, 0.3)，快速点击也至少显示到 70% 再淡出，
 * 滚动取消时直接淡出——规则直接用库的 [pressMaskTargets]，和库的列表行是同一份）；
 * 焦点画主题色 40% 描边。不缩放：只有胶囊类控件按下缩小，那些由库组件自己做。
 *
 * 反馈是一个 `Modifier.Node`，而且 `interactionSource` 传 null：**第一次被按到才创建**。
 * 一页课表上百个课程块，翻周时每块都要现做，不能每块先挂一个协程和动画。
 */
fun Modifier.cadenceClickable(
    onClick: () -> Unit,
    role: Role = Role.Button,
    enabled: Boolean = true,
): Modifier = clickable(
    interactionSource = null,
    indication = CadencePressIndication,
    enabled = enabled,
    role = role,
    onClick = onClick,
)

private data object CadencePressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource)
}

private class PressNode(private val source: InteractionSource) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private val press = Animatable(0f)
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collectLatest { i ->
                when (i) {
                    is FocusInteraction.Focus -> { focused = true; invalidateDraw() }
                    is FocusInteraction.Unfocus -> { focused = false; invalidateDraw() }
                }
                pressMaskTargets(i, press.value, CoTokens.List.pressMaskMinProgress)?.forEach {
                    press.animateTo(it, CoTokens.List.pressMask.spec()) { invalidateDraw() }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val p = press.value
        if (p > 0f) {
            val mask = CoTokens.Color.press.of(currentValueOf(LocalCoDark))
            drawRect(mask.copy(alpha = mask.alpha * p))
        }
        if (focused) {
            // 描边画在里面：外面一圈会被圆角裁掉，也会压到相邻的课
            val w = FOCUS_STROKE.toPx()
            drawRect(
                currentValueOf(LocalCadenceColors).focusOutline,
                topLeft = Offset(w / 2, w / 2),
                size = Size(size.width - w, size.height - w),
                style = Stroke(w),
            )
        }
    }
}

private val FOCUS_STROKE = 2.dp
