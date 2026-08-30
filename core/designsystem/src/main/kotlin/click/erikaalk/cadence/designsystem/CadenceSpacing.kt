package click.erikaalk.cadence.designsystem

import androidx.compose.ui.unit.dp

/**
 * 间距。基础单位 4。
 *
 * > 间距不是为了让界面透气，而是为了表达元素之间的关系。
 *
 * [Gap] 和 [Padding] 是全局规范 Mobile 那一列的确定值。**组件只用语义值**，
 * 要调密度就重映射这里，不许在页面里临时发明一个相邻数值。
 */
object CadenceSpacing {

    val space1 = 4.dp
    val space2 = 8.dp
    val space3 = 12.dp
    val space4 = 16.dp
    val space5 = 20.dp
    val space6 = 24.dp
    val space7 = 28.dp
    val space8 = 32.dp
    val space10 = 40.dp

    /** 越相关的元素越近，层级越远才逐步拉开。 */
    object Gap {
        /** 图标与标签、同一行紧密元素。**比 [related] 大**，别把这两个记反了。 */
        val inline = space2

        /** 标题与说明、值与单位。整套里最紧的一档。 */
        val related = space1

        /** 同组相邻控件。 */
        val control = space3

        /** 同一 Section 内的小组。 */
        val group = space5

        /** 两个 Section。固定用它，不许拿 40 以上的空白制造层级。 */
        val section = space7
    }

    object Padding {
        val controlX = space4
        val controlY = space3

        /** Surface 内边距。 */
        val container = space4

        val pageX = space5
        val pageY = space5
    }

    /**
     * 页面标题到第一个 Section 的距离。比 [Gap.section] 大一档，
     * 因为标题和它下面那一组不是并列关系。
     */
    val pageTitleToSection = space8

    /** 组标题到它第一行的距离。 */
    val sectionTitleToRow = space3

    /** 课程块之间的缝。等高格子里唯一的密度例外，别拿它当通用间距。 */
    val gridGap = 2.dp
}
