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
     * 找到课表页。顺序：主页菜单里的课表链接 → 已知候选路径。
     */
    private fun locateSchedulePage(session: ProviderSession): ProviderResult<LzuHttp.Page> {
        val home = http.get(LzuEndpoints.HOME, session)
        val fromMenu = when (home) {
            is ProviderResult.Failure -> {
                // 登录态没了就直接往上报，别继续试一堆路径把学校请求量刷上去
                if (home.error is ProviderError.AuthExpired) return home
                emptyList()
            }

            is ProviderResult.Success -> scheduleLinksIn(home.value.html)
        }

        var lastFailure: ProviderResult.Failure? = null
        for (url in fromMenu + LzuEndpoints.SCHEDULE_CANDIDATES) {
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

    /** 菜单里文字含「课表」的链接。 */
    private fun scheduleLinksIn(html: String): List<String> =
        Jsoup.parse(html, LzuEndpoints.BASE)
            .select("a[href]")
            .filter { it.text().contains("课表") }
            .map { it.absUrl("href") }
            .filter { it.startsWith(LzuEndpoints.BASE) }
            .distinct()

    private fun looksLikeSchedule(html: String): Boolean =
        LzuScheduleParser.parse(html) !is LzuScheduleParser.Outcome.NotASchedule

    companion object {
        const val PROVIDER_ID = "lzu"
        private const val TAG = "LzuProvider"
    }
}
