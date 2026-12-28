package app.linkpoint.viewer.media

import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainPolicy
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.viewer.net.BlockedMediaTargetException
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.net.UnknownHostException

/** Reason why a candidate media URL was rejected before Google Cast dispatch. */
enum class PreCastRejectionReason {
    INVALID_OR_NON_PUBLIC_URL,
    DOMAIN_BLOCKED,
    DOMAIN_PROMPT_REQUIRED,
    DISALLOWED_REDIRECT,
    NETWORK_OR_HTTP_ERROR,
}

/** Result of validating and resolving a parcel or shared-media URL prior to Cast handoff. */
sealed class PreCastValidationResult {
    data class Allowed(
        val resolvedUrl: String,
        val mimeType: String? = null,
        val isHls: Boolean = false,
        val title: String? = null,
    ) : PreCastValidationResult()

    data class Rejected(
        val reason: PreCastRejectionReason,
        val domain: String? = null,
        val detail: String? = null,
    ) : PreCastValidationResult()
}

/**
 * Pre-cast URL validator that resolves playlists (`.pls`/`.m3u`/`.xspf`) and HTTP redirects
 * through [ParcelMediaHttpGuard] (`newMediaOkHttpClientBuilder`, `isAllowedParcelMediaUrl`,
 * `isAllowedParcelMediaRedirect`, `PublicOnlyDns`) and [MediaDomainPolicy] before any URL is
 * passed to `CastPlayer.setMediaItem`.
 *
 * Scoped strictly to parcel media and Media-on-a-Prim Cast handoffs; never touches Second Life
 * or OpenSim capability URLs.
 */
class PreCastUrlValidator(
    dnsDelegate: Dns = Dns.SYSTEM,
    okHttpClientOverride: OkHttpClient? = null,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val maxRedirectHops: Int = DEFAULT_MAX_REDIRECT_HOPS,
    private val defaultDomainFilterEvaluator: ((String) -> MediaDomainEvaluation)? = null,
    private val maxRequests: Int = DEFAULT_MAX_REQUESTS,
    private val maxPlaylistDepth: Int = DEFAULT_MAX_PLAYLIST_DEPTH,
    private val maxPlaylistEntries: Int = DEFAULT_MAX_PLAYLIST_ENTRIES,
) {
    private data class QueuedCandidate(
        val url: String,
        val playlistDepth: Int,
    )
    private val httpClient: OkHttpClient = (
        okHttpClientOverride?.newBuilder()
            ?: ParcelMediaHttpGuard.newMediaOkHttpClientBuilder(dnsDelegate)
        )
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Validates [rawUrl], unpacks playlists if needed, and follows allowed public HTTP redirects
     * until a playable public endpoint is confirmed. Never returns [PreCastValidationResult.Allowed]
     * for non-public IPs, private hosts, disallowed redirects, or blocked domains.
     */
    fun validate(
        rawUrl: String,
        domainFilterEvaluator: ((String) -> MediaDomainEvaluation)? = defaultDomainFilterEvaluator,
    ): PreCastValidationResult {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isEmpty() || !ParcelMediaHttpGuard.isAllowedParcelMediaUrl(cleanUrl)) {
            return PreCastValidationResult.Rejected(
                reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                domain = MediaDomainPolicy.extractNormalizedHost(cleanUrl),
            )
        }
        evaluateDomain(cleanUrl, domainFilterEvaluator)?.let { return it }

        val queue = ArrayDeque<QueuedCandidate>()
        queue.addLast(QueuedCandidate(url = cleanUrl, playlistDepth = 0))
        val visited = HashSet<String>()
        val discovered = hashSetOf(cleanUrl)
        fun enqueueFirst(url: String, playlistDepth: Int): Boolean {
            if (url in visited) return true
            if (url !in discovered && discovered.size >= MAX_CANDIDATES) return false
            val _ = discovered.add(url)
            queue.removeAll { it.url == url }
            queue.addFirst(QueuedCandidate(url = url, playlistDepth = playlistDepth))
            return true
        }
        fun candidateLimitRejection() = PreCastValidationResult.Rejected(
            reason = PreCastRejectionReason.NETWORK_OR_HTTP_ERROR,
            detail = "Too many media playlist candidates",
        )
        var redirectHops = 0
        var requestsExecuted = 0
        var discoveredTitle: String? = null
        var lastRejection: PreCastValidationResult.Rejected? = null

        while (queue.isNotEmpty()) {
            val candidate = queue.removeFirst()
            val candidateUrl = candidate.url
            if (!visited.add(candidateUrl)) continue

            if (!ParcelMediaHttpGuard.isAllowedParcelMediaUrl(candidateUrl)) {
                lastRejection = PreCastValidationResult.Rejected(
                    reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                    domain = MediaDomainPolicy.extractNormalizedHost(candidateUrl),
                )
                continue
            }
            val domainRejection = evaluateDomain(candidateUrl, domainFilterEvaluator)
            if (domainRejection != null) {
                if (domainRejection.reason == PreCastRejectionReason.DOMAIN_PROMPT_REQUIRED) {
                    return domainRejection
                }
                lastRejection = domainRejection
                continue
            }

            if (requestsExecuted >= maxRequests) {
                return PreCastValidationResult.Rejected(
                    reason = PreCastRejectionReason.DISALLOWED_REDIRECT,
                    domain = MediaDomainPolicy.extractNormalizedHost(candidateUrl),
                    detail = "Too many validation requests",
                )
            }
            requestsExecuted++

            val req = Request.Builder()
                .url(candidateUrl)
                .header("User-Agent", userAgent)
                .header("Icy-MetaData", "1")
                .build()

            val stepOutcome: PreCastValidationResult? = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    val contentType = (resp.header("Content-Type") ?: resp.body.contentType()?.toString())
                        ?.substringBefore(';')
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    val icyName = resp.header("icy-name")?.trim()?.takeIf { it.isNotEmpty() }
                    if (icyName != null && discoveredTitle == null) {
                        discoveredTitle = icyName
                    }

                    if (resp.isRedirect) {
                        val location = resp.header("Location")
                        val resolved = location?.let { resp.request.url.resolve(it) }
                        val resolvedStr = resolved?.toString()
                        if (resolvedStr == null ||
                            !ParcelMediaHttpGuard.isAllowedParcelMediaRedirect(resp.request.url.scheme, resolvedStr)
                        ) {
                            return@use PreCastValidationResult.Rejected(
                                reason = PreCastRejectionReason.DISALLOWED_REDIRECT,
                                domain = resolvedStr?.let(MediaDomainPolicy::extractNormalizedHost),
                            )
                        }
                        val redirectDomainRejection = evaluateDomain(resolvedStr, domainFilterEvaluator)
                        if (redirectDomainRejection != null) {
                            return@use redirectDomainRejection
                        }
                        if (redirectHops >= maxRedirectHops) {
                            return@use PreCastValidationResult.Rejected(
                                reason = PreCastRejectionReason.DISALLOWED_REDIRECT,
                                detail = "Too many redirects",
                            )
                        }
                        redirectHops++
                        if (!enqueueFirst(resolvedStr, candidate.playlistDepth)) {
                            return@use candidateLimitRejection()
                        }
                        null
                    } else if (!resp.isSuccessful) {
                        lastRejection = PreCastValidationResult.Rejected(
                            reason = PreCastRejectionReason.NETWORK_OR_HTTP_ERROR,
                            detail = "HTTP ${resp.code}",
                        )
                        null
                    } else if (StreamUrlResolver.isHlsUrl(finalUrl) ||
                        contentType.equals("application/vnd.apple.mpegurl", ignoreCase = true) ||
                        contentType.equals("application/x-mpegurl", ignoreCase = true)
                    ) {
                        if (!ParcelMediaHttpGuard.isAllowedParcelMediaUrl(finalUrl)) {
                            PreCastValidationResult.Rejected(
                                reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                                domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                            )
                        } else {
                            evaluateDomain(finalUrl, domainFilterEvaluator) ?: PreCastValidationResult.Allowed(
                                resolvedUrl = finalUrl,
                                mimeType = contentType ?: "application/x-mpegURL",
                                isHls = true,
                                title = discoveredTitle,
                            )
                        }
                    } else if (StreamUrlResolver.looksLikePlaylistUrl(finalUrl) ||
                        StreamUrlResolver.looksLikePlaylistContentType(contentType)
                    ) {
                        val body = readBoundedPlaylistText(resp.body)
                        val parsed = StreamUrlResolver.parsePlaylistBody(body, finalUrl, contentType)
                        if (parsed != null) {
                            if (parsed.playlistTitle != null && discoveredTitle == null) {
                                discoveredTitle = parsed.playlistTitle
                            }
                            // A playlist can point to a separate HLS URL. That target must
                            // receive the same guarded request/DNS check as every other entry.
                            if (parsed.isHls && parsed.streamUrl == finalUrl) {
                                if (!ParcelMediaHttpGuard.isAllowedParcelMediaUrl(finalUrl)) {
                                    PreCastValidationResult.Rejected(
                                        reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                                        domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                                    )
                                } else {
                                    evaluateDomain(finalUrl, domainFilterEvaluator) ?: PreCastValidationResult.Allowed(
                                        resolvedUrl = finalUrl,
                                        mimeType = "application/x-mpegURL",
                                        isHls = true,
                                        title = discoveredTitle,
                                    )
                                }
                            } else {
                                val nextDepth = candidate.playlistDepth + 1
                                if (nextDepth > maxPlaylistDepth) {
                                    PreCastValidationResult.Rejected(
                                        reason = PreCastRejectionReason.DISALLOWED_REDIRECT,
                                        domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                                        detail = "Playlist nesting depth exceeded",
                                    )
                                } else {
                                    val entries = (listOf(parsed.streamUrl) + parsed.fallbackUrls)
                                        .take(maxPlaylistEntries.coerceAtLeast(0))
                                    var enqueuedAny = false
                                    for (entry in entries.asReversed()) {
                                        if (entry !in visited) {
                                            if (!enqueueFirst(entry, nextDepth)) {
                                                return@use candidateLimitRejection()
                                            }
                                            enqueuedAny = true
                                        }
                                    }
                                    if (!enqueuedAny && lastRejection == null) {
                                        lastRejection = PreCastValidationResult.Rejected(
                                            reason = PreCastRejectionReason.DISALLOWED_REDIRECT,
                                            domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                                            detail = "Playlist contains only previously visited URLs",
                                        )
                                    }
                                    null
                                }
                            }
                        } else {
                            PreCastValidationResult.Rejected(
                                reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                                domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                                detail = "Playlist contains no valid public stream URL",
                            )
                        }
                    } else {
                        if (!ParcelMediaHttpGuard.isAllowedParcelMediaUrl(finalUrl)) {
                            PreCastValidationResult.Rejected(
                                reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                                domain = MediaDomainPolicy.extractNormalizedHost(finalUrl),
                            )
                        } else {
                            evaluateDomain(finalUrl, domainFilterEvaluator) ?: PreCastValidationResult.Allowed(
                                resolvedUrl = finalUrl,
                                mimeType = contentType,
                                isHls = false,
                                title = discoveredTitle,
                            )
                        }
                    }
                }
            }.getOrElse { err ->
                val isBlockedTarget = err is BlockedMediaTargetException ||
                    (err is UnknownHostException && err.message?.startsWith("Blocked non-public media") == true)
                lastRejection = PreCastValidationResult.Rejected(
                    reason = if (isBlockedTarget) {
                        PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL
                    } else {
                        PreCastRejectionReason.NETWORK_OR_HTTP_ERROR
                    },
                    domain = MediaDomainPolicy.extractNormalizedHost(candidateUrl),
                    detail = err.message,
                )
                null
            }

            if (stepOutcome != null) {
                return stepOutcome
            }
        }

        return lastRejection ?: PreCastValidationResult.Rejected(
            reason = PreCastRejectionReason.NETWORK_OR_HTTP_ERROR,
            domain = MediaDomainPolicy.extractNormalizedHost(cleanUrl),
        )
    }

    private fun evaluateDomain(
        url: String,
        evaluator: ((String) -> MediaDomainEvaluation)?,
    ): PreCastValidationResult.Rejected? = when (evaluator?.invoke(url)) {
        MediaDomainEvaluation.INVALID_HOST -> PreCastValidationResult.Rejected(
            reason = PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
            domain = MediaDomainPolicy.extractNormalizedHost(url),
        )

        MediaDomainEvaluation.BLOCKED -> PreCastValidationResult.Rejected(
            reason = PreCastRejectionReason.DOMAIN_BLOCKED,
            domain = MediaDomainPolicy.extractNormalizedHost(url),
        )

        MediaDomainEvaluation.PROMPT_REQUIRED -> PreCastValidationResult.Rejected(
            reason = PreCastRejectionReason.DOMAIN_PROMPT_REQUIRED,
            domain = MediaDomainPolicy.extractNormalizedHost(url),
        )

        MediaDomainEvaluation.ALLOWED, null -> null
    }

    private fun readBoundedPlaylistText(body: ResponseBody?): String {
        if (body == null) return ""
        val source = body.source()
        val _ = source.request(MAX_PLAYLIST_BYTES + 1L)
        val buffer = source.buffer
        val bytesToRead = minOf(buffer.size, MAX_PLAYLIST_BYTES.toLong()).toInt()
        if (bytesToRead <= 0) return ""
        return buffer.clone().readUtf8(bytesToRead.toLong())
    }

    companion object {
        private const val DEFAULT_USER_AGENT = "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)"
        private const val DEFAULT_MAX_REDIRECT_HOPS = 5
        private const val MAX_CANDIDATES = 16
        private const val DEFAULT_MAX_REQUESTS = 16
        private const val DEFAULT_MAX_PLAYLIST_DEPTH = 3
        private const val DEFAULT_MAX_PLAYLIST_ENTRIES = 8
        private const val MAX_PLAYLIST_BYTES = 64 * 1024
    }
}
