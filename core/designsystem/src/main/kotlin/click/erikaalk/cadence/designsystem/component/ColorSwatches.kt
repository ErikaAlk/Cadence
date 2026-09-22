package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.core.designsystem.R
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing

/**
 * 课程色板的选择器。课程颜色和情侣课表的叠加颜色都用它，
 * 两处摆着两份一模一样的色圆点迟早会走样。
 *
 * 命中区 48、色圆点 36：视觉可以更小，命中区不能。
 */
@Composable
fun ColorSwatches(
    selected: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    perRow: Int = 6,
) {
    val colors = cadenceColors
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.related),
    ) {
        (0 until colors.paletteSize).chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.Gap.related)) {
                row.forEach { index ->
                    val isSelected = index == selected
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(48.dp)
                            .cadenceFocusRing(interaction, CircleShape)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                                role = Role.RadioButton,
                            ) { onPick(index) }
                            // 色块本身传达不了"这是哪个颜色、选没选中"
                            .semantics {
                                contentDescription = colors.courseName(index) +
                                    if (isSelected) "，已选择" else ""
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.courseColor(index))
                                // 没选中的圆点也要描边：它只有一块底色，
                                // 浅色的黄压在浮层上只有 1.44:1，边界画不出来这个控件就不成立。
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.text.primary else colors.border,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_cadence_check),
                                    contentDescription = null,
                                    tint = colors.onCourseColor(index),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
