package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Debounces UI hover-height slider updates before dispatching a grid sync and cancels
 * any pending debounce immediately on disconnect or region transition start (teleport,
 * region crossing, or region handle change).
 */
internal class HoverSyncDebouncer(
    private val scope: CoroutineScope,
    private val delayMs: Long = DEFAULT_DELAY_MS,
    private val isConnected: () -> Boolean,
    private val currentRegionGeneration: () -> Long,
    private val syncToGrid: (Float) -> Unit,
) {
    private val lock = Any()
    private var hoverSyncJob: Job? = null

    /** True when a debounced hover-height grid sync is currently scheduled and active. */
    val isPending: Boolean
        get() = synchronized(lock) { hoverSyncJob?.isActive == true }

    /** Cancel and clear any pending debounced hover-height sync. */
    fun cancel() {
        val toCancel = synchronized(lock) {
            hoverSyncJob.also { hoverSyncJob = null }
        }
        toCancel?.cancel()
    }

    /**
     * Cancel any previous debounce and, when [syncImmediately] is false, schedule a
     * debounced grid sync guarded by connection state and the current region generation.
     */
    fun schedule(clampedMeters: Float, syncImmediately: Boolean) {
        if (syncImmediately) {
            cancel()
            return
        }
        val expectedRegionGeneration = currentRegionGeneration()
        val nextJob = scope.launch {
            delay(delayMs)
            val selfJob = coroutineContext[Job]
            val shouldSync = synchronized(lock) {
                if (hoverSyncJob === selfJob) {
                    hoverSyncJob = null
                }
                isConnected() && currentRegionGeneration() == expectedRegionGeneration
            }
            if (shouldSync) {
                syncToGrid(clampedMeters)
            }
        }
        val previous = synchronized(lock) {
            hoverSyncJob.also { hoverSyncJob = nextJob }
        }
        previous?.cancel()
    }

    /**
     * Observe session transition signals and cancel any pending hover debounce as soon
     * as a teleport, region crossing, or region change starts.
     */
    fun observeTransitions(
        regionTransitionGeneration: StateFlow<Long>,
        teleportSession: StateFlow<TeleportSessionState?>,
        region: StateFlow<RegionInfo?>,
    ) {
        scope.launch {
            regionTransitionGeneration.drop(1).collect {
                cancel()
            }
        }
        scope.launch {
            teleportSession.collect { tp ->
                if (tp != null && tp.active) {
                    cancel()
                }
            }
        }
        scope.launch {
            var lastRegionHandle: Long? = region.value?.handle
            region.collect { currentRegion ->
                val handle = currentRegion?.handle
                if (handle != null && lastRegionHandle != null && handle != lastRegionHandle) {
                    cancel()
                }
                lastRegionHandle = handle
            }
        }
    }

    /** Convenience wrapper observing all transition flows from a [ViewerSession]. */
    fun observeSession(session: ViewerSession) {
        observeTransitions(
            regionTransitionGeneration = session.hoverSyncRegionGeneration,
            teleportSession = session.teleportSession,
            region = session.region,
        )
    }

    companion object {
        const val DEFAULT_DELAY_MS: Long = 220L

        /** Build a debouncer wired to [session]'s connection state, region generation, and hover sync. */
        fun forSession(scope: CoroutineScope, session: ViewerSession): HoverSyncDebouncer = HoverSyncDebouncer(
            scope = scope,
            isConnected = { session.state.value == ConnectionState.CONNECTED },
            currentRegionGeneration = { session.hoverSyncRegionGeneration.value },
            syncToGrid = { clamped -> session.setLocalHoverHeight(clamped, syncToGrid = true) },
        )
    }
}
