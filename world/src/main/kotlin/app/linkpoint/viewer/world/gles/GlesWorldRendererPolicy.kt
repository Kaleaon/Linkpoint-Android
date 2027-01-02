package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shouldAllowStereoPreviewForRenderer
import kotlin.math.roundToInt

internal fun GlesWorldRenderer.effectivePbrMaterialsEnabled(): Boolean = pbrMaterialsEnabled && deviceTier != DeviceTier.CONSTRAINED

internal fun GlesWorldRenderer.resolveAvatarQualityPolicy(
    budget: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetSnapshot = currentBudget,
): app.linkpoint.viewer.world.shared.AvatarQualityResolution = app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy.resolve(
    tierPolicy = RenderTierPolicy.forTier(deviceTier),
    budget = budget,
    worldLodFactor = lodFactor,
    userAvatarLodFactor = avatarLodFactor,
    worldPbrMaterialsEnabled = effectivePbrMaterialsEnabled(),
    userAvatarPbrMaterialsMode = avatarPbrMaterialsMode,
    worldDrawDistanceMeters = drawDistanceMeters,
    userAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
    rlvaMaxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters,
    userMaxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
    batterySaverEnabled = effectiveBatterySaver,
    thermalProtectionActive = appliedThermalTier == app.linkpoint.viewer.world.ThermalHeadroomTier.THROTTLED,
    pbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan,
)

internal fun GlesWorldRenderer.isPbrEnabledForObject(o: SimObject): Boolean {
    if (deviceTier == DeviceTier.CONSTRAINED) return false
    val attachRoot = session.scene.attachmentRoot(o)
    return if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) {
        resolveAvatarQualityPolicy().avatarPbrEnabled
    } else {
        effectivePbrMaterialsEnabled()
    }
}

internal fun GlesWorldRenderer.isEffectiveStereoPreviewActive(width: Int = viewportWidth): Boolean = shouldAllowStereoPreviewForRenderer(
    stereoPreviewEnabled = stereoPreviewEnabled,
    viewportWidth = width,
    deviceTier = deviceTier,
    effectiveBatterySaver = effectiveBatterySaver,
    appliedThermalTier = appliedThermalTier,
    powerStateThermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
    budgetTier = currentBudget.tier,
)

internal fun GlesWorldRenderer.reflectionCacheVersion(): Long = combineGlesReflectionCacheVersion(
    structuralVersion = session.scene.structuralVersion,
    rlvaVisualEpoch = rlvaVisualEpoch,
)

internal fun GlesWorldRenderer.invalidateReflectionCachesForRlvaEpochChange() {
    localProbeCapturePass?.invalidateCachedProbes()
    activeLocalProbeTexId = 0
    activeLocalProbeUniforms = null
    localProbeCrossFade.reset()
    planarMirrorPass?.invalidateCachedReflection()
    waterReflectionPass?.invalidateCachedReflection()
}

internal fun GlesWorldRenderer.effectiveDrawDistanceMeters(): Float = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
    userDrawDistanceMeters = drawDistanceMeters,
    drawDistanceScale = currentBudget.drawDistanceScale,
    deviceTier = deviceTier,
)

internal fun GlesWorldRenderer.resolveAvatarSkinDistances(
    maxAvatarDistanceMeters: Float? = null,
    avatarDrawDistanceMeters: Float? = resolveAvatarQualityPolicy().effectiveAvatarDrawDistanceMeters,
    degradationPriority: GovernorDegradationPriority = currentBudget.degradationPriority,
): WorldRenderOptimization.AvatarSkinDistances = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
    deviceTier = deviceTier,
    budgetTier = currentBudget.tier,
    batterySaverEnabled = effectiveBatterySaver,
    drawDistanceMeters = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
        effectiveWorldDrawDistanceMeters = effectiveDrawDistanceMeters(),
        effectiveAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
    ),
    degradationPriority = degradationPriority,
).clampedToMaxDistance(maxAvatarDistanceMeters)

internal fun GlesWorldRenderer.effectiveMaxDrawnObjects(): Int = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
    userMaxDrawnObjects = maxDrawnObjects,
    drawnObjectsScale = currentBudget.drawnObjectsScale,
    deviceTier = deviceTier,
)

internal fun GlesWorldRenderer.effectiveMaxAvatarComplexity(): Int = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
    userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
    avatarComplexityScale = currentBudget.avatarComplexityScale,
    deviceTier = deviceTier,
)

internal fun GlesWorldRenderer.effectiveTerrainMaxTextureDimension(
    caps: GlesSoftwareRendererCapabilities = softwareRendererCaps,
): Int = minOf(
    caps.maxTerrainArrayDimension.coerceAtLeast(1),
    textureFetcher.maxDimension.coerceAtLeast(1),
)

internal fun GlesWorldRenderer.appliedRenderScalePercent(): Int = (appliedRenderScale * 100f).roundToInt().coerceIn(50, 100)

internal fun GlesWorldRenderer.shouldAllowEs2WindowMsaa(): Boolean = GlesAntiAliasingPolicy.shouldAllowEs2WindowMsaa(
    requestedMode = antiAliasingMode,
    deviceTier = deviceTier,
    batterySaverEnabled = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaverEnabled,
        telemetry = displayPowerMonitor.telemetry.value,
    ),
    thermalThrottling = effectiveThermalThrottling,
    conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
)

internal fun GlesWorldRenderer.objectSignature(
    o: SimObject,
    lod: String?,
    ownerKey: Long,
    maxBonesSupported: Int = GlesShaderCatalog.MAX_GPU_BONES_ES3,
    attachmentPoint: Int = 0,
    isJellyDolled: Boolean = false,
): Int = computeGlesObjectSignature(
    o = o,
    lod = lod,
    ownerKey = ownerKey,
    gpuSkinningEnabled = gpuSkinningEnabled,
    maxBonesSupported = maxBonesSupported,
    attachmentPoint = attachmentPoint,
    animeshRootLocalId = session.scene.animeshRoot(o)?.localId ?: 0L,
    foliageTerrainKey = if (o.isGrass) FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap) else 0L,
    isJellyDolled = isJellyDolled,
)

/**
 * Combine `SceneStore.structuralVersion` with the monotonic `rlvaVisualEpoch` into a single
 * 64-bit cache key for local reflection probes and stationary planar mirrors. Returns
 * [structuralVersion] unchanged when [rlvaVisualEpoch] is `0L`.
 */
internal fun combineGlesReflectionCacheVersion(
    structuralVersion: Long,
    rlvaVisualEpoch: Long,
): Long = if (rlvaVisualEpoch == 0L) {
    structuralVersion
} else {
    structuralVersion xor (rlvaVisualEpoch * -7046029254386353131L)
}
