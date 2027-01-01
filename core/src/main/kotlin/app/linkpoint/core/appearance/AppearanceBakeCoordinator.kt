package app.linkpoint.core.appearance

import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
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

/** Result of a caller-supplied legacy UDP bake invocation inside [AppearanceBakeCoordinator.requestExplicitBakeAndAwait]. */
enum class ExplicitLegacyBakeResult {
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

/** Typed outcome of an explicit appearance save bake coordinated by [AppearanceBakeCoordinator.requestExplicitBakeAndAwait]. */
sealed interface ExplicitBakeOutcome {
    /** Grid bake succeeded via SSA (`usedSsa = true`) or legacy UDP (`usedSsa = false`). */
    data class Succeeded(
        val usedSsa: Boolean,
    ) : ExplicitBakeOutcome

    /**
     * Grid bake failed via SSA (`usedSsa = true`) or legacy UDP (`usedSsa = false`), or timed out
     * waiting for region capabilities (`deferredOnTimeout = true`, with deferred sync registered).
     */
    data class Failed(
        val usedSsa: Boolean,
        val deferredOnTimeout: Boolean = false,
    ) : ExplicitBakeOutcome

    /** Explicit bake was cancelled due to disconnect, region change, or superseding cancellation. */
    data object Cancelled : ExplicitBakeOutcome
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
    private val fallbackSsaCapUrl: () -> String? = { null },
    private val onLegacyAppearanceWithIndices: ((isRebake: Boolean, forcedRebakeIndices: Set<Int>) -> Unit)? = null,
    private val onBakeState: (AppearanceSyncState) -> Unit = {},
    private val awaitCofBeforeLegacySync: () -> Boolean = { true },
    private val onCancelLegacyBake: () -> Boolean = { false },
    private val onInvalidateLegacyBakeCache: (regionGeneration: Long) -> Unit = {},
    private val regionResolutionTimeoutMs: Long = DEFAULT_REGION_RESOLUTION_TIMEOUT_MS,
) {
    private val _regionConfig = MutableStateFlow(RegionSsaConfig())
    val regionConfig: StateFlow<RegionSsaConfig> = _regionConfig

    private val regionConfigured = AtomicBoolean(false)
    val isRegionConfigured: Boolean
        get() = regionConfigured.get()

    private fun effectiveSsaUrl(): String? {
        val cfg = _regionConfig.value
        if (cfg.centralBakeVersion == 0) return null
        cfg.updateAvatarAppearanceUrl?.takeIf { it.isNotBlank() }?.let { return it }
        return fallbackSsaCapUrl()?.takeIf { it.isNotBlank() }
    }

    internal fun isRegionResolutionPending(): Boolean = !regionConfigured.get() && effectiveSsaUrl() == null

    val isSsaEnabled: Boolean
        get() = effectiveSsaUrl() != null

    private data class DeferredLegacySync(
        val generation: Long,
        val isRebake: Boolean,
        val forcedRebakeIndices: Set<Int>,
    )

    private enum class RegionWaitSignal {
        CONFIGURED,
        REGION_CHANGING,
        DISCONNECTED,
    }

    private enum class ExplicitSsaOutcome {
        SUCCEEDED,
        FAILED,
        FALLBACK_TO_LEGACY,
        CANCELLED,
    }

    private class ActiveExplicitSsaBake(
        val generation: Long,
        val job: Job,
        @Volatile var disabledBySimulatorFeatures: Boolean = false,
    )

    private val regionGeneration = AtomicLong(0L)
    private val _regionGenerationFlow = MutableStateFlow(0L)
    internal val regionGenerationFlow: StateFlow<Long> = _regionGenerationFlow.asStateFlow()
    private val bakeGeneration = AtomicLong(0L)
    private val mutationMutex = Mutex()
    private val cofVersionStale = AtomicBoolean(false)
    internal val isCofVersionStale: Boolean
        get() = cofVersionStale.get()

    private val scheduleLock = Any()
    private var pendingMutations = 0
    private var bakeJob: Job? = null
    private var pendingRebake = false
    private var pendingSyncNeeded = false
    private var syncEpoch = 0L
    private val pendingForcedRebakeIndices = LinkedHashSet<Int>()
    private var pendingDeferredLegacySync = false
    private var pendingDeferredLegacyRebake = false
    private val pendingDeferredLegacyIndices = LinkedHashSet<Int>()
    private var pendingDeferredGeneralSync = false
    private var pendingDeferredGeneralRebake = false
    private var pendingDeferredGeneralImmediate = false
    private val pendingDeferredGeneralIndices = LinkedHashSet<Int>()
    private var ssaFallbackLegacySync: DeferredLegacySync? = null
    private val regionResolutionWaiters = ArrayList<CompletableDeferred<RegionWaitSignal>>()
    private var activeExplicitSsaBake: ActiveExplicitSsaBake? = null

    internal val pendingRegionResolutionWaiterCount: Int
        get() = synchronized(scheduleLock) { regionResolutionWaiters.size }

    private fun drainRegionResolutionWaitersLocked(): List<CompletableDeferred<RegionWaitSignal>> {
        if (regionResolutionWaiters.isEmpty()) return emptyList()
        val drained = ArrayList(regionResolutionWaiters)
        regionResolutionWaiters.clear()
        return drained
    }

    private fun completeRegionResolutionWaiters(
        waiters: List<CompletableDeferred<RegionWaitSignal>>,
        signal: RegionWaitSignal,
    ) {
        for (waiter in waiters) {
            val _ = waiter.complete(signal)
        }
    }

    private fun recordDeferredGeneralSyncLocked(
        isRebake: Boolean,
        immediate: Boolean,
        forcedRebakeIndices: Set<Int>,
    ) {
        pendingDeferredGeneralSync = true
        if (pendingRebake || isRebake) {
            pendingDeferredGeneralRebake = true
            pendingRebake = false
        }
        if (immediate) {
            pendingDeferredGeneralImmediate = true
        }
        if (pendingForcedRebakeIndices.isNotEmpty()) {
            pendingDeferredGeneralIndices.addAll(pendingForcedRebakeIndices)
            pendingForcedRebakeIndices.clear()
        }
        pendingDeferredGeneralIndices.addAll(forcedRebakeIndices)
    }

    private fun clearDeferredGeneralSyncLocked() {
        pendingDeferredGeneralSync = false
        pendingDeferredGeneralRebake = false
        pendingDeferredGeneralImmediate = false
        pendingDeferredGeneralIndices.clear()
    }

    internal fun currentRegionGeneration(): Long = regionGeneration.get()

    /** Runs a short, non-suspending publication before region invalidation can proceed. */
    internal fun withCurrentRegionGeneration(generation: Long, publish: () -> Boolean): Boolean = synchronized(scheduleLock) {
        regionGeneration.get() == generation && publish()
    }

    /**
     * Notify that the session is leaving the current region (teleport or region crossing).
     * Cancels any in-flight bake retries and clears the stale capability URL so it can never be reused.
     */
    fun onRegionChanging(): Long {
        var waitersToWake: List<CompletableDeferred<RegionWaitSignal>> = emptyList()
        var explicitSsaJobToCancel: Job? = null
        val gen = synchronized(scheduleLock) {
            val nextGen = regionGeneration.incrementAndGet()
            val _ = bakeGeneration.incrementAndGet()
            regionConfigured.set(false)
            _regionConfig.value = RegionSsaConfig()
            bakeJob?.cancel()
            bakeJob = null
            explicitSsaJobToCancel = activeExplicitSsaBake?.job
            activeExplicitSsaBake = null
            waitersToWake = drainRegionResolutionWaitersLocked()
            pendingRebake = false
            pendingSyncNeeded = false
            pendingForcedRebakeIndices.clear()
            pendingDeferredLegacySync = false
            pendingDeferredLegacyRebake = false
            pendingDeferredLegacyIndices.clear()
            clearDeferredGeneralSyncLocked()
            ssaFallbackLegacySync = null
            nextGen
        }
        explicitSsaJobToCancel?.cancel()
        onInvalidateLegacyBakeCache(gen)
        completeRegionResolutionWaiters(waitersToWake, RegionWaitSignal.REGION_CHANGING)
        val _ = onCancelLegacyBake()
        _regionGenerationFlow.update { current -> maxOf(current, gen) }
        onBakeState(AppearanceSyncState.Idle)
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
        var shouldCancelLegacyBake = false
        var deferredLegacyToFlush: Pair<Boolean, Set<Int>>? = null
        var waitersToWake: List<CompletableDeferred<RegionWaitSignal>> = emptyList()
        var explicitSsaJobToCancel: Job? = null
        val gen = synchronized(scheduleLock) {
            val prev = _regionConfig.value
            val urlChanged = prev.updateAvatarAppearanceUrl != next.updateAvatarAppearanceUrl
            val generation = if (urlChanged) regionGeneration.incrementAndGet() else regionGeneration.get()
            regionConfigured.set(true)
            _regionConfig.value = next
            ssaFallbackLegacySync = null
            waitersToWake = drainRegionResolutionWaitersLocked()
            if (urlChanged || !next.isSsaEnabled) {
                bakeJob?.cancel()
                bakeJob = null
                activeExplicitSsaBake?.let { active ->
                    if (!urlChanged && next.centralBakeVersion == 0 && active.generation == generation) {
                        active.disabledBySimulatorFeatures = true
                    }
                    explicitSsaJobToCancel = active.job
                    activeExplicitSsaBake = null
                }
            }
            if (next.isSsaEnabled || urlChanged) {
                shouldCancelLegacyBake = true
            }
            if (next.isSsaEnabled) {
                if ((pendingDeferredLegacySync || pendingDeferredGeneralSync) && next.centralBakeVersion == null) {
                    val fallbackRebake =
                        (pendingDeferredLegacySync && pendingDeferredLegacyRebake) ||
                            (pendingDeferredGeneralSync && pendingDeferredGeneralRebake)
                    val fallbackIndices = LinkedHashSet<Int>()
                    if (pendingDeferredLegacySync) {
                        fallbackIndices.addAll(pendingDeferredLegacyIndices)
                    }
                    if (pendingDeferredGeneralSync) {
                        fallbackIndices.addAll(pendingDeferredGeneralIndices)
                    }
                    ssaFallbackLegacySync =
                        DeferredLegacySync(
                            generation = generation,
                            isRebake = fallbackRebake,
                            forcedRebakeIndices = fallbackIndices.toSet(),
                        )
                }
                pendingDeferredLegacySync = false
                pendingDeferredLegacyRebake = false
                pendingDeferredLegacyIndices.clear()
                if (pendingDeferredGeneralSync) {
                    val deferredGeneralRebake = pendingDeferredGeneralRebake
                    val deferredGeneralImmediate = pendingDeferredGeneralImmediate
                    val deferredGeneralIndices = LinkedHashSet(pendingDeferredGeneralIndices)
                    clearDeferredGeneralSyncLocked()
                    if (pendingMutations > 0) {
                        pendingSyncNeeded = true
                        if (deferredGeneralRebake) pendingRebake = true
                        pendingForcedRebakeIndices.addAll(deferredGeneralIndices)
                    } else {
                        scheduleBakeLockedOrUnlocked(
                            isRebake = deferredGeneralRebake,
                            immediate = deferredGeneralImmediate,
                            forcedRebakeIndices = deferredGeneralIndices,
                        )
                    }
                }
            } else if (pendingDeferredLegacySync || pendingDeferredGeneralSync) {
                val deferredRebake =
                    (pendingDeferredLegacySync && pendingDeferredLegacyRebake) ||
                        (pendingDeferredGeneralSync && pendingDeferredGeneralRebake)
                val deferredIndices = LinkedHashSet<Int>()
                if (pendingDeferredLegacySync) {
                    deferredIndices.addAll(pendingDeferredLegacyIndices)
                }
                if (pendingDeferredGeneralSync) {
                    deferredIndices.addAll(pendingDeferredGeneralIndices)
                }
                pendingDeferredLegacySync = false
                pendingDeferredLegacyRebake = false
                pendingDeferredLegacyIndices.clear()
                clearDeferredGeneralSyncLocked()
                if (pendingMutations > 0) {
                    pendingSyncNeeded = true
                    if (deferredRebake) pendingRebake = true
                    pendingForcedRebakeIndices.addAll(deferredIndices)
                } else {
                    val effectiveRebake = pendingRebake || deferredRebake
                    pendingRebake = false
                    val combinedIndices = LinkedHashSet(pendingForcedRebakeIndices)
                    combinedIndices.addAll(deferredIndices)
                    pendingForcedRebakeIndices.clear()
                    deferredLegacyToFlush = effectiveRebake to combinedIndices
                }
            }
            generation
        }
        explicitSsaJobToCancel?.cancel()
        if (shouldCancelLegacyBake) {
            onInvalidateLegacyBakeCache(gen)
            val _ = onCancelLegacyBake()
        }
        completeRegionResolutionWaiters(waitersToWake, RegionWaitSignal.CONFIGURED)
        if (deferredLegacyToFlush != null && isConnected()) {
            dispatchLegacyAppearance(deferredLegacyToFlush.first, deferredLegacyToFlush.second)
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
        var fallbackLegacyToFlush: Pair<Boolean, Set<Int>>? = null
        var explicitSsaJobToCancel: Job? = null
        synchronized(scheduleLock) {
            if (regionGeneration.get() != generation) return
            val current = _regionConfig.value
            val updated =
                current.copy(
                    centralBakeVersion = centralBakeVersion ?: current.centralBakeVersion,
                    appearanceServiceUrl = appearanceServiceUrl?.takeIf { it.isNotBlank() } ?: current.appearanceServiceUrl,
                )
            _regionConfig.value = updated
            if (!updated.isSsaEnabled) {
                bakeJob?.cancel()
                bakeJob = null
                val activeExplicit = activeExplicitSsaBake
                if (activeExplicit != null && activeExplicit.generation == generation) {
                    activeExplicit.disabledBySimulatorFeatures = true
                    explicitSsaJobToCancel = activeExplicit.job
                    activeExplicitSsaBake = null
                    ssaFallbackLegacySync = null
                } else {
                    val fallback = ssaFallbackLegacySync
                    if (fallback != null && fallback.generation == generation) {
                        ssaFallbackLegacySync = null
                        if (awaitCofBeforeLegacySync() && pendingMutations > 0) {
                            pendingSyncNeeded = true
                            if (fallback.isRebake) pendingRebake = true
                            pendingForcedRebakeIndices.addAll(fallback.forcedRebakeIndices)
                        } else {
                            val effectiveRebake = pendingRebake || fallback.isRebake
                            pendingRebake = false
                            val combinedIndices = LinkedHashSet(pendingForcedRebakeIndices)
                            combinedIndices.addAll(fallback.forcedRebakeIndices)
                            pendingForcedRebakeIndices.clear()
                            fallbackLegacyToFlush = effectiveRebake to combinedIndices
                        }
                    }
                }
            } else if (updated.centralBakeVersion != null) {
                if (ssaFallbackLegacySync?.generation == generation) {
                    ssaFallbackLegacySync = null
                }
            }
        }
        explicitSsaJobToCancel?.cancel()
        if (fallbackLegacyToFlush != null && isConnected()) {
            dispatchLegacyAppearance(fallbackLegacyToFlush.first, fallbackLegacyToFlush.second)
        }
    }

    /** Reset all coordinator state and cancel in-flight retries on disconnect/teardown. */
    fun onDisconnected() {
        var waitersToWake: List<CompletableDeferred<RegionWaitSignal>> = emptyList()
        var explicitSsaJobToCancel: Job? = null
        val gen = synchronized(scheduleLock) {
            val nextGen = regionGeneration.incrementAndGet()
            val _ = bakeGeneration.incrementAndGet()
            regionConfigured.set(false)
            _regionConfig.value = RegionSsaConfig()
            cofVersionStale.set(false)
            bakeJob?.cancel()
            bakeJob = null
            explicitSsaJobToCancel = activeExplicitSsaBake?.job
            activeExplicitSsaBake = null
            waitersToWake = drainRegionResolutionWaitersLocked()
            pendingRebake = false
            pendingSyncNeeded = false
            pendingForcedRebakeIndices.clear()
            pendingDeferredLegacySync = false
            pendingDeferredLegacyRebake = false
            pendingDeferredLegacyIndices.clear()
            clearDeferredGeneralSyncLocked()
            ssaFallbackLegacySync = null
            nextGen
        }
        explicitSsaJobToCancel?.cancel()
        onInvalidateLegacyBakeCache(gen)
        completeRegionResolutionWaiters(waitersToWake, RegionWaitSignal.DISCONNECTED)
        val _ = onCancelLegacyBake()
        _regionGenerationFlow.update { current -> maxOf(current, gen) }
        onBakeState(AppearanceSyncState.Idle)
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
     * Queue a non-blocking COF mutation (e.g. from `wearItem`, `takeOffWearable`, `wearFolderOutfitItemsResult`)
     * so all COF mutations execute sequentially before appearance sync runs.
     */
    fun enqueueCofMutationAndSync(
        triggerSync: Boolean = true,
        mutation: suspend () -> Unit,
    ) {
        if (!isSsaEnabled && !isRegionResolutionPending() && !awaitCofBeforeLegacySync()) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                mutationMutex.withLock {
                    yield()
                    val _ = runCatching { mutation() }
                }
            }
            if (triggerSync) {
                scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false)
            }
            return
        }
        var cancelLegacyBake = false
        val epochAtEnqueue = synchronized(scheduleLock) {
            pendingMutations++
            if (triggerSync) {
                pendingSyncNeeded = true
                if (bakeJob != null) {
                    val _ = bakeGeneration.incrementAndGet()
                    bakeJob?.cancel()
                    bakeJob = null
                }
                cancelLegacyBake = true
            }
            syncEpoch
        }
        if (cancelLegacyBake) {
            val _ = onCancelLegacyBake()
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                mutationMutex.withLock {
                    yield()
                    val _ = runCatching { mutation() }
                }
            } finally {
                val shouldSchedule =
                    synchronized(scheduleLock) {
                        pendingMutations--
                        val needed = pendingSyncNeeded && pendingMutations == 0
                        if (needed) pendingSyncNeeded = false
                        needed
                    }
                if (shouldSchedule) {
                    scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false, expectedEpoch = epochAtEnqueue)
                }
            }
        }
    }

    /**
     * Queue a non-blocking COF mutation and schedule appearance sync only when [mutation] returns `true`
     * (indicating COF actually changed).
     */
    fun enqueueConditionalCofMutationAndSync(
        mutation: suspend () -> Boolean,
    ) {
        if (!isSsaEnabled && !isRegionResolutionPending() && !awaitCofBeforeLegacySync()) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val mutated =
                    mutationMutex.withLock {
                        yield()
                        runCatching { mutation() }.getOrDefault(false)
                    }
                if (mutated) {
                    scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false)
                }
            }
            return
        }
        val epochAtEnqueue = synchronized(scheduleLock) {
            pendingMutations++
            syncEpoch
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var mutated = false
            try {
                mutationMutex.withLock {
                    yield()
                    mutated = runCatching { mutation() }.getOrDefault(false)
                }
            } finally {
                val shouldSchedule =
                    synchronized(scheduleLock) {
                        pendingMutations--
                        if (mutated) {
                            pendingSyncNeeded = true
                        }
                        val needed = pendingSyncNeeded && pendingMutations == 0
                        if (needed) pendingSyncNeeded = false
                        needed
                    }
                if (shouldSchedule) {
                    scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false, expectedEpoch = epochAtEnqueue)
                }
            }
        }
    }

    /**
     * Run a COF mutation inside the coordinator's serialization mutex (used by `suspend` callers
     * like `wearOutfitFolder`) and schedule appearance sync strictly after it completes when
     * [triggerSync] is `true` and [shouldSync] returns `true` for the mutation result.
     */
    suspend fun <T> runCofMutationAndSync(
        triggerSync: Boolean = true,
        shouldSync: (T) -> Boolean = { true },
        mutation: suspend () -> T,
    ): T {
        var cancelLegacyBake = false
        var regionGenAtEnqueue = 0L
        val epochAtEnqueue = synchronized(scheduleLock) {
            pendingMutations++
            regionGenAtEnqueue = regionGeneration.get()
            if (triggerSync) {
                val previousBakeJob = bakeJob
                if (previousBakeJob != null) {
                    if (previousBakeJob.isActive) {
                        val _ = bakeGeneration.incrementAndGet()
                        pendingSyncNeeded = true
                        previousBakeJob.cancel()
                    }
                    bakeJob = null
                }
                cancelLegacyBake = true
            }
            syncEpoch
        }
        if (cancelLegacyBake && onCancelLegacyBake()) {
            synchronized(scheduleLock) {
                if (regionGeneration.get() == regionGenAtEnqueue && syncEpoch == epochAtEnqueue) {
                    pendingSyncNeeded = true
                }
            }
        }
        var shouldTriggerAfterMutation = false
        return try {
            val result = mutationMutex.withLock {
                mutation()
            }
            if (triggerSync && shouldSync(result)) {
                shouldTriggerAfterMutation = true
            }
            result
        } finally {
            val shouldSchedule =
                synchronized(scheduleLock) {
                    pendingMutations--
                    if (shouldTriggerAfterMutation) {
                        pendingSyncNeeded = true
                    }
                    val needed = pendingSyncNeeded && pendingMutations == 0
                    if (needed) pendingSyncNeeded = false
                    needed
                }
            if (shouldSchedule) {
                scheduleBakeLockedOrUnlocked(isRebake = false, immediate = false, expectedEpoch = epochAtEnqueue)
            }
        }
    }

    /**
     * Cancel any in-flight or debounced background SSA bake and advance [bakeGeneration] so stale
     * callbacks from the cancelled bake cannot overwrite an explicit appearance save's sync state.
     */
    fun cancelPendingBackgroundBake() {
        synchronized(scheduleLock) {
            val _ = bakeGeneration.incrementAndGet()
            bakeJob?.cancel()
            bakeJob = null
            if (pendingMutations == 0) {
                pendingSyncNeeded = false
            }
        }
    }

    /**
     * Execute a Server-Side Appearance bake (`UpdateAvatarAppearance`) serialized under
     * [mutationMutex] and await its completion.
     *
     * Returns `true` when the simulator accepts the bake, or `false` when disconnected,
     * SSA is disabled (`UpdateAvatarAppearance` absent or `CentralBakeVersion == 0`), the
     * region generation changes mid-flight, or all retry attempts fail.
     */
    suspend fun requestBakeAndAwait(emitBakeState: Boolean = false): Boolean {
        if (!isConnected() || !isSsaEnabled) return false
        val generation = regionGeneration.get()
        var myBakeGeneration = synchronized(scheduleLock) {
            val nextBakeGen = bakeGeneration.incrementAndGet()
            bakeJob?.cancel()
            bakeJob = null
            if (pendingMutations == 0) {
                pendingSyncNeeded = false
            }
            nextBakeGen
        }
        return mutationMutex.withLock {
            synchronized(scheduleLock) {
                if (pendingMutations == 0) {
                    pendingSyncNeeded = false
                    if (bakeJob != null) {
                        myBakeGeneration = bakeGeneration.incrementAndGet()
                        bakeJob?.cancel()
                        bakeJob = null
                    }
                }
            }
            executeSsaBake(
                generation = generation,
                bakeGen = myBakeGeneration,
                emitBakeState = emitBakeState,
            )
        }
    }

    /**
     * Coordinate an explicit shape or wearable save's post-upload grid bake with region-capability
     * deferral, asynchronous `SimulatorFeatures` SSA-to-legacy fallback, and legacy-to-SSA retry
     * when `configureRegion()` enables SSA mid-bake.
     */
    suspend fun requestExplicitBakeAndAwait(
        forcedRebakeIndices: Set<Int> = emptySet(),
        regionResolutionTimeoutMs: Long = this.regionResolutionTimeoutMs,
        onSsaBakeStarting: () -> Unit = {},
        runLegacyBake: suspend () -> ExplicitLegacyBakeResult,
    ): ExplicitBakeOutcome {
        if (!isConnected()) return ExplicitBakeOutcome.Cancelled

        val waiter: CompletableDeferred<RegionWaitSignal>? = synchronized(scheduleLock) {
            if (!isConnected()) {
                return ExplicitBakeOutcome.Cancelled
            }
            if (isRegionResolutionPending()) {
                CompletableDeferred<RegionWaitSignal>().also {
                    val _ = regionResolutionWaiters.add(it)
                }
            } else {
                null
            }
        }
        if (waiter != null) {
            val signal = try {
                withTimeoutOrNull(regionResolutionTimeoutMs) {
                    waiter.await()
                }
            } finally {
                synchronized(scheduleLock) {
                    val _ = regionResolutionWaiters.remove(waiter)
                }
            }
            when (signal) {
                RegionWaitSignal.DISCONNECTED,
                RegionWaitSignal.REGION_CHANGING,
                -> return ExplicitBakeOutcome.Cancelled

                null -> {
                    val timedOutPending = synchronized(scheduleLock) {
                        if (!isConnected()) {
                            return ExplicitBakeOutcome.Cancelled
                        }
                        if (isRegionResolutionPending()) {
                            recordDeferredGeneralSyncLocked(
                                isRebake = false,
                                immediate = true,
                                forcedRebakeIndices = forcedRebakeIndices,
                            )
                            true
                        } else {
                            false
                        }
                    }
                    if (timedOutPending) {
                        return ExplicitBakeOutcome.Failed(
                            usedSsa = false,
                            deferredOnTimeout = true,
                        )
                    }
                }

                RegionWaitSignal.CONFIGURED -> Unit
            }
        }

        var retriedLegacyToSsa = false
        var fellBackSsaToLegacy = false
        repeat(3) {
            currentCoroutineContext().ensureActive()
            val (generation, ssaEnabled, initialBakeGen) = synchronized(scheduleLock) {
                if (!isConnected() || isRegionResolutionPending()) {
                    return ExplicitBakeOutcome.Cancelled
                }
                val nextBakeGen = bakeGeneration.incrementAndGet()
                bakeJob?.cancel()
                bakeJob = null
                if (pendingMutations == 0) {
                    pendingSyncNeeded = false
                }
                Triple(regionGeneration.get(), isSsaEnabled, nextBakeGen)
            }

            if (ssaEnabled) {
                val ssaResult = runSerializedExplicitSsaBake(
                    generation = generation,
                    initialBakeGen = initialBakeGen,
                    onSsaBakeStarting = onSsaBakeStarting,
                )
                when (ssaResult) {
                    ExplicitSsaOutcome.SUCCEEDED -> return ExplicitBakeOutcome.Succeeded(usedSsa = true)

                    ExplicitSsaOutcome.FAILED -> return ExplicitBakeOutcome.Failed(usedSsa = true)

                    ExplicitSsaOutcome.CANCELLED -> return ExplicitBakeOutcome.Cancelled

                    ExplicitSsaOutcome.FALLBACK_TO_LEGACY -> {
                        if (fellBackSsaToLegacy) {
                            return ExplicitBakeOutcome.Failed(usedSsa = true)
                        }
                        fellBackSsaToLegacy = true
                        val canFallback = synchronized(scheduleLock) {
                            isConnected() && regionGeneration.get() == generation && !isSsaEnabled
                        }
                        if (!canFallback) {
                            return ExplicitBakeOutcome.Cancelled
                        }
                        return when (runLegacyBake()) {
                            ExplicitLegacyBakeResult.SUCCEEDED -> ExplicitBakeOutcome.Succeeded(usedSsa = false)

                            ExplicitLegacyBakeResult.FAILED -> ExplicitBakeOutcome.Failed(usedSsa = false)

                            ExplicitLegacyBakeResult.CANCELLED -> {
                                val transitionedToSsa = synchronized(scheduleLock) {
                                    isConnected() && isSsaEnabled && !retriedLegacyToSsa
                                }
                                if (transitionedToSsa) {
                                    retriedLegacyToSsa = true
                                    return@repeat
                                }
                                ExplicitBakeOutcome.Cancelled
                            }
                        }
                    }
                }
            } else {
                when (runLegacyBake()) {
                    ExplicitLegacyBakeResult.SUCCEEDED -> return ExplicitBakeOutcome.Succeeded(usedSsa = false)

                    ExplicitLegacyBakeResult.FAILED -> return ExplicitBakeOutcome.Failed(usedSsa = false)

                    ExplicitLegacyBakeResult.CANCELLED -> {
                        val transitionedToSsa = synchronized(scheduleLock) {
                            isConnected() && isSsaEnabled && !retriedLegacyToSsa
                        }
                        if (transitionedToSsa) {
                            retriedLegacyToSsa = true
                            return@repeat
                        }
                        return ExplicitBakeOutcome.Cancelled
                    }
                }
            }
        }
        return ExplicitBakeOutcome.Cancelled
    }

    private suspend fun runSerializedExplicitSsaBake(
        generation: Long,
        initialBakeGen: Long,
        onSsaBakeStarting: () -> Unit,
    ): ExplicitSsaOutcome = mutationMutex.withLock {
        var myBakeGeneration = initialBakeGen
        synchronized(scheduleLock) {
            if (pendingMutations == 0) {
                pendingSyncNeeded = false
                if (bakeJob != null) {
                    myBakeGeneration = bakeGeneration.incrementAndGet()
                    bakeJob?.cancel()
                    bakeJob = null
                }
            }
        }
        coroutineScope {
            val ssaDeferred = async(start = CoroutineStart.LAZY) {
                try {
                    executeSsaBake(
                        generation = generation,
                        bakeGen = myBakeGeneration,
                        emitBakeState = false,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            val entry = ActiveExplicitSsaBake(generation = generation, job = ssaDeferred)
            val preflightOutcome: ExplicitSsaOutcome? = synchronized(scheduleLock) {
                when {
                    !isConnected() || regionGeneration.get() != generation -> ExplicitSsaOutcome.CANCELLED

                    !isSsaEnabled -> ExplicitSsaOutcome.FALLBACK_TO_LEGACY

                    else -> {
                        activeExplicitSsaBake = entry
                        null
                    }
                }
            }
            if (preflightOutcome != null) {
                ssaDeferred.cancel()
                return@coroutineScope preflightOutcome
            }
            onSsaBakeStarting()
            val _ = ssaDeferred.start()
            val baked = try {
                ssaDeferred.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                false
            } finally {
                synchronized(scheduleLock) {
                    if (activeExplicitSsaBake === entry) {
                        activeExplicitSsaBake = null
                    }
                }
            }
            if (baked) {
                ExplicitSsaOutcome.SUCCEEDED
            } else {
                synchronized(scheduleLock) {
                    when {
                        !isConnected() || regionGeneration.get() != generation -> ExplicitSsaOutcome.CANCELLED
                        entry.disabledBySimulatorFeatures || _regionConfig.value.centralBakeVersion == 0 || !isSsaEnabled -> ExplicitSsaOutcome.FALLBACK_TO_LEGACY
                        else -> ExplicitSsaOutcome.FAILED
                    }
                }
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
        forcedRebakeIndices: Set<Int> = emptySet(),
    ) {
        if (!isConnected()) return
        var cancelLegacyBake = false
        var legacyToDispatch: Pair<Boolean, Set<Int>>? = null
        var shouldScheduleBake = false
        synchronized(scheduleLock) {
            val ssaEnabled = isSsaEnabled
            val resolutionPending = isRegionResolutionPending()
            val shouldSerializeWithCof = ssaEnabled || resolutionPending || awaitCofBeforeLegacySync()
            if (shouldSerializeWithCof && pendingMutations > 0) {
                pendingSyncNeeded = true
                if (isRebake) pendingRebake = true
                pendingForcedRebakeIndices.addAll(forcedRebakeIndices)
                if (bakeJob != null) {
                    val _ = bakeGeneration.incrementAndGet()
                    bakeJob?.cancel()
                    bakeJob = null
                }
                cancelLegacyBake = true
            } else if (resolutionPending) {
                recordDeferredGeneralSyncLocked(
                    isRebake = isRebake,
                    immediate = immediate,
                    forcedRebakeIndices = forcedRebakeIndices,
                )
            } else if (!ssaEnabled && immediate) {
                if (bakeJob != null) {
                    val _ = bakeGeneration.incrementAndGet()
                    bakeJob?.cancel()
                    bakeJob = null
                }
                pendingSyncNeeded = false
                syncEpoch++
                val r = pendingRebake || isRebake
                pendingRebake = false
                val all = LinkedHashSet(pendingForcedRebakeIndices)
                all.addAll(forcedRebakeIndices)
                pendingForcedRebakeIndices.clear()
                legacyToDispatch = r to all
            } else {
                shouldScheduleBake = true
            }
        }
        if (cancelLegacyBake) {
            val _ = onCancelLegacyBake()
            return
        }
        if (legacyToDispatch != null) {
            dispatchLegacyAppearance(legacyToDispatch.first, legacyToDispatch.second)
            return
        }
        if (shouldScheduleBake) {
            scheduleBakeLockedOrUnlocked(
                isRebake = isRebake,
                immediate = immediate,
                forcedRebakeIndices = forcedRebakeIndices,
            )
        }
    }

    /**
     * Request an immediate legacy UDP appearance sync only if SSA is not enabled.
     *
     * Avoids a TOCTOU race where a caller checks `!isSsaEnabled` and then invokes [requestSync],
     * only for SSA capabilities to arrive in between and trigger an unintended SSA bake.
     */
    fun requestLegacySyncIfNotSsa(
        isRebake: Boolean = false,
        forcedRebakeIndices: Set<Int> = emptySet(),
    ) {
        if (!isConnected() || isSsaEnabled) return
        val shouldSerializeWithCof = awaitCofBeforeLegacySync()
        val toDispatch: Pair<Boolean, Set<Int>>? = synchronized(scheduleLock) {
            if (isSsaEnabled) return
            if (isRegionResolutionPending()) {
                pendingDeferredLegacySync = true
                if (isRebake) pendingDeferredLegacyRebake = true
                pendingDeferredLegacyIndices.addAll(forcedRebakeIndices)
                return
            }
            if (shouldSerializeWithCof && pendingMutations > 0) {
                pendingSyncNeeded = true
                if (isRebake) pendingRebake = true
                pendingForcedRebakeIndices.addAll(forcedRebakeIndices)
                if (bakeJob != null) {
                    val _ = bakeGeneration.incrementAndGet()
                    bakeJob?.cancel()
                    bakeJob = null
                }
                return
            }
            if (bakeJob != null) {
                val _ = bakeGeneration.incrementAndGet()
                bakeJob?.cancel()
                bakeJob = null
            }
            syncEpoch++
            val effectiveRebake = pendingRebake || isRebake
            pendingRebake = false
            val combinedIndices = LinkedHashSet(pendingForcedRebakeIndices)
            combinedIndices.addAll(forcedRebakeIndices)
            pendingForcedRebakeIndices.clear()
            effectiveRebake to combinedIndices
        }
        if (toDispatch != null) {
            dispatchLegacyAppearance(toDispatch.first, toDispatch.second)
        }
    }

    private fun dispatchLegacyAppearance(isRebake: Boolean, forcedRebakeIndices: Set<Int>) {
        val custom = onLegacyAppearanceWithIndices
        if (custom != null) {
            custom(isRebake, forcedRebakeIndices)
        } else {
            sendLegacyAppearance(isRebake)
        }
    }

    private fun scheduleBakeLockedOrUnlocked(
        isRebake: Boolean,
        immediate: Boolean,
        forcedRebakeIndices: Set<Int> = emptySet(),
        expectedEpoch: Long? = null,
    ) {
        if (!isConnected()) return
        synchronized(scheduleLock) {
            // An immediate sync dispatched after this mutation was enqueued
            // already covered it; scheduling the debounced bake anyway would
            // fire a second, empty legacy sync (Publish #684 core flake).
            if (expectedEpoch != null && expectedEpoch != syncEpoch) return
            if (isRegionResolutionPending()) {
                recordDeferredGeneralSyncLocked(
                    isRebake = isRebake,
                    immediate = immediate,
                    forcedRebakeIndices = forcedRebakeIndices,
                )
                return
            }
            val generation = regionGeneration.get()
            val effectiveRebake = pendingRebake || isRebake
            pendingRebake = effectiveRebake
            pendingForcedRebakeIndices.addAll(forcedRebakeIndices)
            val myBakeGeneration = bakeGeneration.incrementAndGet()
            bakeJob?.cancel()
            bakeJob =
                scope.launch {
                    if (!immediate && debounceMs > 0L) {
                        delay(debounceMs)
                    }
                    if (!isActive || !isConnected() || regionGeneration.get() != generation || bakeGeneration.get() != myBakeGeneration) {
                        return@launch
                    }
                    val ssaEnabled = isSsaEnabled
                    val shouldSerializeWithCof = ssaEnabled || awaitCofBeforeLegacySync()
                    val (rebake, indices) =
                        synchronized(scheduleLock) {
                            if (shouldSerializeWithCof && pendingMutations > 0) {
                                pendingSyncNeeded = true
                                null
                            } else {
                                val r = pendingRebake
                                val idx = pendingForcedRebakeIndices.toSet()
                                pendingRebake = false
                                pendingForcedRebakeIndices.clear()
                                r to idx
                            }
                        } ?: return@launch
                    if (!ssaEnabled) {
                        dispatchLegacyAppearance(rebake, indices)
                        return@launch
                    }
                    mutationMutex.withLock {
                        val _ = executeSsaBake(
                            generation = generation,
                            bakeGen = myBakeGeneration,
                            emitBakeState = true,
                        )
                    }
                }
        }
    }

    private suspend fun executeSsaBake(
        generation: Long,
        bakeGen: Long,
        emitBakeState: Boolean,
    ): Boolean {
        if (!isConnected() || regionGeneration.get() != generation) return false
        if (emitBakeState && bakeGeneration.get() != bakeGen) return false
        val capUrl = effectiveSsaUrl() ?: return false

        if (emitBakeState) {
            if (bakeGeneration.get() != bakeGen) return false
            onBakeState(AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE))
        }
        var terminalStateEmitted = false
        try {
            var cofVersion = resolveInitialCofVersion(generation)
            if (!isConnected() || regionGeneration.get() != generation) return false
            if (emitBakeState && bakeGeneration.get() != bakeGen) return false

            var attempt = 0
            while (attempt <= maxRetries) {
                if (!isConnected() || regionGeneration.get() != generation) return false
                if (emitBakeState && bakeGeneration.get() != bakeGen) return false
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
                        if (attempt >= maxRetries) {
                            if (emitBakeState && bakeGeneration.get() == bakeGen) {
                                terminalStateEmitted = true
                                onBakeState(
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(
                                            detail = e.message?.takeIf { it.isNotBlank() },
                                        ),
                                        retryable = true,
                                    ),
                                )
                            }
                            return false
                        }
                        cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = null)
                        delayBackoff(attempt)
                        attempt++
                        continue
                    }

                if (!isConnected() || regionGeneration.get() != generation) return false
                if (emitBakeState && bakeGeneration.get() != bakeGen) return false

                if (response.status in 500..599) {
                    onBakeEvent("UpdateAvatarAppearance HTTP ${response.status} (attempt ${attempt + 1})")
                    if (attempt >= maxRetries) {
                        if (emitBakeState && bakeGeneration.get() == bakeGen) {
                            terminalStateEmitted = true
                            onBakeState(
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.GridBakeHttpError(response.status),
                                    retryable = true,
                                ),
                            )
                        }
                        return false
                    }
                    cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = null)
                    delayBackoff(attempt)
                    attempt++
                    continue
                }

                if (response.status !in 200..299) {
                    onBakeEvent("UpdateAvatarAppearance non-retryable HTTP ${response.status}")
                    if (emitBakeState && bakeGeneration.get() == bakeGen) {
                        terminalStateEmitted = true
                        onBakeState(
                            AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.GridBakeHttpError(response.status),
                                retryable = true,
                            ),
                        )
                    }
                    return false
                }

                val parseResult = runCatching { Llsd.parseXml(response.body) }
                val parsed = parseResult.getOrNull()?.asLlsdMap()
                val parseFailureDetail = when {
                    parsed != null -> null

                    response.body.isEmpty() -> "Empty LLSD response body"

                    parseResult.isFailure -> {
                        val cause = parseResult.exceptionOrNull()
                        val reason = cause?.message?.trim()?.takeIf { it.isNotEmpty() }
                            ?: cause?.javaClass?.simpleName
                            ?: "parse error"
                        "Invalid LLSD response: $reason"
                    }

                    else -> "Expected LLSD map response"
                }
                val success = when (val rawSuccess = parsed?.get("success")) {
                    is Boolean -> rawSuccess
                    is Number -> rawSuccess.toDouble().let { it.isFinite() && it != 0.0 }
                    else -> null
                }
                val expectedVersion = (parsed?.get("expected") as? Number)?.toInt()
                val reportedCofVersion = (parsed?.get("cof_version") as? Number)?.toInt()
                val errorText = parsed?.get("error")?.toString()?.trim().orEmpty()
                val hasErrorWithoutSuccess = errorText.isNotEmpty() && success != true
                val failureDetail = errorText.takeIf { it.isNotEmpty() } ?: parseFailureDetail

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

                if (parsed != null && !versionMismatch && success != false && !hasErrorWithoutSuccess) {
                    onBakeEvent("UpdateAvatarAppearance succeeded for cof_version=$cofVersion")
                    if (emitBakeState && bakeGeneration.get() == bakeGen) {
                        terminalStateEmitted = true
                        onBakeState(AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid))
                    }
                    return true
                }

                onBakeEvent(
                    "UpdateAvatarAppearance mismatch/retry (attempt ${attempt + 1}, sent=$cofVersion, " +
                        "expected=$expectedVersion, cof_version=$reportedCofVersion, error=${failureDetail.orEmpty()})",
                )
                if (attempt >= maxRetries) {
                    if (emitBakeState && bakeGeneration.get() == bakeGen) {
                        terminalStateEmitted = true
                        onBakeState(
                            AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(
                                    detail = failureDetail,
                                ),
                                retryable = true,
                            ),
                        )
                    }
                    return false
                }
                val serverHint = expectedVersion ?: reportedCofVersion
                cofVersion = refreshCofAndReconcile(generation, cofVersion, expectedVersion = serverHint)
                delayBackoff(attempt)
                attempt++
            }
            return false
        } finally {
            if (emitBakeState && !terminalStateEmitted && bakeGeneration.get() == bakeGen) {
                onBakeState(AppearanceSyncState.Idle)
            }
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
            } catch (e: InventoryFetchException) {
                onBakeEvent(formatCofRefreshError("resolveInitialCofVersion", e))
                null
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
            } catch (e: InventoryFetchException) {
                onBakeEvent(formatCofRefreshError("refreshCofAndReconcile", e))
                null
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

    private fun formatCofRefreshError(phase: String, e: InventoryFetchException): String {
        val statusPart = e.statusCode?.let { "HTTP $it" } ?: "network/cap error"
        val detail = e.message?.takeIf { it.isNotBlank() } ?: e.cause?.message ?: "unknown error"
        return "COF refresh failed during $phase ($statusPart, retryable=${e.retryable}): $detail"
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
        const val DEFAULT_REGION_RESOLUTION_TIMEOUT_MS: Long = 10_000L
    }
}
