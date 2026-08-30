package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors

/**
 * 一组设置。Mobile 的默认结构是 **Inset Grouped**：组标题在 Card 外，选项行在 Card 内。
 *
 * Card 是层级工具，不是装饰。规矩：
 * - 一张 Card 只承载一个语义组，不硬塞两组进去；
 * - 同层不许 Card 套 Card，单个开关或动作也不再包一层内层 Card；
 * - `surface` + `radius.large` + **无阴影**，靠背景差和组间距建立层级；
 * - 组内相邻行用 `separator.subtle`，从文字起始线开始画，不切穿外圆角；
 * - 同层连续超过 6 张 Card 就该考虑换成列表或分段页面。
 *
 * [footer] 是整组的说明或后果提示，画在 Card **下方**，不能夹在组标题和 Card 之间。
 * 只跟某一行有关的说明写进那一行的 `subtitle`。
 *
 * [card] = false 用于浮层内部：Sheet 本身已经是 `surfaceElevated`，
 * 在它上面再放 `surface` Card 在浅色下只有 1.005:1，等于看不见。见项目规范的覆盖登记。
 */
@Composable
fun SettingsSection(
    rows: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    card: Boolean = true,
) {
    if (rows.isEmpty() && footer == null) return
    val colors = cadenceColors
    val inset = if (card) CadenceSpacing.cardPaddingX else CadenceSpacing.Padding.pageX

    Column(modifier.fillMaxWidth().padding(top = CadenceSpacing.Gap.section)) {
        if (title != null) SectionHeader(title, contentInset = inset)

        CompositionLocalProvider(LocalRowInset provides inset) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (card) {
                            Modifier
                                .padding(horizontal = CadenceSpacing.Padding.pageX)
                                .clip(CadenceRadius.largeShape)
                                .background(colors.surface)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                rows.forEachIndexed { index, row ->
                    row()
                    if (index != rows.lastIndex) RowDivider()
                }
            }
        }

        if (footer != null) SectionFooter(footer, contentInset = inset)
    }
}

/**
 * 组标题。固定 `sectionTitle` + `text.primary`，**必须比行标题大**。
 * 不许用 `secondary`、`caption`、整体透明度或 Disabled 色来画它。
 */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    contentInset: androidx.compose.ui.unit.Dp = CadenceSpacing.cardPaddingX,
) {
    Text(
        text = text,
        style = CadenceType.sectionTitle,
        color = cadenceColors.text.primary,
        modifier = modifier.padding(
            // 和 Card 里的文字起始线对齐
            start = CadenceSpacing.Padding.pageX + contentInset,
            end = CadenceSpacing.Padding.pageX + contentInset,
            bottom = CadenceSpacing.sectionTitleToCard,
        ),
    )
}

/** 组级说明。画在 Card 下方。 */
@Composable
fun SectionFooter(
    text: String,
    modifier: Modifier = Modifier,
    contentInset: androidx.compose.ui.unit.Dp = CadenceSpacing.cardPaddingX,
) {
    Text(
        text = text,
        style = CadenceType.secondary,
        color = cadenceColors.text.secondary,
        modifier = modifier.padding(
            start = CadenceSpacing.Padding.pageX + contentInset,
            end = CadenceSpacing.Padding.pageX + contentInset,
            top = CadenceSpacing.cardToFooter,
        ),
    )
}

/**
 * Card 内的非「行」内容，比如一组表单字段。
 * 自动对齐到行的文字起始线，调用方不用自己算内边距。
 */
@Composable
fun SectionContent(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(
                horizontal = LocalRowInset.current,
                vertical = CadenceSpacing.Padding.controlY,
            ),
        content = content,
    )
}

/**
 * 独立的一张 Card，给不是「行」的内容用（表单字段这类）。
 * 规矩和 [SettingsSection] 的 Card 一样：surface、large 圆角、无阴影、不嵌套。
 */
@Composable
fun CadenceCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = CadenceSpacing.Padding.pageX)
            .clip(CadenceRadius.largeShape)
            .background(cadenceColors.surface)
            .padding(
                horizontal = CadenceSpacing.cardPaddingX,
                vertical = CadenceSpacing.Padding.container,
            ),
    ) {
        content()
    }
}
