package app.linkpoint.core.scene

import kotlin.math.abs

/**
 * Unified visual comfort preset protecting photosensitive and glare-sensitive residents
 * across 3D animated textures, HDR emissive/bloom glare, sky/lightning shifts, and
 * automatic strobe quarantine.
 */
enum class VisualComfortMode {
    OFF,
    COMFORT,
    STRICT,
    ;

    companion object {
        fun fromStorageName(raw: String?): VisualComfortMode = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: OFF
    }
}

/**
 * Resolved visual comfort shield configuration combining the active [VisualComfortMode]
 * preset with the four individual shield switches.
 */
data class VisualComfortSettings(
    val mode: VisualComfortMode = VisualComfortMode.OFF,
    val strobeRateCapEnabled: Boolean = false,
    val glareBloomCeilingEnabled: Boolean = false,
    val smoothSkyLightningEnabled: Boolean = false,
    val autoQuarantineStrobesEnabled: Boolean = false,
) {
    /** True when any visual comfort limiter or strobe detector is active. */
    val isActive: Boolean
        get() = mode != VisualComfortMode.OFF ||
            strobeRateCapEnabled ||
            glareBloomCeilingEnabled ||
            smoothSkyLightningEnabled ||
            autoQuarantineStrobesEnabled

    /** Whether non-smooth discrete texture animations should be frozen on their starting frame. */
    val freezeDiscreteTextureAnims: Boolean
        get() = strobeRateCapEnabled && mode == VisualComfortMode.STRICT

    /**
     * Maximum allowed discrete (non-smooth) texture flip rate in Hz, or
     * [Float.POSITIVE_INFINITY] when uncapped.
     */
    val discreteTextureMaxHz: Float
        get() = when {
            !strobeRateCapEnabled -> Float.POSITIVE_INFINITY
            mode == VisualComfortMode.STRICT -> 0f
            else -> COMFORT_DISCRETE_TEXTURE_MAX_HZ
        }

    /**
     * Maximum allowed linear HDR emissive strength multiplier (`KHR_materials_emissive_strength`),
     * or [Float.POSITIVE_INFINITY] when uncapped.
     */
    val maxEmissiveStrength: Float
        get() = when {
            !glareBloomCeilingEnabled -> Float.POSITIVE_INFINITY
            mode == VisualComfortMode.STRICT -> STRICT_MAX_EMISSIVE_STRENGTH
            else -> COMFORT_MAX_EMISSIVE_STRENGTH
        }

    /** Whether Filament bloom should be disabled completely. */
    val forceDisableBloom: Boolean
        get() = glareBloomCeilingEnabled && mode == VisualComfortMode.STRICT

    /** Whether Filament bloom must use interpolated blending instead of additive blending. */
    val forceInterpolateBloom: Boolean
        get() = glareBloomCeilingEnabled && !forceDisableBloom

    /** Maximum allowed Filament bloom strength when glare protection is active. */
    val maxBloomStrength: Float
        get() = when {
            !glareBloomCeilingEnabled -> Float.POSITIVE_INFINITY
            forceDisableBloom -> 0f
            else -> COMFORT_MAX_BLOOM_STRENGTH
        }

    /** Multiplier applied to storm lightning directional sun boosts (`0f..1f`). */
    val lightningBoostMultiplier: Float
        get() = when {
            !smoothSkyLightningEnabled -> 1f
            mode == VisualComfortMode.STRICT -> 0f
            else -> COMFORT_LIGHTNING_BOOST_MULTIPLIER
        }

    /** Maximum directional sun illuminance ceiling in lux when sky/lightning smoothing is active. */
    val maxSunIntensityLux: Float
        get() = when {
            !smoothSkyLightningEnabled -> Float.POSITIVE_INFINITY
            mode == VisualComfortMode.STRICT -> STRICT_MAX_SUN_INTENSITY_LUX
            else -> COMFORT_MAX_SUN_INTENSITY_LUX
        }

    /** Maximum directional sun intensity change in lux per second when smoothing is active. */
    val maxSunIntensitySlewPerSecond: Float
        get() = when {
            !smoothSkyLightningEnabled -> Float.POSITIVE_INFINITY
            mode == VisualComfortMode.STRICT -> STRICT_SUN_SLEW_LUX_PER_SECOND
            else -> COMFORT_SUN_SLEW_LUX_PER_SECOND
        }

    companion object {
        const val COMFORT_DISCRETE_TEXTURE_MAX_HZ: Float = 2.0f
        const val COMFORT_MAX_EMISSIVE_STRENGTH: Float = 1.5f
        const val STRICT_MAX_EMISSIVE_STRENGTH: Float = 1.0f
        const val COMFORT_MAX_BLOOM_STRENGTH: Float = 0.12f
        const val COMFORT_LIGHTNING_BOOST_MULTIPLIER: Float = 0.25f
        const val COMFORT_MAX_SUN_INTENSITY_LUX: Float = 160_000f
        const val STRICT_MAX_SUN_INTENSITY_LUX: Float = 120_000f
        const val COMFORT_SUN_SLEW_LUX_PER_SECOND: Float = 30_000f
        const val STRICT_SUN_SLEW_LUX_PER_SECOND: Float = 12_000f

        val OFF = VisualComfortSettings(
            mode = VisualComfortMode.OFF,
            strobeRateCapEnabled = false,
            glareBloomCeilingEnabled = false,
            smoothSkyLightningEnabled = false,
            autoQuarantineStrobesEnabled = false,
        )

        val COMFORT = VisualComfortSettings(
            mode = VisualComfortMode.COMFORT,
            strobeRateCapEnabled = true,
            glareBloomCeilingEnabled = true,
            smoothSkyLightningEnabled = true,
            autoQuarantineStrobesEnabled = true,
        )

        val STRICT = VisualComfortSettings(
            mode = VisualComfortMode.STRICT,
            strobeRateCapEnabled = true,
            glareBloomCeilingEnabled = true,
            smoothSkyLightningEnabled = true,
            autoQuarantineStrobesEnabled = true,
        )

        /**
         * In-memory visual comfort override applied while Grief Panic Shield is active:
         * disables bloom, freezes flashing textures, suppresses storm lightning, and
         * enables automatic strobe quarantine without mutating saved preferences.
         */
        val PANIC_SHIELD = STRICT

        fun forMode(mode: VisualComfortMode): VisualComfortSettings = when (mode) {
            VisualComfortMode.OFF -> OFF
            VisualComfortMode.COMFORT -> COMFORT
            VisualComfortMode.STRICT -> STRICT
        }

        /**
         * Limits the frame-to-frame jump from [current] toward [target] to at most
         * `maxDeltaPerSecond * dtSeconds` so abrupt sky or lightning changes ease smoothly
         * across Filament frames. Allocation-free.
         */
        fun slewLimitSunIntensity(
            current: Float,
            target: Float,
            dtSeconds: Float,
            maxDeltaPerSecond: Float,
        ): Float {
            if (!target.isFinite()) return if (current.isFinite()) current else 0f
            if (!current.isFinite() || current <= 0f) return target
            if (!maxDeltaPerSecond.isFinite() || maxDeltaPerSecond <= 0f) return target
            if (!dtSeconds.isFinite() || dtSeconds <= 0f) return target
            val maxStep = maxDeltaPerSecond * dtSeconds
            val delta = target - current
            return if (abs(delta) <= maxStep) {
                target
            } else if (delta > 0f) {
                current + maxStep
            } else {
                current - maxStep
            }
        }
    }
}
