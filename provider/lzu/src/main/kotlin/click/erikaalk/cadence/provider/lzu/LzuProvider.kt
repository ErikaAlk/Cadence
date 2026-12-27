package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.DayAdjustment
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.PeriodSchedule
import click.erikaalk.cadence.model.RemoteSemester
import click.erikaalk.cadence.provider.AuthAdapter
import click.erikaalk.cadence.provider.AccountAdapter
import click.erikaalk.cadence.provider.CampusCardAdapter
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
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.FormElement
import org.jsoup.parser.Parser

/**
 * 兰州大学。v1 唯一的学校实现。
 *
 * 拉课表的路径是**先抓菜单、按链接文字找课表入口**，找不到再退回已知候选路径。
 * 不硬编码一个猜来的 URL 当唯一依据——未登录状态下任何路径都会 302 到登录页，
 * 从外部根本枚举不出真实端点（实测，见 CLAUDE.md）。
 */
class LzuProvider(
    http: LzuHttp? = null,
) : SchoolProvider {

    private val web by lazy { http ?: LzuHttp() }
    private val mobile by lazy { LzuMobile() }
    override val account: AccountAdapter get() = mobile
    override val campusCard: CampusCardAdapter by lazy { LzuCampusCard(mobile) }

    override val metadata = ProviderMetadata(
        providerId = PROVIDER_ID,
        displayName = "兰州大学",
        loginUrl = LzuEndpoints.LOGIN_URL,
        cookieDomains = listOf(LzuEndpoints.ACADEMIC_HOST),
    )

    override val auth: AuthAdapter = LzuAuthAdapter()

    override fun defaultPeriodSchedule(): PeriodSchedule = LzuPeriods.schedule

    override fun calendarAdjustments(): List<DayAdjustment> = LzuCalendar.adjustments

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
        onDiagnosticPage: ((String) -> Unit)?,
        onWeekProgress: ((Int, Int) -> Unit)?,
        onPageProgress: ((Int) -> Unit)?,
        onSessionRefreshed: (ProviderSession) -> Unit,
    ): ProviderResult<NormalizedSchedule> = withContext(Dispatchers.IO) {
        if (LzuMobile.hasSession(session)) return@withContext mobile.schedule(session, onWeekProgress)
        val jar = SessionJar(session)
        val page = locateSchedulePage(jar, onPageProgress)
        // 解析成不成功都要把换发的会话存回去——会话是会话，解析是解析
        jar.refreshed()?.let(onSessionRefreshed)
        when (page) {
            is ProviderResult.Failure -> page
            is ProviderResult.Success -> {
                onDiagnosticPage?.invoke(page.value.page.html)
                when (val outcome = page.value.outcome) {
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
     * 首页是 frameset。先检查直接链接和本学期入口，再逐个读取子框架里的菜单。
     *
     * 「本学期课表」可能出现在第 4 层菜单，优先访问它和它提供的个人课表。
     *
     * 总请求数有上限（[MAX_PAGES]）：找不到就算了，别把学校刷一遍。
     */
    private suspend fun locateSchedulePage(jar: SessionJar, onPageProgress: ((Int) -> Unit)?): ProviderResult<SchedulePage> {
        val links = ScheduleLinks(jar, onPageProgress)
        var failure: ProviderError? = null

        while (true) {
            val url = links.next(failure) ?: break

            when (val page = web.get(url, jar) ?: continue) {
                is ProviderResult.Failure -> failure = scheduleFailure(failure, page.error)

                is ProviderResult.Success -> {
                    val doc = Jsoup.parse(page.value.html, page.value.url)
                    val outcome = LzuScheduleParser.parse(doc)
                    if (outcome is LzuScheduleParser.Outcome.NotASchedule && outcome.loginRequired) {
                        return ProviderResult.Failure(ProviderError.AuthExpired)
                    }
                    if (outcome !is LzuScheduleParser.Outcome.NotASchedule || outcome.tableFound) {
                        return ProviderResult.Success(SchedulePage(page.value, outcome))
                    }
                    links.follow(page.value, doc)
                }
            }
        }

        return ProviderResult.Failure(failure ?: ProviderError.ParseFailed("没有找到课表页面入口"))
    }

    internal inner class ScheduleLinks(
        private val jar: SessionJar? = null,
        private val onPageProgress: ((Int) -> Unit)? = null,
    ) {
        private val visited = mutableSetOf<String>()
        private var requested = 0
        private val current = ArrayDeque<String>()
        private val currentMenu = ArrayDeque<String>()
        private val currentStructure = ArrayDeque<String>()
        private var readingCurrent = false
        private val timetable = ArrayDeque<String>()
        private val menu = ArrayDeque<String>()
        private val structure = ArrayDeque<String>()
        private val terms = ArrayDeque(LzuEndpoints.SCHEDULE_CANDIDATES)

        fun next(error: ProviderError? = null): String? {
            // 所有入口共用一个教务站点。连接失败、被限流或暂停服务时不再逐页等待。
            if (error is ProviderError.AuthExpired || error is ProviderError.Network) return null
            if (error is ProviderError.Server && (error.code == 408 || error.code == 429 || error.code in 502..504)) return null
            while (requested < MAX_PAGES) {
                // 前面的直达链接或菜单连续失效时，仍给本学期入口及其个人课表留出请求次数。
                val reserve = MAX_PAGES - requested <= terms.size + 1
                val priority = if (reserve && terms.isNotEmpty()) terms.removeFirst()
                    else current.removeFirstOrNull() ?: currentMenu.removeFirstOrNull() ?: currentStructure.removeFirstOrNull()
                val url = if (requested == 0) LzuEndpoints.HOME else priority
                    ?: timetable.removeFirstOrNull()
                    ?: menu.removeFirstOrNull()
                    ?: terms.removeFirstOrNull()
                    ?: structure.removeFirstOrNull()
                    ?: return null
                // 菜单也可能列出刚刚经跳转访问的中间页或失败页。
                if (jar?.alreadyRequested(url) != true && visited.add(url)) {
                    requested++
                    onPageProgress?.invoke(requested)
                    readingCurrent = priority != null || url in LzuEndpoints.SCHEDULE_CANDIDATES
                    return url
                }
            }
            return null
        }

        fun follow(page: LzuHttp.Page, doc: Document) {
            // 跳转后的真实页面已经读过，页面中的自身链接无需再次请求。
            page.url.academicRequestUrl()?.let { visited.add(it) }
            val found = followables(page, doc, visited)
            if (readingCurrent) {
                // 本学期入口可能先打开子菜单或框架，继续沿用该学期的优先级。
                current.addAll(0, found.current + found.timetable)
                currentMenu += found.menu
                currentStructure += found.structure
                return
            }
            current += found.current
            timetable += found.timetable
            menu += found.menu
            structure += found.structure
        }
    }

    private data class Followables(
        val current: List<String>,
        val timetable: List<String>,
        val menu: List<String>,
        val structure: List<String>,
    )

    /** 按学期和入口类型排列同站点地址。 */
    private fun followables(page: LzuHttp.Page, doc: Document, visited: Set<String>): Followables {
        // 同一地址可能同时出现在个人课表按钮、菜单和框架中，保留优先级最高的入口。
        val seen = visited.toMutableSet()
        val currentTargets = linkedSetOf<String>()
        val personal = mutableListOf<String>()
        val currentTerm = mutableListOf<String>()
        val menu = mutableListOf<String>()
        val frames = mutableListOf<String>()
        val embedded = linkedSetOf<String>()
        for (link in doc.select(ENTRY_SELECTOR)) {
            val targets = link.timetableTargets()
            val frame = link.normalName() == "frame" || link.normalName() == "iframe"
            val anchor = link.normalName() == "a" || link.normalName() == "area"
            if (!frame && !anchor && targets.isEmpty()) continue
            // 页面加载脚本只使用所在元素的属性，整页正文和菜单图片属于各自的入口。
            val attributes = link.entryLabels()
            val labels = if (link.normalName() == "body" || link.normalName() == "html") attributes
                else attributes + link.contentLabels()
            val controls = (link as? FormElement)?.elements()
            val otherType = controls?.any {
                it.attr("type").equals("hidden", ignoreCase = true) &&
                    it.attr("name").equals("timetableType", ignoreCase = true) &&
                    !it.attr("value").trim().equals("STUDENT", ignoreCase = true)
            } == true
            val allLabels = if (controls == null) labels else labels + controls.asSequence()
                .filter { it.attr("type").equals("submit", true) || it.attr("type").equals("image", true) }
                .flatMap { it.entryLabels() }
            val names = allLabels
                .filter { it.isNotBlank() }.map { it.filterNot(Char::isWhitespace) }.toList()
            val attribute = if (frame) "src" else "href"
            if (otherType || names.any(ScheduleLabels::isOtherSchedule)) {
                // 页面源码也会列出这些地址，先排除明确属于其他类型的入口。
                link.absUrl(attribute).academicRequestUrl()?.let(seen::add)
                for (url in targets) url.academicRequestUrl()?.let(seen::add)
                continue
            }
            val current = names.any(ScheduleLabels::isCurrentSchedule)
            if (current) currentTargets += targets else embedded += targets
            if ("\${" in link.attr(attribute)) continue
            if (frame) {
                if (current) currentTerm += link.absUrl("src") else frames += link.absUrl("src")
            } else if (anchor && link.hasAttr("href")) {
                if (TIMETABLE_TARGET.containsMatchIn(link.attr("href"))) {
                    if (current) currentTargets += link.absUrl("href") else personal += link.absUrl("href")
                } else if (current) currentTerm += link.absUrl("href")
                else if (names.any(ScheduleLabels::isSchedule)) menu += link.absUrl("href")
            }
        }
        val found = Followables(
            current = (currentTargets.toList() + currentTerm).sameSite(seen),
            timetable = (personal + embedded).sameSite(seen),
            menu = menu.sameSite(seen),
            structure = frames.sameSite(seen),
        )
        val total = found.current.size + found.timetable.size + found.menu.size + found.structure.size
        if (total > 0 && ProviderLog.isEnabled) {
            ProviderLog.d(TAG, "从 " + pathOf(page.url) + " 跟进 " + total + " 个地址")
            sequenceOf(found.current, found.timetable, found.menu, found.structure).flatten()
                .take(LOG_LINKS)
                .forEach { ProviderLog.d(TAG, "  → " + pathOf(it)) }
        }
        return found
    }

    private fun Element.entryLabels() = sequenceOf(attr("title"), attr("aria-label"), attr("alt"), attr("value"))

    private fun Element.contentLabels(): Sequence<String> {
        // 内嵌链接在自己的入口中判断，保留原页面供后续诊断和菜单查找。
        val content = if (this is FormElement && selectFirst("a[href]") != null) {
            clone().apply { select("a[href]").remove() }
        } else this
        return sequenceOf(content.text()) + content.getElementsByTag("img").asSequence().flatMap { image ->
            sequenceOf(image.attr("alt"), image.attr("title"), image.attr("aria-label"))
        }
    }

    private fun pathOf(url: String): String = url.toHttpUrlOrNull()?.diagnosticPath() ?: "?"

    private data class SchedulePage(val page: LzuHttp.Page, val outcome: LzuScheduleParser.Outcome)

    companion object {
        const val PROVIDER_ID = "lzu"
        private const val TAG = "LzuProvider"

        private const val MAX_PAGES = 24
        private const val LOG_LINKS = 6
    }

    /** 网页入口与表格标题共用，读取本地课表或移动端课表时无需编译网页匹配规则。 */
    internal object ScheduleLabels {
        private const val OTHER_TYPE = "(?:教师|教室|班级|教学班|行政班)"
        private const val CURRENT_TERM = "(?:本学期|当前学期)"
        private const val TITLE_SEPARATOR = "[|｜:：>›»—-]+"
        private fun suffix(label: String) = """课(?:程)?表[（(【:：-]?$label[）)】]?(?=$|$TITLE_SEPARATOR)"""
        private val otherSchedule = Regex("""$OTHER_TYPE$CURRENT_TERM?(?:个人)?课(?:程)?表|${suffix(OTHER_TYPE)}""")
        private const val OTHER_YEAR = "(?:[上下]一?个?|历史|以往)学年(?:第?[一二12上下]学期)?"
        private const val OTHER_TERM = "(?:$OTHER_YEAR|[上下]一?个?学期|历年|往年|(?:历史|以往)(?:学期)?|往期)"
        private const val STUDENT = "(?:学生(?:个人)?|个人|我的)"
        // 系统名可能置于标题前。保留“2026-2027学年上学期”这类明确学年的学期名称。
        private val otherTerm = Regex("""(?:^|(?:系统|平台|教务处)$TITLE_SEPARATOR)(?:查看|查询)?$STUDENT?$OTHER_TERM$STUDENT?课(?:程)?表|${suffix(OTHER_TERM)}""")
        private val currentSchedule = Regex("""$CURRENT_TERM$STUDENT?课(?:程)?表(?!格)|${suffix(CURRENT_TERM)}""")
        private val scheduleLabel = Regex("""课(?:程)?表(?!格)""")

        fun isOtherSchedule(compactLabel: String): Boolean =
            otherSchedule.containsMatchIn(compactLabel) || otherTerm.containsMatchIn(compactLabel)

        fun isCurrentSchedule(compactLabel: String) = currentSchedule.containsMatchIn(compactLabel)
        fun isSchedule(compactLabel: String) = scheduleLabel.containsMatchIn(compactLabel)
    }
}

/** 只查找页面脚本和链接属性，忽略网页注释及正文中的示例地址。 */
internal const val ENTRY_SELECTOR = "script, [href], [src], [^on], [action], [^data-], [value]"

internal fun Element.timetableTargets(): List<String> = buildList {
    if (normalName() == "script") addAll(timetableTargets(data(), baseUri(), unescape = true))
    for (attribute in attributes()) {
        val key = attribute.key
        if (key in TARGET_ATTRIBUTES || key.startsWith("on") || key.startsWith("data-")) {
            addAll(timetableTargets(attribute.value, baseUri()))
        }
    }
}

private val TARGET_ATTRIBUTES = setOf("href", "src", "action", "value")

private fun timetableTargets(text: String, baseUrl: String, unescape: Boolean = false): List<String> {
    if ("showTimetable.do" !in text) return emptyList()
    val base = baseUrl.toHttpUrlOrNull() ?: return emptyList()
    return TIMETABLE_RE.findAll(text)
        .map { if (unescape) Parser.unescapeEntities(it.groupValues[1], true) else it.groupValues[1] }
        .filterNot { "\${" in it }
        .mapNotNull { base.resolve(it)?.toString() }
        .distinct()
        .toList()
}

internal fun scheduleFailure(previous: ProviderError?, current: ProviderError): ProviderError {
    if (previous != null && current is ProviderError.Server && (current.code == 404 || current.code == 410)) {
        return previous
    }
    return current
}

internal fun List<String>.sameSite(seen: MutableSet<String> = hashSetOf()): List<String> =
    mapNotNull { raw ->
        // 菜单与脚本常给出完全相同的绝对地址。带锚点等写法仍需规范化后再去重。
        if (raw in seen) null else raw.academicRequestUrl()?.takeIf(seen::add)
    }

private fun String.academicRequestUrl(): String? {
    val url = toHttpUrlOrNull()?.takeIf { it.isAcademicOrigin() && it.allowsStudentSchedule() } ?: return null
    return if (url.fragment == null) url.toString() else url.newBuilder().fragment(null).build().toString()
}

// 只从页面开头或分隔符后尝试匹配，避免在长脚本中逐字符重复扫描其余内容。
private val TIMETABLE_TARGET = Regex("""showTimetable\.do(?:;[^"'`\s<>()/?#]*)?\?""")
private val TIMETABLE_RE = Regex("""(?:^|["'`\s<>()])([^"'`\s<>()=?#]*$TIMETABLE_TARGET[^"'`\s<>()]+)""")
