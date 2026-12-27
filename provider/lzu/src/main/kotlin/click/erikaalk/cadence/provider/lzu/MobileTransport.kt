package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.WeekSet
import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.ResponseBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Converter
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.*
import java.lang.reflect.Type
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 在 Retrofit 的响应转换阶段解码。原始响应、票据和解析错误中的原文都不进入日志。 */
internal class MobileBody private constructor(val json: JsonObject? = null, val xml: Document? = null) {
    companion object {
        fun decode(text: String, encrypted: Boolean = false): MobileBody {
            val raw = text.trim()
            if (!encrypted && raw.startsWith('<')) return MobileBody(xml = Jsoup.parse(raw, "", Parser.xmlParser()))
            val json = when {
                raw.startsWith('{') -> raw
                encrypted && raw.isNotEmpty() && raw.length % 32 == 0 && raw.all { it in "0123456789abcdefABCDEF" } ->
                    MobileCipher.decrypt(raw).removePrefix("\uFEFF").trimStart()
                else -> return MobileBody()
            }
            if (!json.startsWith('{')) return MobileBody()
            return MobileBody(json = Json.parseToJsonElement(json) as? JsonObject)
        }
    }
}

internal class MobileTransport(client: OkHttpClient, encrypted: Boolean = false) {
    private interface Endpoint {
        @GET fun get(@Url url: String, @HeaderMap headers: Headers): Call<MobileBody>
        @POST fun post(@Url url: String, @HeaderMap headers: Headers, @Body body: RequestBody): Call<MobileBody>
    }
    private val endpoint = Retrofit.Builder().baseUrl(LzuMobile.BASE).client(client)
        .addConverterFactory(object : Converter.Factory() {
            override fun responseBodyConverter(type: Type, annotations: Array<out Annotation>, retrofit: Retrofit) =
                if (type == MobileBody::class.java) Converter<ResponseBody, MobileBody> { MobileBody.decode(it.string(), encrypted) }
                else null
        }).build().create(Endpoint::class.java)

    suspend fun execute(request: Request): ProviderResult<MobileBody> = suspendCancellableCoroutine { continuation ->
        val log = ProviderLog.timedRequestLogger("SchoolRequest")
        val stage = if (log == null) null else when (request.url.pathSegments.last().substringBefore(';')) {
            "login" -> "学校登录"
            "getXlxx" -> "读取校历"
            "getZdyCourse" -> request.url.queryParameter("zc")?.toIntOrNull()
                ?.takeIf { it in 1..WeekSet.MAX_WEEK }?.let { "第 $it 周课表" } ?: "读取课表"
            "getSt" -> "申请校园卡票据"
            "ExchangeEtToken" -> "建立校园卡会话"
            "GetAccInfo" -> "读取校园卡账户"
            "GetWalletMoney" -> "查询校园卡余额"
            "getH5QRCode" -> "读取付款码"
            "GetSelfTransferParams" -> "读取充值设置"
            "GetAccRechargeAuthority" -> "检查充值权限"
            "GetBankTransferWallet" -> "读取可充值钱包"
            "GetRechargeLimit" -> "查询充值限额"
            "getPayTypeFromAggregate" -> "读取支付渠道"
            "hzsunPayByOtherType" -> "创建充值订单"
            "GetDealRec" -> "查询校园卡交易"
            else -> "学校请求"
        }
        val headers = request.headers
        val call = if (request.method == "POST") endpoint.post(request.url.toString(), headers, checkNotNull(request.body))
            else endpoint.get(request.url.toString(), headers)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback<MobileBody> {
            override fun onResponse(call: Call<MobileBody>, response: Response<MobileBody>) {
                log?.invoke("$stage ${response.code()}")
                val body = response.body()
                val result = when {
                    response.code() == 401 || response.code() == 403 -> ProviderResult.Failure(ProviderError.AuthExpired)
                    !response.isSuccessful -> ProviderResult.Failure(response.headers().serverError(response.code()))
                    body == null || (body.json == null && body.xml == null) -> mobileParseFailure("学校接口响应为空或格式无效")
                    else -> ProviderResult.Success(body)
                }
                response.errorBody()?.close()
                if (continuation.isActive) continuation.resume(result)
            }
            override fun onFailure(call: Call<MobileBody>, error: Throwable) {
                if (!continuation.isActive) return
                val failure = when (error) {
                    is SerializationException -> mobileParseFailure("学校接口返回的 JSON 不完整或格式无效")
                    is java.io.IOException -> ProviderResult.Failure(ProviderError.Network(error))
                    else -> return continuation.resumeWithException(error)
                }
                log?.invoke("$stage ${error.javaClass.simpleName}")
                continuation.resume(failure)
            }
        })
    }
}
