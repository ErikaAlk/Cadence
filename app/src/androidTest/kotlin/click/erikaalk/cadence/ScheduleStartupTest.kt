package click.erikaalk.cadence

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ApplicationLifecycleCallback
import androidx.test.runner.lifecycle.ApplicationStage
import click.erikaalk.cadence.share.ScheduleShareProvider
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** 加上 -e appListener click.erikaalk.cadence.ScheduleStartupTest，同时验证 Application.onCreate 前的首次查询。 */
class ScheduleStartupTest : ApplicationLifecycleCallback {
    private val day = LocalDate.of(2026, 9, 7)

    private fun queryDay(context: Context): String {
        val noon = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val uri = Uri.parse("content://${ScheduleShareProvider.AUTHORITY}/days?from=$noon&to=${noon + 1}")
        return checkNotNull(context.contentResolver.query(uri, null, null, null, null)).use { rows ->
            check(rows.count == 1 && rows.moveToFirst())
            rows.getString(rows.getColumnIndexOrThrow("date"))
        }
    }

    override fun onApplicationLifecycleChanged(app: Application, stage: ApplicationStage) {
        if (stage == ApplicationStage.PRE_ON_CREATE) initialDay = queryDay(app)
    }

    @Test
    fun readDay() {
        assertEquals(day.toString(), queryDay(InstrumentationRegistry.getInstrumentation().targetContext))
        if (InstrumentationRegistry.getArguments().getString("appListener") == javaClass.name) {
            assertEquals(day.toString(), initialDay)
        }
    }

    private companion object {
        @Volatile var initialDay: String? = null
    }
}
