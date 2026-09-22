package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors

/**
 * 收起时大标题的退场进度，0 = 完整显示，1 = 已经交给顶栏那一份。
 *
 * 由根布局提供。做成 CompositionLocal 而不是参数，是因为页面都调 [PageTitle]，
 * 而它们谁也不关心这个数——它属于顶栏和大标题之间的交接，不属于页面。
 * 和收起进度一样是**函数**：在绘制阶段才读，滚动不触发重组。
 */
val LocalTitleHandover = staticCompositionLocalOf<() -> Float> { { 0f } }

/**
 * 页面大标题。放在滚动内容的最前面，**和画布连续**——顶部没有另一条实色标题栏，
 * 也不重复一遍应用名。
 *
 * 收起时它**在原地淡出**，同一瞬间顶栏那一份在同一个位置、同一个字号接上，
 * 然后继续往上、往右走进条里。两份的交接发生在还没分开的时候，所以看着是一个标题在动。
 *
 * 它把自己的**上下边**都报给 [onTitleBounds]，顶部导航据此分别算材质和紧凑标题的进度：
 * 材质看顶边（有内容钻到条底下就该有分隔），紧凑标题看中心（跟着大标题走）。
 *
 * 报的是 `positionInWindow` 而不是 `boundsInWindow`：后者会被滚动容器裁到边缘，
 * 标题滚出去之后就永远停在边界上，算不出滚了多远。
 */
@Composable
fun PageTitle(
    text: String,
    onTitleBounds: (top: Float, bottom: Float) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = cadenceColors
    val handover = LocalTitleHandover.current
    Column(modifier.padding(horizontal = CadenceSpacing.Padding.pageX)) {
        Text(
            text,
            style = CadenceType.pageTitle,
            color = colors.text.primary,
            modifier = Modifier
                .onGloballyPositioned {
                    val top = it.positionInWindow().y
                    onTitleBounds(top, top + it.size.height)
                }
                // 只改透明度，尺寸照旧——上报的边界必须一直是真实布局，不然收起进度会跟着抖
                .graphicsLayer { alpha = 1f - handover() },
        )
        if (subtitle != null) {
            Text(
                subtitle,
                style = CadenceType.secondary,
                color = colors.text.secondary,
                modifier = Modifier.padding(top = CadenceSpacing.Gap.related),
            )
        }
    }
}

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
 * [hasIcons] = true 时分割线额外让开行首图标槽，落在文字起始线上。
 * **一组里要么都有图标要么都没有**，混着放会让分割线对不齐同一条线。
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
    hasIcons: Boolean = false,
    card: Boolean = true,
) {
    if (rows.isEmpty() && footer == null) return
    val colors = cadenceColors
    val inset = if (card) CadenceSpacing.cardPaddingX else CadenceSpacing.Padding.pageX
    val dividerInset = if (hasIcons) inset + ROW_ICON_SLOT + CadenceSpacing.Gap.inline else inset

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
                    if (index != rows.lastIndex) RowDivider(inset = dividerInset)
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
    contentInset: Dp = CadenceSpacing.cardPaddingX,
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
    contentInset: Dp = CadenceSpacing.cardPaddingX,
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
    content: @Composable ColumnScope.() -> Unit,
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
