package io.github.nekomizus.mytube.data

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// API authentication is set on individual requests only. Coil and Media3 never receive it.
val network = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
internal const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024

class ApiError(val status: Int, val detail: String? = null, val retrySeconds: Long? = null) : IOException()
internal class Reply(val data: JSONObject, val retrySeconds: Long)

internal class Http(private val token: String?, private val onExpired: () -> Unit) {
    suspend fun request(
        url: HttpUrl,
        method: String = "GET",
        body: JSONObject? = null,
    ): Reply = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .method(method, body?.toString()?.toRequestBody(jsonMediaType))
            .build()
        val call = network.newCall(request)
        call.timeout().timeout(40, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val reply = response.use { read(it) }
                    continuation.resume(reply)
                } catch (e: IOException) {
                    continuation.resumeWithException(e)
                } catch (_: JSONException) {
                    continuation.resumeWithException(ApiError(0))
                }
            }
        })
    }

    private fun read(response: Response): Reply {
        val retry = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 86400)
        if (response.code == 401 && token != null) onExpired()
        if (response.code == 204) return Reply(JSONObject(), 0)
        val body = response.body ?: throw ApiError(response.code)
        if (body.source().request(MAX_RESPONSE_BYTES + 1)) throw ApiError(0)
        val text = body.string()
        if (!response.isSuccessful) {
            val message = try {
                JSONObject(text).optJSONObject("error")?.optString("message")?.take(300)
            } catch (_: JSONException) {
                null
            }
            throw ApiError(response.code, message, retry)
        }
        return Reply(JSONObject(text), retry ?: 2)
    }
}
