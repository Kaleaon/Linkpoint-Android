package app.linkpoint.core.net

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/**
 * A failure retrying the same request cannot fix (e.g. the endpoint is gone).
 * [ErrorRecoveryManager] stops after the first attempt for these and does not
 * raise its active-error / bug-report path: a known grid condition is not a crash.
 */
open class PermanentFailureException(message: String) : java.io.IOException(message)

/**
 * The simulator answered 404/410 for a capability URL: that capability set no
 * longer exists server-side (region restart, agent re-established elsewhere, or
 * a duplicate login revoked it). Retrying the same dead URL can never succeed;
 * only a fresh seed (re-login / new region entry) or the sim re-creating the
 * caps at the same seed can restore them.
 */
class CapabilityGoneException(val status: Int, what: String) : PermanentFailureException("$what answered HTTP $status (capability gone)")

/** Capabilities: HTTP endpoints a simulator hands out through its seed capability. */
object Caps {
    const val CAP_PERSISTENT_CHAT_CONVERSATIONS: String = "PersistentChatConversationsRequest"
    const val CAP_PERSISTENT_CHAT_HISTORY: String = "PersistentChatHistoryRequest"

    val WANTED = listOf(
        "EventQueueGet",
        "GetTexture",
        "ViewerAsset",
        "GetMesh",
        "GetMesh2",
        "FetchInventory2",
        "FetchInventoryDescendents2",
        "FetchLib2",
        "FetchLibDescendents2",
        "InventoryAPIv3",
        "ExtEnvironment",
        "ParcelVoiceInfoRequest",
        "ProvisionVoiceAccountRequest",
        "VoiceSignalingRequest",
        "SpatialVoiceModerationRequest",
        "RenderMaterials",
        "ModifyMaterialParams",
        "ObjectMedia",
        "ObjectMediaNavigate",
        "NewFileAgentInventory",
        "MeshUploadFlag",
        "UpdateScriptTask",
        "UpdateScriptAgent",
        "UpdateNotecardTaskInventory",
        "UpdateNotecardAgentInventory",
        "UpdateGestureAgentInventory",
        "ChatSessionRequest",
        CAP_PERSISTENT_CHAT_CONVERSATIONS,
        CAP_PERSISTENT_CHAT_HISTORY,
        "ReadOfflineMsgs",
        "SimulatorFeatures",
        "AgentPreferences",
        "UpdateAgentInformation",
        "GetDisplayNames",
        "SetDisplayName",
        "UpdateAvatarAppearance",
        "FetchInventory2",
        "MapLayer",
        "ServerReleaseNotes",
        "UploadBakedTexture",
        "SendUserReportWithScreenshot",
        "GroupBanList",
        "GetObjectPhysicsData",
        "GetObjectCost",
        "AttachmentResources",
        "LandResources",
        "ParcelPropertiesUpdate",
        "RemoteParcelRequest",
        "UpdateAgentExperiences",
        "GetExperienceInfo",
        "AgentExperiences",
        "RegionExperiences",
        "FindExperienceByName",
        "EstateChangeInfo",
    )

    private val LOCAL_WANTED = listOf(
        "EventQueueGet",
        "GetTexture",
        "ViewerAsset",
        "GetMesh",
        "GetMesh2",
        "FetchInventoryDescendents2",
        "FetchInventory2",
        "FetchLibDescendents2",
        "FetchLib2",
        "SimulatorFeatures",
    )

    private val OPENSIM_EXCLUDED = setOf(
        "InventoryAPIv3",
        "VoiceSignalingRequest",
        "SpatialVoiceModerationRequest",
        "UpdateAgentExperiences",
        "GetExperienceInfo",
        "AgentExperiences",
        "RegionExperiences",
        "FindExperienceByName",
        CAP_PERSISTENT_CHAT_CONVERSATIONS,
        CAP_PERSISTENT_CHAT_HISTORY,
    )

    /**
     * Platform-separated capability request list so LocalGrid and OpenSim grids do not receive
     * Second Life-only capability requests unnecessarily while preserving [WANTED] as the full default.
     */
    fun wantedFor(platform: GridPlatform): List<String> = when (platform) {
        GridPlatform.LOCAL -> LOCAL_WANTED
        GridPlatform.OPENSIM -> WANTED.filterNot { it in OPENSIM_EXCLUDED }
        GridPlatform.SECOND_LIFE, GridPlatform.UNKNOWN -> WANTED
    }

    data class SeedResult(
        val caps: Map<String, String>,
        val simulatorFeatures: Map<String, Any?>? = null,
    )

    // Small fixed-shape capability replies (SetDisplayName, SimulatorFeatures,
    // GetDisplayNames, legacy material) stay tightly capped.
    const val MAX_CAPABILITY_RESPONSE_BYTES: Int = 1 * 1024 * 1024

    // The seed reply embeds the full capability map plus inline
    // SimulatorFeatures, and an EventQueueGet batch scales with queued
    // activity; neither is a small fixed-shape document, and capping either
    // at 1 MiB can break connect/session outright. Still bounded.
    const val MAX_SEED_RESPONSE_BYTES: Int = 8 * 1024 * 1024
    const val MAX_EVENT_QUEUE_RESPONSE_BYTES: Int = 8 * 1024 * 1024

    private fun normalizeHost(host: String): String = host.trim().removeSurrounding("[", "]").lowercase()

    suspend fun fetchWithFeatures(
        http: Http,
        seedUrl: String,
        names: List<String> = WANTED,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        maxResponseBytes: Int = MAX_SEED_RESPONSE_BYTES,
    ): SeedResult {
        val seedUri = endpointPolicy.validateUrl(seedUrl, allowUnresolvedHost = true)
        val hostAllowedCache = HashMap<String, Boolean>()
        hostAllowedCache["${seedUri.scheme.lowercase()}:${normalizeHost(seedUri.host)}"] = true
        val r = http.post(
            seedUrl,
            Llsd.toXml(names).toByteArray(),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
            maxResponseBytes = maxResponseBytes,
        )
        if (r.status == 404 || r.status == 410) throw CapabilityGoneException(r.status, "Seed capability")
        if (!r.ok) throw HttpStatusException(r.status, "Seed capability answered HTTP ${r.status}")
        val map = Llsd.parseXml(r.body).asLlsdMap() ?: return SeedResult(emptyMap(), null)
        val caps = map.mapNotNull { (k, v) ->
            val url = v as? String ?: return@mapNotNull null
            val uri = try {
                EndpointPolicy.parseHttpUri(url)
            } catch (_: Exception) {
                return@mapNotNull null
            }
            val isHttps = uri.scheme.equals("https", ignoreCase = true)
            val cacheKey = "${uri.scheme.lowercase()}:${normalizeHost(uri.host)}"
            val allowed = hostAllowedCache.getOrPut(cacheKey) {
                try {
                    val _ = endpointPolicy.resolveAndValidate(uri.host, allowTrustedGridPrivateProxy = isHttps)
                    true
                } catch (_: java.net.UnknownHostException) {
                    true
                } catch (_: Exception) {
                    false
                }
            }
            if (allowed) k to url else null
        }.toMap()
        val inlineFeatures = map["SimulatorFeatures"].asLlsdMap()
        return SeedResult(caps, inlineFeatures)
    }

    suspend fun fetch(
        http: Http,
        seedUrl: String,
        names: List<String> = WANTED,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        maxResponseBytes: Int = MAX_SEED_RESPONSE_BYTES,
    ): Map<String, String> = fetchWithFeatures(http, seedUrl, names, endpointPolicy, maxResponseBytes).caps
}

class SimEvent(val message: String, val body: Map<String, Any?>)

enum class EventQueueExit { CANCELLED, GONE_404, MAX_FAILURES }

/**
 * Long-polls the EventQueueGet capability. Teleports, region crossings and many other messages
 * reach a viewer only this way.
 */
class EventQueue(
    private val http: Http,
    private val url: String,
    private val isOnline: StateFlow<Boolean>? = null,
    private val maxTransientFailures: Int = 15,
    private val baseBackoffMs: Long = 1_000L,
    private val initialAck: Int? = null,
    private val onAckUpdated: (Int) -> Unit = {},
    private val pollTimeoutMs: Int = 45_000,
    private val maxResponseBytes: Int = Caps.MAX_EVENT_QUEUE_RESPONSE_BYTES,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val minHeldPollMs: Long = DEFAULT_MIN_HELD_POLL_MS,
) {
    companion object {
        const val DEFAULT_MIN_HELD_POLL_MS: Long = 5_000L
        const val MAX_BACKOFF_MS: Long = 30_000L
        const val MAX_ERROR_BODY_SNIPPET_CHARS: Int = 200
        private const val MAX_ERROR_BODY_DECODE_BYTES: Int = 4_096

        private const val SENSITIVE_KEY_PATTERN: String =
            """[A-Za-z0-9_.\-]*(?:token|seed|secret|password|passwd|session_?id|api_?key|access_?key)""" +
                """|(?:[A-Za-z0-9_.\-]*[_.\-])?cap(?:s|ability|abilities|_?url|_?id|_?token)?""" +
                """|authorization|cookie"""

        private val controlAndWhitespaceRegex = Regex("""[\u0000-\u001F\u007F-\u009F\s]+""")
        private val urlRegex = Regex("""(?i)https?(?:://|%3a%2f%2f)[^\s"'<>)\],;]+""")
        private val capPathRegex = Regex("""(?i)(?<![A-Za-z0-9_.\-])/(?:caps?)/[A-Za-z0-9._\-~%+]+""")
        private val xmlLlsdSecretRegex = Regex(
            """(?i)(<(?:key|name)>\s*(?:$SENSITIVE_KEY_PATTERN)\s*</(?:key|name)>\s*(?:<value>\s*)?<(?:string|uuid|uri|binary)>)\s*(?!\[REDACTED)(?:<!\[CDATA\[.*?\]\]>|[^<]*)\s*(</(?:string|uuid|uri|binary)>)""",
        )
        private val xmlLlsdBareValueSecretRegex = Regex(
            """(?i)(<(?:key|name)>\s*(?:$SENSITIVE_KEY_PATTERN)\s*</(?:key|name)>\s*<value>)\s*(?!\[REDACTED)(?:<!\[CDATA\[.*?\]\]>|[^<]+?)\s*(</value>)""",
        )
        private val bearerBasicRegex = Regex("""(?i)\b(Bearer|Basic)\s+(?!\[REDACTED)[^\s"'<>)\],;]+""")
        private val secretKeyValueRegex = Regex(
            """(?i)(?:(["'])($SENSITIVE_KEY_PATTERN)\1|\b($SENSITIVE_KEY_PATTERN)\b)\s*([:=])\s*(?!\[REDACTED|"\[REDACTED|'\[REDACTED)("[^"]*"|'[^']*'|[^\s,;&}<>)\]]+)""",
        )

        internal fun sanitizeErrorBodySnippet(
            body: ByteArray,
            maxChars: Int = MAX_ERROR_BODY_SNIPPET_CHARS,
        ): String {
            if (body.isEmpty() || maxChars <= 0) return ""
            val decodeLen = minOf(body.size, MAX_ERROR_BODY_DECODE_BYTES)
            val truncatedByDecode = body.size > decodeLen
            var out = String(body, 0, decodeLen, Charsets.UTF_8)
                .replace(controlAndWhitespaceRegex, " ")
                .trim()
            if (out.isEmpty()) return ""
            out = urlRegex.replace(out, "[REDACTED_URL]")
            out = capPathRegex.replace(out, "/cap/[REDACTED]")
            out = xmlLlsdSecretRegex.replace(out, "$1[REDACTED]$2")
            out = xmlLlsdBareValueSecretRegex.replace(out, "$1[REDACTED]$2")
            out = bearerBasicRegex.replace(out) { m -> "${m.groupValues[1]} [REDACTED]" }
            out = secretKeyValueRegex.replace(out) { m ->
                val quote = m.groupValues[1]
                val keyName = m.groupValues[2].ifEmpty { m.groupValues[3] }
                val sep = m.groupValues[4]
                if (quote.isNotEmpty()) {
                    "$quote$keyName$quote$sep \"[REDACTED]\""
                } else {
                    "$keyName$sep[REDACTED]"
                }
            }
            if (out.length > maxChars) {
                return if (maxChars <= 3) {
                    out.take(maxChars)
                } else {
                    out.take(maxChars - 3).trimEnd() + "..."
                }
            }
            if (truncatedByDecode) {
                return if (maxChars <= 3) {
                    out.take(maxChars)
                } else if (out.length + 3 <= maxChars) {
                    "$out..."
                } else {
                    out.take(maxChars - 3).trimEnd() + "..."
                }
            }
            return out
        }
    }

    private fun transientBackoffMs(failures: Int): Long {
        if (baseBackoffMs <= 0L) return 0L
        val exp = 1L shl (failures - 1).coerceIn(0, 10)
        val cap = minOf(baseBackoffMs * 30L, MAX_BACKOFF_MS)
        return minOf(baseBackoffMs * exp, cap)
    }

    suspend fun run(
        scope: CoroutineScope,
        onEvent: suspend (SimEvent) -> Unit,
        onError: (String) -> Unit = {},
        onPollSuccess: () -> Unit = {},
        onTransientFailure: (failures: Int, message: String?) -> Unit = { _, _ -> },
        onAck: (Int) -> Unit = {},
        onStatus: (Int) -> Unit = {},
        onEventError: (messageName: String, error: Throwable) -> Unit = { _, _ -> },
        onPollElapsed: (elapsedMs: Long, status: Int) -> Unit = { _, _ -> },
    ): EventQueueExit {
        var ack: Int? = initialAck
        var failures = 0
        while (scope.isActive) {
            if (isOnline != null && !isOnline.value) {
                isOnline.first { it }
                if (!scope.isActive) return EventQueueExit.CANCELLED
                failures = 0
            }
            try {
                val req = Llsd.toXml(mapOf("ack" to ack, "done" to false))
                val pollStartedAt = clock()
                val r = http.post(
                    url,
                    req.toByteArray(),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    pollTimeoutMs,
                    maxResponseBytes = maxResponseBytes,
                )
                val elapsedMs = (clock() - pollStartedAt).coerceAtLeast(0L)
                onPollElapsed(elapsedMs, r.status)
                onStatus(r.status)
                when {
                    r.status == 404 || r.status == 410 -> {
                        onError("The event queue is gone (HTTP ${r.status})")
                        return EventQueueExit.GONE_404
                    }

                    (r.status == 499 || r.status == 502) && elapsedMs >= minHeldPollMs -> {
                        // Held-poll timed out with no events; keep ack and continue.
                        failures = 0
                        onPollSuccess()
                        continue
                    }

                    !r.ok -> {
                        val snippet = sanitizeErrorBodySnippet(r.body)
                        val detail = if (snippet.isNotEmpty()) {
                            "Event queue answered HTTP ${r.status} after ${elapsedMs}ms: $snippet"
                        } else {
                            "Event queue answered HTTP ${r.status} after ${elapsedMs}ms"
                        }
                        throw HttpStatusException(r.status, detail)
                    }
                }
                failures = 0
                onPollSuccess()
                val root = Llsd.parseXml(r.body).asLlsdMap() ?: continue
                (root["id"] as? Number)?.toInt()?.let {
                    ack = it
                    onAckUpdated(it)
                    onAck(it)
                }
                for (e in root["events"].asLlsdList().orEmpty()) {
                    val m = e.asLlsdMap() ?: continue
                    val name = m["message"] as? String ?: continue
                    try {
                        onEvent(SimEvent(name, m["body"].asLlsdMap() ?: emptyMap()))
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        onEventError(name, err)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Treat all transport errors—including both connect and read SocketTimeoutExceptions—
                // as transient failures. Healthy idle long-polls return held HTTP 499/502 responses
                // above; a silent read timeout indicates a half-open or blackholed socket and must
                // not refresh liveness or reset the failure counter.
                if (isOnline != null && !isOnline.value) {
                    isOnline.first { it }
                    if (!scope.isActive) return EventQueueExit.CANCELLED
                    failures = 0
                    continue
                }
                failures++
                onTransientFailure(failures, e.message)
                if (failures >= maxTransientFailures) {
                    onError("The event queue keeps failing: ${e.message}")
                    return EventQueueExit.MAX_FAILURES
                }
                val backoff = transientBackoffMs(failures)
                if (backoff > 0L) delay(backoff)
            } catch (e: StackOverflowError) {
                if (isOnline != null && !isOnline.value) {
                    isOnline.first { it }
                    if (!scope.isActive) return EventQueueExit.CANCELLED
                    failures = 0
                    continue
                }
                failures++
                val detail = e.message ?: e::class.simpleName
                onTransientFailure(failures, detail)
                if (failures >= maxTransientFailures) {
                    onError("The event queue keeps failing: $detail")
                    return EventQueueExit.MAX_FAILURES
                }
                val backoff = transientBackoffMs(failures)
                if (backoff > 0L) delay(backoff)
            }
        }
        return EventQueueExit.CANCELLED
    }
}
