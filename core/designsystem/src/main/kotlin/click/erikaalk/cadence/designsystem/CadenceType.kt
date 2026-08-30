package click.erikaalk.cadence.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 字号语义角色。**先选角色，再由平台映射字号**，不要用字号大小替代信息层级设计。
 *
 * 数值走全局规范的 Mobile 参考档。字体用系统默认（ColorOS 上是 OPPO Sans，
 * 原生上是 Roboto / Noto Sans CJK），不内嵌、不指定字族。
 *
 * 全部用 sp，跟随系统字号缩放；布局不许依赖固定行高容纳固定字数。
 */
object CadenceType {

    /** 页面或窗口一级标题。 */
    val pageTitle = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)

    /** 重要模块标题、核心对象名称。 */
    val title = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)

    /**
     * Section 标题。靠字重、位置和间距建立层级，不靠缩小字号。
     *
     * 18 比全局规范的 Mobile 参考档（15–17）高一档，是项目级覆盖：
     * 组标题不能比它统辖的选项标题（[body] 17）还小，否则层级是反的。
     */
    val sectionTitle = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)

    /** 主体 UI 文本。 */
    val body = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal)

    /** 补充信息、次要值。 */
    val secondary = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)

    /** 时间、单位、极弱辅助信息。**不作小标题用。** */
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)

    /** 关键数字。 */
    val metric = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)

    /** 控件文字。 */
    val button = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)

    /** 路径、日志、诊断输出。 */
    val mono = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
    )

    /**
     * 课表网格专用的密集档。
     *
     * 这是**项目级扩展**，不是把正文缩小：一格 56dp 高、约 48dp 宽，
     * 要放下课名两行加地点一行，用 body 17sp 一个字都放不下。
     * 全局规范要求「保持合理信息密度」，项目本身的目标是「一屏之内看清一周」，
     * 这三档只服务于网格，别拿去写正文。
     */
    val gridTitle = TextStyle(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
    val gridDetail = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Normal)
    val gridTime = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Normal)
}
