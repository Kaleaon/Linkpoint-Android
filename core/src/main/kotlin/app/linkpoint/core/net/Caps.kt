package app.linkpoint.core.net

import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** A failure retrying the same request cannot fix (e.g. the endpoint is gone).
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
    const val CAP_DIRECT_DELIVERY: String = "DirectDelivery"
    const val CAP_RETRIEVE_NAV_MESH_SRC: String = "RetrieveNavMeshSrc"
    const val CAP_NAV_MESH_GENERATION_STATUS: String = "NavMeshGenerationStatus"
    const val CAP_REGION_OBJECTS: String = "RegionObjects"
    const val CAP_OBJECT_NAV_MESH_PROPERTIES: String = "ObjectNavMeshProperties"
    const val CAP_TERRAIN_NAV_MESH_PROPERTIES: String = "TerrainNavMeshProperties"
    const val CAP_CHARACTER_PROPERTIES: String = "CharacterProperties"
    const val CAP_AGENT_STATE: String = "AgentState"
    const val CAP_SIM_CONSOLE_ASYNC: String = "SimConsoleAsync"
    const val CAP_SIM_CONSOLE: String = "SimConsole"
    const val CAP_DISPATCH_REGION_INFO: String = "DispatchRegionInfo"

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
        CAP_DIRECT_DELIVERY,
        "ExtEnvironment",
        "ParcelVoiceInfoRequest",
        "ProvisionVoiceAccountRequest",
        "VoiceSignalingRequest",
        "SpatialVoiceModerationRequest",
        "RenderMaterials",
        "ModifyMaterialParams",
        "UpdateMaterialAgentInventory",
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
        "UpdateAgentLanguage",
        "GetDisplayNames",
        "SetDisplayName",
        "UpdateAvatarAppearance",
        "FetchInventory2",
        "MapLayer",
        "ServerReleaseNotes",
        "UploadBakedTexture",
        "SendPostcard",
        "SendUserReportWithScreenshot",
        "GroupBanList",
        "GetObjectPhysicsData",
        "GetObjectCost",
        "AttachmentResources",
        "LandResources",
        "ParcelPropertiesUpdate",
        "RemoteParcelRequest",
        "ExperiencePreferences",
        "GetExperiences",
        "GetExperienceInfo",
        "AgentExperiences",
        "RegionExperiences",
        "FindExperienceByName",
        "GetCreatorExperiences",
        "GroupExperiences",
        "GetMetadata",
        "EstateChangeInfo",
        CAP_DISPATCH_REGION_INFO,
        "ModifyRegion",
        CAP_RETRIEVE_NAV_MESH_SRC,
        CAP_NAV_MESH_GENERATION_STATUS,
        CAP_REGION_OBJECTS,
        CAP_OBJECT_NAV_MESH_PROPERTIES,
        CAP_TERRAIN_NAV_MESH_PROPERTIES,
        CAP_CHARACTER_PROPERTIES,
        CAP_AGENT_STATE,
        CAP_SIM_CONSOLE_ASYNC,
        CAP_SIM_CONSOLE,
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
        "ExperiencePreferences",
        "GetExperiences",
        "GetExperienceInfo",
        "AgentExperiences",
        "RegionExperiences",
        "FindExperienceByName",
        "GetCreatorExperiences",
        "GroupExperiences",
        "GetMetadata",
        CAP_PERSISTENT_CHAT_CONVERSATIONS,
        CAP_PERSISTENT_CHAT_HISTORY,
        CAP_DIRECT_DELIVERY,
        CAP_RETRIEVE_NAV_MESH_SRC,
        CAP_NAV_MESH_GENERATION_STATUS,
        CAP_REGION_OBJECTS,
        CAP_OBJECT_NAV_MESH_PROPERTIES,
        CAP_TERRAIN_NAV_MESH_PROPERTIES,
        CAP_CHARACTER_PROPERTIES,
        CAP_AGENT_STATE,
        CAP_DISPATCH_REGION_INFO,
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
        val droppedCleartextCount: Int = 0,
        /** Names (never URLs/tokens) of caps dropped for cleartext, for the user notice. */
        val droppedCleartextCaps: List<String> = emptyList(),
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
    const val MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES: Int = 8 * 1024 * 1024

    private fun normalizeHost(host: String): String = host.trim().removeSurrounding("[", "]").lowercase()

    suspend fun fetchWithFeatures(
        http: Http,
        seedUrl: String,
        names: List<String> = WANTED,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        maxResponseBytes: Int = MAX_SEED_RESPONSE_BYTES,
    ): SeedResult {
        // Seed URL verbatim: https normally, http only for loopback or a grid
        // the user explicitly opted into cleartext caps (OpenSim default).
        val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(seedUrl)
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
        val droppedCleartextCaps = ArrayList<String>()
        val caps = map.mapNotNull { (k, v) ->
            val url = v as? String ?: return@mapNotNull null
            val parsedUri = try {
                EndpointPolicy.parseHttpUri(url)
            } catch (_: Exception) {
                return@mapNotNull null
            }
            // Capability URLs returned by a seed capability are opaque and MUST be
            // used verbatim (official SL viewer): never drop, filter, or rewrite
            // http:// capability URLs (e.g. GetTexture, GetMesh, GetMesh2, ViewerAsset
            // on http://asset-cdn.glb.*.lindenlab.com, or OpenSim http:// caps).
            // Keep SSRF/private-IP validation via per-grid EndpointPolicy.
            val isHttps = parsedUri.scheme.equals("https", ignoreCase = true)
            val cacheKey = "${parsedUri.scheme.lowercase()}:${normalizeHost(parsedUri.host)}"
            val allowed = hostAllowedCache.getOrPut(cacheKey) {
                try {
                    if (endpointPolicy.allowsLocal) {
                        endpointPolicy.validateHostLiteral(parsedUri.host)
                    } else {
                        val _ = endpointPolicy.resolveAndValidate(parsedUri.host, allowTrustedGridPrivateProxy = isHttps)
                    }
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
        return SeedResult(caps, inlineFeatures, droppedCleartextCaps.size, droppedCleartextCaps)
    }

    suspend fun fetch(
        http: Http,
        seedUrl: String,
        names: List<String> = WANTED,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        maxResponseBytes: Int = MAX_SEED_RESPONSE_BYTES,
    ): Map<String, String> = fetchWithFeatures(http, seedUrl, names, endpointPolicy, maxResponseBytes).caps

    /**
     * Resolves the texture/sculpt fetch capability URL from [caps], preferring `GetTexture` and
     * falling back to `ViewerAsset` (matching `ViewerSession.kt` and SL Viewer `lltexturefetch.cpp`).
     */
    fun resolveTextureCapability(caps: Map<String, String>): String? = caps["GetTexture"]?.takeIf { it.isNotBlank() }
        ?: caps["ViewerAsset"]?.takeIf { it.isNotBlank() }

    /**
     * Resolves the mesh fetch capability URL from [caps], preferring `GetMesh2`, then `GetMesh`,
     * and falling back to `ViewerAsset` (matching SL Viewer `llmeshrepository.cpp`).
     */
    fun resolveMeshCapability(caps: Map<String, String>): String? = caps["GetMesh2"]?.takeIf { it.isNotBlank() }
        ?: caps["GetMesh"]?.takeIf { it.isNotBlank() }
        ?: caps["ViewerAsset"]?.takeIf { it.isNotBlank() }
}

class SimEvent(
    val message: String,
    val body: Map<String, Any?>,
    val rawBody: Any? = body,
) {
    /** Returns [rawBody] when the EventQueue payload is a scalar LLSD string (for example `SimConsoleResponse`). */
    val bodyString: String?
        get() = rawBody as? String
}

enum class EventQueueExit { CANCELLED, GONE_404, MAX_FAILURES }

/** Immutable snapshot of [EventQueue] long-poll latency metrics. */
data class EventQueuePollTelemetry(
    val pollCount: Long = 0L,
    val lastPollMs: Long? = null,
    val avgPollMs: Float? = null,
    val maxPollMs: Long? = null,
    val idleTimeoutCount: Long = 0L,
    val errorPollCount: Long = 0L,
) {
    /** Alias for [idleTimeoutCount] (held HTTP 499/502/504 idle long-poll expirations). */
    val idleHoldCount: Long get() = idleTimeoutCount
}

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
    private val latencyWindowSize: Int = DEFAULT_LATENCY_WINDOW_SIZE,
) {
    companion object {
        const val DEFAULT_MIN_HELD_POLL_MS: Long = 5_000L
        const val DEFAULT_LATENCY_WINDOW_SIZE: Int = 32
        const val MAX_BACKOFF_MS: Long = 30_000L
        const val MAX_ERROR_BODY_SNIPPET_CHARS: Int = 200
        const val DEFAULT_BACKOFF_WAKE_AWAIT_TIMEOUT_MS: Long = 3_500L

        /**
         * Bounded, sanitized snippet of a non-2xx event-queue response body, for
         * transient-failure telemetry (issue #32: held HTTP 500s at ~30s could not be
         * told apart from a long-poll expiry because the body was never read). URLs are
         * dropped wholesale (capability URLs are bearer secrets), the shared bug-report
         * sanitizer redacts token/seed/secret assignments, whitespace is collapsed, and
         * the result is capped. Empty/blank bodies yield an empty suffix.
         */
        internal fun sanitizedErrorBodySuffix(body: ByteArray): String {
            if (body.isEmpty()) return ""
            val text = String(body, Charsets.UTF_8)
            val noUrls = text.replace(Regex("""https?://\S+"""), "[REDACTED_URL]")
            val cleaned = BugReportSanitizer.sanitize(noUrls)
                .replace(Regex("""[\s\p{Cc}]+"""), " ")
                .trim()
            if (cleaned.isEmpty()) return ""
            return " body=\"" + cleaned.take(MAX_ERROR_BODY_SNIPPET_CHARS) + "\""
        }
    }

    private val pollLatencyWindow = PollLatencyWindow(latencyWindowSize)
    private val idleTimeoutCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val errorPollCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private data class BackoffState(
        val active: Boolean = false,
        val inBackoff: Boolean = false,
        val pollAttemptCount: Long = 0L,
    )

    private val backoffWakeGen = MutableStateFlow(0L)
    private val backoffState = MutableStateFlow(BackoffState())

    /**
     * Interrupts any in-flight transient retry backoff delay immediately (for example after
     * Android CPU sleep when an AlarmManager wakeup heartbeat fires).
     */
    fun wakeBackoff() {
        backoffWakeGen.update { it + 1L }
    }

    /**
     * Interrupts any in-flight retry backoff and, if a backoff wait was active while online,
     * suspends up to [timeoutMs] until [run] leaves backoff and begins its next HTTP poll attempt
     * (or exits / goes offline). Does not wait for the long-poll HTTP response to return.
     */
    suspend fun wakeBackoffAndAwaitRetryStart(
        timeoutMs: Long = DEFAULT_BACKOFF_WAKE_AWAIT_TIMEOUT_MS,
    ): Boolean {
        val before = backoffState.value
        wakeBackoff()
        if (!before.active || !before.inBackoff || timeoutMs <= 0L) {
            return false
        }
        val onlineFlow = isOnline
        if (onlineFlow != null && !onlineFlow.value) {
            return false
        }
        val targetAttempt = before.pollAttemptCount + 1L
        val awaited = withTimeoutOrNull(timeoutMs) {
            if (onlineFlow != null) {
                combine(backoffState, onlineFlow) { state, online ->
                    state.pollAttemptCount >= targetAttempt || !state.active || !online
                }.first { it }
            } else {
                val _ = backoffState.first { state ->
                    state.pollAttemptCount >= targetAttempt || !state.active
                }
                true
            }
        }
        return awaited != null && backoffState.value.pollAttemptCount >= targetAttempt
    }

    private suspend fun awaitBackoffOrWake(backoffMs: Long, startWakeGen: Long) {
        if (backoffMs <= 0L) return
        backoffState.update { it.copy(inBackoff = true) }
        try {
            val _ = withTimeoutOrNull(backoffMs) {
                backoffWakeGen.first { it > startWakeGen }
            }
        } finally {
            backoffState.update { it.copy(inBackoff = false) }
        }
    }

    private fun recordPollElapsed(elapsedMs: Long) {
        pollLatencyWindow.record(elapsedMs)
    }

    /** Compute an immutable snapshot of EventQueue poll count, idle timeouts, error polls, and windowed last/avg/max latency in ms. */
    fun pollLatencySnapshot(): EventQueuePollTelemetry {
        val window = pollLatencyWindow.snapshot()
        val idleTimeouts = idleTimeoutCounter.get()
        val errorPolls = errorPollCounter.get()
        if (window.pollCount <= 0L) {
            return EventQueuePollTelemetry(
                idleTimeoutCount = idleTimeouts,
                errorPollCount = errorPolls,
            )
        }
        return EventQueuePollTelemetry(
            pollCount = window.pollCount,
            lastPollMs = window.lastMs,
            avgPollMs = window.avgMs,
            maxPollMs = window.maxMs,
            idleTimeoutCount = idleTimeouts,
            errorPollCount = errorPolls,
        )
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
        onIdleTimeout: (elapsedMs: Long, status: Int) -> Unit = { _, _ -> },
        onErrorPoll: (elapsedMs: Long, status: Int) -> Unit = { _, _ -> },
    ): EventQueueExit {
        var ack: Int? = initialAck
        var failures = 0
        backoffState.update { it.copy(active = true, inBackoff = false) }
        try {
            while (scope.isActive) {
                if (isOnline != null && !isOnline.value) {
                    isOnline.first { it }
                    if (!scope.isActive) return EventQueueExit.CANCELLED
                    failures = 0
                }
                var pollStartedAt = clock()
                try {
                    val req = Llsd.toXml(mapOf("ack" to ack, "done" to false))
                    pollStartedAt = clock()
                    backoffState.update { it.copy(inBackoff = false) }
                    val attemptRecorded = java.util.concurrent.atomic.AtomicBoolean(false)
                    val r = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.EventQueuePoll") {
                        http.postWithQueuedHook(
                            url,
                            req.toByteArray(),
                            "application/llsd+xml",
                            mapOf("Accept" to "application/llsd+xml"),
                            pollTimeoutMs,
                            maxResponseBytes = maxResponseBytes,
                            onQueued = {
                                if (attemptRecorded.compareAndSet(false, true)) {
                                    backoffState.update {
                                        it.copy(inBackoff = false, pollAttemptCount = it.pollAttemptCount + 1L)
                                    }
                                }
                            },
                        )
                    }
                    val elapsedMs = (clock() - pollStartedAt).coerceAtLeast(0L)
                    onStatus(r.status)
                    when {
                        r.status == 404 || r.status == 410 -> {
                            val _ = errorPollCounter.incrementAndGet()
                            onErrorPoll(elapsedMs, r.status)
                            onError("The event queue is gone (HTTP ${r.status})")
                            return EventQueueExit.GONE_404
                        }

                        (r.status == 499 || r.status == 502 || r.status == 504) && elapsedMs >= minHeldPollMs -> {
                            // Held-poll timed out with no events; keep ack and continue without
                            // skewing poll latency averages with normal 20-30s idle waits.
                            val _ = idleTimeoutCounter.incrementAndGet()
                            onIdleTimeout(elapsedMs, r.status)
                            failures = 0
                            onPollSuccess()
                            continue
                        }

                        !r.ok -> {
                            val _ = errorPollCounter.incrementAndGet()
                            onErrorPoll(elapsedMs, r.status)
                            throw HttpStatusException(
                                r.status,
                                "Event queue answered HTTP ${r.status} after ${elapsedMs}ms" +
                                    sanitizedErrorBodySuffix(r.body),
                            )
                        }
                    }
                    // A successful HTTP status is not proof that the event queue is live.
                    // Do not refresh the watchdog or reset backoff until the LLSD envelope
                    // has decoded; proxies and broken simulators can return a 200 error body.
                    val root = requireNotNull(Llsd.parseXml(r.body).asLlsdMap()) {
                        "Event queue response is not an LLSD map"
                    }
                    val events = requireNotNull(root["events"].asLlsdList()) {
                        "Event queue response has no LLSD events array"
                    }
                    val isHeldLongPoll = if (minHeldPollMs > 0L) {
                        elapsedMs >= minHeldPollMs
                    } else {
                        events.isEmpty() && elapsedMs >= minHeldPollMs
                    }
                    if (isHeldLongPoll) {
                        // HTTP 200 long-poll hold (empty or non-empty); count as held poll without
                        // skewing immediate-poll latency averages or max.
                        val _ = idleTimeoutCounter.incrementAndGet()
                        onIdleTimeout(elapsedMs, r.status)
                    } else {
                        recordPollElapsed(elapsedMs)
                        onPollElapsed(elapsedMs, r.status)
                    }
                    failures = 0
                    onPollSuccess()
                    (root["id"] as? Number)?.toInt()?.let {
                        ack = it
                        onAckUpdated(it)
                        onAck(it)
                    }
                    for (e in events) {
                        val m = e.asLlsdMap() ?: continue
                        val name = m["message"] as? String ?: continue
                        try {
                            val rawBody = m["body"]
                            onEvent(SimEvent(name, rawBody.asLlsdMap() ?: emptyMap(), rawBody))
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
                    // as transient failures. Healthy idle long-polls return held HTTP 499/502/504 responses
                    // above; a silent read timeout indicates a half-open or blackholed socket and must
                    // not refresh liveness or reset the failure counter.
                    if (isOnline != null && !isOnline.value) {
                        isOnline.first { it }
                        if (!scope.isActive) return EventQueueExit.CANCELLED
                        failures = 0
                        continue
                    }
                    if (e !is HttpStatusException) {
                        val elapsedMs = (clock() - pollStartedAt).coerceAtLeast(0L)
                        val _ = errorPollCounter.incrementAndGet()
                        onErrorPoll(elapsedMs, 0)
                    }
                    failures++
                    val wakeGenBeforeBackoff = backoffWakeGen.value
                    onTransientFailure(failures, e.message)
                    if (failures >= maxTransientFailures) {
                        onError("The event queue keeps failing: ${e.message}")
                        return EventQueueExit.MAX_FAILURES
                    }
                    val backoff = transientBackoffMs(failures)
                    awaitBackoffOrWake(backoff, wakeGenBeforeBackoff)
                } catch (e: StackOverflowError) {
                    if (isOnline != null && !isOnline.value) {
                        isOnline.first { it }
                        if (!scope.isActive) return EventQueueExit.CANCELLED
                        failures = 0
                        continue
                    }
                    val elapsedMs = (clock() - pollStartedAt).coerceAtLeast(0L)
                    val _ = errorPollCounter.incrementAndGet()
                    onErrorPoll(elapsedMs, 0)
                    failures++
                    val wakeGenBeforeBackoff = backoffWakeGen.value
                    val detail = e.message ?: e::class.simpleName
                    onTransientFailure(failures, detail)
                    if (failures >= maxTransientFailures) {
                        onError("The event queue keeps failing: $detail")
                        return EventQueueExit.MAX_FAILURES
                    }
                    val backoff = transientBackoffMs(failures)
                    awaitBackoffOrWake(backoff, wakeGenBeforeBackoff)
                }
            }
            return EventQueueExit.CANCELLED
        } finally {
            backoffState.update { it.copy(active = false, inBackoff = false) }
        }
    }
}

/**
 * Thread-safe bounded sliding-window ring buffer for EventQueue immediate-poll latency samples
 * (zero per-sample allocations). Lifetime poll count is preserved while `avgMs` and `maxMs`
 * reflect only the most recent [capacity] samples so stale spikes decay out over time.
 */
private class PollLatencyWindow(capacity: Int = EventQueue.DEFAULT_LATENCY_WINDOW_SIZE) {
    data class Snapshot(
        val pollCount: Long,
        val lastMs: Long?,
        val avgMs: Float?,
        val maxMs: Long?,
    )

    private val lock = Any()
    private val maxSamples: Int = capacity.coerceAtLeast(1)
    private val samples = LongArray(maxSamples)
    private var head: Int = 0
    private var windowCount: Int = 0
    private var windowSumMs: Long = 0L
    private var totalPollCount: Long = 0L
    private var lastSampleMs: Long = -1L

    val lastLatencyMs: Long?
        get() = synchronized(lock) { lastSampleMs.takeIf { it >= 0L } }

    fun record(elapsedMs: Long) {
        val clamped = elapsedMs.coerceAtLeast(0L)
        synchronized(lock) {
            totalPollCount++
            lastSampleMs = clamped
            if (windowCount == maxSamples) {
                windowSumMs -= samples[head]
            } else {
                windowCount++
            }
            samples[head] = clamped
            head = (head + 1) % maxSamples
            windowSumMs += clamped
        }
    }

    fun setLastLatencyForTest(latencyMs: Long) {
        synchronized(lock) {
            lastSampleMs = latencyMs
        }
    }

    fun seedForTest(
        pollCount: Long,
        totalMs: Long,
        lastMs: Long,
        maxMs: Long,
    ) {
        synchronized(lock) {
            samples.fill(0L)
            head = 0
            totalPollCount = pollCount
            lastSampleMs = lastMs
            if (pollCount > 0L) {
                windowCount = 1
                samples[0] = maxMs.coerceAtLeast(0L)
                head = 1 % maxSamples
                windowSumMs = totalMs
            } else {
                windowCount = 0
                windowSumMs = 0L
            }
        }
    }

    fun pollCountForTest(): Long = synchronized(lock) { totalPollCount }
    fun totalMsForTest(): Long = synchronized(lock) { windowSumMs }
    fun lastMsForTest(): Long = synchronized(lock) { lastSampleMs }
    fun maxMsForTest(): Long = synchronized(lock) { windowMaxLocked() }

    fun reset() {
        synchronized(lock) {
            samples.fill(0L)
            head = 0
            windowCount = 0
            windowSumMs = 0L
            totalPollCount = 0L
            lastSampleMs = -1L
        }
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        if (totalPollCount <= 0L) {
            return@synchronized Snapshot(
                pollCount = 0L,
                lastMs = null,
                avgMs = null,
                maxMs = null,
            )
        }
        val last = lastSampleMs.takeIf { it >= 0L }
        val max = windowMaxLocked().takeIf { it >= 0L }
        val avg = if (windowCount > 0) {
            (windowSumMs.toDouble() / windowCount.toDouble()).toFloat()
        } else {
            null
        }
        Snapshot(
            pollCount = totalPollCount,
            lastMs = last,
            avgMs = avg,
            maxMs = max,
        )
    }

    private fun windowMaxLocked(): Long {
        if (windowCount <= 0) return -1L
        var max = samples[0]
        for (i in 1 until windowCount) {
            if (samples[i] > max) max = samples[i]
        }
        return max
    }
}

/**
 * Thread-safe sliding-window accumulator for EventQueue poll latency, idle-timeout, and error-poll
 * telemetry reported in [NetworkTelemetry] snapshots.
 */
internal class EventQueueTelemetryTracker(
    latencyWindowSize: Int = EventQueue.DEFAULT_LATENCY_WINDOW_SIZE,
) {
    private val latencyWindow = PollLatencyWindow(latencyWindowSize)
    private val idleTimeoutCount = AtomicLong(0L)
    private val errorPollCount = AtomicLong(0L)

    val lastLatencyMs: Long? get() = latencyWindow.lastLatencyMs

    fun recordPollElapsed(elapsedMs: Long) {
        latencyWindow.record(elapsedMs)
    }

    fun recordIdleTimeout() {
        val _ = idleTimeoutCount.incrementAndGet()
    }

    fun recordErrorPoll() {
        val _ = errorPollCount.incrementAndGet()
    }

    fun setLatencyForTest(latencyMs: Long) {
        latencyWindow.setLastLatencyForTest(latencyMs)
    }

    fun seedForTest(
        pollCount: Long,
        totalMs: Long,
        lastMs: Long,
        maxMs: Long,
        idleTimeouts: Long,
        errorPolls: Long,
    ) {
        latencyWindow.seedForTest(
            pollCount = pollCount,
            totalMs = totalMs,
            lastMs = lastMs,
            maxMs = maxMs,
        )
        idleTimeoutCount.set(idleTimeouts)
        errorPollCount.set(errorPolls)
    }

    fun pollCountForTest(): Long = latencyWindow.pollCountForTest()
    fun totalMsForTest(): Long = latencyWindow.totalMsForTest()
    fun lastMsForTest(): Long = latencyWindow.lastMsForTest()
    fun maxMsForTest(): Long = latencyWindow.maxMsForTest()
    fun idleTimeoutCountForTest(): Long = idleTimeoutCount.get()
    fun errorPollCountForTest(): Long = errorPollCount.get()

    fun reset() {
        latencyWindow.reset()
        idleTimeoutCount.set(0L)
        errorPollCount.set(0L)
    }

    fun overlayOnto(circuitTelemetry: NetworkTelemetry?): NetworkTelemetry? {
        val window = latencyWindow.snapshot()
        val eqCount = window.pollCount
        val idleTimeouts = idleTimeoutCount.get()
        val errorPolls = errorPollCount.get()
        if (circuitTelemetry == null && eqCount <= 0L && idleTimeouts <= 0L && errorPolls <= 0L) return null
        val base = circuitTelemetry ?: NetworkTelemetry()
        if (eqCount <= 0L) {
            return if (idleTimeouts > 0L || errorPolls > 0L) {
                base.copy(
                    eventQueueIdleTimeouts = idleTimeouts,
                    eventQueueErrorPollCount = errorPolls,
                )
            } else {
                base
            }
        }
        return base.copy(
            eventQueuePollCount = eqCount,
            eventQueueLastPollMs = window.lastMs,
            eventQueueAvgPollMs = window.avgMs,
            eventQueueMaxPollMs = window.maxMs,
            eventQueueIdleTimeouts = idleTimeouts,
            eventQueueErrorPollCount = errorPolls,
        )
    }
}
