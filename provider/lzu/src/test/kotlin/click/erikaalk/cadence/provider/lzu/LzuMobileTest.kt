package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.WeekSet
import click.erikaalk.cadence.provider.ProviderError
import click.erikaalk.cadence.provider.ProviderLog
import click.erikaalk.cadence.provider.ProviderResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class LzuMobileTest {
    @Test fun `教务服务的重试间隔支持秒数和相对服务器时间的日期`() {
        val date = "Wed, 21 Oct 2015 07:28:00 GMT"
        for ((value, expected) in listOf(
            "90" to 90, "Wed, 21 Oct 2015 07:30:00 GMT" to 120,
            "0" to null, "-5" to null, "+2147483647" to null, "9999999999999999" to null, date to null,
        )) {
            val headers = okhttp3.Headers.headersOf("Date", date, "Retry-After", value)
            assertEquals(expected, headers.serverError(429).retryAfterSeconds)
            assertEquals(expected, headers.serverError(503).retryAfterSeconds)
            assertNull(headers.serverError(404).retryAfterSeconds)
        }
        val ambiguous = okhttp3.Headers.headersOf("Retry-After", "30", "Retry-After", "2147483647")
        assertNull(ambiguous.serverError(429).retryAfterSeconds)
    }

    @Test fun `教务请求在连接和单次读取之外也限制总时长`() {
        val client = LzuHttp.defaultClient()
        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(20_000, client.readTimeoutMillis)
        assertEquals(35_000, client.callTimeoutMillis)
        assertFalse(client.followRedirects)
    }

    @Test fun `网页跳转和正常响应各记录一次耗时并隐藏查询参数`() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/menu") { exchange ->
            exchange.use {
                it.responseHeaders.add("Location", "/course?student=private")
                it.sendResponseHeaders(302, -1)
            }
        }
        server.createContext("/course") { exchange ->
            exchange.use { it.sendResponseHeaders(200, -1) }
        }
        server.start()
        try {
            val http = LzuHttp()
            val (_, trace) = ProviderLog.capture {
                val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/menu?student=private").build()
                val menu = assertIs<ProviderResult.Success<LzuHttp.WebResponse>>(http.readPage(request)).value
                val next = requireNotNull(menu.redirect)
                http.readPage(request.newBuilder().url(next).build())
            }
            assertEquals(2, trace.size)
            assertContains(trace.first(), Regex("""/menu → 302 → 127.0.0.1/course · \d+ 毫秒"""))
            assertContains(trace.last(), Regex("""/course → 200 · \d+ 毫秒"""))
            assertFalse(trace.any { "private" in it })
        } finally {
            server.stop(0)
        }
    }

    @Test fun `网页登录失效和普通拒绝访问分别处理`() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for (code in listOf(401, 403)) {
            server.createContext("/$code") { exchange ->
                exchange.use { it.sendResponseHeaders(code, -1) }
            }
        }
        server.start()
        try {
            val http = LzuHttp()
            for (code in listOf(401, 403)) {
                val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/$code").build()
                val response = assertIs<ProviderResult.Success<LzuHttp.WebResponse>>(http.readPage(request)).value
                val error = if (code == 401) ProviderError.AuthExpired else ProviderError.Server(code)
                assertEquals(error, response.error)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun `教务网页在传输正文时断开返回网络错误`() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/page") { exchange ->
            exchange.use {
                it.sendResponseHeaders(200, 1024)
                it.responseBody.write("中断".toByteArray())
            }
        }
        server.start()
        try {
            val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/page?student=private").build()
            val (result, trace) = ProviderLog.capture { LzuHttp().readPage(request) }
            assertIs<ProviderError.Network>(assertIs<ProviderResult.Failure>(result).error)
            val transport = MobileTransport(OkHttpClient(), encrypted = true)
            val interrupted = LzuMobile.readSemester(1, null) {
                when (val response = transport.execute(request)) {
                    is ProviderResult.Failure -> response
                    is ProviderResult.Success -> ProviderResult.Success(requireNotNull(response.value.json))
                }
            }
            val failure = assertIs<ProviderResult.Failure>(interrupted)
            assertEquals(1, assertIs<ProviderError.Network>(failure.error).scheduleWeek)
            assertContains(trace.single(), Regex("""读取教务网页 \w+ \d+ 毫秒"""))
            assertFalse(trace.single().contains("private"))
        } finally {
            server.stop(0)
        }
    }

    @Test fun `教师教室允许空值且拒绝错误类型`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":2,"week":"1"}""").jsonObject
        for (key in listOf("jsxm", "skjsl")) {
            for (value in listOf("false", "123", "{}", "[]", "null", "\" NULL \"", "\"  \"")) {
                val input = kotlinx.serialization.json.JsonObject(row + (key to Json.parseToJsonElement(value)))
                val semester = LzuMobile.SemesterRows()
                val result = semester.append(listOf(input))
                if (value == "null" || value.startsWith('"')) {
                    assertIs<ProviderResult.Success<Unit>>(result)
                    val session = semester.finish().value.courses.single().sessions.single()
                    assertEquals(null, session.teacher)
                    assertEquals(null, session.location)
                } else {
                    assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(result).error)
                }
            }
        }
    }

    @Test fun `课程名称无效时拒绝整批课表`() {
        val valid = Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":"2","week":"1"}""").jsonObject
        for (name in listOf("false", "123", "\" null \"", "null", "\"  \"")) {
            val invalid = kotlinx.serialization.json.JsonObject(valid + ("kcmc" to Json.parseToJsonElement(name)))
            val semester = LzuMobile.SemesterRows()
            assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(valid)))
            val result = assertIs<ProviderResult.Failure>(semester.append(listOf(invalid)), name)
            assertIs<ProviderError.ParseFailed>(result.error)
        }
    }

    @Test fun `校验传输完整性和多周课表的并发读取`() = runBlocking<Unit> {
        val input = Files.createTempFile(Files.createDirectories(Path.of("build", "transport-input")), "body", ".txt")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/body.txt") { exchange ->
            exchange.use {
                val size = Files.size(input)
                it.sendResponseHeaders(if (size == 0L) 204 else 200, if (size == 0L) -1 else size)
                if (size > 0L) Files.copy(input, it.responseBody)
            }
        }
        server.start()
        try {
            val client = OkHttpClient()
            val transport = MobileTransport(client)
            val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/body.txt").build()
            val post = request.newBuilder().post("".toRequestBody()).build()
            val weekRequest = request.newBuilder().url("${request.url}/getZdyCourse?zc=12&student=private").build()
            Files.writeString(input, """{"code":""")
            val (broken, failureTrace) = ProviderLog.capture { transport.execute(weekRequest) }
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(broken).error)
            assertContains(failureTrace.single(), Regex("""第 12 周课表 \w+ \d+ 毫秒"""))
            assertFalse(failureTrace.single().contains("private"))
            val privatePath = request.newBuilder().url("${request.url}/getZdyCourse%3Bsid=private?zc=12").build()
            val privateTrace = ProviderLog.capture { transport.execute(privatePath) }.second.single()
            assertFalse(privateTrace.contains("private"))
            assertContains(privateTrace, "第 12 周课表")
            val unknownPath = request.newBuilder().url("${request.url}/private").build()
            val unknownTrace = ProviderLog.capture { transport.execute(unknownPath) }.second.single()
            assertFalse(unknownTrace.contains("private"))
            assertContains(unknownTrace, "学校请求")
            for (text in listOf("{\"Code\":1,\"Url\":", " ", "{bad}", "")) {
                Files.writeString(input, text)
                val failure = assertIs<ProviderResult.Failure>(transport.execute(post))
                assertIs<ProviderError.ParseFailed>(failure.error)
            }
            Files.writeString(input, "<EasyTong><Code>1</Code></EasyTong>")
            val webRequest = request.newBuilder()
                .addHeader("Accept", "text/html")
                .addHeader("Accept", "application/xhtml+xml")
                .build()
            val page = assertIs<ProviderResult.Success<LzuHttp.WebResponse>>(LzuHttp().readPage(webRequest)).value
            assertEquals(webRequest.headers("Accept"), page.raw.request.headers("Accept"))
            assertEquals(Files.readString(input), page.html)
            assertEquals("WebResponse(code=200)", page.toString())
            val decoded = LzuHttp.Page(page.raw.request.url.toString(), checkNotNull(page.html))
            assertEquals("Page(redacted)", decoded.toString())
            Files.writeString(input, "\uFEFF<title>本学期课表</title>")
            val marked = assertIs<ProviderResult.Success<LzuHttp.WebResponse>>(LzuHttp().readPage(request)).value
            assertEquals("<title>本学期课表</title>", marked.html)
            Files.writeString(input, "<EasyTong><Code>1</Code></EasyTong>")
            assertEquals("1", assertIs<ProviderResult.Success<MobileBody>>(transport.execute(post)).value.xml?.selectFirst("Code")?.text())
            val json = """{"code":1}"""
            val mobile = MobileTransport(client, encrypted = true)
            val formatted = "\uFEFF\r\n  $json\n"
            for (text in listOf(json, formatted, MobileCipher.encrypt(json), MobileCipher.encrypt(formatted))) {
                Files.writeString(input, text)
                val (response, trace) = ProviderLog.capture { mobile.execute(weekRequest) }
                assertContains(trace.single(), Regex("""第 12 周课表 200 \d+ 毫秒"""))
                assertFalse(trace.single().contains("private"))
                val result = assertIs<ProviderResult.Success<MobileBody>>(response)
                assertEquals(1, result.value.json?.intOrNull("code"))
            }
            Files.writeString(input, """{"code":1,"data":[{"kcmc":"通信原理","jc":"11000000000000","skxql":"2","week":"1,2,3"}]}""")
            var active = 0
            var peak = 0
            val requested = mutableListOf<Int>()
            val progress = mutableListOf<Pair<Int, Int>>()
            suspend fun readWeeks(first: kotlinx.coroutines.CompletableDeferred<Unit>? = null, releaseAt: Int? = null) =
                LzuMobile.readSemester(20, { done, total -> progress += done to total }) { week ->
                requested += week
                peak = maxOf(peak, ++active)
                if (week == releaseAt) first?.complete(Unit)
                if (week == 1) first?.await()
                val response = mobile.execute(request)
                active--
                when (response) {
                    is ProviderResult.Failure -> response
                    is ProviderResult.Success -> ProviderResult.Success(requireNotNull(response.value.json))
                }
            }
            val schedule = readWeeks()
            assertEquals((1..20).toList(), requested.sorted())
            assertEquals(3, peak)
            assertEquals((0..20).map { it to 20 }, progress)
            val course = assertIs<ProviderResult.Success<click.erikaalk.cadence.model.NormalizedSchedule>>(schedule)
                .value.courses.single()
            assertEquals(WeekSet.range(1, 3), course.sessions.single().weeks)
            requested.clear()
            progress.clear()
            // 第四周开始后才放行第一周，验证其余请求可以继续。
            val slowWeek = kotlinx.coroutines.CompletableDeferred<Unit>()
            val advanced = kotlinx.coroutines.withTimeoutOrNull(3_000) { readWeeks(slowWeek, releaseAt = 4) }
            assertEquals(schedule, advanced)
            assertEquals(3, peak)
            assertEquals((1..20).toList(), requested.sorted())
            assertEquals((0..20).map { it to 20 }, progress)
            requested.clear()
            progress.clear()
            Files.writeString(input, """{"code":1,"data":[{}]}""")
            val failure = assertIs<ProviderResult.Failure>(readWeeks())
            assertIs<ProviderError.ParseFailed>(failure.error)
            assertTrue(requested.isNotEmpty() && requested.all { it <= 3 })
            assertEquals(listOf(0 to 20), progress)
            // 第一周仍在等待时，其他周的无效响应应立即结束本批。
            val waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
            val failed = kotlinx.coroutines.withTimeoutOrNull(2_000) { readWeeks(waiting) }
            assertTrue(failed is ProviderResult.Failure)
            val detail = assertIs<ProviderError.ParseFailed>(failed.error).detail
            assertTrue(detail in listOf("读取第 2 周时，第 1 条记录的课程名称为空或格式无效", "读取第 3 周时，第 1 条记录的课程名称为空或格式无效"), detail)
            Files.writeString(input, """{"code":1,"data":[{"kcmc":"通信原理","jc":"11000000000000","skxql":"2","week":"1,21"}]}""")
            val outside = assertIs<ProviderResult.Failure>(readWeeks())
            assertIs<ProviderError.ParseFailed>(outside.error)
        } finally {
            server.stop(0)
            Files.delete(input)
        }
    }

    @Test fun `登录结果拒绝非文本令牌和无效请求头`() {
        for (data in listOf(
            """{"login_token":false,"gateway_token":"ok"}""",
            """{"login_token":"ok","gateway_token":"abc\n"}""",
            """{"login_token":"ok","gateway_token":"null"}""",
            """{"login_token":" NULL ","gateway_token":"ok"}""",
            """{"login_token":"ok","gateway_token":"Null"}""",
        )) {
            val result = LzuMobile.loginResponse(Json.parseToJsonElement("""{"code":1,"data":$data}""").jsonObject)
            assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(result)
        }
    }

    @Test fun `同一时段的周次部分重复时保留可区分的周段且每周只出现一次`() {
        val rows = listOf("1,2,3,4", "4,5,6,7", "1,2,3,4,5,6,7").map { weeks ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":2,"week":"$weeks"}""").jsonObject
        }
        for (order in listOf(rows, rows.reversed())) {
            val semester = LzuMobile.SemesterRows()
            assertIs<ProviderResult.Success<Unit>>(semester.append(order))
            val merged = semester.finish().value.courses.single().sessions.single()
            assertEquals(WeekSet.range(1, 7), merged.weeks)
            assertEquals(
                listOf(WeekSet.range(1, 3), WeekSet.of(4), WeekSet.range(5, 7)),
                merged.beforeWeekMerge.map { it.weeks },
            )
        }
    }

    @Test fun `相同教室合并前后半学期时保留独立周段`() {
        val rows = listOf("1,2,3,4", "5,6,7,8").map { weeks ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":2,"week":"$weeks","skjsl":"A101"}""").jsonObject
        }
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val merged = semester.finish().value.courses.single().sessions.single()
        assertEquals(WeekSet.range(1, 8), merged.weeks)
        assertEquals(listOf(WeekSet.range(1, 4), WeekSet.range(5, 8)), merged.beforeWeekMerge.map { it.weeks })
    }

    @Test fun `前两节分周排课而后两节全学期连排时保留各自的上课周次`() {
        val semester = LzuMobile.SemesterRows()
        val rows = listOf("11000000000000" to "1,2", "11000000000000" to "3,4",
            "00110000000000" to "1,2,3,4").map { (mask, weeks) ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"$weeks"}""").jsonObject
        }
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val merged = semester.finish().value.courses.single().sessions.single()
        assertEquals(1..4, merged.startPeriod..merged.endPeriod)
        assertEquals(listOf(1..2 to WeekSet.range(1, 2), 1..2 to WeekSet.range(3, 4), 3..4 to WeekSet.range(1, 4)),
            merged.beforeWeekMerge.map { (it.startPeriod..it.endPeriod) to it.weeks })
    }

    @Test fun `只在共同上课的周次合并相邻节次并保留原排课`() {
        val rows = listOf("11000000000000" to "1,2,3", "00110000000000" to "2,3,4").map { (mask, weeks) ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"$weeks"}""").jsonObject
        }
        for (order in listOf(rows, rows.reversed())) {
            val semester = LzuMobile.SemesterRows()
            assertIs<ProviderResult.Success<Unit>>(semester.append(order))
            val sessions = semester.finish().value.courses.single().sessions
            assertEquals(
                listOf(1..2 to WeekSet.of(1), 1..4 to WeekSet.of(2, 3), 3..4 to WeekSet.of(4)),
                sessions.map { (it.startPeriod..it.endPeriod) to it.weeks },
            )
            assertTrue(sessions.all { it.beforeWeekMerge.size == 2 })
        }
    }

    @Test fun `跨周重叠时保留前后两段原周次用于匹配个人教室`() {
        val rows = listOf(
            "11000000000000" to "1,2", "11000000000000" to "3,4", "01100000000000" to "2",
        ).map { (mask, weeks) ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"$weeks"}""").jsonObject
        }
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val sessions = semester.finish().value.courses.single().sessions
        assertEquals(setOf(WeekSet.of(1, 3, 4), WeekSet.of(2)), sessions.map { it.weeks }.toSet())
        for (session in sessions) {
            val first = session.beforeWeekMerge.filter { it.startPeriod == 1 }
            assertEquals(setOf(WeekSet.of(1, 2), WeekSet.of(3, 4)), first.map { it.weeks }.toSet())
        }
    }

    @Test fun `分别列出的课时不跨午休和晚饭合并且保留明确连排`() {
        fun lesson(start: Int, end: Int, weeks: WeekSet = WeekSet.of(1, 2)) =
            click.erikaalk.cadence.model.NormalizedSession(
                null, java.time.DayOfWeek.MONDAY, start, end, weeks, "教师", "A101",
            )
        val separate = LzuScheduleParser.normalizeSessions((1..12).map { lesson(it, it) })
        assertEquals(listOf(1..4, 5..8, 9..12), separate.map { it.startPeriod..it.endPeriod })
        val independent = LzuScheduleParser.normalizeSessions(listOf(
            lesson(3, 4), lesson(4, 4, WeekSet.of(2)), lesson(5, 8), lesson(9, 10),
        ))
        val morning = independent.single { it.startPeriod == 3 }
        assertEquals(listOf(3, 4), morning.beforeWeekMerge.map { it.startPeriod })
        assertTrue(independent.filter { it.startPeriod >= 5 }.all { it.beforeWeekMerge.isEmpty() })
        val crossing = LzuScheduleParser.normalizeSessions(listOf(
            lesson(3, 4), lesson(4, 5, WeekSet.of(2)), lesson(5, 6),
        ))
        assertEquals(listOf(3..4, 5..6), crossing.filter { 1 in it.weeks }.map { it.startPeriod..it.endPeriod })
        assertEquals(listOf(3..6), crossing.filter { 2 in it.weeks }.map { it.startPeriod..it.endPeriod })
    }

    @Test fun `学期内多段交叠排课逐周保留每一节且没有重复`() {
        val ranges = listOf(
            1..2 to WeekSet.odd(1, 60), 2..4 to WeekSet.range(1, 59),
            3..5 to WeekSet.even(1, 60), 6..6 to WeekSet.of(1, 3, 60),
            5..7 to WeekSet.of(2, 5, 6, 10, 21), 7..8 to WeekSet.range(28, 60),
        )
        val input = ranges.map { (periods, weeks) ->
            click.erikaalk.cadence.model.NormalizedSession(
                null, java.time.DayOfWeek.MONDAY, periods.first, periods.last, weeks, "教师", "A101",
            )
        }
        val sessions = LzuScheduleParser.normalizeSessions(input)
        for (week in 1..60) {
            val expected = ranges.filter { week in it.second }.flatMap { it.first }.distinct().sorted()
            val actual = sessions.filter { week in it.weeks }.sortedBy { it.startPeriod }
            assertEquals(expected, actual.flatMap { it.startPeriod..it.endPeriod }, "第 $week 周")
            val adjacent = actual.zipWithNext().filter { (a, b) -> a.endPeriod + 1 == b.startPeriod }
            assertEquals(if (week == 5 || week == 21) listOf(4) else emptyList(), adjacent.map { it.first.endPeriod })
        }
    }

    @Test fun `部分周次重叠的课时只保留一次且区分教室`() {
        fun read(room: String, mask: String) = LzuMobile.SemesterRows().apply {
            val rows = listOf(
                """{"kcmc":"通信原理","jc":"11000000000000","skjsl":"A101","skxql":2,"week":"1,2"}""",
                """{"kcmc":"通信原理","jc":"$mask","skjsl":"$room","skxql":2,"week":"2"}""",
            ).map { Json.parseToJsonElement(it).jsonObject }
            assertIs<ProviderResult.Success<Unit>>(append(rows))
        }.finish().value.courses.single().sessions
        val full = read("A101", "01000000000000").single()
        assertEquals(WeekSet.of(1, 2), full.weeks)
        assertEquals(1..2, full.startPeriod..full.endPeriod)
        assertEquals(2, read("B202", "01000000000000").size)
        val extended = read("A101", "01100000000000").associateBy { it.weeks }
        assertEquals(1..2, extended.getValue(WeekSet.of(1)).let { it.startPeriod..it.endPeriod })
        assertEquals(1..3, extended.getValue(WeekSet.of(2)).let { it.startPeriod..it.endPeriod })
    }

    @Test fun `保留上午的个人修改时下午的重叠课时仍可合并`() {
        val rows = listOf(
            "11000000000000" to "1,2", "01100000000000" to "2",
            "00000011000000" to "1,2", "00000001100000" to "2",
        ).map { (mask, weeks) ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"$weeks"}""").jsonObject
        }
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val sessions = semester.finish().value.courses.single().sessions
        assertEquals(4, sessions.size)
        for (session in sessions) {
            val expected = if (session.startPeriod == 1) setOf(1, 2) else setOf(5, 6)
            assertEquals(expected, session.beforeWeekMerge.map { it.startPeriod }.toSet())
        }
    }

    @Test fun `重复的单节记录不覆盖原连排分段`() {
        val rows = listOf("11000000000000", "00110000000000", "00100000000000").map { mask ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"1,2"}""").jsonObject
        }
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val merged = semester.finish().value.courses.single().sessions.single()
        assertEquals(listOf(1..2, 3..4, 3..3), merged.originalPeriods)
    }

    @Test fun `整段和两个分段同时下发时换序不改变原分段`() {
        val rows = listOf("11110000000000", "11000000000000", "00110000000000").map { mask ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"1,3"}""").jsonObject
        }
        for (batch in listOf(rows, rows.reversed())) {
            val semester = LzuMobile.SemesterRows()
            assertIs<ProviderResult.Success<Unit>>(semester.append(batch))
            val session = semester.finish().value.courses.single().sessions.single()
            assertEquals(1..4, session.startPeriod..session.endPeriod)
            assertEquals(listOf(1..2, 3..4), session.originalPeriods)
        }
        val semester = LzuMobile.SemesterRows()
        val splitWeeks = listOf(1, 3).map { week ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11110000000000","skxql":2,"week":"$week"}""").jsonObject
        }
        assertIs<ProviderResult.Success<Unit>>(semester.append(splitWeeks + rows.drop(1)))
        val parts = semester.finish().value.courses.single().sessions.single().beforeWeekMerge
        assertEquals(listOf(WeekSet.of(1), WeekSet.of(3)), parts.map { it.weeks })
        assertTrue(parts.all { it.originalPeriods == listOf(1..2, 3..4) })
    }

    @Test fun `同一教学安排的多条记录重叠时合并为完整时段`() {
        val rows = listOf("11100000000000", "00110000000000", "01000000000000").map { mask ->
            Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"1,3"}""").jsonObject
        }
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(rows))
        val session = semester.finish().value.courses.single().sessions.single()
        assertEquals(1..4, session.startPeriod..session.endPeriod)
        assertEquals(listOf(1..3, 2..4), session.originalPeriods)
        assertEquals(WeekSet.parse("1,3"), session.weeks)
    }

    @Test fun `同一课程分教室连排时每间教室各自合并`() {
        val rows = listOf("10000000000000", "01000000000000").flatMap { mask ->
            listOf("A101", "B202").map { room ->
                Json.parseToJsonElement("""{"kcmc":"物理实验","jc":"$mask","skjsl":"$room","skxql":"1","week":"2"}""").jsonObject
            }
        }
        val semester = LzuMobile.SemesterRows()
        for (batch in rows.chunked(2)) assertIs<ProviderResult.Success<Unit>>(semester.append(batch))
        val sessions = semester.finish().value.courses.single().sessions
        assertEquals(2, sessions.size)
        assertEquals(setOf("A101", "B202"), sessions.map { it.location }.toSet())
        assertTrue(sessions.all { it.startPeriod == 1 && it.endPeriod == 2 })
    }

    @Test fun `学校节次为空时返回解析失败并保留同步调用`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"张冠茂","jc":null,"skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val result = assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().append(listOf(row)))
        assertIs<click.erikaalk.cadence.provider.ProviderError.ParseFailed>(result.error)
    }

    @Test fun `移动课表允许节次和星期两端的空白但拒绝中间缺位`() {
        fun row(mask: String, day: String) = Json.parseToJsonElement(
            """{"kcmc":"通信原理","jc":"$mask","skxql":"$day","week":" 1、2 "}""",
        ).jsonObject
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(row("　11000000000000 ", " ２　"))))
        val session = semester.finish().value.courses.single().sessions.single()
        assertEquals(2, session.dayOfWeek.value)
        assertEquals(1..2, session.startPeriod..session.endPeriod)
        for (invalid in listOf(row("1100 000000000", "2"), row("11000000000000", "2 3"))) {
            assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().append(listOf(invalid)))
        }
    }

    @Test fun `移动课表支持中文列表符号且拒绝缺少周次的记录`() {
        fun row(weeks: String) = Json.parseToJsonElement(
            """{"kcmc":"通信原理","jc":"11000000000000","skxql":"2","week":"$weeks"}""",
        ).jsonObject
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(row("１， ３、5,７"))))
        assertEquals(WeekSet.odd(1, 7), semester.finish().value.courses.single().sessions.single().weeks)
        for (weeks in listOf("1,2,", "１，２，", "1、 ，3", "，2", "１、６１", "+2", "1,+3")) {
            val result = assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().append(listOf(row(weeks))))
            assertIs<ProviderError.ParseFailed>(result.error)
        }
    }

    @Test fun `诊断定位无效课程序号且不复制课程内容`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":2,"week":"1"}""").jsonObject
        val invalid = Json.parseToJsonElement("""{"kcmc":"私人课程","jc":"11000000000000","skxql":9,"week":"1"}""").jsonObject
        val failure = assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().append(listOf(row, invalid)))
        assertEquals("第 2 条记录的课程星期超出支持范围", assertIs<ProviderError.ParseFailed>(failure.error).detail)
        val list = Json.parseToJsonElement("""{"code":1,"data":[$row,null]}""").jsonObject
        val broken = assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().appendResponse(list))
        assertEquals("课表中第 2 条课程记录格式无效", assertIs<ProviderError.ParseFailed>(broken.error).detail)
        val multiple = Json.parseToJsonElement("""{"code":1,"data":[$invalid,null]}""").jsonObject
        val earliest = assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().appendResponse(multiple))
        assertEquals("第 1 条记录的课程星期超出支持范围", assertIs<ProviderError.ParseFailed>(earliest.error).detail)
    }
    @Test fun `移动端加密保留中文及完整分组边界`() {
        for (text in listOf("学校账号", "1234567890123456", "{\"app_os\":2,\"name\":\"\",\"pwd\":\"\"}")) {
            val encrypted = MobileCipher.encrypt(text)
            assertEquals(0, encrypted.length % 32)
            assertEquals(text, MobileCipher.decrypt(encrypted))
        }
    }

    @Test fun `上游真实课表示例保留课程匹配标识及完整周次`() {
        val row = Json.parseToJsonElement("""{"kch":"105404003","kcmc":"通信原理","jsxm":"张冠茂","jc":"11000000000000","skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16"}""").jsonObject
        val semester = LzuMobile.SemesterRows()
        repeat(16) { assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(row))) }
        val course = semester.finish().value.courses.single()
        assertNull(course.sourceCourseId)
        assertEquals("lzu#name:通信原理", course.stableKey("lzu"))
        val session = course.sessions.single()
        assertEquals(1, session.startPeriod)
        assertEquals(2, session.endPeriod)
        assertEquals(2, session.dayOfWeek.value)
        assertEquals(WeekSet.range(1, 16), session.weeks)
        assertEquals("秦岭堂B404", session.location)
    }

    @Test fun `同一记录中分散的节次保留空档和每段排课信息`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"李老师","jc":"10110001100001","skjsl":"A101","skxql":"2","week":"1,3"}""").jsonObject
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(row, row)))
        val sessions = semester.finish().value.courses.single().sessions
        assertEquals(listOf(1..1, 3..4, 6..7, 12..12), sessions.map { it.startPeriod..it.endPeriod })
        assertTrue(sessions.all { it.teacher == "李老师" && it.location == "A101" && it.weeks == WeekSet.parse("1,3") })
    }

    @Test fun `没有有效节次和包含中午节次的记录仍拒绝同步`() {
        for (mask in listOf("00000000000000", "10001000000000", "00000101000000")) {
            val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"$mask","skxql":2,"week":"1"}""").jsonObject
            assertIs<ProviderResult.Failure>(LzuMobile.SemesterRows().append(listOf(row)))
        }
    }

    @Test fun `连续节次记录沿用网页合并规则`() {
        val first = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"张冠茂","jc":"10000000000000","skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val second = Json.parseToJsonElement("""{"kcmc":" 通信原理 ","jsxm":"张冠茂　","jc":"01000000000000","skjsl":" 秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val semester = LzuMobile.SemesterRows()
        assertIs<ProviderResult.Success<Unit>>(semester.append(listOf(first, second)))
        val sessions = semester.finish().value.courses.single().sessions
        assertEquals(1, sessions.size)
        val session = sessions.single()
        assertEquals(1, session.startPeriod)
        assertEquals(2, session.endPeriod)
        assertEquals(listOf(1..1, 2..2), session.originalPeriods)
    }

    @Test fun `校历缺少总周数时返回明确失败`() {
        val root = Json.parseToJsonElement("""{"code":1,"data":{}}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.calendarResponse(root))
    }

    @Test fun `校历使用学校实际返回的zzs字段`() {
        fun calendar(value: String) = LzuMobile.calendarResponse(
            Json.parseToJsonElement("""{"code":1,"data":{"zzs":$value}}""").jsonObject,
        )
        for (value in listOf("20", "\"20\"", "\"　２０ \"", "\" 20 \"")) {
            assertEquals(20, assertIs<ProviderResult.Success<Int>>(calendar(value)).value)
        }
        for (value in listOf("\"2 0\"", "\"+20\"", "\"２０周\"", "20.5", "0", "61", "true", "null")) {
            assertIs<ProviderError.ParseFailed>(assertIs<ProviderResult.Failure>(calendar(value)).error)
        }
    }

    @Test fun `登录与课表的空数据不会造成未处理异常`() {
        val empty = Json.parseToJsonElement("""{"code":1,"data":null}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.loginResponse(empty))
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.calendarResponse(empty))
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.SemesterRows().appendResponse(empty))
        val invalid = Json.parseToJsonElement("""{"code":1,"data":[null]}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.SemesterRows().appendResponse(invalid))
    }
}
