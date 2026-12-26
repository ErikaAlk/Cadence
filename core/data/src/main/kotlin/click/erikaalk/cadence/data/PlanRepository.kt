package click.erikaalk.cadence.data

import androidx.room.withTransaction
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.data.db.toEntity
import click.erikaalk.cadence.data.db.toModel
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.PlanItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 别的应用对自己写入的一项计划要做的事。[externalId] 是它自己起的 ID。 */
sealed interface PlanWrite {
    val externalId: String

    /**
     * 写入，同一个 ID 再写一遍就是改。[updateOnly] 表示调用方要改的是已有的一项：
     * 本人已经删掉的话报没有这一项，不要新建，否则删掉的计划会被写回来。
     */
    data class Put(override val externalId: String, val draft: PlanDraft, val updateOnly: Boolean = false) : PlanWrite

    data class Remove(override val externalId: String) : PlanWrite

    /** 本人在聊天里说做完了、没做完。 */
    data class Mark(override val externalId: String, val done: Boolean) : PlanWrite
}

enum class PlanWriteOutcome {
    APPLIED,

    /** 本人改过或者勾了完成，这项没动。 */
    KEPT_BY_USER,

    /** 没有这一项：本人删了，或者 ID 写错了。 */
    MISSING,
}

/**
 * 计划读写。和课表是两张表：计划写入不改课表，所以不走课表的后处理链（不变量 10），提醒和小组件不用重算。
 *
 * **本人的决定别的应用盖不掉**，这条只在 [applyFromApp] 一处：本人改过内容或勾了完成的（[PlanItem.isHeldByUser]），
 * 写入它的应用再写、再删都不动，结果告诉调用方。
 */
class PlanRepository(private val db: CadenceDatabase) {

    private val plans = db.plans().observeAll().map { rows -> rows.map { it.toModel() } }

    // Room 串行执行写事务。相邻批次在同一毫秒创建的计划也要能区分。
    private var lastCreatedAt = Instant.MIN

    fun observeAll(): Flow<List<PlanItem>> = plans

    /** [from] 到 [until]（不含）之间的计划。 */
    suspend fun between(from: LocalDate, until: LocalDate): List<PlanItem> =
        db.plans().between(from.toEpochDay(), until.toEpochDay()).map { it.toModel() }

    /** 计划和用于标注周次的学期取自同一份数据库快照。 */
    suspend fun window(from: LocalDate, until: LocalDate, includeOverdue: Boolean) = db.withTransaction {
        val items = if (includeOverdue) {
            db.plans().includingOverdue(from.toEpochDay(), until.toEpochDay()).map { it.toModel() }
        } else between(from, until)
        db.semesters().activeNow()?.toModel() to items
    }

    // ── 本人在 Cadence 里 ────────────────────────────────────

    suspend fun add(draft: PlanDraft): String {
        val now = Instant.now()
        val id = UUID.randomUUID().toString()
        db.plans().upsert(
            listOf(PlanItem(id = id, source = PlanItem.SOURCE_USER, createdAt = now, updatedAt = now, draft = draft).toEntity()),
        )
        return id
    }

    /**
     * 本人改了内容。别的应用写入的这一项从此归本人，它再写也不会改回去。
     * 打开面板什么都没改就保存不算改过，不然这一项就白白冻结了。
     */
    suspend fun edit(original: PlanItem, draft: PlanDraft) = db.withTransaction {
        // 是否亲自修改以打开时的内容为准。待确认的时间在保存时必定经过本人选择。
        if (original.unconfirmedTime == null && draft == original.draft) return@withTransaction
        val current = currentItem(original) ?: return@withTransaction
        val timeChanged = original.unconfirmedTime != null || draft.start != original.start || draft.end != original.end
        val merged = PlanDraft(
            title = if (draft.title == original.title) current.title else draft.title,
            note = if (draft.note == original.note) current.note else draft.note,
            date = if (draft.date == original.date) current.date else draft.date,
            start = if (timeChanged) draft.start else current.start,
            end = if (timeChanged) draft.end else current.end,
        )
        val changed = current.with(merged, keepUnconfirmed = !timeChanged).copy(edited = current.isFromApp)
        if (current == changed) return@withTransaction
        db.plans().upsert(listOf(changed.copy(updatedAt = maxOf(current.createdAt, Instant.now())).toEntity()))
    }

    suspend fun setDone(original: PlanItem, done: Boolean) {
        db.withTransaction { mark(currentItem(original), done) }
    }

    suspend fun delete(original: PlanItem) = db.withTransaction {
        // 确认删除时看到的内容也必须仍然有效。
        if (currentItem(original) == original) db.plans().delete(original.id)
    }

    private suspend fun currentItem(original: PlanItem): PlanItem? =
        db.plans().byId(original.id)?.toModel()?.takeIf(original::sameRecordAs)

    // ── 别的应用 ─────────────────────────────────────────────

    /**
     * 一次写入的全部内容在一个事务里：排一周的计划要么全部写进去，要么一项都不动，课表上不会留下半周。
     * 只能动 [app] 自己写入的（ID 前面拼上包名）。
     */
    suspend fun applyFromApp(app: String, appName: String, writes: List<PlanWrite>): List<PlanWriteOutcome> =
        db.withTransaction {
            val now = Instant.now()
            writes.map { write ->
                val id = externalId(app, write.externalId)
                val current = db.plans().byId(id)?.toModel()
                require(current == null || current.isFromApp && current.source == app) { "计划来源与写入应用不一致" }
                when (write) {
                    is PlanWrite.Put -> put(id, app, appName, current, write, now)
                    is PlanWrite.Remove -> remove(id, current)
                    is PlanWrite.Mark -> mark(current, write.done)
                }
            }
        }

    private suspend fun put(id: String, app: String, appName: String, current: PlanItem?, write: PlanWrite.Put, at: Instant): PlanWriteOutcome {
        if (current?.isHeldByUser == true) return PlanWriteOutcome.KEPT_BY_USER
        if (current == null && write.updateOnly) return PlanWriteOutcome.MISSING
        val item = if (current == null) {
            val created = maxOf(at, lastCreatedAt.plusMillis(1))
            lastCreatedAt = created
            PlanItem(id = id, source = app, sourceName = appName, createdAt = created, updatedAt = created, draft = write.draft)
        } else {
            // 对外查询把待确认时间显示为待办。原样写回时仍保留已知分钟。
            val changed = current.with(write.draft, keepUnconfirmed = write.draft.start == null).copy(sourceName = appName)
            if (changed == current) return PlanWriteOutcome.APPLIED
            changed.copy(updatedAt = maxOf(current.createdAt, at))
        }
        db.plans().upsert(listOf(item.toEntity()))
        return PlanWriteOutcome.APPLIED
    }

    private suspend fun remove(id: String, current: PlanItem?): PlanWriteOutcome {
        if (current == null) return PlanWriteOutcome.MISSING
        if (current.isHeldByUser) return PlanWriteOutcome.KEPT_BY_USER
        db.plans().delete(id)
        return PlanWriteOutcome.APPLIED
    }

    private suspend fun mark(current: PlanItem?, done: Boolean): PlanWriteOutcome {
        if (current == null) return PlanWriteOutcome.MISSING
        if (current.done == done) return PlanWriteOutcome.APPLIED
        db.plans().upsert(listOf(current.copy(done = done, updatedAt = maxOf(current.createdAt, Instant.now())).toEntity()))
        return PlanWriteOutcome.APPLIED
    }

    companion object {
        /** 别的应用写入的计划在库里的 ID：只能碰到自己的那些。 */
        fun externalId(app: String, id: String) = "ext:$app:$id"
    }
}

private fun PlanItem(
    id: String,
    source: String,
    sourceName: String? = null,
    createdAt: Instant,
    updatedAt: Instant,
    draft: PlanDraft,
) = PlanItem(
    id = id,
    source = source,
    sourceName = sourceName,
    title = draft.title,
    note = draft.note,
    date = draft.date,
    start = draft.start,
    end = draft.end,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun PlanItem.with(draft: PlanDraft, keepUnconfirmed: Boolean) = copy(
    title = draft.title,
    note = draft.note,
    date = draft.date,
    start = draft.start,
    end = draft.end,
    unconfirmedTime = unconfirmedTime.takeIf { keepUnconfirmed },
)
