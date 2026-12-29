package app.linkpoint.viewer.world

import kotlin.math.abs

/**
 * Full-field and scoped matching/scoring helpers for [GraphicsPreset] against
 * [GraphicsQualitySnapshot]. Delegated to from [WorldRenderOptimization].
 */
internal object GraphicsPresetMatching {
    fun matchingPreset(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
    ): GraphicsPreset? = GraphicsPreset.entries.firstOrNull { preset ->
        preset.toSnapshot().approxEquals(
            snapshot,
            scope = scope,
            excludeAntiAliasing = excludeAntiAliasing,
        )
    }

    fun nearestPresetLevel(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
    ): Int {
        matchingPreset(
            snapshot,
            scope = scope,
            excludeAntiAliasing = excludeAntiAliasing,
        )?.let { return it.level }
        var best = GraphicsPreset.MID
        var bestScore = Float.MAX_VALUE
        for (p in GraphicsPreset.entries) {
            var score = 0f
            if (scope != GraphicsPresetApplyScope.AVATAR_ONLY) {
                val aaPenalty = if (excludeAntiAliasing || p.antiAliasingMode == snapshot.antiAliasingMode) 0f else 0.5f
                score +=
                    abs(p.drawDistanceMeters - snapshot.drawDistanceMeters) / 64f +
                    abs(p.maxDrawnObjects - snapshot.maxDrawnObjects) / 400f +
                    abs(p.lodFactor - snapshot.lodFactor) * 1.2f +
                    abs(p.shadowDetail - snapshot.shadowDetail) * 1.6f +
                    abs(p.shadowResolutionScale - snapshot.shadowResolutionScale) * 0.2f +
                    (if (p.dynamicSkyIbl == snapshot.dynamicSkyIbl) 0f else 1.2f) +
                    (if (p.glowOn == snapshot.glowOn) 0f else 0.8f) +
                    abs(p.bounceLightLevel - snapshot.bounceLightLevel) * 0.3f +
                    (if (p.adaptiveExposure == snapshot.adaptiveExposure) 0f else 0.2f) +
                    (if (p.dynamicResolutionEnabled == snapshot.dynamicResolutionEnabled) 0f else 0.6f) +
                    aaPenalty +
                    abs(p.ssaoQuality.ordinal - snapshot.ssaoQuality.ordinal) * 0.4f +
                    (if (p.ssrEnabled == snapshot.ssrEnabled) 0f else 0.6f) +
                    (if (p.maxTextureDimension == snapshot.maxTextureDimension) 0f else 0.5f) +
                    abs(p.vramBudgetMb - snapshot.vramBudgetMb) / 1024f * 0.2f +
                    (if (p.keepWorldSceneInBackground == snapshot.keepWorldSceneInBackground) 0f else 0.15f) +
                    (if (p.predictiveTexturePreloading == snapshot.predictiveTexturePreloading) 0f else 0.1f) +
                    (if (p.auroraGodRaysEnabled == snapshot.auroraGodRaysEnabled) 0f else 0.15f) +
                    (if (p.auroraSkyEnabled == snapshot.auroraSkyEnabled) 0f else 0.15f) +
                    (if (p.pbrMaterialsEnabled == snapshot.pbrMaterialsEnabled) 0f else 0.1f)
            }
            if (scope != GraphicsPresetApplyScope.WORLD_ONLY) {
                score +=
                    (if (p.gpuSkinningEnabled == snapshot.gpuSkinningEnabled) 0f else 0.15f) +
                    abs(p.maxAvatarComplexity - snapshot.maxAvatarComplexity) / 350_000f * 0.35f +
                    (if (p.maxNonImpostorAvatars == snapshot.maxNonImpostorAvatars) 0f else 0.15f) +
                    abs(p.avatarPhysicsDetail - snapshot.avatarPhysicsDetail) * 0.2f
            }
            if (score < bestScore) {
                bestScore = score
                best = p
            }
        }
        return best.level
    }
}
