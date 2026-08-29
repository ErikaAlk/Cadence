package click.erikaalk.cadence.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 非本周课程怎么显示。默认淡化。 */
enum class OffWeekMode { DIM, HIDE }

data class CadenceSettings(
    val offWeekMode: OffWeekMode = OffWeekMode.DIM,
    val remindersEnabled: Boolean = true,
    val liveUpdateEnabled: Boolean = true,
    /** 用闹钟级 API 排提醒。见 ReminderScheduler 里那段注释。 */
    val punctualReminders: Boolean = true,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cadence_settings")

class SettingsStore(private val context: Context) {

    val settings: Flow<CadenceSettings> = context.dataStore.data.map { p ->
        CadenceSettings(
            offWeekMode = runCatching { OffWeekMode.valueOf(p[KEY_OFF_WEEK] ?: "") }
                .getOrDefault(OffWeekMode.DIM),
            remindersEnabled = p[KEY_REMINDERS] ?: true,
            liveUpdateEnabled = p[KEY_LIVE_UPDATE] ?: true,
            punctualReminders = p[KEY_PUNCTUAL] ?: true,
        )
    }

    suspend fun current(): CadenceSettings = settings.first()

    suspend fun setOffWeekMode(mode: OffWeekMode) =
        edit { it[KEY_OFF_WEEK] = mode.name }

    suspend fun setRemindersEnabled(enabled: Boolean) =
        edit { it[KEY_REMINDERS] = enabled }

    suspend fun setLiveUpdateEnabled(enabled: Boolean) =
        edit { it[KEY_LIVE_UPDATE] = enabled }

    suspend fun setPunctualReminders(enabled: Boolean) =
        edit { it[KEY_PUNCTUAL] = enabled }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private companion object {
        val KEY_OFF_WEEK = stringPreferencesKey("off_week_mode")
        val KEY_REMINDERS = booleanPreferencesKey("reminders_enabled")
        val KEY_LIVE_UPDATE = booleanPreferencesKey("live_update_enabled")
        val KEY_PUNCTUAL = booleanPreferencesKey("punctual_reminders")
    }
}
