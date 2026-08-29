package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.RemoteSemester
import click.erikaalk.cadence.provider.AuthAdapter
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderMetadata
import click.erikaalk.cadence.provider.ProviderResult
import click.erikaalk.cadence.provider.ProviderSession
import click.erikaalk.cadence.provider.SchoolProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

/**
 * 兰州大学。v1 唯一的学校实现。
 *
 * 拉课表的路径是**先抓菜单、按链接文字找课表入口**，找不到再退回已知候选路径。
 * 不硬编码一个猜来的 URL 当唯一依据——未登录状态下任何路径都会 302 到登录页，
 * 从外部根本枚举不出真实端点（实测，见 CLAUDE.md）。
 */
class LzuProvider(
    private val http: LzuHttp = LzuHttp(),
) : SchoolProvider {

    override val metadata = ProviderMetadata(
        providerId = PROVIDER_ID,
        displayName = "兰州大学",
        loginUrl = LzuEndpoints.LOGIN_URL,
        cookieDomains = listOf(LzuEndpoints.ACADEMIC_HOST),
    )

    override val auth: AuthAdapter = LzuAuthAdapter()

    override fun defaultPeriodSchedule(): PeriodSchedule = LzuPeriods.schedule

    /**
     * 学期列表。兰大这套页面上没有稳定可解析的学期起止日期，
     * 拿不到就返回空表——**这不是失败**，由用户在设置里确认开学日期与总周数。
     * 硬猜一个开学日会让整张课表的周次全错，比让用户点一次糟得多。
     */
    override suspend fun fetchSemesters(session: ProviderSession): ProviderResult<List<RemoteSemester>> =
        ProviderResult.Success(emptyList())

    override suspend fun fetchSchedule(
        session: ProviderSession,
        remoteTermId: String?,
    ): ProviderResult<NormalizedSchedule> = withContext(Dispatchers.IO) {
        when (val page = locateSchedulePage(session)) {
            is ProviderResult.Failure -> page
            is ProviderResult.Success -> {
                when (val outcome = LzuScheduleParser.parse(page.value.html)) {
                    is LzuScheduleParser.Outcome.Parsed -> {
                        ProviderLog.d(TAG, "解析到 " + outcome.courses.size + " 门课")
                        ProviderResult.Success(
                            NormalizedSchedule(
                                sourceId = PROVIDER_ID,
                                semester = null,
                                courses = outcome.courses,
                                periodSchedule = LzuPeriods.schedule,
                            ),
                        )
                    }

                    // 页面正常但这学期没课，是合法结果，不能当失败——
                    // 否则会把"放假了"报成"同步失败"。
                    LzuScheduleParser.Outcome.NoCourses -> ProviderResult.Success(
                        NormalizedSchedule(PROVIDER_ID, null, emptyList(), LzuPeriods.schedule),
                    )

                    is LzuScheduleParser.Outcome.NotASchedule -> {
                        ProviderLog.w(TAG, "页面结构不认识：" + outcome.reason)
                        ProviderResult.Failure(ProviderError.ParseFailed(outcome.reason))
                    }
                }
            }
        }
    }

    /**
     * 找到课表页。
     *
     * 首页是 frameset，菜单在子 frame 里，课表还要再点一层
     * （「本学期课表」→「个人课表」），所以这里一层层跟过去：
     * 每页收集 frame、含「课表」的链接、以及源码里直接出现的 `showTimetable.do`
     * （那个按钮的地址是 JS 拼的，`<a href>` 抓不到）。
     *
     * 请求量有上限（[MAX_DEPTH] / [MAX_PAGES]）——找不到就算了，别把学校刷一遍。
     */
    private fun locateSchedulePage(session: ProviderSession): ProviderResult<LzuHttp.Page> {
        val visited = mutableSetOf<String>()
        var frontier = listOf(LzuEndpoints.HOME)
        var lastFailure: ProviderResult.Failure? = null

        repeat(MAX_DEPTH) {
            val next = mutableListOf<String>()
            for (url in frontier) {
                if (visited.size >= MAX_PAGES) break
                if (!visited.add(url)) continue
                when (val page = http.get(url, session)) {
                    // 登录态没了就直接往上报，别继续试一堆路径把学校请求量刷上去
                    is ProviderResult.Failure -> {
                        if (page.error is ProviderError.AuthExpired) return page
                        lastFailure = page
                    }

                    is ProviderResult.Success -> {
                        if (looksLikeSchedule(page.value.html)) return page
                        next += followables(page.value)
                    }
                }
            }
            frontier = next.filterNot { it in visited }
        }

        for (url in LzuEndpoints.SCHEDULE_CANDIDATES) {
            if (!visited.add(url)) continue
            when (val page = http.get(url, session)) {
                is ProviderResult.Success ->
                    if (looksLikeSchedule(page.value.html)) return page

                is ProviderResult.Failure -> {
                    if (page.error is ProviderError.AuthExpired) return page
                    lastFailure = page
                }
            }
        }
        return lastFailure
            ?: ProviderResult.Failure(ProviderError.ParseFailed("没有找到课表页面入口"))
    }

    /** 这一页上值得继续跟的地址，课表页排最前面。 */
    private fun followables(page: LzuHttp.Page): List<String> {
        val doc = Jsoup.parse(page.html, page.url)
        val frames = doc.select("frame[src], iframe[src]").map { it.absUrl("src") }
        val links = doc.select("a[href]")
            .filter { it.text().contains("课表") }
            .map { it.absUrl("href") }

        val all = (timetableUrlsIn(page.html, page.url) + links + frames)
            .filter { it.startsWith(LzuEndpoints.BASE) }
            .distinct()
        if (all.isNotEmpty()) {
            ProviderLog.d(TAG, "从 " + pathOf(page.url) + " 跟进 " + all.size + " 个地址")
            all.take(LOG_LINKS).forEach { ProviderLog.d(TAG, "  → " + pathOf(it)) }
        }
        return all
    }

    /** 日志只留 path：query 里有学号之类的东西。 */
    private fun pathOf(url: String): String = url.toHttpUrlOrNull()?.encodedPath ?: "?"

    private fun looksLikeSchedule(html: String): Boolean =
        LzuScheduleParser.parse(html) !is LzuScheduleParser.Outcome.NotASchedule

    companion object {
        const val PROVIDER_ID = "lzu"
        private const val TAG = "LzuProvider"

        /** 首页 → 菜单 frame → 本学期课表 → 个人课表，四层够到。 */
        private const val MAX_DEPTH = 4
        private const val MAX_PAGES = 14
        private const val LOG_LINKS = 6

    }
}

/**
 * 源码里直接出现的课表地址。「个人课表」那个按钮是 JS 拼地址再打开的，
 * `<a href>` 选不出来，只能从源码里捞。
 */
internal fun timetableUrlsIn(html: String, baseUrl: String): List<String> {
    val base = baseUrl.toHttpUrlOrNull() ?: return emptyList()
    return TIMETABLE_RE.findAll(html)
        .map { it.value.replace("&amp;", "&") }
        .mapNotNull { base.resolve(it)?.toString() }
        .distinct()
        .toList()
}

private val TIMETABLE_RE = Regex("""[^"'\s<>()]*showTimetable\.do\?[^"'\s<>()]+""")
