package click.erikaalk.cadence.provider

/**
 * Provider 层的日志出口。**日志里禁止出现 Cookie / Token / 密码 / 完整认证 header**，
 * Debug 也不行（设计需求 §40）。所以这里只收已经脱敏的文本，
 * 并且再兜一层：把常见的敏感 key 值替换掉。
 */
object ProviderLog {

    fun interface Sink {
        fun log(tag: String, message: String, error: Throwable?)
    }

    @Volatile
    private var sink: Sink? = null

    fun install(sink: Sink) {
        this.sink = sink
    }

    fun d(tag: String, message: String) {
        sink?.log(tag, sanitize(message), null)
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        sink?.log(tag, sanitize(message), error)
    }

    /**
     * 最后一道防线：即使调用方不小心把 cookie 串拼进了消息，也不会落到日志里。
     */
    fun sanitize(message: String): String {
        var out = message
        for (r in REDACTIONS) out = r.first.replace(out, r.second)
        return out
    }

    private val REDACTIONS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\b(JSESSIONID|SESSION|TOKEN|TICKET|Authorization|Cookie|Set-Cookie)\s*[:=]\s*[^;,\s]+""")
            to "$1=<redacted>",
        // CAS ticket 出现在 URL 里
        Regex("""(?i)([?&]ticket=)[^&\s]+""") to "$1<redacted>",
        // 瑞数下发的那种随机名长 cookie
        Regex("""\b[A-Za-z0-9]{8,}=[A-Za-z0-9_\-]{40,}""") to "<redacted>",
    )
}
