package click.erikaalk.cadence.sync

import click.erikaalk.cadence.data.SchoolAccounts
import click.erikaalk.cadence.data.SettingsStore
import click.erikaalk.cadence.provider.ProviderLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 把当前会话报给保活服务器，让它替你按时碰教务。
 *
 * **它买到的是"一天重登一次"，不是"永不失效"**：实测每 10 分钟碰一次能连着活
 * 13 个多小时，但 00:00~00:10 之间整批变 302——教务自己在午夜清会话，拦不住。
 *
 * **默认关闭。** 打开就等于把教务会话交给别人的机器，这是个信任边界，
 * 得用户自己点头，不能替他决定。
 *
 * 服务端不做鉴权也不发 token：它收下之前会拿这个 cookie 真去请求一次，
 * 活的才留——没有有效会话就注册不进来。所以同学装上同一个包、打开开关就能用。
 */
object KeepAlive {

    const val ENDPOINT = "https://cadence.erikaalk.click/keepalive"

    /** 失败无所谓，保活本来就是锦上添花，不能因为它让同步或登录出错。 */
    suspend fun register(accounts: SchoolAccounts, settings: SettingsStore, sourceId: String): Unit = withContext(Dispatchers.IO) {
        val cookie = accounts.prepareKeepAlive(sourceId, settings) ?: return@withContext
        runCatching {
            val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.instanceFollowRedirects = false
                conn.doOutput = true
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000   // 服务端要先去教务验一次，慢
                conn.outputStream.use { it.write(cookie.toByteArray()) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }.onSuccess { ProviderLog.d(TAG, "保活注册 → $it") }
            .onFailure { ProviderLog.d(TAG, "保活注册失败：" + it.javaClass.simpleName) }
    }

    private const val TAG = "KeepAlive"
}
