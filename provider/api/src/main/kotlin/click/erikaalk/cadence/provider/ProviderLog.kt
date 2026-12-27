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

    /** Retrofit 回调不在请求协程中，发起请求时绑定本次诊断。 */
    fun requestLogger(tag: String): (String) -> Unit {
        val trace = active.get()
        return { message -> write(tag, message, warning = false, trace) }
    }

    private fun write(tag: String, message: String, warning: Boolean, trace: Trace?) {
        val clean = sanitize(message)
        trace?.record(if (warning) "$tag  警告 · $clean" else "$tag  $clean")
        sink?.log(tag, clean, warning)
    }

    private val active = ThreadLocal<Trace?>()

    suspend fun <T> capture(block: suspend () -> T): Pair<T, List<String>> {
        val trace = Trace()
        val result = withContext(active.asContextElement(trace)) { block() }
        return result to trace.lines()
    }

    private class Trace {
        private val recent = ArrayDeque<String>()

        @Synchronized
        fun record(message: String) {
            recent.addLast(message)
            while (recent.size > MAX_RECENT) recent.removeFirst()
        }

        @Synchronized
        fun lines(): List<String> = recent.toList()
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
        Regex("""(?i)\b(JSESSIONID|SESSION|(?:LOGIN[_-]?|GATEWAY[_-]?|ACCESS[_-]?|REFRESH[_-]?)?TOKEN|TICKET|Authorization|Cookie|Set-Cookie|password|pwd)["']?[ \t]*[:=][^\r\n]*""")
            to "$1=<redacted>",
        // 瑞数下发的那种随机名长 cookie
        Regex("""\b[A-Za-z0-9]{8,}=[A-Za-z0-9_\-]{40,}""") to "<redacted>",
    )
}
