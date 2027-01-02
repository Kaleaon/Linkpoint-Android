package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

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

/** Auto-armed Area Search preset derived from an active hunt stop arrival or Hunt Prim tap. */
data class HuntAreaSearchRequest(
    val itineraryId: String,
    val stopId: String,
    val stopTitle: String,
    val regionName: String,
    val keyword: String,
    val maxPriceLinden: Int? = null,
    val clueText: String? = null,
    val explicitTrigger: Boolean = false,
    val requestNonce: Long = 0L,
)

/** Immutable UI state exposed by [HopItineraryController] to Places, Calendar, HUD pill, and Teleport banner. */
data class HopItineraryUiState(
    val itineraries: List<HopItinerary> = emptyList(),
    val activeItineraryId: String? = null,
    val activePaused: Boolean = false,
    val hudCollapsed: Boolean = false,
    val activeTargetStopId: String? = null,
    val pendingCrossGridStop: CrossGridHopStopPrompt? = null,
    val arrivedStopId: String? = null,
    val armedHuntSearch: HuntAreaSearchRequest? = null,
) {
    val activeItinerary: HopItinerary?
        get() = activeItineraryId?.let { id -> itineraries.firstOrNull { it.id == id } }

    val nextActionableStop: HopItineraryStop?
        get() = activeItinerary?.nextActionableStop()

    val arrivedStop: HopItineraryStop?
        get() = arrivedStopId?.let { id -> activeItinerary?.stops?.firstOrNull { it.id == id } }

    /**
     * Stop to display in the HUD pill and use for active hunt actions: prefers the stop the avatar
     * just arrived at when it belongs to the active itinerary, falling back to [nextActionableStop].
     */
    val activeDisplayStop: HopItineraryStop?
        get() = arrivedStop ?: nextActionableStop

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
    private var openPanelCount: Int = 0
    private var lastCompletedAttemptId: Long = -1L
    private var nextHuntSearchNonce: Long = 1L
    private val pendingPreLoginTours = ArrayDeque<DecodedHopTour>()

    private val _state = MutableStateFlow(HopItineraryUiState())
    val state: StateFlow<HopItineraryUiState> = _state.asStateFlow()

    private val snapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = store::load,
        saveToDisk = store::save,
        clearAccountOnDisk = store::clearAccount,
        clearGridOnDisk = store::clearGrid,
        matchesGrid = HopItineraryStore::matchesGrid,
        currentSnapshot = {
            val currentUi = _state.value
            HopItinerarySnapshot(
                itineraries = currentUi.itineraries,
                activeItineraryId = currentUi.activeItineraryId,
                activePaused = currentUi.activePaused,
            )
        },
        publishSnapshot = { snapshot, _ ->
            _state.update {
                it.copy(
                    itineraries = snapshot.itineraries,
                    activeItineraryId = snapshot.activeItineraryId,
                    activePaused = snapshot.activePaused,
                )
            }
        },
        onAccountCleared = {
            lastCompletedAttemptId = -1L
            _state.value = HopItineraryUiState()
        },
        onDehydrated = {
            _state.value = HopItineraryUiState()
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = snapshotStore.isAccountBound

    /**
     * Binds [accountScope] without reading persisted itineraries from disk in async mode,
     * cancelling any in-flight hydration and clearing stale prior-account state on account change.
     * If [pendingPreLoginTours] is non-empty, triggers asynchronous hydration immediately to flush
     * staged pre-login tours onto the hydrated snapshot.
     */
    fun bindAccount(accountScope: String) {
        synchronized(snapshotStore.lock) {
            lastCompletedAttemptId = -1L
            snapshotStore.bindAccount(accountScope)
            if (snapshotStore.isAccountBound && pendingPreLoginTours.isNotEmpty()) {
                snapshotStore.runAfterHydration { flushPendingPreLoginTours() }
            }
        }
    }

    /**
     * Idempotently hydrates persisted itineraries for the bound account asynchronously when a
     * [scope] is provided. Discards stale results if the bound account changes, resets, or is
     * trimmed while in-flight, and replays queued local mutations onto the loaded disk snapshot.
     */
    fun ensureHydrated() {
        snapshotStore.ensureHydrated()
    }

    /** Marks a hop itinerary UI panel as open and triggers hydration if needed. */
    fun onPanelOpened() {
        synchronized(snapshotStore.lock) {
            openPanelCount += 1
            snapshotStore.ensureHydrated()
        }
    }

    /** Marks a hop itinerary UI panel as closed so aggressive trims may dehydrate idle tours. */
    fun onPanelClosed() {
        synchronized(snapshotStore.lock) {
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
        synchronized(snapshotStore.lock) {
            val current = _state.value
            val hasActiveTour = current.activeItineraryId != null || current.activeTargetStopId != null
            if (openPanelCount > 0 || hasActiveTour) {
                return
            }
            if (tier.isAggressive) {
                snapshotStore.dehydrate()
            } else if (current.pendingCrossGridStop != null) {
                _state.value = current.copy(pendingCrossGridStop = null)
            }
        }
    }

    private fun flushPendingPreLoginTours() {
        val stagedTours = synchronized(snapshotStore.lock) {
            if (pendingPreLoginTours.isEmpty()) return
            val copy = ArrayList(pendingPreLoginTours)
            pendingPreLoginTours.clear()
            copy
        }
        val now = clock()
        val _ = mutateSnapshot { snap ->
            var next = snap
            for (staged in stagedTours) {
                val (updated, _) = HopItineraryReducer.importTour(next, staged, nowMs = now)
                next = updated
            }
            next
        }
    }

    /** Clears the bound account scope and in-memory itinerary UI state on logout or disconnect. */
    fun reset() {
        snapshotStore.reset()
    }

    /**
     * Evicts matching in-memory itinerary state if [accountScope] is currently bound and drops any
     * queued background saves for [accountScope] without performing disk I/O.
     */
    internal fun evictAccountInMemory(accountScope: String) {
        snapshotStore.evictAccountInMemory(accountScope)
    }

    /**
     * Evicts matching in-memory itinerary state if [accountScope] is currently bound and removes
     * all persisted hop itinerary files for [accountScope].
     */
    fun clearAccount(accountScope: String) {
        snapshotStore.clearAccount(accountScope)
    }

    /**
     * Evicts matching in-memory itinerary state synchronously and awaits removal of all persisted
     * hop itinerary files for [accountScope] on the serialized I/O dispatcher when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        snapshotStore.clearAccountAndAwait(accountScope)
    }

    /**
     * Evicts matching in-memory itinerary state if the bound account belongs to [gridCacheKey]
     * and purges all persisted hop itinerary directories for that grid.
     */
    fun clearGrid(gridCacheKey: String) {
        snapshotStore.clearGrid(gridCacheKey)
    }

    /**
     * Evicts matching in-memory itinerary state synchronously and awaits purging of all persisted
     * hop itinerary directories for [gridCacheKey] on the serialized I/O dispatcher when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        snapshotStore.clearGridAndAwait(gridCacheKey)
    }

    fun createItinerary(
        name: String,
        eventEndsAtMs: Long? = null,
    ): HopItinerary {
        val id = UUID.randomUUID().toString()
        val now = clock()
        var created: HopItinerary? = null
        val _ = mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.createItinerary(
                snapshot = snap,
                name = name,
                nowMs = now,
                id = id,
                eventEndsAtMs = eventEndsAtMs,
            )
            if (created == null) {
                created = item
            }
            next
        }
        return created ?: HopItineraryReducer.createItinerary(
            snapshot = HopItinerarySnapshot(),
            name = name,
            nowMs = now,
            id = id,
            eventEndsAtMs = eventEndsAtMs,
        ).second
    }

    fun renameItinerary(itineraryId: String, newName: String) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.renameItinerary(snap, itineraryId, newName, nowMs = now)
        }
    }

    fun moveItinerary(itineraryId: String, delta: Int) {
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.moveItinerary(snap, itineraryId, delta)
        }
    }

    fun duplicateItinerary(itineraryId: String, copySuffix: String = "(Copy)"): HopItinerary? {
        val now = clock()
        var duplicated: HopItinerary? = null
        val _ = mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.duplicateItinerary(snap, itineraryId, copySuffix, nowMs = now)
            if (duplicated == null) {
                duplicated = item
            }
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
    fun deleteItineraryWithUndo(itineraryId: String): DeletedHopItinerary? = synchronized(snapshotStore.lock) {
        val accountScope = snapshotStore.boundAccountScopeOrNull() ?: return@synchronized null
        snapshotStore.hydrateIfSyncLocked()
        val currentUi = _state.value
        val originalIndex = currentUi.itineraries.indexOfFirst { it.id == itineraryId }
        if (originalIndex < 0) return@synchronized null
        val removed = currentUi.itineraries[originalIndex]
        val wasActive = currentUi.activeItineraryId == itineraryId
        val wasPaused = wasActive && currentUi.activePaused
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.deleteItinerary(snap, itineraryId)
        }
        _state.update {
            it.copy(
                activeTargetStopId = if (wasActive) null else it.activeTargetStopId,
                pendingCrossGridStop = if (it.pendingCrossGridStop?.itineraryId == itineraryId) {
                    null
                } else {
                    it.pendingCrossGridStop
                },
            )
        }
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
    fun restoreItinerary(deleted: DeletedHopItinerary): Boolean = synchronized(snapshotStore.lock) {
        val accountScope = snapshotStore.boundAccountScopeOrNull() ?: return@synchronized false
        if (!accountScope.equals(deleted.accountScope, ignoreCase = true)) return@synchronized false
        snapshotStore.hydrateIfSyncLocked()
        if (_state.value.itineraries.any { it.id == deleted.itinerary.id }) return@synchronized false
        var changed = false
        val _ = mutateSnapshot { snap ->
            val next = HopItineraryReducer.restoreItinerary(
                snapshot = snap,
                itinerary = deleted.itinerary,
                index = deleted.originalIndex,
                wasActive = deleted.wasActive,
                wasPaused = deleted.wasPaused,
            )
            if (next != snap) {
                changed = true
            }
            next
        }
        changed || !snapshotStore.isBoundAccountHydrated()
    }

    fun addStop(
        itineraryId: String?,
        stop: HopItineraryStop,
        defaultItineraryName: String = "My Hop Tour",
    ): HopItinerary {
        if (!isAccountBound) {
            val now = clock()
            val (createdSnap, created) = HopItineraryReducer.createItinerary(
                HopItinerarySnapshot(),
                defaultItineraryName,
                nowMs = now,
            )
            return HopItineraryReducer.addStop(createdSnap, created.id, stop, nowMs = now)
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
        val now = clock()
        val mutated = mutateSnapshot { snap ->
            HopItineraryReducer.addStop(snap, resolvedId, stop, nowMs = now)
        }
        return if (mutated) {
            _state.value.itineraries.firstOrNull { it.id == resolvedId }
                ?: HopItinerary(
                    id = resolvedId,
                    name = defaultItineraryName,
                    stops = listOf(stop),
                    createdAtMs = now,
                    updatedAtMs = now,
                )
        } else {
            HopItinerary(
                id = resolvedId,
                name = defaultItineraryName,
                stops = listOf(stop),
                createdAtMs = now,
                updatedAtMs = now,
            )
        }
    }

    fun removeStop(itineraryId: String, stopId: String) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.removeStop(snap, itineraryId, stopId, nowMs = now)
        }
    }

    /**
     * Removes [stopId] from [itineraryId] and returns a [DeletedHopStop] undo token capturing its
     * original index and stop state, or `null` if unbound or the tour/stop does not exist.
     */
    fun removeStopWithUndo(itineraryId: String, stopId: String): DeletedHopStop? = synchronized(snapshotStore.lock) {
        val accountScope = snapshotStore.boundAccountScopeOrNull() ?: return@synchronized null
        snapshotStore.hydrateIfSyncLocked()
        val currentUi = _state.value
        val itinerary = currentUi.itineraries.firstOrNull { it.id == itineraryId } ?: return@synchronized null
        val originalIndex = itinerary.stops.indexOfFirst { it.id == stopId }
        if (originalIndex < 0) return@synchronized null
        val removed = itinerary.stops[originalIndex]
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.removeStop(snap, itineraryId, stopId, nowMs = now)
        }
        _state.update {
            it.copy(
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
    fun restoreStop(deleted: DeletedHopStop): Boolean = synchronized(snapshotStore.lock) {
        val accountScope = snapshotStore.boundAccountScopeOrNull() ?: return@synchronized false
        if (!accountScope.equals(deleted.accountScope, ignoreCase = true)) return@synchronized false
        snapshotStore.hydrateIfSyncLocked()
        if (snapshotStore.isBoundAccountHydrated()) {
            val target = _state.value.itineraries.firstOrNull { it.id == deleted.itineraryId } ?: return@synchronized false
            if (target.stops.any { it.id == deleted.stop.id }) return@synchronized false
        }
        val now = clock()
        var changed = false
        val _ = mutateSnapshot { snap ->
            val next = HopItineraryReducer.restoreStop(
                snapshot = snap,
                itineraryId = deleted.itineraryId,
                stop = deleted.stop,
                index = deleted.originalIndex,
                nowMs = now,
            )
            if (next != snap) {
                changed = true
            }
            next
        }
        changed || !snapshotStore.isBoundAccountHydrated()
    }

    fun moveStop(itineraryId: String, stopId: String, delta: Int) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.moveStop(snap, itineraryId, stopId, delta, nowMs = now)
        }
    }

    fun toggleStopVisited(itineraryId: String, stopId: String) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.toggleStopVisited(snap, itineraryId, stopId, nowMs = now)
        }
    }

    /** Toggles the hunt prize-claimed state for [stopId] inside [itineraryId]. */
    fun toggleStopPrizeClaimed(itineraryId: String, stopId: String) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.toggleStopPrizeClaimed(snap, itineraryId, stopId, nowMs = now)
        }
    }

    /** Explicitly sets the hunt prize-claimed state for [stopId] inside [itineraryId]. */
    fun markStopPrizeClaimed(
        itineraryId: String,
        stopId: String,
        claimed: Boolean = true,
    ) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.setStopPrizeClaimed(
                snapshot = snap,
                itineraryId = itineraryId,
                stopId = stopId,
                claimed = claimed,
                nowMs = now,
            )
        }
    }

    /** Marks the matching stop ID's hunt prize claimed across all itineraries when [stopId] is found. */
    fun markHuntStopPrizeClaimedByStopId(
        stopId: String,
        claimed: Boolean = true,
    ): Boolean {
        val cleanId = stopId.trim()
        if (cleanId.isEmpty()) return false
        val targetItinerary = _state.value.itineraries.firstOrNull { itinerary ->
            itinerary.stops.any { it.id == cleanId }
        } ?: return false
        markStopPrizeClaimed(targetItinerary.id, cleanId, claimed = claimed)
        return true
    }

    /**
     * Arms an Area Search hunt preset for [stopId] (or the current [HopItineraryUiState.activeDisplayStop]).
     * Returns the armed [HuntAreaSearchRequest], or `null` when no active itinerary stop is available.
     */
    fun armHuntPrimSearch(
        stopId: String? = null,
        explicitTrigger: Boolean = true,
    ): HuntAreaSearchRequest? {
        val current = _state.value
        val active = current.activeItinerary ?: return null
        val stop = stopId?.let { id -> active.stops.firstOrNull { it.id == id } }
            ?: current.activeDisplayStop
            ?: return null
        val request = buildHuntSearchRequest(
            itineraryId = active.id,
            stop = stop,
            explicitTrigger = explicitTrigger,
        )
        _state.update {
            it.copy(
                arrivedStopId = stop.id,
                armedHuntSearch = request,
            )
        }
        return request
    }

    /** Clears the currently armed hunt Area Search request. */
    fun clearArmedHuntSearch() {
        _state.update { it.copy(armedHuntSearch = null) }
    }

    fun startItinerary(itineraryId: String) {
        if (snapshotStore.isBoundAccountHydrated() && _state.value.itineraries.none { it.id == itineraryId }) return
        var started = false
        if (
            mutateSnapshot { snap ->
                if (snap.itineraries.none { it.id == itineraryId }) {
                    snap
                } else {
                    started = true
                    snap.copy(activeItineraryId = itineraryId, activePaused = false)
                }
            } && started
        ) {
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
        val id = UUID.randomUUID().toString()
        val now = clock()
        var created: HopItinerary? = null
        var replacedActive = false
        var replacedIds: Set<String> = emptySet()
        val mutated = mutateSnapshot { snap ->
            val matchingIds = snap.itineraries
                .filter { it.name.equals(cleanName, ignoreCase = true) }
                .mapTo(HashSet()) { it.id }
            if (created == null) {
                replacedIds = matchingIds
                replacedActive = snap.activeItineraryId != null && snap.activeItineraryId in matchingIds
            }
            val (next, item) = HopItineraryReducer.replaceAndStartItinerary(
                snapshot = snap,
                name = cleanName,
                stops = stops,
                nowMs = now,
                id = id,
            )
            if (created == null) {
                created = item
            }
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
            nowMs = now,
            id = id,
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
            _state.update {
                it.copy(
                    activeTargetStopId = null,
                    pendingCrossGridStop = null,
                    arrivedStopId = null,
                    armedHuntSearch = null,
                )
            }
        }
    }

    fun toggleHudCollapsed() {
        _state.update { it.copy(hudCollapsed = !it.hudCollapsed) }
    }

    fun importTour(decoded: DecodedHopTour): HopItinerary = importTourWithResult(decoded).itinerary

    /**
     * Imports [decoded] into the bound account immediately (merging behind the hydration barrier
     * when unhydrated), or stages it in memory when no account is currently bound so it flushes on
     * the next [bindAccount] call without writing to a logged-out account or fallback file.
     */
    fun importTourWithResult(decoded: DecodedHopTour): HopTourImportResult = synchronized(snapshotStore.lock) {
        val now = clock()
        val (_, imported) = HopItineraryReducer.importTour(
            HopItinerarySnapshot(),
            decoded,
            nowMs = now,
        )
        if (!snapshotStore.isAccountBound) {
            while (pendingPreLoginTours.size >= HopItineraryReducer.MAX_ITINERARIES) {
                val _ = pendingPreLoginTours.removeFirst()
            }
            pendingPreLoginTours.addLast(decoded)
            return@synchronized HopTourImportResult(
                itinerary = imported,
                stagedForNextLogin = true,
            )
        }
        val _ = mutateSnapshot { snap ->
            HopItineraryReducer.restoreItinerary(
                snapshot = snap,
                itinerary = imported,
                index = 0,
                wasActive = false,
                wasPaused = false,
            )
        }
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
        _state.update { it.copy(arrivedStopId = null) }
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
        val shouldProcess = synchronized(snapshotStore.lock) {
            if (teleportState.attemptId != 0L && teleportState.attemptId == lastCompletedAttemptId) {
                false
            } else {
                lastCompletedAttemptId = teleportState.attemptId
                true
            }
        }
        if (!shouldProcess) return
        val arrivedRegion = teleportState.regionName?.takeIf { it.isNotBlank() }
            ?: teleportState.destination.takeIf { it.isNotBlank() }
        val now = clock()
        snapshotStore.runAfterHydration { hydratedSnap ->
            val activeId = hydratedSnap.activeItineraryId ?: return@runAfterHydration
            val preferredStopId = _state.value.activeTargetStopId
            var markedStop: HopItineraryStop? = null
            val _ = mutateSnapshot { snap ->
                val (nextSnap, marked) = HopItineraryReducer.markArrivalVisited(
                    snapshot = snap,
                    itineraryId = activeId,
                    arrivedRegionName = arrivedRegion,
                    preferredStopId = preferredStopId,
                    nowMs = now,
                )
                markedStop = marked
                nextSnap
            }
            if (markedStop != null) {
                val arrived = markedStop!!
                val activeItinerary = _state.value.itineraries.firstOrNull { it.id == activeId }
                val shouldAutoArm = arrived.hasHuntHint || activeItinerary?.isHunt == true
                val armedRequest = if (shouldAutoArm) {
                    buildHuntSearchRequest(
                        itineraryId = activeId,
                        stop = arrived,
                        explicitTrigger = false,
                    )
                } else {
                    null
                }
                _state.update { current ->
                    current.copy(
                        activeTargetStopId = if (arrived.id == preferredStopId) null else current.activeTargetStopId,
                        arrivedStopId = if (shouldAutoArm) arrived.id else current.arrivedStopId,
                        armedHuntSearch = armedRequest ?: current.armedHuntSearch,
                    )
                }
            }
        }
    }

    private fun buildHuntSearchRequest(
        itineraryId: String,
        stop: HopItineraryStop,
        explicitTrigger: Boolean,
    ): HuntAreaSearchRequest {
        val nonce = synchronized(snapshotStore.lock) { nextHuntSearchNonce++ }
        return HuntAreaSearchRequest(
            itineraryId = itineraryId,
            stopId = stop.id,
            stopTitle = stop.title,
            regionName = stop.regionName,
            keyword = stop.primSearchKeyword?.trim().orEmpty(),
            maxPriceLinden = stop.maxPriceLinden?.takeIf { it >= 0 },
            clueText = stop.clueText?.trim()?.takeIf { it.isNotEmpty() },
            explicitTrigger = explicitTrigger,
            requestNonce = nonce,
        )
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

    private fun mutateSnapshot(transform: (HopItinerarySnapshot) -> HopItinerarySnapshot): Boolean = snapshotStore.mutate(transform)
}
