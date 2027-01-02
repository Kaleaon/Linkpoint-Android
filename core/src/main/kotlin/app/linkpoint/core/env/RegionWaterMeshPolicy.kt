package app.linkpoint.core.env

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier

/**
 * Active geometry mode for the Second Life region water surface.
 */
enum class RegionWaterMeshMode {
    /** 4-vertex, 2-triangle flat quad covering full region bounds with zero vertex displacement. */
    FLAT_QUAD,

    /** 8-ring concentric LOD grid with camera-following vertex snapping and four-wave displacement. */
    LOD_GRID,
}

/**
 * Tier- and runtime-policy-resolved configuration for the region water mesh and vertex wave
 * displacement.
 *
 * When [mode] is [RegionWaterMeshMode.FLAT_QUAD], [waveDisplacementScale] is `0f` and both
 * Filament and OpenGL ES bind `WaterLodGrid.buildFlatQuad()` with `uWaterCameraFollow = 0f`
 * and `uWaveDisplacementScale = 0f`.
 */
data class RegionWaterMeshConfig(
    val mode: RegionWaterMeshMode,
    val waveDisplacementScale: Float,
) {
    /** True when the 8-ring concentric LOD grid and vertex wave displacement are active. */
    val usesLodGrid: Boolean
        get() = mode == RegionWaterMeshMode.LOD_GRID && waveDisplacementScale > 0f

    companion object {
        val FLAT_QUAD = RegionWaterMeshConfig(
            mode = RegionWaterMeshMode.FLAT_QUAD,
            waveDisplacementScale = RegionWaterMeshPolicy.CONSTRAINED_WAVE_DISPLACEMENT_SCALE,
        )

        val STANDARD_LOD = RegionWaterMeshConfig(
            mode = RegionWaterMeshMode.LOD_GRID,
            waveDisplacementScale = RegionWaterMeshPolicy.STANDARD_WAVE_DISPLACEMENT_SCALE,
        )

        val HIGH_END_LOD = RegionWaterMeshConfig(
            mode = RegionWaterMeshMode.LOD_GRID,
            waveDisplacementScale = RegionWaterMeshPolicy.HIGH_END_WAVE_DISPLACEMENT_SCALE,
        )
    }
}

/**
 * Shared pure-JVM policy mapping [DeviceTier], [EffectsQualityTier], and runtime power, thermal,
 * adaptive frame-governor, and GPU-overload constraints to a [RegionWaterMeshConfig].
 *
 * Matches sibling water policies ([WaterRipplePolicy] and [UnderwaterCausticsPolicy]) so
 * [DeviceTier.CONSTRAINED], [EffectsQualityTier.LOW], Battery Saver, thermal throttling,
 * `BudgetTier.CONSERVE`, or GPU overload immediately select [RegionWaterMeshConfig.FLAT_QUAD]
 * with `0f` vertex wave displacement, while unconstrained [DeviceTier.STANDARD] (`0.14f`) and
 * [DeviceTier.HIGH_END] (`0.22f`) retain the full 8-ring LOD grid.
 */
object RegionWaterMeshPolicy {
    /** Region water vertex wave displacement scale when flat-quad mode is active. */
    const val CONSTRAINED_WAVE_DISPLACEMENT_SCALE: Float = 0f

    /** Region water vertex wave displacement scale on unconstrained [DeviceTier.STANDARD]. */
    const val STANDARD_WAVE_DISPLACEMENT_SCALE: Float = 0.14f

    /** Region water vertex wave displacement scale on unconstrained [DeviceTier.HIGH_END]. */
    const val HIGH_END_WAVE_DISPLACEMENT_SCALE: Float = 0.22f

    fun resolve(
        deviceTier: DeviceTier,
        effectsBudgetTier: EffectsQualityTier = EffectsQualityTier.DEFAULT,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): RegionWaterMeshConfig {
        if (
            deviceTier == DeviceTier.CONSTRAINED ||
            effectsBudgetTier == EffectsQualityTier.LOW ||
            batterySaverEnabled ||
            thermalThrottling ||
            conserveMode ||
            gpuOverloaded
        ) {
            return RegionWaterMeshConfig.FLAT_QUAD
        }
        return when (deviceTier) {
            DeviceTier.CONSTRAINED -> RegionWaterMeshConfig.FLAT_QUAD
            DeviceTier.STANDARD -> RegionWaterMeshConfig.STANDARD_LOD
            DeviceTier.HIGH_END -> RegionWaterMeshConfig.HIGH_END_LOD
        }
    }
}
