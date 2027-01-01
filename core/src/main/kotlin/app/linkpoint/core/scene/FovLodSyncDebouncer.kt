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
    private var lastSyncedMaxZoomMultiplier: Float = Float.NaN
    private var lastSyncedEffectiveZoomMultiplier: Float = Float.NaN
    private var lastChangeNanos: Long = 0L
    private var lastSyncNanos: Long = 0L

    /**
     * Convenience overload evaluating [shouldTriggerSync] using the active [FovZoomPolicy].
     */
    fun shouldTriggerSync(
        effectiveFovDegrees: Float,
        nowNanos: Long,
        policy: FovZoomPolicy,
    ): Boolean = shouldTriggerSync(
        effectiveFovDegrees = effectiveFovDegrees,
        nowNanos = nowNanos,
        enabled = policy.allowFovForceSync,
        maxZoomMultiplier = policy.maxZoomMultiplier,
        fovThresholdDegrees = policy.fovThresholdDegrees,
        debounceDelayNs = policy.debounceDelayNs,
        maxDeferIntervalNs = policy.maxDeferIntervalNs,
    )

    /**
     * Evaluates whether [effectiveFovDegrees] has diverged from the last synced FOV by at least
     * [fovThresholdDegrees] and either the quiet debounce window ([debounceDelayNs]) or the
     * continuous-drag ceiling ([maxDeferIntervalNs]) has elapsed.
     *
     * When [maxZoomMultiplier] tightens below the last synced cap while zoomed in (for example,
     * transitioning from `BudgetTier.FULL` to `BudgetTier.CONSERVE` while at telephoto FOV), allows
     * a single downward sync pass even when [enabled] is `false` so already-promoted meshes step
     * back down instead of remaining stuck at high LOD. Subsequent zoom drags while [enabled] is
     * `false` do not trigger syncs.
     */
    fun shouldTriggerSync(
        effectiveFovDegrees: Float,
        nowNanos: Long,
        enabled: Boolean = true,
        maxZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
        fovThresholdDegrees: Float = this.fovThresholdDegrees,
        debounceDelayNs: Long = this.debounceDelayNs,
        maxDeferIntervalNs: Long = this.maxDeferIntervalNs,
    ): Boolean {
        val clampedFov = CameraRig.clampFovDegrees(effectiveFovDegrees)
        val safeMaxZoom = if (maxZoomMultiplier.isFinite()) {
            maxZoomMultiplier.coerceIn(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.MAX_FOV_ZOOM_MULTIPLIER)
        } else {
            MeshLod.MAX_FOV_ZOOM_MULTIPLIER
        }
        val currentEffectiveZoom = MeshLod.fovZoomMultiplier(clampedFov, maxZoomMultiplier = safeMaxZoom)
        if (!lastSyncedFovDegrees.isFinite()) {
            lastSyncedFovDegrees = clampedFov
            lastObservedFovDegrees = clampedFov
            lastSyncedMaxZoomMultiplier = safeMaxZoom
            lastSyncedEffectiveZoomMultiplier = currentEffectiveZoom
            lastChangeNanos = nowNanos
            lastSyncNanos = nowNanos
            return false
        }
        if (abs(clampedFov - lastObservedFovDegrees) > MOVEMENT_EPSILON_DEGREES) {
            lastObservedFovDegrees = clampedFov
            lastChangeNanos = nowNanos
        }
        val isDownwardCapTransition = lastSyncedMaxZoomMultiplier.isFinite() &&
            lastSyncedEffectiveZoomMultiplier.isFinite() &&
            safeMaxZoom < lastSyncedMaxZoomMultiplier - ZOOM_EPSILON &&
            currentEffectiveZoom < lastSyncedEffectiveZoomMultiplier - ZOOM_EPSILON
        if (isDownwardCapTransition) {
            return true
        }
        if (!enabled) {
            return false
        }
        if (abs(clampedFov - lastSyncedFovDegrees) < fovThresholdDegrees) {
            return false
        }
        val quietElapsed = nowNanos - lastChangeNanos
        val sinceSyncElapsed = nowNanos - lastSyncNanos
        return quietElapsed >= debounceDelayNs || sinceSyncElapsed >= maxDeferIntervalNs
    }

    /** Convenience overload recording a sync with the active [FovZoomPolicy]. */
    fun recordSynced(
        effectiveFovDegrees: Float,
        nowNanos: Long,
        policy: FovZoomPolicy,
    ) {
        recordSynced(
            effectiveFovDegrees = effectiveFovDegrees,
            nowNanos = nowNanos,
            maxZoomMultiplier = policy.maxZoomMultiplier,
        )
    }

    /** Records that a scene sync ran with [effectiveFovDegrees] and [maxZoomMultiplier] at [nowNanos]. */
    fun recordSynced(
        effectiveFovDegrees: Float,
        nowNanos: Long,
        maxZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
    ) {
        val clampedFov = CameraRig.clampFovDegrees(effectiveFovDegrees)
        val safeMaxZoom = if (maxZoomMultiplier.isFinite()) {
            maxZoomMultiplier.coerceIn(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.MAX_FOV_ZOOM_MULTIPLIER)
        } else {
            MeshLod.MAX_FOV_ZOOM_MULTIPLIER
        }
        lastSyncedFovDegrees = clampedFov
        lastObservedFovDegrees = clampedFov
        lastSyncedMaxZoomMultiplier = safeMaxZoom
        lastSyncedEffectiveZoomMultiplier = MeshLod.fovZoomMultiplier(clampedFov, maxZoomMultiplier = safeMaxZoom)
        lastChangeNanos = nowNanos
        lastSyncNanos = nowNanos
    }

    /** Resets internal state (e.g., on renderer lifecycle reset). */
    fun reset() {
        lastSyncedFovDegrees = Float.NaN
        lastObservedFovDegrees = Float.NaN
        lastSyncedMaxZoomMultiplier = Float.NaN
        lastSyncedEffectiveZoomMultiplier = Float.NaN
        lastChangeNanos = 0L
        lastSyncNanos = 0L
    }

    companion object {
        const val DEFAULT_FOV_THRESHOLD_DEGREES: Float = 2.0f
        const val DEFAULT_DEBOUNCE_DELAY_NS: Long = 120_000_000L
        const val DEFAULT_MAX_DEFER_INTERVAL_NS: Long = 300_000_000L
        private const val MOVEMENT_EPSILON_DEGREES: Float = 1e-3f
        private const val ZOOM_EPSILON: Float = 1e-3f
    }
}
