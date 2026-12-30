package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.WorldRenderOptimization.EarlyRefreshFaceGuard
import app.linkpoint.viewer.world.WorldRenderOptimization.EntityBlendRenderState
import app.linkpoint.viewer.world.WorldRenderOptimization.FilamentFaceShader
import app.linkpoint.viewer.world.WorldRenderOptimization.SplitRenderableLifecycle
import app.linkpoint.viewer.world.WorldRenderOptimization.SplitRenderablePlan
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

internal fun WorldRenderOptimization.selectFilamentFaceShaderImpl(
    resolvedAlpha: ResolvedFaceAlpha,
    fullbright: Boolean,
    glow: Float = 0f,
    hud: Boolean = false,
    allowLitBlend: Boolean = true,
    allowLit: Boolean = true,
    isUnlit: Boolean = false,
    transmissionFactor: Float = 0f,
    allowLitRefraction: Boolean = false,
    thicknessFactor: Float = 0f,
): FilamentFaceShader {
    if (hud) {
        return when {
            resolvedAlpha.isBlended -> FilamentFaceShader.UNLIT_BLEND
            resolvedAlpha.isMasked -> FilamentFaceShader.UNLIT_MASK
            else -> FilamentFaceShader.UNLIT_OPAQUE
        }
    }
    val canUseRefractive = !fullbright && !isUnlit && allowLit && allowLitRefraction &&
        transmissionFactor.isFinite() && transmissionFactor > 0f
    val refractiveShader = if (thicknessFactor.isFinite() && thicknessFactor > 0f) {
        FilamentFaceShader.REFRACTIVE_LIT
    } else {
        FilamentFaceShader.REFRACTIVE_THIN_LIT
    }
    return when (resolvedAlpha.kind) {
        ResolvedAlphaKind.HIDDEN -> FilamentFaceShader.HIDDEN

        ResolvedAlphaKind.OPAQUE -> when {
            canUseRefractive -> refractiveShader
            fullbright || isUnlit || !allowLit -> FilamentFaceShader.UNLIT_OPAQUE
            else -> FilamentFaceShader.OPAQUE_LIT
        }

        ResolvedAlphaKind.MASK ->
            if (fullbright || isUnlit || !allowLit) FilamentFaceShader.UNLIT_MASK else FilamentFaceShader.MASKED_LIT

        ResolvedAlphaKind.BLEND -> when {
            canUseRefractive -> refractiveShader
            !fullbright && !isUnlit && allowLit && allowLitBlend -> FilamentFaceShader.BLEND_LIT
            else -> FilamentFaceShader.UNLIT_BLEND
        }
    }
}

internal fun WorldRenderOptimization.faceRequiresCpuSkinningImpl(
    fullbright: Boolean,
    alpha: Float,
    isInvisible: Boolean,
    isBom: Boolean,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    alphaMode: AlphaMode? = null,
    glow: Float = 0f,
    hasMaskedSkinnedShader: Boolean = true,
    hasUnlitSkinnedShader: Boolean = true,
    legacyAlphaMode: LegacyAlphaMode? = null,
    legacyAlphaCutoff: Float = 0f,
    pbrAlphaCutoff: Float = 0.5f,
    hasBlendSkinnedShader: Boolean = true,
    allowLitBlend: Boolean = true,
    isUnlit: Boolean = false,
): Boolean {
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = isInvisible,
        faceAlpha = alpha,
        isBom = isBom,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = alphaMode,
        pbrAlphaCutoff = pbrAlphaCutoff,
        legacyAlphaMode = legacyAlphaMode,
        legacyAlphaCutoff = legacyAlphaCutoff,
    )
    return when (
        selectFilamentFaceShader(
            resolvedAlpha,
            fullbright = fullbright,
            glow = glow,
            hud = false,
            allowLitBlend = allowLitBlend,
            isUnlit = isUnlit,
        )
    ) {
        FilamentFaceShader.HIDDEN, FilamentFaceShader.MASKED_LIT -> !hasMaskedSkinnedShader
        FilamentFaceShader.BLEND_LIT, FilamentFaceShader.REFRACTIVE_LIT, FilamentFaceShader.REFRACTIVE_THIN_LIT -> !hasBlendSkinnedShader && !hasUnlitSkinnedShader
        FilamentFaceShader.UNLIT_OPAQUE, FilamentFaceShader.UNLIT_MASK, FilamentFaceShader.UNLIT_BLEND -> !hasUnlitSkinnedShader
        FilamentFaceShader.OPAQUE_LIT -> false
    }
}

internal fun WorldRenderOptimization.isLitBlendAllowedImpl(
    batterySaverActive: Boolean,
    budgetTier: AdaptiveFrameGovernor.BudgetTier,
    tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
    primLitBlendReady: Boolean = true,
): Boolean = !batterySaverActive &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE &&
    tierPolicy.allowLitBlend &&
    primLitBlendReady

internal fun WorldRenderOptimization.isTwoPassBlendAllowedImpl(
    batterySaverActive: Boolean,
    budgetTier: AdaptiveFrameGovernor.BudgetTier,
    tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
    thermalPressure: ThermalPressure = ThermalPressure.NONE,
    primBlend2PassReady: Boolean = true,
    primLitBlend2PassReady: Boolean = true,
    litBlendAllowed: Boolean = true,
): Boolean = !batterySaverActive &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE &&
    tierPolicy.allowTwoPassBlend &&
    thermalPressure == ThermalPressure.NONE &&
    primBlend2PassReady &&
    (!litBlendAllowed || primLitBlend2PassReady)

internal fun WorldRenderOptimization.isLitRefractionAllowedImpl(
    postProcessingSupported: Boolean,
    batterySaverActive: Boolean = false,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
    primLitRefractReady: Boolean = true,
    thermalThrottling: Boolean = false,
    primLitRefractThinReady: Boolean = primLitRefractReady,
): Boolean = FilamentRenderPolicy.resolveScreenSpaceRefractionEnabled(
    postProcessingSupported = postProcessingSupported,
    deviceTier = tierPolicy.tier,
    batterySaverEnabled = batterySaverActive,
    thermalThrottling = thermalThrottling,
    conserveMode = budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
    hasRefractiveMaterials = primLitRefractReady && primLitRefractThinReady,
) && tierPolicy.allowScreenSpaceRefraction

internal fun WorldRenderOptimization.isAvatarSkinSubsurfaceAllowedImpl(
    tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
    materialReady: Boolean = true,
    batterySaverActive: Boolean = false,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    thermalThrottling: Boolean = false,
): Boolean = tierPolicy.allowAvatarSkinSubsurface &&
    materialReady &&
    !batterySaverActive &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE &&
    !thermalThrottling

internal fun WorldRenderOptimization.resolveClassicAvatarHeadSplitPlanImpl(
    bakedSlots: IntArray,
): WorldRenderOptimization.ClassicAvatarHeadSplitPlan {
    var headCount = 0
    for (slot in bakedSlots) {
        if (isClassicAvatarHeadFace(slot)) headCount++
    }
    val bodyCount = bakedSlots.size - headCount
    if (headCount == 0 || bodyCount == 0) {
        return WorldRenderOptimization.ClassicAvatarHeadSplitPlan(
            bodyFaceIndices = IntArray(bakedSlots.size) { it },
            headFaceIndices = IntArray(0),
        )
    }
    val bodyIndices = IntArray(bodyCount)
    val headIndices = IntArray(headCount)
    var bIdx = 0
    var hIdx = 0
    for (i in bakedSlots.indices) {
        if (isClassicAvatarHeadFace(bakedSlots[i])) {
            headIndices[hIdx++] = i
        } else {
            bodyIndices[bIdx++] = i
        }
    }
    return WorldRenderOptimization.ClassicAvatarHeadSplitPlan(
        bodyFaceIndices = bodyIndices,
        headFaceIndices = headIndices,
    )
}

internal fun WorldRenderOptimization.resolveSplitRenderablePlanImpl(
    shaderPaths: Array<String>,
    isMirror: Boolean = false,
    hud: Boolean = false,
): SplitRenderablePlan {
    if (hud) {
        return SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
            primaryWaterLayerMaskValues = null,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )
    }
    var blendCount = 0
    for (path in shaderPaths) {
        if (isBlendShaderPath(path)) blendCount++
    }
    val opaqueCount = shaderPaths.size - blendCount
    return when {
        opaqueCount > 0 && blendCount > 0 -> {
            val opaqueIndices = IntArray(opaqueCount)
            val blendIndices = IntArray(blendCount)
            var oIdx = 0
            var bIdx = 0
            for (i in shaderPaths.indices) {
                if (isBlendShaderPath(shaderPaths[i])) {
                    blendIndices[bIdx++] = i
                } else {
                    opaqueIndices[oIdx++] = i
                }
            }
            SplitRenderablePlan(
                primaryFaceIndices = opaqueIndices,
                blendFaceIndices = blendIndices,
                isMixed = true,
                primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
                primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.CASTER_LAYER_VALUES,
                blendPriority = FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES,
                blendWaterLayerMaskValues = WaterRenderLayers.NON_CASTER_LAYER_VALUES,
            )
        }

        blendCount > 0 -> SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES,
            primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.NON_CASTER_LAYER_VALUES,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )

        else -> SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
            primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.CASTER_LAYER_VALUES,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )
    }
}

internal fun SplitRenderableLifecycle.syncDrawnSplitImpl(
    primaryEntity: Int,
    currentBlendEntity: Int,
    currentPrimaryFaceIndices: IntArray,
    currentBlendFaceIndices: IntArray,
    plan: SplitRenderablePlan,
    hiddenInScene: Boolean,
    createCompanionEntity: () -> Int,
    destroyCompanionEntity: (Int) -> Unit,
    rebuildRenderable: (entity: Int, faceIndices: IntArray, priority: Int, waterLayerMaskValues: Int?, addToScene: Boolean) -> Unit,
    updatePriorityAndLayer: (entity: Int, priority: Int, waterLayerMaskValues: Int?) -> Unit,
    applyCompanionTransform: (Int) -> Unit,
    syncSkinningBones: (Int) -> Unit,
): SplitRenderableLifecycle.SyncResult {
    val partitionChanged = !plan.matchesPartition(currentPrimaryFaceIndices, currentBlendFaceIndices) ||
        (plan.isMixed && currentBlendEntity == 0) ||
        (!plan.isMixed && currentBlendEntity != 0)
    if (!partitionChanged) {
        updatePriorityAndLayer(primaryEntity, plan.primaryPriority, plan.primaryWaterLayerMaskValues)
        if (currentBlendEntity != 0 && plan.blendPriority != null) {
            updatePriorityAndLayer(currentBlendEntity, plan.blendPriority, plan.blendWaterLayerMaskValues)
        }
        return SplitRenderableLifecycle.SyncResult(
            blendEntity = currentBlendEntity,
            primaryFaceIndices = currentPrimaryFaceIndices,
            blendFaceIndices = currentBlendFaceIndices,
            rebuilt = false,
        )
    }
    var nextBlendEntity = currentBlendEntity
    if (!plan.isMixed && nextBlendEntity != 0) {
        destroyCompanionEntity(nextBlendEntity)
        nextBlendEntity = 0
    }
    rebuildRenderable(
        primaryEntity,
        plan.primaryFaceIndices,
        plan.primaryPriority,
        plan.primaryWaterLayerMaskValues,
        !hiddenInScene,
    )
    syncSkinningBones(primaryEntity)
    if (plan.isMixed) {
        if (nextBlendEntity == 0) {
            nextBlendEntity = createCompanionEntity()
            applyCompanionTransform(nextBlendEntity)
        }
        rebuildRenderable(
            nextBlendEntity,
            plan.blendFaceIndices,
            plan.blendPriority ?: FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES,
            plan.blendWaterLayerMaskValues,
            !hiddenInScene,
        )
        syncSkinningBones(nextBlendEntity)
    }
    return SplitRenderableLifecycle.SyncResult(
        blendEntity = nextBlendEntity,
        primaryFaceIndices = plan.primaryFaceIndices,
        blendFaceIndices = plan.blendFaceIndices,
        rebuilt = true,
    )
}

internal fun WorldRenderOptimization.shouldRebindForBlendTierChangeImpl(
    appliedLitBlendAllowed: Boolean,
    allowLitBlend: Boolean,
    appliedShaderPath: String,
    appliedTwoPassBlendAllowed: Boolean = true,
    allowTwoPassBlend: Boolean = appliedTwoPassBlendAllowed,
): Boolean = (appliedLitBlendAllowed != allowLitBlend || appliedTwoPassBlendAllowed != allowTwoPassBlend) &&
    appliedShaderPath != SHADER_PATH_PRIM_BLEND_HIGHLIGHT &&
    isBlendShaderPath(appliedShaderPath)

internal fun WorldRenderOptimization.shouldRebindForCoreLitMaterialGenerationChangeImpl(
    appliedCoreLitGeneration: Int,
    currentCoreLitGeneration: Int,
    appliedShaderPath: String,
): Boolean = appliedCoreLitGeneration != currentCoreLitGeneration &&
    isCoreLitShaderPath(appliedShaderPath)

internal fun WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwapImpl(
    appliedCoreLitGeneration: Int,
    currentCoreLitGeneration: Int,
): Boolean = appliedCoreLitGeneration != currentCoreLitGeneration

internal fun WorldRenderOptimization.resolveEntityBlendRenderStateImpl(
    shaderPaths: Array<String>,
    isMirror: Boolean = false,
): EntityBlendRenderState {
    var hasBlend = false
    var allBlend = shaderPaths.isNotEmpty()
    for (path in shaderPaths) {
        if (isBlendShaderPath(path)) {
            hasBlend = true
        } else {
            allBlend = false
        }
    }
    val priority = if (hasBlend) {
        FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES
    } else {
        FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD
    }
    val waterLayerMaskValues = when {
        isMirror -> null
        allBlend -> WaterRenderLayers.NON_CASTER_LAYER_VALUES
        else -> WaterRenderLayers.CASTER_LAYER_VALUES
    }
    return EntityBlendRenderState(
        hasBlend = hasBlend,
        allBlend = allBlend,
        priority = priority,
        waterLayerMaskValues = waterLayerMaskValues,
    )
}

internal fun WorldRenderOptimization.shouldHighlightTransparentFaceImpl(
    highlightTransparent: Boolean,
    hud: Boolean = false,
    isMirror: Boolean = false,
    isInvisibleTexture: Boolean = false,
    faceAlpha: Float = 1f,
    isBom: Boolean = false,
    textureHasAlpha: Boolean = false,
    textureFullyTransparent: Boolean = false,
    pbrAlphaMode: AlphaMode? = null,
    pbrAlphaCutoff: Float = 0.5f,
    legacyAlphaMode: LegacyAlphaMode? = null,
    legacyAlphaCutoff: Float = 0f,
    fullbright: Boolean = false,
    glow: Float = 0f,
    allowLitBlend: Boolean = true,
): Boolean {
    if (!highlightTransparent || hud || isMirror) return false
    if (faceAlpha < 0.99f) return true
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = isInvisibleTexture,
        faceAlpha = faceAlpha,
        isBom = isBom,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = pbrAlphaMode,
        pbrAlphaCutoff = pbrAlphaCutoff,
        legacyAlphaMode = legacyAlphaMode,
        legacyAlphaCutoff = legacyAlphaCutoff,
    )
    return when (
        selectFilamentFaceShader(
            resolvedAlpha = resolvedAlpha,
            fullbright = fullbright,
            glow = glow,
            hud = false,
            allowLitBlend = allowLitBlend,
        )
    ) {
        FilamentFaceShader.HIDDEN,
        FilamentFaceShader.BLEND_LIT,
        FilamentFaceShader.REFRACTIVE_LIT,
        FilamentFaceShader.REFRACTIVE_THIN_LIT,
        FilamentFaceShader.UNLIT_BLEND,
        -> true

        FilamentFaceShader.OPAQUE_LIT,
        FilamentFaceShader.MASKED_LIT,
        FilamentFaceShader.UNLIT_OPAQUE,
        FilamentFaceShader.UNLIT_MASK,
        -> false
    }
}

internal fun WorldRenderOptimization.shouldHideTransparentFaceImpl(
    hud: Boolean,
    isInvisibleTexture: Boolean,
    alpha: Float,
    isBom: Boolean,
    pbrAlphaMode: AlphaMode?,
    textureFullyTransparent: Boolean = false,
    legacyAlphaMode: LegacyAlphaMode? = null,
): Boolean = AlphaResolver.shouldHideTransparentFace(
    hud = hud,
    isInvisibleTexture = isInvisibleTexture,
    faceAlpha = alpha,
    isBom = isBom,
    pbrAlphaMode = pbrAlphaMode,
    textureFullyTransparent = textureFullyTransparent,
    legacyAlphaMode = legacyAlphaMode,
)

internal fun WorldRenderOptimization.evaluateEarlyRefreshFaceGuardImpl(
    highlightTransparent: Boolean,
    staticHidden: Boolean,
    faceAlpha: Float,
    appliedShaderPath: String,
    appliedHighlightTransparent: Boolean,
    appliedLitBlendAllowed: Boolean,
    allowLitBlend: Boolean,
    appliedTwoPassBlendAllowed: Boolean = true,
    allowTwoPassBlend: Boolean = appliedTwoPassBlendAllowed,
): EarlyRefreshFaceGuard {
    val wantEarlyHighlight = highlightTransparent && (
        staticHidden ||
            faceAlpha < 0.99f ||
            isBlendShaderPath(appliedShaderPath) ||
            appliedHighlightTransparent
        )
    val blendTierChanged = shouldRebindForBlendTierChange(
        appliedLitBlendAllowed = appliedLitBlendAllowed,
        allowLitBlend = allowLitBlend,
        appliedShaderPath = appliedShaderPath,
        appliedTwoPassBlendAllowed = appliedTwoPassBlendAllowed,
        allowTwoPassBlend = allowTwoPassBlend,
    )
    return EarlyRefreshFaceGuard(
        wantEarlyHighlight = wantEarlyHighlight,
        blendTierChanged = blendTierChanged,
    )
}

internal fun WorldRenderOptimization.resolveEffectiveShadowDetailImpl(
    shadowDetail: Int,
    shadowsSupported: Boolean,
): Int = if (shadowsSupported) shadowDetail else 0

internal fun WorldRenderOptimization.canUseOpaqueGpuSkinningImpl(
    gpuSkinningEnabled: Boolean,
    materialReady: Boolean,
    cpuSkinRequired: Boolean,
    boneCount: Int,
    allFacesRigged: Boolean,
    anyFaceRequiresCpu: Boolean,
    gpuSkinningSupported: Boolean = true,
): Boolean = gpuSkinningEnabled &&
    gpuSkinningSupported &&
    materialReady &&
    !cpuSkinRequired &&
    boneCount in 1..255 &&
    allFacesRigged &&
    !anyFaceRequiresCpu

internal fun WorldRenderOptimization.shouldEmitParticlesImpl(
    localId: Long,
    filter: RenderDebugFilter,
    isAttachment: Boolean,
    isSelfAttachment: Boolean,
    isMesh: Boolean,
    isSculpt: Boolean,
    isPrim: Boolean,
    isMouselook: Boolean,
    ownerJellyDolled: Boolean,
    distSq: Float,
    maxDistanceMeters: Float,
    attachmentPoint: Int = 0,
    isRiggedHeadAttachment: Boolean = false,
): Boolean {
    val isolated = filter.isolatedLocalId
    if (isolated != null) return localId == isolated
    if (!filter.showParticles) return false
    if (ownerJellyDolled) return false
    if (distSq > maxDistanceMeters * maxDistanceMeters) return false
    return filter.shouldDrawObject(
        localId = localId,
        isAvatar = false,
        isSelfAvatar = false,
        isAttachment = isAttachment,
        isSelfAttachment = isSelfAttachment,
        isMesh = isMesh,
        isSculpt = isSculpt,
        isPrim = isPrim,
        isMouselook = isMouselook,
        attachmentPoint = attachmentPoint,
        isRiggedHeadAttachment = isRiggedHeadAttachment,
    )
}
