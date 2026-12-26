package click.erikaalk.cadence

import android.content.ContentProviderOperation
import android.content.ContentValues
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import click.erikaalk.cadence.share.ScheduleShareProvider
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 通过系统 ContentResolver 写入，只清理本次生成的计划。 */
class PlanProviderTest {
    private val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    private val authority = ScheduleShareProvider.AUTHORITY
    private val plans = Uri.parse("content://$authority/plans")
    private val first = UUID.randomUUID().toString()
    private val second = UUID.randomUUID().toString()

    private fun values(id: String) = ContentValues().apply {
        put("external_id", id)
        put("title", "复习")
        put("date", "2026-09-01")
    }

    private fun insert(uri: Uri, values: ContentValues) =
        ContentProviderOperation.newInsert(uri).withValues(values).build()

    private fun assertRejectedBatch(last: ContentProviderOperation) {
        val batch = arrayListOf(insert(plans, values(first)), last)
        assertThrows(IllegalArgumentException::class.java) { resolver.applyBatch(authority, batch) }
        val lookup = plans.buildUpon()
            .appendQueryParameter("from", "2026-09-01")
            .appendQueryParameter("to", "2026-09-02")
            .build()
        checkNotNull(resolver.query(lookup, null, null, null, null)).use { rows ->
            val id = rows.getColumnIndexOrThrow("plan_id")
            val tested = setOf(first, second)
            while (rows.moveToNext()) check(rows.getString(id) !in tested)
        }
    }

    @After
    fun cleanUp() {
        for (id in listOf(first, second)) resolver.delete(Uri.withAppendedPath(plans, id), null, null)
    }

    @Test
    fun rejectInsertIntoIndividualPlan() {
        val existing = Uri.withAppendedPath(plans, first)
        assertThrows(IllegalArgumentException::class.java) { resolver.insert(existing, values(second)) }
        assertRejectedBatch(insert(existing, values(second)))
    }

    @Test
    fun rejectInvalidUpdateOnlyWithoutRestoringDeletedPlan() {
        val invalid = values(second).apply { put("update_only", 2) }
        assertRejectedBatch(insert(plans, invalid))
        assertThrows(IllegalArgumentException::class.java) { resolver.insert(plans, invalid) }
        assertRejectedBatch(insert(plans, values(second).apply { putNull("update_only") }))
        assertRejectedBatch(insert(plans, values(second).apply { put("update_only", 4_294_967_297L) }))
        val update = values(second).apply { put("update_only", 1L) }
        assertEquals("missing", resolver.insert(plans, update)!!.getQueryParameter("outcome"))
    }

    @Test
    fun rejectFractionalCompletionFlag() {
        val uri = Uri.withAppendedPath(plans, first)
        val invalid = ContentValues().apply { put("done", 0.5) }
        assertRejectedBatch(ContentProviderOperation.newUpdate(uri).withValues(invalid).build())
        assertThrows(IllegalArgumentException::class.java) { resolver.update(uri, invalid, null, null) }
        assertEquals(0, resolver.update(uri, ContentValues().apply { put("done", "0") }, null, null))
    }

    @Test
    fun acceptCollectionInsertAndReportResult() {
        val batch = arrayListOf(insert(plans, values(first)), insert(plans, values(second)))
        val results = resolver.applyBatch(authority, batch)
        assertEquals(listOf(first, second), results.map { it.uri!!.lastPathSegment })
        assertEquals(listOf("applied", "applied"), results.map { it.uri!!.getQueryParameter("outcome") })
    }
}
