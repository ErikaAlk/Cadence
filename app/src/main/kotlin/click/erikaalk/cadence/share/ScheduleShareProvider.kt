package click.erikaalk.cadence.share

import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import click.erikaalk.cadence.data.PlanRepository
import click.erikaalk.cadence.data.PlanWrite
import click.erikaalk.cadence.data.PlanWriteOutcome
import click.erikaalk.cadence.data.ScheduleRepository.EventWrite
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.PLAN_ORDER
import click.erikaalk.cadence.domain.PlanText
import click.erikaalk.cadence.domain.calendarDaysBetween
import click.erikaalk.cadence.domain.classesBetween
import click.erikaalk.cadence.domain.planPeriods
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.PlanDraft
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
 * content://click.erikaalk.cadence.schedule/plans?from=<日期>&to=<日期>      读计划（READ_SCHEDULE）
 * content://click.erikaalk.cadence.schedule/plans                            写计划，可以批量（WRITE_SCHEDULE）
 * content://click.erikaalk.cadence.schedule/plans/<外部 ID>                  改完成状态、删（WRITE_SCHEDULE）
 * ```
 *
 * - 两个地址都分别检查读取和写入授权，原地址还要有系统权限。
 * - 加进来的活动是手动课程，同一个调用方、同一个名字的并成一门课（晚自习一周一次，不该是几十门课）。
 *   只能动调用方自己加的（ID 前面拼上调用方包名），碰不到教务课程。
 * - 数据全部经 [classesBetween]、[calendarDaysBetween] 走 `ActiveSessionResolver`：周次、单双周、
 *   隐藏课程、放假调休的判断和课表页、提醒是同一处（不变量 1、6、11）。
 * - 时间按本机时区换成毫秒给出去，调用方不必知道作息表。
 */
open class ScheduleShareProvider : ContentProvider() {

    private fun enforce(scope: AccessScope) {
        if (!allowed(scope)) throw SecurityException("请在 Cadence 中授权${scope.title}")
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        enforce(AccessScope.READ)
        val path = uri.pathSegments.singleOrNull()
        if (path == PATH_PLANS) return plans(uri)
        require(path == PATH_CLASSES || path == PATH_DAYS) { "只提供 $PATH_CLASSES、$PATH_DAYS 和 $PATH_PLANS" }
        val from = uri.getQueryParameter("from")?.toLongOrNull()
        val to = uri.getQueryParameter("to")?.toLongOrNull()
        require(from != null && to != null && to > from && to - from in 1L..MAX_RANGE_MS) {
            "from/to 要是毫秒时间戳，跨度不超过 8 天"
        }
        val zone = ZoneId.systemDefault()
        val repository = requireNotNull(context).graph.repository
        val resolver = if (path == PATH_DAYS) repository.calendarResolver(null)
            else runBlocking { repository.currentResolver() }
        val start = Instant.ofEpochMilli(from)
        val end = Instant.ofEpochMilli(to)
        if (path == PATH_DAYS) return days(resolver, start, end, zone)
        return classes(resolver, start, end, zone)
    }

    private fun days(resolver: ActiveSessionResolver, start: Instant, end: Instant, zone: ZoneId): Cursor {
        val cursor = MatrixCursor(DAY_COLUMNS)
        for (d in resolver.calendarDaysBetween(start, end, zone)) {
            cursor.addRow(arrayOf<Any?>(d.date.toString(), if (d.workday) 1 else 0, d.label))
        }
        return cursor
    }

    private fun classes(
        resolver: ActiveSessionResolver,
        start: Instant,
        end: Instant,
        zone: ZoneId,
    ): Cursor {
        val semester = resolver.schedule.semester?.name
        val cursor = MatrixCursor(COLUMNS)
        for ((c, startsAt, endsAt) in resolver.classesBetween(start, end, zone)) {
            cursor.addRow(arrayOf<Any?>(
                c.id,
                c.course.shownName,
                c.course.officialName,
                c.session.teacher,
                c.session.location,
                c.week,
                startsAt.toEpochMilli(),
                endsAt.toEpochMilli(),
                c.session.startPeriod,
                c.session.endPeriod,
                semester,
            ))
        }
        return cursor
    }

    /** [from, to) 这几天的计划；带 overdue=1 时，from 之前没做完的也一起给。 */
    private fun plans(uri: Uri): Cursor {
        val from = PlanText.date(requireNotNull(uri.getQueryParameter("from")) { "要给 from" })
        val to = PlanText.date(requireNotNull(uri.getQueryParameter("to")) { "要给 to" })
        require(to.isAfter(from)) { "to 要晚于 from" }
        val app = caller()
        val own = PlanRepository.externalId(app, "")
        val graph = requireNotNull(context).graph
        val cursor = MatrixCursor(PLAN_COLUMNS)
        runBlocking {
            val (semester, items) = graph.plans.window(from, to, uri.getQueryParameter("overdue") == "1")
            val resolver = graph.repository.calendarResolver(semester)
            for (plan in items.sortedWith(PLAN_ORDER)) {
                val periods = resolver.planPeriods(plan)
                val mine = plan.isFromApp && plan.source == app && plan.id.startsWith(own)
                cursor.addRow(arrayOf<Any?>(
                    if (mine) plan.id.removePrefix(own) else plan.id,
                    plan.title,
                    plan.note,
                    plan.date.toString(),
                    plan.start?.let { PlanText.time(it) },
                    plan.end?.let { PlanText.time(it) },
                    if (plan.done) 1 else 0,
                    if (mine) 1 else 0,
                    if (plan.edited) 1 else 0,
                    plan.source,
                    periods?.first,
                    periods?.last,
                    resolver.teachingWeekOf(plan.date),
                ))
            }
        }
        return cursor
    }

    override fun getType(uri: Uri): String = when (uri.pathSegments.firstOrNull()) {
        PATH_DAYS -> "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.day"
        PATH_PLANS -> "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.plan"
        else -> "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.class"
    }

    /**
     * 加一次活动，同一个 external_id 再加一遍就是改。放不进课表（学期外、放假、没有对得上的节次）
     * 返回 null，调用方自己提醒。
     */
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        enforce(AccessScope.WRITE)
        requireNotNull(values) { "没有内容" }
        if (uri.pathSegments.firstOrNull() == PATH_PLANS) return applyPlans(listOf(planPut(uri, values))).single().uri
        require(uri.pathSegments == listOf(PATH_EVENTS)) { "只能往 $PATH_EVENTS 和 $PATH_PLANS 写" }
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
        val graph = requireNotNull(context).graph
        return runBlocking {
            val written = graph.repository.putExternalEvent(
                app, externalId, title, location,
                LocalDateTime.ofInstant(Instant.ofEpochMilli(start), zone),
                LocalDateTime.ofInstant(Instant.ofEpochMilli(end), zone),
            )
            when (written) {
                EventWrite.OUTSIDE_SCHEDULE -> return@runBlocking null
                EventWrite.CHANGED -> graph.postCommit.onScheduleChanged()
                EventWrite.UNCHANGED -> Unit
            }
            uri.buildUpon().appendPath(externalId).build()
        }
    }

    /** 只有一件事走 update：把自己写入的一项计划标成做完或没做完。 */
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        enforce(AccessScope.WRITE)
        if (uri.pathSegments.firstOrNull() != PATH_PLANS) throw UnsupportedOperationException("改活动就再 insert 一次同一个 external_id")
        return applyPlans(listOf(planMark(uri, requireNotNull(values) { "没有内容" }))).single().changedCount()
    }

    /** 拿掉一次活动或一项计划，返回拿掉了几条（0 或 1）。 */
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        enforce(AccessScope.WRITE)
        if (uri.pathSegments.firstOrNull() == PATH_PLANS) return applyPlans(listOf(PlanWrite.Remove(planIdOf(uri)))).single().changedCount()
        val externalId = uri.pathSegments.takeIf { it.size == 2 && it[0] == PATH_EVENTS }?.get(1)
        require(externalId != null && EXTERNAL_ID.matches(externalId)) { "只能删 $PATH_EVENTS/<external_id>" }
        val app = caller()
        val graph = requireNotNull(context).graph
        return runBlocking {
            // 旧版的数据先并好：没删到的话课表也可能因为合并变了，照样要走后处理（不变量 10）
            val (merged, deleted) = graph.repository.deleteExternalEvent(app, externalId)
            if (merged || deleted) graph.postCommit.onScheduleChanged()
            if (deleted) 1 else 0
        }
    }

    /**
     * 计划的批量写入：排一周的计划在一个事务里，要么全部写进去，要么一项都不动。
     * 活动没有批量语义，还是系统默认的逐条执行。
     */
    override fun applyBatch(operations: ArrayList<ContentProviderOperation>): Array<ContentProviderResult> {
        enforce(AccessScope.WRITE)
        if (operations.none { it.uri.pathSegments.firstOrNull() == PATH_PLANS }) return super.applyBatch(operations)
        return applyPlans(operations.map(::planWrite)).toTypedArray()
    }

    private fun planWrite(operation: ContentProviderOperation): PlanWrite {
        val uri = operation.uri
        require(uri.pathSegments.firstOrNull() == PATH_PLANS) { "活动和计划不能写在同一批里" }
        fun values() = try {
            requireNotNull(operation.resolveValueBackReferences(emptyArray(), 0)) { "没有内容" }
        } catch (e: ArrayIndexOutOfBoundsException) {
            // 这个异常穿不过 Binder，会让 Cadence 进程崩溃
            throw IllegalArgumentException("计划的批量写入不支持反向引用", e)
        }
        return when {
            operation.isInsert -> planPut(uri, values())
            operation.isUpdate -> planMark(uri, values())
            operation.isDelete -> PlanWrite.Remove(planIdOf(uri))
            else -> throw IllegalArgumentException("计划只能 insert、update、delete")
        }
    }

    private fun planPut(uri: Uri, values: ContentValues): PlanWrite.Put {
        require(uri.pathSegments == listOf(PATH_PLANS)) { "写入计划时地址必须为 $PATH_PLANS，编号放在 external_id 里" }
        val id = values.getAsString("external_id")
        require(id != null && EXTERNAL_ID.matches(id)) { "external_id 要是 1-64 位字母、数字或 -_.:" }
        val draft = PlanDraft(
            title = values.getAsString("title")?.trim().orEmpty(),
            note = values.getAsString("note")?.trim()?.takeIf { it.isNotEmpty() },
            date = PlanText.date(requireNotNull(values.getAsString("date")) { "要给 date" }),
            start = values.getAsString("start_time")?.let { PlanText.time(it) },
            end = values.getAsString("end_time")?.let { PlanText.time(it) },
        )
        return PlanWrite.Put(id, draft, updateOnly = values.containsKey("update_only") && values.planFlag("update_only"))
    }

    private fun planMark(uri: Uri, values: ContentValues) = PlanWrite.Mark(planIdOf(uri), values.planFlag("done"))

    // getAsInteger 会截断小数和超出 Int 范围的整数。
    private fun ContentValues.planFlag(key: String): Boolean = when (getAsString(key)) {
        "0" -> false
        "1" -> true
        else -> throw IllegalArgumentException("$key 必须是 0 或 1")
    }

    private fun planIdOf(uri: Uri): String {
        val id = uri.pathSegments.takeIf { it.size == 2 }?.get(1)
        require(id != null && EXTERNAL_ID.matches(id)) { "要写成 $PATH_PLANS/<external_id>" }
        return id
    }

    /** 每一项的结果写在返回地址的 outcome 上：applied、kept（本人改过或做完了，没动）、missing（没有这一项）。 */
    private fun applyPlans(writes: List<PlanWrite>): List<ContentProviderResult> {
        val app = caller()
        val packages = context!!.packageManager
        val name = try {
            packages.getApplicationLabel(packages.getApplicationInfo(app, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            // 这个异常穿不过 Binder，会让 Cadence 进程崩溃；这样调用方能看到明确的拒绝
            throw IllegalArgumentException("认不出调用方", e)
        }
        val graph = requireNotNull(context).graph
        val outcomes = runBlocking { graph.plans.applyFromApp(app, name, writes) }
        return writes.zip(outcomes) { write, outcome ->
            ContentProviderResult(
                Uri.parse("content://${if (this is ConnectedScheduleProvider) CONNECTED_AUTHORITY else AUTHORITY}/$PATH_PLANS").buildUpon()
                    .appendPath(write.externalId)
                    .appendQueryParameter("outcome", outcome.wireName())
                    .build(),
            )
        }
    }

    private fun PlanWriteOutcome.wireName() = when (this) {
        PlanWriteOutcome.APPLIED -> "applied"
        PlanWriteOutcome.KEPT_BY_USER -> "kept"
        PlanWriteOutcome.MISSING -> "missing"
    }

    private fun ContentProviderResult.changedCount(): Int =
        if (uri!!.getQueryParameter("outcome") == PlanWriteOutcome.APPLIED.wireName()) 1 else 0

    /** 活动的 ID 和它并进的那门课都带上调用方包名：一个应用只能改、删自己加的。计划也一样。 */
    private fun caller(): String = requireNotNull(callingPackage) { "认不出调用方" }

    companion object {
        const val AUTHORITY = "click.erikaalk.cadence.schedule"
        const val CONNECTED_AUTHORITY = "click.erikaalk.cadence.access.schedule"
        const val PERMISSION = "click.erikaalk.cadence.permission.READ_SCHEDULE"
        const val WRITE_PERMISSION = "click.erikaalk.cadence.permission.WRITE_SCHEDULE"
        const val PATH_CLASSES = "classes"
        const val PATH_DAYS = "days"
        const val PATH_EVENTS = "events"
        const val PATH_PLANS = "plans"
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

        /** [PATH_PLANS] 的列，约定同上。 */
        val PLAN_COLUMNS = arrayOf(
            "plan_id",        // 调用方自己写入的就是它的 external_id；别的是不透明的 ID，只能看
            "title",
            "note",
            "date",           // yyyy-MM-dd
            "start_time",     // HH:mm，当天待办为空
            "end_time",
            "done",           // 1 或 0
            "mine",           // 是不是调用方自己写入的：1 或 0
            "edited",         // 本人在 Cadence 里改过内容：1 或 0
            "source",         // 写入它的应用包名，本人加的是 user
            "start_period",   // 落到课表网格的第几节；落不到格子上（待办、午休、深夜）为空
            "end_period",
            "week",           // 那天是第几教学周，学期外为空：课表页翻不到，只在计划页看得到
        )
    }
}

class ConnectedScheduleProvider : ScheduleShareProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        accessStatus(method, arg, AccessScope.READ, AccessScope.WRITE)
}
