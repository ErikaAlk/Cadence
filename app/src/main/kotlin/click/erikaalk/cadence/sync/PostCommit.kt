package click.erikaalk.cadence.sync

import android.content.Context
import androidx.glance.appwidget.updateAll
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.data.SchedulePostCommit
import click.erikaalk.cadence.widget.NextClassWidget
import click.erikaalk.cadence.widget.TodayWidget
import click.erikaalk.cadence.widget.requestWidgetReload

/**
 * 课表变了之后必须走完的一串。少一步就会出现"调课了但还按老时间提醒"。
 */
class AppPostCommit(
    private val context: Context,
    private val graph: CadenceGraph,
) : SchedulePostCommit {

    override suspend fun onScheduleChanged() {
        refreshWidgets()
        // 先取消旧的再按新课表重排，reschedule 内部就是"重算一遍"
        graph.reminders.reschedule()
    }

    suspend fun refreshWidgets() {
        requestWidgetReload()
        runCatching { NextClassWidget().updateAll(context) }
        runCatching { TodayWidget().updateAll(context) }
    }
}
