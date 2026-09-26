package click.erikaalk.cadence.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import click.erikaalk.coloroskit.tokens.CoFullLineHeight
import click.erikaalk.coloroskit.tokens.CoTokens

/**
 * 字号的**语义角色**，逐项指向设计库的字体档位（全局 DESIGN.md 第 5 章），页面里不许写死 sp。
 *
 * 一屏通常只用 16 / 14 / 13 / 12 这几档；层级靠「字号差 2～3 + 颜色降一级」，不靠加粗和放大。
 * 字重只有 Regular 和 Medium。页面大标题、面板标题、列表行由库的组件自己画，这里不再给一份。
 * **不指定字族**：跟随系统字体（ColorOS 上是 OPPO Sans，用户换了衬线就是衬线），只有 [mono] 走系统等宽。
 */
object CadenceType {

    /** 卡片里的小标题、课程详情里的课名：16 Medium。 */
    val title: TextStyle = CoTokens.Type.headlineXS.toTextStyle()

    /** 正文：16。 */
    val body: TextStyle = CoTokens.Type.bodyXL.toTextStyle()

    /** 摘要、提示条、第二行：13。 */
    val secondary: TextStyle = CoTokens.List.summary.toTextStyle()

    /** 时间、页脚说明、元信息：12。 */
    val caption: TextStyle = CoTokens.Type.bodyXS.toTextStyle()

    /** 解析诊断的输出。走系统等宽字体，不指定字族。 */
    val mono: TextStyle = CoTokens.Type.bodyXS.toTextStyle().copy(fontFamily = FontFamily.Monospace)

    // ── 课表网格（项目级覆盖）──
    // 一格 56dp 高、约 48dp 宽，要放下课名两行加地点一行。16 的正文一个字都放不下，
    // 项目目标又是「一屏之内看清一周」，所以网格里用库里最小的两档：12 和 10（标签档）。
    // 只服务于网格，别拿去写正文。覆盖的只是字号，课程块的命中区仍然按一格起算。

    /** 课名、星期：12 Medium。 */
    val gridTitle: TextStyle = CoTokens.Type.bodyXS.toTextStyle().copy(fontWeight = FontWeight.Medium)

    /** 节次号：12。 */
    val gridNumber: TextStyle = CoTokens.Type.bodyXS.toTextStyle()

    /** 地点、日期、节次时间：10（标签档）。 */
    val gridDetail: TextStyle = CoTokens.Type.caption.toTextStyle()

    /** 卡片外的分组标题：12 Medium，和库的 `CoCategoryTitle` 同一档。 */
    val groupTitle: TextStyle = TextStyle(
        fontSize = CoTokens.List.categorySize,
        lineHeight = CoTokens.List.categoryLineHeight,
        fontWeight = FontWeight(CoTokens.List.categoryWeight),
        lineHeightStyle = CoFullLineHeight,
    )
}
