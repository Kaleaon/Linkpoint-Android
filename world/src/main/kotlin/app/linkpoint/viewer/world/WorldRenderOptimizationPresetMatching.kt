package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import kotlin.math.abs

internal fun resolveCloudShadingTierImpl(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    gpuOverloaded: Boolean,
    postProcessingSupported: Boolean,
    volumetricCloudsRequested: Boolean,
): CloudShadingTier {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = batterySaverEnabled ||
        gpuOverloaded ||
        thermalThrottling ||
        deviceTier == DeviceTier.CONSTRAINED ||
        !tierPolicy.allowHeavyPostAndAa ||
        !postProcessingSupported
    return if (!throttled && volumetricCloudsRequested) {
        CloudShadingTier.VOLUMETRIC_CIRRUS
    } else {
        CloudShadingTier.LEGACY_SINGLE_TAP
    }
}

internal fun matchingPresetImpl(
    snapshot: GraphicsQualitySnapshot,
    excludeAntiAliasing: Boolean,
): GraphicsPreset? = GraphicsPreset.entries.firstOrNull { preset ->
    abs(preset.drawDistanceMeters - snapshot.drawDistanceMeters) < 1f &&
        preset.maxDrawnObjects == snapshot.maxDrawnObjects &&
        abs(preset.lodFactor - snapshot.lodFactor) < 0.05f &&
        preset.dynamicResolutionEnabled == snapshot.dynamicResolutionEnabled &&
        preset.shadowDetail == snapshot.shadowDetail &&
        preset.glowOn == snapshot.glowOn &&
        preset.dynamicSkyIbl == snapshot.dynamicSkyIbl &&
        (excludeAntiAliasing || preset.antiAliasingMode == snapshot.antiAliasingMode) &&
        preset.ssaoQuality == snapshot.ssaoQuality &&
        preset.ssrEnabled == snapshot.ssrEnabled &&
        preset.maxTextureDimension == snapshot.maxTextureDimension &&
        abs(preset.anisotropyLevel - snapshot.anisotropyLevel) < 0.1f &&
        preset.terrainTriplanarEnabled == snapshot.terrainTriplanarEnabled &&
        preset.volumetricCloudsEnabled == snapshot.volumetricCloudsEnabled &&
        preset.softShadowPcssEnabled == snapshot.softShadowPcssEnabled &&
        preset.effectsBudgetTier == snapshot.effectsBudgetTier
}

internal fun nearestPresetLevelImpl(
    snapshot: GraphicsQualitySnapshot,
    excludeAntiAliasing: Boolean,
): Int {
    matchingPresetImpl(snapshot, excludeAntiAliasing = excludeAntiAliasing)?.let { return it.level }
    var best = GraphicsPreset.MID
    var bestScore = Float.MAX_VALUE
    for (p in GraphicsPreset.entries) {
        val aaPenalty = if (excludeAntiAliasing || p.antiAliasingMode == snapshot.antiAliasingMode) 0f else 0.5f
        val score =
            abs(p.drawDistanceMeters - snapshot.drawDistanceMeters) / 64f +
                abs(p.maxDrawnObjects - snapshot.maxDrawnObjects) / 400f +
                abs(p.lodFactor - snapshot.lodFactor) * 1.2f +
                abs(p.shadowDetail - snapshot.shadowDetail) * 1.6f +
                (if (p.dynamicSkyIbl == snapshot.dynamicSkyIbl) 0f else 1.2f) +
                (if (p.glowOn == snapshot.glowOn) 0f else 0.8f) +
                (if (p.dynamicResolutionEnabled == snapshot.dynamicResolutionEnabled) 0f else 0.6f) +
                aaPenalty +
                abs(p.ssaoQuality.ordinal - snapshot.ssaoQuality.ordinal) * 0.4f +
                (if (p.ssrEnabled == snapshot.ssrEnabled) 0f else 0.6f) +
                (if (p.maxTextureDimension == snapshot.maxTextureDimension) 0f else 0.5f)
        if (score < bestScore) {
            bestScore = score
            best = p
        }
    }
    return best.level
}
