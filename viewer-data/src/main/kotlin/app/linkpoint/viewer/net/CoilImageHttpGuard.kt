package app.linkpoint.viewer.net

import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.net.EndpointPolicy
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Dedicated HTTPS-first HTTP guard for Coil web images and map tiles (`StreamingCacheController`).
 *
 * Unlike [ParcelMediaHttpGuard] (which permits cleartext HTTP on arbitrary public hosts for legacy
 * SHOUTcast/Icecast parcel streams), this guard enforces:
 * - HTTPS-only by default with [ConnectionSpec.MODERN_TLS].
 * - Public-only host, DNS, and connected peer-IP validation (blocking loopback, RFC 1918,
 *   link-local/metadata, CGNAT, ULA, multicast, and `*.local` targets).
 * - Unconditional blocking of `https://` -> `http://` redirect downgrades.
 * - Unconditional blocking of cleartext `http://` to known HTTPS-only grid and GitHub domains.
 * - An explicit, narrow [ImageHostPolicy] hook for local (`LocalGrid`) or custom OpenSim map tile
 *   hosts when the active grid requires them.
 */
object CoilImageHttpGuard {

    /**
     * Known HTTPS-only grid and update domains matching `network_security_config.xml`.
     * Cleartext `http://` is never permitted to these domains or any of their subdomains.
     */
    val HTTPS_ONLY_DOMAINS: Set<String> = setOf(
        "lindenlab.com",
        "secondlife.com",
        "secondlife.io",
        "secondlifegrid.net",
        "osgrid.org",
        "kitely.com",
        "github.com",
        "api.github.com",
        "githubusercontent.com",
    )

    /**
     * Narrow policy hook governing when the Coil image client may permit cleartext HTTP or
     * local/private IP resolution for an explicitly configured local or OpenSim map tile host.
     *
     * By default ([STRICT_HTTPS_PUBLIC_ONLY]), only `https://` requests to public hosts are
     * permitted. Even when hosts are explicitly scoped here, cleartext HTTP to
     * [HTTPS_ONLY_DOMAINS] and `https://` -> `http://` downgrades remain unconditionally blocked.
     */
    data class ImageHostPolicy(
        val cleartextTileHosts: Set<String> = emptySet(),
        val localTileHosts: Set<String> = emptySet(),
    ) {
        val normalizedCleartextTileHosts: Set<String> = cleartextTileHosts
            .mapNotNull(::normalizeHost)
            .filterNot(::isHttpsOnlyDomain)
            .toSet()

        val normalizedLocalTileHosts: Set<String> = localTileHosts
            .mapNotNull(::normalizeHost)
            .toSet()

        companion object {
            /** Default strict policy: HTTPS-only with public-only DNS/IP validation. */
            val STRICT_HTTPS_PUBLIC_ONLY: ImageHostPolicy = ImageHostPolicy()

            /**
             * Derives a narrow [ImageHostPolicy] from the active grid's advertised [mapServerUrl]
             * and [endpointPolicy].
             *
             * - Local/private IP resolution is scoped ONLY to the exact map server host when
             *   [endpointPolicy].allowsLocal is true and [mapServerUrl] targets an explicit local
             *   URL.
             * - Cleartext HTTP is scoped ONLY to the exact map server host when [mapServerUrl]
             *   uses `http://`, is NOT in [HTTPS_ONLY_DOMAINS], and either is an allowed local
             *   host or passes public-only literal validation.
             */
            fun forMapServerUrl(
                mapServerUrl: String?,
                endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            ): ImageHostPolicy {
                val trimmed = mapServerUrl?.trim().orEmpty()
                if (trimmed.isEmpty()) return STRICT_HTTPS_PUBLIC_ONLY
                val uri = runCatching { EndpointPolicy.parseHttpUri(trimmed) }.getOrNull()
                    ?: return STRICT_HTTPS_PUBLIC_ONLY
                val host = normalizeHost(uri.host) ?: return STRICT_HTTPS_PUBLIC_ONLY
                val isExplicitLocal = EndpointPolicy.isExplicitLocalUrl(uri.toASCIIString())
                val allowLocalForHost = endpointPolicy.allowsLocal && isExplicitLocal
                val localHosts = if (allowLocalForHost) setOf(host) else emptySet()
                val isHttp = uri.scheme.equals("http", ignoreCase = true)
                val isPublicLiteralOk = runCatching { EndpointPolicy.PUBLIC_ONLY.validateHostLiteral(host) }.isSuccess &&
                    !StreamUrlResolver.isDisallowedHostname(host)
                val cleartextHosts = if (isHttp && !isHttpsOnlyDomain(host) && (allowLocalForHost || isPublicLiteralOk)) {
                    setOf(host)
                } else {
                    emptySet()
                }
                if (cleartextHosts.isEmpty() && localHosts.isEmpty()) {
                    return STRICT_HTTPS_PUBLIC_ONLY
                }
                return ImageHostPolicy(
                    cleartextTileHosts = cleartextHosts,
                    localTileHosts = localHosts,
                )
            }
        }
    }

    /** True when [rawHost] matches any domain in [HTTPS_ONLY_DOMAINS] or one of its subdomains. */
    fun isHttpsOnlyDomain(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        return HTTPS_ONLY_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
    }

    internal fun normalizeHost(rawHost: String?): String? = rawHost
        ?.trim()
        ?.lowercase()
        ?.removeSurrounding("[", "]")
        ?.trimEnd('.')
        ?.takeIf { it.isNotEmpty() }

    /**
     * [Dns] wrapper that enforces public-only resolution for all hosts except those explicitly
     * scoped in [policy].normalizedLocalTileHosts.
     */
    class ImagePolicyDns(
        private val policy: ImageHostPolicy = ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
        private val delegate: Dns = Dns.SYSTEM,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val normalized = normalizeHost(hostname)
                ?: throw UnknownHostException("Blocked empty image host")
            val allowLocal = normalized in policy.normalizedLocalTileHosts
            if (!allowLocal && StreamUrlResolver.isDisallowedHostname(normalized)) {
                throw UnknownHostException("Blocked non-public image host: $hostname")
            }
            val resolved = delegate.lookup(hostname)
            if (resolved.isEmpty()) {
                throw UnknownHostException("No DNS addresses resolved for $hostname")
            }
            if (!allowLocal) {
                val blocked = resolved.firstOrNull { !StreamUrlResolver.isPublicAddress(it) }
                if (blocked != null) {
                    throw UnknownHostException("Blocked non-public image address for $hostname")
                }
            }
            return resolved
        }
    }

    /**
     * True when [url] is allowed under [policy]:
     * - Must be a valid `http(s)` URL with no userinfo.
     * - `http://` is rejected unless the host is explicitly in [policy].normalizedCleartextTileHosts
     *   and never in [HTTPS_ONLY_DOMAINS].
     * - Non-public hostnames and IP literals are rejected unless the host is explicitly in
     *   [policy].normalizedLocalTileHosts.
     */
    fun isAllowedImageUrl(
        url: String,
        policy: ImageHostPolicy = ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
    ): Boolean {
        val uri = runCatching { EndpointPolicy.parseHttpUri(url) }.getOrNull() ?: return false
        val host = normalizeHost(uri.host) ?: return false
        val scheme = uri.scheme.lowercase()
        if (scheme == "http") {
            if (isHttpsOnlyDomain(host) || host !in policy.normalizedCleartextTileHosts) {
                return false
            }
        } else if (scheme != "https") {
            return false
        }
        if (host in policy.normalizedLocalTileHosts) {
            return true
        }
        return StreamUrlResolver.isPlayableHttpUrl(url) &&
            runCatching { EndpointPolicy.PUBLIC_ONLY.validateHostLiteral(host) }.isSuccess
    }

    /**
     * True when a redirect from [fromScheme] to [targetUrl] is permitted under [policy].
     * `https://` -> `http://` downgrades are unconditionally rejected even if [targetUrl] targets
     * a host in [policy].normalizedCleartextTileHosts.
     */
    fun isAllowedImageRedirect(
        fromScheme: String,
        targetUrl: String,
        policy: ImageHostPolicy = ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
    ): Boolean {
        val targetScheme = targetUrl.substringBefore("://", "").lowercase()
        if (fromScheme.equals("https", ignoreCase = true) && targetScheme != "https") {
            return false
        }
        return isAllowedImageUrl(targetUrl, policy)
    }

    /**
     * Builds an [OkHttpClient.Builder] for Coil image/tile loading with [ConnectionSpec.MODERN_TLS],
     * public-only DNS/IP validation, HTTPS-first enforcement, and no HTTPS-to-HTTP redirects.
     */
    fun newImageOkHttpClientBuilder(
        policy: ImageHostPolicy = ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
        dnsDelegate: Dns = Dns.SYSTEM,
    ): OkHttpClient.Builder {
        val hasCleartextAllowance = policy.normalizedCleartextTileHosts.isNotEmpty()
        val connectionSpecs = if (hasCleartextAllowance) {
            listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)
        } else {
            listOf(ConnectionSpec.MODERN_TLS)
        }
        val requestGuardInterceptor = Interceptor { chain ->
            val request = chain.request()
            if (!isAllowedImageUrl(request.url.toString(), policy)) {
                throw BlockedMediaTargetException("Blocked disallowed image URL: ${request.url.scheme}://${request.url.host}")
            }
            chain.proceed(request)
        }
        val redirectGuardNetworkInterceptor = Interceptor { chain ->
            val request = chain.request()
            if (!isAllowedImageUrl(request.url.toString(), policy)) {
                throw BlockedMediaTargetException("Blocked disallowed image URL: ${request.url.scheme}://${request.url.host}")
            }
            val host = normalizeHost(request.url.host)
            val allowLocal = host != null && host in policy.normalizedLocalTileHosts
            val peerAddress = chain.connection()?.route()?.socketAddress?.address
            if (!allowLocal && peerAddress != null && !StreamUrlResolver.isPublicAddress(peerAddress)) {
                throw BlockedMediaTargetException("Blocked connection to non-public image address")
            }
            val response: Response = chain.proceed(request)
            if (response.isRedirect) {
                val location = response.header("Location")
                if (location != null) {
                    val resolved = request.url.resolve(location)
                    if (resolved == null ||
                        !isAllowedImageRedirect(request.url.scheme, resolved.toString(), policy)
                    ) {
                        response.close()
                        throw BlockedMediaTargetException("Blocked redirect to disallowed image URL")
                    }
                }
            }
            response
        }
        return OkHttpClient.Builder()
            .connectionSpecs(connectionSpecs)
            .dns(ImagePolicyDns(policy = policy, delegate = dnsDelegate))
            .addInterceptor(requestGuardInterceptor)
            .addNetworkInterceptor(redirectGuardNetworkInterceptor)
            .followRedirects(true)
            .followSslRedirects(hasCleartextAllowance)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
    }
}
