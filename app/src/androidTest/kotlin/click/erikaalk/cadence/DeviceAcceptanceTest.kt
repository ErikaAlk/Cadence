package click.erikaalk.cadence

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import click.erikaalk.cadence.data.AuthStore
import click.erikaalk.cadence.data.ScheduleBackup
import click.erikaalk.cadence.data.DIAGNOSTIC_PAGE
import click.erikaalk.cadence.data.ScheduleRepository
import click.erikaalk.cadence.data.SchoolAccounts
import click.erikaalk.cadence.data.SyncCoordinator
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.ReminderPlanner
import click.erikaalk.cadence.domain.IcsExport
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.ScheduleSource
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.ProviderSession
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.reminder.LiveUpdatePresenter
import click.erikaalk.cadence.reminder.REMINDER_NOTIFICATION_ID
import click.erikaalk.cadence.ui.settings.exportBackup
import click.erikaalk.cadence.ui.settings.exportDocument
import click.erikaalk.cadence.ui.settings.readDocument
import click.erikaalk.cadence.ui.settings.writeSchedule
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime
import java.util.UUID
import javax.xml.xpath.XPathFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DeviceAcceptanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph get() = context.graph

    @Test
    fun schoolSourcesAreReadyForConcurrentReaders() = runBlocking {
        val expected = graph.registry.all.map { it.metadata.providerId } + ScheduleRepository.manualSource().id
        val readers = List(3) {
            async {
                graph.awaitSources()
                graph.repository.sourceIds()
            }
        }
        for (reader in readers) assertTrue(reader.await().containsAll(expected))
    }

    @Test
    fun cloudSecretIsDurableOnReturn() {
        val id = UUID.randomUUID().toString()
        val store = graph.authStore
        val file = File(context.applicationInfo.dataDir, "shared_prefs/cadence_auth.xml")
        val query = XPathFactory.newInstance().newXPath()
            .compile("string(/map/string[@name='secret_$id'])")
        fun savedValue() = file.inputStream().use { query.evaluate(org.xml.sax.InputSource(it)) }
        try {
            repeat(4) {
                val value = UUID.randomUUID().toString()
                store.putSecret(id, value)
                val encrypted = savedValue()
                assertTrue(encrypted.isNotBlank() && !encrypted.contains(value))
                val prefs = context.getSharedPreferences("cadence_auth", Context.MODE_PRIVATE)
                assertTrue(encrypted == prefs.getString("secret_$id", null))
                assertTrue(value == store.secret(id))
            }
            store.clearSecret(id)
            assertEquals("", savedValue())
        } finally {
            store.clearSecret(id)
        }
    }

    @Test
    fun renewedSchoolSessionIsDurableOnReturn() {
        val id = UUID.randomUUID().toString()
        val store = graph.authStore
        val prefs = context.getSharedPreferences("cadence_auth", Context.MODE_PRIVATE)
        val file = File(context.applicationInfo.dataDir, "shared_prefs/cadence_auth.xml")
        val query = XPathFactory.newInstance().newXPath()
            .compile("string(/map/string[@name='session_$id'])")
        try {
            store.saveLogin(id, ProviderSession(mapOf("session" to UUID.randomUUID().toString())), null)
            repeat(4) {
                val token = UUID.randomUUID().toString()
                val session = ProviderSession(mapOf("session" to token))
                store.save(id, session)
                val encrypted = file.inputStream().use { query.evaluate(org.xml.sax.InputSource(it)) }
                assertTrue(encrypted.isNotBlank() && !encrypted.contains(token))
                assertTrue(encrypted == prefs.getString("session_$id", null))
                assertTrue(session == store.load(id))
            }
        } finally {
            store.clear(id)
        }
    }

    @Test
    fun schoolLogoutIsDurableOnReturn() {
        val id = UUID.randomUUID().toString()
        val store = graph.authStore
        val file = File(context.applicationInfo.dataDir, "shared_prefs/cadence_auth.xml")
        val query = XPathFactory.newInstance().newXPath()
            .compile("count(/map/string[@name='credentials_$id' or @name='session_$id'])")
        fun savedFields() = file.inputStream().use { query.evaluate(org.xml.sax.InputSource(it)) }
        try {
            val session = ProviderSession(mapOf("session" to UUID.randomUUID().toString()))
            store.saveLogin(id, session, id to UUID.randomUUID().toString())
            assertEquals("2", savedFields())
            store.clear(id)
            assertEquals("0", savedFields())
        } finally {
            store.clear(id)
        }
    }

    @Test
    fun schoolLoginIsPublishedTogether() {
        val id = UUID.randomUUID().toString()
        val prefs = context.getSharedPreferences("cadence_auth", Context.MODE_PRIVATE)
        val store = graph.authStore
        val session = ProviderSession(mapOf("session" to UUID.randomUUID().toString()))
        val observed = mutableListOf<Boolean>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { values, key ->
            if (key == "credentials_$id" || key == "session_$id") {
                observed += values.contains("credentials_$id") && store.load(id) == session
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            // 主线程写入时，Android 会在每次提交返回前同步通知监听器。
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                store.saveLogin(id, session, id to UUID.randomUUID().toString())
            }
            assertEquals(listOf(true, true), observed)
            assertEquals(null, store.webLoginSession(id))
            val web = ProviderSession(mapOf("session" to UUID.randomUUID().toString()))
            store.saveLogin(id, web)
            assertTrue(!prefs.contains("credentials_$id"))
            assertTrue(store.load(id) == web)
            assertEquals(web, store.webLoginSession(id))
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
            store.clear(id)
        }
    }

    @Test
    fun queuedRechargeKeepsPendingOrderAtAccountChange() = runBlocking {
        assumeTrue(!context.filesDir.resolve(DIAGNOSTIC_PAGE).exists())
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java).build()
        val id = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()
        val store = graph.authStore
        try {
            val repo = ScheduleRepository(db, graph.defaultPeriods, emptyMap())
            val accounts = SchoolAccounts(graph.registry, store, repo)
            repo.upsertSource(ScheduleSource(id, id, "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED))
            val pending = AuthStore.RechargeAttempt(100, System.currentTimeMillis(), null)
            store.saveRechargeAttempt(id, account, pending)
            suspend fun submit() = accounts.createRecharge(id, account, "wallet", "channel", pending.amountMinor)
            assertTrue((submit() as ProviderResult.Failure).error is ProviderError.ParseFailed)
            val (login, request) = accounts.withSourceLock(id) {
                val login = async(start = CoroutineStart.UNDISPATCHED) {
                    accounts.loginWithWebSession(id, ProviderSession(mapOf("session" to UUID.randomUUID().toString())))
                }
                login to async(start = CoroutineStart.UNDISPATCHED) { submit() }
            }
            login.await()
            assertEquals(ProviderResult.Failure(ProviderError.AuthExpired), request.await())
            val saved = checkNotNull(store.rechargeAttempt(id, account))
            assertEquals(pending.amountMinor, saved.amountMinor)
            assertEquals(pending.createdAt, saved.createdAt)
            assertEquals(pending.url, saved.url)
            assertEquals(pending.receipts, saved.receipts)
        } finally {
            store.clearRechargeAttempt(id, account)
            store.clear(id)
            db.close()
        }
    }

    @Test
    fun queuedWalletRequestStopsAtAccountChange() = runBlocking {
        assumeTrue(!context.filesDir.resolve(DIAGNOSTIC_PAGE).exists())
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java).build()
        val id = UUID.randomUUID().toString()
        try {
            val repo = ScheduleRepository(db, graph.defaultPeriods, emptyMap())
            val accounts = SchoolAccounts(graph.registry, graph.authStore, repo)
            repo.upsertSource(ScheduleSource(id, id, "教务", SourceType.SCHOOL, authState = AuthState.CONNECTED))
            val session = ProviderSession(mapOf("session" to UUID.randomUUID().toString()))
            val (login, request) = accounts.withSourceLock(id) {
                val login = async(start = CoroutineStart.UNDISPATCHED) { accounts.loginWithWebSession(id, session) }
                val request = async(start = CoroutineStart.UNDISPATCHED) { accounts.wallets(id) }
                login to request
            }
            login.await()
            assertEquals(ProviderResult.Failure(ProviderError.AuthExpired), request.await())
            assertEquals(AuthState.CONNECTED, repo.source(id)?.authState)
        } finally {
            graph.authStore.clear(id)
            db.close()
        }
    }

    @Test
    fun automaticSyncRechecksSource() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java).build()
        try {
            val repo = ScheduleRepository(db, graph.defaultPeriods, emptyMap())
            val sync = SyncCoordinator(db, repo, graph.registry, graph.authStore, graph.postCommit, this)
            // 未安装适配器的来源会返回 NotConnected，借此区分是否已经进入同步流程。
            val school = ScheduleSource("archived", "archived", "旧学校", SourceType.SCHOOL, authState = AuthState.CONNECTED)
            repo.upsertSource(school)
            val opened = repo.currentSources().single()
            assertEquals(SyncOutcome.NotConnected, sync.syncOnOpen(opened))
            db.sources().recordSuccessfulSync(school.id, AuthState.CONNECTED.name, Instant.now().toEpochMilli())
            assertEquals(SyncOutcome.NoChanges, sync.syncOnOpen(opened))
            assertEquals(SyncOutcome.NotConnected, sync.sync(school.id))
            repo.upsertSource(school.copy(syncEnabled = false))
            assertEquals(SyncOutcome.NoChanges, sync.syncOnOpen(opened))
            repo.upsertSource(school.copy(authState = AuthState.NOT_CONNECTED))
            assertEquals(SyncOutcome.NoChanges, sync.syncOnOpen(opened))
            repo.upsertSource(school.copy(lastSyncTime = Instant.now().minusSeconds(6 * 3600L)))
            assertEquals(SyncOutcome.NotConnected, sync.syncOnOpen(opened))
            val future = school.copy(lastSyncTime = Instant.now().plusSeconds(24 * 3600L))
            repo.upsertSource(future)
            assertEquals(SyncOutcome.NotConnected, sync.syncOnOpen(future))
            assertEquals(SyncOutcome.NotConnected, sync.syncOnOpen(opened))
            repo.upsertSource(future.copy(syncEnabled = false))
            assertEquals(SyncOutcome.NoChanges, sync.syncOnOpen(future))
        } finally {
            db.close()
        }
    }

    @Test
    fun restoreIntoSeparateDatabase() = runBlocking {
        val files = context.contentResolver
        val original = File.createTempFile("original-", ".json", context.cacheDir)
        val restored = File.createTempFile("restored-", ".json", context.cacheDir)
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java).build()
        try {
            val periods = graph.registry.all.mapNotNull { provider ->
                provider.defaultPeriodSchedule()?.let { provider.metadata.providerId to it }
            }.toMap()
            val repo = ScheduleRepository(db, graph.defaultPeriods, periods)
            graph.repository.activeSemester()?.let { repo.setActiveSemester(it) }
            val backup = ScheduleBackup(db, repo, context.cacheDir)
            val sync = SyncCoordinator(db, repo, graph.registry, graph.authStore, graph.postCommit, this)
            val openedAt = sync.restoreRevision
            files.exportBackup(Uri.fromFile(original), context.cacheDir, graph.backup)
            val calendar = IcsExport.build(repo.currentSchedule())
            files.readDocument(Uri.fromFile(original)) { backup.prepareImport(it) }.use { backup.restore(it) }
            val output = checkNotNull(files.openOutputStream(Uri.fromFile(restored), "wt"))
            assertEquals("课表已从备份恢复，请重新导出", output.writeSchedule(sync, openedAt, calendar))
            assertEquals(0L, restored.length())
            val cancelled = files.exportDocument(Uri.fromFile(original), sync, openedAt) { IcsExport.build(it) }
            assertEquals("课表已从备份恢复，请重新导出", cancelled)
            files.exportBackup(Uri.fromFile(restored), context.cacheDir, backup)
            assertTrue(original.length() > 0 && original.length() == restored.length())
            original.inputStream().buffered().use { a ->
                restored.inputStream().buffered().use { b ->
                    while (true) {
                        val byte = a.read()
                        assertTrue(byte == b.read())
                        if (byte < 0) break
                    }
                }
            }
            val now = Instant.now()
            val exported = files.exportDocument(Uri.fromFile(restored), sync, sync.restoreRevision) { IcsExport.build(it, now) }
            assertEquals(null, exported)
            assertEquals(IcsExport.build(repo.currentSchedule(), now), restored.readText())
        } finally {
            db.close()
            original.delete()
            restored.delete()
        }
    }

    /** 需要显式指定 live 参数。只发送设备当前课表的下一次提醒，保留正在显示的提醒。 */
    @Test
    fun promotedReminder() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= 36)
        val presenter = LiveUpdatePresenter(context)
        assertTrue(presenter.isAvailable())
        val manager = context.getSystemService(NotificationManager::class.java)
        fun active() = manager.activeNotifications.firstOrNull { it.id == REMINDER_NOTIFICATION_ID }
        val now = ZonedDateTime.now()
        val resolver = graph.repository.currentResolver()
        val existing = active()
        try {
            if (existing == null) {
                val plan = checkNotNull(ReminderPlanner.nextWakeUp(resolver, now)) { "当前学期没有后续课程" }
                presenter.show(plan, now, graph.reminders.canScheduleExact())
            }
            withTimeout(8000) {
                while ((active()?.notification?.flags ?: 0) and Notification.FLAG_PROMOTED_ONGOING == 0) delay(100)
            }
        } finally {
            if (existing == null) {
                presenter.clear()
                graph.reminders.reschedule()
            }
        }
    }
}
