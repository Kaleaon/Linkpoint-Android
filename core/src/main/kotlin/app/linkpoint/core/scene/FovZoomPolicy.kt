package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier

/**
 * Tiered camera FOV zoom LOD, foreground mesh priority, and scene-sync debouncer policy shared
 * across Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Pure-JVM model in `:core` with zero Android or Filament native imports so host unit tests can
 * verify every tier, budget, battery-saver, and thermal-throttling combination deterministically
 * without mutating user preferences (`ignoreFovZoomForLods`).
 */
data class FovZoomPolicy(
    /** Upper bound on [MeshLod.fovZoomMultiplier] (`1.0f` disables telephoto boost while preserving wide-angle step-down). */
    val maxZoomMultiplier: Float,
    /** Whether narrow camera FOV may expand `WORLD_FOREGROUND` mesh download promotion distance above `1.0x`. */
    val allowForegroundPriorityBoost: Boolean,
    /** Whether camera FOV drags may trigger debounced `forceSync` scene rebuilds. */
    val allowFovForceSync: Boolean,
    /** Minimum FOV delta (degrees) required before [FovLodSyncDebouncer] schedules a sync. */
    val fovThresholdDegrees: Float,
    /** Quiet window (nanoseconds) after FOV settles before [FovLodSyncDebouncer] triggers a sync. */
    val debounceDelayNs: Long,
    /** Maximum continuous-drag defer window (nanoseconds) before [FovLodSyncDebouncer] triggers a sync. */
    val maxDeferIntervalNs: Long,
) {
    companion object {
        /** Hard load-shedding cap: disables telephoto LOD boost while preserving wide-angle `0.5x..1.0x` step-down. */
        const val HARD_SHED_MAX_ZOOM_MULTIPLIER: Float = 1.0f

        /** Bounded telephoto LOD cap for [DeviceTier.CONSTRAINED] devices when headroom exists (`FULL` or `BALANCED`). */
        const val CONSTRAINED_MAX_ZOOM_MULTIPLIER: Float = 1.5f

        /** Bounded telephoto LOD cap for [DeviceTier.STANDARD] / [DeviceTier.HIGH_END] devices at `BALANCED` budget. */
        const val BALANCED_MAX_ZOOM_MULTIPLIER: Float = 2.0f

        /** Unrestricted telephoto LOD cap for [DeviceTier.STANDARD] / [DeviceTier.HIGH_END] devices at `FULL` budget. */
        const val UNRESTRICTED_MAX_ZOOM_MULTIPLIER: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER

        const val BALANCED_FOV_THRESHOLD_DEGREES: Float = 3.0f
        const val BALANCED_DEBOUNCE_DELAY_NS: Long = 200_000_000L
        const val BALANCED_MAX_DEFER_INTERVAL_NS: Long = 500_000_000L

        const val CONSTRAINED_FOV_THRESHOLD_DEGREES: Float = 4.0f
        const val CONSTRAINED_DEBOUNCE_DELAY_NS: Long = 250_000_000L
        const val CONSTRAINED_MAX_DEFER_INTERVAL_NS: Long = 600_000_000L

        val UNRESTRICTED: FovZoomPolicy = FovZoomPolicy(
            maxZoomMultiplier = UNRESTRICTED_MAX_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost = true,
            allowFovForceSync = true,
            fovThresholdDegrees = FovLodSyncDebouncer.DEFAULT_FOV_THRESHOLD_DEGREES,
            debounceDelayNs = FovLodSyncDebouncer.DEFAULT_DEBOUNCE_DELAY_NS,
            maxDeferIntervalNs = FovLodSyncDebouncer.DEFAULT_MAX_DEFER_INTERVAL_NS,
        )

        val BALANCED: FovZoomPolicy = FovZoomPolicy(
            maxZoomMultiplier = BALANCED_MAX_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost = true,
            allowFovForceSync = true,
            fovThresholdDegrees = BALANCED_FOV_THRESHOLD_DEGREES,
            debounceDelayNs = BALANCED_DEBOUNCE_DELAY_NS,
            maxDeferIntervalNs = BALANCED_MAX_DEFER_INTERVAL_NS,
        )

        val CONSTRAINED: FovZoomPolicy = FovZoomPolicy(
            maxZoomMultiplier = CONSTRAINED_MAX_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost = true,
            allowFovForceSync = true,
            fovThresholdDegrees = CONSTRAINED_FOV_THRESHOLD_DEGREES,
            debounceDelayNs = CONSTRAINED_DEBOUNCE_DELAY_NS,
            maxDeferIntervalNs = CONSTRAINED_MAX_DEFER_INTERVAL_NS,
        )

        val HARD_LOAD_SHEDDING: FovZoomPolicy = FovZoomPolicy(
            maxZoomMultiplier = HARD_SHED_MAX_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost = false,
            allowFovForceSync = false,
            fovThresholdDegrees = CONSTRAINED_FOV_THRESHOLD_DEGREES,
            debounceDelayNs = CONSTRAINED_DEBOUNCE_DELAY_NS,
            maxDeferIntervalNs = CONSTRAINED_MAX_DEFER_INTERVAL_NS,
        )

        /**
         * Resolves the active [FovZoomPolicy] from user preference, device tier, adaptive frame
         * governor budget tier, Battery Saver state, and thermal throttling state.
         */
        fun resolve(
            ignoreFovZoomForLods: Boolean,
            deviceTier: DeviceTier,
            budgetTier: OffscreenPassBudgetTier = OffscreenPassBudgetTier.FULL,
            batterySaverEnabled: Boolean = false,
            thermalThrottling: Boolean = false,
        ): FovZoomPolicy {
            if (ignoreFovZoomForLods ||
                budgetTier == OffscreenPassBudgetTier.CONSERVE ||
                batterySaverEnabled ||
                thermalThrottling
            ) {
                return HARD_LOAD_SHEDDING
            }
            if (deviceTier == DeviceTier.CONSTRAINED) {
                return CONSTRAINED
            }
            if (budgetTier == OffscreenPassBudgetTier.BALANCED) {
                return BALANCED
            }
            return UNRESTRICTED
        }
    }
}
