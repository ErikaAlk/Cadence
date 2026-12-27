package click.erikaalk.cadence.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.LocalDate

internal val LocalToday = compositionLocalOf { LocalDate.now() }

/** 页面可见时监听系统日期变化，重新打开时补上后台错过的日期。 */
@Composable
internal fun rememberToday(): LocalDate = rememberClockValue(null) { LocalDate.now() }

@Composable
internal fun rememberTimeAgo(then: Instant): String = rememberClockValue(then) { Format.ago(then) }

@Composable
private fun <T> rememberClockValue(timestamp: Instant?, read: () -> T): T {
    val context = LocalContext.current
    var value by remember(timestamp) { mutableStateOf(read()) }
    LifecycleStartEffect(context, timestamp) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                value = read()
            }
        }
        val filter = IntentFilter().apply {
            if (timestamp != null) addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        value = read()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return value
}
