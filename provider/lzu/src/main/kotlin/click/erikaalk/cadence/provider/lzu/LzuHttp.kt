package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderError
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
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", USER_AGENT)
                .header("Cookie", cookieHeader(session))
                .header("Accept", "text/html,application/xhtml+xml,*/*")
                .build()

            val response = try {
                client.newCall(request).execute()
            } catch (e: IOException) {
                return ProviderResult.Failure(ProviderError.Network(e.javaClass.simpleName))
            }

            response.use { r ->
                if (r.isRedirect) {
                    val location = r.header("Location")
                        ?: return ProviderResult.Failure(ProviderError.Server(r.code))
                    val next = current.resolve(location)
                        ?: return ProviderResult.Failure(ProviderError.Unknown("跳转地址不合法"))
                    if (isAuthRedirect(next)) {
                        return ProviderResult.Failure(ProviderError.AuthExpired)
                    }
                    current = next
                    hops++
                    return@use
                }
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

    private fun isAuthRedirect(url: HttpUrl): Boolean =
        url.host.equals(LzuEndpoints.SSO_HOST, ignoreCase = true) ||
            url.encodedPath.contains("/login", ignoreCase = true)

    private fun cookieHeader(session: ProviderSession): String =
        session.cookies.entries.joinToString("; ") { it.key + "=" + it.value }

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
