package click.erikaalk.cadence.data

import android.content.Context
import click.erikaalk.cadence.domain.MikcbFormat
import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.provider.ProviderLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant

/**
 * 情侣课表：跟轻屿课表（mikcb）互通。
 *
 * **没有服务器**，就是一个共享的 WebDAV 目录加两个槽位文件：
 * 我写 `couple-slot-<我的槽>.mikcb`，读 `couple-slot-<对方的槽>.mikcb`。
 * 路径、文件名、目录都照抄轻屿课表的默认值（`couple_webdav_config.dart`），
 * 对方那边不用改任何设置就能对上。**别为了好看改名**，改了就不通了。
 *
 * 两台设备必须选不同的槽位。选同一个的后果不是报错，是各自把对方的文件
 * 覆盖掉、然后把自己的课表当成"TA 的课表"读回来——所以槽位在设置里是显式选的。
 *
 * 对方的课表**不进数据库**：它整份只读、整份替换，建表反而要为它写迁移。
 * 原样存一份 JSON 在私有目录，重启后直接读回来。
 */
class CoupleRepository(
    context: Context,
    private val settings: SettingsStore,
    private val authStore: AuthStore,
) {

    private val cacheFile = File(context.filesDir, PARTNER_FILE)
    private val cacheMutex = Mutex()
    private val uploadMutex = Mutex()
    @Volatile
    private var revision = 0L
    val partnerRevision: Long get() = revision
    // 拉取对方课表也会更新缓存版本，只有网盘连接变更才会使待上传的课表失效。
    @Volatile
    var connectionRevision = 0L
        private set
    private var connectionChanged = CompletableDeferred<Unit>()

    /** 持有缓存锁时调用。仅结束旧上传的等待，教务同步仍可继续。 */
    private fun advanceConnection() {
        revision++
        connectionRevision++
        connectionChanged.complete(Unit)
        connectionChanged = CompletableDeferred()
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(15))
            .readTimeout(Duration.ofSeconds(30))
            .writeTimeout(Duration.ofSeconds(30))
            .build()
    }

    private val _partner = MutableStateFlow<PartnerSchedule?>(null)

    /** TA 的课表。没连接、没拉到、或者解析不了都是 null。 */
    val partner: StateFlow<PartnerSchedule?> = _partner.asStateFlow()

    /** 启动时把上次拉到的读回来，别等这次同步成功才有得看。 */
    suspend fun restore() = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val text = runCatching { cacheFile.takeIf { it.exists() }?.reader()?.use { it.readPartnerText() } }.getOrNull()
                ?: return@withLock
            _partner.value = runCatching { MikcbFormat.decode(text) }.getOrNull()
        }
    }

    // ── 连接 ────────────────────────────────────────────────

    /**
     * 试一次再存。存了才发现密码不对的话，用户看到的是"已连接"却永远同步失败。
     * 返回 null 表示成功，否则是给用户看的那句话。
     */
    suspend fun connect(user: String, password: String, slot: Int, myName: String): String? {
        require(slot in 1..2) { "请选择 1 号或 2 号槽位" }
        val expected = connectionRevision
        return withContext(Dispatchers.IO) {
            val auth = Credentials.basic(user.trim(), password)
            val probe = runCatching {
                // PROPFIND 而不是 GET：网盘根目录多半不给 GET，但一定给 PROPFIND
                http.newBuilder().followRedirects(false).build().newCall(
                    Request.Builder()
                        .url(BASE_URL)
                        .header("Authorization", auth)
                        .header("Depth", "0")
                        .method("PROPFIND", null)
                        .build(),
                ).execute().use { it.code }
            }.getOrElse { return@withContext networkMessage(it) }

            connectionFailure(probe)?.let { return@withContext it }

            saveConnection(expected, user, password, slot, myName)
        }
    }

    internal suspend fun saveConnection(
        expected: Long, user: String, password: String, slot: Int, myName: String,
    ): String? = cacheMutex.withLock {
        currentCoroutineContext().ensureActive()
        if (expected != connectionRevision) return@withLock "网盘连接已更改，本次验证已取消"
        withContext(NonCancellable) {
            advanceConnection()
            authStore.putSecret(SECRET_KEY, password)
            settings.setCoupleAccount(user.trim(), slot, myName.trim())
        }
        null
    }

    /** 只断网盘。TA 的课表留着——课表页上那些块不该因为换个网盘账号就消失。 */
    suspend fun disconnect() = withContext(Dispatchers.IO + NonCancellable) {
        cacheMutex.withLock {
            advanceConnection()
            authStore.clearSecret(SECRET_KEY)
            settings.clearCouple()
        }
    }

    /** 解除绑定：把 TA 的课表丢掉，网盘连接不动。 */
    suspend fun forgetPartner() = withContext(Dispatchers.IO + NonCancellable) {
        cacheMutex.withLock {
            Files.deleteIfExists(cacheFile.toPath())
            revision++
            settings.setCoupleUpdatedAt(0)
            _partner.value = null
        }
    }

    // ── 不走网盘的那条路 ────────────────────────────────────

    /**
     * 生成一份给对方的课表文件内容，直接发微信也行。
     *
     * 网盘不是必须的：这条路让没有坚果云的人也能用，代价是每次调课都要重发一次。
     */
    suspend fun exportForPartner(schedule: Schedule): String {
        val config = settings.current().couple
        return encodeMine(schedule, config)
    }

    /** 从文件导入 TA 的课表。解析不了就原样返回那句话，本地缓存不动。 */
    suspend fun importFromText(text: String): String? = importFromFile { text }

    suspend fun importFromFile(read: suspend () -> String): String? = withContext(Dispatchers.IO) {
        val expected = cacheMutex.withLock { revision }
        val text = runCatching { read() }.getOrElse {
            currentCoroutineContext().ensureActive()
            return@withContext if (it is PartnerFileTooLarge) TOO_LARGE else "无法读取这个文件"
        }
        val parsed = runCatching { MikcbFormat.decode(text) }
            .getOrElse { return@withContext it.message ?: "这份文件读不懂" }
        currentCoroutineContext().ensureActive()
        savePartner(text, parsed, expected)
    }

    private suspend fun savePartner(text: String, parsed: PartnerSchedule, expected: Long): String? =
        cacheMutex.withLock {
            if (expected != revision) return@withLock PARTNER_CHANGED
            withContext(NonCancellable) {
                // 临时文件和缓存位于同一目录，写入中断时保留原来的课表。
                val result = runCatching {
                    val pending = File(cacheFile.parentFile, "$PARTNER_FILE.new")
                    try {
                        pending.outputStream().use {
                            it.write(text.toByteArray())
                            it.fd.sync()
                        }
                        Files.move(pending.toPath(), cacheFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    } finally {
                        pending.delete()
                    }
                }
                result.exceptionOrNull()?.let {
                    if (it !is IOException) throw it
                    return@withContext "无法保存 TA 的课表，请检查存储空间"
                }
                revision++
                settings.setCoupleUpdatedAt(System.currentTimeMillis())
                _partner.value = parsed
                null
            }
        }

    /** 设置页上要显示"我在读哪个文件"，让两个人能当场核对槽位有没有选重。 */
    fun partnerRemotePath(config: CoupleSettings): String =
        REMOTE_FOLDER + slotFileName(config.partnerSlot)

    fun myRemotePath(config: CoupleSettings): String =
        REMOTE_FOLDER + slotFileName(config.slot)

    // ── 同步 ────────────────────────────────────────────────

    /** 把我的课表写进我的槽位，让对方的轻屿课表能拉到。 */
    internal suspend fun push(
        restored: Deferred<Unit>?,
        expected: Long = connectionRevision,
        readSchedule: suspend () -> Schedule?,
    ): String? {
        if (restored == null || restored.isCompleted) return SCHEDULE_RESTORED
        if (expected != connectionRevision) return CONNECTION_CHANGED
        // 轮到本次上传才读取课表，避免慢请求最后写回旧内容。网络传输不占用缓存锁。
        return uploadMutex.withLock { pushLocked(expected, restored, readSchedule) }
    }

    private suspend fun pushLocked(
        expected: Long,
        restored: Deferred<Unit>,
        readSchedule: suspend () -> Schedule?,
    ): String? = withContext(Dispatchers.IO) {
        val changed = cacheMutex.withLock {
            if (restored.isCompleted) return@withContext SCHEDULE_RESTORED
            if (expected != connectionRevision) return@withContext CONNECTION_CHANGED
            if (!settings.current().couple.connected) return@withContext NOT_CONNECTED
            connectionChanged
        }
        val schedule = coroutineScope {
            val read = async { readSchedule() }
            select<Schedule?> {
                changed.onAwait { read.cancel(); null }
                restored.onAwait { read.cancel(); null }
                read.onAwait { it }
            }
        } ?: return@withContext if (changed.isCompleted) CONNECTION_CHANGED else SCHEDULE_RESTORED
        currentCoroutineContext().ensureActive()
        val (config, auth) = cacheMutex.withLock {
            if (restored.isCompleted) return@withContext SCHEDULE_RESTORED
            if (expected != connectionRevision) return@withContext CONNECTION_CHANGED
            val current = settings.current().couple
            current to (auth(current) ?: return@withContext NOT_CONNECTED)
        }
        val body = encodeMine(schedule, config)
        ensureFolder(auth, expected, restored)?.let { return@withContext it }
        uploadInterruption(expected, restored)?.let { return@withContext it }
        runCatching {
            http.newCall(
                Request.Builder()
                    .url(fileUrl(config.slot))
                    .header("Authorization", auth)
                    .put(body.toRequestBody(JSON))
                    .build(),
            ).execute().use { response ->
                if (!response.isSuccessful) return@withContext "上传失败：坚果云返回 " + response.code
            }
        }.getOrElse { return@withContext networkMessage(it) }
        ProviderLog.d(TAG, "已上传我的课表到槽位 " + config.slot)
        null
    }

    internal suspend fun uploadInterruption(expected: Long, restored: Deferred<Unit>): String? {
        currentCoroutineContext().ensureActive()
        if (cacheMutex.withLock { expected != connectionRevision }) return CONNECTION_CHANGED
        return if (restored.isCompleted) SCHEDULE_RESTORED else null
    }

    /** 拉对方的槽位。成功时刷新 [partner]。 */
    suspend fun pull(expected: Long = partnerRevision, automatic: Boolean = false): String? = withContext(Dispatchers.IO) {
        val (config, auth) = cacheMutex.withLock {
            if (expected != revision) return@withContext if (automatic) null else PARTNER_CHANGED
            val current = settings.current().couple
            if (automatic && !current.autoPull) return@withContext null
            current to (auth(current) ?: return@withContext NOT_CONNECTED)
        }
        val text = runCatching {
            http.newCall(
                Request.Builder()
                    .url(fileUrl(config.partnerSlot))
                    .header("Authorization", auth)
                    .get()
                    .build(),
            ).execute().use { response ->
                when {
                    response.code == 404 -> return@withContext PARTNER_MISSING
                    !response.isSuccessful -> return@withContext "拉取失败：坚果云返回 " + response.code
                    else -> response.body?.byteStream()?.reader()?.use { it.readPartnerText() }
                }
            }
        }.getOrElse { return@withContext networkMessage(it) }

        if (text.isNullOrBlank()) return@withContext PARTNER_MISSING

        val parsed = runCatching { MikcbFormat.decode(text) }
            .getOrElse { return@withContext it.message ?: "TA 的课表读不懂" }

        savePartner(text, parsed, expected)
    }

    // ── WebDAV ──────────────────────────────────────────────

    private fun auth(config: CoupleSettings): String? {
        if (!config.connected) return null
        val password = authStore.secret(SECRET_KEY) ?: return null
        return Credentials.basic(config.webdavUser, password)
    }

    /**
     * 目录不存在时 PUT 会 409，所以逐级 MKCOL。
     * **405 是"已经有了"，不是错误**，不能当失败处理。
     */
    private suspend fun ensureFolder(auth: String, expected: Long, restored: Deferred<Unit>): String? {
        var path = ""
        for (segment in REMOTE_FOLDER.trim('/').split('/')) {
            uploadInterruption(expected, restored)?.let { return it }
            path += "/$segment"
            val request = Request.Builder()
                .url(BASE_URL.trimEnd('/') + path + "/")
                .header("Authorization", auth)
                .method("MKCOL", null)
                .build()
            val code = runCatching { http.newCall(request).execute().use { it.code } }
                .getOrElse { return networkMessage(it) }
            folderFailure(code)?.let { return it }
        }
        return null
    }

    private fun encodeMine(schedule: Schedule, config: CoupleSettings): String =
        MikcbFormat.encode(
            schedule = schedule,
            profileName = config.myName.ifBlank { MikcbFormat.DEFAULT_PARTNER_NAME },
            exportedAt = Instant.now(),
        )

    private fun slotFileName(slot: Int): String =
        "couple-slot-" + (if (slot == 2) 2 else 1) + ".mikcb"

    private fun fileUrl(slot: Int): String =
        BASE_URL.trimEnd('/') + REMOTE_FOLDER + slotFileName(slot)

    /** 网络异常不给用户看类名。同时避免把 URL 或凭据带进消息里。 */
    private fun networkMessage(error: Throwable): String =
        when (error) {
            is PartnerFileTooLarge -> TOO_LARGE
            is IOException -> "连不上坚果云，检查网络"
            else -> "同步出错了"
        }

    companion object {
        internal fun connectionFailure(status: Int): String? = when (status) {
            401, 403 -> "账号或应用密码不对"
            in 200..299 -> null
            else -> "坚果云返回 $status"
        }

        internal fun folderFailure(status: Int): String? =
            if (status in 200..299 || status == 405) null else "无法准备课表目录，坚果云返回 $status"

        const val NOT_CONNECTED = "还没连接坚果云"
        private const val PARTNER_CHANGED = "绑定或课表已更改，本次更新已取消"
        private const val CONNECTION_CHANGED = "网盘连接已更改，本次上传已取消"
        private const val SCHEDULE_RESTORED = "课表已恢复，本次上传已取消"
        const val PARTNER_MISSING = "TA 还没上传课表"

        /** 坚果云的 WebDAV 入口。轻屿课表的默认值，两边必须一致。 */
        const val BASE_URL = "https://dav.jianguoyun.com/dav/"

        /** 轻屿课表的默认共享目录。**改了就跟对方对不上**。 */
        const val REMOTE_FOLDER = "/Apps/qingyu-couple/"

        private const val PARTNER_FILE = "partner-timetable.mikcb"
        private const val SECRET_KEY = "couple_webdav_password"
        private const val TAG = "Couple"

        private val JSON = "application/json; charset=utf-8".toMediaType()

    }
}

private const val MAX_PARTNER_CHARS = 4 * 1024 * 1024
private const val TOO_LARGE = "情侣课表文件过大，最多支持 $MAX_PARTNER_CHARS 个字符"
private class PartnerFileTooLarge : IOException(TOO_LARGE)

/** 本地文件、缓存和网盘共用相同上限，超限时整份拒收。 */
fun java.io.Reader.readPartnerText(): String = buildString {
    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = this@readPartnerText.read(buffer)
        if (count < 0) break
        if (length + count > MAX_PARTNER_CHARS) throw PartnerFileTooLarge()
        appendRange(buffer, 0, count)
    }
}
