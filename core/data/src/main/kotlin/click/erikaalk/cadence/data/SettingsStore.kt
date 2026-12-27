package click.erikaalk.cadence.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import click.erikaalk.cadence.domain.TeachingWeeks
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 非本周课程怎么显示。默认淡化。 */
enum class OffWeekMode { DIM, HIDE }

data class CadenceSettings(
    val offWeekMode: OffWeekMode = OffWeekMode.DIM,
    val remindersEnabled: Boolean = true,
    val notificationPermissionRequested: Boolean = false,
    val liveUpdateEnabled: Boolean = true,
    /** 用闹钟级 API 排提醒。见 ReminderScheduler 里那段注释。 */
    val punctualReminders: Boolean = true,
    /**
     * 用户确认过开学日期没有。
     *
     * 首次启动只能拿"本周一"当开学日期，而那个值几乎必然是错的——错了整张课表
     * 的周次一起偏，课程、教室、节次全对，就是差一周，很难自己看出来。
     * 没确认过就在课表页顶上挂一条提示，别让它默默错着。
     */
    val confirmedMonday: Long? = null,
    val legacyConfirmation: Boolean = false,
    /**
     * 把教务会话交给保活服务器。
     *
     * **默认关，而且必须默认关**：打开等于把会话发到别人的机器上，是个信任边界，
     * 得用户自己点头。关着的时候一个字节都不发。
     */
    val keepAliveEnabled: Boolean = false,
    val campusCardAutoCode: Boolean = false,
    val couple: CoupleSettings = CoupleSettings(),
) {
    fun semesterConfirmed(firstMonday: LocalDate?): Boolean =
        firstMonday != null && (confirmedMonday == firstMonday.toEpochDay() ||
            (confirmedMonday == null && legacyConfirmation))
}

/**
 * 情侣课表。两个人各写各的槽位文件、各读对方那个，没有服务器。
 *
 * [webdavUser] 为空就表示没连接——不另设一个 enabled 开关，
 * 两个状态早晚会不一致，而"有没有账号"本来就是唯一的事实。
 */
data class CoupleSettings(
    val webdavUser: String = "",
    /** 我写哪个槽。两台设备必须选不同的，否则会互相覆盖、各自读到自己。 */
    val slot: Int = 1,
    /** 对方在他手机上看到的名字。 */
    val myName: String = "",
    /** 课表页上叠不叠加显示 TA 的课。关掉不影响后台照常同步。 */
    val showOnTimetable: Boolean = true,
    /**
     * 叠加时的三个颜色，取自课程色板的下标（designsystem 里那 11 色）。
     *
     * **开着情侣课表时我的课不再各是各的颜色**：一屏上要一眼分出"谁的课"，
     * 十一种颜色里再挑出一个粉来代表 TA 是分不出来的。
     * 所以我的课统一 [myColor]、TA 的统一 [partnerColor]、两个人都有课的那格 [sharedColor]。
     */
    val myColor: Int = 6,
    val partnerColor: Int = 9,
    val sharedColor: Int = 8,
    /**
     * 日期对齐之后再挪几周，0 = 无偏移。
     *
     * 程序自己一周都不猜（见 ActiveSessionResolver.partnerGrid），这是留给
     * "对方那份文件里的开学日期填错了" 的手动救场，用户自己挪才会不为 0。
     */
    val weekOffset: Int = 0,
    /** 上次拿到 TA 的课表的时刻（epoch millis），0 = 还没拿到过。 */
    val updatedAt: Long = 0,
    val autoPull: Boolean = true,
) {
    val connected: Boolean get() = webdavUser.isNotBlank()

    val partnerSlot: Int get() = if (slot == 2) 1 else 2

    companion object {
        val WEEK_OFFSETS = -20..20
    }
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cadence_settings")

class SettingsStore(private val context: Context) {

    val settings: Flow<CadenceSettings> = context.dataStore.data.map { p ->
        CadenceSettings(
            offWeekMode = runCatching { OffWeekMode.valueOf(p[KEY_OFF_WEEK] ?: "") }
                .getOrDefault(OffWeekMode.DIM),
            remindersEnabled = p[KEY_REMINDERS] ?: true,
            notificationPermissionRequested = p[KEY_NOTIFICATION_REQUESTED] ?: false,
            liveUpdateEnabled = p[KEY_LIVE_UPDATE] ?: true,
            punctualReminders = p[KEY_PUNCTUAL] ?: true,
            confirmedMonday = p[KEY_CONFIRMED_MONDAY],
            legacyConfirmation = p[KEY_SEMESTER_CONFIRMED] ?: false,
            keepAliveEnabled = p[KEY_KEEP_ALIVE] ?: false,
            campusCardAutoCode = p[KEY_CARD_AUTO_CODE] ?: false,
            couple = CoupleSettings(
                webdavUser = p[KEY_COUPLE_USER].orEmpty(),
                slot = if (p[KEY_COUPLE_SLOT] == 2) 2 else 1,
                myName = p[KEY_COUPLE_MY_NAME].orEmpty(),
                showOnTimetable = p[KEY_COUPLE_SHOW] ?: true,
                myColor = p[KEY_COUPLE_MY_COLOR] ?: 6,
                partnerColor = p[KEY_COUPLE_PARTNER_COLOR] ?: 9,
                sharedColor = p[KEY_COUPLE_SHARED_COLOR] ?: 8,
                weekOffset = (p[KEY_COUPLE_WEEK_OFFSET] ?: 0).coerceIn(CoupleSettings.WEEK_OFFSETS),
                updatedAt = p[KEY_COUPLE_UPDATED_AT] ?: 0,
                autoPull = p[KEY_COUPLE_AUTO_PULL] ?: true,
            ),
        )
    }

    suspend fun current(): CadenceSettings = settings.first()

    suspend fun setOffWeekMode(mode: OffWeekMode) =
        edit { it[KEY_OFF_WEEK] = mode.name }

    suspend fun setRemindersEnabled(enabled: Boolean) =
        edit { it[KEY_REMINDERS] = enabled }

    suspend fun markNotificationPermissionRequested() =
        edit { it[KEY_NOTIFICATION_REQUESTED] = true }

    suspend fun setLiveUpdateEnabled(enabled: Boolean) =
        edit { it[KEY_LIVE_UPDATE] = enabled }

    suspend fun setPunctualReminders(enabled: Boolean) =
        edit { it[KEY_PUNCTUAL] = enabled }

    suspend fun confirmSemester(date: LocalDate) = edit {
        it[KEY_CONFIRMED_MONDAY] = TeachingWeeks.mondayOf(date).toEpochDay()
        it.remove(KEY_SEMESTER_CONFIRMED)
    }

    /** 旧版只记录是否核对过。替换课表前将它关联到原学期，导入失败也保留原确认。 */
    suspend fun bindLegacyConfirmation(firstMonday: LocalDate?) = edit {
        if (it.remove(KEY_SEMESTER_CONFIRMED) == true && firstMonday != null && it[KEY_CONFIRMED_MONDAY] == null) {
            it[KEY_CONFIRMED_MONDAY] = firstMonday.toEpochDay()
        }
    }

    suspend fun setKeepAliveEnabled(enabled: Boolean) =
        edit { it[KEY_KEEP_ALIVE] = enabled }

    suspend fun setCampusCardAutoCode(enabled: Boolean) = edit { it[KEY_CARD_AUTO_CODE] = enabled }

    suspend fun setCoupleAccount(user: String, slot: Int, myName: String) = edit {
        require(slot in 1..2) { "请选择 1 号或 2 号槽位" }
        it[KEY_COUPLE_USER] = user
        it[KEY_COUPLE_SLOT] = slot
        it[KEY_COUPLE_MY_NAME] = myName
        it[KEY_COUPLE_AUTO_PULL] = true
    }

    suspend fun setCoupleShown(shown: Boolean) = edit { it[KEY_COUPLE_SHOW] = shown }

    suspend fun setCoupleColors(my: Int, partner: Int, shared: Int) = edit {
        it[KEY_COUPLE_MY_COLOR] = my
        it[KEY_COUPLE_PARTNER_COLOR] = partner
        it[KEY_COUPLE_SHARED_COLOR] = shared
    }

    suspend fun setCoupleWeekOffset(weeks: Int) = edit {
        it[KEY_COUPLE_WEEK_OFFSET] = weeks.coerceIn(CoupleSettings.WEEK_OFFSETS)
    }

    suspend fun setCoupleUpdatedAt(millis: Long) = edit {
        it[KEY_COUPLE_UPDATED_AT] = millis
        it[KEY_COUPLE_AUTO_PULL] = millis > 0
    }

    /** 只断网盘，TA 的课表还留着——那两件事在界面上也是两个按钮。 */
    suspend fun clearCouple() = edit {
        it.remove(KEY_COUPLE_USER)
        it.remove(KEY_COUPLE_SLOT)
        it.remove(KEY_COUPLE_MY_NAME)
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private companion object {
        val KEY_OFF_WEEK = stringPreferencesKey("off_week_mode")
        val KEY_REMINDERS = booleanPreferencesKey("reminders_enabled")
        val KEY_NOTIFICATION_REQUESTED = booleanPreferencesKey("notification_permission_requested")
        val KEY_LIVE_UPDATE = booleanPreferencesKey("live_update_enabled")
        val KEY_PUNCTUAL = booleanPreferencesKey("punctual_reminders")
        val KEY_SEMESTER_CONFIRMED = booleanPreferencesKey("semester_confirmed")
        val KEY_CONFIRMED_MONDAY = longPreferencesKey("confirmed_semester_monday")
        val KEY_KEEP_ALIVE = booleanPreferencesKey("keep_alive_enabled")
        val KEY_CARD_AUTO_CODE = booleanPreferencesKey("campus_card_auto_code")
        val KEY_COUPLE_USER = stringPreferencesKey("couple_webdav_user")
        val KEY_COUPLE_SLOT = intPreferencesKey("couple_slot")
        val KEY_COUPLE_MY_NAME = stringPreferencesKey("couple_my_name")
        val KEY_COUPLE_SHOW = booleanPreferencesKey("couple_show_on_timetable")
        val KEY_COUPLE_MY_COLOR = intPreferencesKey("couple_my_color")
        val KEY_COUPLE_PARTNER_COLOR = intPreferencesKey("couple_partner_color")
        val KEY_COUPLE_SHARED_COLOR = intPreferencesKey("couple_shared_color")
        val KEY_COUPLE_WEEK_OFFSET = intPreferencesKey("couple_week_offset")
        val KEY_COUPLE_UPDATED_AT = longPreferencesKey("couple_updated_at")
        val KEY_COUPLE_AUTO_PULL = booleanPreferencesKey("couple_auto_pull")
    }
}
