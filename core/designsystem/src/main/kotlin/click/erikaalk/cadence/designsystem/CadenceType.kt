package click.erikaalk.cadence.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 字号语义角色。**先选角色，再由平台映射字号**，不要用字号大小替代信息层级设计。
 *
 * 数值是全局规范 Mobile 那一列的确定值，不是区间。
 *
 * **不指定字族**：全局 9.2 要求继承用户当前的系统界面字体，用户选了衬线就得是衬线，
 * 不许为了视觉风格强按成 Roboto。只有 [mono] 例外，走系统等宽。
 *
 * 全部用 sp，跟随系统字号缩放；布局不许依赖固定行高容纳固定字数。
 */
object CadenceType {

    /** 页面或窗口一级标题。 */
    val pageTitle = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold)

    /** 重要模块标题、核心对象名称。 */
    val title = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)

    /**
     * Section 或设置组标题。
     *
     * **必须大于 [body] 且用 Semibold + `text.primary`**，禁止拿 [secondary]、[caption]
     * 或弱灰文字冒充组标题——那样组标题比它统辖的行标题还小，层级是反的。
     */
    val sectionTitle = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)

    /** 主体 UI 文本。 */
    val body = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal)

    /** 补充信息、次要值。 */
    val secondary = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal)

    /** 时间、单位、极弱辅助信息。**不作小标题用。** */
    val caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)

    /** 关键数字。 */
    val metric = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold)

    /** 控件文字。 */
    val button = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)

    /** 路径、日志、诊断输出。 */
    val mono = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
    )

    /**
     * 课表网格专用的密集档。
     *
     * 这是**项目级覆盖**，按全局 10.1「实现前解析门槛」第 4 条在此记录值与原因：
     * 一格 56dp 高、约 48dp 宽，要放下课名两行加地点一行，17sp 的正文一个字都放不下，
     * 13sp 的 caption 也放不下两行课名。全局同时要求「保持合理信息密度」，
     * 项目目标是「一屏之内看清一周」。这三档只服务于网格，别拿去写正文。
     *
     * 覆盖的只是字号，不覆盖触控目标：课程块的命中区仍然按一格 56dp 起算。
     */
    val gridTitle = TextStyle(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
    val gridDetail = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Normal)
    val gridTime = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Normal)
}
