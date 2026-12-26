package click.erikaalk.cadence.data

import click.erikaalk.cadence.provider.CampusTransaction
import click.erikaalk.cadence.provider.CampusTransactionPage
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RechargeReceiptsTest {
    private val attempt = AuthStore.RechargeAttempt(1000, 100_700, "https://example.org/")

    private fun record(id: String, at: Long, amount: Long = 1000, kind: String = "RECHARGE") =
        CampusTransaction(id, at, amount, kind, "", "", "", "")

    private fun checkOf(value: AuthStore.RechargeAttempt, account: String = "a", revision: Long = 1) =
        SchoolAccounts.RechargeCheck(value, "school", account, revision)

    @Test
    fun singleReceiptStopsPaymentWithoutBookkeeping() {
        val credited = attempt.withRecords(listOf(record("first", 110_000)))
        assertEquals("first", credited.receipts?.uniqueId)
        assertNull(checkOf(credited).paymentUrl)
        assertSame(credited, credited.withRecords(emptyList()))
        assertSame(credited, credited.withRecords(listOf(record("first", 110_000))))
    }

    @Test
    fun laterSameAmountOnAnotherPageCannotReopenPayment() {
        val recent = record("later", 800_000_000)
        val first = record("first", 110_000)
        val credited = attempt.withRecords(listOf(recent)).withRecords(listOf(first))
        assertEquals(RechargeReceipts(110_000, null), credited.receipts)
        assertEquals(credited.receipts, attempt.withRecords(listOf(first, recent)).receipts)
        assertNull(checkOf(credited).paymentUrl)
        assertSame(credited, credited.withRecords(listOf(recent)))
    }

    @Test
    fun ignorePriorAndUnrelatedRecordsButRespectSecondPrecision() {
        val pending = attempt.withRecords(listOf(
            record("earlier", 99_000), record("other", 101_000, 2000),
            record("purchase", 101_000, kind = "CONSUMPTION"),
        ))
        assertEquals(attempt.url, checkOf(pending).paymentUrl)
        assertNull(checkOf(pending.withRecords(listOf(record("same-second", 100_000)))).paymentUrl)
    }

    @Test
    fun oldRequestIsCheckedFromItsFirstDayWithoutGaps() {
        val from = LocalDate.of(2026, 1, 1)
        val history = RechargeHistory("a", from, from.plusDays(31))
        assertEquals(from, history.start)
        assertEquals(from.plusDays(30), history.end)
        assertTrue(history.accept(CampusTransactionPage("a", listOf(record("1", 110_000)), 2, 1)))
        assertEquals(1, history.offset)
        assertTrue(history.accept(CampusTransactionPage("a", listOf(record("2", 109_000)), 2, null)))
        assertEquals(0, history.offset)
        assertEquals(from.plusDays(31), history.start)
        assertFalse(history.complete)
        assertTrue(history.accept(CampusTransactionPage("a", emptyList(), 0, null)))
        assertTrue(history.complete)
    }

    @Test
    fun incompleteOrShiftedPagesCannotEnablePayment() {
        val day = LocalDate.of(2026, 1, 1)
        val first = CampusTransactionPage("a", listOf(record("1", 110_000)), 2, 1)
        for (last in listOf(
            first.copy(accountKey = "b", nextOffset = null),
            first.copy(total = 3, records = listOf(record("2", 120_000)), nextOffset = 2),
            first.copy(nextOffset = null),
            first.copy(records = emptyList(), nextOffset = null),
            first.copy(records = emptyList()),
        )) {
            val history = RechargeHistory("a", day, day)
            assertTrue(history.accept(first))
            assertFalse(history.accept(last))
            assertFalse(history.complete)
        }
    }

    @Test
    fun recheckMustReferToTheSameOrderAndAccount() {
        val expected = checkOf(attempt)
        assertTrue(expected.sameRequest(checkOf(attempt)))
        assertFalse(expected.sameRequest(checkOf(attempt, "b")))
        assertFalse(expected.sameRequest(checkOf(attempt, revision = 2)))
        assertFalse(expected.sameRequest(checkOf(AuthStore.RechargeAttempt(1000, 100_701, attempt.url))))
        assertFalse(expected.sameRequest(checkOf(AuthStore.RechargeAttempt(1000, 100_700, null))))
    }
}
