package app.linkpoint.viewer.net

import android.annotation.SuppressLint
import android.os.Looper
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5ProxyEndpoint
import app.linkpoint.core.net.effectiveResponseCap
import app.linkpoint.core.net.readBoundedBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Credentials
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Android [Http] implementation backed by [OkHttpClient].
 *
 * Supports HTTP/2, connection pooling, and arbitrary AISv3 / WebDAV verbs (`POST`, `DELETE`,
 * `PATCH`, `MOVE`, `COPY`) across all supported Android API levels (API 26+).
 *
 * Enforces [endpointPolicy] via a custom pinning [Dns] and explicit bounded redirect validation
 * that blocks `https` -> `http` downgrades, cross-origin `POST` redirects, and disallowed
 * loopback/private targets.
 */
class OkHttpViewerHttp @JvmOverloads constructor(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    private val connectWriteTimeoutCapMs: Int = DEFAULT_CONNECT_WRITE_TIMEOUT_MS,
    maxRequestsPerHost: Int = DEFAULT_MAX_REQUESTS_PER_HOST,
    maxRequests: Int = DEFAULT_MAX_REQUESTS,
    private val connectionPool: ConnectionPool? = null,
    private val proxyConfigProvider: () -> ProxyConfig = { ProxyConfig.DISABLED },
    dispatcher: Dispatcher? = null,
) : Http {
    init {
        require(connectWriteTimeoutCapMs > 0) {
            "connectWriteTimeoutCapMs must be positive: $connectWriteTimeoutCapMs"
        }
        require(maxRequestsPerHost > 0) {
            "maxRequestsPerHost must be positive: $maxRequestsPerHost"
        }
        require(maxRequests > 0) {
            "maxRequests must be positive: $maxRequests"
        }
    }

    val dispatcher: Dispatcher = dispatcher ?: Dispatcher().apply {
        this.maxRequests = maxRequests
        this.maxRequestsPerHost = maxRequestsPerHost
    }

    fun updateConcurrencyLimits(maxRequestsPerHost: Int, maxRequests: Int) {
        require(maxRequestsPerHost > 0) {
            "maxRequestsPerHost must be positive: $maxRequestsPerHost"
        }
        require(maxRequests > 0) {
            "maxRequests must be positive: $maxRequests"
        }
        dispatcher.maxRequests = maxRequests
        dispatcher.maxRequestsPerHost = maxRequestsPerHost
    }

    @Volatile
    private var cachedHttpProxyHop: Pair<String, Set<InetAddress>>? = null

    private fun resolveConfiguredHttpProxyOrNull(hostname: String): List<InetAddress>? {
        val httpProxy = proxyConfigProvider().activeHttpProxyForOtherTraffic() ?: return null
        if (!hostname.equals(httpProxy.host, ignoreCase = true)) return null
        val resolved = InetAddress.getAllByName(hostname).toList()
        cachedHttpProxyHop = httpProxy.host.lowercase() to resolved.toSet()
        return resolved
    }

    private fun isConfiguredHttpProxyHop(route: Route, peerAddress: InetAddress): Boolean {
        if (route.proxy.type() != Proxy.Type.HTTP) return false
        val httpProxy = proxyConfigProvider().activeHttpProxyForOtherTraffic() ?: return false
        if (route.socketAddress.port != httpProxy.port) return false
        val proxyHostLower = httpProxy.host.lowercase()
        val cached = cachedHttpProxyHop
        if (cached != null && cached.first == proxyHostLower && peerAddress in cached.second) {
            return true
        }
        val proxySocketAddr = route.proxy.address() as? InetSocketAddress ?: return false
        return proxySocketAddr.hostString.equals(httpProxy.host, ignoreCase = true) &&
            proxySocketAddr.port == httpProxy.port
    }

    private val proxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val httpProxy = proxyConfigProvider().activeHttpProxyForOtherTraffic()
                ?: return listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(httpProxy.host, httpProxy.port)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private val proxyAuthenticator = Authenticator { _, response ->
        val httpProxy = proxyConfigProvider().activeHttpProxyForOtherTraffic() ?: return@Authenticator null
        if (!httpProxy.hasCredentials) return@Authenticator null
        val credential = Credentials.basic(httpProxy.username, httpProxy.password)
        if (response.request.header("Proxy-Authorization") == credential) {
            return@Authenticator null
        }
        response.request.newBuilder()
            .header("Proxy-Authorization", credential)
            .build()
    }

    private val policyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = resolveConfiguredHttpProxyOrNull(hostname)
            ?: endpointPolicy.resolveAndValidate(hostname)
    }

    private val httpsPolicyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = resolveConfiguredHttpProxyOrNull(hostname)
            ?: endpointPolicy.resolveAndValidate(
                hostname,
                allowTrustedGridPrivateProxy = true,
            )
    }

    private fun peerIpInterceptor(allowTrustedGridPrivateProxy: Boolean) = Interceptor { chain ->
        val route = chain.connection()?.route()
            ?: throw EndpointBlockedException("Missing route for ${chain.request().url.host}")
        val peerAddress = route.socketAddress.address
            ?: throw EndpointBlockedException("Missing peer socket address for ${chain.request().url.host}")
        val targetHost = chain.request().url.host
        endpointPolicy.validateHostLiteral(targetHost)
        val isConfiguredProxy = isConfiguredHttpProxyHop(route, peerAddress)
        endpointPolicy.validateAddress(
            peerAddress,
            targetHost,
            allowTrustedGridPrivateProxy = allowTrustedGridPrivateProxy && chain.request().url.isHttps,
            isConfiguredProxyHop = isConfiguredProxy,
        )
        chain.proceed(chain.request())
    }

    private val policyClient: OkHttpClient = baseClient.newBuilder()
        .dispatcher(this.dispatcher)
        .apply {
            if (connectionPool != null) {
                val _ = connectionPool(connectionPool)
            }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .proxySelector(proxySelector)
        .proxyAuthenticator(proxyAuthenticator)
        .dns(policyDns)
        .addNetworkInterceptor(peerIpInterceptor(allowTrustedGridPrivateProxy = true))
        .build()

    val httpsPolicyClient: OkHttpClient = policyClient.newBuilder()
        .dns(httpsPolicyDns)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .build()

    /**
     * Unverified-TLS client used ONLY while the active grid has the user's
     * explicit `allowInsecureTls` opt-in (self-signed OpenSim https, official
     * viewer's `NoVerifySSLCert`): chain and hostname verification are both
     * skipped, matching the official viewer (which never checks hostname).
     * Default grids never touch this client.
     */
    val insecureTlsPolicyClient: OkHttpClient by lazy {
        val trustAll = insecureTrustAllManager()
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
        httpsPolicyClient.newBuilder()
            // The trusted-grid private-proxy exception relies on authenticated TLS.
            // Keep the strict DNS and peer checks on this client even if the dynamic
            // grid policy changes between client selection and the network check.
            .dns(policyDns)
            .addNetworkInterceptor(peerIpInterceptor(allowTrustedGridPrivateProxy = false))
            .sslSocketFactory(sslContext.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    // Lint: trust-all is intentional and reachable only via the user's explicit
    // per-grid allowInsecureTls opt-in (see clientFor); default grids never use it.
    // Suppression sits on this factory function (not the delegated property,
    // where @SuppressLint is not applicable) so it stays targeted at exactly
    // this manager, mirroring pinnedTlsPolicyClientFor below.
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun insecureTrustAllManager(): X509TrustManager = object : X509TrustManager {
        @SuppressLint("TrustAllX509TrustManager")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        @SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    @Volatile
    private var cachedPinnedTlsClient: Pair<String, OkHttpClient>? = null

    // Lint: pinned manager rejects unless the leaf is valid and its SHA-256
    // fingerprint matches the configured pin (constant-time compare); the
    // hostname verifier additionally requires a SAN match. No CA fallback.
    @SuppressLint("CustomX509TrustManager")
    private fun pinnedTlsPolicyClientFor(rawFingerprint: String): OkHttpClient? {
        val normalized = EndpointPolicy.normalizeTlsFingerprint(rawFingerprint) ?: return null
        val cached = cachedPinnedTlsClient
        if (cached != null && cached.first == normalized) {
            return cached.second
        }
        val expectedDigest = EndpointPolicy.decodeTlsFingerprintBytes(normalized) ?: return null

        @SuppressLint("CustomX509TrustManager")
        val pinnedTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?): Unit = throw CertificateException("Client certificates are not supported")

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented an empty certificate chain")
                leaf.checkValidity()
                val actualDigest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                if (!MessageDigest.isEqual(actualDigest, expectedDigest)) {
                    throw CertificateException("Server TLS certificate SHA-256 fingerprint mismatch")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(pinnedTrustManager), SecureRandom())
        }
        val pinnedHostnameVerifier = HostnameVerifier { hostname, session ->
            val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                ?: return@HostnameVerifier false
            val actualDigest = runCatching {
                MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            }.getOrNull() ?: return@HostnameVerifier false
            if (!MessageDigest.isEqual(actualDigest, expectedDigest)) {
                return@HostnameVerifier false
            }
            matchesCertificateSan(leaf, hostname)
        }
        val client = httpsPolicyClient.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, pinnedTrustManager)
            .hostnameVerifier(pinnedHostnameVerifier)
            .build()
        cachedPinnedTlsClient = normalized to client
        return client
    }

    val activeConnectionPool: ConnectionPool
        get() = policyClient.connectionPool

    @Volatile
    private var cachedSocks5Client: Pair<Pair<OkHttpClient, Socks5ProxyEndpoint>, OkHttpClient>? = null

    private fun withSocks5IfActive(base: OkHttpClient): OkHttpClient {
        val socks5 = proxyConfigProvider().activeSocks5ProxyForOtherTraffic() ?: return base
        val key = base to socks5
        val cached = cachedSocks5Client
        if (cached != null && cached.first == key) {
            return cached.second
        }
        val wrapped = base.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(Socks5TcpSocketFactory(socks5))
            .build()
        cachedSocks5Client = key to wrapped
        return wrapped
    }

    internal fun clientFor(
        isHttps: Boolean,
        host: String?,
        timeoutMs: Int,
        connectWriteTimeoutMs: Int,
    ): OkHttpClient {
        val isTrustedHost = EndpointPolicy.isTrustedGridHost(host)
        val allowInsecureTls = !isTrustedHost && endpointPolicy.allowInsecureTls
        val pinnedFingerprint = if (isHttps && !isTrustedHost && !allowInsecureTls) {
            endpointPolicy.tlsFingerprintSha256
        } else {
            null
        }
        val rawBase = when {
            isHttps && allowInsecureTls -> insecureTlsPolicyClient
            pinnedFingerprint != null -> pinnedTlsPolicyClientFor(pinnedFingerprint) ?: httpsPolicyClient
            isHttps -> httpsPolicyClient
            else -> policyClient
        }
        val base = withSocks5IfActive(rawBase)
        return if (
            base.callTimeoutMillis == timeoutMs &&
            base.connectTimeoutMillis == connectWriteTimeoutMs &&
            base.readTimeoutMillis == timeoutMs &&
            base.writeTimeoutMillis == connectWriteTimeoutMs
        ) {
            base
        } else {
            base.newBuilder()
                .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .connectTimeout(connectWriteTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(connectWriteTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .build()
        }
    }

    override fun evictIdleConnections() {
        evictConnectionPoolOffMainThread(policyClient.connectionPool)
    }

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

    override suspend fun postWithQueuedHook(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
        onQueued: () -> Unit,
    ): HttpResponse = executeRequest(
        method = "POST",
        url = url,
        body = body,
        contentType = contentType,
        headers = headers,
        timeoutMs = timeoutMs,
        maxResponseBytes = maxResponseBytes,
        followRedirects = true,
        onQueued = onQueued,
    )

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
    ): HttpResponse = executeRequest(
        method = method,
        url = url,
        body = body,
        contentType = contentType,
        headers = headers,
        timeoutMs = timeoutMs,
        maxResponseBytes = maxResponseBytes,
        followRedirects = true,
    )

    override suspend fun requestNoRedirect(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse = executeRequest(
        method = method,
        url = url,
        body = body,
        contentType = contentType,
        headers = headers,
        timeoutMs = timeoutMs,
        maxResponseBytes = maxResponseBytes,
        followRedirects = false,
    )

    private suspend fun executeRequest(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
        followRedirects: Boolean,
        onQueued: (() -> Unit)? = null,
    ): HttpResponse = withContext(Dispatchers.IO) {
        var queuedHookFired = false
        try {
            require(maxResponseBytes >= 0) { "maxResponseBytes must be non-negative: $maxResponseBytes" }
            var currentUri: URI = EndpointPolicy.parseHttpUri(url)
            var currentMethod = method.uppercase()
            var currentBody = body
            var currentContentType = contentType
            var currentHeaders = headers
            var redirects = 0

            val connectWriteTimeoutMs = minOf(timeoutMs, connectWriteTimeoutCapMs)

            var finalResponse: HttpResponse? = null
            while (finalResponse == null) {
                endpointPolicy.validateHostLiteral(currentUri.host)
                val client = clientFor(
                    isHttps = currentUri.scheme.equals("https", ignoreCase = true),
                    host = currentUri.host,
                    timeoutMs = timeoutMs,
                    connectWriteTimeoutMs = connectWriteTimeoutMs,
                )
                val mediaType = currentContentType?.toMediaTypeOrNull()
                val requiresBody = currentMethod == "POST" || currentMethod == "PUT" || currentMethod == "PATCH"
                val requestBody = when {
                    currentBody != null -> currentBody.toRequestBody(mediaType)
                    requiresBody -> ByteArray(0).toRequestBody(mediaType)
                    else -> null
                }

                val reqBuilder = Request.Builder()
                    .url(currentUri.toASCIIString())
                    .method(currentMethod, requestBody)
                for ((k, v) in currentHeaders) {
                    reqBuilder.header(k, v)
                }
                if (currentBody != null && currentContentType != null && currentHeaders.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    reqBuilder.header("Content-Type", currentContentType)
                }

                val call = client.newCall(reqBuilder.build())
                val hopResult = suspendCancellableCoroutine<HopResult> { cont ->
                    cont.invokeOnCancellation {
                        call.cancel()
                    }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            try {
                                val result = response.use { resp ->
                                    val location = resp.header("Location")
                                    if (followRedirects && resp.code in REDIRECT_STATUSES && !location.isNullOrBlank()) {
                                        HopResult.Redirect(resp.code, location)
                                    } else {
                                        val effectiveCap = effectiveResponseCap(resp.code, maxResponseBytes)
                                        val respBody = resp.body
                                        val bytes = respBody.byteStream().use { stream ->
                                            readBoundedBytes(stream, respBody.contentLength(), effectiveCap)
                                        }
                                        val respHeaders = LinkedHashMap<String, String>()
                                        for (i in 0 until resp.headers.size) {
                                            val key = resp.headers.name(i).lowercase()
                                            val value = resp.headers.value(i)
                                            if (key == "set-cookie" && respHeaders.containsKey(key)) {
                                                respHeaders[key] = respHeaders.getValue(key) + "\n" + value
                                            } else {
                                                respHeaders[key] = value
                                            }
                                        }
                                        HopResult.Final(HttpResponse(resp.code, bytes, respHeaders))
                                    }
                                }
                                if (cont.isActive) cont.resume(result)
                            } catch (t: Throwable) {
                                if (cont.isActive) cont.resumeWithException(t)
                            }
                        }
                    })
                    if (!queuedHookFired) {
                        queuedHookFired = true
                        onQueued?.invoke()
                    }
                }

                when (hopResult) {
                    is HopResult.Final -> finalResponse = hopResult.response

                    is HopResult.Redirect -> {
                        if (redirects >= MAX_REDIRECTS) {
                            throw IOException("Too many HTTP redirects (max $MAX_REDIRECTS)")
                        }
                        // https -> http downgrade: followed (preserving Range /
                        // Accept and other headers) only for this grid's cleartext
                        // opt-in, or a GET to Linden Lab's own hosts, whose
                        // official ViewerAsset CDN path is plain HTTP. Otherwise
                        // blocked as before.
                        val redirectTargetHost = runCatching {
                            currentUri.resolve(hopResult.location.trim()).host
                        }.getOrNull()
                        val allowDowngrade = endpointPolicy.allowCleartextCaps ||
                            (currentMethod == "GET" && EndpointPolicy.isTrustedGridHost(redirectTargetHost))
                        val nextUri = endpointPolicy.validateRedirectUri(
                            currentMethod,
                            currentUri,
                            hopResult.location,
                            allowHttpsDowngrade = allowDowngrade,
                        )
                        val currentPort = EndpointPolicy.effectivePort(currentUri)
                        val nextPort = EndpointPolicy.effectivePort(nextUri)
                        val sameHost = nextUri.host.equals(currentUri.host, ignoreCase = true)
                        val samePort = currentPort == nextPort
                        val sameHostDefaultUpgrade = sameHost &&
                            currentUri.scheme.equals("http", ignoreCase = true) &&
                            nextUri.scheme.equals("https", ignoreCase = true) &&
                            currentPort == 80 &&
                            nextPort == 443
                        if (!isSameOrigin(currentUri, nextUri)) {
                            currentHeaders = currentHeaders.filterKeys { k ->
                                !k.equals("Authorization", ignoreCase = true) && !k.equals("Cookie", ignoreCase = true)
                            }
                        }
                        if (EndpointPolicy.isStateChangingMethod(currentMethod) && hopResult.status in setOf(301, 302, 303)) {
                            // A state-changing cap mutation must never silently become a bodyless GET
                            // (curl's default, which breaks LLSD/AIS/Marketplace cap calls). Same-origin
                            // redirects and same-host http -> https proxy upgrades (matching port or
                            // http:80 -> https:443) preserve method and body like 307/308; cross-origin
                            // ones are an error the caller can retry against the original URL.
                            val sameHostMatchingPortUpgrade = sameHost &&
                                currentUri.scheme.equals("http", ignoreCase = true) &&
                                nextUri.scheme.equals("https", ignoreCase = true) &&
                                samePort
                            if (!isSameOrigin(currentUri, nextUri) && !sameHostMatchingPortUpgrade && !sameHostDefaultUpgrade) {
                                throw IOException(
                                    "Blocked cross-origin HTTP ${hopResult.status} redirect for $currentMethod " +
                                        "from ${currentUri.host}:$currentPort to ${nextUri.host}:$nextPort; retry the original URL",
                                )
                            }
                            // preserve currentMethod/currentBody/currentContentType
                        } else if (hopResult.status == 303) {
                            currentMethod = "GET"
                            currentBody = null
                            currentContentType = null
                        }
                        currentUri = nextUri
                        redirects++
                    }
                }
            }
            finalResponse
        } catch (t: Throwable) {
            if (!queuedHookFired && t !is CancellationException) {
                queuedHookFired = true
                onQueued?.invoke()
            }
            throw t
        }
    }

    private sealed class HopResult {
        class Final(val response: HttpResponse) : HopResult()
        class Redirect(val status: Int, val location: String) : HopResult()
    }

    companion object {
        const val DEFAULT_CONNECT_WRITE_TIMEOUT_MS: Int = 10_000
        const val DEFAULT_MAX_REQUESTS_PER_HOST: Int = 5
        const val DEFAULT_MAX_REQUESTS: Int = 64
        private const val MAX_REDIRECTS: Int = 5
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

        fun isSameOrigin(currentUri: URI, nextUri: URI): Boolean {
            val currentScheme = currentUri.scheme?.lowercase() ?: return false
            val nextScheme = nextUri.scheme?.lowercase() ?: return false
            val currentHost = currentUri.host?.lowercase() ?: return false
            val nextHost = nextUri.host?.lowercase() ?: return false
            return currentScheme == nextScheme &&
                currentHost == nextHost &&
                EndpointPolicy.effectivePort(currentUri) == EndpointPolicy.effectivePort(nextUri)
        }

        private const val SAN_DNS_NAME = 2
        private const val SAN_IP_ADDRESS = 7

        internal fun matchesCertificateSan(cert: X509Certificate, hostname: String): Boolean {
            val cleanHost = hostname.trim().removeSurrounding("[", "]")
            if (cleanHost.isEmpty()) return false
            val sans = runCatching { cert.subjectAlternativeNames }.getOrNull() ?: return false
            val targetIpBytes = parseIpLiteralBytesOrNull(cleanHost)
            for (entry in sans) {
                if (entry.size < 2) continue
                val type = entry[0] as? Int ?: continue
                val value = entry[1] as? String ?: continue
                if (targetIpBytes != null) {
                    if (type == SAN_IP_ADDRESS) {
                        val sanIpBytes = parseIpLiteralBytesOrNull(value.trim().removeSurrounding("[", "]"))
                        if (sanIpBytes != null && sanIpBytes.contentEquals(targetIpBytes)) {
                            return true
                        }
                    }
                } else if (type == SAN_DNS_NAME && value.equals(cleanHost, ignoreCase = true)) {
                    return true
                }
            }
            return false
        }

        private fun parseIpLiteralBytesOrNull(cleanHost: String): ByteArray? {
            if (cleanHost.isEmpty()) return null
            if (':' in cleanHost) {
                // Only pass strictly numeric IPv6 syntax to InetAddress.getByName so DNS is never queried.
                if (!cleanHost.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                    return null
                }
                return runCatching { java.net.InetAddress.getByName(cleanHost).address }.getOrNull()
            }
            val parts = cleanHost.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0 until 4) {
                val p = parts[i]
                if (p.isEmpty() || !p.all(Char::isDigit)) return null
                val octet = p.toIntOrNull() ?: return null
                if (octet !in 0..255) return null
                bytes[i] = octet.toByte()
            }
            return bytes
        }
    }
}

private val httpPoolEvictionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun isAndroidMainThread(): Boolean {
    val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return false
    val currentLooper = runCatching { Looper.myLooper() }.getOrNull()
    return currentLooper === mainLooper
}

/**
 * Evicts idle connections from [pool], offloading to [ioDispatcher] when invoked on the Android
 * main thread so `Socket.close()` inside `ConnectionPool.evictAll()` cannot trigger
 * `NetworkOnMainThreadException` during `Application.onTrimMemory()` / `onLowMemory()`.
 */
internal fun evictConnectionPoolOffMainThread(
    pool: ConnectionPool,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    if (isAndroidMainThread()) {
        val _ = httpPoolEvictionScope.launch(ioDispatcher) {
            val _ = runCatching { pool.evictAll() }
        }
    } else {
        val _ = runCatching { pool.evictAll() }
    }
}

internal suspend fun awaitPendingHttpPoolEvictionsForTesting() {
    val job = httpPoolEvictionScope.coroutineContext[kotlinx.coroutines.Job] ?: return
    for (child in job.children.toList()) {
        child.join()
    }
}
