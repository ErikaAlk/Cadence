package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.core.designsystem.R
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSemanticFamily
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing

/**
 * 空状态。说明现状，给**一个**最相关的下一步。
 * 不放插画、不放口号、不放第二个按钮。
 */
@Composable
fun EmptyState(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = cadenceColors
    Column(
        modifier
            .fillMaxWidth()
            .padding(CadenceSpacing.Padding.pageX),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.related),
    ) {
        Text(
            text,
            style = CadenceType.body,
            color = colors.text.secondary,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            val interaction = remember { MutableInteractionSource() }
            Text(
                actionLabel,
                style = CadenceType.button,
                color = colors.accent.text,
                modifier = Modifier
                    .cadenceFocusRing(interaction, CadenceRadius.smallShape)
                    .clip(CadenceRadius.smallShape)
                    // indication 走主题默认的 ripple：焦点环只管 Focus，
                    // Pressed 还得有反馈，不能因为补了焦点环就把它去掉
                    .clickable(
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onAction,
                    )
                    .padding(
                        horizontal = CadenceSpacing.Padding.controlX,
                        vertical = CadenceSpacing.Padding.controlY,
                    ),
            )
        }
    }
}

/** 提示条的语气。语义色独立于品牌色，别拿 accent 当状态色使。 */
enum class BannerTone { Warning, Error }

/**
 * 行内提示条。
 *
 * 带颜色的状态提示**必须同时挂形状**：颜色不能成为状态的唯一载体，
 * 色觉障碍和高对比度模式下只剩形状和文字。
 */
@Composable
fun InlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: BannerTone = BannerTone.Warning,
    actionLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = cadenceColors
    val family: CadenceSemanticFamily = when (tone) {
        BannerTone.Warning -> colors.semantic.warning
        BannerTone.Error -> colors.semantic.error
    }
    val interaction = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    Row(
        modifier
            .fillMaxWidth()
            .cadenceFocusRing(interaction, CadenceRadius.mediumShape)
            .clip(CadenceRadius.mediumShape)
            .background(family.subtle)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = indication,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(
                horizontal = CadenceSpacing.Padding.controlX,
                vertical = CadenceSpacing.Padding.controlY,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.inline),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_cadence_warning),
            contentDescription = null,
            tint = family.text,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text,
            style = CadenceType.secondary,
            color = family.text,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null) {
            Text(actionLabel, style = CadenceType.secondary, color = family.text)
        }
    }
}
