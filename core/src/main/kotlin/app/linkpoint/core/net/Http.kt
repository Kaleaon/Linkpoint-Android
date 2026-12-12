package app.linkpoint.core.net

import kotlinx.coroutines.Dispatchers
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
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

/**
 * Computes the effective response body byte cap for an HTTP [status] and caller [maxResponseBytes].
 * Error responses (`status >= 400`) are capped at [Http.MAX_ERROR_RESPONSE_BYTES] (64 KiB) so
 * diagnostic error bodies from untrusted servers cannot exhaust memory.
 */
fun effectiveResponseCap(status: Int, maxResponseBytes: Int): Int {
    require(maxResponseBytes >= 0) { "maxResponseBytes must be non-negative: $maxResponseBytes" }
    return if (status >= 400) minOf(maxResponseBytes, Http.MAX_ERROR_RESPONSE_BYTES) else maxResponseBytes
}

/**
 * Reads at most [maxBytes] bytes from [stream] in 8 KiB chunks without pre-allocating untrusted
 * [declaredLength] buffers. Throws [HttpResponseTooLargeException] if [declaredLength] or the
 * streamed byte count exceeds [maxBytes].
 */
fun readBoundedBytes(
    stream: InputStream,
    declaredLength: Long = -1L,
    maxBytes: Int,
): ByteArray {
    require(maxBytes >= 0) { "maxBytes must be non-negative: $maxBytes" }
    if (declaredLength > maxBytes.toLong()) {
        throw HttpResponseTooLargeException(maxBytes = maxBytes, declaredLength = declaredLength)
    }
    val initialCapacity = if (declaredLength > 0L) {
        minOf(declaredLength, 65_536L).toInt()
    } else {
        minOf(maxBytes, 8_192)
    }
    val out = ByteArrayOutputStream(initialCapacity)
    val buf = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
        val read = stream.read(buf)
        if (read == -1) break
        total += read
        if (total > maxBytes.toLong()) {
            throw HttpResponseTooLargeException(maxBytes = maxBytes)
        }
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

class HttpResponse(
    val status: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
) {
    val text: String get() = body.toString(Charsets.UTF_8)
    val ok: Boolean get() = status in 200..299

    /** Case-insensitive header lookup. */
    fun header(name: String): String? = headers[name] ?: headers[name.lowercase()] ?: headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** HTTP failure carrying the server status code so callers can distinguish permanent 4xx from transient errors. */
class HttpStatusException(val status: Int, message: String) : IOException(message) {
    /** True for 4xx statuses that will not succeed on blind retry (excludes 408 Request Timeout and 429 Too Many Requests). */
    val isPermanentClientError: Boolean
        get() = status in 400..499 && status != 408 && status != 429
}

/**
 * HTTP failure indicating the server's response body exceeded the caller's configured byte cap.
 * Subclasses [IOException] so generic transport catchers remain compatible while callers such as
 * login and capability fetchers can translate oversized replies into structured errors.
 */
class HttpResponseTooLargeException(
    val maxBytes: Int,
    val declaredLength: Long = -1L,
    message: String = if (declaredLength > maxBytes.toLong()) {
        "HTTP response body length $declaredLength exceeds limit of $maxBytes bytes"
    } else {
        "HTTP response body exceeded limit of $maxBytes bytes"
    },
) : IOException(message)

/** Minimal HTTP surface the viewer needs; a fake is used in tests. */
interface Http {
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpResponse

    suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpResponse

    suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpResponse = post(url, body, contentType, headers, timeoutMs, maxResponseBytes)

    suspend fun delete(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpResponse = HttpResponse(405, ByteArray(0))

    suspend fun request(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 30_000,
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    ): HttpResponse = when (method.uppercase()) {
        "GET" -> get(url, headers, timeoutMs, maxResponseBytes)
        "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs, maxResponseBytes)
        "PUT" -> put(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs, maxResponseBytes)
        "DELETE" -> delete(url, headers, timeoutMs, maxResponseBytes)
        else -> throw UnsupportedOperationException("HTTP method $method is not supported by ${this::class.simpleName}")
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES: Int = 16 * 1024 * 1024
        const val MAX_ERROR_RESPONSE_BYTES: Int = 64 * 1024
        const val MAX_HEADER_BYTES: Int = 64 * 1024
    }
}

/** [Http] over java.net, which is available on every Android version without extra dependencies. */
class UrlConnectionHttp @JvmOverloads constructor(
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
) : Http {
    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

    override suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ) = request("PUT", url, body, contentType, headers, timeoutMs, maxResponseBytes)

    override suspend fun delete(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ) = request("DELETE", url, null, null, headers, timeoutMs, maxResponseBytes)

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        if (maxResponseBytes < 0) {
            cont.resumeWith(Result.failure(IllegalArgumentException("maxResponseBytes must be non-negative: $maxResponseBytes")))
            return@suspendCancellableCoroutine
        }
        val upperMethod = method.uppercase()
        val initialUri: URI
        val u: URL
        try {
            initialUri = URI(url)
            u = initialUri.toURL()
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
        if (initialUri.userInfo != null) {
            cont.resumeWith(Result.failure(IllegalArgumentException("URL must not contain userinfo")))
            return@suspendCancellableCoroutine
        }
        val activeConn = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>(null)
        val activeSocket = java.util.concurrent.atomic.AtomicReference<Socket?>(null)
        cont.invokeOnCancellation {
            val _ = runCatching { activeSocket.getAndSet(null)?.close() }
            val conn = activeConn.getAndSet(null)
            if (conn != null) {
                // HttpURLConnection.disconnect() synchronizes on `this`, which can be held by
                // getResponseCode() until readTimeout; run off-thread so cancellation never stalls.
                Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
                    val _ = runCatching { conn.disconnect() }
                }
            }
        }
        Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
            if (!cont.isActive) return@dispatch
            var conn: HttpURLConnection? = null
            var currentUri = initialUri
            var currentUrl = u
            var currentMethod = upperMethod
            var currentBody = body
            var currentContentType = contentType
            var currentHeaders = headers
            var redirects = 0
            try {
                while (true) {
                    if (!cont.isActive) return@dispatch
                    endpointPolicy.resolveAndValidate(currentUri.host ?: currentUrl.host)
                    conn = (currentUrl.openConnection() as HttpURLConnection).also { activeConn.set(it) }
                    if (!cont.isActive) return@dispatch
                    conn.requestMethod = currentMethod
                    conn.connectTimeout = timeoutMs
                    conn.readTimeout = timeoutMs
                    conn.instanceFollowRedirects = false
                    for ((k, v) in currentHeaders) conn.setRequestProperty(k, v)
                    if (currentBody != null) {
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", currentContentType ?: "application/octet-stream")
                        conn.outputStream.use { it.write(currentBody) }
                    }
                    val status = conn.responseCode
                    if (status in REDIRECT_STATUSES) {
                        val location = conn.getHeaderField("Location")
                        if (!location.isNullOrBlank()) {
                            if (redirects >= MAX_REDIRECTS) {
                                throw IOException("Too many HTTP redirects (max $MAX_REDIRECTS)")
                            }
                            val (nextUri, _) = endpointPolicy.validateRedirectHop(currentMethod, currentUri, location)
                            activeConn.set(null)
                            val _ = runCatching { conn.disconnect() }
                            conn = null
                            if (!nextUri.host.equals(currentUri.host, ignoreCase = true)) {
                                currentHeaders = currentHeaders.filterKeys { k ->
                                    !k.equals("Authorization", ignoreCase = true) && !k.equals("Cookie", ignoreCase = true)
                                }
                            }
                            if (status == 303 || ((status == 301 || status == 302) && currentMethod == "POST")) {
                                currentMethod = "GET"
                                currentBody = null
                                currentContentType = null
                            }
                            currentUri = nextUri
                            currentUrl = nextUri.toURL()
                            redirects++
                            continue
                        }
                    }
                    val effectiveCap = effectiveResponseCap(status, maxResponseBytes)
                    val declaredLength = conn.contentLengthLong
                    if (currentMethod != "HEAD" && declaredLength > effectiveCap.toLong()) {
                        throw HttpResponseTooLargeException(maxBytes = effectiveCap, declaredLength = declaredLength)
                    }
                    val stream = if (status >= 400) conn.errorStream else conn.inputStream
                    val respBytes = stream?.use { readBoundedBytes(it, declaredLength, effectiveCap) } ?: ByteArray(0)
                    val respHeaders = LinkedHashMap<String, String>()
                    conn.headerFields?.forEach { (k, values) ->
                        if (!k.isNullOrBlank() && !values.isNullOrEmpty()) {
                            respHeaders[k.lowercase()] = values.last()
                        }
                    }
                    val response = HttpResponse(status, respBytes, respHeaders)
                    if (cont.isActive) cont.resumeWith(Result.success(response))
                    break
                }
            } catch (_: ProtocolException) {
                activeConn.set(null)
                val _ = runCatching { conn?.disconnect() }
                if (!cont.isActive) return@dispatch
                try {
                    val response = rawSocketRequest(
                        u = currentUrl,
                        method = currentMethod,
                        body = currentBody,
                        contentType = currentContentType,
                        headers = currentHeaders,
                        timeoutMs = timeoutMs,
                        maxResponseBytes = maxResponseBytes,
                        activeSocket = activeSocket,
                    ) { cont.isActive }
                    if (cont.isActive) cont.resumeWith(Result.success(response))
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWith(Result.failure(t))
                }
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWith(Result.failure(t))
            } finally {
                activeConn.set(null)
                val _ = runCatching { conn?.disconnect() }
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
        maxResponseBytes: Int,
        activeSocket: java.util.concurrent.atomic.AtomicReference<Socket?>? = null,
        isActive: () -> Boolean = { true },
    ): HttpResponse {
        val isHttps = u.protocol.equals("https", ignoreCase = true)
        val port = if (u.port != -1) {
            u.port
        } else if (isHttps) {
            443
        } else {
            80
        }
        val validatedAddress = endpointPolicy.resolveAndValidate(u.host).first()
        val pathAndQuery = buildString {
            append(u.path.ifEmpty { "/" })
            if (!u.query.isNullOrEmpty()) append('?').append(u.query)
        }
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) u.host else "${u.host}:$port"
        val rawSocket = Socket()
        activeSocket?.set(rawSocket)
        try {
            if (!isActive()) throw IOException("Request cancelled")
            rawSocket.connect(InetSocketAddress(validatedAddress, port), timeoutMs)
            val socket: Socket = if (isHttps) {
                ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(rawSocket, u.host, port, true) as SSLSocket).apply {
                    soTimeout = timeoutMs
                    sslParameters = sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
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
                var remainingHeaderBytes = Http.MAX_HEADER_BYTES
                val (statusLine, statusLineBytes) = readAsciiLine(input, remainingHeaderBytes)
                    ?: throw IOException("Empty HTTP response from ${u.host}")
                remainingHeaderBytes -= statusLineBytes
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                    ?: throw IOException("Malformed HTTP status line: $statusLine")
                val respHeaders = LinkedHashMap<String, String>()
                while (true) {
                    val (line, lineBytes) = readAsciiLine(input, remainingHeaderBytes) ?: break
                    remainingHeaderBytes -= lineBytes
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        respHeaders[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                }
                val effectiveCap = effectiveResponseCap(status, maxResponseBytes)
                val respBody = when {
                    method == "HEAD" || status == 204 || status == 304 -> ByteArray(0)

                    respHeaders["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                        readChunkedBody(input, effectiveCap)

                    respHeaders["content-length"] != null -> {
                        val lenHeader = respHeaders["content-length"]!!.trim()
                        val len = lenHeader.toLongOrNull()
                            ?: throw IOException("Malformed Content-Length header: $lenHeader")
                        if (len < 0L) {
                            throw IOException("Negative Content-Length header: $len")
                        }
                        readBoundedFixedLength(input, len, effectiveCap)
                    }

                    else -> readBoundedBytes(input, declaredLength = -1L, maxBytes = effectiveCap)
                }
                return HttpResponse(status, respBody, respHeaders)
            }
        } finally {
            activeSocket?.set(null)
            val _ = runCatching { rawSocket.close() }
        }
    }

    private fun readBoundedFixedLength(input: InputStream, declaredLength: Long, maxBytes: Int): ByteArray {
        if (declaredLength > maxBytes.toLong()) {
            throw HttpResponseTooLargeException(maxBytes = maxBytes, declaredLength = declaredLength)
        }
        if (declaredLength == 0L) return ByteArray(0)
        val initialCapacity = minOf(declaredLength, 65_536L).toInt()
        val out = ByteArrayOutputStream(initialCapacity)
        val buf = ByteArray(8 * 1024)
        var remaining = declaredLength
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read == -1) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun readAsciiLine(input: InputStream, maxLineBytes: Int): Pair<String, Int>? {
        val buf = ByteArrayOutputStream()
        var sawAny = false
        var bytesRead = 0
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (sawAny) buf.toString(Charsets.ISO_8859_1.name()).trimEnd('\r') to bytesRead else null
            }
            sawAny = true
            bytesRead++
            if (bytesRead > maxLineBytes) {
                throw IOException("HTTP response header exceeded limit of ${Http.MAX_HEADER_BYTES} bytes")
            }
            if (b == '\n'.code) {
                return buf.toString(Charsets.ISO_8859_1.name()).trimEnd('\r') to bytesRead
            }
            buf.write(b)
        }
    }

    private fun readChunkedBody(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 8_192))
        val buf = ByteArray(8 * 1024)
        var totalRead = 0L
        while (true) {
            val sizeLine = readAsciiLine(input, Http.MAX_HEADER_BYTES)?.first?.substringBefore(';')?.trim()
                ?: break
            if (sizeLine.isEmpty() || sizeLine.startsWith('-') || sizeLine.startsWith('+')) {
                throw IOException("Invalid HTTP chunk size: '$sizeLine'")
            }
            val chunkSize = sizeLine.toLongOrNull(16)
                ?: throw IOException("Invalid or overflowed HTTP chunk size: '$sizeLine'")
            if (chunkSize < 0L) {
                throw IOException("Negative HTTP chunk size: $chunkSize")
            }
            if (chunkSize == 0L) {
                var trailerRemaining = Http.MAX_HEADER_BYTES
                while (true) {
                    val (trailer, trailerBytes) = readAsciiLine(input, trailerRemaining) ?: break
                    trailerRemaining -= trailerBytes
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (chunkSize > maxBytes.toLong() - totalRead) {
                throw HttpResponseTooLargeException(
                    maxBytes = maxBytes,
                    message = "Chunked HTTP response exceeded limit of $maxBytes bytes",
                )
            }
            var remaining = chunkSize
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = input.read(buf, 0, toRead)
                if (read == -1) throw IOException("Unexpected EOF while reading HTTP chunk")
                out.write(buf, 0, read)
                totalRead += read
                remaining -= read
            }
            readAsciiLine(input, Http.MAX_HEADER_BYTES)
        }
        return out.toByteArray()
    }

    private companion object {
        private const val MAX_REDIRECTS: Int = 5
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
    }
}
