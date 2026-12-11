package app.linkpoint.core.net

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.MalformedURLException
import java.net.ProtocolException
import java.net.Socket
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers

class HttpResponse(val status: Int, val body: ByteArray) {
    val text: String get() = body.toString(Charsets.UTF_8)
    val ok: Boolean get() = status in 200..299
}

/** HTTP failure carrying the server status code so callers can distinguish permanent 4xx from transient errors. */
class HttpStatusException(val status: Int, message: String) : java.io.IOException(message) {
    /** True for 4xx statuses that will not succeed on blind retry (excludes 408 Request Timeout and 429 Too Many Requests). */
    val isPermanentClientError: Boolean
        get() = status in 400..499 && status != 408 && status != 429
}

/** Minimal HTTP surface the viewer needs; a fake is used in tests. */
interface Http {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 30_000): HttpResponse
    suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 30_000): HttpResponse
    suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 30_000): HttpResponse =
        post(url, body, contentType, headers, timeoutMs)
    suspend fun delete(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 30_000): HttpResponse =
        HttpResponse(405, ByteArray(0))

    suspend fun request(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
    ): HttpResponse = when (method.uppercase()) {
        "GET" -> get(url, headers, timeoutMs)
        "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs)
        "PUT" -> put(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs)
        "DELETE" -> delete(url, headers, timeoutMs)
        else -> throw UnsupportedOperationException("HTTP method $method is not supported by ${this::class.simpleName}")
    }
}

/** [Http] over java.net, which is available on every Android version without extra dependencies. */
class UrlConnectionHttp : Http {
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int) =
        request("GET", url, null, null, headers, timeoutMs)

    override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int) =
        request("POST", url, body, contentType, headers, timeoutMs)

    override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int) =
        request("PUT", url, body, contentType, headers, timeoutMs)

    override suspend fun delete(url: String, headers: Map<String, String>, timeoutMs: Int) =
        request("DELETE", url, null, null, headers, timeoutMs)

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val upperMethod = method.uppercase()
        val u = try {
            URI(url).toURL()
        } catch (e: URISyntaxException) {
            cont.resumeWith(Result.failure(MalformedURLException(e.message).apply { initCause(e) }))
            return@suspendCancellableCoroutine
        } catch (e: IllegalArgumentException) {
            cont.resumeWith(Result.failure(MalformedURLException(e.message).apply { initCause(e) }))
            return@suspendCancellableCoroutine
        }
        if (u.protocol != "https" && u.protocol != "http") {
            cont.resumeWith(Result.failure(IllegalArgumentException("Only http(s) URLs are supported")))
            return@suspendCancellableCoroutine
        }
        val activeConn = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>(null)
        val activeSocket = java.util.concurrent.atomic.AtomicReference<java.net.Socket?>(null)
        cont.invokeOnCancellation {
            runCatching { activeSocket.getAndSet(null)?.close() }
            val conn = activeConn.getAndSet(null)
            if (conn != null) {
                // HttpURLConnection.disconnect() synchronizes on `this`, which can be held by
                // getResponseCode() until readTimeout; run off-thread so cancellation never stalls.
                Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
                    runCatching { conn.disconnect() }
                }
            }
        }
        Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
            if (!cont.isActive) return@dispatch
            var conn: HttpURLConnection? = null
            try {
                conn = (u.openConnection() as HttpURLConnection).also { activeConn.set(it) }
                if (!cont.isActive) return@dispatch
                conn.requestMethod = upperMethod
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                for ((k, v) in headers) conn.setRequestProperty(k, v)
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                    conn.outputStream.use { it.write(body) }
                }
                val status = conn.responseCode
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val out = ByteArrayOutputStream()
                stream?.use { it.copyTo(out) }
                val response = HttpResponse(status, out.toByteArray())
                if (cont.isActive) cont.resumeWith(Result.success(response))
            } catch (_: ProtocolException) {
                activeConn.set(null)
                runCatching { conn?.disconnect() }
                if (!cont.isActive) return@dispatch
                try {
                    val response = rawSocketRequest(u, upperMethod, body, contentType, headers, timeoutMs, activeSocket) { cont.isActive }
                    if (cont.isActive) cont.resumeWith(Result.success(response))
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWith(Result.failure(t))
                }
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWith(Result.failure(t))
            } finally {
                activeConn.set(null)
                runCatching { conn?.disconnect() }
            }
        }
    }

    /**
     * Executes HTTP/1.1 verbs rejected by [HttpURLConnection] (such as AISv3 `PATCH`, `MOVE`, `COPY`)
     * directly over TCP/TLS so pure-JVM tests and fallback callers work without extra dependencies.
     */
    private fun rawSocketRequest(
        u: URL,
        method: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        activeSocket: java.util.concurrent.atomic.AtomicReference<Socket?>? = null,
        isActive: () -> Boolean = { true },
    ): HttpResponse {
        val isHttps = u.protocol.equals("https", ignoreCase = true)
        val port = if (u.port != -1) u.port else if (isHttps) 443 else 80
        val pathAndQuery = buildString {
            append(u.path.ifEmpty { "/" })
            if (!u.query.isNullOrEmpty()) append('?').append(u.query)
        }
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) u.host else "${u.host}:$port"
        val rawSocket = Socket()
        activeSocket?.set(rawSocket)
        try {
            if (!isActive()) throw java.io.IOException("Request cancelled")
            rawSocket.connect(InetSocketAddress(u.host, port), timeoutMs)
            val socket: Socket = if (isHttps) {
                ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(rawSocket, u.host, port, true) as SSLSocket).apply {
                    soTimeout = timeoutMs
                    startHandshake()
                }
            } else {
                rawSocket.apply { soTimeout = timeoutMs }
            }
            socket.use { s ->
                val payload = body ?: ByteArray(0)
                val headerBuilder = StringBuilder()
                headerBuilder.append("$method $pathAndQuery HTTP/1.1\r\n")
                headerBuilder.append("Host: $hostHeader\r\n")
                headerBuilder.append("Connection: close\r\n")
                var hasContentType = false
                for ((k, v) in headers) {
                    if (k.equals("Content-Type", ignoreCase = true)) hasContentType = true
                    headerBuilder.append("$k: $v\r\n")
                }
                if (body != null && !hasContentType) {
                    headerBuilder.append("Content-Type: ${contentType ?: "application/octet-stream"}\r\n")
                }
                headerBuilder.append("Content-Length: ${payload.size}\r\n\r\n")
                val out = s.getOutputStream()
                out.write(headerBuilder.toString().toByteArray(Charsets.ISO_8859_1))
                if (payload.isNotEmpty()) out.write(payload)
                out.flush()

                val input = BufferedInputStream(s.getInputStream())
                val statusLine = readAsciiLine(input)
                    ?: throw java.io.IOException("Empty HTTP response from ${u.host}")
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                    ?: throw java.io.IOException("Malformed HTTP status line: $statusLine")
                val respHeaders = LinkedHashMap<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        respHeaders[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                }
                val respBody = when {
                    respHeaders["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> readChunkedBody(input)
                    respHeaders["content-length"] != null -> {
                        val len = respHeaders["content-length"]!!.toIntOrNull() ?: 0
                        input.readNBytes(len.coerceAtLeast(0))
                    }
                    status == 204 || status == 304 -> ByteArray(0)
                    else -> input.readBytes()
                }
                return HttpResponse(status, respBody)
            }
        } finally {
            activeSocket?.set(null)
            runCatching { rawSocket.close() }
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawAny) buf.toString(Charsets.ISO_8859_1.name()).trimEnd('\r') else null
            sawAny = true
            if (b == '\n'.code) return buf.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
            buf.write(b)
        }
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input)?.substringBefore(';')?.trim() ?: break
            val chunkSize = sizeLine.toIntOrNull(16) ?: break
            if (chunkSize == 0) {
                readAsciiLine(input)
                break
            }
            val chunk = input.readNBytes(chunkSize)
            out.write(chunk)
            readAsciiLine(input)
        }
        return out.toByteArray()
    }
}
