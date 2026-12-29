package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier

/**
 * Filament `ColorGrading.Builder` LUT precision tier selected for 3D post-processing.
 *
 * - [MEDIUM]: 32³ 10-bit integer LUT — fallback under Battery Saver or thermal throttling.
 * - [HIGH]: 32³ 16-bit floating-point LUT — default precision to prevent EEP twilight banding.
 * - [ULTRA]: 64³ 16-bit floating-point LUT — highest precision when Phototools grading is active.
 */
enum class ColorGradingLutQuality {
    MEDIUM,
    HIGH,
    ULTRA,
}

/**
 * Target display output color space for the Android window and Filament color grading pipeline.
 */
enum class DisplayOutputColorSpace {
    SRGB,
    DISPLAY_P3,
}

/**
 * Tier-gated cloud shading mode bound to `materials/clouds.mat` via `uCloudQuality`.
 *
 * - [LEGACY_SINGLE_TAP]: 1-tap self-shadow lookup with dual-lobe Henyey-Greenstein scattering
 *   and no cirrus parallax deck (Low through Mid-High presets, [DeviceTier.CONSTRAINED],
 *   Battery Saver, or thermal throttling).
 * - [VOLUMETRIC_CIRRUS]: 3-tap Beer-powder sun-direction optical depth march plus high-altitude
 *   cirrus parallax deck (unconstrained High, High-Ultra, and Ultra presets).
 */
enum class CloudShadingTier(val shaderParamValue: Float) {
    LEGACY_SINGLE_TAP(0f),
    VOLUMETRIC_CIRRUS(1f),
}
