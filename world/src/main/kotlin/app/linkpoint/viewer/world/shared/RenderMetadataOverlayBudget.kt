package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy

/**
 * Tier- and pressure-aware collection caps and refresh cadence for the 3D Render Metadata overlay
 * suite, shared by both Filament and OpenGL ES backends.
 *
 * Constrained and pressure-throttled caps align with [RenderTierPolicy] limits so debugging
 * overlays stay responsive without frame-pacing drops or native memory spikes on low-RAM devices.
 */
data class RenderMetadataOverlayBudget(
    val maxObjects: Int,
    val maxNormalSamplesPerObject: Int,
    val maxTotalNormalNeedles: Int,
    val maxAvatars: Int,
    val maxLights: Int,
    val maxProbes: Int,
    val staticRefreshIntervalNanos: Long,
    val animatedRefreshIntervalNanos: Long,
) {
    companion object {
        const val STANDARD_STATIC_REFRESH_INTERVAL_NANOS: Long = 120_000_000L
        const val STANDARD_ANIMATED_REFRESH_INTERVAL_NANOS: Long = 33_000_000L

        const val PRESSURE_STATIC_REFRESH_INTERVAL_NANOS: Long = 200_000_000L
        const val PRESSURE_ANIMATED_REFRESH_INTERVAL_NANOS: Long = 66_000_000L

        const val CONSTRAINED_STATIC_REFRESH_INTERVAL_NANOS: Long = 250_000_000L
        const val CONSTRAINED_ANIMATED_REFRESH_INTERVAL_NANOS: Long = 66_000_000L

        const val CONSTRAINED_PRESSURE_STATIC_REFRESH_INTERVAL_NANOS: Long = 333_000_000L
        const val CONSTRAINED_PRESSURE_ANIMATED_REFRESH_INTERVAL_NANOS: Long = 100_000_000L

        /** Full default caps for [DeviceTier.STANDARD] and [DeviceTier.HIGH_END] without pressure. */
        val STANDARD: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget(
            maxObjects = RenderMetadataOverlayCollector.DEFAULT_MAX_OBJECTS,
            maxNormalSamplesPerObject = RenderMetadataOverlayCollector.DEFAULT_MAX_NORMAL_SAMPLES_PER_OBJECT,
            maxTotalNormalNeedles = RenderMetadataOverlayCollector.DEFAULT_MAX_TOTAL_NORMAL_NEEDLES,
            maxAvatars = RenderMetadataOverlayCollector.DEFAULT_MAX_AVATARS,
            maxLights = RenderMetadataOverlayCollector.DEFAULT_MAX_LIGHTS,
            maxProbes = RenderMetadataOverlayCollector.DEFAULT_MAX_PROBES,
            staticRefreshIntervalNanos = STANDARD_STATIC_REFRESH_INTERVAL_NANOS,
            animatedRefreshIntervalNanos = STANDARD_ANIMATED_REFRESH_INTERVAL_NANOS,
        )

        /** Reduced caps when a standard/high-end device is in battery saver, thermal throttling, or CONSERVE. */
        val PRESSURE: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget(
            maxObjects = 32,
            maxNormalSamplesPerObject = 8,
            maxTotalNormalNeedles = 192,
            maxAvatars = RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
            maxLights = 12,
            maxProbes = 8,
            staticRefreshIntervalNanos = PRESSURE_STATIC_REFRESH_INTERVAL_NANOS,
            animatedRefreshIntervalNanos = PRESSURE_ANIMATED_REFRESH_INTERVAL_NANOS,
        )

        /** Constrained-device caps aligned with [RenderTierPolicy] constrained limits. */
        val CONSTRAINED: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget(
            maxObjects = 24,
            maxNormalSamplesPerObject = 6,
            maxTotalNormalNeedles = 128,
            maxAvatars = RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            maxLights = 8,
            maxProbes = 6,
            staticRefreshIntervalNanos = CONSTRAINED_STATIC_REFRESH_INTERVAL_NANOS,
            animatedRefreshIntervalNanos = CONSTRAINED_ANIMATED_REFRESH_INTERVAL_NANOS,
        )

        /** Tightest bounded caps for constrained devices under thermal/battery/frame-budget pressure. */
        val CONSTRAINED_PRESSURE: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget(
            maxObjects = RenderTierPolicy.CONSTRAINED_MAX_CATEGORY_BEACONS,
            maxNormalSamplesPerObject = 4,
            maxTotalNormalNeedles = 64,
            maxAvatars = RenderTierPolicy.MIN_SCALED_NON_IMPOSTOR_AVATARS,
            maxLights = 6,
            maxProbes = 4,
            staticRefreshIntervalNanos = CONSTRAINED_PRESSURE_STATIC_REFRESH_INTERVAL_NANOS,
            animatedRefreshIntervalNanos = CONSTRAINED_PRESSURE_ANIMATED_REFRESH_INTERVAL_NANOS,
        )

        fun resolve(
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            batterySaverEnabled: Boolean = false,
            thermalThrottling: Boolean = false,
            budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        ): RenderMetadataOverlayBudget {
            val conserveBudget = budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE
            val underAnyPressure = batterySaverEnabled || thermalThrottling || conserveBudget
            return when (deviceTier) {
                DeviceTier.CONSTRAINED -> if (underAnyPressure) CONSTRAINED_PRESSURE else CONSTRAINED

                DeviceTier.STANDARD,
                DeviceTier.HIGH_END,
                -> when {
                    thermalThrottling && (batterySaverEnabled || conserveBudget) -> CONSTRAINED_PRESSURE
                    underAnyPressure -> PRESSURE
                    else -> STANDARD
                }
            }
        }
    }
}
