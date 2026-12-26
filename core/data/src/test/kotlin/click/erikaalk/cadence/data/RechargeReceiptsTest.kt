package click.erikaalk.cadence.data

import click.erikaalk.cadence.provider.CampusTransaction
import click.erikaalk.cadence.provider.CampusTransactionPage
import click.erikaalk.cadence.provider.CampusCredits
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.data.CampusRechargeReviews.Review
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RechargeReceiptsTest {
    private val attempt = AuthStore.RechargeAttempt(1000, 100_700, "https://example.org/")

    private fun record(id: String, at: Long, amount: Long = 1000, kind: String = "RECHARGE") =
        CampusTransaction(id, at, amount, kind, "", "", "", "")

    private fun checkOf(value: AuthStore.RechargeAttempt, account: String = "a", revision: Long = 1) =
        SchoolAccounts.RechargeCheck(value, "school", account, revision)

    @Test
    fun savedInvalidPaymentAddressCannotBeOpenedAgain() {
        val pending = AuthStore.RechargeAttempt(1000, 100_700, "https://")
        assertNull(checkOf(pending).paymentUrl)
        assertTrue(checkOf(pending).sameRequest(checkOf(pending)))
    }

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
        assertEquals(RechargeReceipts(110_000, setOf("first", "later")), credited.receipts)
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
    fun unknownCreditOfSameAmountBlocksPaymentWithoutConfirmingReceipt() {
        val day = LocalDate.of(1970, 1, 1)
        val history = RechargeHistory("a", day, day, checkOf(attempt))
        val unknown = record("unknown", 100_000, kind = "OTHER")
        assertFalse(history.accept(CampusTransactionPage("a", listOf(unknown), 1, null)))
        assertFalse(history.complete)
        assertNull(attempt.withRecords(listOf(unknown)).receipts)
        val unrelated = listOf(record("prior", 99_000, kind = "OTHER"), record("different", 101_000, 2000, "OTHER"))
        assertTrue(history.accept(CampusTransactionPage("a", unrelated, 2, null)))
    }

    @Test
    fun oldRequestIsCheckedFromItsFirstDayWithoutGaps() {
        val from = LocalDate.of(1970, 1, 1)
        val history = RechargeHistory("a", from, from.plusDays(31), checkOf(attempt))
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
    fun parsingFailureOnlyRetainsEligibleCreditsAndNeverCompletesHistory() {
        val day = LocalDate.of(1970, 1, 1)
        val check = checkOf(attempt)
        val history = RechargeHistory("a", day, day, check)
        val records = listOf(record("credit", 110_000), record("prior", 99_000), record("later", 86_400_000))
        fun failure(account: String) = ProviderResult.Failure(ProviderError.ParseFailed("流水不完整", CampusCredits(account, records)))
        val result = history.record(failure("a"), check)
        assertFalse(result.accepted)
        assertFalse(history.complete)
        assertEquals("credit", result.check.receipts?.uniqueId)
        assertNull(result.check.paymentUrl)
        assertNull(history.record(failure("other"), check).check.receipts)
        assertNull(history.record(failure("a"), checkOf(attempt, revision = 2)).check.receipts)
    }

    @Test
    fun invalidPageKeepsValidSameAccountReceiptsEvenIfTheyDisappearOnRetry() {
        val day = LocalDate.of(1970, 1, 1)
        val check = checkOf(attempt)
        val credit = record("credit", 110_000)
        val invalid = record("another-day", 86_400_000)
        val mixed = CampusTransactionPage("a", listOf(credit, invalid), 2, null)
        val history = RechargeHistory("a", day, day, check)
        val result = history.record(ProviderResult.Success(mixed), check)
        assertFalse(result.accepted)
        assertFalse(history.complete)
        assertEquals("credit", result.check.receipts?.uniqueId)
        val retry = RechargeHistory("a", day, day, result.check)
        val retried = retry.record(ProviderResult.Success(CampusTransactionPage("a", emptyList(), 0, null)), result.check)
        assertTrue(retried.accepted)
        assertNull(retried.check.paymentUrl)
        assertNull(history.record(ProviderResult.Success(mixed.copy(accountKey = "other")), check).check.receipts)
        assertNull(history.record(ProviderResult.Success(mixed), checkOf(attempt, revision = 2)).check.receipts)
    }

    @Test
    fun historyRejectsRecordsOutsideTheRequestedDatesAndReusedIdsAcrossMonths() {
        val from = LocalDate.of(1970, 1, 1)
        val last = from.plusDays(31)
        val midnight = last.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val history = RechargeHistory("a", from, last, checkOf(attempt))
        val january = record("original", midnight - 1000, -100, "CONSUMPTION")
        val february = record("next", midnight, -100, "CONSUMPTION")
        fun acceptOne(transaction: CampusTransaction) =
            history.accept(CampusTransactionPage("a", listOf(transaction), 1, null))

        assertTrue(acceptOne(january))
        assertFalse(acceptOne(january))
        assertFalse(acceptOne(january.copy(id = "other")))
        assertFalse(acceptOne(february.copy(id = january.id)))
        assertFalse(acceptOne(february.copy(occurredAt = midnight + 86_400_000)))
        assertFalse(history.complete)
        assertTrue(acceptOne(february))
        assertTrue(history.complete)
    }

    @Test
    fun incompleteOrShiftedPagesCannotEnablePayment() {
        val day = LocalDate.of(1970, 1, 1)
        val first = CampusTransactionPage("a", listOf(record("1", 110_000)), 2, 1)
        for (last in listOf(
            first.copy(accountKey = "b", nextOffset = null),
            first.copy(total = 3, records = listOf(record("2", 120_000)), nextOffset = 2),
            first.copy(nextOffset = null),
            first.copy(records = emptyList(), nextOffset = null),
            first.copy(records = emptyList()),
        )) {
            val history = RechargeHistory("a", day, day, checkOf(attempt))
            assertTrue(history.accept(first))
            assertFalse(history.accept(last))
            assertFalse(history.complete)
        }
    }

    @Test
    fun confirmationsSurviveStorageAndOnlyUnconfirmedRecordsAreQueriedAgain() {
        val credited = attempt.withRecords(listOf(record("a", 110_000), record("b", 120_000), record("c", 130_000)))
        val partial = checkNotNull(credited.receipts).reviewed(
            mapOf("a" to Review.UNAVAILABLE, "b" to Review.CONFIRMED, "c" to Review.UNCONFIRMED),
        )
        val json = JSONObject().also(partial::writeTo)
        val restored = checkNotNull(RechargeReceipts.readFrom(JSONObject(json.toString())))
        assertEquals(partial, restored)
        assertEquals(setOf("a", "c"), restored.pending)
        val saved = AuthStore.RechargeAttempt(attempt.amountMinor, attempt.createdAt, attempt.url, restored)
        val review = SchoolAccounts.RechargeReview(checkOf(saved), 1)
        assertEquals(1, review.confirmed)
        assertEquals(3, review.total)
        assertFalse(review.cleared)
        assertNull(review.check.paymentUrl)
        val added = checkNotNull(saved.withRecords(listOf(record("d", 140_000))).receipts)
        assertEquals(setOf("a", "c", "d"), added.pending)
        assertFalse(added.reviewed(mapOf("a" to Review.CONFIRMED, "c" to Review.CONFIRMED)).allConfirmed)
        assertTrue(added.reviewed(added.pending.associateWith { Review.CONFIRMED }).allConfirmed)
    }

    @Test
    fun legacySingleAndPendingAttemptsKeepTheirIdentity() {
        val json = JSONObject()
        assertNull(RechargeReceipts.readFrom(json))
        json.put("receivedAt", 110_000L).put("recordId", "old")
        val restored = checkNotNull(RechargeReceipts.readFrom(json))
        assertEquals("old", restored.uniqueId)
        assertTrue(restored.reviewed(mapOf("old" to Review.CONFIRMED)).allConfirmed)
    }

    @Test
    fun legacyMultipleRequiresOneCompleteScanIncludingOriginalEarliestReceipt() {
        val legacy = checkNotNull(RechargeReceipts.readFrom(JSONObject().put("receivedAt", 110_000L)))
        val old = AuthStore.RechargeAttempt(attempt.amountMinor, attempt.createdAt, attempt.url, legacy)
        val day = LocalDate.of(1970, 1, 1)
        val first = record("original", 110_000)
        val next = record("next", 120_000)
        val partial = checkNotNull(old.withRecords(listOf(first)).receipts).reviewed(mapOf(first.id to Review.CONFIRMED))
        assertNull(partial.uniqueId)
        assertFalse(partial.allConfirmed)
        val restored = checkNotNull(RechargeReceipts.readFrom(JSONObject().also(partial::writeTo)))
        assertEquals(partial, restored)
        val history = RechargeHistory("a", day, day, checkOf(old))
        assertTrue(history.accept(CampusTransactionPage("a", listOf(first), 2, 1)))
        assertFalse(history.rebuild(restored).allConfirmed)
        val both = checkNotNull(old.withRecords(listOf(first, next)).receipts)
            .reviewed(mapOf(first.id to Review.CONFIRMED, next.id to Review.CONFIRMED))
        assertFalse(history.rebuild(both).allConfirmed)
        assertTrue(history.accept(CampusTransactionPage("a", listOf(next), 2, null)))
        assertTrue(history.rebuild(both).allConfirmed)
        for (records in listOf(listOf(first), listOf(next, record("later", 130_000)))) {
            val lost = RechargeHistory("a", day, day, checkOf(old))
            assertTrue(lost.accept(CampusTransactionPage("a", records, records.size, null)))
            val receipts = checkNotNull(old.withRecords(records).receipts)
            val checked = lost.rebuild(receipts).reviewed(receipts.recordIds.associateWith { Review.CONFIRMED })
            assertFalse(checked.allConfirmed)
            assertNull(checked.uniqueId)
        }
    }

    @Test
    fun historyMustBelongToTheCurrentRequestAndCoverItsFirstDay() {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val current = AuthStore.RechargeAttempt(1000, today.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(), null)
        val request = checkOf(current)
        val history = RechargeHistory("a", today, today, request)
        assertFalse(history.validFor("school", "a", request))
        val records = listOf(record("1", current.createdAt))
        assertTrue(history.accept(CampusTransactionPage("a", records, 1, null)))
        assertFalse(history.validFor("school", "a", request))
        val saved = checkOf(current.withRecords(records))
        assertTrue(history.validFor("school", "a", saved))
        assertFalse(history.validFor("other", "a", saved))
        assertFalse(history.validFor("school", "b", saved))
        assertFalse(history.validFor("school", "a", checkOf(saved.attempt, revision = 2)))
        val stale = RechargeHistory("a", today.minusDays(1), today, request)
        assertTrue(stale.accept(CampusTransactionPage("a", records, 1, null)))
        assertFalse(stale.validFor("school", "a", saved))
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
