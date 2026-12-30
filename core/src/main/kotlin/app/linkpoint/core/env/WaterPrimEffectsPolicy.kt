package app.linkpoint.core.env

import app.linkpoint.core.DeviceTier

/**
 * Resolved per-prim water optical effect values after applying tier, graphics preset, Battery
 * Saver, thermal-throttling, and conserve-budget guardrails.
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
 * lighting (`V`) under the same device-tier, graphics-preset, Battery Saver, thermal-throttling,
 * and conserve-budget guardrails as [UnderwaterCausticsPolicy].
 *
 * When any guardrail is active (`DeviceTier.CONSTRAINED`, `presetLevel <= 1`, Battery Saver,
 * thermal throttling, or `conserveMode`), effective water-prim `caustics` clamps to `0f` and
 * `volumetricLighting` clamps to `false`. When all guardrails are clear, sanitized authored values
 * pass through unchanged.
 */
object WaterPrimEffectsPolicy {
    /** Upper bound of the Killer Frost water-prim `C` (caustics) specification range `[0, 10]`. */
    const val MAX_CAUSTICS: Float = 10f

    /**
     * Returns `true` when water-prim caustics and volumetric lighting are allowed for the current
     * device tier, preset, and power/thermal state (aligned with [UnderwaterCausticsPolicy.resolve]).
     */
    fun isEnabled(
        deviceTier: DeviceTier,
        presetLevel: Int,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
    ): Boolean = UnderwaterCausticsPolicy.resolve(
        deviceTier = deviceTier,
        presetLevel = presetLevel,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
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
     * preset, Battery Saver, thermal-throttling, and conserve-budget guardrails.
     */
    fun resolve(
        rawCaustics: Float?,
        rawVolumetricLighting: Boolean?,
        deviceTier: DeviceTier,
        presetLevel: Int,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
    ): WaterPrimEffects {
        val enabled = isEnabled(
            deviceTier = deviceTier,
            presetLevel = presetLevel,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            conserveMode = conserveMode,
        )
        if (!enabled) return WaterPrimEffects.DISABLED
        return WaterPrimEffects(
            caustics = sanitizeCaustics(rawCaustics),
            volumetricLighting = rawVolumetricLighting == true,
        )
    }
}
