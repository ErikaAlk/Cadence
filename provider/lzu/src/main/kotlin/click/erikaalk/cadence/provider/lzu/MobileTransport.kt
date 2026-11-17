package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.*
import kotlin.coroutines.resume

/** Retrofit 完成响应读取，网络失败通过 onFailure 返回，解析异常保持原位失败。 */
internal class MobileTransport(client: OkHttpClient) {
    private interface Endpoint {
        @GET fun get(@Url url: String, @HeaderMap headers: Map<String, String>): Call<String>
        @POST fun post(@Url url: String, @HeaderMap headers: Map<String, String>, @Body body: RequestBody): Call<String>
    }
    private val endpoint = Retrofit.Builder().baseUrl(LzuMobile.BASE).client(client)
        .addConverterFactory(ScalarsConverterFactory.create()).build().create(Endpoint::class.java)

    suspend fun execute(request: Request): ProviderResult<String> = suspendCancellableCoroutine { continuation ->
        val started = System.nanoTime()
        val headers = request.headers.toMap()
        val call = if (request.method == "POST") endpoint.post(request.url.toString(), headers, checkNotNull(request.body))
            else endpoint.get(request.url.toString(), headers)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback<String> {
            override fun onResponse(call: Call<String>, response: Response<String>) {
                ProviderLog.d("SchoolRequest", "${request.url.encodedPath.substringAfterLast('/')} ${response.code()} ${(System.nanoTime() - started) / 1_000_000}ms")
                val result = when {
                    response.code() == 401 || response.code() == 403 -> ProviderResult.Failure(ProviderError.AuthExpired)
                    !response.isSuccessful -> ProviderResult.Failure(ProviderError.Server(response.code()))
                    else -> ProviderResult.Success(checkNotNull(response.body()))
                }
                response.errorBody()?.close()
                if (continuation.isActive) continuation.resume(result)
            }
            override fun onFailure(call: Call<String>, error: Throwable) {
                if (continuation.isActive) continuation.resume(ProviderResult.Failure(ProviderError.Network(error.javaClass.simpleName)))
            }
        })
    }
}
