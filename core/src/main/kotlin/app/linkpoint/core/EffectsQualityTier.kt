package app.linkpoint.core

/**
 * Pure-JVM effects budget tier shared across `:core` rendering and environment policies
 * (local IBL probes, water ripples, underwater caustics), matching `EffectsBudgetTier`
 * in `:viewer-contracts` without depending on Android or viewer contract modules.
 */
enum class EffectsQualityTier {
    LOW,
    MEDIUM,
    HIGH,
    ULTRA,
    ;

    companion object {
        val DEFAULT: EffectsQualityTier = MEDIUM
    }
}
