package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors

/**
 * 一组设置。
 *
 * **语义分组不等于 Card。** 这里不建 Surface、不加圆角、不加边框，
 * 分组靠标题、间距和行间分割线表达，内容直接坐在 canvas 上。
 * 只有空间或交互上真正独立的东西（浮层、悬浮条、桌面小组件）才配拥有 Surface。
 *
 * [footer] 是这一组的补充说明或后果提示。安全类信息写足，别为了简洁删掉。
 */
@Composable
fun SettingsSection(
    rows: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
) {
    if (rows.isEmpty() && footer == null) return
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionHeader(title)
        rows.forEachIndexed { index, row ->
            row()
            if (index != rows.lastIndex) RowDivider()
        }
        if (footer != null) SectionFooter(footer)
    }
}

/**
 * Section 标题。靠字重和间距建立层级，不靠把字缩到 11sp。
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = CadenceType.sectionTitle,
        color = cadenceColors.text.primary,
        modifier = modifier.padding(
            start = CadenceSpacing.Padding.pageX,
            end = CadenceSpacing.Padding.pageX,
            // 两个 Section 之间固定 gap.section。页面标题下面那一处再由调用方补足到 32
            top = CadenceSpacing.Gap.section,
            bottom = CadenceSpacing.sectionTitleToRow,
        ),
    )
}

/** Section 下方的补充说明。 */
@Composable
fun SectionFooter(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = CadenceType.secondary,
        color = cadenceColors.text.secondary,
        modifier = modifier.padding(
            start = CadenceSpacing.Padding.pageX,
            end = CadenceSpacing.Padding.pageX,
            top = CadenceSpacing.Gap.related,
        ),
    )
}
