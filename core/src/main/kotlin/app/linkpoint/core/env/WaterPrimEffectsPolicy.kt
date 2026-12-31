package app.linkpoint.core.env

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier

/**
 * Resolved per-prim water optical effect values after applying tier, effects-budget tier, Battery
 * Saver, thermal-throttling, conserve-budget, and GPU-overload guardrails.
 */
data class WaterPrimEffects(
    val caustics: Float,
    val volumetricLighting: Boolean,
) {
    companion object {
        val DISABLED = WaterPrimEffects(
            caustics = 0f,
            volumetricLighting = false,
        )
    }
}

/**
 * Shared pure-JVM policy gating marked water-prim surface caustics (`C`) and underwater volumetric
 * lighting (`V`) under the same device-tier, effects-budget-tier, Battery Saver, thermal-throttling,
 * conserve-budget, and GPU-overload guardrails as [UnderwaterCausticsPolicy]. Runtime rendering
 * policies are decoupled from `basePresetLevel` (64cf7d9e): the graphics preset no longer gates
 * these effects, the effects-budget tier does.
 *
 * When any guardrail is active (`DeviceTier.CONSTRAINED`, `EffectsQualityTier.LOW`, Battery Saver,
 * thermal throttling, `conserveMode`, or `gpuOverloaded`), effective water-prim `caustics` clamps
 * to `0f` and `volumetricLighting` clamps to `false`. When all guardrails are clear, sanitized
 * authored values pass through unchanged.
 */
object WaterPrimEffectsPolicy {
    /** Upper bound of the Killer Frost water-prim `C` (caustics) specification range `[0, 10]`. */
    const val MAX_CAUSTICS: Float = 10f

    /**
     * Returns `true` when water-prim caustics and volumetric lighting are allowed for the current
     * device tier, effects-budget tier, and power/thermal/GPU state (aligned with
     * [UnderwaterCausticsPolicy.resolve]).
     */
    fun isEnabled(
        deviceTier: DeviceTier,
        effectsBudgetTier: EffectsQualityTier = EffectsQualityTier.DEFAULT,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): Boolean = UnderwaterCausticsPolicy.resolve(
        deviceTier = deviceTier,
        effectsBudgetTier = effectsBudgetTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
        gpuOverloaded = gpuOverloaded,
    ).enabled

    /**
     * Sanitizes an authored water-prim `caustics` scalar: `null`, non-finite, or negative inputs
     * map to `0f`, and positive finite inputs clamp to `[0f, MAX_CAUSTICS]`.
     */
    fun sanitizeCaustics(rawCaustics: Float?): Float {
        val value = rawCaustics ?: return 0f
        return if (value.isFinite()) value.coerceIn(0f, MAX_CAUSTICS) else 0f
    }

    /** Allocation-free per-frame resolver for effective water-prim `uCaustics`. */
    fun resolveCaustics(rawCaustics: Float?, effectsEnabled: Boolean): Float = if (effectsEnabled) sanitizeCaustics(rawCaustics) else 0f

    /** Allocation-free per-frame resolver for effective water-prim `uVolumetric`. */
    fun resolveVolumetricLighting(rawVolumetricLighting: Boolean?, effectsEnabled: Boolean): Boolean = effectsEnabled && rawVolumetricLighting == true

    /**
     * Resolves effective water-prim [WaterPrimEffects] from authored parameters and live tier,
     * effects-budget tier, Battery Saver, thermal-throttling, conserve-budget, and GPU-overload
     * guardrails.
     */
    fun resolve(
        rawCaustics: Float?,
        rawVolumetricLighting: Boolean?,
        deviceTier: DeviceTier,
        effectsBudgetTier: EffectsQualityTier = EffectsQualityTier.DEFAULT,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): WaterPrimEffects {
        val enabled = isEnabled(
            deviceTier = deviceTier,
            effectsBudgetTier = effectsBudgetTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            conserveMode = conserveMode,
            gpuOverloaded = gpuOverloaded,
        )
        if (!enabled) return WaterPrimEffects.DISABLED
        return WaterPrimEffects(
            caustics = sanitizeCaustics(rawCaustics),
            volumetricLighting = rawVolumetricLighting == true,
        )
    }
}
