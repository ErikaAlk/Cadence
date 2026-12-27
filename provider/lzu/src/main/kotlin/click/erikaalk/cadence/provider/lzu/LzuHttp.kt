package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderSession
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import org.jsoup.Jsoup
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Converter
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.HeaderMap
import retrofit2.http.Url
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 兰大教务的 HTTP 取数。
 *
 * 两个不能忘的实测事实：
 * - 页面是 **GBK**，按 UTF-8 读会得到一堆乱码，课名全废。
 * - 未登录时 302 到 `sso.lzu.edu.cn`。所以**自己处理跳转**，
 *   一看到 Location 指向 SSO 就判定会话失效，而不是傻跟到登录页再去解析。
 */
class LzuHttp(client: OkHttpClient = defaultClient()) {
    private interface Endpoint {
        @GET fun get(@Url url: String, @HeaderMap headers: Headers): Call<String>
    }

    private val endpoint = Retrofit.Builder().baseUrl(LzuEndpoints.BASE)
        .client(client.newBuilder().followRedirects(false).build())
        .addConverterFactory(object : Converter.Factory() {
            override fun responseBodyConverter(
                type: java.lang.reflect.Type, annotations: Array<out Annotation>, retrofit: Retrofit,
            ) = if (type == String::class.java) Converter<ResponseBody, String> { decodePage(it) } else null
        }).build().create(Endpoint::class.java)

    data class Page(val url: String, val html: String) {
        override fun toString() = "Page(redacted)"
    }

    internal data class WebResponse(val raw: okhttp3.Response, val html: String?) {
        override fun toString() = "WebResponse(code=${raw.code})"

        val redirect = if (raw.isRedirect) raw.header("Location")?.let(raw.request.url::resolve) else null
        val error: ProviderError?
            get() = when {
                raw.isSuccessful || raw.isRedirect -> null
                raw.code == 401 -> ProviderError.AuthExpired
                else -> raw.headers.serverError(raw.code)
            }
    }

    /** 正文由传输层完整读取，读取中断与连接中断走同一条失败路径。 */
    internal suspend fun readPage(request: Request): ProviderResult<WebResponse> =
        suspendCancellableCoroutine { continuation ->
            val log = ProviderLog.timedRequestLogger(TAG)
            val call = endpoint.get(request.url.toString(), request.headers)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback<String> {
                override fun onResponse(call: Call<String>, response: Response<String>) {
                    response.errorBody()?.close()
                    if (continuation.isActive) {
                        val page = WebResponse(response.raw(), response.body())
                        if (log != null) {
                            val destination = page.redirect?.let { " → " + brief(it) }.orEmpty()
                            log("GET ${brief(request.url)} → ${response.code()}$destination ·")
                        }
                        continuation.resume(ProviderResult.Success(page))
                    }
                }

                override fun onFailure(call: Call<String>, error: Throwable) {
                    if (!continuation.isActive) return
                    if (error !is IOException) return continuation.resumeWithException(error)
                    log?.invoke("读取教务网页 ${error.javaClass.simpleName}")
                    continuation.resume(ProviderResult.Failure(ProviderError.Network(error)))
                }
            })
        }

    /**
     * 取一个页面，自己跟内部跳转；跳到 SSO 就是登录态没了。
     *
     * cookie 罐由调用方持有并跨请求复用——**一次抓取要走好几页**，
     * 每页都从原始会话重新开始的话，中途换发的会话下一页就丢了。
     * 同一轮查找中若另一条路径已经请求过目标页面，返回 null 继续检查其他入口。
     */
    suspend fun get(url: String, jar: SessionJar): ProviderResult<Page>? {
        var current = url.toHttpUrlOrNull()
            ?: return ProviderResult.Failure(ProviderError.ParseFailed("教务页面地址无效"))
        var hops = 0
        val visits = RedirectVisits()
        while (hops <= MAX_REDIRECTS) {
            currentCoroutineContext().ensureActive()
            if (!current.isAcademicOrigin()) {
                return ProviderResult.Failure(ProviderError.ParseFailed("教务页面地址不属于学校教务系统"))
            }
            if (!current.allowsStudentSchedule()) {
                return ProviderResult.Failure(ProviderError.ParseFailed("教务网页跳转到了其他类型的课表"))
            }
            val cookies = jar.header()
            if (!visits.enter(current, cookies)) {
                return ProviderResult.Failure(ProviderError.ParseFailed("教务页面循环跳转"))
            }
            if (!jar.recordRequest(current)) return null
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", USER_AGENT)
                .header("Cookie", cookies)
                .header("Accept", "text/html,application/xhtml+xml,*/*")
                .build()

            val loaded = readPage(request)
            if (loaded is ProviderResult.Failure) return loaded
            val page = (loaded as ProviderResult.Success).value
            page.raw.let { r ->
                jar.absorb(r.headers("Set-Cookie"), current)
                if (r.isRedirect) {
                    if (r.header("Location").isNullOrBlank()) {
                        return ProviderResult.Failure(ProviderError.ParseFailed("教务页面缺少跳转地址"))
                    }
                    val next = page.redirect
                        ?: return ProviderResult.Failure(ProviderError.ParseFailed("教务页面跳转地址无效"))
                    if (isAuthRedirect(next)) {
                        return ProviderResult.Failure(ProviderError.AuthExpired)
                    }
                    current = next
                    hops++
                    return@let
                }
                page.error?.let { return ProviderResult.Failure(it) }
                val html = page.html
                    ?: return ProviderResult.Failure(ProviderError.ParseFailed("响应没有正文"))
                return ProviderResult.Success(Page(current.toString(), html))
            }
        }
        return ProviderResult.Failure(ProviderError.ParseFailed("教务页面跳转超过 $MAX_REDIRECTS 次"))
    }

    private fun brief(url: HttpUrl): String = url.host + url.diagnosticPath()

    /** 保留原始 HTML 供诊断，OkHttp 读取正文时优先识别字节顺序标记。 */
    internal fun decodePage(body: ResponseBody): String = body.use {
        if (body.contentType()?.charset() != null) return body.string()
        val prefix = body.source().peek().use { peek ->
            peek.request(HTML_HEAD_BYTES)
            peek.readUtf8(minOf(peek.buffer.size, HTML_HEAD_BYTES))
        }
        val type = if (prefix.contains("<meta", ignoreCase = true)) {
            Jsoup.parse(prefix).head().select("meta[charset], meta[http-equiv=content-type]")
                .firstNotNullOfOrNull { meta ->
                    val content = if (meta.hasAttr("charset")) "text/html; charset=" + meta.attr("charset").trim()
                        else meta.attr("content")
                    content.toMediaTypeOrNull()?.takeIf { it.charset() != null }
                }
        } else null
        body.source().asResponseBody(type ?: DEFAULT_HTML, body.contentLength()).string()
    }

    companion object {
        private const val TAG = "LzuHttp"
        private const val MAX_REDIRECTS = 5
        private const val HTML_HEAD_BYTES = 1024L
        private val DEFAULT_HTML = "text/html; charset=GBK".toMediaType()
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/140.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            // 自己处理跳转，否则分不清"内部跳一下"和"被踢去登录"
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            // 服务器持续零星返回数据时，单次读取可能一直没有超时。
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * 一次抓取里共享的 cookie 罐。
 *
 * 两件事都归它管：
 * - **跨页复用**。一次同步要翻好几页才摸到课表，中途换发的会话得一路带下去。
 * - **换了要能存回本地**。青果的跳转链会中途换 `JSESSIONID`；只在内存里换，
 *   下次同步照样拿作废的那个去请求，表现是"刚同步过，一会儿又说登录失效"。
 */
class SessionJar(session: ProviderSession) {

    private val extras = session.extras
    private val cookies = session.cookies.toMutableMap()
    private val initial = session.cookies
    private val requested = mutableSetOf<String>()
    private var cachedHeader: String? = null

    internal fun recordRequest(url: HttpUrl): Boolean =
        requested.add(if (url.fragment == null) url.toString() else url.newBuilder().fragment(null).build().toString())

    internal fun alreadyRequested(url: String) = url in requested

    fun header(): String = cachedHeader ?: cookies.entries.joinToString("; ") { it.key + "=" + it.value }
        .also { cachedHeader = it }

    fun absorb(setCookies: List<String>, url: HttpUrl = LzuEndpoints.HOME.toHttpUrl()) {
        if (setCookies.isEmpty()) return
        // 同一响应可能先清除再设置同名 Cookie，只应用最终有效的指令。
        val updates = linkedMapOf<String, Cookie>()
        for (raw in setCookies) {
            val cookie = Cookie.parse(url, raw) ?: continue
            updates[cookie.name] = cookie
        }
        val now = System.currentTimeMillis()
        for (cookie in updates.values) {
            val changed = if (cookie.value.isEmpty() || cookie.expiresAt <= now) {
                cookies.remove(cookie.name) != null
            } else cookies.put(cookie.name, cookie.value) != cookie.value
            if (changed) {
                cachedHeader = null
                requested.clear()
            }
        }
    }

    /** 会话真的换了才返回新的，没换返回 null——没必要为每次同步都写一遍 Keystore。 */
    fun refreshed(): ProviderSession? =
        if (cookies == initial) null else ProviderSession(cookies.toMap(), extras)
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

internal fun okhttp3.Headers.serverError(code: Int): ProviderError.Server {
    if (code != 429 && code != 503) return ProviderError.Server(code)
    val value = values("Retry-After").singleOrNull() ?: return ProviderError.Server(code)
    // 优先使用同一响应的服务器时间，避免手机时钟偏差影响等待时长。
    val seconds = if (value.all { it in '0'..'9' }) {
        value.toLongOrNull()
    } else {
        getInstant("Retry-After")?.let { retryAt ->
            retryAt.epochSecond - (getInstant("Date") ?: java.time.Instant.now()).epochSecond
        }
    }
    return ProviderError.Server(code, retryAfterSeconds = seconds?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt())
}

/** 路径中的会话参数也可能出现在目录名后，逐段去除并保留原有转义。 */
internal fun HttpUrl.diagnosticPath(): String =
    encodedPathSegments.joinToString("/", prefix = "/") {
        it.substringBefore(';').substringBefore("%3B").substringBefore("%3b")
    }

internal fun HttpUrl.allowsStudentSchedule(): Boolean {
    val page = pathSegments.lastOrNull { it.isNotEmpty() }?.substringBefore(';')
    if (!page.equals("showTimetable.do", ignoreCase = true)) return true
    return (0 until querySize).all { index ->
        !queryParameterName(index).equals("timetableType", ignoreCase = true) ||
            queryParameterValue(index).equals("STUDENT", ignoreCase = true)
    }
}

/** 只在单条跳转链中记录请求。换发 Cookie 之后允许再次访问原页面。 */
internal class RedirectVisits {
    private val seen = mutableSetOf<Pair<HttpUrl, String>>()

    fun enter(url: HttpUrl, cookies: String): Boolean {
        val target = if (url.fragment == null) url else url.newBuilder().fragment(null).build()
        return seen.add(target to cookies)
    }
}
