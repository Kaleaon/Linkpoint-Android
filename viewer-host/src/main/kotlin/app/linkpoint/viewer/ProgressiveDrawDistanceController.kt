package app.linkpoint.viewer

import app.linkpoint.viewer.world.RenderSettingBounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Strictly in-memory session-override state for progressive draw distance stepping.
 *
 * Modeled on [SafeArrivalOverrideState]: never mutates persisted `Prefs.drawDistanceMeters`.
 * While active after login or region arrival, caps the effective draw distance starting at
 * [RenderSettingBounds.PROGRESSIVE_DRAW_DISTANCE_START_METERS] (32 m) and doubles each interval
 * until reaching the saved target draw distance.
 */
data class ProgressiveDrawDistanceState(
    val active: Boolean = false,
    val currentDrawDistanceMeters: Float? = null,
    val targetDrawDistanceMeters: Float? = null,
) {
    /** Constrained draw distance while progressive stepping is active; never raises a lower saved cap. */
    fun effectiveDrawDistanceMeters(savedDrawDistanceMeters: Float): Float {
        val current = currentDrawDistanceMeters
        return if (active && current != null) {
            minOf(savedDrawDistanceMeters, current)
        } else {
            savedDrawDistanceMeters
        }
    }
}

/**
 * Composes [SafeArrivalOverrideState] and [ProgressiveDrawDistanceState] by taking the minimum of
 * both caps so Safe Arrival never expands draw distance past 64 m and progressive stepping never
 * raises draw distance above the saved preference.
 */
fun resolveEffectiveDrawDistanceMeters(
    savedDrawDistanceMeters: Float,
    safeArrivalState: SafeArrivalOverrideState,
    progressiveState: ProgressiveDrawDistanceState,
): Float = minOf(
    safeArrivalState.effectiveDrawDistanceMeters(savedDrawDistanceMeters),
    progressiveState.effectiveDrawDistanceMeters(savedDrawDistanceMeters),
)

/**
 * Stateful strictly-in-memory controller backing [ViewerHost.progressiveDrawDistanceState].
 *
 * Starts stepping at `minOf(32f, targetMeters)` on login or region change and doubles the active
 * far clip (`32 -> 64 -> 128 -> target`) on a configurable interval (`5s..30s`) without mutating
 * persisted preferences. Cancels immediately on manual draw distance edits, toggle-off, disconnect,
 * or rapid back-to-back teleports before starting a new ramp.
 */
class ProgressiveDrawDistanceController(
    private val scope: CoroutineScope,
    private val onStateChanged: (ProgressiveDrawDistanceState) -> Unit = {},
) {
    private val lock = Any()
    private val _state = MutableStateFlow(ProgressiveDrawDistanceState())
    val state: StateFlow<ProgressiveDrawDistanceState> = _state.asStateFlow()

    val isActive: Boolean
        get() = _state.value.active

    private var steppingJob: Job? = null
    private var generation: Long = 0L

    fun start(
        targetDrawDistanceMeters: Float,
        intervalSeconds: Int,
    ) {
        if (!targetDrawDistanceMeters.isFinite()) {
            cancel()
            return
        }
        val clampedTarget = RenderSettingBounds.clampDrawDistance(targetDrawDistanceMeters)
        val startMeters = minOf(RenderSettingBounds.PROGRESSIVE_DRAW_DISTANCE_START_METERS, clampedTarget)
        if (clampedTarget <= RenderSettingBounds.PROGRESSIVE_DRAW_DISTANCE_START_METERS) {
            cancel()
            return
        }
        val intervalMs = RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(intervalSeconds) * 1_000L

        val nextState = ProgressiveDrawDistanceState(
            active = true,
            currentDrawDistanceMeters = startMeters,
            targetDrawDistanceMeters = clampedTarget,
        )
        val runGeneration: Long
        val changed: Boolean
        synchronized(lock) {
            steppingJob?.cancel()
            steppingJob = null
            generation += 1L
            runGeneration = generation
            changed = _state.value != nextState
            _state.value = nextState
            steppingJob = scope.launch {
                var current = startMeters
                while (current < clampedTarget) {
                    delay(intervalMs)
                    val next = minOf(current * 2f, clampedTarget)
                    if (next >= clampedTarget) {
                        completeIfGenerationMatches(runGeneration)
                        return@launch
                    } else {
                        current = next
                        val steppedState = ProgressiveDrawDistanceState(
                            active = true,
                            currentDrawDistanceMeters = current,
                            targetDrawDistanceMeters = clampedTarget,
                        )
                        if (!updateIfGenerationMatches(runGeneration, steppedState)) {
                            return@launch
                        }
                    }
                }
            }
        }
        if (changed) {
            onStateChanged(nextState)
        }
    }

    fun cancel() {
        val cleared = ProgressiveDrawDistanceState()
        val changed: Boolean
        synchronized(lock) {
            steppingJob?.cancel()
            steppingJob = null
            generation += 1L
            changed = _state.value != cleared
            if (changed) {
                _state.value = cleared
            }
        }
        if (changed) {
            onStateChanged(cleared)
        }
    }

    fun reset() {
        cancel()
    }

    private fun updateIfGenerationMatches(
        expectedGeneration: Long,
        nextState: ProgressiveDrawDistanceState,
    ): Boolean {
        val changed: Boolean
        synchronized(lock) {
            if (generation != expectedGeneration) return false
            changed = _state.value != nextState
            _state.value = nextState
        }
        if (changed) {
            onStateChanged(nextState)
        }
        return true
    }

    private fun completeIfGenerationMatches(expectedGeneration: Long) {
        val cleared = ProgressiveDrawDistanceState()
        val changed: Boolean
        synchronized(lock) {
            if (generation != expectedGeneration) return
            steppingJob = null
            changed = _state.value != cleared
            if (changed) {
                _state.value = cleared
            }
        }
        if (changed) {
            onStateChanged(cleared)
        }
    }
}
