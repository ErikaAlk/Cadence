package click.erikaalk.cadence.designsystem.component

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColorTween
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing

/** 触控下限，同时也是按钮高度。 */
private val BUTTON_MIN_HEIGHT = 48.dp

/**
 * 图标按钮的尺寸。顶栏要拿它算紧凑标题的左边界，所以是公开的。
 */
object CadenceIconButton {
    /** 命中区。视觉图形 20–24dp，命中区不跟着缩。 */
    val size = 48.dp

    /** 里面那个图形。 */
    val iconSize = 22.dp
}

/**
 * 主操作按钮。**一屏最多一个**——两个填充按钮并排，用户就得先读完才知道该点哪个。
 *
 * 为什么设置页里没有它：设置页每一行都是平级的开关和入口，没有"主操作"。
 * 需要它的是那种一屏只为一件事存在的页面（连接账号、确认导入），
 * 那里把主操作做成一行文字，用户根本看不出哪里能点。
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()

    val background by animateColorAsState(
        targetValue = when {
            !enabled -> colors.fill.control
            pressed -> colors.accent.pressed
            focused -> colors.accent.hover
            else -> colors.accent.primary
        },
        animationSpec = cadenceColorTween(CadenceMotion.IMMEDIATE),
        label = "primaryButtonBackground",
    )

    Box(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = BUTTON_MIN_HEIGHT)
            // 焦点环画在外面：按钮不像行那样贴着 Card 边缘，扩出去不会被切
            .cadenceFocusRing(interaction, CadenceRadius.mediumShape)
            .clip(CadenceRadius.mediumShape)
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                horizontal = CadenceSpacing.Padding.controlX,
                vertical = CadenceSpacing.Padding.controlY,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = CadenceType.button,
            // Disabled 用 text.disabled 这个角色，不整体调 alpha——调 alpha 会掉到对比度以下
            color = if (enabled) colors.accent.onAccent else colors.text.disabled,
        )
    }
}

/**
 * 次要操作。有边界、没填充。
 *
 * **必须有边界**：只有填充、又和身下 Surface 不足 3:1 的控件不成立，
 * 而这里连填充都没有，边界就是它唯一的轮廓。
 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val background by animateColorAsState(
        targetValue = if (pressed && enabled) colors.fill.pressed else colors.fill.control,
        animationSpec = cadenceColorTween(CadenceMotion.IMMEDIATE),
        label = "secondaryButtonBackground",
    )

    Box(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = BUTTON_MIN_HEIGHT)
            .cadenceFocusRing(interaction, CadenceRadius.mediumShape)
            .clip(CadenceRadius.mediumShape)
            .background(background)
            .border(1.dp, colors.border, CadenceRadius.mediumShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                horizontal = CadenceSpacing.Padding.controlX,
                vertical = CadenceSpacing.Padding.controlY,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = CadenceType.button,
            color = if (enabled) colors.text.primary else colors.text.disabled,
        )
    }
}

/**
 * 顶栏里的图标按钮。
 *
 * 视觉图形只有 22dp，**命中区是完整的 48dp**——触控目标不因为图标画得小而缩水。
 * [contentDescription] 必填：图标按钮没有可见文字，读屏只剩它。
 *
 * [tint] 默认 `text.secondary`。要表达"这个筛选正开着"时传 `accent.text`，
 * 但颜色不能是唯一的载体，图标本身也要换成对应的那一支（实心 / 空心成对）。
 */
@Composable
fun CadenceIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(CadenceIconButton.size)
            .cadenceFocusRing(interaction, CadenceRadius.full)
            .clip(CadenceRadius.full)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint ?: colors.text.secondary,
            modifier = Modifier.size(CadenceIconButton.iconSize),
        )
    }
}
