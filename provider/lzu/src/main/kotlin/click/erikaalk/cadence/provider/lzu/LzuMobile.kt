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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.time.DayOfWeek
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 学校移动端协议，依据 FasterLZU 1.4.1 发布产物及学校接口校验。 */
class LzuMobile : AccountAdapter {
    private val transport by lazy {
        MobileTransport(LzuHttp.defaultClient(), encrypted = true)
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
            // 优先校验已返回的周，避免已有失败结果时继续发送请求。按教学周顺序合并。
            val pending = linkedMapOf<Int, kotlinx.coroutines.Deferred<ProviderResult<JsonObject>>>()
            val validated = arrayOfNulls<SemesterRows>(totalWeeks + 1)
            var nextRequest = 1
            var nextMerge = 1
            for (completed in 1..totalWeeks) {
                val finished = pending.entries.firstOrNull { it.value.isCompleted }
                val (week, response) = if (finished != null) {
                    finished.key to finished.value.await()
                } else {
                    while (pending.size < MAX_CONCURRENT_WEEKS && nextRequest <= totalWeeks) {
                        val number = nextRequest++
                        pending[number] = async { load(number) }
                    }
                    select<Pair<Int, ProviderResult<JsonObject>>> {
                        for ((number, task) in pending) task.onAwait { number to it }
                    }
                }
                pending.remove(week)
                // 顺序返回的记录直接加入本次学期数据，只有提前到达的周需要暂存。
                val current = if (week == nextMerge) semester else semester.newWeek()
                val parsed = when (response) {
                    is ProviderResult.Failure -> response
                    is ProviderResult.Success -> current.appendResponse(response.value)
                }
                if (parsed is ProviderResult.Failure) {
                    pending.values.forEach { it.cancel() }
                    val error = parsed.error
                    return@coroutineScope ProviderResult.Failure(when (error) {
                        is ProviderError.ParseFailed -> error.copy(detail = "读取第 $week 周时，${error.detail}")
                        is ProviderError.Network -> error.copy(scheduleWeek = week)
                        is ProviderError.Server -> error.copy(scheduleWeek = week)
                        else -> error
                    })
                }
                if (week != nextMerge) {
                    validated[week] = current
                } else {
                    nextMerge++
                    while (nextMerge <= totalWeeks) {
                        val ready = validated[nextMerge] ?: break
                        semester.merge(ready)
                        validated[nextMerge++] = null
                    }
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
            val weeks = data.scheduleNumber("zzs") ?: return mobileParseFailure("校历响应的总周数无效")
            if (weeks !in 1..WeekSet.MAX_WEEK) return mobileParseFailure("校历响应的总周数超出支持范围")
            return ProviderResult.Success(weeks)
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

        fun appendResponse(root: JsonObject): ProviderResult<Unit> {
            val code = root.intOrNull("code") ?: return mobileParseFailure("课表响应缺少状态码")
            if (code != 1) return ProviderResult.Failure(ProviderError.AuthExpired)
            val data = root["data"] as? JsonArray ?: return mobileParseFailure("课表响应的课程列表无效")
            return append(data)
        }

        fun append(rows: List<JsonElement>): ProviderResult<Unit> {
            for ((index, element) in rows.withIndex()) {
                val row = element as? JsonObject ?: return mobileParseFailure("课表中第 ${index + 1} 条课程记录格式无效")
                fun invalid(detail: String) = mobileParseFailure("第 ${index + 1} 条记录的$detail")
                val name = row.courseText("kcmc")
                    ?: return invalid("课程名称为空或格式无效")
                if (!row["jsxm"].isOptionalText()) return invalid("课程教师格式无效")
                if (!row["skjsl"].isOptionalText()) return invalid("课程教室格式无效")
                val mask = row.nonBlankText("jc")?.trim() ?: return invalid("课程节次为空")
                val ranges = periodRanges.getOrPut(mask) {
                    if (mask.length != 14 || mask.any { it != '0' && it != '1' }) return invalid("课程节次格式无效")
                    if (mask[4] != '0' || mask[5] != '0') return invalid("中午课程尚未配置作息")
                    buildList {
                        var start = 0
                        var end = 0
                        for (index in mask.indices) {
                            if (mask[index] == '0') continue
                            // 第 5、6 位是中午时段，下午的编号从第 5 节继续。
                            val period = if (index < 4) index + 1 else index - 1
                            if (start == 0 || period > end + 1) {
                                if (start != 0) add(start..end)
                                start = period
                            }
                            end = period
                        }
                        if (start == 0) return invalid("课程没有上课节次")
                        add(start..end)
                    }
                }
                val weekText = row.nonBlankText("week")?.trim() ?: return invalid("课程周次为空")
                val weekSet = weekSets.getOrPut(weekText) {
                    var weeks = WeekSet.EMPTY
                    for (part in weekText.split(',', '，', '、')) {
                        val week = part.scheduleNumber() ?: return invalid("课程周次格式无效")
                        if (week !in 1..WeekSet.MAX_WEEK) return invalid("课程周次超出支持范围")
                        if (week > totalWeeks) return invalid("第 ${week} 周超出学校校历的 ${totalWeeks} 周")
                        weeks = weeks.withWeek(week, true)
                    }
                    weeks
                }
                val day = row.scheduleNumber("skxql")
                    ?: return invalid("课程星期为空或格式无效")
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
private fun JsonObject.scheduleNumber(key: String) = nonBlankText(key)?.scheduleNumber()
private fun String.scheduleNumber() = trim().takeIf { it.all(Char::isDigit) }?.toIntOrNull()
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
