package click.erikaalk.cadence.ui.plan

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import click.erikaalk.cadence.designsystem.component.CadencePage
import click.erikaalk.cadence.designsystem.component.CardGroup
import click.erikaalk.cadence.domain.planAgenda
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.PlanItem
import click.erikaalk.cadence.ui.Format
import click.erikaalk.cadence.ui.LocalToday
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoEmptyState

/**
 * 计划页（二级页）。课表页只看得到正在翻的那一周，这一页回答「接下来要做什么」：
 * 之前没做完的放最前面，今天和以后的按天分组，勾掉就算做完。
 */
@Composable
fun PlanScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val plans by graph.plans.observeAll().collectAsStateWithLifecycle(initialValue = null)
    val sheets = viewModel<PlanSheetState>(key = "planPage")
    val today = LocalToday.current
    val agenda = remember(plans, today) { plans?.let { planAgenda(it, today) } }

    val scroll = rememberScrollState()
    CadencePage(
        title = "计划",
        scrolledPx = { scroll.value.toFloat() },
        snap = scroll,
        onBack = onBack,
        actions = listOf(CoBarAction("添加计划", text = "添加", onClick = { sheets.add(today) })),
    ) { padding ->
        when {
            // Room 读一次比转圈还快，读到之前什么都不画
            agenda == null -> Unit

            agenda.overdue.isEmpty() && agenda.days.isEmpty() -> CoEmptyState(
                title = "暂无计划",
                actionText = "添加",
                onAction = { sheets.add(today) },
                modifier = Modifier.fillMaxSize().padding(padding),
            )

            else -> Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)) {
                if (agenda.overdue.isNotEmpty()) PlanGroup("之前没做完", agenda.overdue, sheets, showDate = true)
                agenda.days.forEach { (day, items) -> PlanGroup(Format.planDay(day, today), items, sheets) }
            }
        }
    }

    plans?.let { PlanSheets(sheets, it) }
}

@Composable
private fun PlanGroup(title: String, items: List<PlanItem>, sheets: PlanSheetState, showDate: Boolean = false) {
    CardGroup(title = title) {
        items.forEach { plan ->
            row { p -> PlanRow(plan, p, sheets, showDate) }
        }
    }
}
