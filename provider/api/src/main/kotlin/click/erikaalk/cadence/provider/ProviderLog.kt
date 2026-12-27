package click.erikaalk.cadence.provider

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext

/**
 * Provider 层的日志出口。**日志里禁止出现 Cookie / Token / 密码 / 完整认证 header**，
 * Debug 也不行（设计需求 §40）。所以这里只收已经脱敏的文本，
 * 并且再兜一层：把常见的敏感 key 值替换掉。
 */
object ProviderLog {

    fun interface Sink {
        fun log(tag: String, message: String, warning: Boolean)
    }

    @Volatile
    private var sink: Sink? = null

    fun install(sink: Sink) {
        this.sink = sink
    }

    fun d(tag: String, message: String) = write(tag, message, warning = false, active.get())

    fun w(tag: String, message: String) = write(tag, message, warning = true, active.get())

    val isEnabled: Boolean
        get() = active.get() != null || sink != null

    /** 正式版未打开诊断时，调用方可以跳过计时和构造请求说明。 */
    fun timedRequestLogger(tag: String): ((String) -> Unit)? {
        if (!isEnabled) return null
        val started = System.nanoTime()
        return requestLogger(tag) { (System.nanoTime() - started) / 1_000_000 }
    }

    /** Retrofit 回调不在请求协程中，发起请求时绑定本次诊断。 */
    fun requestLogger(tag: String, elapsedMillis: (() -> Long)? = null): (String) -> Unit {
        val trace = active.get()
        if (trace == null && sink == null) return {}
        return { message ->
            write(tag, message, warning = false, trace, elapsedMillis?.invoke())
        }
    }

    private fun write(tag: String, message: String, warning: Boolean, trace: Trace?, elapsed: Long? = null) {
        if (trace == null && sink == null) return
        val sanitized = sanitize(message)
        val clean = if (elapsed == null) sanitized else "$sanitized $elapsed 毫秒"
        trace?.record(if (warning) "$tag  警告 · $clean" else "$tag  $clean", elapsed)
        sink?.log(tag, clean, warning)
    }

    private val active = ThreadLocal<Trace?>()

    data class Report<T>(
        val result: T,
        val lines: List<String>,
        val slowest: String?,
        val omitted: Int,
        val timedRequests: Int,
    )

    suspend fun <T> capture(block: suspend () -> T): Pair<T, List<String>> =
        captureReport(block).let { it.result to it.lines }

    suspend fun <T> captureReport(block: suspend () -> T): Report<T> {
        val trace = Trace()
        val result = withContext(active.asContextElement(trace)) { block() }
        return trace.report(result)
    }

    private class Trace {
        private val recent = ArrayDeque<String>()
        private var omitted = 0
        private var longest = -1L
        private var timedRequests = 0
        private var slowest: String? = null

        @Synchronized
        fun record(message: String, elapsed: Long?) {
            if (elapsed != null) timedRequests++
            if (elapsed != null && elapsed > longest) {
                longest = elapsed
                slowest = message
            }
            recent.addLast(message)
            if (recent.size > MAX_RECENT) {
                recent.removeFirst()
                omitted++
            }
        }

        @Synchronized
        fun <T> report(result: T) = Report(result, recent.toList(), slowest, omitted, timedRequests)
    }

    private const val MAX_RECENT = 60

    /**
     * 最后一道防线：即使调用方不小心把 cookie 串拼进了消息，也不会落到日志里。
     */
    fun sanitize(message: String): String {
        var out = message
        for (r in REDACTIONS) out = r.first.replace(out, r.second)
        return out
    }

    private val REDACTIONS: List<Pair<Regex, String>> = listOf(
        // 认证头可能含空格和多个 Cookie，敏感字段之后隐藏到行尾。
        Regex("""(?i)(?<![A-Z0-9_])(JSESSIONID|SESSION(?:[_-]?ID)?|(?:MOBILE[_-]?)?(?:(?:LOGIN|GATEWAY|ACCESS|REFRESH)[_-]?)?TOKEN|(?:SERVICE[_-]?)?TICKET|ST|SIGN(?:ATURE)?|Authorization|Cookie|Set-Cookie|password|pwd|密码|令牌|签名|票据)["']?[\p{Zs}\t]*[:：=＝][^\r\n]*""")
            to "$1=<redacted>",
        // 瑞数下发的那种随机名长 cookie
        Regex("""\b[A-Za-z0-9]{8,}=[A-Za-z0-9_\-]{40,}""") to "<redacted>",
    )
}
