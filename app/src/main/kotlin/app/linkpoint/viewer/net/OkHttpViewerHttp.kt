package app.linkpoint.viewer.net

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Android [Http] implementation backed by [OkHttpClient].
 *
 * Supports HTTP/2, connection pooling, and arbitrary AISv3 / WebDAV verbs (`POST`, `DELETE`,
 * `PATCH`, `MOVE`, `COPY`) across all supported Android API levels (API 26+).
 */
class OkHttpViewerHttp(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) : Http {

    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse =
        request("GET", url, null, null, headers, timeoutMs)

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

    override suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = request("PUT", url, body, contentType, headers, timeoutMs)

    override suspend fun delete(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = request("DELETE", url, null, null, headers, timeoutMs)

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = withContext(Dispatchers.IO) {
        val upperMethod = method.uppercase()
        val client = baseClient.newBuilder()
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()

        val mediaType = contentType?.toMediaTypeOrNull()
        val requiresBody = upperMethod == "POST" || upperMethod == "PUT" || upperMethod == "PATCH"
        val requestBody = when {
            body != null -> body.toRequestBody(mediaType)
            requiresBody -> ByteArray(0).toRequestBody(mediaType)
            else -> null
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .method(upperMethod, requestBody)
        for ((k, v) in headers) {
            reqBuilder.header(k, v)
        }
        if (body != null && contentType != null && headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
            reqBuilder.header("Content-Type", contentType)
        }

        val call = client.newCall(reqBuilder.build())
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val httpResponse = response.use { resp ->
                            HttpResponse(resp.code, resp.body?.bytes() ?: ByteArray(0))
                        }
                        if (cont.isActive) cont.resume(httpResponse)
                    } catch (e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            })
        }
    }
}
