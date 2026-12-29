package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.data.HopItineraryReducer
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Result of importing a shared [DecodedHopTour], indicating whether it was staged until next login. */
data class HopTourImportResult(
    val itinerary: HopItinerary,
    val stagedForNextLogin: Boolean,
)

/** Undo token capturing a deleted tour and its prior index and active state for one account scope. */
data class DeletedHopItinerary(
    val accountScope: String,
    val itinerary: HopItinerary,
    val originalIndex: Int,
    val wasActive: Boolean,
    val wasPaused: Boolean,
)

/** Undo token capturing a removed stop and its prior index within a tour for one account scope. */
data class DeletedHopStop(
    val accountScope: String,
    val itineraryId: String,
    val itineraryName: String,
    val stop: HopItineraryStop,
    val originalIndex: Int,
)

/** Confirmation prompt shown when an itinerary stop targets a different grid than the active session. */
data class CrossGridHopStopPrompt(
    val itineraryId: String,
    val stop: HopItineraryStop,
    val stopGridScope: String,
    val activeGridScope: String,
)

/** Immutable UI state exposed by [HopItineraryController] to Places, Calendar, HUD pill, and Teleport banner. */
data class HopItineraryUiState(
    val itineraries: List<HopItinerary> = emptyList(),
    val activeItineraryId: String? = null,
    val activePaused: Boolean = false,
    val hudCollapsed: Boolean = false,
    val activeTargetStopId: String? = null,
    val pendingCrossGridStop: CrossGridHopStopPrompt? = null,
) {
    val activeItinerary: HopItinerary?
        get() = activeItineraryId?.let { id -> itineraries.firstOrNull { it.id == id } }

    val nextActionableStop: HopItineraryStop?
        get() = activeItinerary?.nextActionableStop()

    val isHudVisible: Boolean
        get() = activeItinerary != null
}

/**
 * Coordinates persistent multi-stop hop itineraries, automatic visited checkmarks on teleport
 * arrival, Skip-and-Retry-Later deferral on full regions, and cross-grid stop warnings.
 */
class HopItineraryController(
    private val store: HopItineraryStore,
    private val activeGridScopeProvider: () -> String,
    private val normalizeGridScope: (String) -> String = { it.trim() },
    private val launchTeleport: (HopItineraryStop) -> Unit,
    private val cancelActiveTeleport: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class PendingSave(
        val accountScope: String,
        val snapshot: HopItinerarySnapshot,
    )

    private val lock = Any()
    private val serializedIoDispatcher: CoroutineDispatcher? = scope?.let { ioDispatcher.limitedParallelism(1) }
    private var boundAccountScope: String? = null
    private var hydratedAccountScope: String? = null
    private var hydratingAccountScope: String? = null
    private var bindGeneration: Long = 0L
    private var locallyMutatedInGeneration: Boolean = false
    private var hydrationJob: Job? = null
    private var openPanelCount: Int = 0
    private val pendingSavesByScope = HashMap<String, PendingSave>()
    private var lastCompletedAttemptId: Long = -1L
    private val pendingPreLoginTours = ArrayDeque<DecodedHopTour>()

    private val _state = MutableStateFlow(HopItineraryUiState())
    val state: StateFlow<HopItineraryUiState> = _state.asStateFlow()

    val isAccountBound: Boolean
        get() = synchronized(lock) { boundAccountScope != null }

    /**
     * Binds [accountScope] without reading persisted itineraries from disk, cancelling any
     * in-flight hydration and clearing stale prior-account state on account change. If
     * [pendingPreLoginTours] is non-empty, triggers asynchronous hydration immediately to flush
     * staged pre-login tours.
     */
    fun bindAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) {
            reset()
            return
        }
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            synchronized(lock) {
                boundAccountScope = normalized
                bindGeneration++
                locallyMutatedInGeneration = false
                lastCompletedAttemptId = -1L
                hydratedAccountScope = null
                hydrateSyncLocked(normalized)
            }
            return
        }

        synchronized(lock) {
            val accountChanged = boundAccountScope == null || !boundAccountScope.equals(normalized, ignoreCase = true)
            boundAccountScope = normalized
            lastCompletedAttemptId = -1L
            bindGeneration++
            locallyMutatedInGeneration = false
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountScope = null
            if (accountChanged) {
                hydratedAccountScope = null
                _state.value = HopItineraryUiState()
            }
            if (pendingPreLoginTours.isNotEmpty()) {
                ensureHydratedLocked()
            }
        }
    }

    /**
     * Idempotently hydrates persisted itineraries for the bound account (asynchronously on
     * [serializedIoDispatcher] when a [scope] is provided). Discards stale results if the bound
     * account changes, resets, or is trimmed while in-flight, and preserves newer local mutations.
     */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /** Marks a hop itinerary UI panel as open and triggers hydration if needed. */
    fun onPanelOpened() {
        synchronized(lock) {
            openPanelCount += 1
            ensureHydratedLocked()
        }
    }

    /** Marks a hop itinerary UI panel as closed so aggressive trims may dehydrate idle tours. */
    fun onPanelClosed() {
        synchronized(lock) {
            if (openPanelCount > 0) {
                openPanelCount -= 1
            }
        }
    }

    /**
     * Trims idle hop itinerary memory according to [tier] while preserving any active itinerary
     * progress or open panel state, and never deleting persisted files.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(lock) {
            val current = _state.value
            val hasActiveTour = current.activeItineraryId != null || current.activeTargetStopId != null
            if (openPanelCount > 0 || hasActiveTour) {
                return
            }
            if (tier.isAggressive) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountScope = null
                hydratedAccountScope = null
                bindGeneration++
                locallyMutatedInGeneration = false
                _state.value = HopItineraryUiState()
            } else if (current.pendingCrossGridStop != null) {
                _state.value = current.copy(pendingCrossGridStop = null)
            }
        }
    }

    private fun ensureHydratedLocked() {
        val targetScope = boundAccountScope ?: return
        if (hydratedAccountScope == targetScope && pendingPreLoginTours.isEmpty()) return
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            hydrateSyncLocked(targetScope)
            return
        }
        if (hydrationJob?.isActive == true && hydratingAccountScope == targetScope) return
        hydrationJob?.cancel()
        val generation = bindGeneration
        hydratingAccountScope = targetScope
        hydrationJob = coroutineScope.launch(dispatcher) {
            val loaded = store.load(targetScope)
            synchronized(lock) {
                if (
                    bindGeneration != generation ||
                    boundAccountScope != targetScope ||
                    hydratingAccountScope != targetScope
                ) {
                    return@launch
                }
                hydratedAccountScope = targetScope
                hydratingAccountScope = null
                hydrationJob = null
                if (locallyMutatedInGeneration) {
                    if (pendingPreLoginTours.isNotEmpty()) {
                        val currentUi = _state.value
                        var snap = HopItinerarySnapshot(
                            itineraries = currentUi.itineraries,
                            activeItineraryId = currentUi.activeItineraryId,
                            activePaused = currentUi.activePaused,
                        )
                        for (staged in pendingPreLoginTours) {
                            val (next, _) = HopItineraryReducer.importTour(snap, staged, nowMs = clock())
                            snap = next
                        }
                        pendingPreLoginTours.clear()
                        _state.update {
                            it.copy(
                                itineraries = snap.itineraries,
                                activeItineraryId = snap.activeItineraryId,
                                activePaused = snap.activePaused,
                            )
                        }
                        persistSnapshotLocked(targetScope, snap)
                    }
                    return@launch
                }
                var snap = loaded
                if (pendingPreLoginTours.isNotEmpty()) {
                    for (staged in pendingPreLoginTours) {
                        val (next, _) = HopItineraryReducer.importTour(snap, staged, nowMs = clock())
                        snap = next
                    }
                    pendingPreLoginTours.clear()
                    persistSnapshotLocked(targetScope, snap)
                }
                _state.value = HopItineraryUiState(
                    itineraries = snap.itineraries,
                    activeItineraryId = snap.activeItineraryId,
                    activePaused = snap.activePaused,
                    hudCollapsed = false,
                    activeTargetStopId = null,
                    pendingCrossGridStop = null,
                )
            }
        }
    }

    private fun hydrateSyncLocked(targetScope: String) {
        if (hydratedAccountScope == targetScope && pendingPreLoginTours.isEmpty()) return
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        var snap = store.load(targetScope)
        if (pendingPreLoginTours.isNotEmpty()) {
            for (staged in pendingPreLoginTours) {
                val (next, _) = HopItineraryReducer.importTour(snap, staged, nowMs = clock())
                snap = next
            }
            pendingPreLoginTours.clear()
            store.save(targetScope, snap)
        }
        hydratedAccountScope = targetScope
        _state.value = HopItineraryUiState(
            itineraries = snap.itineraries,
            activeItineraryId = snap.activeItineraryId,
            activePaused = snap.activePaused,
            hudCollapsed = false,
            activeTargetStopId = null,
            pendingCrossGridStop = null,
        )
    }

    /** Clears the bound account scope and in-memory itinerary UI state on logout or disconnect. */
    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    /**
     * Evicts matching in-memory itinerary state if [accountScope] is currently bound and drops any
     * queued background saves for [accountScope] without performing disk I/O.
     */
    internal fun evictAccountInMemory(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
    }

    /**
     * Evicts matching in-memory itinerary state if [accountScope] is currently bound and removes
     * all persisted hop itinerary files for [accountScope].
     */
    fun clearAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                store.clearAccount(normalized)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    store.clearAccount(normalized)
                }
            }
        }
    }

    /**
     * Evicts matching in-memory itinerary state synchronously and awaits removal of all persisted
     * hop itinerary files for [accountScope] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            store.clearAccount(normalized)
        } else {
            withContext(dispatcher) {
                store.clearAccount(normalized)
            }
        }
    }

    /**
     * Evicts matching in-memory itinerary state if the bound account belongs to [gridCacheKey]
     * and purges all persisted hop itinerary directories for that grid.
     */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                store.clearGrid(gridCacheKey)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    store.clearGrid(gridCacheKey)
                }
            }
        }
    }

    /**
     * Evicts matching in-memory itinerary state synchronously and awaits purging of all persisted
     * hop itinerary directories for [gridCacheKey] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            store.clearGrid(gridCacheKey)
        } else {
            withContext(dispatcher) {
                store.clearGrid(gridCacheKey)
            }
        }
    }

    private fun evictAccountInMemoryLocked(normalized: String) {
        val current = boundAccountScope
        if (current != null && current.equals(normalized, ignoreCase = true)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.remove(scopeKey(normalized))
    }

    private fun evictGridInMemoryLocked(safeGrid: String) {
        val current = boundAccountScope
        if (current != null && HopItineraryStore.matchesGrid(current, safeGrid)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.entries.removeIf { (_, pending) ->
            HopItineraryStore.matchesGrid(pending.accountScope, safeGrid)
        }
    }

    private fun resetLocked() {
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        hydratedAccountScope = null
        bindGeneration++
        locallyMutatedInGeneration = false
        boundAccountScope = null
        lastCompletedAttemptId = -1L
        _state.value = HopItineraryUiState()
    }

    fun createItinerary(name: String): HopItinerary {
        var created: HopItinerary? = null
        val _ = mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.createItinerary(snap, name, nowMs = clock())
            created = item
            next
        }
        return created ?: HopItineraryReducer.createItinerary(HopItinerarySnapshot(), name, nowMs = clock()).second
    }

    fun renameItinerary(itineraryId: String, newName: String) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.renameItinerary(snap, itineraryId, newName, nowMs = clock())
        }
    }

    fun moveItinerary(itineraryId: String, delta: Int) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.moveItinerary(snap, itineraryId, delta)
        }
    }

    fun duplicateItinerary(itineraryId: String, copySuffix: String = "(Copy)"): HopItinerary? {
        var duplicated: HopItinerary? = null
        val _ = mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.duplicateItinerary(snap, itineraryId, copySuffix, nowMs = clock())
            duplicated = item
            next
        }
        return duplicated
    }

    fun deleteItinerary(itineraryId: String) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.deleteItinerary(snap, itineraryId)
        }
    }

    /**
     * Deletes [itineraryId] and returns a [DeletedHopItinerary] undo token capturing its original
     * index and active/paused state, or `null` if no account is bound or the tour does not exist.
     */
    fun deleteItineraryWithUndo(itineraryId: String): DeletedHopItinerary? = synchronized(lock) {
        val accountScope = boundAccountScope ?: return@synchronized null
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val originalIndex = currentUi.itineraries.indexOfFirst { it.id == itineraryId }
        if (originalIndex < 0) return@synchronized null
        val removed = currentUi.itineraries[originalIndex]
        val wasActive = currentUi.activeItineraryId == itineraryId
        val wasPaused = wasActive && currentUi.activePaused
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val nextSnap = HopItineraryReducer.deleteItinerary(currentSnap, itineraryId)
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
                activeTargetStopId = if (wasActive) null else it.activeTargetStopId,
                pendingCrossGridStop = if (it.pendingCrossGridStop?.itineraryId == itineraryId) {
                    null
                } else {
                    it.pendingCrossGridStop
                },
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        DeletedHopItinerary(
            accountScope = accountScope,
            itinerary = removed,
            originalIndex = originalIndex,
            wasActive = wasActive,
            wasPaused = wasPaused,
        )
    }

    /**
     * Restores a previously deleted tour captured by [deleteItineraryWithUndo]. Returns `false` if
     * the bound account changed or logged out, or if a tour with the same ID already exists.
     */
    fun restoreItinerary(deleted: DeletedHopItinerary): Boolean = synchronized(lock) {
        val accountScope = boundAccountScope ?: return@synchronized false
        if (!accountScope.equals(deleted.accountScope, ignoreCase = true)) return@synchronized false
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        if (currentSnap.itineraries.any { it.id == deleted.itinerary.id }) return@synchronized false
        val nextSnap = HopItineraryReducer.restoreItinerary(
            snapshot = currentSnap,
            itinerary = deleted.itinerary,
            index = deleted.originalIndex,
            wasActive = deleted.wasActive,
            wasPaused = deleted.wasPaused,
        )
        if (nextSnap == currentSnap) return@synchronized false
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        true
    }

    fun addStop(
        itineraryId: String?,
        stop: HopItineraryStop,
        defaultItineraryName: String = "My Hop Tour",
    ): HopItinerary {
        if (!isAccountBound) {
            val (createdSnap, created) = HopItineraryReducer.createItinerary(
                HopItinerarySnapshot(),
                defaultItineraryName,
                nowMs = clock(),
            )
            return HopItineraryReducer.addStop(createdSnap, created.id, stop, nowMs = clock())
                .itineraries
                .first()
        }
        var targetId = itineraryId
            ?: _state.value.activeItineraryId
            ?: _state.value.itineraries.firstOrNull()?.id
        if (targetId == null) {
            targetId = createItinerary(defaultItineraryName).id
        }
        val resolvedId = targetId
        val mutated = mutateSnapshot { snap ->
            HopItineraryReducer.addStop(snap, resolvedId, stop, nowMs = clock())
        }
        return if (mutated) {
            _state.value.itineraries.firstOrNull { it.id == resolvedId }
                ?: HopItinerary(
                    id = resolvedId,
                    name = defaultItineraryName,
                    stops = listOf(stop),
                    createdAtMs = clock(),
                    updatedAtMs = clock(),
                )
        } else {
            HopItinerary(
                id = resolvedId,
                name = defaultItineraryName,
                stops = listOf(stop),
                createdAtMs = clock(),
                updatedAtMs = clock(),
            )
        }
    }

    fun removeStop(itineraryId: String, stopId: String) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.removeStop(snap, itineraryId, stopId, nowMs = clock())
        }
    }

    /**
     * Removes [stopId] from [itineraryId] and returns a [DeletedHopStop] undo token capturing its
     * original index and stop state, or `null` if unbound or the tour/stop does not exist.
     */
    fun removeStopWithUndo(itineraryId: String, stopId: String): DeletedHopStop? = synchronized(lock) {
        val accountScope = boundAccountScope ?: return@synchronized null
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val itinerary = currentUi.itineraries.firstOrNull { it.id == itineraryId } ?: return@synchronized null
        val originalIndex = itinerary.stops.indexOfFirst { it.id == stopId }
        if (originalIndex < 0) return@synchronized null
        val removed = itinerary.stops[originalIndex]
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val nextSnap = HopItineraryReducer.removeStop(currentSnap, itineraryId, stopId, nowMs = clock())
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
                activeTargetStopId = if (it.activeTargetStopId == stopId) null else it.activeTargetStopId,
                pendingCrossGridStop = if (
                    it.pendingCrossGridStop?.itineraryId == itineraryId &&
                    it.pendingCrossGridStop.stop.id == stopId
                ) {
                    null
                } else {
                    it.pendingCrossGridStop
                },
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        DeletedHopStop(
            accountScope = accountScope,
            itineraryId = itineraryId,
            itineraryName = itinerary.name,
            stop = removed,
            originalIndex = originalIndex,
        )
    }

    /**
     * Restores a previously removed stop captured by [removeStopWithUndo]. Returns `false` if the
     * bound account changed or logged out, the tour no longer exists, or the stop ID already exists.
     */
    fun restoreStop(deleted: DeletedHopStop): Boolean = synchronized(lock) {
        val accountScope = boundAccountScope ?: return@synchronized false
        if (!accountScope.equals(deleted.accountScope, ignoreCase = true)) return@synchronized false
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val target = currentSnap.itineraries.firstOrNull { it.id == deleted.itineraryId } ?: return@synchronized false
        if (target.stops.any { it.id == deleted.stop.id }) return@synchronized false
        val nextSnap = HopItineraryReducer.restoreStop(
            snapshot = currentSnap,
            itineraryId = deleted.itineraryId,
            stop = deleted.stop,
            index = deleted.originalIndex,
            nowMs = clock(),
        )
        if (nextSnap == currentSnap) return@synchronized false
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        true
    }

    fun moveStop(itineraryId: String, stopId: String, delta: Int) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.moveStop(snap, itineraryId, stopId, delta, nowMs = clock())
        }
    }

    fun toggleStopVisited(itineraryId: String, stopId: String) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.toggleStopVisited(snap, itineraryId, stopId, nowMs = clock())
        }
    }

    fun startItinerary(itineraryId: String) {
        if (_state.value.itineraries.none { it.id == itineraryId }) return
        if (mutateSnapshot { snap -> snap.copy(activeItineraryId = itineraryId, activePaused = false) }) {
            _state.update { it.copy(hudCollapsed = false) }
        }
    }

    /**
     * Atomically replaces any case-insensitive tour named [name] with a new tour containing up to
     * [HopItineraryReducer.MAX_STOPS_PER_ITINERARY] [stops] and activates it in one snapshot update
     * and one persistence write.
     */
    fun replaceAndStartItinerary(
        name: String,
        stops: List<HopItineraryStop>,
    ): HopItinerary {
        val cleanName = name.trim().ifEmpty { "Hop Tour" }
        var created: HopItinerary? = null
        var replacedActive = false
        var replacedIds: Set<String> = emptySet()
        val mutated = mutateSnapshot { snap ->
            replacedIds = snap.itineraries
                .filter { it.name.equals(cleanName, ignoreCase = true) }
                .mapTo(HashSet()) { it.id }
            replacedActive = snap.activeItineraryId != null && snap.activeItineraryId in replacedIds
            val (next, item) = HopItineraryReducer.replaceAndStartItinerary(
                snapshot = snap,
                name = cleanName,
                stops = stops,
                nowMs = clock(),
            )
            created = item
            next
        }
        if (mutated) {
            _state.update { current ->
                current.copy(
                    hudCollapsed = false,
                    activeTargetStopId = if (replacedActive) null else current.activeTargetStopId,
                    pendingCrossGridStop = if (
                        replacedActive ||
                        current.pendingCrossGridStop?.itineraryId in replacedIds
                    ) {
                        null
                    } else {
                        current.pendingCrossGridStop
                    },
                )
            }
        }
        return created ?: HopItineraryReducer.replaceAndStartItinerary(
            snapshot = HopItinerarySnapshot(),
            name = cleanName,
            stops = stops,
            nowMs = clock(),
        ).second
    }

    fun pauseActiveItinerary() {
        val _ = mutateSnapshot { snap ->
            if (snap.activeItineraryId == null) snap else snap.copy(activePaused = true)
        }
    }

    fun resumeActiveItinerary() {
        val _ = mutateSnapshot { snap ->
            if (snap.activeItineraryId == null) snap else snap.copy(activePaused = false)
        }
    }

    fun exitActiveItinerary() {
        if (mutateSnapshot { snap -> snap.copy(activeItineraryId = null, activePaused = false) }) {
            _state.update { it.copy(activeTargetStopId = null, pendingCrossGridStop = null) }
        }
    }

    fun toggleHudCollapsed() {
        _state.update { it.copy(hudCollapsed = !it.hudCollapsed) }
    }

    fun importTour(decoded: DecodedHopTour): HopItinerary = importTourWithResult(decoded).itinerary

    /**
     * Imports [decoded] into the bound account immediately, or stages it in memory when no
     * account is currently bound so it flushes on the next [bindAccount] call without writing
     * to a logged-out account or fallback file.
     */
    fun importTourWithResult(decoded: DecodedHopTour): HopTourImportResult = synchronized(lock) {
        val accountScope = boundAccountScope
        if (accountScope == null) {
            while (pendingPreLoginTours.size >= HopItineraryReducer.MAX_ITINERARIES) {
                val _ = pendingPreLoginTours.removeFirst()
            }
            pendingPreLoginTours.addLast(decoded)
            val (_, preview) = HopItineraryReducer.importTour(
                HopItinerarySnapshot(),
                decoded,
                nowMs = clock(),
            )
            return@synchronized HopTourImportResult(
                itinerary = preview,
                stagedForNextLogin = true,
            )
        }
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val (nextSnap, imported) = HopItineraryReducer.importTour(currentSnap, decoded, nowMs = clock())
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        HopTourImportResult(
            itinerary = imported,
            stagedForNextLogin = false,
        )
    }

    /** Teleports to the next unvisited (or deferred) stop in the active itinerary. */
    fun teleportToNextStop(): Boolean {
        val current = _state.value
        val active = current.activeItinerary ?: return false
        val stop = active.nextActionableStop() ?: return false
        if (current.activePaused) {
            resumeActiveItinerary()
        }
        return dispatchStopTeleport(active.id, stop)
    }

    /** Teleports directly to a specific stop in [itineraryId]. */
    fun teleportToStop(itineraryId: String, stopId: String): Boolean {
        val itinerary = _state.value.itineraries.firstOrNull { it.id == itineraryId } ?: return false
        val stop = itinerary.stops.firstOrNull { it.id == stopId } ?: return false
        return dispatchStopTeleport(itineraryId, stop)
    }

    /**
     * Skips the current actionable stop (marking it [HopStopStatus.DEFERRED] so it can be retried
     * later) and immediately teleports to the next open [HopStopStatus.PENDING] stop if available.
     */
    fun skipCurrentStop(): Boolean {
        val current = _state.value
        val active = current.activeItinerary ?: return false
        val stopToDefer = current.activeTargetStopId?.let { id ->
            active.stops.firstOrNull { it.id == id && it.status != HopStopStatus.VISITED }
        } ?: active.nextActionableStop() ?: return false

        var nextOpen: HopItineraryStop? = null
        val _ = mutateSnapshot { snap ->
            val (nextSnap, openStop) = HopItineraryReducer.deferStopAndSelectNextOpen(
                snapshot = snap,
                itineraryId = active.id,
                stopId = stopToDefer.id,
                nowMs = clock(),
            )
            nextOpen = openStop
            nextSnap
        }
        val target = nextOpen
        if (target != null) {
            return dispatchStopTeleport(active.id, target)
        }
        _state.update { it.copy(activeTargetStopId = null) }
        return false
    }

    /**
     * Defers [stopId] (or the active target stop when null) to [HopStopStatus.DEFERRED] and
     * immediately advances to the next open stop without waiting for `CODE_REGION_FULL`.
     */
    fun deferStopAndAdvance(stopId: String? = null): Boolean {
        val current = _state.value
        val active = current.activeItinerary ?: return false
        val stopToDefer = stopId?.let { id ->
            active.stops.firstOrNull { it.id == id && it.status != HopStopStatus.VISITED }
        } ?: current.activeTargetStopId?.let { id ->
            active.stops.firstOrNull { it.id == id && it.status != HopStopStatus.VISITED }
        } ?: active.nextActionableStop() ?: return false

        var nextOpen: HopItineraryStop? = null
        val _ = mutateSnapshot { snap ->
            val (nextSnap, openStop) = HopItineraryReducer.deferStopAndSelectNextOpen(
                snapshot = snap,
                itineraryId = active.id,
                stopId = stopToDefer.id,
                nowMs = clock(),
            )
            nextOpen = openStop
            nextSnap
        }
        val target = nextOpen
        if (target != null) {
            return dispatchStopTeleport(active.id, target)
        }
        _state.update { it.copy(activeTargetStopId = null) }
        return false
    }

    /**
     * Triggered from the full-region teleport failure banner: cancels the pending backoff retry,
     * marks the full stop [HopStopStatus.DEFERRED], and teleports immediately to the next open stop.
     */
    fun skipAndRetryLaterCurrentStop(): Boolean {
        cancelActiveTeleport()
        return skipCurrentStop()
    }

    /** Returns true when the teleport banner should offer Skip and Retry Later for a full stop. */
    fun canSkipAndRetryLater(teleportState: TeleportSessionState?): Boolean {
        if (teleportState == null || teleportState.phase != TeleportPhase.FAILED) return false
        val code = teleportState.reasonCode
        if (code != TeleportMessages.CODE_REGION_FULL && code != TeleportMessages.CODE_PARCEL_FULL) {
            return false
        }
        val active = _state.value.activeItinerary ?: return false
        if (_state.value.activePaused) return false
        return active.stops.any { it.status != HopStopStatus.VISITED }
    }

    /**
     * Observes [TeleportSessionState] updates and automatically marks the matching stop in the
     * active itinerary as [HopStopStatus.VISITED] upon [TeleportPhase.COMPLETED].
     */
    fun onTeleportSessionStateChanged(teleportState: TeleportSessionState?) {
        if (teleportState == null || teleportState.phase != TeleportPhase.COMPLETED) return
        if (teleportState.attemptId != 0L && teleportState.attemptId == lastCompletedAttemptId) return
        lastCompletedAttemptId = teleportState.attemptId
        synchronized(lock) {
            val activeScope = boundAccountScope
            if (activeScope != null && hydratedAccountScope != activeScope) {
                if (scope == null || serializedIoDispatcher == null) {
                    hydrateSyncLocked(activeScope)
                } else {
                    ensureHydratedLocked()
                }
            }
        }
        val activeId = _state.value.activeItineraryId ?: return
        val arrivedRegion = teleportState.regionName?.takeIf { it.isNotBlank() }
            ?: teleportState.destination.takeIf { it.isNotBlank() }
        val preferredStopId = _state.value.activeTargetStopId
        var markedStop: HopItineraryStop? = null
        val _ = mutateSnapshot { snap ->
            val (nextSnap, marked) = HopItineraryReducer.markArrivalVisited(
                snapshot = snap,
                itineraryId = activeId,
                arrivedRegionName = arrivedRegion,
                preferredStopId = preferredStopId,
                nowMs = clock(),
            )
            markedStop = marked
            nextSnap
        }
        if (markedStop != null && markedStop?.id == preferredStopId) {
            _state.update { it.copy(activeTargetStopId = null) }
        }
    }

    fun confirmCrossGridStopTeleport() {
        val prompt = _state.value.pendingCrossGridStop ?: return
        _state.update { it.copy(pendingCrossGridStop = null, activeTargetStopId = prompt.stop.id) }
        launchTeleport(prompt.stop)
    }

    fun dismissCrossGridStopTeleport() {
        _state.update { it.copy(pendingCrossGridStop = null) }
    }

    private fun dispatchStopTeleport(itineraryId: String, stop: HopItineraryStop): Boolean {
        val stopScope = stop.gridScope.trim().takeIf { it.isNotEmpty() }?.let(normalizeGridScope).orEmpty()
        val currentScope = normalizeGridScope(activeGridScopeProvider())
        if (stopScope.isNotEmpty() && currentScope.isNotEmpty() && !stopScope.equals(currentScope, ignoreCase = true)) {
            _state.update {
                it.copy(
                    pendingCrossGridStop = CrossGridHopStopPrompt(
                        itineraryId = itineraryId,
                        stop = stop,
                        stopGridScope = stopScope,
                        activeGridScope = currentScope,
                    ),
                )
            }
            return true
        }
        _state.update { it.copy(activeTargetStopId = stop.id) }
        launchTeleport(stop)
        return true
    }

    private fun mutateSnapshot(transform: (HopItinerarySnapshot) -> HopItinerarySnapshot): Boolean = synchronized(lock) {
        val accountScope = boundAccountScope ?: return false
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentUi = _state.value
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val nextSnap = transform(currentSnap)
        if (nextSnap == currentSnap) return true
        locallyMutatedInGeneration = true
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
            )
        }
        persistSnapshotLocked(accountScope, nextSnap)
        true
    }

    private fun persistSnapshotLocked(accountScope: String, snapshot: HopItinerarySnapshot) {
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            store.save(accountScope, snapshot)
            return
        }
        val key = scopeKey(accountScope)
        val alreadyQueued = pendingSavesByScope.containsKey(key)
        pendingSavesByScope[key] = PendingSave(accountScope = accountScope, snapshot = snapshot)
        if (alreadyQueued) return
        val _ = coroutineScope.launch(dispatcher) {
            val pending = synchronized(lock) {
                pendingSavesByScope.remove(key)
            } ?: return@launch
            store.save(pending.accountScope, pending.snapshot)
        }
    }

    private fun scopeKey(accountScope: String): String = accountScope.trim().lowercase(Locale.US)
}
