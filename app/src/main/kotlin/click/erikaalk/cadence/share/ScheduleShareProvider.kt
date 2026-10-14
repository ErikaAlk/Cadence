package click.erikaalk.cadence.share

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import click.erikaalk.cadence.CadenceApp
import click.erikaalk.cadence.CadenceGraph
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.calendarDaysBetween
import click.erikaalk.cadence.domain.classesBetween
import click.erikaalk.cadence.domain.eventSlot
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 给别的应用读课表、往课表里加活动的接口。拾笺用它判断「现在在上哪节课」：上课时拍的照片带上课程信息，
 * 快递短信等这段课上完再提醒；「没课的同学参加」的讲座查过没课，就加进课表、由课表提醒。
 * 拾笺还把校历上哪天上班传给宿舍 HA，定当晚几点断电。
 *
 * ```
 * content://click.erikaalk.cadence.schedule/classes?from=<毫秒>&to=<毫秒>   读课（READ_SCHEDULE）
 * content://click.erikaalk.cadence.schedule/days?from=<毫秒>&to=<毫秒>      读校历上的日子（READ_SCHEDULE）
 * content://click.erikaalk.cadence.schedule/events                           加、改（WRITE_SCHEDULE）
 * content://click.erikaalk.cadence.schedule/events/<外部 ID>                 删（WRITE_SCHEDULE）
 * ```
 *
 * - 读要 [PERMISSION]，写要 [WRITE_PERMISSION]，都是 dangerous 级，用户在调用方那边点允许。
 * - 加进来的活动是手动课程，同一个调用方、同一个名字的并成一门课（晚自习一周一次，不该是几十门课）。
 *   只能动调用方自己加的（ID 前面拼上调用方包名），碰不到教务课程。
 * - 数据全部经 [classesBetween]、[calendarDaysBetween] 走 `ActiveSessionResolver`：周次、单双周、
 *   隐藏课程、放假调休的判断和课表页、提醒是同一处（不变量 1、6、11）。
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
        val path = uri.pathSegments.singleOrNull()
        require(path == PATH_CLASSES || path == PATH_DAYS) { "只提供 $PATH_CLASSES 和 $PATH_DAYS" }
        val from = uri.getQueryParameter("from")?.toLongOrNull()
        val to = uri.getQueryParameter("to")?.toLongOrNull()
        require(from != null && to != null && to > from && to - from <= MAX_RANGE_MS) {
            "from/to 要是毫秒时间戳，跨度不超过 8 天"
        }
        val zone = ZoneId.systemDefault()
        val resolver = runBlocking { graph().repository.currentResolver() }
        val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(from), zone)
        val end = LocalDateTime.ofInstant(Instant.ofEpochMilli(to), zone)
        return if (path == PATH_DAYS) days(resolver, start, end) else classes(resolver, start, end, zone)
    }

    private fun days(resolver: ActiveSessionResolver, start: LocalDateTime, end: LocalDateTime): Cursor {
        val cursor = MatrixCursor(DAY_COLUMNS)
        for (d in resolver.calendarDaysBetween(start, end)) {
            cursor.addRow(arrayOf<Any?>(d.date.toString(), if (d.workday) 1 else 0, d.label))
        }
        return cursor
    }

    private fun classes(
        resolver: ActiveSessionResolver,
        start: LocalDateTime,
        end: LocalDateTime,
        zone: ZoneId,
    ): Cursor {
        val semester = resolver.schedule.semester?.name
        val cursor = MatrixCursor(COLUMNS)
        for (c in resolver.classesBetween(start, end)) {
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

    override fun getType(uri: Uri): String =
        if (uri.pathSegments == listOf(PATH_DAYS)) "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.day"
        else "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.class"

    /**
     * 加一次活动，同一个 external_id 再加一遍就是改。放不进课表（学期外、放假、没有对得上的节次）
     * 返回 null，调用方自己提醒。
     */
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        require(uri.pathSegments == listOf(PATH_EVENTS)) { "只能往 $PATH_EVENTS 写" }
        requireNotNull(values) { "没有内容" }
        val externalId = values.getAsString("external_id")
        require(externalId != null && EXTERNAL_ID.matches(externalId)) { "external_id 要是 1-64 位字母、数字或 -_.:" }
        val title = values.getAsString("title")?.trim()?.take(MAX_TEXT)
        require(!title.isNullOrEmpty()) { "title 不能为空" }
        val start = values.getAsLong("start_ms")
        val end = values.getAsLong("end_ms")
        require(start != null && end != null && end > start) { "start_ms/end_ms 要是毫秒时间戳，结束晚于开始" }
        val location = values.getAsString("location")?.trim()?.take(MAX_TEXT)?.takeIf { it.isNotEmpty() }
        val app = caller()

        val zone = ZoneId.systemDefault()
        val graph = graph()
        return runBlocking {
            val slot = graph.repository.currentResolver().eventSlot(
                LocalDateTime.ofInstant(Instant.ofEpochMilli(start), zone),
                LocalDateTime.ofInstant(Instant.ofEpochMilli(end), zone),
            ) ?: return@runBlocking null
            graph.repository.putExternalEvent(app, externalId, title, location, slot)
            graph.postCommit.onScheduleChanged()
            uri.buildUpon().appendPath(externalId).build()
        }
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("改活动就再 insert 一次同一个 external_id")

    /** 拿掉一次活动，返回拿掉了几条（0 或 1）。 */
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val externalId = uri.pathSegments.takeIf { it.size == 2 && it[0] == PATH_EVENTS }?.get(1)
        require(externalId != null && EXTERNAL_ID.matches(externalId)) { "只能删 $PATH_EVENTS/<external_id>" }
        val app = caller()
        val graph = graph()
        return runBlocking {
            // 旧版的数据先并好：没删到的话课表也可能因为合并变了，照样要走后处理（不变量 10）
            val merged = graph.repository.mergeExternalEvents()
            val deleted = graph.repository.deleteExternalEvent(app, externalId)
            if (merged || deleted) graph.postCommit.onScheduleChanged()
            if (deleted) 1 else 0
        }
    }

    /** 活动的 ID 和它并进的那门课都带上调用方包名：一个应用只能改、删自己加的。 */
    private fun caller(): String = requireNotNull(callingPackage) { "认不出调用方" }

    companion object {
        const val AUTHORITY = "click.erikaalk.cadence.schedule"
        const val PERMISSION = "click.erikaalk.cadence.permission.READ_SCHEDULE"
        const val WRITE_PERMISSION = "click.erikaalk.cadence.permission.WRITE_SCHEDULE"
        const val PATH_CLASSES = "classes"
        const val PATH_DAYS = "days"
        const val PATH_EVENTS = "events"
        private val EXTERNAL_ID = Regex("[A-Za-z0-9_.:-]{1,64}")
        private const val MAX_TEXT = 60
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

        /** [PATH_DAYS] 的列，约定同上。 */
        val DAY_COLUMNS = arrayOf(
            "date",           // yyyy-MM-dd，本机时区的日子
            "workday",        // 按校历上不上班：1 或 0（调休补班的周末是 1，放假是 0）
            "label",          // 放假、调休那天校历上的短名（「国庆」「调休」），平常日子为空
        )
    }
}
