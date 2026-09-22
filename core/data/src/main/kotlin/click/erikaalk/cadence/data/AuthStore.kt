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

/**
 * 认证状态的落盘。**教务的账号密码一个字节都不存**，只存后续同步必需的 cookie。
 *
 * 唯一的例外是 [putSecret]：情侣课表的 WebDAV 每次请求都要重发密码，
 * 协议本身没有换 token 这一步，存是唯一选择。存的也只该是网盘的**应用密码**
 * （坚果云那种一次性生成、可单独吊销的），不是网盘账号密码本身。
 *
 * 用 Android Keystore 里的 AES-GCM 密钥加密后再写进 SharedPreferences：
 * Jetpack Security（EncryptedSharedPreferences）已经废弃了，官方现在的建议就是自己走 Keystore。
 * 密钥不出 Keystore，App 卸载即失效——这正是我们想要的，重装就该重新登录。
 */
class AuthStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(sourceId: String, session: ProviderSession) {
        val json = JSONObject().apply {
            val cookies = JSONObject()
            session.cookies.forEach { (k, v) -> cookies.put(k, v) }
            put("cookies", cookies)
            val extras = JSONObject()
            session.extras.forEach { (k, v) -> extras.put(k, v) }
            put("extras", extras)
        }.toString()
        prefs.edit().putString(key(sourceId), encrypt(json)).apply()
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
        prefs.edit().remove(key(sourceId)).apply()
    }

    fun hasSession(sourceId: String): Boolean = load(sourceId) != null

    // ── 任意密文（目前只有 WebDAV 应用密码）────────────────

    fun putSecret(key: String, value: String) {
        prefs.edit().putString(secretPrefKey(key), encrypt(value)).apply()
    }

    fun secret(key: String): String? {
        val blob = prefs.getString(secretPrefKey(key), null) ?: return null
        return runCatching { decrypt(blob) }.getOrNull()
    }

    fun clearSecret(key: String) {
        prefs.edit().remove(secretPrefKey(key)).apply()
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

    private fun key(sourceId: String) = "session_$sourceId"

    private fun secretPrefKey(name: String) = "secret_$name"

    private fun JSONObject?.toMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val out = mutableMapOf<String, String>()
        keys().forEach { k -> out[k] = optString(k) }
        return out
    }

    private companion object {
        const val PREFS = "cadence_auth"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "cadence_auth_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}
