package app.linkpoint.viewer.net

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.effectiveResponseCap
import app.linkpoint.core.net.readBoundedBytes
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

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

    override suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = request("PUT", url, body, contentType, headers, timeoutMs, maxResponseBytes)

    override suspend fun delete(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = request("DELETE", url, null, null, headers, timeoutMs, maxResponseBytes)

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = withContext(Dispatchers.IO) {
        require(maxResponseBytes >= 0) { "maxResponseBytes must be non-negative: $maxResponseBytes" }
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
                            val effectiveCap = effectiveResponseCap(resp.code, maxResponseBytes)
                            val respBody = resp.body
                            val bytes = if (respBody == null) {
                                ByteArray(0)
                            } else {
                                respBody.byteStream().use { stream ->
                                    readBoundedBytes(stream, respBody.contentLength(), effectiveCap)
                                }
                            }
                            val respHeaders = LinkedHashMap<String, String>()
                            for (i in 0 until resp.headers.size) {
                                respHeaders[resp.headers.name(i).lowercase()] = resp.headers.value(i)
                            }
                            HttpResponse(resp.code, bytes, respHeaders)
                        }
                        if (cont.isActive) cont.resume(httpResponse)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }
    }
}
