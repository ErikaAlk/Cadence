package click.erikaalk.cadence.designsystem.component

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import click.erikaalk.cadence.core.designsystem.R
import click.erikaalk.cadence.designsystem.CadenceBackdrop
import click.erikaalk.cadence.designsystem.CadenceElevation
import click.erikaalk.cadence.designsystem.CadenceMaterialWeight
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.designsystem.CadenceRadius
import click.erikaalk.cadence.designsystem.CadenceSpacing
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.FocusRingPlacement
import click.erikaalk.cadence.designsystem.LocalReducedMotion
import click.erikaalk.cadence.designsystem.cadenceColorTween
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.designsystem.cadenceFocusRing
import click.erikaalk.cadence.designsystem.cadenceShadow
import click.erikaalk.cadence.designsystem.floatingMaterial

/**
 * 悬浮导航条的尺寸。全局 4.6 给的是**定值**，不是建议值。
 *
 * 页面的底部内容余量必须按 [contentBottomInset] 算，不许各页面自己拍一个数。
 */
object CadenceNavBar {
    val height = 64.dp
    val innerPadding = 8.dp
    val itemMinWidth = 88.dp
    val itemPaddingX = 16.dp
    val sideMargin = 16.dp
    val bottomMargin = 8.dp
    val iconSize = 24.dp

    /**
     * 滚动容器底部要留的内容余量：**导航条实际高度** + 底部间距 + Safe Area + 内容余量。
     *
     * [actualHeight] 是量出来的，不是 [height] 这个常量：系统字号放大时条会长高，
     * 照常量算会让最后一节课被挡住。内容可以延伸到导航后方，但最后一项必须能完整滚上去。
     */
    fun contentBottomInset(actualHeight: Dp, safeAreaBottom: Dp): Dp =
        actualHeight + bottomMargin + safeAreaBottom + CadenceSpacing.space4

    /** Toast 的避让比内容少一档：条高 + 底部间距 + Safe Area + 8。 */
    fun toastBottomInset(actualHeight: Dp, safeAreaBottom: Dp): Dp =
        actualHeight + bottomMargin + safeAreaBottom + CadenceSpacing.space2
}

/**
 * 顶部页面导航的尺寸与收起口径。
 *
 * 一层，不是两层：**没有常驻应用名，也没有装饰 Logo**，显示的就是当前页面的标题。
 * 初始状态大标题与画布连续；大标题随内容滚出后渐入紧凑标题和顶部材质，下缘柔化；
 * 滚回顶部恢复连续背景，换页重置。
 *
 * 参数来自 Android 基础参考（2026-09-07 用户看过运行截图确认）。每一条背后的
 * "为什么"写在下面的注释里，改之前先看。
 */
object CadenceHeader {

    /**
     * 紧凑标题条的内容区高度，不含状态栏。
     *
     * 56 是 Android 的常规工具栏高度，也正好是"两个 48dp 触控目标加上下各 4"的最小容身高度。
     * 系统字号放大时允许继续长高，见 [CadencePageHeader]。
     */
    val minHeight = 56.dp

    /**
     * 条里既没有返回键也没有操作图标时的高度。
     *
     * [minHeight] 的 8dp 余量是给按钮留的，一个按钮都没有时那 8dp 是在给不存在的东西
     * 留位置——大标题跟着往下掉一截，状态栏到标题之间空出一大块死白。
     * 这一档只要容得下紧凑标题（20/26）就够，给的是下限不是定值。
     */
    val titleOnlyMinHeight = 48.dp

    /**
     * 材质渐入的距离，从大标题**顶边**钻到条底下那一刻算起。
     *
     * 触发点看**顶边**而不是底边：系统字号 2.0 下大标题比整条还高，
     * 按底边算的话标题头部早压在返回键上了，材质却还没出来。
     *
     * 28dp 差不多是字号 1.0 下大标题整个走进条里所需的距离。短了（试过 16dp）
     * 只有四五帧，刚一往上滑条就"啪"地泛白——材质是 `surfaceElevated`，
     * 压在画布上比画布亮好几级，一次到位就是一道白带。
     */
    val materialFade = 28.dp

    /**
     * 紧凑标题**跟着大标题走的距离**。
     *
     * 收起时看上去只有一个标题在动：紧凑标题的位置由大标题的**中心**算出来，
     * 从槽位下方 40dp 处一路跟着大标题升到槽位再停住。交接发生在两者位置、
     * 左边界和字号都对齐的那一刻，所以看不出是换了一个 Text 在画。
     *
     * 40 是这样定的：交接开始时大标题中心还在条底下方 12dp，露着大半个字，
     * 紧凑标题正好压在它身上；再滚 40dp 走完。短了交接太急，长了紧凑标题会在条外面飘太久。
     */
    val titleFollow = 40.dp

    /**
     * 材质下缘柔化的高度。不用硬分隔线，也不做成一块实色矩形。
     *
     * 整段都花在条**以外**（见 [edgeOverhang]），所以它不再和"遮不遮得住"打架，
     * 拉长只让边界更化得开。
     */
    val edgeSoftening = 24.dp

    /**
     * 材质往条**下沿之外**多探出的高度，和 [edgeSoftening] 等长。
     *
     * 柔化带要是占条自己的最后一段，紧凑标题下方那一截就是半透的——
     * 从底下经过的字还认得出来。整段往下挪一个身位之后：条的范围内是满遮挡，
     * 渐隐发生在条的下沿以外。
     *
     * 实现是 `matchParentSize` 之上再套一个只改**放置尺寸**的 layout：
     * 上报给父容器的仍是条的高度，多出来的部分画在外面。条的实测高度不受影响，
     * 页面的顶部余量也不用跟着改。
     */
    val edgeOverhang = edgeSoftening

    /**
     * 柔化曲线上的中间档。
     *
     * 线性斜坡在**起点**有个折角：上面是恒定的满遮挡，下面突然开始匀速变淡，
     * 那个折角看着就是一条边——这也是"柔化带做得再长也还是硬"的原因。
     * 这三档取 smoothstep（`1 - (3t² - 2t³)`）在 1/4、1/2、3/4 处的值，把两端的折角都磨掉。
     */
    val softeningStops = floatArrayOf(0.844f, 0.5f, 0.156f)

    /**
     * 材质的渐入进度：大标题**顶边**钻进条底下之后开始。
     *
     * 坐标都是窗口里的未裁剪像素——`boundsInWindow()` 会被滚动容器裁到边缘，
     * 标题滚出去之后永远停在边界上，算不出滚了多远。
     */
    fun materialProgress(titleTopPx: Float, headerBottomPx: Float, fadePx: Float): Float {
        val p = ((headerBottomPx - titleTopPx) / fadePx).coerceIn(0f, 1f)
        // 缓入（p²）而不是线性：白得最扎眼的是"从没有到有"那一小段，
        // 线性会把它全压在最开始的一两帧里。平方之后开头几乎看不出来，
        // 等到真有内容钻进条底下时才厚起来。
        return p * p
    }

    /**
     * 紧凑标题的落位进度：**从大标题的中心算**，不是从它的底边。
     *
     * 0 = 大标题中心还在槽位下方 [titleFollow] 以外，紧凑标题不画；
     * 1 = 已经落到槽位，停住。中间任何一个值都同时是它的透明度、纵向偏移、
     * 横移和缩放的插值系数——四样东西一个来源，才不会各走各的。
     */
    fun followProgress(titleCenterPx: Float, slotCenterPx: Float, followPx: Float): Float =
        (1f - (titleCenterPx - slotCenterPx) / followPx).coerceIn(0f, 1f)

    /**
     * 交接进度：大标题淡出、顶栏那一份淡入，两条曲线加起来恒为 1，中间不会一起变淡。
     *
     * 走 [followProgress] 的前 45%。横向和缩放走 `1 - q²`，交接这一段里它俩几乎还没动，
     * 两份严丝合缝地重合，所以可以放心拉长——25% 时交接太急，收起像"啪"地换了一下。
     *
     * **减少动态时不交接，直接换。** 那一档没有位移也没有缩放，两份标题一左一右差着
     * 一大截，再叠加淡入淡出就是同屏两个同名标题。所以等大标题整个走到条后面
     * （[followProgress] 满）再一步换过去，中间任何时刻都只有一个标题。
     */
    fun handoverProgress(follow: Float, reducedMotion: Boolean): Float = when {
        reducedMotion -> if (follow >= 1f) 1f else 0f
        else -> (follow / HANDOVER_SPAN).coerceIn(0f, 1f)
    }

    private const val HANDOVER_SPAN = 0.45f
}

/**
 * 顶部页面导航。
 *
 * 两层分别渐入，**不是同一个进度**：[materialAlpha] 在大标题顶边钻进条底下时就开始，
 * 保证任何时候有内容跑到条后面都有一层东西把它们分开；[titleFollow] 是标题自己的落位进度，
 * 由大标题的中心算出来。传常量 `{ 0f }` / `{ 1f }` 就得到"永远连续"和"标题常驻"两种定态
 * ——课表页用的就是后者：网格在星期表头下面滚，没有任何东西从条后面过。
 *
 * 中间态全部是绘制阶段的透明度、位移和缩放，**布局尺寸一处没动**，所以收起过程不会跳动。
 * 两个进度都是**函数不是值**：在绘制阶段才读，滚动时不触发重组，整棵页面树不用每帧重算。
 *
 * 返回键和操作图标在任何进度下都在，命中区 48dp；顶部让开状态栏安全区。
 */
@Composable
fun CadencePageHeader(
    title: String,
    materialAlpha: () -> Float,
    titleFollow: () -> Float,
    backdrop: CadenceBackdrop,
    topInset: Dp,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = cadenceColors
    val materialVisible by remember(materialAlpha) { derivedStateOf { materialAlpha() > 0.002f } }
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current

    // 交接开始时，紧凑标题要和大标题严丝合缝地重合，所以三样都得对上：
    // 纵向差（跟着中心走）、横向差（大标题在页边距上，紧凑标题在返回键右边）、
    // 字号差（24 对 20）。差一样就会在交接那一帧看出破绽。
    val followPx = with(density) { CadenceHeader.titleFollow.toPx() }
    val startScale = CadenceType.pageTitle.fontSize.value / CadenceType.title.fontSize.value
    val leadingWidth = if (onBack != null) {
        CadenceIconButton.size
    } else {
        CadenceSpacing.Padding.pageX - CadenceSpacing.Gap.control
    }
    // 大标题的左边界是页边距；紧凑标题的是 Row 内边距 + 前导槽 + 自己的内边距
    val startDxPx = with(density) {
        (
            CadenceSpacing.Padding.pageX -
                (CadenceSpacing.Gap.control + leadingWidth + CadenceSpacing.Gap.related)
            ).toPx()
    }

    Box(modifier.fillMaxWidth()) {
        if (materialVisible) {
            // matchParentSize 不参与父容器定尺，所以这一层的出现与消失是布局中性的
            val overhangPx = with(density) { CadenceHeader.edgeOverhang.roundToPx() }
            Box(
                Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        // 量的时候多给一截，报给父容器的还是条的高度——布局中性
                        val taller = constraints.maxHeight + overhangPx
                        val placeable = measurable.measure(
                            constraints.copy(minHeight = taller, maxHeight = taller),
                        )
                        layout(placeable.width, constraints.maxHeight) { placeable.place(0, 0) }
                    }
                    .graphicsLayer {
                        alpha = materialAlpha()
                        // 下缘的 DstIn 渐隐要有自己的离屏缓冲，否则会把底下的页面一起挖掉
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        val fade = (CadenceHeader.edgeSoftening.toPx() / size.height).coerceIn(0f, 1f)
                        val start = 1f - fade
                        val stops = CadenceHeader.softeningStops
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black,
                                start to Color.Black,
                                start + fade * 0.25f to Color.Black.copy(alpha = stops[0]),
                                start + fade * 0.50f to Color.Black.copy(alpha = stops[1]),
                                start + fade * 0.75f to Color.Black.copy(alpha = stops[2]),
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                    .floatingMaterial(
                        backdrop,
                        RectangleShape,
                        specularStroke = false,
                        weight = CadenceMaterialWeight.Header,
                    ),
            )
        }
        Row(
            Modifier
                .padding(top = topInset)
                .heightIn(
                    min = if (onBack == null && actions == null) {
                        CadenceHeader.titleOnlyMinHeight
                    } else {
                        CadenceHeader.minHeight
                    },
                )
                .padding(horizontal = CadenceSpacing.Gap.control),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                CadenceIconButton(
                    icon = R.drawable.ic_cadence_arrow_left,
                    contentDescription = "返回",
                    onClick = onBack,
                )
            } else {
                // 没有返回键时，紧凑标题也要落在页面水平边距上，不贴着屏幕边
                Spacer(Modifier.width(CadenceSpacing.Padding.pageX - CadenceSpacing.Gap.control))
            }
            Text(
                title,
                style = CadenceType.title,
                color = colors.text.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CadenceSpacing.Gap.related)
                    .graphicsLayer {
                        // 一次读完，别调两遍：两次调用之间滚动可能已经走了一帧
                        val q = titleFollow()
                        alpha = CadenceHeader.handoverProgress(q, reduced)
                        if (!reduced) {
                            // 缩放从左中开始，左边界才不会跟着字号一起漂
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            // 纵向必须线性：它是照大标题的中心算出来的，改了就跟不住了
                            translationY = (1f - q) * followPx
                            // 横向和缩放**故意后置**（1 - q²）：交接发生在 q 很小的时候，
                            // 那一刻这两样几乎还没动，两份标题严丝合缝地重合。
                            // 线性的话交接那一帧会差出十来个像素，表现就是一层重影。
                            val back = 1f - q * q
                            translationX = back * startDxPx
                            val scale = 1f + back * (startScale - 1f)
                            scaleX = scale
                            scaleY = scale
                        }
                    },
            )
            if (actions != null) actions()
        }
    }
}

/** 一个一级目的地。 */
data class TabItem(val label: String, @param:DrawableRes val icon: Int)

/**
 * 悬浮导航条。
 *
 * 宽度由导航项决定，不是通栏加圆角——那样不算悬浮。
 * 圆角走胶囊语义（[CadenceRadius.full]），这是"容器 10dp"之外唯一的例外。
 * 整条只有这一层材质，内部**不再套第二层胶囊**：选中用 `accent.text`，
 * 未选中用 `text.secondary`，颜色过渡走 `motion.immediate`。
 *
 * 镜面描边是材质的一部分而不是普通 Border，所以它和 `elevation.2` 的阴影同时出现，
 * 不算"Border 与 Shadow 一起用"。
 */
@Composable
fun FloatingTabBar(
    tabs: List<TabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: CadenceBackdrop,
    modifier: Modifier = Modifier,
) {
    val colors = cadenceColors
    Row(
        modifier
            // 只给下限：系统字号放大时条要能长高，写死高度会把标签压掉一截
            .heightIn(min = CadenceNavBar.height)
            .cadenceShadow(CadenceElevation.level2, CadenceRadius.full, colors.isDark)
            .clip(CadenceRadius.full)
            .floatingMaterial(backdrop, CadenceRadius.full)
            .padding(CadenceNavBar.innerPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        tabs.forEachIndexed { index, tab ->
            TabBarItem(tab = tab, selected = index == selectedIndex, onClick = { onSelect(index) })
        }
    }
}

@Composable
private fun TabBarItem(tab: TabItem, selected: Boolean, onClick: () -> Unit) {
    val colors = cadenceColors
    val interaction = remember { MutableInteractionSource() }
    val tint by animateColorAsState(
        targetValue = if (selected) colors.accent.text else colors.text.secondary,
        animationSpec = cadenceColorTween(CadenceMotion.IMMEDIATE),
        label = "tabTint",
    )
    Column(
        Modifier
            .widthIn(min = CadenceNavBar.itemMinWidth)
            // 不用 fillMaxHeight：整条已经改成只有下限，填满会把约束顶到屏幕高
            .defaultMinSize(minHeight = CadenceNavBar.height - CadenceNavBar.innerPadding * 2)
            // 焦点环画在项里面：条内只有 8dp 内边距，往外扩会被整条的胶囊 clip 切掉
            .cadenceFocusRing(interaction, CadenceRadius.full, FocusRingPlacement.Inside)
            .clip(CadenceRadius.full)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = CadenceNavBar.itemPaddingX)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(tab.icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(CadenceNavBar.iconSize),
        )
        Text(
            tab.label,
            style = CadenceType.caption,
            color = tint,
            maxLines = 1,
            modifier = Modifier.padding(top = CadenceSpacing.Gap.related),
        )
    }
}
