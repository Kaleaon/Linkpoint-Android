package app.linkpoint.core.appearance

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Active region Server-Side Appearance (SSA) capability & SimulatorFeatures state. */
data class RegionSsaConfig(
    val updateAvatarAppearanceUrl: String? = null,
    val centralBakeVersion: Int? = null,
    val appearanceServiceUrl: String? = null,
) {
    /**
     * SSA is enabled when the simulator grants `UpdateAvatarAppearance` and does not explicitly
     * disable central baking via `CentralBakeVersion == 0`.
     */
    val isSsaEnabled: Boolean
        get() = !updateAvatarAppearanceUrl.isNullOrBlank() && centralBakeVersion != 0
}

/**
 * Coordinates Current Outfit Folder (COF) mutations, Server-Side Appearance (SSA)
 * `UpdateAvatarAppearance` HTTP requests, version-mismatch retries, and legacy UDP
 * `AgentSetAppearance` fallback.
 *
 * Follows the official Second Life viewer `LLAppearanceMgr` pipeline:
 * 1. Serialize all COF link additions/deletions before triggering appearance sync.
 * 2. Coalesce rapid back-to-back mutations inside a short debounce window into one bake request.
 * 3. On SSA regions, POST LLSD `{"cof_version": int}` to `UpdateAvatarAppearance`; on version
 *    mismatch or transient 5xx, refresh COF via `FetchInventoryDescendents2` and retry with
 *    bounded exponential backoff.
 * 4. On non-SSA regions (`UpdateAvatarAppearance` absent or `CentralBakeVersion == 0`), fall back
 *    to legacy UDP `AgentSetAppearance` (plus `AgentWearablesRequest` for manual rebakes).
 * 5. Cancel in-flight bake retries immediately on region switch or disconnect.
 */
class AppearanceBakeCoordinator(
    private val http: Http,
    private val scope: CoroutineScope,
    private val cofVersionProvider: () -> Int?,
    private val refreshCof: suspend () -> Int?,
    private val sendLegacyAppearance: (isRebake: Boolean) -> Unit,
    private val isConnected: () -> Boolean,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val retryBaseDelayMs: Long = DEFAULT_RETRY_BASE_DELAY_MS,
    private val maxRetryDelayMs: Long = DEFAULT_MAX_RETRY_DELAY_MS,
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val requestTimeoutMs: Int = DEFAULT_REQUEST_TIMEOUT_MS,
    private val onBakeEvent: (String) -> Unit = {},
) {
    private val _regionConfig = MutableStateFlow(RegionSsaConfig())
    val regionConfig: StateFlow<RegionSsaConfig> = _regionConfig

    val isSsaEnabled: Boolean
        get() = _regionConfig.value.isSsaEnabled

    private val regionGeneration = AtomicLong(0L)
    private val mutationMutex = Mutex()
    private val pendingMutations = AtomicInteger(0)
    private val cofVersionStale = AtomicBoolean(false)

    private val scheduleLock = Any()
    private var bakeJob: Job? = null
    private var pendingRebake = false
    private var pendingSyncNeeded = false

    /**
     * Notify that the session is leaving the current region (teleport or region crossing).
     * Cancels any in-flight bake retries and clears the stale capability URL so it can never be reused.
     */
    fun onRegionChanging(): Long {
        val gen = regionGeneration.incrementAndGet()
        _regionConfig.value = RegionSsaConfig()
        synchronized(scheduleLock) {
            bakeJob?.cancel()
            bakeJob = null
            pendingRebake = false
            pendingSyncNeeded = false
        }
        return gen
    }

    /**
     * Configure the active region's SSA capability and optional inline `SimulatorFeatures`.
     * Returns the region generation token for asynchronous `SimulatorFeatures` follow-ups.
     */
    fun configureRegion(
        updateAvatarAppearanceUrl: String?,
        centralBakeVersion: Int? = null,
        appearanceServiceUrl: String? = null,
    ): Long {
        val next =
            RegionSsaConfig(
                updateAvatarAppearanceUrl = updateAvatarAppearanceUrl?.takeIf { it.isNotBlank() },
                centralBakeVersion = centralBakeVersion,
                appearanceServiceUrl = appearanceServiceUrl?.takeIf { it.isNotBlank() },
            )
        val prev = _regionConfig.value
        val urlChanged = prev.updateAvatarAppearanceUrl != next.updateAvatarAppearanceUrl
        val gen = if (urlChanged) regionGeneration.incrementAndGet() else regionGeneration.get()
        _regionConfig.value = next
        if (urlChanged || !next.isSsaEnabled) {
            synchronized(scheduleLock) {
                bakeJob?.cancel()
                bakeJob = null
            }
        }
        return gen
    }

    /**
     * Apply asynchronously fetched `SimulatorFeatures` for [generation]. Ignored if the session
     * has already moved to another region or disconnected.
     */
    fun updateSimulatorFeatures(
        generation: Long,
        centralBakeVersion: Int?,
        appearanceServiceUrl: String?,
    ) {
        if (regionGeneration.get() != generation) return
        val current = _regionConfig.value
        val updated =
            current.copy(
                centralBakeVersion = centralBakeVersion ?: current.centralBakeVersion,
                appearanceServiceUrl = appearanceServiceUrl?.takeIf { it.isNotBlank() } ?: current.appearanceServiceUrl,
            )
        _regionConfig.value = updated
        if (!updated.isSsaEnabled) {
            synchronized(scheduleLock) {
                bakeJob?.cancel()
                bakeJob = null
            }
        }
    }

    /** Reset all coordinator state and cancel in-flight retries on disconnect/teardown. */
    fun onDisconnected() {
        regionGeneration.incrementAndGet()
        _regionConfig.value = RegionSsaConfig()
        cofVersionStale.set(false)
        synchronized(scheduleLock) {
            bakeJob?.cancel()
            bakeJob = null
            pendingRebake = false
            pendingSyncNeeded = false
        }
    }

    /** Mark that local COF version may be stale (e.g., after UDP link fallback) and must refresh before SSA bake. */
    fun markCofVersionStale() {
        cofVersionStale.set(true)
    }

    /** Mark that COF was freshly fetched from the simulator with an authoritative version. */
    fun markCofVersionFresh() {
        cofVersionStale.set(false)
    }

    /**
     * Queue a non-blocking COF mutation (e.g. from `wearItem`, `takeOffWearable`, `wearFolderOutfitItems`)
     * so all COF mutations execute sequentially before appearance sync runs.
     */
    fun enqueueCofMutationAndSync(
        triggerSync: Boolean = true,
        mutation: suspend () -> Unit,
    ) {
        pendingMutations.incrementAndGet()
        if (triggerSync) {
            synchronized(scheduleLock) {
                pendingSyncNeeded = true
                bakeJob?.cancel()
                bakeJob = null
            }
        }
        scope.launch {
            try {
                mutationMutex.withLock {
                    runCatching { mutation() }
                }
            } finally {
                val remaining = pendingMutations.decrementAndGet()
                val shouldSchedule =
                    synchronized(scheduleLock) {
                        val needed = pendingSyncNeeded && remaining == 0
                        if (needed) pendingSyncNeeded = false
                        needed
                    }
                if (shouldSchedule) {
                    scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false)
                }
            }
        }
    }

    /**
     * Run a COF mutation inside the coordinator's serialization mutex (used by `suspend` callers
     * like `wearOutfitFolder`) and schedule appearance sync strictly after it completes.
     */
    suspend fun runCofMutationAndSync(
        triggerSync: Boolean = true,
        mutation: suspend () -> Unit,
    ) {
        pendingMutations.incrementAndGet()
        if (triggerSync) {
            synchronized(scheduleLock) {
                pendingSyncNeeded = true
                bakeJob?.cancel()
                bakeJob = null
            }
        }
        try {
            mutationMutex.withLock {
                mutation()
            }
        } finally {
            val remaining = pendingMutations.decrementAndGet()
            val shouldSchedule =
                synchronized(scheduleLock) {
                    val needed = pendingSyncNeeded && remaining == 0
                    if (needed) pendingSyncNeeded = false
                    needed
                }
            if (shouldSchedule) {
                scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false)
            }
        }
    }

    /**
     * Request an appearance sync or manual rebake. If COF mutations are currently in flight,
     * defers until they finish; otherwise triggers immediately when [immediate] is true (or
     * coalesces within [debounceMs]).
     */
    fun requestSync(
        isRebake: Boolean = false,
        immediate: Boolean = false,
    ) {
        if (!isConnected()) return
        if (pendingMutations.get() > 0) {
            synchronized(scheduleLock) {
                pendingSyncNeeded = true
                if (isRebake) pendingRebake = true
                bakeJob?.cancel()
                bakeJob = null
            }
            return
        }
        if (immediate && !_regionConfig.value.isSsaEnabled) {
            sendLegacyAppearance(isRebake)
            return
        }
        scheduleBakeLockedOrUnlocked(isRebake = isRebake, immediate = immediate)
    }

    private fun scheduleBakeLockedOrUnlocked(
        isRebake: Boolean,
        immediate: Boolean,
    ) {
        if (!isConnected()) return
        val generation = regionGeneration.get()
        synchronized(scheduleLock) {
            val effectiveRebake = pendingRebake || isRebake
            pendingRebake = effectiveRebake
            bakeJob?.cancel()
            bakeJob =
                scope.launch {
                    if (!immediate && debounceMs > 0L) {
                        delay(debounceMs)
                    }
                    if (!isActive || !isConnected() || regionGeneration.get() != generation) return@launch
                    if (pendingMutations.get() > 0) {
                        synchronized(scheduleLock) { pendingSyncNeeded = true }
                        return@launch
                    }
                    val rebake =
                        synchronized(scheduleLock) {
                            val r = pendingRebake
                            pendingRebake = false
                            r
                        }
                    executeBake(generation = generation, isRebake = rebake)
                }
        }
    }

    private suspend fun executeBake(
        generation: Long,
        isRebake: Boolean,
    ) {
        if (!isConnected() || regionGeneration.get() != generation) return
        val config = _regionConfig.value
        if (!config.isSsaEnabled) {
            sendLegacyAppearance(isRebake)
            return
        }
        val capUrl =
            config.updateAvatarAppearanceUrl ?: run {
                sendLegacyAppearance(isRebake)
                return
            }

        var cofVersion = resolveInitialCofVersion(generation)
        if (!isConnected() || regionGeneration.get() != generation) return

        var attempt = 0
        while (attempt <= maxRetries) {
            if (!isConnected() || regionGeneration.get() != generation) return
            val payload = Llsd.toXml(mapOf("cof_version" to cofVersion)).toByteArray(Charsets.UTF_8)
            val response =
                try {
                    http.post(
                        url = capUrl,
                        body = payload,
                        contentType = "application/llsd+xml",
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = requestTimeoutMs,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    onBakeEvent("UpdateAvatarAppearance network error (attempt ${attempt + 1}): ${e.message}")
                    if (attempt >= maxRetries) return
                    cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = null)
                    delayBackoff(attempt)
                    attempt++
                    continue
                }

            if (!isConnected() || regionGeneration.get() != generation) return

            if (response.status in 500..599) {
                onBakeEvent("UpdateAvatarAppearance HTTP ${response.status} (attempt ${attempt + 1})")
                if (attempt >= maxRetries) return
                cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = null)
                delayBackoff(attempt)
                attempt++
                continue
            }

            if (response.status !in 200..299) {
                onBakeEvent("UpdateAvatarAppearance non-retryable HTTP ${response.status}")
                return
            }

            val parsed = runCatching { Llsd.parseXml(response.body).asLlsdMap() }.getOrNull()
            val success = parsed?.get("success") as? Boolean
            val expectedVersion = (parsed?.get("expected") as? Number)?.toInt()
            val reportedCofVersion = (parsed?.get("cof_version") as? Number)?.toInt()
            val errorText = parsed?.get("error")?.toString().orEmpty()

            val versionMismatch =
                (expectedVersion != null && expectedVersion != cofVersion) ||
                    (reportedCofVersion != null && reportedCofVersion != cofVersion) ||
                    (
                        success == false && (
                            expectedVersion != null || reportedCofVersion != null ||
                                errorText.contains("version", ignoreCase = true) ||
                                errorText.contains("cof", ignoreCase = true)
                        )
                    )

            if (!versionMismatch && success != false) {
                onBakeEvent("UpdateAvatarAppearance succeeded for cof_version=$cofVersion")
                return
            }

            onBakeEvent(
                "UpdateAvatarAppearance mismatch/retry (attempt ${attempt + 1}, sent=$cofVersion, " +
                    "expected=$expectedVersion, cof_version=$reportedCofVersion, error=$errorText)",
            )
            if (attempt >= maxRetries) return
            val serverHint = expectedVersion ?: reportedCofVersion
            cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = serverHint)
            delayBackoff(attempt)
            attempt++
        }
    }

    private suspend fun resolveInitialCofVersion(generation: Long): Int {
        val current = cofVersionProvider()
        if (!cofVersionStale.get() && current != null) {
            return current
        }
        if (regionGeneration.get() != generation || !isConnected()) {
            return current ?: 0
        }
        val refreshed =
            try {
                refreshCof()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        if (refreshed != null) {
            cofVersionStale.set(false)
            return refreshed
        }
        return current ?: 0
    }

    private suspend fun refreshCofAndReconcile(
        generation: Long,
        previousVersion: Int,
        expectedVersion: Int?,
    ): Int {
        if (regionGeneration.get() != generation || !isConnected()) return previousVersion
        val refreshed =
            try {
                refreshCof()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        if (refreshed != null) {
            cofVersionStale.set(false)
        }
        return when {
            refreshed != null && expectedVersion != null && refreshed != expectedVersion -> {
                maxOf(refreshed, expectedVersion)
            }

            refreshed != null -> {
                refreshed
            }

            expectedVersion != null -> {
                expectedVersion
            }

            else -> {
                cofVersionProvider() ?: previousVersion
            }
        }
    }

    private suspend fun delayBackoff(attempt: Int) {
        if (retryBaseDelayMs <= 0L) return
        val shift = attempt.coerceAtMost(10)
        val backoff = (retryBaseDelayMs * (1L shl shift)).coerceAtMost(maxRetryDelayMs)
        delay(backoff)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 150L
        const val DEFAULT_RETRY_BASE_DELAY_MS: Long = 250L
        const val DEFAULT_MAX_RETRY_DELAY_MS: Long = 4_000L
        const val DEFAULT_MAX_RETRIES: Int = 3
        const val DEFAULT_REQUEST_TIMEOUT_MS: Int = 30_000
    }
}
