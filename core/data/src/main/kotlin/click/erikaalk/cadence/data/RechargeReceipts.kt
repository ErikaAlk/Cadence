package click.erikaalk.cadence.data

import click.erikaalk.cadence.provider.CampusTransaction
import click.erikaalk.cadence.provider.CampusTransactionPage
import java.time.LocalDate

/** 按学校接口的日期范围逐段核对。分页途中新增流水会使偏移失效，需要重新查询。 */
class RechargeHistory(private val accountKey: String, from: LocalDate, private val today: LocalDate) {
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

    fun accept(page: CampusTransactionPage): Boolean {
        if (complete || page.accountKey != accountKey || (total != null && total != page.total)) return false
        total = page.total
        if (page.records.any { !seen.add(it.id) }) return false
        if (page.nextOffset != null) {
            if (seen.size <= offset || seen.size >= page.total || page.nextOffset != seen.size) return false
            offset = seen.size
        } else {
            if (seen.size != page.total) return false
            if (end == today) {
                complete = true
            } else {
                start = end.plusDays(1)
                end = minOf(start.plusDays(30), today)
                total = null
                seen.clear()
                offset = 0
            }
        }
        return true
    }
}

/** 学校流水精确到秒。多笔同额充值只用于阻止重复付款，不自动选定记账流水。 */
data class RechargeReceipts(val earliestAt: Long, val uniqueId: String?) {
    fun merge(other: RechargeReceipts) = RechargeReceipts(
        minOf(earliestAt, other.earliestAt),
        uniqueId?.takeIf { it == other.uniqueId },
    )
}

internal fun AuthStore.RechargeAttempt.withRecords(records: List<CampusTransaction>): AuthStore.RechargeAttempt {
    var seen = receipts
    for (record in records) {
        if (record.kind != "RECHARGE" || record.amountMinor != amountMinor ||
            record.occurredAt < createdAt / 1000 * 1000
        ) continue
        val match = RechargeReceipts(record.occurredAt, record.id)
        seen = seen?.merge(match) ?: match
    }
    return if (seen == receipts) this else AuthStore.RechargeAttempt(amountMinor, createdAt, url, seen)
}
