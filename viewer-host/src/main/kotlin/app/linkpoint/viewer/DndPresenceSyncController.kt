package app.linkpoint.viewer

import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Maps reactive Android OS Do Not Disturb state ([osDndActive]) to Second Life resident presence
 * ([PresenceStatus.BUSY] / [PresenceStatus.ONLINE]) when the opt-in [syncEnabled] preference is
 * active.
 *
 * Guardrails:
 * - Debounces rapid OS DND transitions by [debounceMs] (default 500 ms) so simulator `AgentUpdate`
 *   and animation packets are never spammed.
 * - Tracks whether [PresenceStatus.BUSY] was entered by OS DND sync ([busySetByOsDndSync]) and
 *   never overwrites explicit manual Busy or Away selections made before or during DND.
 * - Observes [isSessionConnected] so offline startup or disconnects do not apply stale presence or
 *   ownership, and reconnects reconcile the current OS DND state once connected.
 */
class DndPresenceSyncController(
    private val scope: CoroutineScope,
    private val osDndActive: StateFlow<Boolean>,
    private val syncEnabled: StateFlow<Boolean>,
    private val currentStatus: () -> PresenceStatus,
    private val isAutoAwayActive: () -> Boolean = { false },
    private val onApplyOsDndPresence: (PresenceStatus) -> Unit,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val isSessionConnected: Flow<Boolean> = flowOf(true),
) {
    private val stateLock = Any()
    private val _busySetByOsDndSync = MutableStateFlow(false)

    /** True when the resident's current [PresenceStatus.BUSY] state was set by OS DND sync. */
    val busySetByOsDndSync: StateFlow<Boolean> = _busySetByOsDndSync.asStateFlow()

    private var collectJob: Job? = null

    /** Starts observing [osDndActive], [syncEnabled], and [isSessionConnected] (idempotent). */
    fun start() {
        synchronized(stateLock) {
            if (collectJob?.isActive == true) return
            collectJob = scope.launch {
                combine(osDndActive, syncEnabled, isSessionConnected) { dnd, enabled, connected ->
                    Triple(dnd, enabled, connected)
                }
                    .distinctUntilChanged()
                    .collectLatest { (dnd, enabled, connected) ->
                        if (!connected) return@collectLatest
                        if (debounceMs > 0L) {
                            delay(debounceMs)
                        }
                        evaluateTransition(osDnd = dnd, enabled = enabled)
                    }
            }
        }
    }

    /** Stops observing OS DND state changes. */
    fun stop() {
        val job = synchronized(stateLock) {
            val active = collectJob
            collectJob = null
            active
        }
        job?.cancel()
    }

    /**
     * Records an explicit manual presence selection by the user. Immediately releases OS DND sync
     * ownership so turning OS DND off later never overwrites the user's manual choice.
     */
    fun onManualPresenceSelected(
        @Suppress("UNUSED_PARAMETER") status: PresenceStatus,
    ) {
        synchronized(stateLock) {
            _busySetByOsDndSync.value = false
        }
    }

    private fun evaluateTransition(osDnd: Boolean, enabled: Boolean) {
        val targetStatus: PresenceStatus? = synchronized(stateLock) {
            if (enabled && osDnd) {
                val status = currentStatus()
                val canAutoEnterBusy = status == PresenceStatus.ONLINE ||
                    (status == PresenceStatus.AWAY && isAutoAwayActive())
                if (canAutoEnterBusy) {
                    _busySetByOsDndSync.value = true
                    PresenceStatus.BUSY
                } else {
                    null
                }
            } else {
                val wasSetBySync = _busySetByOsDndSync.value
                _busySetByOsDndSync.value = false
                if (wasSetBySync && currentStatus() == PresenceStatus.BUSY) {
                    PresenceStatus.ONLINE
                } else {
                    null
                }
            }
        }
        if (targetStatus != null) {
            onApplyOsDndPresence(targetStatus)
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 500L
    }
}
