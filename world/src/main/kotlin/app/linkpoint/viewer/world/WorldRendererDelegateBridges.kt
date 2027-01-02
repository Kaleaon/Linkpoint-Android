package app.linkpoint.viewer.world

import android.view.Surface
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.DiagnosticTextureInfo
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.VirtualAccessibilityTarget
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MorphTargetBuffer
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import java.util.UUID

internal fun WorldRenderer.executeOffscreenHdrCapturePass(
    request: PendingHdrCaptureRequest,
    srcW: Int,
    srcH: Int,
) = hudDelegate.executeOffscreenHdrCapturePass(request, srcW, srcH)

internal fun WorldRenderer.executeOffscreenHiResSnapshotPass(
    request: PendingHiResSnapshotRequest,
) = hudDelegate.executeOffscreenHiResSnapshotPass(request)

internal fun WorldRenderer.needsIsolatedAspectSnapshotRefresh(
    request: PendingHiResSnapshotRequest,
    liveWidth: Int,
    liveHeight: Int,
): Boolean = hudDelegate.needsIsolatedAspectSnapshotRefresh(request, liveWidth, liveHeight)

internal fun WorldRenderer.executeIsolatedAspectOffscreenHiResSnapshotPass(
    request: PendingHiResSnapshotRequest,
    liveWidth: Int,
    liveHeight: Int,
    liveAspect: Double,
    prepared: PreparedOffscreenFrame,
    frameTimeNanos: Long,
) = hudDelegate.executeIsolatedAspectOffscreenHiResSnapshotPass(
    request = request,
    liveWidth = liveWidth,
    liveHeight = liveHeight,
    liveAspect = liveAspect,
    prepared = prepared,
    frameTimeNanos = frameTimeNanos,
)

internal fun WorldRenderer.effectiveDrawDistanceMeters(): Float = hudDelegate.effectiveDrawDistanceMeters()

internal fun WorldRenderer.effectiveMaxDrawnObjects(): Int = hudDelegate.effectiveMaxDrawnObjects()

internal fun WorldRenderer.effectiveMaxAvatarComplexity(): Int = hudDelegate.effectiveMaxAvatarComplexity()

internal fun WorldRenderer.currentGraphicsQualitySnapshot(): GraphicsQualitySnapshot = hudDelegate.currentGraphicsQualitySnapshot()

internal fun WorldRenderer.currentGraphicsPreset(): GraphicsPreset = GraphicsPreset.byLevel(basePresetLevel)

internal fun WorldRenderer.resolveEffectsBudget(): ResolvedEffectsBudget = hudDelegate.resolveEffectsBudget()

internal fun WorldRenderer.isEffectiveStereoPreviewActive(width: Int = viewportWidth): Boolean = hudDelegate.isEffectiveStereoPreviewActive(width)

internal fun WorldRenderer.currentPowerLoadPolicy(): FilamentPowerLoadPolicy = hudDelegate.currentPowerLoadPolicy()

internal fun WorldRenderer.releaseRefractionTargets() = hudDelegate.releaseRefractionTargets()

internal fun WorldRenderer.releaseStereoRefractionTargets() = hudDelegate.releaseStereoRefractionTargets()

internal fun WorldRenderer.releaseSceneDepthTarget() = hudDelegate.releaseSceneDepthTarget()

internal fun WorldRenderer.syncDynamicResolution() = hudDelegate.syncDynamicResolution()

internal fun WorldRenderer.syncVSyncAndDisplayInfo() = hudDelegate.syncVSyncAndDisplayInfo()

internal fun WorldRenderer.applySurfaceFrameRate(surface: Surface?, decision: VSyncDecision) = surfaceFrameRateApplier.apply(surface, decision)

internal fun WorldRenderer.drawnBoundRadius(d: Drawn, isAvatarOrAnimesh: Boolean = false): Float = hudDelegate.drawnBoundRadius(d, isAvatarOrAnimesh)

internal fun WorldRenderer.anyProjectorFrustumIntersects(
    cx: Float,
    cy: Float,
    cz: Float,
    radius: Float,
): Boolean = hudDelegate.anyProjectorFrustumIntersects(cx, cy, cz, radius)

internal fun WorldRenderer.markProjectorShadowDirtyIfInFrustum(
    cx: Float,
    cy: Float,
    cz: Float,
    radius: Float,
    isAvatar: Boolean,
) = hudDelegate.markProjectorShadowDirtyIfInFrustum(cx, cy, cz, radius, isAvatar)

internal fun WorldRenderer.applyTransformAndMarkProjectorShadow(
    d: Drawn,
    px: Float,
    py: Float,
    pz: Float,
    qx: Float,
    qy: Float,
    qz: Float,
    qw: Float,
    sx: Float,
    sy: Float,
    sz: Float,
    isAvatar: Boolean,
    isAvatarOrAnimeshBounds: Boolean = isAvatar,
) = hudDelegate.applyTransformAndMarkProjectorShadow(d, px, py, pz, qx, qy, qz, qw, sx, sy, sz, isAvatar, isAvatarOrAnimeshBounds)

internal fun WorldRenderer.collectScopedProjectorNativeHandles(
    projectors: List<SpotProjector>,
    out: MutableSet<Long>,
) = hudDelegate.collectScopedProjectorNativeHandles(projectors, out)

internal fun WorldRenderer.syncMonoOffscreenTargetSize(width: Int, height: Int) = frameLoopDelegate.syncMonoOffscreenTargetSize(width, height)

internal fun WorldRenderer.recomputeDrawnLoadMetrics() = frameLoopDelegate.recomputeDrawnLoadMetrics()

internal fun WorldRenderer.refreshVisibleDrawLoadForTelemetrySnapshot() = frameLoopDelegate.refreshVisibleDrawLoadForTelemetrySnapshot()

internal fun WorldRenderer.estimateShadowAndPassBufferBytes(): Long = computeGpuMemoryBreakdown().passBufferBytes

internal fun WorldRenderer.recordAndSkipFrame(
    frameTimeNanos: Long,
    hint: Renderer.SkipFrameHint,
) = frameLoopDelegate.recordAndSkipFrame(frameTimeNanos, hint)

internal fun WorldRenderer.isRiggedMeshObject(o: SimObject): Boolean = pickingSupport.isRiggedMeshObject(o)

internal fun WorldRenderer.pickTransformForObject(o: SimObject): Pair<Vec3, Quat>? = pickingSupport.pickTransformForObject(o)

internal fun WorldRenderer.cpuFacesForPick(o: SimObject, distance: Float): List<MeshFace>? = pickingSupport.cpuFacesForPick(o, distance)

internal fun WorldRenderer.update(
    dt: Float,
    now: Long,
    activeWidth: Int = viewportWidth,
    activeHeight: Int = viewportHeight,
    activeAspect: Double = aspect,
) = sceneSyncDelegate.update(
    dt = dt,
    now = now,
    activeWidth = activeWidth,
    activeHeight = activeHeight,
    activeAspect = activeAspect,
)

internal fun WorldRenderer.syncObjects(
    now: Long,
    dt: Float = 0f,
    preUploadedTextures: Set<UUID> = emptySet(),
    activeWidth: Int = viewportWidth,
    activeHeight: Int = viewportHeight,
    activeAspect: Double = aspect,
    effectiveStereoActive: Boolean = activeFrameEffectiveStereoActive,
) = sceneSyncDelegate.syncObjects(
    now = now,
    dt = dt,
    preUploadedTextures = preUploadedTextures,
    activeWidth = activeWidth,
    activeHeight = activeHeight,
    activeAspect = activeAspect,
    effectiveStereoActive = effectiveStereoActive,
)

internal fun WorldRenderer.syncWaterPrims(
    nowMs: Long,
    activeHeight: Int = viewportHeight,
) = sceneSyncDelegate.syncWaterPrims(nowMs, activeHeight)

internal fun WorldRenderer.selectInteractiveTargets(candidates: List<SceneDrawCandidate>): List<VirtualAccessibilityTarget> = avatarEffectsDelegate.selectInteractiveTargets(candidates)

internal fun WorldRenderer.interactiveTargetsChanged(
    previous: List<VirtualAccessibilityTarget>,
    next: List<VirtualAccessibilityTarget>,
): Boolean = avatarEffectsDelegate.interactiveTargetsChanged(previous, next)

internal fun WorldRenderer.buildVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> = avatarEffectsDelegate.buildVirtualAccessibilityNodes(viewWidth, viewHeight)

internal fun WorldRenderer.syncAvatarJointOverrides() = avatarEffectsDelegate.syncAvatarJointOverrides()

internal fun WorldRenderer.updateAvatarsEveryFrame(dt: Float, now: Long, posesAlreadyUpdated: Boolean = false) = avatarEffectsDelegate.updateAvatarsEveryFrame(dt, now, posesAlreadyUpdated)

internal fun WorldRenderer.buildRiggedOrStaticMeshDrawn(
    o: SimObject,
    ownerAvatar: SimObject?,
    animeshRoot: SimObject?,
    sig: Int,
    lod: String,
    dist: Float,
    selfLocalId: Long?,
    castShadows: Boolean,
    isSelfAttachment: Boolean,
    attachmentPointName: String?,
    assetStr: String?,
    geomKind: String,
    onMissingAsset: (UUID) -> Unit,
    pendingSceneAdditions: EntityBatchBuffer? = null,
    mouselookSelfHidden: Boolean = false,
): Drawn? = avatarEffectsDelegate.buildRiggedOrStaticMeshDrawn(
    o,
    ownerAvatar,
    animeshRoot,
    sig,
    lod,
    dist,
    selfLocalId,
    castShadows,
    isSelfAttachment,
    attachmentPointName,
    assetStr,
    geomKind,
    onMissingAsset,
    pendingSceneAdditions,
    mouselookSelfHidden,
)

internal fun WorldRenderer.stepDynamicEffects(nowNanos: Long) = avatarEffectsDelegate.stepDynamicEffects(nowNanos)

internal fun WorldRenderer.setDrawnCastShadows(
    d: Drawn,
    castShadows: Boolean,
    transparentShadowsEnabled: Boolean = WorldRenderOptimization.isTransparentShadowCastingEnabled(
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaverEnabled = effectiveBatterySaver,
    ),
) = avatarEffectsDelegate.setDrawnCastShadows(d, castShadows, transparentShadowsEnabled)

internal fun WorldRenderer.setDrawnSceneHidden(
    d: Drawn,
    hide: Boolean,
    hideBatch: EntityBatchBuffer? = null,
    showBatch: EntityBatchBuffer? = null,
) = avatarEffectsDelegate.setDrawnSceneHidden(d, hide, hideBatch, showBatch)

internal fun WorldRenderer.syncBeacon(now: Long) {
    avatarEffectsDelegate.syncBeacon(now)
    arrayGhostOverlayRenderer.sync(
        engine = engine,
        scene = scene,
        tm = tm,
        materials = materials,
        lighting = lighting,
        preview = arrayGhostPreview,
    )
    sitTargetGhostOverlayRenderer.sync(
        engine = engine,
        scene = scene,
        tm = tm,
        materials = materials,
        lighting = lighting,
        preview = sitTargetGhostPreview,
    )
}

internal fun WorldRenderer.clearParcelOverlayRenderables(resetSyncState: Boolean = false) = avatarEffectsDelegate.clearParcelOverlayRenderables(resetSyncState)

internal fun WorldRenderer.destroyCategoryBeaconResources() = avatarEffectsDelegate.destroyCategoryBeaconResources()

internal fun WorldRenderer.destroyObjectUpdateBlipResources() = avatarEffectsDelegate.destroyObjectUpdateBlipResources()

internal fun WorldRenderer.syncLights(
    dt: Float,
    shouldSyncNow: Boolean,
    regionHandle: Long = session.region.value?.handle ?: 0L,
    nowNanos: Long = session.scene.currentTimeNanos(),
    effectsBudget: ResolvedEffectsBudget = resolveEffectsBudget(),
    maxWorldLocalLights: Int = effectsBudget.maxFilamentLocalLights,
) = avatarEffectsDelegate.syncLights(
    dt = dt,
    shouldSyncNow = shouldSyncNow,
    regionHandle = regionHandle,
    nowNanos = nowNanos,
    effectsBudget = effectsBudget,
    maxWorldLocalLights = maxWorldLocalLights,
)

internal fun WorldRenderer.clearLightSyncScratch() = avatarEffectsDelegate.clearLightSyncScratch()

internal fun WorldRenderer.destroyLightEntity(localId: Long) = avatarEffectsDelegate.destroyLightEntity(localId)

internal fun WorldRenderer.signature(
    o: SimObject,
    meshLod: String? = null,
    ownerKey: Long = 0L,
    attachmentPoint: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
): Int = sceneSyncDelegate.signature(o, meshLod, ownerKey, attachmentPoint, animeshRootLocalId)

internal fun WorldRenderer.clearReadyFlexGeometry() = sceneSyncDelegate.clearReadyFlexGeometry()

internal fun WorldRenderer.uploadCachedMeshFaces(
    assetId: UUID,
    lod: String,
    mask: Int,
    scale: Vec3,
    textures: TextureEntry?,
    rawFaces: List<MeshFace>,
    distanceSq: Float = 0f,
    localId: Long = 0L,
): List<GpuFace>? = sceneSyncDelegate.uploadCachedMeshFaces(assetId, lod, mask, scale, textures, rawFaces, distanceSq, localId)

internal fun WorldRenderer.facesForInternal(
    o: SimObject,
    distance: Float,
    lodOverride: String?,
    enqueueOnMiss: Boolean,
): List<GpuFace>? = sceneSyncDelegate.facesForInternal(o, distance, lodOverride, enqueueOnMiss)

internal fun WorldRenderer.meshRadius(o: SimObject): Float = SharedWorldPickingSupport.meshRadius(o)

internal fun WorldRenderer.faceApp(o: SimObject, f: GpuFace): FaceAppearance? = sceneSyncDelegate.faceApp(o, f)

internal fun WorldRenderer.avatarFallbackAppearance(faceIndex: Int): FaceAppearance = sceneSyncDelegate.avatarFallbackAppearance(faceIndex)

internal fun WorldRenderer.isLitBlendAllowed(): Boolean = sceneSyncDelegate.isLitBlendAllowed()

internal fun WorldRenderer.isLitRefractionAllowed(): Boolean = sceneSyncDelegate.isLitRefractionAllowed()

internal fun WorldRenderer.isAvatarSkinSubsurfaceAllowed(masked: Boolean = false): Boolean = sceneSyncDelegate.isAvatarSkinSubsurfaceAllowed(masked)

internal fun WorldRenderer.isTwoPassBlendAllowed(litBlendAllowed: Boolean = isLitBlendAllowed()): Boolean = sceneSyncDelegate.isTwoPassBlendAllowed(litBlendAllowed)

internal fun WorldRenderer.isBlendShaderPath(path: String): Boolean = WorldRenderOptimization.isBlendShaderPath(path)

internal fun WorldRenderer.materialInstanceForFace(d: Drawn, faceIndex: Int): MaterialInstance? = sceneSyncDelegate.materialInstanceForFace(d, faceIndex)

internal fun WorldRenderer.applyFaceMaterialInPlace(d: Drawn, faceIndex: Int, mi: MaterialInstance) = sceneSyncDelegate.applyFaceMaterialInPlace(d, faceIndex, mi)

internal fun WorldRenderer.syncDrawnSplitRenderables(d: Drawn, o: SimObject, hud: Boolean) = sceneSyncDelegate.syncDrawnSplitRenderables(d, o, hud)

internal fun WorldRenderer.hiddenFaceMaterial(pbr: ResolvedPbr? = null): MaterialInstance = sceneSyncDelegate.hiddenFaceMaterial(pbr)

internal fun WorldRenderer.instanceForWithLabel(
    o: SimObject,
    f: GpuFace,
    tex: GpuTexture?,
    pbr: ResolvedPbr? = null,
    normalTex: GpuTexture? = null,
    mrTex: GpuTexture? = null,
    emissiveTex: GpuTexture? = null,
    hud: Boolean = false,
    isBom: Boolean = false,
    legacyMaterial: LegacyMaterial? = null,
    occlusionTex: GpuTexture? = null,
    mrKhrOverride: TextureTransform? = null,
    occlusionKhrOverride: TextureTransform? = null,
    specularTex: GpuTexture? = null,
    specularTextureOverride: Texture? = null,
    specularRequiresSrgbOverride: Boolean? = null,
    specularKhrOverride: TextureTransform? = null,
    specularChannelMask: Float? = null,
    extendedPbrTextures: ResolvedExtendedPbrTextures? = null,
    transmissionThicknessTextureOverride: Texture? = null,
    transmissionKhrOverride: TextureTransform? = null,
    thicknessKhrOverride: TextureTransform? = null,
    transmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
    fallbackLuminanceBumpTex: GpuTexture? = null,
    priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
    distanceSq: Float = 0f,
    allowSecondaryMaps: Boolean = true,
    resolvedBase: ResolvedAvatarTexture? = null,
    canonicalUntinted: Boolean = false,
    allowExtendedPbrPasses: Boolean = resolveExtendedPbrPassesAllowed(o, hud),
): Pair<MaterialInstance, String> = sceneSyncDelegate.instanceForWithLabel(
    o,
    f,
    tex,
    pbr,
    normalTex,
    mrTex,
    emissiveTex,
    hud,
    isBom,
    legacyMaterial,
    occlusionTex,
    mrKhrOverride,
    occlusionKhrOverride,
    specularTex,
    specularTextureOverride,
    specularRequiresSrgbOverride,
    specularKhrOverride,
    specularChannelMask,
    extendedPbrTextures,
    transmissionThicknessTextureOverride,
    transmissionKhrOverride,
    thicknessKhrOverride,
    transmissionThicknessChannelMask,
    fallbackLuminanceBumpTex,
    priorityTier,
    distanceSq,
    allowSecondaryMaps,
    resolvedBase,
    canonicalUntinted,
    allowExtendedPbrPasses,
)

internal fun WorldRenderer.resolveLegacyMaterial(
    o: SimObject,
    faceIndex: Int,
    app: FaceAppearance?,
    sceneStore: SceneStore = session.scene,
): LegacyMaterial? = sceneSyncDelegate.resolveLegacyMaterial(o, faceIndex, app, sceneStore)

internal fun WorldRenderer.isMaterialResolved(id: UUID): Boolean = materialFetcher.peek(id) != null || materialFetcher.failure(id) != null

internal fun WorldRenderer.isLegacyMaterialPending(id: UUID): Boolean = legacyMaterialFetcher?.isPending(id) == true

internal fun WorldRenderer.resolvePbr(
    o: SimObject,
    f: GpuFace,
    sceneStore: SceneStore = session.scene,
): ResolvedPbr? = resolvePbr(o, f.faceIndex, sceneStore)

internal fun WorldRenderer.resolvePbr(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = session.scene,
): ResolvedPbr? = sceneSyncDelegate.resolvePbr(o, faceIndex, sceneStore)

internal fun WorldRenderer.resolvePbrNoFetch(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = session.scene,
): ResolvedPbr? = sceneSyncDelegate.resolvePbrNoFetch(o, faceIndex, sceneStore)

internal fun WorldRenderer.resolveBaseColorNoFetch(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = session.scene,
): UUID? = sceneSyncDelegate.resolveBaseColorNoFetch(o, faceIndex, sceneStore)

internal fun WorldRenderer.isPbrFaceVisibleNoFetch(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = session.scene,
): Boolean = sceneSyncDelegate.isPbrFaceVisibleNoFetch(o, faceIndex, sceneStore)

internal fun WorldRenderer.resolveStaticGeometryKey(o: SimObject, meshLod: String?): SharedGeometryKey? = resolveStaticGeometryKey(o, meshLod, session.heightmap)

internal fun WorldRenderer.buildDrawn(
    o: SimObject,
    sig: Int,
    faces: List<GpuFace>,
    target: Scene = scene,
    hud: Boolean = false,
    ownsFaces: Boolean = false,
    ownedFaces: BooleanArray? = null,
    isRiggedAttachment: Boolean = false,
    isAnimesh: Boolean = false,
    animeshRootLocalId: Long? = null,
    ownerAvatarLocalId: Long? = null,
    riggedSkin: LlMesh.MeshSkin? = null,
    jointBounds: MeshSkinner.JointBounds? = null,
    initialPosedBounds: FloatArray? = null,
    cpuSkinningFaces: List<MeshFace>? = null,
    baseFlexMesh: List<MeshFace>? = null,
    isGpuSkinned: Boolean = false,
    boneCount: Int = 0,
    activeJointIndices: IntArray? = null,
    castShadows: Boolean = !hud,
    isSelfAvatar: Boolean = false,
    isBodyAttachment: Boolean = false,
    isSelfAttachment: Boolean = false,
    attachmentPointName: String? = null,
    meshAssetId: String? = null,
    meshLod: String? = null,
    geometryKind: String = "Prim",
    pendingSceneAdditions: EntityBatchBuffer? = null,
    morphTargetBuffer: MorphTargetBuffer? = null,
    isJellyDolled: Boolean = false,
    mouselookSelfHidden: Boolean = false,
    classicHeadMouselookHidden: Boolean = false,
    sceneStore: SceneStore = session.scene,
): Drawn? = sceneSyncDelegate.buildDrawn(
    o,
    sig,
    faces,
    target,
    hud,
    ownsFaces,
    ownedFaces,
    isRiggedAttachment,
    isAnimesh,
    animeshRootLocalId,
    ownerAvatarLocalId,
    riggedSkin,
    jointBounds,
    initialPosedBounds,
    cpuSkinningFaces,
    baseFlexMesh,
    isGpuSkinned,
    boneCount,
    activeJointIndices,
    castShadows,
    isSelfAvatar,
    isBodyAttachment,
    isSelfAttachment,
    attachmentPointName,
    meshAssetId,
    meshLod,
    geometryKind,
    pendingSceneAdditions,
    morphTargetBuffer,
    isJellyDolled,
    mouselookSelfHidden,
    classicHeadMouselookHidden,
    sceneStore,
)

internal fun WorldRenderer.syncDrawnMouselookLayers(
    d: Drawn,
    o: SimObject,
    mouselookSelfHidden: Boolean,
    classicHeadMouselookHidden: Boolean,
) = sceneSyncDelegate.syncDrawnMouselookLayers(d, o, mouselookSelfHidden, classicHeadMouselookHidden)

internal fun WorldRenderer.totalTrackedGeometryBytes(): Long = computeGpuMemoryBreakdown().geometryBytes

internal fun WorldRenderer.refreshTextures(
    d: Drawn,
    o: SimObject,
    hud: Boolean = false,
    distMeters: Float = 0f,
    sceneStore: SceneStore = session.scene,
    regionHandle: Long = 0L,
) = materialTextureDelegate.refreshTextures(d, o, hud, distMeters, sceneStore, regionHandle)

internal fun WorldRenderer.fetchResolvedBaseFaceTexture(
    effectiveId: UUID,
    isBaseMedia: Boolean,
    colorSpace: TextureColorSpace,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
    usage: TextureUsage = defaultTextureUsage(colorSpace),
): GpuTexture? = materialTextureDelegate.fetchResolvedBaseFaceTexture(
    effectiveId,
    isBaseMedia,
    colorSpace,
    prioritize,
    prioTier,
    distMeters,
    targetDim,
    usage,
)

internal fun WorldRenderer.fetchLinearSecondaryTexture(
    id: UUID?,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
    usage: TextureUsage = defaultTextureUsage(TextureColorSpace.LINEAR),
): GpuTexture? = materialTextureDelegate.fetchLinearSecondaryTexture(id, prioritize, prioTier, distMeters, targetDim, usage)

internal fun WorldRenderer.fetchEmissiveSecondaryTexture(
    emissiveId: UUID?,
    mediaId: UUID?,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
): GpuTexture? = materialTextureDelegate.fetchEmissiveSecondaryTexture(emissiveId, mediaId, prioritize, prioTier, distMeters, targetDim)

internal fun WorldRenderer.fetchSpecularSecondaryTexture(
    id: UUID?,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
): GpuTexture? = materialTextureDelegate.fetchSpecularSecondaryTexture(id, prioritize, prioTier, distMeters, targetDim)

internal fun WorldRenderer.syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId: Long, d: Drawn) = materialTextureDelegate.syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId, d)

internal fun WorldRenderer.destroyAvatarSilhouetteOverlay(avatarLocalId: Long) = materialTextureDelegate.destroyAvatarSilhouetteOverlay(avatarLocalId)

internal fun WorldRenderer.destroyLoadingAvatarSilhouetteMaterial(avatarLocalId: Long) = materialTextureDelegate.destroyLoadingAvatarSilhouetteMaterial(avatarLocalId)

internal fun WorldRenderer.touchDrawnTextures(d: Drawn) = materialTextureDelegate.touchDrawnTextures(d)

internal fun WorldRenderer.destroyDrawn(d: Drawn) = materialTextureDelegate.destroyDrawn(d)

internal fun WorldRenderer.finishDestroyDrawn(d: Drawn) = materialTextureDelegate.finishDestroyDrawn(d)

internal fun WorldRenderer.bindWaterRefractionMap(texture: Texture?, depthTexture: Texture? = null) = environmentDelegate.bindWaterRefractionMap(texture, depthTexture)

internal fun WorldRenderer.resolveEffectiveParticleDepthTexture(candidate: Texture?): Texture? = environmentDelegate.resolveEffectiveParticleDepthTexture(candidate)

internal fun WorldRenderer.applyParticleDepthBinding(
    slot: FilamentParticleBatchSlot,
    depthTexture: Texture?,
    force: Boolean = false,
) = environmentDelegate.applyParticleDepthBinding(slot, depthTexture, force)

internal fun WorldRenderer.bindParticleSceneDepthMap(depthTexture: Texture?) = environmentDelegate.bindParticleSceneDepthMap(depthTexture)

internal fun WorldRenderer.bindGodRaysSceneDepthMap(depthTexture: Texture?) = environmentDelegate.bindGodRaysSceneDepthMap(depthTexture)

internal fun WorldRenderer.unbindPlanarMirrorForNonMonoPass() = environmentDelegate.unbindPlanarMirrorForNonMonoPass()

internal fun WorldRenderer.unbindWaterPlanarReflectionForNonMonoPass() = environmentDelegate.unbindWaterPlanarReflectionForNonMonoPass()

internal fun WorldRenderer.applyReadyReflections() {
    applyReadyReflections(renderer = null)
}

internal fun WorldRenderer.applyReadyReflections(renderer: Renderer?) = environmentDelegate.applyReadyReflections(renderer)

internal fun WorldRenderer.syncEnvironment(
    now: Long,
    activeWidth: Int = viewportWidth,
    activeHeight: Int = viewportHeight,
) = environmentDelegate.syncEnvironment(now, activeWidth, activeHeight)

internal fun WorldRenderer.syncSunShadows(
    activeWidth: Int = viewportWidth,
    activeHeight: Int = viewportHeight,
) = environmentDelegate.syncSunShadows(activeWidth, activeHeight)

internal fun WorldRenderer.isArCoreAllowedOnRenderThread(): Boolean = environmentDelegate.isArCoreAllowedOnRenderThread()

internal fun WorldRenderer.desiredWindowSwapChainFlags(): Long = environmentDelegate.desiredWindowSwapChainFlags()

internal fun WorldRenderer.syncStudioBackdrop(mode: StudioBackdropMode) = environmentDelegate.syncStudioBackdrop(mode)

internal fun WorldRenderer.syncArCorePassthroughFrame(
    dt: Float,
    avatarFootPos: Vec3,
) = environmentDelegate.syncArCorePassthroughFrame(dt, avatarFootPos)

internal fun WorldRenderer.teardownArCorePassthroughResources() = environmentDelegate.teardownArCorePassthroughResources()

internal fun WorldRenderer.syncStudioLight(
    state: StudioLightState,
    pose: CameraPose,
    maxFilamentLocalLights: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Int = environmentDelegate.syncStudioLight(
    state = state,
    pose = pose,
    maxFilamentLocalLights = maxFilamentLocalLights,
    powerPolicy = powerPolicy,
)

internal fun WorldRenderer.syncAdaptiveExposure(
    dt: Float,
    pose: CameraPose,
) = environmentDelegate.syncAdaptiveExposure(dt, pose)

internal fun WorldRenderer.syncCameraExposure() = environmentDelegate.syncCameraExposure()

internal fun WorldRenderer.syncGlow() = environmentDelegate.syncGlow()

internal fun WorldRenderer.syncQualityPostOptions() = environmentDelegate.syncQualityPostOptions()

internal fun WorldRenderer.syncAuroraFog(aurora: AuroraAtmosphereFrame) = environmentDelegate.syncAuroraFog(aurora)

internal fun WorldRenderer.stepParticles(dt: Float) = particleDelegate.stepParticles(dt)

internal fun WorldRenderer.destroyParticleBatches(touchTextures: Boolean = true) = particleDelegate.destroyParticleBatches(touchTextures)

internal fun WorldRenderer.rebindParticleBatchTexture(
    oldTexture: Texture,
    replacement: Texture?,
    replacementRequiresShaderSrgbDecode: Boolean = false,
) = particleDelegate.rebindParticleBatchTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)

internal fun WorldRenderer.invalidateEvictedTexture(textureId: UUID) = particleDelegate.invalidateEvictedTexture(textureId)

internal fun WorldRenderer.detachLocalProbeFromIbl() = diagnosticsDelegate.detachLocalProbeFromIbl()

internal fun WorldRenderer.drainPendingTrim(
    fromStoppedHandler: Boolean = false,
    nowNanos: Long = System.nanoTime(),
) = diagnosticsDelegate.drainPendingTrim(fromStoppedHandler, nowNanos)

internal fun WorldRenderer.drainPendingDeviceTier() = diagnosticsDelegate.drainPendingDeviceTier()

internal fun WorldRenderer.drainPendingGpuCacheFlush() = diagnosticsDelegate.drainPendingGpuCacheFlush()

internal fun WorldRenderer.evictInactiveCachesOnRegionChange() = diagnosticsDelegate.evictInactiveCachesOnRegionChange()

internal fun WorldRenderer.collectActiveTextureIds(): Set<UUID> = diagnosticsDelegate.collectActiveTextureIds()

internal fun WorldRenderer.collectActiveTextureIdsInto(active: MutableSet<UUID>) = diagnosticsDelegate.collectActiveTextureIdsInto(active)

internal fun WorldRenderer.reclaimRetiredGeometry() = diagnosticsDelegate.reclaimRetiredGeometry()

internal fun WorldRenderer.reclaimUnusedRetiredMaterials() = diagnosticsDelegate.reclaimUnusedRetiredMaterials()

internal fun WorldRenderer.peekDiagnosticTextureInfo(id: UUID): DiagnosticTextureInfo? = gpuTextures.peekAnyResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }

internal fun WorldRenderer.baseColorSpaceForFace(
    hud: Boolean,
    fullbright: Boolean,
    glow: Float,
    allowLitBlend: Boolean,
    faceAlpha: Float,
    isBom: Boolean,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
): TextureColorSpace = diagnosticsDelegate.baseColorSpaceForFace(
    hud,
    fullbright,
    glow,
    allowLitBlend,
    faceAlpha,
    isBom,
    textureHasAlpha,
    textureFullyTransparent,
    pbr,
    legacyMat,
)

internal fun WorldRenderer.buildDiagnosticRayTargetsOnMainThread(pose: CameraPose, fov: Float): List<SharedPendingRayTarget> = diagnosticsDelegate.buildDiagnosticRayTargetsOnMainThread(pose, fov)
