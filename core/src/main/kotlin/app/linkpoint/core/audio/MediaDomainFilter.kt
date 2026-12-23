package app.linkpoint.core.audio

import app.linkpoint.core.net.EndpointPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.Locale

/** Source surface that triggered a media domain filter evaluation or prompt. */
enum class MediaFilterSource {
    PARCEL_MUSIC,
    PARCEL_MEDIA,
    SHARED_MEDIA,
}

/** Resident's decision in response to an unknown-host media filter prompt. */
enum class MediaDomainDecision {
    ALLOW_ONCE,
    ALWAYS_ALLOW,
    DENY_ONCE,
    ALWAYS_BLOCK,
}

/** Result of evaluating a candidate media URL against SSRF rules and user domain lists. */
enum class MediaDomainEvaluation {
    /** URL passed SSRF checks and is permitted (filter off, or matched allow rule). */
    ALLOWED,

    /** URL matched a persistent block rule or session deny rule. */
    BLOCKED,

    /** Filter is active and host is not in any allow or block list; resident consent required. */
    PROMPT_REQUIRED,

    /** URL failed syntactic/SSRF validation (private/loopback/invalid host/unsupported scheme). */
    INVALID_HOST,
}

/**
 * Pure-Kotlin hostname normalization and domain-suffix policy evaluator for Firestorm-parity
 * media filtering.
 *
 * Existing SSRF and public-only host protections ([StreamUrlResolver.isPlayableHttpUrl] and
 * [EndpointPolicy.isParcelMediaUrlAllowed]) always take precedence over user allowlists so an
 * allowed domain can never reach loopback, link-local, or private IP targets.
 */
object MediaDomainPolicy {
    private const val MAX_HOST_LENGTH = 253
    private const val MAX_LABEL_LENGTH = 63
    private val hostLabelRegex = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")
    private val ipv4Regex = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

    /**
     * Normalizes a user-entered domain/host or full URL to a canonical lowercase hostname without
     * trailing dots, brackets, or port numbers. Returns `null` if the host is invalid or targets
     * a disallowed local/private/non-public address.
     */
    fun normalizeHost(rawHostOrUrl: String): String? {
        val trimmed = rawHostOrUrl.trim()
        if (trimmed.isEmpty()) return null

        val extracted = if (trimmed.contains("://")) {
            extractRawHostFromUrl(trimmed) ?: return null
        } else {
            val withoutPath = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
            if (withoutPath.contains('@') || withoutPath.any { it.isWhitespace() }) return null
            if (withoutPath.startsWith("[")) {
                val closeIdx = withoutPath.indexOf(']')
                if (closeIdx <= 1) return null
                val trailing = withoutPath.substring(closeIdx + 1)
                if (trailing.isNotEmpty() && !trailing.startsWith(":")) return null
                withoutPath.substring(1, closeIdx)
            } else {
                val firstColon = withoutPath.indexOf(':')
                val lastColon = withoutPath.lastIndexOf(':')
                if (firstColon != -1 && firstColon == lastColon) {
                    // host:port
                    withoutPath.substring(0, firstColon)
                } else {
                    // Bare IPv6 literal or bare hostname
                    withoutPath
                }
            }
        }

        val normalized = extracted
            .trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
            .lowercase(Locale.ROOT)

        if (normalized.isEmpty() || normalized.length > MAX_HOST_LENGTH) return null
        if (StreamUrlResolver.isDisallowedHostname(normalized)) return null

        if (normalized.contains(':')) {
            // IPv6 literal: validate public address via StreamUrlResolver
            val probeUrl = "http://[$normalized]/"
            return if (StreamUrlResolver.isPlayableHttpUrl(probeUrl) &&
                EndpointPolicy.isParcelMediaUrlAllowed(probeUrl)
            ) {
                normalized
            } else {
                null
            }
        }

        if (ipv4Regex.matches(normalized)) {
            val probeUrl = "http://$normalized/"
            return if (StreamUrlResolver.isPlayableHttpUrl(probeUrl) &&
                EndpointPolicy.isParcelMediaUrlAllowed(probeUrl)
            ) {
                normalized
            } else {
                null
            }
        }

        if (normalized.startsWith(".") || normalized.contains("..")) return null
        val labels = normalized.split('.')
        if (labels.any { it.isEmpty() || it.length > MAX_LABEL_LENGTH || !hostLabelRegex.matches(it) }) {
            return null
        }
        // Reject single-label hostnames (e.g. intranet names) without a dot, matching public DNS scope.
        if (labels.size < 2) return null

        val probeUrl = "https://$normalized/"
        if (!StreamUrlResolver.isPlayableHttpUrl(probeUrl) ||
            !EndpointPolicy.isParcelMediaUrlAllowed(probeUrl)
        ) {
            return null
        }
        return normalized
    }

    /** Extracts and normalizes the host from an HTTP(S) [url], or returns `null` if invalid/disallowed. */
    fun extractNormalizedHost(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val rawHost = extractRawHostFromUrl(trimmed) ?: return null
        return normalizeHost(rawHost)
    }

    private fun extractRawHostFromUrl(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return@runCatching null
        if (uri.rawUserInfo != null || uri.userInfo != null) return@runCatching null
        uri.host?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Returns true when [normalizedHost] matches [normalizedRule] either identically or as a
     * subdomain of [normalizedRule]. IP literals only match identically.
     */
    fun matchesDomainRule(normalizedHost: String, normalizedRule: String): Boolean {
        if (normalizedHost.isEmpty() || normalizedRule.isEmpty()) return false
        if (normalizedHost == normalizedRule) return true
        if (normalizedHost.contains(':') || ipv4Regex.matches(normalizedHost)) return false
        if (normalizedRule.contains(':') || ipv4Regex.matches(normalizedRule)) return false
        return normalizedHost.endsWith(".$normalizedRule")
    }

    /**
     * Evaluates [url] against SSRF protections first, and when [filterEnabled] is true, against
     * the resident's persistent and session allow/block domain sets.
     *
     * When multiple rules match (e.g. a parent domain and a more specific subdomain), the most
     * specific (longest) matching rule wins, with block taking precedence on equal specificity.
     */
    fun evaluate(
        url: String,
        filterEnabled: Boolean,
        allowedDomains: Set<String>,
        blockedDomains: Set<String>,
        sessionAllowedDomains: Set<String> = emptySet(),
        sessionDeniedDomains: Set<String> = emptySet(),
    ): MediaDomainEvaluation {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return MediaDomainEvaluation.INVALID_HOST
        if (!StreamUrlResolver.isPlayableHttpUrl(trimmed) ||
            !EndpointPolicy.isParcelMediaUrlAllowed(trimmed)
        ) {
            return MediaDomainEvaluation.INVALID_HOST
        }
        val host = extractNormalizedHost(trimmed) ?: return MediaDomainEvaluation.INVALID_HOST
        if (!filterEnabled) return MediaDomainEvaluation.ALLOWED

        val bestBlockLen = maxOf(
            longestMatchingRuleLength(host, blockedDomains),
            longestMatchingRuleLength(host, sessionDeniedDomains),
        )
        val bestAllowLen = maxOf(
            longestMatchingRuleLength(host, allowedDomains),
            longestMatchingRuleLength(host, sessionAllowedDomains),
        )

        return when {
            bestBlockLen == 0 && bestAllowLen == 0 -> MediaDomainEvaluation.PROMPT_REQUIRED
            bestBlockLen >= bestAllowLen -> MediaDomainEvaluation.BLOCKED
            else -> MediaDomainEvaluation.ALLOWED
        }
    }

    private fun longestMatchingRuleLength(normalizedHost: String, rules: Set<String>): Int {
        var best = 0
        for (rule in rules) {
            if (rule.length > best && matchesDomainRule(normalizedHost, rule)) {
                best = rule.length
            }
        }
        return best
    }
}

/** Persisted per-account media domain allowlist and blocklist. */
data class MediaFilterRules(
    val allowedDomains: List<String> = emptyList(),
    val blockedDomains: List<String> = emptyList(),
) {
    companion object {
        val EMPTY = MediaFilterRules()
    }
}

/** Pure-Kotlin JSON codec for persisting per-account [MediaFilterRules]. */
object MediaFilterRulesCodec {
    const val MAX_DOMAINS = 2_000
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class WireRules(
        val allowed: List<String> = emptyList(),
        val blocked: List<String> = emptyList(),
    )

    fun encode(rules: MediaFilterRules): String {
        val normalized = normalizeRules(rules)
        return json.encodeToString(
            WireRules.serializer(),
            WireRules(allowed = normalized.allowedDomains, blocked = normalized.blockedDomains),
        )
    }

    fun decode(raw: String?): MediaFilterRules {
        if (raw.isNullOrBlank()) return MediaFilterRules.EMPTY
        return runCatching {
            val wire = json.decodeFromString(WireRules.serializer(), raw)
            normalizeRules(MediaFilterRules(allowedDomains = wire.allowed, blockedDomains = wire.blocked))
        }.getOrDefault(MediaFilterRules.EMPTY)
    }

    internal fun normalizeRules(rules: MediaFilterRules): MediaFilterRules {
        val blocked = rules.blockedDomains
            .mapNotNull { MediaDomainPolicy.normalizeHost(it) }
            .distinct()
            .sorted()
            .take(MAX_DOMAINS)
        val blockedSet = blocked.toHashSet()
        val allowed = rules.allowedDomains
            .mapNotNull { MediaDomainPolicy.normalizeHost(it) }
            .distinct()
            .filterNot { it in blockedSet }
            .sorted()
            .take(MAX_DOMAINS)
        return MediaFilterRules(allowedDomains = allowed, blockedDomains = blocked)
    }
}

/** Pending resident consent prompt for an unlisted media domain. */
data class MediaFilterPromptRequest(
    val domain: String,
    val url: String,
    val source: MediaFilterSource,
    val parcelKey: String? = null,
)

/** Immutable reactive snapshot of [MediaDomainFilterStore] state. */
data class MediaFilterSnapshot(
    val allowedDomains: List<String> = emptyList(),
    val blockedDomains: List<String> = emptyList(),
    val sessionAllowedDomains: Set<String> = emptySet(),
    val sessionDeniedDomains: Set<String> = emptySet(),
    val pendingPrompts: List<MediaFilterPromptRequest> = emptyList(),
) {
    val allowedSet: Set<String> = if (allowedDomains.isEmpty()) emptySet() else allowedDomains.toHashSet()
    val blockedSet: Set<String> = if (blockedDomains.isEmpty()) emptySet() else blockedDomains.toHashSet()
    val activePrompt: MediaFilterPromptRequest? get() = pendingPrompts.firstOrNull()
    val hasSessionDecisions: Boolean get() = sessionAllowedDomains.isNotEmpty() || sessionDeniedDomains.isNotEmpty()

    fun toPersistentRules(): MediaFilterRules = MediaFilterRules(
        allowedDomains = allowedDomains,
        blockedDomains = blockedDomains,
    )

    companion object {
        val EMPTY = MediaFilterSnapshot()
    }
}

/**
 * Thread-safe per-account store for media domain allow/block lists, session-only decisions,
 * and deduplicated unknown-host consent prompts with parcel-change expiry.
 */
class MediaDomainFilterStore(
    initialRules: MediaFilterRules = MediaFilterRules.EMPTY,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(
        MediaFilterRulesCodec.normalizeRules(initialRules).let { norm ->
            MediaFilterSnapshot(
                allowedDomains = norm.allowedDomains,
                blockedDomains = norm.blockedDomains,
            )
        },
    )
    val state: StateFlow<MediaFilterSnapshot> = _state.asStateFlow()

    /** Replaces the persistent domain lists (e.g. on account login/switch). */
    fun loadPermanent(
        rules: MediaFilterRules,
        clearSession: Boolean = true,
    ) {
        val norm = MediaFilterRulesCodec.normalizeRules(rules)
        synchronized(lock) {
            val cur = _state.value
            _state.value = if (clearSession) {
                MediaFilterSnapshot(
                    allowedDomains = norm.allowedDomains,
                    blockedDomains = norm.blockedDomains,
                )
            } else {
                cur.copy(
                    allowedDomains = norm.allowedDomains,
                    blockedDomains = norm.blockedDomains,
                )
            }
        }
    }

    /** Evaluates [url] using current persistent and session rules. */
    fun evaluateUrl(url: String, filterEnabled: Boolean): MediaDomainEvaluation {
        val snap = _state.value
        return MediaDomainPolicy.evaluate(
            url = url,
            filterEnabled = filterEnabled,
            allowedDomains = snap.allowedSet,
            blockedDomains = snap.blockedSet,
            sessionAllowedDomains = snap.sessionAllowedDomains,
            sessionDeniedDomains = snap.sessionDeniedDomains,
        )
    }

    /**
     * Queues a consent prompt for [url]'s normalized domain if not already queued.
     * Deduplicates by normalized domain so repeated parcel updates do not stack duplicate dialogs.
     */
    fun requestPrompt(
        url: String,
        source: MediaFilterSource,
        parcelKey: String? = null,
    ): MediaFilterPromptRequest? {
        val normalized = MediaDomainPolicy.extractNormalizedHost(url) ?: return null
        synchronized(lock) {
            val cur = _state.value
            val existing = cur.pendingPrompts.firstOrNull { it.domain == normalized }
            if (existing != null) return existing
            val req = MediaFilterPromptRequest(
                domain = normalized,
                url = url.trim(),
                source = source,
                parcelKey = parcelKey,
            )
            _state.value = cur.copy(pendingPrompts = cur.pendingPrompts + req)
            return req
        }
    }

    /**
     * Applies [decision] for [domain], dismisses any pending prompt for that domain, and returns
     * updated [MediaFilterRules] when persistence is required (`ALWAYS_ALLOW` or `ALWAYS_BLOCK`),
     * or `null` for session-only decisions.
     */
    fun resolvePrompt(
        domain: String,
        decision: MediaDomainDecision,
    ): MediaFilterRules? {
        val normalized = MediaDomainPolicy.normalizeHost(domain) ?: return null
        synchronized(lock) {
            val cur = _state.value
            val remainingPrompts = cur.pendingPrompts.filterNot { it.domain == normalized }
            return when (decision) {
                MediaDomainDecision.ALLOW_ONCE -> {
                    _state.value = cur.copy(
                        sessionAllowedDomains = cur.sessionAllowedDomains + normalized,
                        sessionDeniedDomains = cur.sessionDeniedDomains - normalized,
                        pendingPrompts = remainingPrompts,
                    )
                    null
                }

                MediaDomainDecision.DENY_ONCE -> {
                    _state.value = cur.copy(
                        sessionDeniedDomains = cur.sessionDeniedDomains + normalized,
                        sessionAllowedDomains = cur.sessionAllowedDomains - normalized,
                        pendingPrompts = remainingPrompts,
                    )
                    null
                }

                MediaDomainDecision.ALWAYS_ALLOW -> {
                    val nextAllowed = (cur.allowedDomains + normalized).distinct().sorted()
                        .take(MediaFilterRulesCodec.MAX_DOMAINS)
                    val nextBlocked = cur.blockedDomains.filterNot { it == normalized }
                    val next = cur.copy(
                        allowedDomains = nextAllowed,
                        blockedDomains = nextBlocked,
                        sessionDeniedDomains = cur.sessionDeniedDomains - normalized,
                        pendingPrompts = remainingPrompts,
                    )
                    _state.value = next
                    next.toPersistentRules()
                }

                MediaDomainDecision.ALWAYS_BLOCK -> {
                    val nextBlocked = (cur.blockedDomains + normalized).distinct().sorted()
                        .take(MediaFilterRulesCodec.MAX_DOMAINS)
                    val nextAllowed = cur.allowedDomains.filterNot { it == normalized }
                    val next = cur.copy(
                        allowedDomains = nextAllowed,
                        blockedDomains = nextBlocked,
                        sessionAllowedDomains = cur.sessionAllowedDomains - normalized,
                        pendingPrompts = remainingPrompts,
                    )
                    _state.value = next
                    next.toPersistentRules()
                }
            }
        }
    }

    /** Manually adds a domain to the persistent allowlist, returning updated rules if valid. */
    fun addAllowedDomain(rawInput: String): MediaFilterRules? {
        val normalized = MediaDomainPolicy.normalizeHost(rawInput) ?: return null
        return resolvePrompt(normalized, MediaDomainDecision.ALWAYS_ALLOW)
    }

    /** Manually adds a domain to the persistent blocklist, returning updated rules if valid. */
    fun addBlockedDomain(rawInput: String): MediaFilterRules? {
        val normalized = MediaDomainPolicy.normalizeHost(rawInput) ?: return null
        return resolvePrompt(normalized, MediaDomainDecision.ALWAYS_BLOCK)
    }

    /** Removes a domain from the persistent allowlist, returning updated rules if changed. */
    fun removeAllowedDomain(domain: String): MediaFilterRules? {
        val normalized = MediaDomainPolicy.normalizeHost(domain) ?: domain.trim().lowercase(Locale.ROOT)
        synchronized(lock) {
            val cur = _state.value
            if (normalized !in cur.allowedSet) return null
            val next = cur.copy(allowedDomains = cur.allowedDomains.filterNot { it == normalized })
            _state.value = next
            return next.toPersistentRules()
        }
    }

    /** Removes a domain from the persistent blocklist, returning updated rules if changed. */
    fun removeBlockedDomain(domain: String): MediaFilterRules? {
        val normalized = MediaDomainPolicy.normalizeHost(domain) ?: domain.trim().lowercase(Locale.ROOT)
        synchronized(lock) {
            val cur = _state.value
            if (normalized !in cur.blockedSet) return null
            val next = cur.copy(blockedDomains = cur.blockedDomains.filterNot { it == normalized })
            _state.value = next
            return next.toPersistentRules()
        }
    }

    /** Clears all session-only Allow Once / Deny Once decisions and queued prompts. */
    fun clearSessionDecisions() {
        synchronized(lock) {
            val cur = _state.value
            if (!cur.hasSessionDecisions && cur.pendingPrompts.isEmpty()) return
            _state.value = cur.copy(
                sessionAllowedDomains = emptySet(),
                sessionDeniedDomains = emptySet(),
                pendingPrompts = emptyList(),
            )
        }
    }

    /** Clears all persistent domain rules, session-only decisions, and queued prompts. */
    fun clearAll() {
        synchronized(lock) {
            val cur = _state.value
            if (cur == MediaFilterSnapshot.EMPTY) return
            _state.value = MediaFilterSnapshot.EMPTY
        }
    }

    /**
     * Expires stale parcel-scoped prompts whose [MediaFilterPromptRequest.parcelKey] no longer
     * matches [currentParcelKey] (e.g. after teleporting to another parcel or disconnecting).
     */
    fun expireParcelPrompts(currentParcelKey: String?) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.pendingPrompts.isEmpty()) return
            val filtered = cur.pendingPrompts.filter { prompt ->
                prompt.parcelKey == null || (currentParcelKey != null && prompt.parcelKey == currentParcelKey)
            }
            if (filtered.size != cur.pendingPrompts.size) {
                _state.value = cur.copy(pendingPrompts = filtered)
            }
        }
    }
}
