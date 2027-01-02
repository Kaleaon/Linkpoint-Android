package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator

internal fun WorldRenderer.applyPostFrameGovernorResult(
    frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
) {
    PostFrameGovernorReconciliation.apply(
        frameResult = frameResult,
        lastBudgetAllowSecondaryMaps = lastBudgetAllowSecondaryMaps,
        lastBudgetAllowAvatarSecondaryMaps = lastBudgetAllowAvatarSecondaryMaps,
        onVsyncDirty = { vsyncDirty = true },
        onDynamicResDirty = { dynamicResDirty = true },
        onSunShadowsDirty = { sunShadowsDirty = true },
        onQualityPostDirty = { qualityPostDirty = true },
        onSecondaryMaterialMapsChanged = { allowSecondaryMaps ->
            lastBudgetAllowSecondaryMaps = allowSecondaryMaps
            staticInstancePool.destroyAll()
            forceSync = true
            hudRenderer.invalidateTextures()
        },
        onAvatarSecondaryMaterialMapsChanged = { allowAvatarSecondaryMaps ->
            lastBudgetAllowAvatarSecondaryMaps = allowAvatarSecondaryMaps
            forceSync = true
            hudRenderer.invalidateTextures()
        },
        onBudgetTierChanged = {
            hudRenderer.invalidateTextures()
            lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                previousEffectiveCeiling = lastEffectiveMaxAvatarComplexity,
                userMaxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
                avatarComplexityScale = frameResult.budget.avatarComplexityScale,
                deviceTier = deviceTier,
            ) {
                forceSync = true
            }
        },
    )
}
