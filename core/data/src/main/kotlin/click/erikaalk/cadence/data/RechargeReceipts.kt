package click.erikaalk.cadence.data

import click.erikaalk.cadence.provider.CampusTransaction
import click.erikaalk.cadence.provider.CampusTransactionPage
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.data.CampusRechargeReviews.Review
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** 按学校接口的日期范围逐段核对。分页途中新增流水会使偏移失效，需要重新查询。 */
class RechargeHistory(
    internal val accountKey: String,
    private val from: LocalDate,
    private val today: LocalDate,
    internal val request: SchoolAccounts.RechargeCheck,
) {
    var start = from
        private set
    var end = minOf(from.plusDays(30), today)
        private set
    var offset = 0
        private set
    var complete = false
        private set
    private var total: Int? = null
    private val seen = mutableSetOf<String>()
    private val matches = mutableMapOf<String, Long>()
    private val zone = ZoneId.of("Asia/Shanghai")

    class PageResult internal constructor(val check: SchoolAccounts.RechargeCheck, val accepted: Boolean)

    internal fun record(result: ProviderResult<CampusTransactionPage>, current: SchoolAccounts.RechargeCheck): PageResult {
        if (complete || !current.sameRequest(request)) return PageResult(current, false)
        val partial = when (result) {
            is ProviderResult.Success -> {
                val page = result.value
                if (page.accountKey != accountKey) return PageResult(current, false)
                if (accept(page)) return PageResult(current.withRecords(page.records), true)
                page.records
            }
            is ProviderResult.Failure -> {
                val credits = (result.error as? ProviderError.ParseFailed)?.credits
                if (credits == null || credits.accountKey != accountKey) return PageResult(current, false)
                credits.records
            }
        }
        // 同一页的其他异常记录会阻止继续支付，已查到的有效到账仍需保存。
        val dates = requestedDates()
        val records = partial.filter { it.id.isNotBlank() && it.occurredAt in dates }
        return PageResult(current.withRecords(records), false)
    }

    private fun requestedDates() = start.atStartOfDay(zone).toInstant().toEpochMilli()..<
        end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    internal fun validFor(source: String, account: String, expected: SchoolAccounts.RechargeCheck): Boolean {
        return complete && account == accountKey && request.belongsTo(source, account) && request.sameRequest(expected) &&
            from == Instant.ofEpochMilli(request.createdAt).atZone(zone).toLocalDate() && today == LocalDate.now(zone) &&
            expected.receipts?.recordIds.orEmpty().containsAll(matches.keys)
    }

    /** 旧版只保存多笔中最早的到账时间。必须在本次完整历史中找回该笔及至少另一笔。 */
    internal fun rebuild(receipts: RechargeReceipts): RechargeReceipts {
        val legacy = receipts.legacyEarliestAt ?: return receipts
        return if (complete && matches.size >= 2 && legacy in matches.values && matches.keys == receipts.recordIds) {
            receipts.copy(legacyEarliestAt = null)
        } else receipts
    }

    internal fun accept(page: CampusTransactionPage): Boolean {
        if (complete || page.accountKey != accountKey || (total != null && total != page.total)) return false
        val newOffset = offset + page.records.size
        if (newOffset > page.total || newOffset < offset) return false
        if (newOffset == page.total) {
            if (page.nextOffset != null) return false
        } else if (page.records.isEmpty() || page.nextOffset != newOffset) return false

        val dates = requestedDates()
        val incoming = mutableSetOf<String>()
        for (record in page.records) {
            if (record.occurredAt !in dates) return false
            if (record.id.isBlank() || record.id in seen || !incoming.add(record.id)) return false
            // 未知类别不能作为充值回执，也不能据此认定尚未到账。
            if (record.kind == "OTHER" && request.attempt.sameAmountSinceRequest(record)) return false
        }
        // 分段统计本段的记录数，流水编号在整次核对中唯一。
        seen.addAll(incoming)
        total = page.total
        if (page.nextOffset != null) {
            offset = newOffset
        } else {
            if (end == today) {
                complete = true
            } else {
                start = end.plusDays(1)
                end = minOf(start.plusDays(30), today)
                total = null
                offset = 0
            }
        }
        for (record in page.records) {
            if (request.attempt.matches(record)) matches[record.id] = record.occurredAt
        }
        return true
    }
}

/** 同一请求可能匹配多笔同额到账。仅缓存 Minto 已确认的流水。 */
@ConsistentCopyVisibility
data class RechargeReceipts internal constructor(
    val earliestAt: Long,
    internal val recordIds: Set<String>,
    internal val confirmedIds: Set<String> = emptySet(),
    internal val legacyEarliestAt: Long? = null,
) {
    init {
        require(recordIds.isNotEmpty() || legacyEarliestAt != null)
        require(recordIds.none { it.isBlank() } && recordIds.containsAll(confirmedIds))
    }

    val uniqueId get() = recordIds.singleOrNull()?.takeIf { legacyEarliestAt == null }
    internal val pending get() = recordIds - confirmedIds
    internal val allConfirmed get() = legacyEarliestAt == null && confirmedIds == recordIds

    override fun toString() = "RechargeReceipts(redacted)"

    internal fun reviewed(results: Map<String, Review>) =
        copy(confirmedIds = confirmedIds + recordIds.filter { results[it] == Review.CONFIRMED })

    internal fun writeTo(json: JSONObject) {
        json.put("receivedAt", earliestAt)
        uniqueId?.let { json.put("recordId", it) }
        json.put("recordIds", JSONArray(recordIds))
        json.put("confirmedIds", JSONArray(confirmedIds))
        legacyEarliestAt?.let { json.put("legacyEarliestAt", it) }
    }

    internal companion object {
        fun readFrom(json: JSONObject): RechargeReceipts? {
            if (!json.has("receivedAt")) return null
            val earliest = json.getLong("receivedAt")
            if (!json.has("recordIds")) {
                val id = json.optString("recordId").takeIf { it.isNotBlank() }
                return RechargeReceipts(earliest, setOfNotNull(id), legacyEarliestAt = earliest.takeIf { id == null })
            }
            return RechargeReceipts(
                earliest, json.getJSONArray("recordIds").ids(), json.getJSONArray("confirmedIds").ids(),
                if (json.has("legacyEarliestAt")) json.getLong("legacyEarliestAt") else null,
            )
        }

        private fun JSONArray.ids() = (0 until length()).mapTo(linkedSetOf()) { getString(it) }
    }
}

/** 学校流水精确到秒。 */
private fun AuthStore.RechargeAttempt.sameAmountSinceRequest(record: CampusTransaction) =
    record.amountMinor == amountMinor && record.occurredAt >= createdAt / 1000 * 1000

private fun AuthStore.RechargeAttempt.matches(record: CampusTransaction) =
    record.kind == "RECHARGE" && sameAmountSinceRequest(record)

internal fun AuthStore.RechargeAttempt.withRecords(records: List<CampusTransaction>): AuthStore.RechargeAttempt {
    val matching = records.filter { matches(it) }
    if (matching.isEmpty()) return this
    val ids = matching.mapTo(linkedSetOf()) { it.id }
    val earliest = matching.minOf { it.occurredAt }
    val updated = receipts?.copy(earliestAt = minOf(earliest, receipts.earliestAt), recordIds = receipts.recordIds + ids)
        ?: RechargeReceipts(earliest, ids)
    return if (updated == receipts) this else AuthStore.RechargeAttempt(amountMinor, createdAt, url, updated)
}
