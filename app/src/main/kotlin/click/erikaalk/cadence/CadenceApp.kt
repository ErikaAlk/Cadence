package click.erikaalk.cadence

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import click.erikaalk.cadence.data.AuthStore
import click.erikaalk.cadence.data.CoupleRepository
import click.erikaalk.cadence.data.PlanRepository
import click.erikaalk.cadence.data.ScheduleBackup
import click.erikaalk.cadence.data.ScheduleRepository
import click.erikaalk.cadence.data.SettingsStore
import click.erikaalk.cadence.data.SyncCoordinator
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.ActiveSessionResolver
import click.erikaalk.cadence.domain.OverrideConflict
import click.erikaalk.cadence.domain.OverrideConflicts
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SessionOverride
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderRegistry
import click.erikaalk.cadence.provider.lzu.LzuProvider
import click.erikaalk.cadence.reminder.ReminderScheduler
import click.erikaalk.cadence.sync.AppPostCommit
import click.erikaalk.cadence.sync.ForegroundSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime

/** 同一份课表的教学周和冲突一并发布，避免同步后短暂显示上一份课表的提示。 */
internal class UiTimetable(schedule: Schedule) {
    val resolver = ActiveSessionResolver(schedule)
    val conflicts = OverrideConflicts.pending(schedule.sessions)
    val conflictsBySource = if (conflicts.isEmpty()) emptyMap() else {
        val sources = schedule.sessions.associate { it.id to it.course.sourceId }
        conflicts.groupBy { sources.getValue(it.sessionId) }
    }
}

/**
 * 手写依赖容器。不上 Hilt：Widget / Worker / Receiver 直接
 * `context.graph` 就能拿到，够用，也没有注解处理的构建开销。
 */
class CadenceGraph(private val app: Application) {

    internal val database: CadenceDatabase by lazy { CadenceDatabase.create(app) }

    /** v1 只注册兰大一个。以后加学校就在这个列表里加一行。 */
    val registry: ProviderRegistry by lazy { ProviderRegistry(listOf(LzuProvider())) }

    private val periodsBySource: Map<String, PeriodSchedule> by lazy {
        registry.all.mapNotNull { p ->
            p.defaultPeriodSchedule()?.let { p.metadata.providerId to it }
        }.toMap()
    }

    val defaultPeriods: PeriodSchedule by lazy {
        periodsBySource.values.firstOrNull() ?: FALLBACK_PERIODS
    }

    // ponytail: 校历不分来源，全体课程（含手动添加的）一起放假调休；注册第二所学校时再按来源分
    val repository: ScheduleRepository by lazy {
        ScheduleRepository(database, defaultPeriods, periodsBySource, registry.all.flatMap { it.calendarAdjustments() })
    }

    val plans: PlanRepository by lazy { PlanRepository(database) }
    val backup: ScheduleBackup by lazy { ScheduleBackup(database, repository, app.cacheDir) }
    val settings: SettingsStore by lazy { SettingsStore(app) }
    val authStore: AuthStore by lazy { AuthStore(app) }
    val accounts by lazy { click.erikaalk.cadence.data.SchoolAccounts(registry, authStore, repository) }
    val rechargeReviews by lazy { click.erikaalk.cadence.data.CampusRechargeReviews(app) }
    val reminders: ReminderScheduler by lazy { ReminderScheduler(app, this) }
    val couple: CoupleRepository by lazy { CoupleRepository(app, settings, authStore) }
    val postCommit: AppPostCommit by lazy { AppPostCommit(app, this) }

    val sync: SyncCoordinator by lazy {
        SyncCoordinator(database, repository, registry, authStore, postCommit, scope, accounts)
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // 叠在一起的页面共用一次 Room 订阅。最后一个页面离开后释放课表，后台任务仍直接读库。
    private val whileVisible = SharingStarted.WhileSubscribed(replayExpirationMillis = 0)
    val uiSchedule by lazy { repository.observeSchedule().stateIn(scope, whileVisible, null) }
    internal val uiTimetable by lazy {
        uiSchedule.map { it?.let(::UiTimetable) }.stateIn(scope, whileVisible, null)
    }
    val uiPlans by lazy { plans.observeAll().stateIn(scope, whileVisible, null) }
    val uiSources by lazy { repository.observeSources().stateIn(scope, whileVisible, emptyList()) }

    /**
     * 隐藏或恢复一门课。隐藏的课不进小组件和提醒（不变量 6），所以改完要走后处理链（不变量 10）：
     * 恢复之后不重排，这门课接下来的提醒就漏了。
     */
    fun setCourseHidden(courseId: String, hidden: Boolean) = changeCourse { repository.setHidden(courseId, hidden) }

    /** 小组件和提醒标题使用课程显示名。 */
    fun setCourseDisplayName(courseId: String, name: String?) = changeCourse { repository.setDisplayName(courseId, name) }

    /** 改本地覆盖（课程详情）。提醒的标题、小组件上都有教室，课表显示的值一变就要走后处理链。 */
    fun setOverride(sessionId: String, edit: (SessionOverride) -> SessionOverride) =
        changeSchedule { repository.setOverride(sessionId, edit) }

    fun clearOverride(sessionId: String) = changeSchedule { repository.clearOverride(sessionId) }

    /** 覆盖冲突里选“用教务的”：清掉那一项覆盖，课表改按教务的值显示，走后处理链。 */
    fun useRemoteValue(conflict: OverrideConflict) = changeCourse { repository.useRemote(conflict) }

    private fun changeCourse(change: suspend () -> Boolean) {
        scope.launch {
            if (change()) postCommit.onScheduleChanged()
        }
    }

    /** 覆盖冲突里选“保留我的”：只记下教务现在的值，课表显示的不变，不用重排提醒。 */
    fun keepOverrideValue(conflict: OverrideConflict) {
        scope.launch { repository.keepOverride(conflict) }
    }

    /**
     * 改课表里用户自己那部分，改完走后处理链（不变量 10）。放在 App 级的作用域里：
     * 发起改动的面板、页面马上就关，它们的作用域一取消，改到一半或者后处理没跑完。
     */
    private fun changeSchedule(change: suspend () -> Unit) {
        scope.launch {
            change()
            postCommit.onScheduleChanged()
        }
    }

    private val sourceInitialization by lazy { scope.async { initializeSources() } }
    private val initialization by lazy { scope.async { initializeSchedule() } }

    /** 前台和跨应用查询只等待来源就绪，无需等待活动合并和情侣课表读取。 */
    internal suspend fun awaitSources() = sourceInitialization.await()

    /** 系统广播与 Application 共用初始化，返回是否合并了旧活动。 */
    suspend fun bootstrap() = initialization.await()

    private suspend fun initializeSources() {
        // 已有来源的登录状态由数据库维护，只有首次创建时才需要读取本机会话。
        val existing = repository.sourceIds()
        val missing = mutableListOf<ScheduleSource>()
        for (provider in registry.all) {
            val id = provider.metadata.providerId
            if (id in existing) continue
            val hasSession = withContext(Dispatchers.IO) { authStore.hasSession(id) }
            missing += ScheduleSource(
                id = id,
                providerId = id,
                displayName = provider.metadata.displayName,
                sourceType = SourceType.SCHOOL,
                authState = if (hasSession) AuthState.CONNECTED else AuthState.NOT_CONNECTED,
            )
        }
        val manual = ScheduleRepository.manualSource()
        if (manual.id !in existing) missing += manual
        repository.ensureSources(missing)
    }

    private suspend fun initializeSchedule(): Boolean {
        awaitSources()

        // v0.2.3 之前别的应用加的活动一次一门课，并成一门（同一个应用、同一个名字）
        val merged = repository.mergeExternalEvents()

        // 上次拉到的 TA 的课表先读回来，别等这次同步成功才有得看
        couple.restore()

        repository.ensureSemester()
        return merged
    }

    companion object {
        const val DEFAULT_TOTAL_WEEKS = ScheduleRepository.DEFAULT_TOTAL_WEEKS

        /** 一个 provider 都没有时的兜底作息，正常跑不到。 */
        private val FALLBACK_PERIODS = PeriodSchedule(
            id = "fallback",
            name = "默认作息",
            periods = (1..12).map {
                val start = LocalTime.of(8, 0).plusMinutes(((it - 1) * 55).toLong())
                PeriodDefinition(it, start, start.plusMinutes(45))
            },
        )
    }
}

class CadenceApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        click.erikaalk.backup.CloudBackup.install(base, object : click.erikaalk.backup.BackupHooks {
            override fun includePreference(name: String, key: String) = name != "cadence_auth"
            override fun exportSecrets(context: Context) = click.erikaalk.cadence.data.AuthStore(context).exportForCloudBackup()
            override fun importSecrets(context: Context, secrets: org.json.JSONObject) {
                click.erikaalk.cadence.data.AuthStore(context).restoreFromCloudBackup(secrets)
            }
        })
    }

    // ContentProvider 可能在 onCreate 之前收到请求，各入口共用同一次初始化。
    val graph: CadenceGraph by lazy {
        check(!click.erikaalk.backup.CloudBackup.current().isRecoveryProcess) { "恢复管理进程不能访问课表" }
        CadenceGraph(this)
    }

    override fun onCreate() {
        super.onCreate()
        if (click.erikaalk.backup.CloudBackup.current().isRecoveryProcess) return
        click.erikaalk.backup.CloudBackup.current().start()

        if (BuildConfig.DEBUG) {
            ProviderLog.install { tag, message, warning ->
                if (warning) Log.w(tag, message) else Log.d(tag, message)
            }
        }

        createNotificationChannels()

        graph.scope.launch {
            val merged = graph.bootstrap()
            val backup = click.erikaalk.backup.CloudBackup.current()
            if (merged || backup.wasRestored || backup.wasCancelled) {
                graph.postCommit.onScheduleChanged()
            } else {
                graph.reminders.reschedule()
            }
            ForegroundSync.cancelLegacyDailySync(this@CadenceApp)
            backup.finishRestore()
        }
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            // 流体云要求 channel 不能是 IMPORTANCE_MIN
            NotificationChannel(
                CHANNEL_REMINDER,
                getString(R.string.channel_reminder_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setShowBadge(false) },
        )
        // 同步改成"打开就同步"之后不再发通知，旧版留下的渠道清掉
        manager.deleteNotificationChannel(LEGACY_CHANNEL_SYNC)
    }

    companion object {
        const val CHANNEL_REMINDER = "class_reminder"
        private const val LEGACY_CHANNEL_SYNC = "schedule_sync"
    }
}

val Context.graph: CadenceGraph
    get() = (applicationContext as CadenceApp).graph
