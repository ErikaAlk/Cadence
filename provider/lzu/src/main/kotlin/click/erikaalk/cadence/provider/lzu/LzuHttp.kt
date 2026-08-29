package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderSession
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * 兰大教务的 HTTP 取数。
 *
 * 两个不能忘的实测事实：
 * - 页面是 **GBK**，按 UTF-8 读会得到一堆乱码，课名全废。
 * - 未登录时 302 到 `sso.lzu.edu.cn`。所以**自己处理跳转**，
 *   一看到 Location 指向 SSO 就判定会话失效，而不是傻跟到登录页再去解析。
 */
class LzuHttp(
    private val client: OkHttpClient = defaultClient(),
) {

    data class Page(val url: String, val html: String)

    /**
     * 取一个页面，自己跟内部跳转；跳到 SSO 就是登录态没了。
     */
    fun get(url: String, session: ProviderSession): ProviderResult<Page> {
        var current = url.toHttpUrlOrNull()
            ?: return ProviderResult.Failure(ProviderError.Unknown("URL 不合法"))
        // 跳转链上服务端可能换会话（青果登录链就会），一路把 Set-Cookie 收下来，
        // 否则后面几跳还在拿旧的那个，服务端当你没登录。
        val jar = session.cookies.toMutableMap()
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", USER_AGENT)
                .header("Cookie", cookieHeader(jar))
                .header("Accept", "text/html,application/xhtml+xml,*/*")
                .build()

            val response = try {
                client.newCall(request).execute()
            } catch (e: IOException) {
                return ProviderResult.Failure(ProviderError.Network(e.javaClass.simpleName))
            }

            response.use { r ->
                absorb(r.headers("Set-Cookie"), jar)
                if (r.isRedirect) {
                    val location = r.header("Location")
                        ?: return ProviderResult.Failure(ProviderError.Server(r.code))
                    val next = current.resolve(location)
                        ?: return ProviderResult.Failure(ProviderError.Unknown("跳转地址不合法"))
                    ProviderLog.d(TAG, "GET " + brief(current) + " → " + r.code + " → " + brief(next))
                    if (isAuthRedirect(next)) {
                        return ProviderResult.Failure(ProviderError.AuthExpired)
                    }
                    current = next
                    hops++
                    return@use
                }
                ProviderLog.d(TAG, "GET " + brief(current) + " → " + r.code)
                if (r.code !in 200..299) {
                    return ProviderResult.Failure(ProviderError.Server(r.code))
                }
                val bytes = r.body?.bytes()
                    ?: return ProviderResult.Failure(ProviderError.ParseFailed("响应没有正文"))
                val charset = charsetOf(r.header("Content-Type"))
                return ProviderResult.Success(Page(current.toString(), String(bytes, charset)))
            }
        }
        return ProviderResult.Failure(ProviderError.Unknown("跳转次数过多"))
    }

    /** 只记 host + path：query 里可能带 ticket 之类，日志不留。 */
    private fun brief(url: HttpUrl): String = url.host + url.encodedPath

    private fun cookieHeader(cookies: Map<String, String>): String =
        cookies.entries.joinToString("; ") { it.key + "=" + it.value }

    /** 只取 `name=value`，属性段（Path / HttpOnly / Expires）一律不管。 */
    private fun absorb(setCookies: List<String>, jar: MutableMap<String, String>) {
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').split('=', limit = 2)
            if (pair.size != 2) continue
            val name = pair[0].trim()
            val value = pair[1].trim()
            if (name.isEmpty()) continue
            if (value.isEmpty()) jar.remove(name) else jar[name] = value
        }
    }

    /** 教务页面标的是 gbk；标错或没标时也按 GBK 读，UTF-8 读出来是乱码。 */
    private fun charsetOf(contentType: String?): Charset {
        val declared = contentType
            ?.substringAfter("charset=", "")
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotEmpty() }
        return runCatching { Charset.forName(declared ?: DEFAULT_CHARSET) }
            .getOrElse { Charset.forName(DEFAULT_CHARSET) }
    }

    companion object {
        private const val TAG = "LzuHttp"
        private const val MAX_REDIRECTS = 5
        private const val DEFAULT_CHARSET = "GBK"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/140.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            // 自己处理跳转，否则分不清"内部跳一下"和"被踢去登录"
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * 这一跳是不是被踢回认证了。
 *
 * 判据只有一条（实测，见 CLAUDE.md 第四节）：**Location 指向统一身份认证域**。
 * 不能再顺带把「教务域内路径含 /login」也算上——兰大的登录入口本身就是
 * `jwk.lzu.edu.cn/academic/login/lzu/loginIds6Valid.jsp`，已登录的会话经过它是正常跳转，
 * 算成失效会让同步在第一跳就报「登录已失效」（v0.1.5 就是这么坏的）。
 */
internal fun isAuthRedirect(url: HttpUrl): Boolean =
    url.host.equals(LzuEndpoints.SSO_HOST, ignoreCase = true)
