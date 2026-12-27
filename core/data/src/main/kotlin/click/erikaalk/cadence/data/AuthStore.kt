package click.erikaalk.cadence.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import click.erikaalk.cadence.provider.ProviderSession
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val DIAGNOSTIC_PAGE = "last-schedule.html"

/**
 * 学校账号密码经设备 Keystore 加密保存在本机，不进入系统备份；用户开启云端备份时随备份整体加密。
 *
 * [putSecret] 保存情侣课表的 WebDAV 应用密码，每次请求都需要发送。
 * 存储内容仅限网盘的**应用密码**
 * （坚果云那种一次性生成、可单独吊销的），不是网盘账号密码本身。
 *
 * 用 Android Keystore 里的 AES-GCM 密钥加密后再写进 SharedPreferences：
 * Jetpack Security（EncryptedSharedPreferences）已经废弃了，官方现在的建议就是自己走 Keystore。
 * 设备密钥保存在 Keystore；云端备份在本机解密凭据后整体加密，恢复时使用新的设备密钥重新加密。
 */
class AuthStore(context: Context) {
    private val diagnosticPage by lazy { context.filesDir.resolve(DIAGNOSTIC_PAGE) }

    internal fun clearDiagnosticPage() {
        java.nio.file.Files.deleteIfExists(diagnosticPage.toPath())
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun save(sourceId: String, session: ProviderSession) {
        check(prefs.edit().putString(key(sourceId), encryptedSession(session)).commit()) {
            "保存学校登录会话失败"
        }
    }

    private fun encryptedSession(session: ProviderSession): String {
        val json = JSONObject().apply {
            val cookies = JSONObject()
            session.cookies.forEach { (k, v) -> cookies.put(k, v) }
            put("cookies", cookies)
            val extras = JSONObject()
            session.extras.forEach { (k, v) -> extras.put(k, v) }
            put("extras", extras)
        }.toString()
        return encrypt(json)
    }

    fun load(sourceId: String): ProviderSession? {
        val blob = prefs.getString(key(sourceId), null) ?: return null
        val json = runCatching { decrypt(blob) }.getOrNull() ?: return null
        return runCatching {
            val root = JSONObject(json)
            ProviderSession(
                cookies = root.optJSONObject("cookies").toMap(),
                extras = root.optJSONObject("extras").toMap(),
            )
        }.getOrNull()?.takeIf { !it.isEmpty }
    }

    fun clear(sourceId: String) {
        check(prefs.edit().remove(key(sourceId)).remove(credentialsKey(sourceId)).commit()) {
            "清除学校登录信息失败"
        }
    }

    class RechargeAttempt(
        val amountMinor: Long,
        val createdAt: Long,
        val url: String?,
        val receipts: RechargeReceipts? = null,
    ) {
        override fun toString() = "RechargeAttempt(redacted)"
    }

    fun hasRechargeAttempt(sourceId: String, accountKey: String) =
        prefs.contains(rechargeKey(sourceId, accountKey))

    fun rechargeAttempt(sourceId: String, accountKey: String): RechargeAttempt? {
        val value = prefs.getString(rechargeKey(sourceId, accountKey), null) ?: return null
        val json = JSONObject(decrypt(value))
        val receipts = RechargeReceipts.readFrom(json)
        return RechargeAttempt(json.getLong("amount"), json.getLong("createdAt"), json.optString("url").takeIf { it.isNotBlank() }, receipts)
    }

    fun saveRechargeAttempt(sourceId: String, accountKey: String, attempt: RechargeAttempt) {
        val value = JSONObject().put("amount", attempt.amountMinor).put("createdAt", attempt.createdAt)
        attempt.url?.let { value.put("url", it) }
        attempt.receipts?.writeTo(value)
        check(prefs.edit().putString(rechargeKey(sourceId, accountKey), encrypt(value.toString())).commit()) { "保存充值请求失败" }
    }

    fun clearRechargeAttempt(sourceId: String, accountKey: String) {
        check(prefs.edit().remove(rechargeKey(sourceId, accountKey)).commit()) { "清除充值请求失败" }
    }

    /** 切换账号时一次发布会话和对应凭据，网页登录同时清除旧账号的密码。 */
    fun saveLogin(sourceId: String, session: ProviderSession, credentials: Pair<String, String>? = null) {
        val editor = prefs.edit().putString(key(sourceId), encryptedSession(session))
        if (credentials == null) {
            editor.remove(credentialsKey(sourceId))
        } else {
            val (username, password) = credentials
            val value = JSONObject().put("username", username).put("password", password).toString()
            editor.putString(credentialsKey(sourceId), encrypt(value))
        }
        check(editor.commit()) { "保存学校登录信息失败" }
    }

    internal fun credentials(sourceId: String): Pair<String, String>? {
        val value = prefs.getString(credentialsKey(sourceId), null) ?: return null
        val json = JSONObject(decrypt(value))
        return json.getString("username") to json.getString("password")
    }

    fun hasSession(sourceId: String): Boolean = load(sourceId) != null

    /** 账号密码登录无需网页保活，跳过移动端会话解密。 */
    fun webLoginSession(sourceId: String): ProviderSession? =
        if (prefs.contains(credentialsKey(sourceId))) null else load(sourceId)

    // ── 任意密文（目前只有 WebDAV 应用密码）────────────────

    fun putSecret(key: String, value: String) {
        check(prefs.edit().putString(secretPrefKey(key), encrypt(value)).commit()) { "保存网盘凭据失败" }
    }

    fun secret(key: String): String? {
        val blob = prefs.getString(secretPrefKey(key), null) ?: return null
        return runCatching { decrypt(blob) }.getOrNull()
    }

    fun clearSecret(key: String) {
        check(prefs.edit().remove(secretPrefKey(key)).commit()) { "清除网盘凭据失败" }
    }

    /** 未完成的充值只对本机有效：不进备份，恢复时也保留本机的，免得旧的支付请求被带回来。 */
    fun exportForCloudBackup(): JSONObject = JSONObject().apply {
        prefs.all.toSortedMap().filterKeys { !it.startsWith(RECHARGE_PREFIX) }.forEach { (name, value) -> put(name, decrypt(value as String)) }
    }

    fun restoreFromCloudBackup(values: JSONObject) {
        val editor = prefs.edit()
        prefs.all.keys.filterNot { it.startsWith(RECHARGE_PREFIX) }.forEach(editor::remove)
        values.keys().forEach { name ->
            require(BACKUP_PREFIXES.any(name::startsWith)) { "认证信息格式不受支持" }
            editor.putString(name, encrypt(values.getString(name)))
        }
        check(editor.commit()) { "恢复认证信息失败" }
        clearDiagnosticPage()
    }

    // ── 加解密 ──────────────────────────────────────────────

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val bytes = cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val parts = blob.split(":")
        require(parts.size == 2) { "存储格式不对" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val data = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(data))
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private fun key(sourceId: String) = "$SESSION_PREFIX$sourceId"
    private fun credentialsKey(sourceId: String) = "$CREDENTIALS_PREFIX$sourceId"
    private fun rechargeKey(sourceId: String, accountKey: String) = "$RECHARGE_PREFIX${sourceId}_$accountKey"

    private fun secretPrefKey(name: String) = "$SECRET_PREFIX$name"

    private fun JSONObject?.toMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val out = mutableMapOf<String, String>()
        keys().forEach { k -> out[k] = optString(k) }
        return out
    }

    private companion object {
        const val PREFS = "cadence_auth"
        const val SESSION_PREFIX = "session_"
        const val CREDENTIALS_PREFIX = "credentials_"
        const val SECRET_PREFIX = "secret_"
        const val RECHARGE_PREFIX = "recharge_"
        val BACKUP_PREFIXES = listOf(SESSION_PREFIX, CREDENTIALS_PREFIX, SECRET_PREFIX)
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "cadence_auth_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}
