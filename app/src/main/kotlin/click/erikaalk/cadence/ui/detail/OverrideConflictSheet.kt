package click.erikaalk.cadence.ui.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import click.erikaalk.cadence.designsystem.CadencePadding
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.graph
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoBottomSheet
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoPanelTitleBar
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.components.LocalCoBottomSheetClose

/**
 * 教务改了用户覆盖过的值，用哪个由用户定（面板，顶栏左“关闭”：没有要放弃的改动）。
 *
 * 一条冲突一张卡：第一行是哪门课、哪一节、哪一项，下面两行是两个选择，行尾写着各自的值，
 * 点一下立即生效（全局 DESIGN.md 11.2）。[conflicts] 由调用方从最新的课表推出来，
 * 拿过主意的那条自己消失；全部拿完，面板自己关上。
 */
@Composable
fun OverrideConflictSheet(conflicts: List<OverrideConflict>, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar("待确认的改动", dismiss = CoBarAction("关闭", onClick = close, text = "关闭"))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = CadencePadding.listBottom)) {
            conflicts.forEach { c ->
                // 拿过主意的那张卡消失后，后面的卡不能接着用它的按压状态
                key(c.sessionId, c.field) {
                    CardGroup {
                        row { p -> CoListItem(c.courseName, p, summary = c.slot + " ｜ " + c.field.label) }
                        row { p ->
                            CoListItem("用教务的", p, trailing = CoTrailing.Status(c.remote, arrow = false), onClick = { graph.useRemoteValue(c) })
                        }
                        row { p ->
                            CoListItem("保留我的", p, trailing = CoTrailing.Status(c.mine, arrow = false), onClick = { graph.keepOverrideValue(c) })
                        }
                    }
                }
            }
        }
        if (conflicts.isEmpty()) LaunchedEffect(Unit) { close() }
    }
}
