package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.NormalizedSession
import click.erikaalk.cadence.model.WeekSet
import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.time.DayOfWeek
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 学校移动端协议，依据 FasterLZU 1.4.1 发布产物及学校接口校验。 */
class LzuMobile : AccountAdapter {
    private val transport by lazy {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false).build()
        MobileTransport(client, encrypted = true)
    }

    override suspend fun login(username: String, password: String): ProviderResult<ProviderSession> =
        withContext(Dispatchers.IO) {
            val result = request("/api/eusp-unify-terminal/app-user/login", body = buildJsonObject {
                put("app_os", 2); put("name", username); put("pwd", password)
            })
            when (result) {
                is ProviderResult.Failure -> result
                is ProviderResult.Success -> loginResponse(result.value)
            }
        }

    suspend fun schedule(
        session: ProviderSession,
        onProgress: ((Int, Int) -> Unit)? = null,
    ): ProviderResult<NormalizedSchedule> = withContext(Dispatchers.IO) {
        val calendar = request("/api/lzu-teaching-research/kcb/getXlxx", session, post = true)
        if (calendar is ProviderResult.Failure) return@withContext calendar
        val info = (calendar as ProviderResult.Success).value
        val calendarResult = calendarResponse(info)
        if (calendarResult is ProviderResult.Failure) return@withContext calendarResult
        val totalWeeks = (calendarResult as ProviderResult.Success).value
        ProviderLog.d("LzuMobile", "开始读取完整学期，共 $totalWeeks 周")
        readSemester(totalWeeks, onProgress) { week ->
            request("/api/lzu-teaching-research/kcb/getZdyCourse", session,
                query = mapOf("zc" to week.toString(), "qsbz" to "0"))
        }
    }

    internal suspend fun request(
        path: String,
        session: ProviderSession? = null,
        body: JsonObject? = null,
        query: Map<String, String> = emptyMap(),
        post: Boolean = body != null,
    ): ProviderResult<JsonObject> {
        val url = (BASE + path).toHttpUrl().newBuilder()
        query.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val builder = Request.Builder().url(url.build()).header("Transfer-Encrypt", "true")
            .header("User-Agent", USER_AGENT)
        if (session != null) {
            val token = session.extras[GATEWAY]?.takeIf { it.isUsableToken() }
                ?: return ProviderResult.Failure(ProviderError.AuthExpired)
            builder.header("Authorization", token)
        }
        if (post) builder.post(if (body == null) "".toRequestBody("application/x-www-form-urlencoded".toMediaType())
            else MobileCipher.encrypt(body.toString()).toRequestBody("application/json;charset=UTF-8".toMediaType()))
        val response = transport.execute(builder.build())
        if (response is ProviderResult.Failure) return response
        val root = (response as ProviderResult.Success).value.json
            ?: return mobileParseFailure("学校接口响应不是 JSON 对象")
        return ProviderResult.Success(root)
    }

    companion object {
        internal const val BASE = "https://appservice.lzu.edu.cn"
        internal const val LOGIN = "mobile_login_token"
        internal const val GATEWAY = "mobile_gateway_token"
        internal const val USER_AGENT = "Mozilla/5.0 (Linux; Android 12; wv) AppleWebKit/537.36 Chrome/101.0.4951.61 Mobile Safari/537.36 lzdx_ua JHZF_LZDXAPP"
        fun hasSession(session: ProviderSession) = session.extras.containsKey(GATEWAY)

        private const val MAX_CONCURRENT_WEEKS = 3

        internal suspend fun readSemester(
            totalWeeks: Int,
            onProgress: ((Int, Int) -> Unit)?,
            load: suspend (Int) -> ProviderResult<JsonObject>,
        ): ProviderResult<NormalizedSchedule> = coroutineScope {
            require(totalWeeks in 1..WeekSet.MAX_WEEK)
            val semester = SemesterRows(totalWeeks)
            onProgress?.invoke(0, totalWeeks)
            // 每完成一周就补充一次请求。按返回顺序校验，按教学周顺序合并。
            val pending = linkedMapOf<Int, kotlinx.coroutines.Deferred<ProviderResult<JsonObject>>>()
            val validated = mutableMapOf<Int, SemesterRows>()
            var nextRequest = 1
            var nextMerge = 1
            for (completed in 1..totalWeeks) {
                while (pending.size < MAX_CONCURRENT_WEEKS && nextRequest <= totalWeeks) {
                    val number = nextRequest++
                    pending[number] = async { load(number) }
                }
                val (week, response) = select<Pair<Int, ProviderResult<JsonObject>>> {
                    for ((number, task) in pending) task.onAwait { number to it }
                }
                pending.remove(week)
                val current = semester.newWeek()
                val parsed = when (response) {
                    is ProviderResult.Failure -> response
                    is ProviderResult.Success -> when (val rows = scheduleResponse(response.value)) {
                        is ProviderResult.Failure -> rows
                        is ProviderResult.Success -> current.append(rows.value)
                    }
                }
                if (parsed is ProviderResult.Failure) {
                    pending.values.forEach { it.cancel() }
                    val error = parsed.error
                    if (error is ProviderError.ParseFailed) {
                        return@coroutineScope ProviderResult.Failure(error.copy(detail = "读取第 $week 周时，${error.detail}"))
                    }
                    return@coroutineScope parsed
                }
                validated[week] = current
                while (true) {
                    val ready = validated.remove(nextMerge) ?: break
                    semester.merge(ready)
                    nextMerge++
                }
                onProgress?.invoke(completed, totalWeeks)
            }
            semester.finish()
        }

        internal fun loginResponse(root: JsonObject): ProviderResult<ProviderSession> {
            val code = root.intOrNull("code") ?: return mobileParseFailure("登录响应缺少状态码")
            if (code != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val data = root["data"] as? JsonObject ?: return mobileParseFailure("登录响应缺少认证信息")
            val login = data.requiredText("login_token")?.takeIf { it.isUsableToken() }
            val gateway = data.requiredText("gateway_token")?.takeIf { it.isUsableToken() }
            if (login == null || gateway == null) return mobileParseFailure("学校未返回完整登录凭据，请检查账号是否需要进一步验证")
            return ProviderResult.Success(ProviderSession(emptyMap(), mapOf(LOGIN to login, GATEWAY to gateway)))
        }

        internal fun calendarResponse(root: JsonObject): ProviderResult<Int> {
            val code = root.intOrNull("code") ?: return mobileParseFailure("校历响应缺少状态码")
            if (code != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val data = root["data"] as? JsonObject ?: return mobileParseFailure("校历响应缺少学期信息")
            val weeks = data.intOrNull("zzs") ?: return mobileParseFailure("校历响应的总周数无效")
            if (weeks !in 1..WeekSet.MAX_WEEK) return mobileParseFailure("校历响应的总周数超出支持范围")
            return ProviderResult.Success(weeks)
        }

        internal fun scheduleResponse(root: JsonObject): ProviderResult<List<JsonObject>> {
            val code = root.intOrNull("code") ?: return mobileParseFailure("课表响应缺少状态码")
            if (code != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val data = root["data"] as? JsonArray ?: return mobileParseFailure("课表响应的课程列表无效")
            return ProviderResult.Success(data.mapIndexed { index, row ->
                row as? JsonObject ?: return mobileParseFailure("课表中第 ${index + 1} 条课程记录格式无效")
            })
        }

    }

    internal class SemesterRows private constructor(
        private val totalWeeks: Int,
        private val weekSets: MutableMap<String, WeekSet>,
        private val periodRanges: MutableMap<String, List<IntRange>>,
    ) {
        constructor(totalWeeks: Int = WeekSet.MAX_WEEK) : this(totalWeeks, mutableMapOf(), mutableMapOf())

        // 只有收取响应的协程解析记录，各周共享本次校历范围内已校验的周次。
        fun newWeek() = SemesterRows(totalWeeks, weekSets, periodRanges)

        private val byName = linkedMapOf<String, MutableSet<NormalizedSession>>()

        fun merge(other: SemesterRows) {
            for ((name, sessions) in other.byName) byName.getOrPut(name) { linkedSetOf() }.addAll(sessions)
        }

        private fun JsonElement?.isOptionalText() = this == null || this is JsonNull || this is JsonPrimitive && isString

        private fun JsonObject.courseText(key: String) =
            requiredText(key)?.trim()?.takeUnless { it.equals("null", ignoreCase = true) }

        fun append(rows: List<JsonObject>): ProviderResult<Unit> {
            for ((index, row) in rows.withIndex()) {
                fun invalid(detail: String) = mobileParseFailure("第 ${index + 1} 条记录的$detail")
                val name = row.courseText("kcmc")
                    ?: return invalid("课程名称为空或格式无效")
                if (!row["jsxm"].isOptionalText()) return invalid("课程教师格式无效")
                if (!row["skjsl"].isOptionalText()) return invalid("课程教室格式无效")
                val mask = row.nonBlankText("jc") ?: return invalid("课程节次为空")
                val ranges = periodRanges.getOrPut(mask) {
                    if (mask.length != 14 || mask.any { it != '0' && it != '1' }) return invalid("课程节次格式无效")
                    if (mask[4] != '0' || mask[5] != '0') return invalid("中午课程尚未配置作息")
                    val periods = mask.indices.filter { mask[it] == '1' }.map { if (it < 4) it + 1 else it - 1 }
                    if (periods.isEmpty()) return invalid("课程没有上课节次")
                    buildList {
                        var start = periods.first()
                        for ((i, period) in periods.withIndex()) {
                            val next = periods.getOrNull(i + 1)
                            if (next == period + 1) continue
                            add(start..period)
                            if (next != null) start = next
                        }
                    }
                }
                val weekText = row.nonBlankText("week") ?: return invalid("课程周次为空")
                val weekSet = weekSets.getOrPut(weekText) {
                    var weeks = WeekSet.EMPTY
                    for (part in weekText.split(',')) {
                        val week = part.trim().toIntOrNull() ?: return invalid("课程周次格式无效")
                        if (week !in 1..WeekSet.MAX_WEEK) return invalid("课程周次超出支持范围")
                        if (week > totalWeeks) return invalid("第 ${week} 周超出学校校历的 ${totalWeeks} 周")
                        weeks = weeks.withWeek(week, true)
                    }
                    weeks
                }
                val day = row.intOrNull("skxql") ?: return invalid("课程星期为空或格式无效")
                if (day !in 1..7) return invalid("课程星期超出支持范围")
                val sessions = byName.getOrPut(name) { linkedSetOf() }
                val teacher = row.courseText("jsxm")
                val location = row.courseText("skjsl")
                for (range in ranges) {
                    sessions += NormalizedSession(null, DayOfWeek.of(day), range.first, range.last, weekSet, teacher, location)
                }
            }
            return ProviderResult.Success(Unit)
        }

        fun finish(): ProviderResult.Success<NormalizedSchedule> {
            val courses = byName.map { (name, sessions) ->
                NormalizedCourse(null, name, LzuScheduleParser.normalizeSessions(sessions.toList()))
            }
            return ProviderResult.Success(NormalizedSchedule(LzuProvider.PROVIDER_ID, null, courses, LzuPeriods.schedule))
        }
    }
}

internal fun String.isUsableToken() =
    isNotBlank() && !trim().equals("null", ignoreCase = true) && all { it in ' '..'~' }
internal fun JsonObject.requiredText(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() && it != "null" }
internal fun JsonObject.nonBlankText(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.intOrNull(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull
internal fun mobileParseFailure(detail: String) = ProviderResult.Failure(ProviderError.ParseFailed(detail))

internal object MobileCipher {
    private val key = "QSfg26hg433BV42a".toByteArray(Charsets.UTF_8)
    fun encrypt(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val padded = bytes.copyOf((bytes.size + 15) / 16 * 16)
        return cipher(Cipher.ENCRYPT_MODE).doFinal(padded).toByteString().hex()
    }
    fun decrypt(value: String): String = cipher(Cipher.DECRYPT_MODE).doFinal(value.decodeHex().toByteArray())
        .toString(Charsets.UTF_8).trimEnd('\u0000')
    private fun cipher(mode: Int) = Cipher.getInstance("AES/CBC/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(key))
    }
}
