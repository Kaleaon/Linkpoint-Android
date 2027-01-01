package app.linkpoint.core.scene

import kotlin.math.abs

/**
 * Debounces camera-FOV-triggered mesh LOD re-evaluation passes so continuous Phototools FOV slider
 * dragging does not rebuild scene geometry every frame, while still promoting/demoting LODs
 * promptly once the FOV settles or after [maxDeferIntervalNs] during a long continuous drag.
 */
class FovLodSyncDebouncer(
    private val fovThresholdDegrees: Float = DEFAULT_FOV_THRESHOLD_DEGREES,
    private val debounceDelayNs: Long = DEFAULT_DEBOUNCE_DELAY_NS,
    private val maxDeferIntervalNs: Long = DEFAULT_MAX_DEFER_INTERVAL_NS,
) {
    private var lastSyncedFovDegrees: Float = Float.NaN
    private var lastObservedFovDegrees: Float = Float.NaN
    private var lastChangeNanos: Long = 0L
    private var lastSyncNanos: Long = 0L

    /**
     * Evaluates whether [effectiveFovDegrees] has diverged from the last synced FOV by at least
     * [fovThresholdDegrees] and either the quiet debounce window ([debounceDelayNs]) or the
     * continuous-drag ceiling ([maxDeferIntervalNs]) has elapsed.
     */
    fun shouldTriggerSync(effectiveFovDegrees: Float, nowNanos: Long): Boolean {
        val clampedFov = CameraRig.clampFovDegrees(effectiveFovDegrees)
        if (!lastSyncedFovDegrees.isFinite()) {
            lastSyncedFovDegrees = clampedFov
            lastObservedFovDegrees = clampedFov
            lastChangeNanos = nowNanos
            lastSyncNanos = nowNanos
            return false
        }
        if (abs(clampedFov - lastObservedFovDegrees) > MOVEMENT_EPSILON_DEGREES) {
            lastObservedFovDegrees = clampedFov
            lastChangeNanos = nowNanos
        }
        if (abs(clampedFov - lastSyncedFovDegrees) < fovThresholdDegrees) {
            return false
        }
        val quietElapsed = nowNanos - lastChangeNanos
        val sinceSyncElapsed = nowNanos - lastSyncNanos
        return quietElapsed >= debounceDelayNs || sinceSyncElapsed >= maxDeferIntervalNs
    }

    /** Records that a scene sync ran with [effectiveFovDegrees] at [nowNanos]. */
    fun recordSynced(effectiveFovDegrees: Float, nowNanos: Long) {
        val clampedFov = CameraRig.clampFovDegrees(effectiveFovDegrees)
        lastSyncedFovDegrees = clampedFov
        lastObservedFovDegrees = clampedFov
        lastChangeNanos = nowNanos
        lastSyncNanos = nowNanos
    }

    /** Resets internal state (e.g., on renderer lifecycle reset). */
    fun reset() {
        lastSyncedFovDegrees = Float.NaN
        lastObservedFovDegrees = Float.NaN
        lastChangeNanos = 0L
        lastSyncNanos = 0L
    }

    companion object {
        const val DEFAULT_FOV_THRESHOLD_DEGREES: Float = 2.0f
        const val DEFAULT_DEBOUNCE_DELAY_NS: Long = 120_000_000L
        const val DEFAULT_MAX_DEFER_INTERVAL_NS: Long = 300_000_000L
        private const val MOVEMENT_EPSILON_DEGREES: Float = 1e-3f
    }
}
