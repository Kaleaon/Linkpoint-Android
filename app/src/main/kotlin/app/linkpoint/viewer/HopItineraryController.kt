package app.linkpoint.viewer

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
) {
    private val lock = Any()
    private var boundAccountScope: String = "default"
    private var lastCompletedAttemptId: Long = -1L

    private val _state = MutableStateFlow(HopItineraryUiState())
    val state: StateFlow<HopItineraryUiState> = _state.asStateFlow()

    fun bindAccount(accountScope: String) {
        val normalized = accountScope.trim().ifEmpty { "default" }
        val loaded = synchronized(lock) {
            boundAccountScope = normalized
            store.load(normalized)
        }
        _state.value = HopItineraryUiState(
            itineraries = loaded.itineraries,
            activeItineraryId = loaded.activeItineraryId,
            activePaused = loaded.activePaused,
            hudCollapsed = false,
            activeTargetStopId = null,
            pendingCrossGridStop = null,
        )
    }

    fun createItinerary(name: String): HopItinerary {
        var created: HopItinerary? = null
        mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.createItinerary(snap, name, nowMs = clock())
            created = item
            next
        }
        return created!!
    }

    fun renameItinerary(itineraryId: String, newName: String) {
        mutateSnapshot { snap ->
            HopItineraryReducer.renameItinerary(snap, itineraryId, newName, nowMs = clock())
        }
    }

    fun moveItinerary(itineraryId: String, delta: Int) {
        mutateSnapshot { snap ->
            HopItineraryReducer.moveItinerary(snap, itineraryId, delta)
        }
    }

    fun duplicateItinerary(itineraryId: String, copySuffix: String = "(Copy)"): HopItinerary? {
        var duplicated: HopItinerary? = null
        mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.duplicateItinerary(snap, itineraryId, copySuffix, nowMs = clock())
            duplicated = item
            next
        }
        return duplicated
    }

    fun deleteItinerary(itineraryId: String) {
        mutateSnapshot { snap ->
            HopItineraryReducer.deleteItinerary(snap, itineraryId)
        }
    }

    fun addStop(
        itineraryId: String?,
        stop: HopItineraryStop,
        defaultItineraryName: String = "My Hop Tour",
    ): HopItinerary {
        var targetId = itineraryId
            ?: _state.value.activeItineraryId
            ?: _state.value.itineraries.firstOrNull()?.id
        if (targetId == null) {
            targetId = createItinerary(defaultItineraryName).id
        }
        val resolvedId = targetId
        mutateSnapshot { snap ->
            HopItineraryReducer.addStop(snap, resolvedId, stop, nowMs = clock())
        }
        return _state.value.itineraries.first { it.id == resolvedId }
    }

    fun removeStop(itineraryId: String, stopId: String) {
        mutateSnapshot { snap ->
            HopItineraryReducer.removeStop(snap, itineraryId, stopId, nowMs = clock())
        }
    }

    fun moveStop(itineraryId: String, stopId: String, delta: Int) {
        mutateSnapshot { snap ->
            HopItineraryReducer.moveStop(snap, itineraryId, stopId, delta, nowMs = clock())
        }
    }

    fun toggleStopVisited(itineraryId: String, stopId: String) {
        mutateSnapshot { snap ->
            HopItineraryReducer.toggleStopVisited(snap, itineraryId, stopId, nowMs = clock())
        }
    }

    fun startItinerary(itineraryId: String) {
        if (_state.value.itineraries.none { it.id == itineraryId }) return
        mutateSnapshot { snap ->
            snap.copy(activeItineraryId = itineraryId, activePaused = false)
        }
        _state.update { it.copy(hudCollapsed = false) }
    }

    fun pauseActiveItinerary() {
        mutateSnapshot { snap ->
            if (snap.activeItineraryId == null) snap else snap.copy(activePaused = true)
        }
    }

    fun resumeActiveItinerary() {
        mutateSnapshot { snap ->
            if (snap.activeItineraryId == null) snap else snap.copy(activePaused = false)
        }
    }

    fun exitActiveItinerary() {
        mutateSnapshot { snap ->
            snap.copy(activeItineraryId = null, activePaused = false)
        }
        _state.update { it.copy(activeTargetStopId = null, pendingCrossGridStop = null) }
    }

    fun toggleHudCollapsed() {
        _state.update { it.copy(hudCollapsed = !it.hudCollapsed) }
    }

    fun importTour(decoded: DecodedHopTour): HopItinerary {
        var imported: HopItinerary? = null
        mutateSnapshot { snap ->
            val (next, item) = HopItineraryReducer.importTour(snap, decoded, nowMs = clock())
            imported = item
            next
        }
        return imported!!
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
        mutateSnapshot { snap ->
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
        val activeId = _state.value.activeItineraryId ?: return
        val arrivedRegion = teleportState.regionName?.takeIf { it.isNotBlank() }
            ?: teleportState.destination.takeIf { it.isNotBlank() }
        val preferredStopId = _state.value.activeTargetStopId
        var markedStop: HopItineraryStop? = null
        mutateSnapshot { snap ->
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

    private fun mutateSnapshot(transform: (HopItinerarySnapshot) -> HopItinerarySnapshot) {
        val currentUi = _state.value
        val currentSnap = HopItinerarySnapshot(
            itineraries = currentUi.itineraries,
            activeItineraryId = currentUi.activeItineraryId,
            activePaused = currentUi.activePaused,
        )
        val nextSnap = transform(currentSnap)
        synchronized(lock) {
            store.save(boundAccountScope, nextSnap)
        }
        _state.update {
            it.copy(
                itineraries = nextSnap.itineraries,
                activeItineraryId = nextSnap.activeItineraryId,
                activePaused = nextSnap.activePaused,
            )
        }
    }
}
