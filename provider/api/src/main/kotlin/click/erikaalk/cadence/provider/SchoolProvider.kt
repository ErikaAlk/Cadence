package click.erikaalk.cadence.provider

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.RemoteSemester

/**
 * 一个学校的适配层。**学校返回的任何 HTML / JSON / 特殊字段都必须在这层内部消化掉**，
 * 对外只吐 [NormalizedSchedule]。UI / Widget / 提醒永远不会看到学校的原始结构。
 *
 * v1 只有兰州大学一个实现，但从第一天起就不许把兰大写死在别处。
 */
interface SchoolProvider {

    val account: AccountAdapter? get() = null
    val campusCard: CampusCardAdapter? get() = null

    val metadata: ProviderMetadata

    /** 认证：判断登录是否完成、从 cookie 里挑出后续同步真正需要的那几个。 */
    val auth: AuthAdapter

    /** 学校自己的作息。给不出就返回 null，由 Cadence 用默认作息兜底。 */
    fun defaultPeriodSchedule(): PeriodSchedule?

    /**
     * 校历上的放假与调休。教务课表按「第几周星期几」排，不跟着调休改，
     * 学校的校历要在这里补上。没有就是空表。
     */
    fun calendarAdjustments(): List<DayAdjustment> = emptyList()

    /** 可选学期列表。学校查不到就返回空列表，不算失败。 */
    suspend fun fetchSemesters(session: ProviderSession): ProviderResult<List<RemoteSemester>>

    /**
     * 拉课表。[remoteTermId] 为 null 表示当前学期。
     *
     * [onSessionRefreshed]：抓取途中服务端换了会话时回调一次，上层要把新会话存下来。
     * 不换就不调。青果的跳转链真的会中途换 `JSESSIONID`——不存回去的话，
     * 下一次同步还拿着已经作废的那个，表现是"刚同步完，过一会儿又说登录失效"。
     */
    suspend fun fetchSchedule(
        session: ProviderSession,
        remoteTermId: String? = null,
        onDiagnosticPage: ((String) -> Unit)? = null,
        onWeekProgress: ((completed: Int, total: Int) -> Unit)? = null,
        onPageProgress: ((page: Int) -> Unit)? = null,
        onSessionRefreshed: (ProviderSession) -> Unit = {},
    ): ProviderResult<NormalizedSchedule>
}

data class ProviderMetadata(
    val providerId: String,
    val displayName: String,
    /** WebView 登录入口。 */
    val loginUrl: String,
    /** 需要从 WebView 收集 cookie 的域。 */
    val cookieDomains: List<String>,
)

/**
 * 认证适配。原则见设计需求 §17：不要用户的密码，只保存后续同步必需的会话。
 */
interface AuthAdapter {

    /**
     * WebView 走到 [url] 时，登录是否已经完成。
     * 判据通常是"落回教务系统的已登录页面"，而不是 URL 里带没带 ticket。
     */
    fun isLoginComplete(url: String): Boolean

    /**
     * 从 WebView 收集到的全部 cookie 里挑出真正要留的那几个。
     * 挑不出必需项就返回 null——宁可让用户重登，也不要存一堆没用的凭据。
     */
    fun extractSession(cookies: Map<String, String>): ProviderSession?
}

/** 仅支持网页保活的学校实现。由学校适配器选出保活服务所需的唯一字段。 */
interface WebSessionKeepAlive {
    fun keepAliveCookie(session: ProviderSession): String?
}

/**
 * 后续同步所需的最小会话。**绝不包含账号密码。**
 */
data class ProviderSession(
    val cookies: Map<String, String>,
    val extras: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean get() = cookies.isEmpty() && extras.isEmpty()

    /** 打日志只能打这个，别把 cookie 值带出去。 */
    override fun toString(): String = "ProviderSession(cookies=[" + cookies.keys.joinToString() + "])"
}

sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T) : ProviderResult<T>
    data class Failure(val error: ProviderError) : ProviderResult<Nothing>
}

/**
 * 学校教务是不稳定的外部依赖，失败原因必须分清楚：
 * 见设计需求 §41——不要把所有情况都当成"同步失败"。
 */
sealed interface ProviderError {
    /** 网络不通、超时。可以稍后自动重试。 */
    data class Network(val detail: String, val timedOut: Boolean = false, val scheduleWeek: Int? = null) : ProviderError {
        constructor(error: java.io.IOException) : this(
            error.javaClass.simpleName,
            error is java.net.SocketTimeoutException ||
                error is java.io.InterruptedIOException && error.message == "timeout",
        )
    }

    /** 会话失效，需要用户重新登录。**不要自动重试。** */
    data object AuthExpired : ProviderError

    /** 页面结构变了，解析不出来。要开发者介入，本地课表必须原样保留。 */
    data class ParseFailed(val detail: String, val credits: CampusCredits? = null) : ProviderError

    /** 学校服务器自己出错。 */
    data class Server(val code: Int, val scheduleWeek: Int? = null, val retryAfterSeconds: Int? = null) : ProviderError

    data class Unknown(val detail: String) : ProviderError
}

/**
 * Provider 注册表。v1 就是代码级注册，不搞 APK 插件、动态加载那套。
 */
class ProviderRegistry(providers: List<SchoolProvider>) {
    private val byId = providers.associateBy { it.metadata.providerId }

    val all: List<SchoolProvider> = providers

    operator fun get(providerId: String): SchoolProvider? = byId[providerId]
}
