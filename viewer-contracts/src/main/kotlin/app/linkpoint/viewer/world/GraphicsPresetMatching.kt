package app.linkpoint.viewer.world

import kotlin.math.abs

/**
 * Full-field and scoped matching/scoring helpers for [GraphicsPreset] against
 * [GraphicsQualitySnapshot]. Shared by `:world` and UI feature modules via `:viewer-contracts`.
 */
object GraphicsPresetMatching {
    fun matchingPreset(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): GraphicsPreset? = GraphicsPreset.entries.firstOrNull { preset ->
        preset.toSnapshot().approxEquals(
            snapshot,
            scope = scope,
            excludeAntiAliasing = excludeAntiAliasing,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }

    fun matchingWorldPreset(
        snapshot: GraphicsQualitySnapshot,
        activeBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
        maxAllowedTextureDimension: Int? = null,
    ): GraphicsPreset? = matchingPreset(
        snapshot = snapshot,
        scope = GraphicsPresetApplyScope.WORLD_ONLY,
        excludeAntiAliasing = activeBackend == RenderEngineBackend.OPENGL_ES,
        maxAllowedTextureDimension = maxAllowedTextureDimension,
    )

    private const val UNLIMITED_AVATAR_COMPLEXITY_SCORE_VALUE: Float =
        RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY + 50_000f
    private const val AUTO_MAX_ATTACHMENTS_SCORE_VALUE: Float = 40f
    private const val UNLIMITED_MAX_ATTACHMENTS_SCORE_VALUE: Float =
        RenderSettingBounds.MAX_MAX_ATTACHMENTS_PER_AVATAR + 8f
    private const val SENTINEL_MISMATCH_PENALTY: Float = 0.02f

    fun distanceScore(
        preset: GraphicsPreset,
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): Float {
        var score = 0f
        if (scope != GraphicsPresetApplyScope.AVATAR_ONLY) {
            val aaPenalty = if (excludeAntiAliasing || preset.antiAliasingMode == snapshot.antiAliasingMode) 0f else 0.5f
            val presetEffectiveTexDim = maxAllowedTextureDimension?.let {
                minOf(preset.maxTextureDimension, it)
            } ?: preset.maxTextureDimension
            val snapshotEffectiveTexDim = maxAllowedTextureDimension?.let {
                minOf(snapshot.maxTextureDimension, it)
            } ?: snapshot.maxTextureDimension
            score +=
                abs(preset.drawDistanceMeters - snapshot.drawDistanceMeters) / 64f +
                abs(preset.maxDrawnObjects - snapshot.maxDrawnObjects) / 400f +
                abs(preset.lodFactor - snapshot.lodFactor) * 1.2f +
                abs(preset.shadowDetail - snapshot.shadowDetail) * 1.6f +
                abs(preset.shadowResolutionScale - snapshot.shadowResolutionScale) * 0.2f +
                (if (preset.dynamicSkyIbl == snapshot.dynamicSkyIbl) 0f else 1.2f) +
                (if (preset.glowOn == snapshot.glowOn) 0f else 0.8f) +
                abs(preset.bounceLightLevel - snapshot.bounceLightLevel) * 0.3f +
                (if (preset.adaptiveExposure == snapshot.adaptiveExposure) 0f else 0.2f) +
                (if (preset.dynamicResolutionEnabled == snapshot.dynamicResolutionEnabled) 0f else 0.6f) +
                aaPenalty +
                abs(preset.ssaoQuality.ordinal - snapshot.ssaoQuality.ordinal) * 0.4f +
                (if (preset.ssrEnabled == snapshot.ssrEnabled) 0f else 0.6f) +
                (if (presetEffectiveTexDim == snapshotEffectiveTexDim) 0f else 0.5f) +
                abs(preset.vramBudgetMb - snapshot.vramBudgetMb) / 1024f * 0.2f +
                (if (preset.keepWorldSceneInBackground == snapshot.keepWorldSceneInBackground) 0f else 0.15f) +
                (if (preset.predictiveTexturePreloading == snapshot.predictiveTexturePreloading) 0f else 0.1f) +
                (if (preset.auroraGodRaysEnabled == snapshot.auroraGodRaysEnabled) 0f else 0.15f) +
                (if (preset.auroraSkyEnabled == snapshot.auroraSkyEnabled) 0f else 0.15f) +
                (if (preset.pbrMaterialsEnabled == snapshot.pbrMaterialsEnabled) 0f else 0.1f) +
                abs(preset.level - snapshot.basePresetLevel) * 0.02f +
                abs(preset.anisotropyLevel - snapshot.anisotropyLevel) / RenderSettingBounds.MAX_ANISOTROPY_LEVEL * 0.08f +
                (if (preset.terrainTriplanarEnabled == snapshot.terrainTriplanarEnabled) 0f else 0.12f) +
                (if (preset.volumetricCloudsEnabled == snapshot.volumetricCloudsEnabled) 0f else 0.12f) +
                (if (preset.softShadowPcssEnabled == snapshot.softShadowPcssEnabled) 0f else 0.12f) +
                abs(preset.effectsBudgetTier.ordinal - snapshot.effectsBudgetTier.ordinal) * 0.03f
        }
        if (scope != GraphicsPresetApplyScope.WORLD_ONLY) {
            score +=
                (if (preset.gpuSkinningEnabled == snapshot.gpuSkinningEnabled) 0f else 0.15f) +
                abs(
                    normalizedAvatarComplexity(preset.maxAvatarComplexity) -
                        normalizedAvatarComplexity(snapshot.maxAvatarComplexity),
                ) / 350_000f * 0.35f +
                (if (preset.maxNonImpostorAvatars == snapshot.maxNonImpostorAvatars) 0f else 0.15f) +
                abs(preset.avatarPhysicsDetail - snapshot.avatarPhysicsDetail) * 0.2f +
                avatarLodDistance(preset, snapshot) +
                avatarPbrMaterialsDistance(preset, snapshot) +
                avatarDrawDistancePenalty(preset, snapshot) +
                maxAttachmentsDistance(preset.maxAttachmentsPerAvatar, snapshot.maxAttachmentsPerAvatar)
        }
        return score
    }

    fun nearestPresetLevel(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): Int {
        matchingPreset(
            snapshot,
            scope = scope,
            excludeAntiAliasing = excludeAntiAliasing,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )?.let { return it.level }
        var best = GraphicsPreset.MID
        var bestScore = Float.MAX_VALUE
        for (p in GraphicsPreset.entries) {
            val score = distanceScore(
                preset = p,
                snapshot = snapshot,
                scope = scope,
                excludeAntiAliasing = excludeAntiAliasing,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            )
            if (score < bestScore) {
                bestScore = score
                best = p
            }
        }
        return best.level
    }

    private fun normalizedAvatarComplexity(limit: Int): Float = if (limit <= RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED) {
        UNLIMITED_AVATAR_COMPLEXITY_SCORE_VALUE
    } else {
        limit.toFloat()
    }

    private fun avatarLodDistance(
        preset: GraphicsPreset,
        snapshot: GraphicsQualitySnapshot,
    ): Float {
        val presetMatchWorld = preset.avatarLodFactor <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD
        val snapshotMatchWorld = snapshot.avatarLodFactor <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD
        if (presetMatchWorld && snapshotMatchWorld) return 0f
        val presetEffective = if (presetMatchWorld) preset.lodFactor else preset.avatarLodFactor
        val snapshotEffective = if (snapshotMatchWorld) snapshot.lodFactor else snapshot.avatarLodFactor
        val sentinelPenalty = if (presetMatchWorld != snapshotMatchWorld) SENTINEL_MISMATCH_PENALTY else 0f
        return abs(presetEffective - snapshotEffective) * 0.04f + sentinelPenalty
    }

    private fun avatarPbrMaterialsDistance(
        preset: GraphicsPreset,
        snapshot: GraphicsQualitySnapshot,
    ): Float {
        if (preset.avatarPbrMaterialsMode == snapshot.avatarPbrMaterialsMode) return 0f
        val presetRank = avatarPbrFidelityRank(preset.avatarPbrMaterialsMode, preset.pbrMaterialsEnabled)
        val snapshotRank = avatarPbrFidelityRank(snapshot.avatarPbrMaterialsMode, snapshot.pbrMaterialsEnabled)
        val rankDelta = abs(presetRank - snapshotRank)
        return if (rankDelta == 0) 0.01f else rankDelta * 0.02f
    }

    private fun avatarPbrFidelityRank(
        mode: AvatarPbrMaterialsMode,
        worldPbrEnabled: Boolean,
    ): Int = when (mode) {
        AvatarPbrMaterialsMode.OFF -> 0
        AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> 1
        AvatarPbrMaterialsMode.MATCH_WORLD -> if (worldPbrEnabled) 2 else 0
        AvatarPbrMaterialsMode.FULL -> 2
    }

    private fun avatarDrawDistancePenalty(
        preset: GraphicsPreset,
        snapshot: GraphicsQualitySnapshot,
    ): Float {
        val presetMatchWorld = preset.avatarDrawDistanceMeters <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD
        val snapshotMatchWorld = snapshot.avatarDrawDistanceMeters <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD
        if (presetMatchWorld && snapshotMatchWorld) return 0f
        val presetEffective = if (presetMatchWorld) preset.drawDistanceMeters else preset.avatarDrawDistanceMeters
        val snapshotEffective = if (snapshotMatchWorld) snapshot.drawDistanceMeters else snapshot.avatarDrawDistanceMeters
        val sentinelPenalty = if (presetMatchWorld != snapshotMatchWorld) SENTINEL_MISMATCH_PENALTY else 0f
        return abs(presetEffective - snapshotEffective) / 128f * 0.04f + sentinelPenalty
    }

    private fun maxAttachmentsDistance(
        presetLimit: Int,
        snapshotLimit: Int,
    ): Float {
        if (presetLimit == snapshotLimit) return 0f
        val presetValue = normalizedMaxAttachments(presetLimit)
        val snapshotValue = normalizedMaxAttachments(snapshotLimit)
        val eitherSentinel = presetLimit <= RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ||
            snapshotLimit <= RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED
        val sentinelPenalty = if (eitherSentinel) SENTINEL_MISMATCH_PENALTY else 0f
        return abs(presetValue - snapshotValue) / RenderSettingBounds.MAX_MAX_ATTACHMENTS_PER_AVATAR * 0.04f + sentinelPenalty
    }

    private fun normalizedMaxAttachments(limit: Int): Float = when {
        limit <= RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> AUTO_MAX_ATTACHMENTS_SCORE_VALUE
        limit == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> UNLIMITED_MAX_ATTACHMENTS_SCORE_VALUE
        else -> limit.toFloat()
    }
}
