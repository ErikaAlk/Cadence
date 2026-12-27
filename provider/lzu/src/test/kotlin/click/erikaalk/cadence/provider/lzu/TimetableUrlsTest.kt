package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderSession
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimetableUrlsTest {
    private fun timetableUrlsIn(doc: org.jsoup.nodes.Document) =
        doc.select(ENTRY_SELECTOR).flatMap { it.timetableTargets() }.distinct()

    @Test
    fun `保留隐藏字段和页面加载脚本中的课表地址`() {
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """<body onload="open('$path?id=1')">
            <input type="hidden" value="$path?id=2">
            <button data-target="$path?id=3">个人课表</button></body>"""
        assertEquals((1..3).map { LzuEndpoints.BASE + path + "?id=$it" }, timetableUrlsIn(Jsoup.parse(html, base)))
    }

    @Test
    fun `页面加载时打开的个人课表不受正文教师课表菜单影响`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """<body onload="open('$path?id=1')">
            <a href="$path?id=2">教师课表</a>
            <a href="$path?id=3"><img alt="教室课表"></a></body>"""
        links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=1", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `网页注释和说明中的旧课表地址不能覆盖实际按钮入口`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <!-- <button onclick="window.open('$path?id=1')">旧入口</button> -->
            <p>示例地址 "$path?id=2"</p>
            <button onclick="window.open('$path?id=3&amp;term=2')">个人课表</button>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=3&term=2", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `菜单诊断只统计本页尚未访问的不同地址并优先安排个人课表`() = kotlinx.coroutines.runBlocking {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val personal = LzuEndpoints.BASE + "/academic/showTimetable.do?term=1"
        val menu = LzuEndpoints.BASE + "/academic/menu.do"
        val html = """<a href="#self">课表</a><a href="$menu">课表</a><a href="$personal">课表</a>
            <iframe src="$personal"></iframe><iframe src="$menu"></iframe>"""
        val (_, trace) = click.erikaalk.cadence.provider.ProviderLog.capture {
            links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        }
        assertEquals(personal, links.next())
        assertEquals(menu, links.next())
        assertTrue(trace.first().endsWith("跟进 2 个地址"))
        assertEquals(3, trace.size)
    }

    @Test
    fun `菜单诊断去除每段路径参数且保留原始请求地址`() = kotlinx.coroutines.runBlocking {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val url = LzuEndpoints.BASE + "/academic;user=private/menu.do%3Bsid=secret?id=student"
        val html = """<a href="$url">课表</a>"""
        val (_, trace) = click.erikaalk.cadence.provider.ProviderLog.capture {
            links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        }
        assertEquals(url, links.next())
        assertTrue(trace.last().endsWith("/academic/menu.do"))
    }

    @Test
    fun `备用入口失效时保留之前的具体错误并优先报告停止读取的原因`() {
        val parse = ProviderError.ParseFailed("教务页面循环跳转")
        val busy = ProviderError.Server(503, retryAfterSeconds = 60)
        for (missing in listOf(ProviderError.Server(404), ProviderError.Server(410))) {
            assertEquals(missing, scheduleFailure(null, missing))
            assertEquals(parse, scheduleFailure(parse, missing))
            assertEquals(parse, scheduleFailure(missing, parse))
            assertEquals(ProviderError.Server(500), scheduleFailure(ProviderError.Server(500), missing))
        }
        assertEquals(busy, scheduleFailure(parse, busy))
        assertEquals(ProviderError.AuthExpired, scheduleFailure(parse, ProviderError.AuthExpired))
    }

    @Test
    fun `网络中断或学校限制访问后停止查找其他课表入口`() {
        for (error in listOf(ProviderError.Network("SocketTimeoutException"), ProviderError.AuthExpired,
            ProviderError.Server(408), ProviderError.Server(429), ProviderError.Server(502),
            ProviderError.Server(503), ProviderError.Server(504))) {
            val links = LzuProvider().ScheduleLinks()
            assertEquals(LzuEndpoints.HOME, links.next())
            assertEquals(null, links.next(error))
        }
        val links = LzuProvider().ScheduleLinks()
        assertEquals(LzuEndpoints.HOME, links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next(ProviderError.Server(404)))
    }


    @Test
    fun `不同菜单跳向同一页面时只请求一次并保留学期和会话差异`() {
        val jar = SessionJar(ProviderSession(mapOf("SESSION" to "initial")))
        val target = LzuEndpoints.BASE + "/academic/menu.do"
        val accepted = listOf("?term=1", "?term=1#top", "?term=2").map {
            jar.recordRequest((target + it).toHttpUrl())
        }
        assertEquals(listOf(true, false, true), accepted)
        jar.absorb(listOf("SESSION=renewed; Path=/academic"))
        assertTrue(jar.recordRequest("$target?term=1".toHttpUrl()))
    }

    @Test
    fun `菜单跳转后已经请求过的失效入口只在会话改变时再次访问`() {
        for (renew in listOf(false, true)) {
            val jar = SessionJar(ProviderSession(mapOf("SESSION" to "initial")))
            val links = LzuProvider().ScheduleLinks(jar)
            val home = checkNotNull(links.next())
            val first = LzuEndpoints.BASE + "/academic/a.do"
            val target = LzuEndpoints.BASE + "/academic/b.do"
            val html = """<a href="$first">本学期课表</a><a href="$target">个人课表</a>"""
            links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
            assertEquals(first, links.next())
            jar.recordRequest("$target#course".toHttpUrl())
            val value = if (renew) "renewed" else "initial"
            jar.absorb(listOf("SESSION=$value; Path=/academic"))
            assertEquals(if (renew) target else LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next(ProviderError.Server(404)))
        }
    }

    @Test
    fun `重定向后菜单自身的链接不占用下一次访问`() {
        val links = LzuProvider().ScheduleLinks()
        assertEquals(LzuEndpoints.HOME, links.next())
        val html = """<a href="#self">课表</a><a href="next.do">本学期课表</a>"""
        links.follow(LzuHttp.Page("$base#top", html), org.jsoup.Jsoup.parse(html, "$base#top"))
        assertEquals("https://jwk.lzu.edu.cn/academic/manager/coursearrange/next.do", links.next())
    }

    @Test
    fun `网页进度从首页计数且不重复统计同一入口`() {
        val pages = mutableListOf<Int>()
        val links = LzuProvider().ScheduleLinks(onPageProgress = { pages += it })
        val home = checkNotNull(links.next())
        val html = """<a href="#top">课表</a><a href="/menu">课表</a><iframe src="/menu"></iframe>"""
        links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + "/menu", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
        assertEquals(listOf(1, 2, 3), pages)
    }

    @Test
    fun `首页框架先访问本学期入口且入口失效时仍能查找菜单`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        assertEquals(LzuEndpoints.HOME, home)
        val html = """<frameset><frame src="/top"><frame src="/menu"></frameset>"""
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(LzuEndpoints.BASE + "/top", links.next(ProviderError.Server(404)))
        assertEquals(LzuEndpoints.BASE + "/menu", links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `大量失效的直达地址仍给本学期页面和个人课表留出请求`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = (1..40).joinToString("") { """<a href="$path?id=$it">课表</a>""" }
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        repeat(21) { assertEquals(LzuEndpoints.BASE + path + "?id=" + (it + 1), links.next()) }
        val term = LzuEndpoints.SCHEDULE_CANDIDATES.single()
        assertEquals(term, links.next(ProviderError.Server(404)))
        val current = """<a href="$path?id=40">个人课表</a>"""
        links.follow(LzuHttp.Page(term, current), org.jsoup.Jsoup.parse(current, term))
        assertEquals(LzuEndpoints.BASE + path + "?id=40", links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `多层菜单仍为本学期入口留出请求且总页数不超过限制`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val html = (1..40).joinToString("") { """<a href="/menu/$it">课表</a>""" }
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        val requests = generateSequence { links.next() }.toList()
        assertEquals(23, requests.size)
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), requests[21])
    }

    @Test
    fun `菜单没有课表时从本学期课表入口继续读取个人课表`() {
        val links = LzuProvider().ScheduleLinks()
        assertEquals(LzuEndpoints.HOME, links.next())
        val term = LzuEndpoints.SCHEDULE_CANDIDATES.single()
        assertEquals(term, links.next())
        val html = """<button onclick="window.open('/academic/manager/coursearrange/showTimetable.do?id=1&amp;termid=2')">个人课表</button>"""
        links.follow(LzuHttp.Page(term, html), org.jsoup.Jsoup.parse(html, term))
        assertEquals(LzuEndpoints.BASE + LzuEndpoints.TIMETABLE_PATH + "?id=1&termid=2", links.next())
        assertEquals(null, links.next())
    }

    private val base = "https://jwk.lzu.edu.cn/academic/manager/coursearrange/courseArrange.do"

    /** 「个人课表」是个 JS 按钮，地址只出现在 onclick 里，选择器抓不到。 */
    @Test
    fun `从 JS 里捞得出课表地址`() {
        val html = """
            <input type="button" value="个人课表"
              onclick="window.open('showTimetable.do?id=1056334&yearid=46&termid=2&timetableType=STUDENT&sectionType=BASE')">
        """.trimIndent()
        val urls = timetableUrlsIn(Jsoup.parse(html, base))
        assertEquals(
            listOf(
                "https://jwk.lzu.edu.cn/academic/manager/coursearrange/showTimetable.do" +
                    "?id=1056334&yearid=46&termid=2&timetableType=STUDENT&sectionType=BASE",
            ),
            urls,
        )
    }

    @Test
    fun `读取反引号中的静态课表地址并跳过尚未填入参数的模板`() {
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <script>open(`$path?id=${'$'}{id}`); open(`$path?id=2&amp;termid=1`)</script>
            <button onclick="open(`$path?id=3`)">个人课表</button>
        """
        assertEquals(
            listOf(LzuEndpoints.BASE + path + "?id=2&termid=1", LzuEndpoints.BASE + path + "?id=3"),
            timetableUrlsIn(Jsoup.parse(html, base)),
        )
    }

    @Test
    fun `链接和内嵌页面的未填参数不占用教务请求次数`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?id=${'$'}{id}">本学期课表</a>
            <a href="/academic/${'$'}{menu}">个人课表</a>
            <iframe src="/academic/frame?term=${'$'}{term}"></iframe>
            <a href="$path?id=2">个人课表</a>
        """
        links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=2", links.next())
        val empty = LzuProvider().ScheduleLinks()
        assertEquals(home, empty.next())
        assertEquals(generateSequence { empty.next() }.toList(), generateSequence { links.next() }.toList())
    }

    @Test
    fun `HTML 实体的参数分隔符要还原`() {
        val html = """<a href="showTimetable.do?id=1&amp;yearid=46">课表</a>"""
        assertTrue(timetableUrlsIn(Jsoup.parse(html, base)).single().endsWith("showTimetable.do?id=1&yearid=46"))
    }

    @Test
    fun `菜单排版空格和换行不影响课表识别`() {
        for (content in listOf("课&nbsp;表", "课<br>表", """<img alt="个人课　表">""")) {
            val links = LzuProvider().ScheduleLinks()
            val home = checkNotNull(links.next())
            val html = """<a href="/other">课程表格</a><a href="/term">$content</a>"""
            links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
            assertEquals(LzuEndpoints.BASE + "/term", links.next())
        }
    }

    @Test
    fun `课表菜单可由图片说明或无障碍名称标明`() {
        for (element in listOf(
            """<a href="/academic/term.do"><img alt="本学期课表"></a>""",
            """<a href="/academic/term.do"><img title="本学期个人课表"></a>""",
            """<a href="/academic/term.do"><img aria-label="个人课程表"></a>""",
            """<a href="/academic/term.do" aria-label="个人课表"></a>""",
            """<a href="/academic/term.do" title="查看课表"></a>""",
            """<map><area href="/academic/term.do" alt="本学期课表"></map>""",
        )) {
            val links = LzuProvider().ScheduleLinks()
            val home = checkNotNull(links.next())
            val html = """<a href="https://example.org/" title="课表"></a>$element"""
            links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
            assertEquals("https://jwk.lzu.edu.cn/academic/term.do", links.next())
        }
    }

    @Test
    fun `个人课表图片链接按页面声明的目录解析且不请求属性名开头的地址`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val html = """<base href="/academic/manager/coursearrange/"><a href=showTimetable.do?id=2><img alt="查看"></a>"""
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + LzuEndpoints.TIMETABLE_PATH + "?id=2", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `带路径参数的个人课表按钮优先于其他菜单且保留学期`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH + ";jsessionid=abc"
        val html = """
            <a href="/academic/other.do">课表</a>
            <button onclick="open('$path?timetableType=ROOM')">教室课表</button>
            <button onclick="open('$path?timetableType=STUDENT&amp;termid=2')">个人课表</button>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?timetableType=STUDENT&termid=2", links.next())
        assertEquals(LzuEndpoints.BASE + "/academic/other.do", links.next())
    }

    @Test
    fun `个人课表表单中的独立菜单不改变表单类型`() {
        val path = LzuEndpoints.TIMETABLE_PATH
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val html = """
            <form action="$path?id=1">
                <a href="$path?id=2">教师课表</a>
                <a href="$path?id=3"><img alt="教室课表"></a>
                <button type="submit">本学期个人课表</button>
            </form>
            <form action="$path?id=4">班级课表<a href="$path?id=5">个人课表</a></form>
        """
        links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=1", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?id=5", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
    }

    @Test
    fun `表单指定教师或教室课表时不访问该表单地址`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <form action="$path?id=1"><input type="hidden" name="timetableType" value="TEACHER"></form>
            <form action="$path?id=2"><input type="submit" value="教室课表"></form>
            <form action="$path?id=3"><input type="image" alt="班级课表"></form>
            <form action="$path?id=4"><input type="hidden" name="timetableType" value="STUDENT"></form>
        """
        links.follow(LzuHttp.Page(home, html), Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=4", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `个人课表查找跳过明确指定其他类型的课表`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?timetableType=TEACHER">教师课表</a>
            <iframe src="$path?timetableType=ROOM"></iframe>
            <button onclick="open('$path?timetableType=STUDENT&amp;termid=2')">个人课表</button>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?timetableType=STUDENT&termid=2", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `明确标注本学期的框架优先于未标明学期的直达链接`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?termid=1">个人课表</a>
            <iframe title="本学期个人课表" src="/academic/current.do"></iframe>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + "/academic/current.do", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?termid=1", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `本学期框架里的个人课表菜单优先于剩余框架`() {
        val links = LzuProvider().ScheduleLinks()
        fun follow(url: String, html: String) =
            links.follow(LzuHttp.Page(url, html), org.jsoup.Jsoup.parse(html, url))
        val menu = LzuEndpoints.BASE + "/academic/current.do"
        val nav = LzuEndpoints.BASE + "/academic/nav.do"
        val personal = LzuEndpoints.BASE + "/academic/my.do"
        follow(checkNotNull(links.next()), """<a href="$menu">本学期课表</a>""")
        assertEquals(menu, links.next())
        follow(menu, """<iframe src="$nav"></iframe><iframe src="/academic/news.do"></iframe>""")
        assertEquals(nav, links.next())
        follow(nav, """<a href="$personal">个人课表</a>""")
        assertEquals(personal, links.next())
        assertEquals(LzuEndpoints.BASE + "/academic/news.do", links.next())
    }

    @Test
    fun `本学期菜单的子页面和框架继续优先查找个人课表`() {
        val path = LzuEndpoints.TIMETABLE_PATH
        val detail = LzuEndpoints.BASE + "/academic/detail.do?termid=2"
        for (entry in listOf("""<a href="$detail">个人课表</a>""", """<iframe src="$detail"></iframe>""")) {
            val links = LzuProvider().ScheduleLinks()
            fun follow(url: String, html: String) =
                links.follow(LzuHttp.Page(url, html), org.jsoup.Jsoup.parse(html, url))
            val menu = LzuEndpoints.BASE + "/academic/current.do"
            follow(checkNotNull(links.next()), """<a href="$path?termid=1">个人课表</a><a href="$menu">本学期课表</a>""")
            assertEquals(menu, links.next())
            follow(menu, entry)
            assertEquals(detail, links.next())
            follow(detail, """<a href="$path?termid=2">个人课表</a>""")
            assertEquals(LzuEndpoints.BASE + path + "?termid=2", links.next())
            assertEquals(LzuEndpoints.BASE + path + "?termid=1", links.next(ProviderError.Server(404)))
        }
    }

    @Test
    fun `本学期菜单及其中的个人课表优先于首页未注明学期的直达链接`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val menu = LzuEndpoints.BASE + "/academic/current.do"
        val html = """<a href="$path?termid=1">个人课表</a><a href="$menu">本学期课表</a>"""
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(menu, links.next())
        val button = """<button onclick="open('$path?termid=2')">个人课表</button>"""
        links.follow(LzuHttp.Page(menu, button), org.jsoup.Jsoup.parse(button, menu))
        assertEquals(LzuEndpoints.BASE + path + "?termid=2", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?termid=1", links.next())
    }

    @Test
    fun `学生课表按明确标注的学期选择入口`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?id=1">上学期学生课表</a>
            <a href="$path?id=2">我的上学期课表</a>
            <a href="$path?id=3">学生课表（历史学期）</a>
            <a href="$path?id=6">查看上个学期学生课表</a>
            <a href="$path?id=7">学生课表（下一个学期）</a>
            <a href="$path?id=8">以往学期课表</a>
            <a href="$path?id=9">查看上学年个人课表</a>
            <a href="$path?id=10">学生课表（下学年）</a>
            <a href="$path?id=11">上一学年第二学期学生课表</a>
            <a href="$path?id=12">教务系统｜上学期个人课表</a>
            <a href="$path?id=13">学生课表（历史） - 教务管理系统</a>
            <a href="$path?id=4">学生课表</a>
            <a href="$path?id=5">本学期学生个人课程表</a>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=5", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?id=4", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
    }

    @Test
    fun `本学期直达链接和按钮优先于未标明学期的个人课表`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?termid=1">个人课表</a>
            <a href="$path?termid=2">本学期个人课表</a>
            <button onclick="open('$path?termid=3')">个人课程表（当前学期）</button>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?termid=2", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?termid=3", links.next())
        assertEquals(LzuEndpoints.BASE + path + "?termid=1", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
    }

    @Test
    fun `当前学期入口优先于通用菜单并跳过明确的历史和下学期课表`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?termid=1">上学期个人课表</a>
            <a href="$path?termid=4">个人课表（上学期）</a>
            <button onclick="open('$path?termid=5')">个人课程表 (下一学期)</button>
            <a href="/academic/history.do">历年课表</a>
            <a href="/academic/other.do">查看课表</a>
            <input type="button" value="下学期课表" onclick="window.open('$path?termid=3')">
            <a href="/academic/current.do">本 学 期 课 程 表</a>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + "/academic/current.do", links.next())
        assertEquals(LzuEndpoints.BASE + "/academic/other.do", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `不带类型参数的教师和教室入口也不能排在个人课表前面`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val path = LzuEndpoints.TIMETABLE_PATH
        val html = """
            <a href="$path?id=1">教师个人课表</a>
            <a href="/academic/room.do"><img alt="教 室 课 表"></a>
            <input type="button" value="班级课表" onclick="window.open('$path?id=2')">
            <button data-target="$path?id=4">教室课表</button>
            <button onmouseup="window.open('$path?id=5')">班级课表</button>
            <form action="$path?id=6" aria-label="教师课表"></form>
            <a href="$path?id=7">本学期课表（教师）</a>
            <button data-target="$path?id=8">课程表 - 教室</button>
            <a href="$path?id=9">课表（班级）</a>
            <a href="$path?id=10">教师本学期个人课表</a>
            <a href="$path?id=11"><img title="班级课表"></a>
            <a href="$path?id=12"><img aria-label="教室课表"></a>
            <a href="$path?id=13">行政班课表</a>
            <a href="$path?id=14"><img alt="课表（教学班）"></a>
            <iframe title="教师课表" src="$path?id=1"></iframe>
            <a href="$path?id=3">个人课表</a>
        """.trimIndent()
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(LzuEndpoints.BASE + path + "?id=3", links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `页面目录指向校外时跳过相对链接并保留校内绝对地址`() {
        val links = LzuProvider().ScheduleLinks()
        val home = checkNotNull(links.next())
        val direct = LzuEndpoints.BASE + LzuEndpoints.TIMETABLE_PATH + "?id=3"
        val html = """<base href="https://example.org/"><a href="showTimetable.do?id=2">课表</a><area href="$direct">"""
        links.follow(LzuHttp.Page(home, html), org.jsoup.Jsoup.parse(html, home))
        assertEquals(direct, links.next())
        assertEquals(LzuEndpoints.SCHEDULE_CANDIDATES.single(), links.next())
        assertEquals(null, links.next())
    }

    @Test
    fun `课表链接中的数字实体不会截断学期参数`() {
        for (separator in listOf("&#38;", "&#x26;", "&amp;", "&AMP;")) {
            val html = """<a href="showTimetable.do?id=1${separator}termid=2">课表</a>"""
            assertEquals(listOf(LzuEndpoints.BASE + LzuEndpoints.TIMETABLE_PATH + "?id=1&termid=2"),
                timetableUrlsIn(Jsoup.parse(html, base)).sameSite())
        }
    }

    @Test
    fun `长脚本后仍可找到相对课表链接`() {
        val script = "x".repeat(32_768)
        val html = """<script>const data="$script";window.open("../showTimetable.do?id=2")</script>"""
        assertEquals(listOf("https://jwk.lzu.edu.cn/academic/manager/showTimetable.do?id=2"), timetableUrlsIn(Jsoup.parse(html, base)))
    }

    @Test
    fun `课表类型字段大小写不同或重复出现时只保留个人课表`() {
        val path = LzuEndpoints.BASE + LzuEndpoints.TIMETABLE_PATH
        val personal = "$path?TimetableType=student"
        val urls = listOf(
            "$path?TimetableType=ROOM",
            "$path?timetableType=STUDENT&TIMETABLETYPE=TEACHER",
            "$path/?timetableType=ROOM",
            path.replace("showTimetable.do", "ShowTimetable.do") + "?timetableType=TEACHER",
            personal,
        )
        assertEquals(listOf(personal), urls.sameSite())
    }

    @Test
    fun `同一页面不同锚点只请求一次且保留不同学期的参数`() {
        val links = listOf("$base?term=1#a", "$base?term=1#b", "$base?term=2", "$base?term=2#c", "https://example.org/")
        assertEquals(listOf("$base?term=1", "$base?term=2"), links.sameSite())
    }

    @Test
    fun `没有课表地址就返回空`() {
        assertEquals(emptyList(), timetableUrlsIn(Jsoup.parse("<html><body>没有</body></html>", base)))
    }
}
