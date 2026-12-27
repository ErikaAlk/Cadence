package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.AuthAdapter
import click.erikaalk.cadence.provider.ProviderSession
import click.erikaalk.cadence.provider.WebSessionKeepAlive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 兰大认证。实测事实（2026-08-28，见 CLAUDE.md）：
 *
 * - 教务的任何页面未登录一律 302 到 `sso.lzu.edu.cn/login?service=...`，是 CAS。
 * - **SSO 登录页挂着瑞数动态防护**（`$_ts` 脚本 + 随机名 cookie），
 *   纯 HTTP 客户端做不了登录 —— 所以必须 WebView。
 * - 但教务域 `jwk.lzu.edu.cn` 本身没有这层防护，
 *   拿到 `JSESSIONID` 之后交给 OkHttp 就能拉数据，不需要后台隐形 WebView。
 *
 * 因此这里只保留一件东西：教务域的 JSESSIONID。**不保存账号密码。**
 */
class LzuAuthAdapter : AuthAdapter, WebSessionKeepAlive {

    override fun keepAliveCookie(session: ProviderSession): String? {
        if (session.extras.isNotEmpty()) return null
        return session.cookies[SESSION_COOKIE]?.takeIf { it.isNotBlank() }
    }

    /**
     * 登录完成的判据是"落回教务系统自己的页面"，而不是 URL 里有没有 ticket——
     * CAS 会带着 ticket 跳一次，那时会话还没在教务域建立起来。
     */
    override fun isLoginComplete(url: String): Boolean {
        val page = url.toHttpUrlOrNull() ?: return false
        if (!page.isAcademicOrigin()) return false
        val path = page.encodedPath.lowercase()
        return path.startsWith("/academic/") && !path.contains("/login/") && !path.contains("security/login")
    }

    override fun extractSession(cookies: Map<String, String>): ProviderSession? {
        val jsessionId = cookies.entries
            .firstOrNull { it.key.equals(SESSION_COOKIE, ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
            ?: return null
        // 只留必需的那一个。多存的每一条都是多余的风险。
        return ProviderSession(cookies = mapOf(SESSION_COOKIE to jsessionId))
    }

    companion object {
        const val SESSION_COOKIE = "JSESSIONID"
    }
}

internal fun HttpUrl.isAcademicOrigin(): Boolean =
    isHttps && host == LzuEndpoints.ACADEMIC_HOST && port == 443 && username.isEmpty() && password.isEmpty()

object LzuEndpoints {
    const val ACADEMIC_HOST = "jwk.lzu.edu.cn"
    const val BASE = "https://jwk.lzu.edu.cn"
    const val SSO_HOST = "sso.lzu.edu.cn"

    /** WebView 登录入口：直接打教务，未登录会自己跳到统一身份认证。 */
    const val LOGIN_URL = "$BASE/academic/login/lzu/loginIds6Valid.jsp"

    /**
     * 登录后的落地页，也是拿菜单的地方。**是个 frameset**，菜单在子 frame 里。
     *
     * 别改回 `index.jsdo` 之类猜来的路径：那个不存在，会 302 进登录入口
     * `login/lzu/loginIds6Valid.jsp`，而那个入口会重新走一遍 SSO
     * （`j_sso_security_check`），把手上有效的会话冲掉，最后兜回 sso.lzu.edu.cn。
     * 表现就是"明明已登录，同步却说登录已失效"。
     */
    const val HOME = "$BASE/academic/index_frame.jsp"

    /**
     * 首页没有直接的个人课表链接或课表菜单时，优先访问已验证的学生入口。
     * 未登录时教务系统会把任意路径重定向到登录页，只能使用登录后确认过的地址。
     */
    val SCHEDULE_CANDIDATES = listOf(
        // 「本学期课表」那一页，实测 200。个人课表要再从它里面找 showTimetable.do。
        "$BASE/academic/student/currcourse/currcourse.jsdo",
    )

    /**
     * 个人课表页长这样（实测 2026-08-29，从浏览器地址栏抄的）：
     * `manager/coursearrange/showTimetable.do?id=1056334&yearid=46&termid=2
     *  &timetableType=STUDENT&sectionType=BASE`
     *
     * `id` 是学生内部编号，`yearid` / `termid` 是学年学期编号，**都是动态的**，
     * 拼不出来，只能顺着「本学期课表 → 个人课表」把链接找出来。
     */
    const val TIMETABLE_PATH = "/academic/manager/coursearrange/showTimetable.do"
}
