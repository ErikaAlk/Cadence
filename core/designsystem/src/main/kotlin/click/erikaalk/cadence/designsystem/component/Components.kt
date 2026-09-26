package click.erikaalk.cadence.designsystem.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.coloroskit.components.CoBackIcon
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoCardGroupScope
import click.erikaalk.coloroskit.components.CoTopBar
import click.erikaalk.coloroskit.tokens.CoTokens

/** 一段字。默认一行、超出省略；层级靠 [CadenceType] 的档位和文字色，不靠加粗。 */
@Composable
fun CadenceText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = CadenceType.body,
    color: Color = cadenceColors.textPrimary,
    maxLines: Int = 1,
    textAlign: TextAlign = TextAlign.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(color = color, textAlign = textAlign),
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 应用自己的单色线性图标（设计库不带图标资产）。24dp 画布，颜色由调用方给：
 * 顶栏和底栏把库传进来的 `tint` 原样递进来，只有「TA 的课」那颗心用课程色。
 * [contentDescription] 为 null 的是装饰或者外层已经念过的，不朗读。
 */
@Composable
fun CadenceIcon(
    @DrawableRes icon: Int,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = CoTokens.TopBar.iconSize,
    contentDescription: String? = null,
) {
    Image(
        painter = painterResource(icon),
        contentDescription = contentDescription,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}

/** 列表行尾那颗课程色圆点。颜色名要另外写出来，不能只靠色块传达选了哪一个。 */
@Composable
fun CourseColorDot(index: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(COLOR_DOT)
            .clip(CircleShape)
            .background(cadenceColors.courseColor(index)),
    )
}

private val COLOR_DOT = 16.dp

/**
 * 一页：底色 + 内容 + 设计库顶栏（COUIToolbar）。内容从顶栏底下滚过去，顶栏背景是渐变模糊，滚过 30dp 才显出来；
 * [largeTitle] 时标题 32dp 随滚动收成 24dp 落进顶栏（全局 DESIGN.md 第 8 章：首页和设置页用折叠大标题）。
 *
 * [grouped] 是卡片页（设置、详情）的灰底；平铺内容（课表网格）传 false，用白底。
 * [content] 拿到的 [PaddingValues]：top = 状态栏 + 顶栏（大标题 110dp），bottom = 导航条 + 列表末尾 32dp + [bottomExtra]。
 * 一级页面的悬浮底栏由根布局另算，传给 [bottomExtra]。
 *
 * [scrolledPx] 读内容滚了多远，绘制阶段才读、不触发重组；[snap] 让大标题停在半收起处时吸附到一端。
 */
@Composable
fun CadencePage(
    title: String,
    scrolledPx: () -> Float,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    navigation: CoBarAction? = onBack?.let { back ->
        CoBarAction(contentDescription = "返回", onClick = back, icon = { tint -> CoBackIcon(tint) })
    },
    actions: List<CoBarAction> = emptyList(),
    largeTitle: Boolean = true,
    grouped: Boolean = true,
    snap: ScrollableState? = null,
    bottomExtra: Dp = 0.dp,
    content: @Composable (PaddingValues) -> Unit,
) {
    val colors = cadenceColors
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bar = if (largeTitle) CoTokens.TopBar.largeTitleHeight else CoTokens.TopBar.height
    Box(modifier.fillMaxSize().background(if (grouped) colors.pageGrouped else colors.page)) {
        content(PaddingValues(top = status + bar, bottom = nav + CadencePadding.listBottom + bottomExtra))
        CoTopBar(
            title = title,
            modifier = Modifier.align(Alignment.TopCenter),
            navigation = navigation,
            actions = actions,
            scrolledPx = scrolledPx,
            largeTitle = largeTitle,
            snap = snap,
        )
    }
}

/**
 * 页脚说明：卡片外、12sp 次要色（全局 DESIGN.md 第 9 章第 5 条）。只放一段话才说得清的东西——
 * 隐私、数据离开设备、权限、不可逆后果。能删就删（第 10 章的自检）。
 */
@Composable
fun CadenceFooter(text: String, modifier: Modifier = Modifier) {
    CadenceText(
        text,
        style = CadenceType.caption,
        color = cadenceColors.textSecondary,
        maxLines = 8,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = CadencePadding.text, end = CadencePadding.text, top = CadencePadding.footerTop),
    )
}

/**
 * 卡片分组里的删除类动作：整行一个居中的红字（全局 DESIGN.md 第 4 章：红只给删除和移除）。
 * 后果写在点下去之后的确认对话框里，不写在这一行上（第 10 章）。
 */
fun CoCardGroupScope.dangerItem(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    row(onClick = onClick, enabled = enabled) {
        CadenceText(
            text,
            color = if (enabled) cadenceColors.error else cadenceColors.textTertiary,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 卡片分组里原地执行的动作（「再加一次上课」「立即拉取」）：主题色文字，和库的行一样高。 */
fun CoCardGroupScope.actionItem(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    row(onClick = onClick, enabled = enabled) {
        CadenceText(
            text,
            color = if (enabled) cadenceColors.accentText else cadenceColors.textTertiary,
            modifier = Modifier.weight(1f),
        )
    }
}
