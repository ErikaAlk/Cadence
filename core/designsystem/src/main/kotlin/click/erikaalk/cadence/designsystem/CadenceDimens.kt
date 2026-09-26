package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import click.erikaalk.coloroskit.tokens.CoTokens

/**
 * 语义间距，4dp 网格（全局 DESIGN.md 第 6 章）。能从设计库拿的都拿库的 token；
 * 剩下几档是卡片**里面**和课表网格里自绘内容的排版，库只管到行这一级。
 */
object CadenceGap {
    /** 同一行紧挨的元素、同组相邻控件。 */
    val inline: Dp = 8.dp

    /** 标题与它下面那行、值与单位。 */
    val related: Dp = 4.dp

    /** 卡片里的两小段之间。 */
    val group: Dp = 12.dp

    /** 课程块之间的缝。等高格子里唯一的密度例外，别拿它当通用间距。 */
    val grid: Dp = 2.dp
}

object CadencePadding {
    /** 卡片左右外边距，也是卡片外控件（按钮、提示条）的左右边距。 */
    val page: Dp = CoTokens.List.cardMarginH

    /** 卡片内容的内边距：文字距卡片边 16，距屏边 32。 */
    val card: Dp = CoTokens.List.paddingH

    /** 卡片外的文字（分组标题、页脚）：与卡片里的文字对齐，距屏边 32。 */
    val text: Dp = CoTokens.List.categoryIndent

    /** 页脚说明离它上面那张卡的距离。 */
    val footerTop: Dp = 8.dp

    /** 列表末尾留白（COUI 列表底部 32）。 */
    val listBottom: Dp = CoTokens.List.listBottomPadding
}

object CadenceShape {
    /**
     * 课程块。一格只有四十多 dp 宽，卡片的 20dp 放上去就成了胶囊；
     * 取库里的 8dp 档。用普通圆角不用平滑圆角：一页上百块，翻周时每块都要重新算轮廓。
     */
    val block: Shape = RoundedCornerShape(CoTokens.Radius.s)
}
