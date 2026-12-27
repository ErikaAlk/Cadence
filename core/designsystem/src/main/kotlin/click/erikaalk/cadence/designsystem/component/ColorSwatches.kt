package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.core.designsystem.R
import click.erikaalk.cadence.designsystem.CadenceGap
import click.erikaalk.cadence.designsystem.cadenceClickable
import click.erikaalk.cadence.designsystem.cadenceColors

/**
 * 课程色板的选择器。课程颜色和情侣课表的叠加颜色都用它，
 * 两处摆着两份一模一样的色圆点迟早会走样。
 *
 * 命中区 44（库的按钮触控高度）、色圆点 32。选中的那一个打勾并加一圈正文色的环，
 * 不让颜色单独承担「选了哪个」；读屏念颜色名和选中状态。
 */
@Composable
fun ColorSwatches(
    selected: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    perRow: Int = 6,
) {
    val colors = cadenceColors
    val selectedIndex = colors.swatchIndex(selected)
    // 整块居中、块内左对齐：最后一行不满时仍然对得上上面的格子
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
    Column(verticalArrangement = Arrangement.spacedBy(CadenceGap.related)) {
        (0 until colors.paletteSize).chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(CadenceGap.related)) {
                row.forEach { index ->
                    val isSelected = index == selectedIndex
                    Box(
                        Modifier
                            .size(HIT)
                            .clip(CircleShape)
                            .cadenceClickable(onClick = { onPick(index) }, role = Role.RadioButton)
                            .semantics {
                                contentDescription = colors.courseName(index)
                                this.selected = isSelected
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(DOT)
                                .clip(CircleShape)
                                .background(colors.courseColor(index))
                                // 浅色的黄压在白底上只有 1.4:1，没选中的也要一圈分割线色才看得出边
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.textPrimary else colors.divider,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                CadenceIcon(R.drawable.ic_cadence_check, tint = colors.onCourseColor(index), size = CHECK)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

private val HIT = 44.dp
private val DOT = 32.dp
private val CHECK = 18.dp
