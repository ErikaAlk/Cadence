package click.erikaalk.cadence.share

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.domain.classesBetween
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 给别的应用读课表的只读接口。拾笺用它判断「现在在上哪节课」：上课时拍的照片带上课程信息，
 * 快递短信等这段课上完再提醒。
 *
 * ```
 * content://click.erikaalk.cadence.schedule/classes?from=<毫秒>&to=<毫秒>
 * ```
 *
 * - 只读，没有增删改。调用方要有 [PERMISSION]（dangerous 级，用户在调用方那边点允许）。
 * - 数据全部经 [classesBetween] 走 `ActiveSessionResolver`：周次、单双周、隐藏课程的判断
 *   和课表页、提醒是同一处（不变量 1、6）。
 * - 时间按本机时区换成毫秒给出去，调用方不必知道作息表。
 */
class ScheduleShareProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        require(uri.pathSegments == listOf(PATH_CLASSES)) { "只提供 $PATH_CLASSES" }
        val from = uri.getQueryParameter("from")?.toLongOrNull()
        val to = uri.getQueryParameter("to")?.toLongOrNull()
        require(from != null && to != null && to > from && to - from <= MAX_RANGE_MS) {
            "from/to 要是毫秒时间戳，跨度不超过 8 天"
        }
        val zone = ZoneId.systemDefault()
        val graph = graph()
        val resolver = runBlocking { graph.repository.currentResolver() }
        val semester = resolver.schedule.semester?.name

        val cursor = MatrixCursor(COLUMNS)
        val classes = resolver.classesBetween(
            LocalDateTime.ofInstant(Instant.ofEpochMilli(from), zone),
            LocalDateTime.ofInstant(Instant.ofEpochMilli(to), zone),
        )
        for (c in classes) {
            cursor.addRow(arrayOf<Any?>(
                c.id,
                c.course.shownName,
                c.course.officialName,
                c.session.teacher,
                c.session.location,
                c.week,
                c.start.atZone(zone).toInstant().toEpochMilli(),
                c.end.atZone(zone).toInstant().toEpochMilli(),
                c.session.startPeriod,
                c.session.endPeriod,
                semester,
            ))
        }
        return cursor
    }

    /**
     * 别的应用来查时本进程可能刚被拉起：provider 比 Application.onCreate 先建好，
     * 查询有可能赶在 graph 赋值之前到。等一会儿，不直接崩在调用方脸上。
     */
    private fun graph(): CadenceGraph {
        val app = context!!.applicationContext as CadenceApp
        repeat(50) {
            try {
                return app.graph
            } catch (e: UninitializedPropertyAccessException) {
                Thread.sleep(20)
            }
        }
        return app.graph
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.class"

    override fun insert(uri: Uri, values: ContentValues?): Uri =
        throw UnsupportedOperationException("课表只读")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("课表只读")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("课表只读")

    companion object {
        const val AUTHORITY = "click.erikaalk.cadence.schedule"
        const val PERMISSION = "click.erikaalk.cadence.permission.READ_SCHEDULE"
        const val PATH_CLASSES = "classes"
        private const val MAX_RANGE_MS = 8L * 24 * 60 * 60 * 1000

        /** 列顺序是对外约定，只许在末尾加，不许改名、挪位。 */
        val COLUMNS = arrayOf(
            "class_id",       // 这节课在这一天的唯一键：session@日期
            "course",         // 显示名（用户改过的名字优先）
            "official_name",  // 教务上的原名
            "teacher",
            "location",
            "week",           // 第几教学周
            "start_ms",
            "end_ms",
            "start_period",
            "end_period",
            "semester",
        )
    }
}
