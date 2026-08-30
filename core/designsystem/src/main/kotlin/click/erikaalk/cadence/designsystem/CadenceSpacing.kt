package click.erikaalk.cadence.designsystem

import androidx.compose.ui.unit.dp

/**
 * 间距。基础单位 4，允许 12、20 这样的半级距离。
 *
 * > 间距不是为了让界面透气，而是为了表达元素之间的关系。
 *
 * 组件优先用 [Gap] 和 [Padding] 这些语义值，尺度值留给确实只是"隔开一点"的地方。
 */
object CadenceSpacing {

    val space1 = 4.dp
    val space2 = 8.dp
    val space3 = 12.dp
    val space4 = 16.dp
    val space5 = 20.dp
    val space6 = 24.dp
    val space8 = 32.dp
    val space10 = 40.dp

    /** 越相关的元素越近，层级越远才逐步拉开。 */
    object Gap {
        /** 图标与标签、同一行紧密元素。 */
        val inline = space1

        /** 标签与值、标题与说明。 */
        val related = space2

        /** 同组控件。 */
        val control = space3

        /** 不同小组。 */
        val group = space5

        /** 不同 Section。 */
        val section = space8
    }

    object Padding {
        val control = space3
        val container = space4
        val page = space4
    }

    /** 课程块之间的缝。等高格子里唯一的密度例外，别拿它当通用间距。 */
    val gridGap = 2.dp
}
