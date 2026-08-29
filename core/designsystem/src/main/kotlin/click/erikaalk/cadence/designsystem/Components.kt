package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * inset grouped 版式的组件。设置页只允许用这些拼，别自己画卡片。
 */

/** 分组标题，画在框外。 */
@Composable
fun SectionCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = CadenceType.footnote,
        color = cadenceColors.labelSecondary,
        modifier = modifier.padding(
            start = CadenceSpacing.l + CadenceSpacing.l,
            end = CadenceSpacing.l,
            top = CadenceSpacing.xl,
            bottom = CadenceSpacing.s,
        ),
    )
}

/** 分组下方的补充说明，同样在框外。 */
@Composable
fun GroupFooter(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = CadenceType.footnote,
        color = cadenceColors.labelSecondary,
        modifier = modifier.padding(
            start = CadenceSpacing.l + CadenceSpacing.l,
            end = CadenceSpacing.l + CadenceSpacing.l,
            top = CadenceSpacing.s,
        ),
    )
}

/**
 * 圆角分组容器。行与行之间的分割线由这里统一插，调用方不用管，
 * 也就不会出现有的组有线、有的组没线。
 */
@Composable
fun InsetGroup(
    rows: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CadenceSpacing.l)
            .clip(RoundedCornerShape(CadenceShape.container))
            .background(cadenceColors.surface),
    ) {
        rows.forEachIndexed { index, row ->
            row()
            if (index != rows.lastIndex) RowDivider()
        }
    }
}

/** 从内容左边缘起的分割线，不通栏。 */
@Composable
fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = CadenceSpacing.l)
            .height(0.5.dp)
            .background(cadenceColors.separator),
    )
}

/**
 * 一行设置。[trailing] 放右侧控件或值。
 * [enabled] = false 时整行一起变淡，不是只灰控件。
 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = cadenceColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = CadenceSpacing.l, vertical = CadenceSpacing.m)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f, fill = true)) {
            Text(
                text = title,
                style = CadenceType.body,
                color = if (destructive) colors.destructive else colors.label,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = CadenceType.secondary,
                    color = colors.labelSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = CadenceType.body,
                color = colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = CadenceSpacing.s),
            )
        }
        if (trailing != null) {
            Box(Modifier.padding(start = CadenceSpacing.m)) { trailing() }
        }
    }
}

/** 开或关，用拨动开关；从一堆里挑用打勾，别混。 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val colors = cadenceColors
    SettingRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = modifier,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = colors.accent,
                    checkedThumbColor = colors.onAccent,
                ),
            )
        },
    )
}

/** 从一组里挑一个：选中的那行右侧打勾，不用单选圆点。 */
@Composable
fun ChoiceRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    SettingRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = modifier,
        onClick = onSelect,
        trailing = {
            if (selected) {
                Text("✓", style = CadenceType.bodyEmphasis, color = cadenceColors.accent)
            }
        },
    )
}
