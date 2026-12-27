package click.erikaalk.cadence.data

import android.os.SystemClock
import click.erikaalk.cadence.model.AuthState
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.SourceType
import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** 从登录页返回时，首个教务请求可以使用刚获得的认证。只记录时间，不保留凭据。 */
internal class RecentSchoolLogins {
    private val times = ConcurrentHashMap<String, Long>()

    fun record(sourceId: String, now: Long) {
        times[sourceId] = now
    }

    fun clear(sourceId: String) {
        times.remove(sourceId)
    }

    fun consume(sourceId: String, now: Long): Boolean {
        val login = times.remove(sourceId) ?: return false
        return now - login in 0L until 30_000L
    }
}

/** 认证写入共用来源锁；网络读取结束后核对账号代次，退出后的旧请求不能恢复数据。 */
class SchoolAccounts(
    private val registry: ProviderRegistry,
    private val authStore: AuthStore,
    private val repository: ScheduleRepository,
) {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val syncLocks = ConcurrentHashMap<String, Mutex>()
    private class AccountState(val revision: Long) {
        val changed = CompletableDeferred<Unit>()
    }
    private val accountStates = ConcurrentHashMap<String, AccountState>()
    private fun accountState(sourceId: String) = accountStates.computeIfAbsent(sourceId) { AccountState(0) }
    private val recentLogins = RecentSchoolLogins()
    internal val retryWindow = ScheduleRetryWindow()
    private val walletCache = ConcurrentHashMap<String, CampusWalletSnapshot>()

    suspend fun <T> withSourceLock(sourceId: String, block: suspend () -> T): T =
        locks.computeIfAbsent(sourceId) { Mutex() }.withLock { block() }

    internal suspend fun <T> withSyncLock(sourceId: String, block: suspend () -> T): T =
        syncLocks.computeIfAbsent(sourceId) { Mutex() }.withLock { block() }

    internal suspend fun syncWhileCurrent(
        sourceId: String,
        expected: Long,
        restoreRevision: Long,
        block: suspend () -> SyncOutcome?,
    ): SyncOutcome? {
        // 自动同步正常跳过时也返回 null，单独记录是否完成，避免手动同步反复重试。
        var outcome: SyncOutcome? = null
        val completed = readForAccount(sourceId, expected, restoreRevision) {
            withSyncLock(sourceId) { outcome = block() }
        }
        return when {
            completed != null -> outcome
            repository.restoreRevision != restoreRevision -> SyncOutcome.ScheduleRestored
            else -> SyncOutcome.SessionChanged
        }
    }

    internal class Access(val session: ProviderSession, val revision: Long)

    internal fun revision(sourceId: String): Long = accountState(sourceId).revision

    /** 退出或切换账号时取消旧读取。写入课表的请求还要监听备份恢复。 */
    internal suspend fun <T> readForAccount(
        sourceId: String,
        expected: Long,
        restoreRevision: Long? = null,
        read: suspend () -> T,
    ): T? {
        val restored = restoreRevision?.let { repository.restoreSignal(it) ?: return null }
        // 版本和通知来自同一份状态，等待认证期间也能响应恢复与退出。
        val state = accountState(sourceId)
        if (state.revision != expected) return null
        val changed = state.changed
        if (changed.isCompleted || restored?.isCompleted == true) return null
        return coroutineScope {
            val request = async { read() }
            select {
                if (restored != null) restored.onAwait {
                    request.cancel()
                    null
                }
                changed.onAwait {
                    request.cancel()
                    null
                }
                request.onAwait { it }
            }
        }
    }

    internal suspend fun access(
        sourceId: String,
        fresh: Boolean = false,
        expectedRevision: Long = revision(sourceId),
    ): ProviderResult<Access> = withSourceLock(sourceId) {
        if (!isActive(sourceId, expectedRevision)) {
            return@withSourceLock ProviderResult.Failure(ProviderError.AuthExpired)
        }
        val refresh = fresh && !recentLogins.consume(sourceId, SystemClock.elapsedRealtime())
        when (val result = session(sourceId, refresh)) {
            is ProviderResult.Failure -> result
            is ProviderResult.Success -> ProviderResult.Success(Access(result.value, revision(sourceId)))
        }
    }

    private fun isActive(sourceId: String, expected: Long): Boolean {
        val state = accountState(sourceId)
        return state.revision == expected && !state.changed.isCompleted
    }

    /** 持有来源锁。退出通知会先于凭据清理到达。 */
    internal suspend fun isCurrent(sourceId: String, access: Access) =
        repository.source(sourceId)?.authState == AuthState.CONNECTED && isActive(sourceId, access.revision)

    /** 持有来源锁时检查。校园卡重新认证可能在同一账号下换发会话。 */
    internal suspend fun canApplySchedule(sourceId: String, access: Access) =
        isCurrent(sourceId, access) && withContext(Dispatchers.IO) { authStore.load(sourceId) == access.session } &&
            isActive(sourceId, access.revision)

    private suspend fun clearCached(sourceId: String) {
        withContext(Dispatchers.IO) { authStore.clearDiagnosticPage() }
        val previous = accountState(sourceId)
        accountStates[sourceId] = AccountState(previous.revision + 1)
        previous.changed.complete(Unit)
        clearSessionCache(sourceId)
    }

    private fun clearSessionCache(sourceId: String) {
        recentLogins.clear(sourceId)
        walletCache.remove(sourceId)
        registry[sourceId]?.campusCard?.clearSession()
    }

    private suspend fun markExpired(sourceId: String) {
        clearSessionCache(sourceId)
        repository.setAuthState(sourceId, AuthState.AUTH_EXPIRED)
    }

    fun cachedWallets(sourceId: String): CampusWalletSnapshot? = walletCache[sourceId]

    /** 等待账号操作时响应退出，登记前再次核对保活开关。网络请求在锁外执行。 */
    suspend fun prepareKeepAlive(sourceId: String, settings: SettingsStore): String? {
        val expected = revision(sourceId)
        val cookie = readForAccount(sourceId, expected) {
            withSourceLock(sourceId) {
                val source = repository.source(sourceId) ?: return@withSourceLock null
                if (source.sourceType != SourceType.SCHOOL || source.authState != AuthState.CONNECTED) return@withSourceLock null
                val adapter = registry[source.providerId]?.auth as? WebSessionKeepAlive ?: return@withSourceLock null
                val session = withContext(Dispatchers.IO) { authStore.webLoginSession(sourceId) } ?: return@withSourceLock null
                adapter.keepAliveCookie(session)
            }
        } ?: return null
        return cookie.takeIf { settings.current().keepAliveEnabled && isActive(sourceId, expected) }
        }

    suspend fun login(sourceId: String, username: String, password: String): ProviderResult<ProviderSession> =
        withSourceLock(sourceId) {
            val adapter = checkNotNull(registry[sourceId]?.account)
            val result = adapter.login(username, password)
            if (result is ProviderResult.Success) {
                withContext(NonCancellable + Dispatchers.IO) {
                    clearCached(sourceId)
                    authStore.saveLogin(sourceId, result.value, username to password)
                    repository.recordLogin(sourceId)
                    recentLogins.record(sourceId, SystemClock.elapsedRealtime())
                }
            }
            result
        }

    /** 调用方持有来源锁。课表同步主动更新认证，校园卡复用现有会话。 */
    internal suspend fun session(
        sourceId: String,
        fresh: Boolean = true,
    ): ProviderResult<ProviderSession> = withContext(Dispatchers.IO) {
        if (repository.source(sourceId)?.authState != AuthState.CONNECTED) {
            return@withContext ProviderResult.Failure(ProviderError.AuthExpired)
        }
        if (!fresh) authStore.load(sourceId)?.let { return@withContext ProviderResult.Success(it) }
        val credentials = authStore.credentials(sourceId)
        if (credentials == null) {
            // 网页登录只保存会话。使用账号密码刷新时无需解密旧会话。
            if (fresh) authStore.load(sourceId)?.let { return@withContext ProviderResult.Success(it) }
            markExpired(sourceId)
            return@withContext ProviderResult.Failure(ProviderError.AuthExpired)
        }
        recentLogins.clear(sourceId)
        val result = checkNotNull(registry[sourceId]?.account).login(credentials.first, credentials.second)
        if (result is ProviderResult.Success) authStore.save(sourceId, result.value)
        else if (result is ProviderResult.Failure && result.error == ProviderError.AuthExpired)
            markExpired(sourceId)
        result
    }

    suspend fun loginWithWebSession(sourceId: String, session: ProviderSession) = withSourceLock(sourceId) {
        withContext(NonCancellable + Dispatchers.IO) {
            clearCached(sourceId)
            authStore.saveLogin(sourceId, session)
            repository.recordLogin(sourceId)
        }
    }

    suspend fun logout(sourceId: String) = withContext(NonCancellable) {
        // 教务自动认证期间也持有来源锁，先通知它取消，再等待清除本机凭据。
        accountState(sourceId).changed.complete(Unit)
        withContext(Dispatchers.IO) {
            withSourceLock(sourceId) {
                clearCached(sourceId)
                authStore.clear(sourceId)
                repository.setAuthState(sourceId, AuthState.NOT_CONNECTED)
            }
        }
    }

    /** 持有来源锁并确认会话有效后记录余额。 */
    internal fun recordWallets(sourceId: String, wallets: List<CampusWallet>) {
        walletCache[sourceId] = CampusWalletSnapshot(wallets, System.currentTimeMillis())
    }

    suspend fun wallets(sourceId: String): ProviderResult<List<CampusWallet>> =
        cardRequest(sourceId, onSuccess = { recordWallets(sourceId, it) }) { adapter, session -> adapter.wallets(session) }

    suspend fun paymentCode(sourceId: String): ProviderResult<CampusPaymentCode> =
        cardRequest(sourceId) { adapter, session -> adapter.paymentCode(session) }

    suspend fun rechargeOptions(sourceId: String): ProviderResult<CampusRechargeOptions> =
        cardRequest(sourceId) { adapter, session -> adapter.rechargeOptions(session) }

    suspend fun rechargeAttempt(sourceId: String, accountKey: String) = withSourceLock(sourceId) {
        withContext(Dispatchers.IO) { authStore.rechargeAttempt(sourceId, accountKey) }
    }

    class RechargeCheck internal constructor(
        internal val attempt: AuthStore.RechargeAttempt,
        private val source: String,
        private val account: String,
        internal val revision: Long,
    ) {
        val amountMinor get() = attempt.amountMinor
        val createdAt get() = attempt.createdAt
        val receipts get() = attempt.receipts
        val paymentUrl = if (attempt.receipts == null) CampusRechargePayment.fromUrl(attempt.url)?.url else null
        internal fun withRecords(records: List<CampusTransaction>) =
            RechargeCheck(attempt.withRecords(records), source, account, revision)
        internal fun belongsTo(sourceId: String, accountKey: String) = source == sourceId && account == accountKey
        fun sameRequest(other: RechargeCheck) =
            other.belongsTo(source, account) && other.revision == revision && other.createdAt == createdAt &&
                other.amountMinor == amountMinor && other.attempt.url == attempt.url
    }

    suspend fun rechargeCheck(sourceId: String, accountKey: String): RechargeCheck? = withSourceLock(sourceId) {
        withContext(Dispatchers.IO) {
            authStore.rechargeAttempt(sourceId, accountKey)?.let { RechargeCheck(it, sourceId, accountKey, revision(sourceId)) }
        }
    }

    private fun currentAttempt(sourceId: String, accountKey: String, expected: RechargeCheck): AuthStore.RechargeAttempt? =
        authStore.rechargeAttempt(sourceId, accountKey)?.takeIf {
            expected.belongsTo(sourceId, accountKey) && expected.revision == revision(sourceId) && it.createdAt == expected.createdAt &&
                it.amountMinor == expected.amountMinor && it.url == expected.attempt.url
        }

    /** 保留已查到的到账证据，后续分页变化或查询范围缩短都不能让付款入口重新出现。 */
    suspend fun recordRechargeReceipts(
        sourceId: String, history: RechargeHistory, page: ProviderResult<CampusTransactionPage>,
    ): RechargeHistory.PageResult? = withSourceLock(sourceId) {
        withContext(Dispatchers.IO) {
            val accountKey = history.accountKey
            val expected = history.request
            val current = currentAttempt(sourceId, accountKey, expected) ?: return@withContext null
            val result = history.record(page, RechargeCheck(current, sourceId, accountKey, expected.revision))
            if (result.check.attempt !== current) authStore.saveRechargeAttempt(sourceId, accountKey, result.check.attempt)
            result
        }
    }

    class RechargeReview internal constructor(
        val check: RechargeCheck,
        val unavailable: Int,
    ) {
        val total = check.receipts?.recordIds.orEmpty().size
        val confirmed = check.receipts?.confirmedIds.orEmpty().size
        val incomplete = check.receipts?.legacyEarliestAt != null
        val cleared = check.receipts?.allConfirmed == true
    }

    /** 完整分页后逐笔查询。跨应用查询期间释放来源锁，写入前重新核对账号、订单和到账集合。 */
    suspend fun reviewRecharge(
        sourceId: String, accountKey: String, expected: RechargeCheck,
        history: RechargeHistory, reviews: CampusRechargeReviews,
    ): RechargeReview? = withContext(Dispatchers.IO) {
        suspend fun current(): AuthStore.RechargeAttempt? {
            if (!history.validFor(sourceId, accountKey, expected)) return null
            return currentAttempt(sourceId, accountKey, expected)?.takeIf { it.receipts == expected.receipts }
        }
        val attempt = withSourceLock(sourceId) { current() } ?: return@withContext null
        val receipts = attempt.receipts?.let(history::rebuild) ?: return@withContext RechargeReview(expected, 0)
        val results = reviews.reviewAll(sourceId, accountKey, receipts.pending)
        val updated = receipts.reviewed(results)
        val checked = AuthStore.RechargeAttempt(attempt.amountMinor, attempt.createdAt, attempt.url, updated)
        val review = RechargeReview(
            RechargeCheck(checked, sourceId, accountKey, expected.revision),
            results.values.count { it == CampusRechargeReviews.Review.UNAVAILABLE },
        )
        withSourceLock(sourceId) {
            if (current() == null) return@withSourceLock null
            if (review.cleared) authStore.clearRechargeAttempt(sourceId, accountKey)
            else if (updated != attempt.receipts) authStore.saveRechargeAttempt(sourceId, accountKey, checked)
            review
        }
    }

    /** 仅供用户核对旧订单后明确选择开始新充值。 */
    suspend fun clearReviewedRecharge(sourceId: String, accountKey: String, expected: RechargeCheck): Boolean = withSourceLock(sourceId) {
        withContext(Dispatchers.IO) {
            val current = currentAttempt(sourceId, accountKey, expected) ?: return@withContext false
            if (current.receipts != expected.receipts) return@withContext false
            authStore.clearRechargeAttempt(sourceId, accountKey)
            true
        }
    }

    suspend fun createRecharge(
        sourceId: String, accountKey: String, walletId: String, channelId: String, amountMinor: Long,
    ): ProviderResult<CampusRechargePayment> {
        val expected = revision(sourceId)
        if (!isActive(sourceId, expected)) return ProviderResult.Failure(ProviderError.AuthExpired)
        return withSourceLock(sourceId) {
            if (!isActive(sourceId, expected)) return@withSourceLock ProviderResult.Failure(ProviderError.AuthExpired)
            if (withContext(Dispatchers.IO) { authStore.hasRechargeAttempt(sourceId, accountKey) })
                return@withSourceLock ProviderResult.Failure(ProviderError.ParseFailed("请先核对上一次充值请求"))
            when (val result = session(sourceId, fresh = false)) {
                is ProviderResult.Failure -> result
                is ProviderResult.Success -> withContext(NonCancellable + Dispatchers.IO) {
                    if (!isActive(sourceId, expected)) return@withContext ProviderResult.Failure(ProviderError.AuthExpired)
                    var attempt: AuthStore.RechargeAttempt? = null
                    val payment = checkNotNull(registry[sourceId]?.campusCard).createRecharge(
                        result.value, accountKey, walletId, channelId, amountMinor,
                    ) {
                        check(attempt == null) { "同一次充值不能重复提交" }
                        val pending = AuthStore.RechargeAttempt(amountMinor, System.currentTimeMillis(), null)
                        authStore.saveRechargeAttempt(sourceId, accountKey, pending)
                        attempt = pending
                    }
                    if (payment is ProviderResult.Success) authStore.saveRechargeAttempt(sourceId, accountKey,
                        AuthStore.RechargeAttempt(amountMinor, checkNotNull(attempt).createdAt, payment.value.url))
                    payment
                }
            }
        }
    }

    suspend fun transactions(sourceId: String, from: java.time.LocalDate, to: java.time.LocalDate, offset: Int, count: Int = 30): ProviderResult<CampusTransactionPage> =
        cardRequest(sourceId) { adapter, session -> adapter.transactions(session, from, to, offset, count) }

    private suspend fun <T> cardRequest(
        sourceId: String,
        onSuccess: (T) -> Unit = {},
        operation: suspend (CampusCardAdapter, ProviderSession) -> ProviderResult<T>,
    ): ProviderResult<T> {
        val expected = revision(sourceId)
        return readForAccount(sourceId, expected) {
            val initial = access(sourceId, expectedRevision = expected)
            when (initial) {
                is ProviderResult.Failure -> initial
                is ProviderResult.Success -> queryCard(sourceId, initial.value, onSuccess, operation)
            }
        } ?: ProviderResult.Failure(ProviderError.AuthExpired)
    }

    private suspend fun <T> queryCard(
        sourceId: String,
        initial: Access,
        onSuccess: (T) -> Unit,
        operation: suspend (CampusCardAdapter, ProviderSession) -> ProviderResult<T>,
    ): ProviderResult<T> {
        var access = initial
        val adapter = checkNotNull(registry[sourceId]?.campusCard)
        var result = operation(adapter, access.session)
        if (result is ProviderResult.Failure && result.error == ProviderError.AuthExpired) {
            val renewed = withSourceLock(sourceId) {
                if (!isCurrent(sourceId, access)) return@withSourceLock ProviderResult.Failure(ProviderError.AuthExpired)
                val saved = withContext(Dispatchers.IO) { authStore.load(sourceId) }
                val auth = if (saved != null && saved != access.session) ProviderResult.Success(saved) else session(sourceId)
                when (auth) {
                    is ProviderResult.Failure -> auth
                    is ProviderResult.Success -> ProviderResult.Success(Access(auth.value, access.revision))
                }
            }
            if (renewed is ProviderResult.Failure) return renewed
            access = (renewed as ProviderResult.Success).value
            result = operation(adapter, access.session)
        }
        return withSourceLock(sourceId) {
            if (!isCurrent(sourceId, access)) ProviderResult.Failure(ProviderError.AuthExpired)
            else {
                if (result is ProviderResult.Success) onSuccess(result.value)
                result
            }
        }
    }

    suspend fun fetchSchedule(
        sourceId: String,
        onDiagnosticPage: ((String) -> Unit)? = null,
        onWeekProgress: ((Int, Int) -> Unit)? = null,
        onPageProgress: ((Int) -> Unit)? = null,
        onScheduleRead: () -> Unit = {},
        onDiagnosticStart: () -> Unit = {},
    ): ProviderResult<NormalizedSchedule> {
        val expected = revision(sourceId)
        val openedAt = repository.restoreRevision
        val result = readForAccount(sourceId, expected, openedAt) {
            withSyncLock(sourceId) {
                diagnose(sourceId, expected, openedAt, onDiagnosticPage, onWeekProgress, onPageProgress, onDiagnosticStart, onScheduleRead).also {
                    // 等待中的自动同步取得锁前，应当已经能看到本次诊断收到的重试间隔。
                    if (it is ProviderResult.Failure) {
                        retryWindow.recordFailure(sourceId, expected, it.error, SystemClock.elapsedRealtime())
                    }
                }
            }
        }
        if (repository.restoreRevision != openedAt) return diagnosticScheduleRestored()
        return result ?: diagnosticAccountChanged()
    }

    private fun diagnosticAccountChanged() = ProviderResult.Failure(ProviderError.Unknown("登录状态已变更，请重新诊断"))
    private fun diagnosticScheduleRestored() = ProviderResult.Failure(ProviderError.Unknown("课表已从备份恢复，请重新诊断"))

    private suspend fun diagnose(
        sourceId: String,
        expected: Long,
        openedAt: Long,
        onDiagnosticPage: ((String) -> Unit)?,
        onWeekProgress: ((Int, Int) -> Unit)?,
        onPageProgress: ((Int) -> Unit)?,
        onDiagnosticStart: () -> Unit,
        onScheduleRead: () -> Unit,
    ): ProviderResult<NormalizedSchedule> {
        if (repository.restoreRevision != openedAt) return diagnosticScheduleRestored()
        if (revision(sourceId) != expected) return diagnosticAccountChanged()
        onDiagnosticStart()
        val authentication = access(sourceId, fresh = true, expectedRevision = expected)
        if (repository.restoreRevision != openedAt) return diagnosticScheduleRestored()
        if (revision(sourceId) != expected) return diagnosticAccountChanged()
        if (authentication is ProviderResult.Failure) return authentication
        val access = (authentication as ProviderResult.Success).value
        var refreshed: ProviderSession? = null
        var page: String? = null
        onScheduleRead()
        val result = checkNotNull(registry[sourceId]).fetchSchedule(
            access.session,
            onWeekProgress = onWeekProgress,
            onPageProgress = onPageProgress,
            onDiagnosticPage = if (onDiagnosticPage == null) null else { html -> page = html },
        ) { refreshed = it }
        return withSourceLock(sourceId) {
            if (repository.restoreRevision != openedAt) diagnosticScheduleRestored()
            else if (!canApplySchedule(sourceId, access)) diagnosticAccountChanged()
            else {
                recordScheduleSession(sourceId, refreshed, result)
                page?.let { onDiagnosticPage?.invoke(it) }
                result
            }
        }
    }

    /** 持有来源锁并确认仍是当前会话后调用。 */
    internal suspend fun recordScheduleSession(
        sourceId: String,
        refreshed: ProviderSession?,
        result: ProviderResult<NormalizedSchedule>,
    ) {
        if (result is ProviderResult.Failure && result.error == ProviderError.AuthExpired) {
            markExpired(sourceId)
        } else if (refreshed != null) {
            withContext(Dispatchers.IO) { authStore.save(sourceId, refreshed) }
        }
    }
}
