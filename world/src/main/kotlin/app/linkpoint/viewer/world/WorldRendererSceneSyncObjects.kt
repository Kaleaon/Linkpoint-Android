package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.A11Y_SYNC_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_ATTACHMENT_MIN_RADIUS
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_GPU_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.OCCLUSION_BUFFER_RETENTION_FRAMES
import app.linkpoint.viewer.world.WorldRenderer.Companion.RETIRED_RECLAIM_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.RETIRED_RECLAIM_THRESHOLD
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

internal fun WorldRendererSceneSyncDelegate.syncObjectsImpl(
    now: Long,
    dt: Float = 0f,
    preUploadedTextures: Set<UUID> = emptySet(),
    activeWidth: Int = host.viewportWidth,
    activeHeight: Int = host.viewportHeight,
    activeAspect: Double = host.aspect,
) {
    with(host) {
        try {
            batchScope.withLocalTransformTransaction {
                syncObjectsBody(
                    now = now,
                    dt = dt,
                    preUploadedTextures = preUploadedTextures,
                    activeWidth = activeWidth,
                    activeHeight = activeHeight,
                    activeAspect = activeAspect,
                )
            }
        } finally {
            sceneAddBatch.flush { entities -> scene.addEntities(entities) }
        }
    }
}

private class SyncObjectsFrameState(
    val budget: AdaptiveFrameGovernor.BudgetSnapshot,
    val uploadedAtSyncEntry: Set<UUID>,
    val geometryDrainResult: BackgroundGeometryWorker.DrainResult,
    var remainingGeometryUploadBudgetNs: Long,
    var flexUploadsThisSync: Int,
    val filter: RenderDebugFilter,
    val isMouselook: Boolean,
    val camVec: Vec3,
    val readyVersionBeforeSync: Long,
    val materialVersionBeforeSync: Long,
    val drawDist: Float,
    val tierPolicyForSync: RenderTierPolicy,
    val avatarQuality: AvatarQualityResolution,
    val keep: HashSet<Long>,
    var pending: Int,
    var failed: Int,
    var skippedSculpts: Int,
    val selfLocalId: Long?,
    val derenderedIds: Set<UUID>,
    val cullingOutcome: BaseWorldRenderEngine.SceneCullingOutcome,
    val candidates: List<SceneDrawCandidate>,
    val occludedLocalIds: Set<Long>,
    val occludedCount: Int,
    val budgetedCandidates: List<SceneDrawCandidate>,
    val avatars: Int,
    val attachments: Int,
    val culled: Int,
    var created: Int,
    var staticCandidatesPrepared: Int,
    var drawnCount: Int,
    val effectiveLodFactor: Float,
    val lodFovDegrees: Float,
    val maxFovZoomMultiplier: Float,
    val eyeForAlpha: Vec3,
    val pendingStaticInstances: ArrayList<Pair<StaticInstanceBatchKey, PendingStaticInstance>>,
    val pbrMaterialVerForSync: Long,
    val legacyMaterialVerForSync: Long,
    val allowLitBlendForSync: Boolean,
    val allowTwoPassBlendForSync: Boolean,
    val highlightTransparentForSync: Boolean,
    val wireframeForSync: Boolean,
    val totalObjectLimit: Int,
    val transparentShadowsEnabled: Boolean,
)

private fun WorldRendererSceneSyncDelegate.syncObjectsBody(
    now: Long,
    dt: Float = 0f,
    preUploadedTextures: Set<UUID> = emptySet(),
    activeWidth: Int = host.viewportWidth,
    activeHeight: Int = host.viewportHeight,
    activeAspect: Double = host.aspect,
) {
    val state = prepareSyncObjectsFrame(
        now = now,
        dt = dt,
        activeWidth = activeWidth,
        activeHeight = activeHeight,
    )
    syncBudgetedCandidates(state, now)
    val newlyUploaded = flushStaticSingletonsAndEvict(state, now)
    applyVisibilityMaintenanceAndStats(
        state = state,
        now = now,
        preUploadedTextures = preUploadedTextures,
        newlyUploaded = newlyUploaded,
        activeAspect = activeAspect,
    )
}

private fun WorldRendererSceneSyncDelegate.prepareSyncObjectsFrame(
    now: Long,
    dt: Float,
    activeWidth: Int = host.viewportWidth,
    activeHeight: Int = host.viewportHeight,
): SyncObjectsFrameState = with(host) {
    val budget = currentBudget
    // Pump any completed/pending async texture streams into RAM & GPU before creating or binding visible objects.
    sharedPool.pumpAsyncStreams(textureFetcherRef)
    val uploadedAtSyncEntry = gpuTextures.drainPriorityQueueAndCollectUploaded(budget.maxUploadsPerFrame)
    if (uploadedAtSyncEntry.isNotEmpty()) {
        val _ = preparedStaticCandidateCache.markDirtyForTextures(uploadedAtSyncEntry)
    }
    val geometryDrainResult = drainReadyGeometry(budget)
    var remainingGeometryUploadBudgetNs = (budget.uploadTimeBudgetNs - geometryDrainResult.elapsedNanos).coerceAtLeast(0L)
    var flexUploadsThisSync = 0

    val me = session.selfId
    ownLocalId = resolveLiveSelfAvatar(session.scene, me)?.localId
    val baseFilter = renderDebugFilter
    val autoIsolateForPassthrough = cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported
    val filter = if ((cinematicLook.isolateSelfOnly || autoIsolateForPassthrough) && ownLocalId != null && baseFilter.isolatedLocalId == null) {
        baseFilter.copy(isolatedLocalId = ownLocalId, showSky = false, showWater = false, showTerrain = false)
    } else {
        baseFilter
    }
    val isMouselook = cameraRig.mode == CameraMode.MOUSELOOK
    if (mouselookSelfVisibilitySnapshot.selfLocalId != ownLocalId ||
        mouselookSelfVisibilitySnapshot.isMouselook != isMouselook ||
        mouselookSelfVisibilitySnapshot.visibility != filter.mouselookSelfVisibility
    ) {
        mouselookSelfVisibilitySnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = session.scene,
            isMouselook = isMouselook,
            visibility = filter.mouselookSelfVisibility,
            selfLocalId = ownLocalId,
            selfAvatarId = me,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            previous = mouselookSelfVisibilitySnapshot,
        )
    }
    lastSyncedMouselook = isMouselook
    updateWornHuds()
    syncWaterPrims(now / 1_000_000L, activeHeight = activeHeight)

    val activeCubemapPose = activeFrameCubemapToken.pose
    val cullingPose = activeCubemapPose ?: if (stereoPreviewEnabled && activeWidth >= 2) {
        lastStereoEyes?.first ?: lastCameraPose
    } else {
        lastCameraPose
    }
    val camForward = BackgroundFramePrepWorker.cameraForwardFromPose(cullingPose)
    val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
        cubemapOverride = activeCubemapPose,
        monoPose = lastCameraPose,
        monoCamPos = Vec3(camPos[0], camPos[1], camPos[2]),
        stereoEyes = lastStereoEyes,
        stereoPreviewEnabled = stereoPreviewEnabled,
        viewportWidth = activeWidth,
        viewportHeight = activeHeight,
        fovDegrees = fovDegrees,
    )
    val camVec = cullingParams.camPos
    val readyVersionBeforeSync = readyAttachmentsVersion
    val materialVersionBeforeSync = materialFetcher.completionVersion
    val drawDist = effectiveDrawDistanceMeters()
    val tierPolicyForSync = RenderTierPolicy.forTier(deviceTier)
    val crowdBudget = SharedCrowdBudgetPolicy.resolve(
        tierPolicy = tierPolicyForSync,
        budget = budget,
        userMaxNonImpostorAvatars = maxNonImpostorAvatars,
    )
    val avatarQuality = resolveAvatarQualityPolicy(budget)
    // Ensure poses, `.anim` tracks, VisualParams morphs, ARC JellyDolls, and progressive BoM are ready.
    if (!freezeFrameEnabled) {
        val skinDrawDist = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
            effectiveWorldDrawDistanceMeters = drawDist,
            effectiveAvatarDrawDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
        )
        val skinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
            deviceTier = deviceTier,
            budgetTier = budget.tier,
            batterySaverEnabled = effectiveBatterySaver,
            drawDistanceMeters = skinDrawDist,
            baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
            baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
            degradationPriority = budget.degradationPriority,
        )
        val effectiveMaxArc = effectiveMaxAvatarComplexity()
        lastEffectiveMaxAvatarComplexity = effectiveMaxArc
        avatarRenderer.updatePoses(
            scene = session.scene,
            dt = dt,
            nowNanos = now,
            ownAvatarId = me,
            cameraPos = camVec,
            readyAttachmentIds = drawn.keys,
            readyAttachmentsVersion = readyAttachmentsVersion,
            materialVersion = materialVersionBeforeSync,
            baseColorResolver = ::resolveBaseColorNoFetch,
            pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
            triangleLookup = attachmentTriangleLookup,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            frustumCuller = frustumCuller,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = budget.tier,
            degradationPriority = budget.degradationPriority,
            maxSkinDistanceMeters = skinDistances.activeDistanceMeters(effectiveGpuSkinningEnabled),
            nameLookup = attachmentNameLookup,
            effectiveMaxAvatarComplexity = effectiveMaxArc,
            faceCountLookup = attachmentFaceCountLookup,
            isRiggedLookup = attachmentIsRiggedLookup,
            maxNonImpostorAvatars = crowdBudget.maxNonImpostorAvatars,
            maxActiveWorldAnimesh = crowdBudget.maxActiveWorldAnimesh,
            exemptMaxAvatarComplexity = crowdBudget.exemptMaxAvatarComplexity,
            maxMorphedRemoteAvatars = crowdBudget.maxMorphedRemoteAvatars,
            avatarMorphMaxDistanceMeters = crowdBudget.avatarMorphMaxDistanceMeters,
            gpuMorphTargetsSupported = effectiveGpuSkinningEnabled,
            animeshCullRadiusLookup = refreshAnimeshCullRadii(),
            deviceTier = deviceTier,
            secondaryVisibility = secondaryPassVisibility,
            maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
            isolatedLocalId = filter.isolatedLocalId,
            avatarVisibilityFilter = AvatarVisibilityFilter(
                renderFriendsOnly = filter.renderFriendsOnly,
                friendAvatarIds = friendAvatarIds,
                maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
                isolatedLocalId = filter.isolatedLocalId,
                selfLocalId = ownLocalId,
                ownAvatarId = me,
            ),
            worldDrawDistanceMeters = drawDist,
        )
    }
    val keep = HashSet<Long>()
    var pending = 0
    var failed = 0
    var skippedSculpts = 0
    val culler = frustumCuller
    val maxObjects = effectiveMaxDrawnObjects()
    val selfLocalId = ownLocalId
    val sceneVersion = session.scene.structuralVersion
    val blacklist = assetBlacklist
    val blVer = blacklistVersion.get()
    val derenderedIds = blacklist.objectAndAvatarIds
    val minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
        deviceTier = deviceTier,
        thermalTier = appliedThermalTier,
        batterySaverEnabled = effectiveBatterySaver,
    )
    val exemptIds = selectedLocalIds
    val meshDecodeVer = meshes.decodeCompletionVersion
    val jellyStateVer = avatarRenderer.jellyDollStateVersion
    val avatarOverridesVer = avatarRenderer.avatarOverridesVersion
    val retainMouselookSelfForReflections = secondaryPassVisibility.hasAnyReflectionOrProbeVolume
    val occlusionEnabled = occlusionViewProjValid && SoftwareOcclusionPolicy.isEnabled(
        deviceTier = deviceTier,
        filter = filter,
        thermalTier = appliedThermalTier,
        batterySaverEnabled = effectiveBatterySaver,
        budgetTier = budget.tier,
    )
    val cullingOutcome = collectAndBudgetSceneCandidates(
        cullingParams = cullingParams,
        sceneVersion = sceneVersion,
        drawDistanceMeters = drawDist,
        culler = culler,
        filter = filter,
        selfLocalId = selfLocalId,
        isMouselook = isMouselook,
        derenderedIds = derenderedIds,
        blacklistVersion = blVer,
        selfAvatarId = me,
        camForward = camForward,
        minScreenSizePx = minScreenSizePx,
        exemptLocalIds = exemptIds,
        meshDecodeVersion = meshDecodeVer,
        jellyDollStateVersion = jellyStateVer,
        crowdBudget = crowdBudget,
        maxDrawnObjects = maxObjects,
        maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
        maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
        alwaysShowFriends = avatarRenderer.alwaysShowFriends,
        avatarOverrides = avatarRenderer.avatarOverrides,
        avatarOverridesVersion = avatarOverridesVer,
        occlusionEnabled = occlusionEnabled,
        occlusionConfig = buildOcclusionConfig(
            filter = filter,
            thermalTier = appliedThermalTier,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = budget.tier,
        ),
        // Water prims stay in `drawn` with hidden faces so touch/edit picking continues working.
        retainMouselookSelfForReflections = retainMouselookSelfForReflections,
    )
    val culling = cullingOutcome.culling
    val candidates = culling.candidates
    val occludedLocalIds = culling.occludedLocalIds
    val occludedCount = culling.occludedCount
    val budgetedCandidates = cullingOutcome.budgetedCandidates
    hasVisibleCandidateSnapshot = true
    val avatars = culling.avatarsCount
    val attachments = culling.attachmentsCount
    val culled = culling.culledCount
    animatedDrawnIds.clear()
    flexDrawnIds.clear()
    texAnimDrawnIds.clear()
    pendingRiggedAttachmentOwners.clear()
    var created = 0
    var staticCandidatesPrepared = 0
    var drawnCount = 0
    val effectiveLodFactor = effectiveWorldLodFactor(lodFactor, budget.lodScaleMultiplier, deviceTier)
    val lodFovDegrees = effectiveLodFovDegrees()
    val maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier
    val eyeForAlpha = cullingParams.camPos
    val pendingStaticInstances = ArrayList<Pair<StaticInstanceBatchKey, PendingStaticInstance>>()
    visibleStaticCandidateIds.clear()
    deferredPooledStaticIds.clear()
    val pbrMaterialVerForSync = materialFetcher.completionVersion
    val legacyMaterialVerForSync = resolveLegacyMaterialCompletionVersion(legacyMaterialFetcher)
    val allowLitBlendForSync = isLitBlendAllowed()
    val allowTwoPassBlendForSync = isTwoPassBlendAllowed(allowLitBlendForSync)
    val highlightTransparentForSync = renderDebugFilter.highlightTransparent
    val wireframeForSync = renderDebugFilter.showWireframe
    if (lastAppliedWireframeMode != wireframeForSync) {
        lastAppliedWireframeMode = wireframeForSync
        staticInstancePool.destroyAll()
        for (d in drawn.values) destroyDrawn(d)
        drawn.clear()
        destroyAllNeighborObjects()
        ownedDrawnGeometryTracker.clear()
        animatedDrawnIds.clear()
        flexDrawnIds.clear()
        texAnimDrawnIds.clear()
        clearMultiFaceBlendTracking()
        cpuSkinRequiredIds.clear()
        preparedStaticCandidateCache.clear()
        if (wireframeForSync) {
            invalidateGeometryCachesMissingWireframeIndices()
        } else {
            evictWireframeIndexBuffers()
        }
    }
    sceneAddBatch.clear()
    meshRequestTracker.beginSync()
    val totalObjectLimit = maxObjects + cullingOutcome.secondaryBudget
    val transparentShadowsEnabled = WorldRenderOptimization.isTransparentShadowCastingEnabled(
        deviceTier = deviceTier,
        budgetTier = budget.tier,
        batterySaverEnabled = effectiveBatterySaver,
    )
    SyncObjectsFrameState(
        budget = budget,
        uploadedAtSyncEntry = uploadedAtSyncEntry,
        geometryDrainResult = geometryDrainResult,
        remainingGeometryUploadBudgetNs = remainingGeometryUploadBudgetNs,
        flexUploadsThisSync = flexUploadsThisSync,
        filter = filter,
        isMouselook = isMouselook,
        camVec = camVec,
        readyVersionBeforeSync = readyVersionBeforeSync,
        materialVersionBeforeSync = materialVersionBeforeSync,
        drawDist = drawDist,
        tierPolicyForSync = tierPolicyForSync,
        avatarQuality = avatarQuality,
        keep = keep,
        pending = pending,
        failed = failed,
        skippedSculpts = skippedSculpts,
        selfLocalId = selfLocalId,
        derenderedIds = derenderedIds,
        cullingOutcome = cullingOutcome,
        candidates = candidates,
        occludedLocalIds = occludedLocalIds,
        occludedCount = occludedCount,
        budgetedCandidates = budgetedCandidates,
        avatars = avatars,
        attachments = attachments,
        culled = culled,
        created = created,
        staticCandidatesPrepared = staticCandidatesPrepared,
        drawnCount = drawnCount,
        effectiveLodFactor = effectiveLodFactor,
        lodFovDegrees = lodFovDegrees,
        maxFovZoomMultiplier = maxFovZoomMultiplier,
        eyeForAlpha = eyeForAlpha,
        pendingStaticInstances = pendingStaticInstances,
        pbrMaterialVerForSync = pbrMaterialVerForSync,
        legacyMaterialVerForSync = legacyMaterialVerForSync,
        allowLitBlendForSync = allowLitBlendForSync,
        allowTwoPassBlendForSync = allowTwoPassBlendForSync,
        highlightTransparentForSync = highlightTransparentForSync,
        wireframeForSync = wireframeForSync,
        totalObjectLimit = totalObjectLimit,
        transparentShadowsEnabled = transparentShadowsEnabled,
    )
}

private fun WorldRendererSceneSyncDelegate.syncBudgetedCandidates(
    state: SyncObjectsFrameState,
    now: Long,
) {
    with(host) {
        with(state) {
            for (c in budgetedCandidates) {
                if (drawnCount >= totalObjectLimit) break
                val o = c.obj
                val dist = sqrt(c.distSq)
                val effectiveRadius = if (c.ownerAvatar != null) maxOf(meshRadius(o), AVATAR_ATTACHMENT_MIN_RADIUS) else meshRadius(o)
                val objectLodFactor = if (c.ownerAvatar != null) avatarQuality.effectiveAvatarLodFactor else effectiveLodFactor
                val currentMeshLod = drawn[o.localId]?.meshLod ?: staticInstancePool.meshLodFor(o.localId)
                val meshLod = if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
                    MeshLod.selectLodName(
                        dist,
                        effectiveRadius,
                        objectLodFactor,
                        currentLod = currentMeshLod,
                        fovDegrees = lodFovDegrees,
                        maxFovZoomMultiplier = maxFovZoomMultiplier,
                    )
                } else {
                    null
                }
                if (meshLod != null && o.sculpt?.kind == SculptKind.MESH) {
                    meshRequestTracker.markVisible(o.localId, o.sculpt!!.assetId, meshLod, meshes)
                }
                val ownerKey = c.ownerAvatar?.localId ?: 0L
                val animeshRoot = session.scene.animeshRoot(o)
                val animeshRootKey = animeshRoot?.localId ?: 0L
                val castShadows = shadowsSupported &&
                    WorldRenderOptimization.shouldCastShadows(
                        o,
                        hud = false,
                        dist,
                        effectiveRadius,
                        drawDist,
                        pbrAlphaModeForFace = { faceIdx -> resolvePbrAlphaModeNoFetch(o, faceIdx) },
                        deviceTier = deviceTier,
                        budgetTier = budget.tier,
                        batterySaverEnabled = effectiveBatterySaver,
                        pbrShadowInfoForFace = { faceIdx -> resolvePbrShadowInfoNoFetch(o, faceIdx) },
                        transparentShadowsEnabled = transparentShadowsEnabled,
                    )
                val isSelfAv = o.isAvatar && o.localId == selfLocalId
                val isJellyDolledAv = o.isAvatar && !isSelfAv && avatarRenderer.isJellyDolled(o.localId)
                val classicHeadMouselookHidden = isSelfAv && isMouselook &&
                    filter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY
                val sig = signature(
                    o = o,
                    meshLod = meshLod,
                    ownerKey = ownerKey,
                    attachmentPoint = c.attachRoot?.attachmentPoint ?: 0,
                    animeshRootLocalId = animeshRootKey,
                    isJellyDolled = isJellyDolledAv,
                )
                val attPointName = c.attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
                val isBodyAtt = c.attachRoot != null
                val isSelfAtt = isBodyAtt && c.ownerAvatar?.localId == selfLocalId
                val geomKind = when {
                    isJellyDolledAv -> "AvatarJellyDoll"
                    o.isAvatar -> "AvatarBody"
                    o.isTree -> "Tree"
                    o.isGrass -> "Grass"
                    o.sculpt?.kind == SculptKind.MESH -> "LLMesh"
                    o.sculpt != null -> "Sculpt"
                    else -> "Prim"
                }
                val assetStr = o.sculpt?.assetId?.toString()
                if (StaticInstancingPolicy.isEligibleForStaticInstancing(
                        o = o,
                        hasOwnerAvatar = c.ownerAvatar != null,
                        hasAttachRoot = c.attachRoot != null,
                        isWaterHidden = o.localId in waterHiddenLocalIds,
                        isAnimesh = animeshRoot != null,
                        staticInstancingSupported = staticInstancingSupported,
                        isJellyDolledAvatar = isJellyDolledAv,
                        isSelfAvatar = isSelfAv,
                    )
                ) {
                    if (isJellyDolledAv) {
                        val _ = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
                            hasExistingDrawn = drawn[o.localId] != null,
                            destroySilhouetteResources = {
                                materialTextureDelegate.destroyAvatarSilhouetteResources(o.localId)
                            },
                        )
                    }
                    visibleStaticCandidateIds += o.localId
                    val cachedPrepared = tryReuseCachedStaticInstanceCandidate(
                        candidate = c,
                        distMeters = dist,
                        sig = sig,
                        meshLod = meshLod,
                        castShadows = castShadows,
                        tierPolicy = tierPolicyForSync,
                        allowLitBlend = allowLitBlendForSync,
                        allowTwoPassBlend = allowTwoPassBlendForSync,
                        pbrMaterialVersion = pbrMaterialVerForSync,
                        legacyMaterialVersion = legacyMaterialVerForSync,
                    )
                    when (
                        StaticInstancingPolicy.resolveStaticCandidatePrepDecision(
                            hasValidCachedCandidate = cachedPrepared != null,
                            created = staticCandidatesPrepared,
                            maxCreatePerSync = budget.maxCreatePerSync,
                        )
                    ) {
                        StaticCandidatePrepDecision.REUSE_CACHED -> {
                            val prepared = cachedPrepared!!
                            pendingStaticInstances += prepared.batchKey to prepared
                            drawnCount++
                            continue
                        }

                        StaticCandidatePrepDecision.DEFER_OVER_BUDGET -> {
                            forceSync = true
                            if (drawn[o.localId] != null) {
                                keep += o.localId
                                drawnCount++
                            } else if (staticInstancePool.hasMember(o.localId)) {
                                deferredPooledStaticIds += o.localId
                                drawnCount++
                            }
                            continue
                        }

                        StaticCandidatePrepDecision.PREPARE_UNCACHED -> Unit
                    }
                    var activeMeshLod = meshLod
                    var activeSig = sig
                    val faces = DrawnRetentionPolicy.resolveStaticInstancingFaces(
                        requestedFaces = if (isJellyDolledAv) ensureJellyDollSilhouetteFaces(wireframeForSync) else facesFor(o, dist, lodOverride = meshLod),
                        requestedMeshLod = meshLod,
                        currentMeshLod = currentMeshLod,
                        hasExistingDrawn = drawn[o.localId] != null,
                        onRequestedMissing = {
                            when {
                                o.sculpt?.kind == SculptKind.MESH -> if (meshes.failure(o.sculpt!!.assetId) != null) failed++ else pending++
                                o.sculpt != null -> if (sculpts.failure(o.sculpt!!.assetId) != null) skippedSculpts++ else pending++
                            }
                        },
                        facesForFallbackLod = { fallbackLod -> facesForInternal(o, dist, lodOverride = fallbackLod, enqueueOnMiss = false) },
                        onFallbackResolved = { fallbackLod ->
                            activeMeshLod = fallbackLod
                            activeSig = signature(o, fallbackLod, ownerKey)
                        },
                        onKeepExistingDrawn = {
                            keep += o.localId
                            drawnCount++
                        },
                    ) ?: continue
                    val prepared = resolveOrPrepareStaticInstanceCandidate(
                        candidate = c,
                        distMeters = dist,
                        sig = activeSig,
                        meshLod = activeMeshLod,
                        castShadows = castShadows,
                        faces = faces,
                        geomKind = geomKind,
                        assetStr = assetStr,
                        tierPolicy = tierPolicyForSync,
                        allowLitBlend = allowLitBlendForSync,
                        allowTwoPassBlend = allowTwoPassBlendForSync,
                        pbrMaterialVersion = pbrMaterialVerForSync,
                        legacyMaterialVersion = legacyMaterialVerForSync,
                    )
                    if (prepared != null) {
                        if (!prepared.reusedFromCache) {
                            staticCandidatesPrepared++
                        }
                        pendingStaticInstances += prepared.batchKey to prepared
                        drawnCount++
                        continue
                    }
                }
                val existing = drawn[o.localId]
                val d = resolveOrBuildCandidateDrawn(
                    state = state,
                    c = c,
                    o = o,
                    existing = existing,
                    dist = dist,
                    meshLod = meshLod,
                    animeshRoot = animeshRoot,
                    castShadows = castShadows,
                    isSelfAv = isSelfAv,
                    isJellyDolledAv = isJellyDolledAv,
                    classicHeadMouselookHidden = classicHeadMouselookHidden,
                    sig = sig,
                    attPointName = attPointName,
                    isBodyAtt = isBodyAtt,
                    isSelfAtt = isSelfAtt,
                    geomKind = geomKind,
                    assetStr = assetStr,
                )
                if (d == null) {
                    if (created >= budget.maxCreatePerSync) {
                        keep += o.localId
                    }
                    continue
                }
                if (d === existing) {
                    if (d.appliedCastShadows != castShadows || d.appliedTransparentShadows != transparentShadowsEnabled) {
                        setDrawnCastShadows(d, castShadows, transparentShadowsEnabled)
                        d.appliedCastShadows = castShadows
                        d.appliedTransparentShadows = transparentShadowsEnabled
                    }
                    syncDrawnMouselookLayers(
                        d = d,
                        o = o,
                        mouselookSelfHidden = c.mouselookSelfHidden,
                        classicHeadMouselookHidden = classicHeadMouselookHidden,
                    )
                }
                keep += o.localId
                drawnCount++
                if (d.ownerAvatarLocalId != null || (d.isAnimesh && d.riggedSkin != null)) {
                    animatedDrawnIds += o.localId
                }
                if (o.flexible != null && d.baseFlexMesh != null) {
                    flexDrawnIds += o.localId
                }
                if (o.textureAnim?.isEnabled == true) {
                    texAnimDrawnIds += o.localId
                }
                refreshTextures(d, o, distMeters = dist)
                when {
                    isJellyDolledAv -> {
                        val yawRot = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(c.rot)
                        val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
                        applyTransformAndMarkProjectorShadow(
                            d,
                            c.pos.x,
                            c.pos.y,
                            c.pos.z,
                            yawRot.x,
                            yawRot.y,
                            yawRot.z,
                            yawRot.w,
                            hScale,
                            hScale,
                            hScale,
                            isAvatar = true,
                            isAvatarOrAnimeshBounds = true,
                        )
                    }

                    o.isAvatar -> {
                        applyTransformAndMarkProjectorShadow(
                            d,
                            c.pos.x,
                            c.pos.y,
                            c.pos.z,
                            c.rot.x,
                            c.rot.y,
                            c.rot.z,
                            c.rot.w,
                            1f,
                            1f,
                            1f,
                            isAvatar = true,
                            isAvatarOrAnimeshBounds = true,
                        )
                        syncAvatarSilhouetteOverlayTransformAndBones(o.localId, d)
                    }

                    c.ownerAvatar != null && c.attachRoot != null -> {
                        val isRiggedAnimesh = d.isAnimesh && d.riggedSkin != null
                        val tr = avatarRenderer.attachmentWorldTransform(
                            c.ownerAvatar,
                            c.pos,
                            c.rot,
                            c.attachRoot,
                            o,
                            session.scene,
                            d.isRiggedAttachment,
                            isAnimesh = isRiggedAnimesh,
                        ) ?: continue
                        applyTransformAndMarkProjectorShadow(
                            d,
                            tr.first.x,
                            tr.first.y,
                            tr.first.z,
                            tr.second.x,
                            tr.second.y,
                            tr.second.z,
                            tr.second.w,
                            tr.third.x,
                            tr.third.y,
                            tr.third.z,
                            isAvatar = true,
                            isAvatarOrAnimeshBounds = isRiggedAnimesh,
                        )
                    }

                    d.isAnimesh && d.riggedSkin != null -> {
                        // Rigged Animesh bakes root scale.z into AvatarRig.computePose; keep entity transform unit-scaled
                        // and anchored at the linkset root transform for multi-prim Animesh linksets.
                        val rootWt = if (animeshRoot != null && animeshRoot.localId != o.localId) {
                            session.scene.interpolatedWorldTransform(animeshRoot, now) ?: (c.pos to c.rot)
                        } else {
                            c.pos to c.rot
                        }
                        applyTransformAndMarkProjectorShadow(
                            d,
                            rootWt.first.x,
                            rootWt.first.y,
                            rootWt.first.z,
                            rootWt.second.x,
                            rootWt.second.y,
                            rootWt.second.z,
                            rootWt.second.w,
                            1f,
                            1f,
                            1f,
                            isAvatar = true,
                            isAvatarOrAnimeshBounds = true,
                        )
                    }

                    else -> {
                        applyTransformAndMarkProjectorShadow(
                            d,
                            c.pos.x,
                            c.pos.y,
                            c.pos.z,
                            c.rot.x,
                            c.rot.y,
                            c.rot.z,
                            c.rot.w,
                            abs(o.scale.x),
                            abs(o.scale.y),
                            abs(o.scale.z),
                            isAvatar = false,
                        )
                    }
                }
            }
            meshRequestTracker.cancelUnseen(meshes)
            sceneAddBatch.flush { entities -> scene.addEntities(entities) }
        }
    }
}

private fun WorldRendererSceneSyncDelegate.resolveOrBuildCandidateDrawn(
    state: SyncObjectsFrameState,
    c: SceneDrawCandidate,
    o: SimObject,
    existing: Drawn?,
    dist: Float,
    meshLod: String?,
    animeshRoot: SimObject?,
    castShadows: Boolean,
    isSelfAv: Boolean,
    isJellyDolledAv: Boolean,
    classicHeadMouselookHidden: Boolean,
    sig: Int,
    attPointName: String?,
    isBodyAtt: Boolean,
    isSelfAtt: Boolean,
    geomKind: String,
    assetStr: String?,
): Drawn? = with(host) {
    with(state) {
        var d = existing
        if (existing != null && existing.signature == sig) {
            // Keep active drawn object when signature is unchanged.
        } else if (created >= budget.maxCreatePerSync) {
            forceSync = true
        } else {
            val flexReady = if (o.flexible != null && o.sculpt == null && o.pcode == PCode.PRIM) {
                val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
                val detail = MeshLod.primDetailForLodName(meshLod)
                val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
                val primKey = SharedGeometryKey.Prim(o.params, mask, detail, planarKey)
                val readyFlex = readyFlexGeometry[primKey]
                val sharedFlexEntry = if (readyFlex == null) sharedPool.getGeometry(primKey) else null
                val flexPacked = readyFlex?.packedFaces ?: sharedFlexEntry?.currentFilamentPacked()
                val baseFaces = readyFlex?.cpuFaces ?: sharedFlexEntry?.faces
                val canUploadFlex = flexPacked != null && !baseFaces.isNullOrEmpty() &&
                    (remainingGeometryUploadBudgetNs > 0L || (geometryDrainResult.uploadedCount == 0 && flexUploadsThisSync == 0))
                when {
                    flexPacked == null || baseFaces.isNullOrEmpty() -> {
                        val spec = if (sharedFlexEntry != null) {
                            GeometryBuildSpec.PackOnly(sharedFlexEntry.faces)
                        } else {
                            GeometryBuildSpec.Prim(
                                params = o.params,
                                mirrorMask = mask,
                                detail = detail,
                                scale = o.scale,
                                textures = o.textures,
                            )
                        }
                        val _ = geometryWorker.enqueue(
                            key = primKey,
                            spec = spec,
                            distanceSq = c.distSq,
                            localId = o.localId,
                            includeCpuFaces = true,
                        )
                        null
                    }

                    !canUploadFlex -> {
                        forceSync = true
                        null
                    }

                    else -> {
                        val uploadStartNs = System.nanoTime()
                        val gpuFaces = flexPacked.map {
                            Geometry.uploadPacked(engine, it, retainWireframeIndices = wireframeForSync)
                        }
                        val elapsedNs = (System.nanoTime() - uploadStartNs).coerceAtLeast(0L)
                        remainingGeometryUploadBudgetNs = (remainingGeometryUploadBudgetNs - elapsedNs).coerceAtLeast(0L)
                        flexUploadsThisSync++
                        if (sharedFlexEntry != null) {
                            sharedPool.recordPackedHit()
                            val _ = sharedPool.consumeGeometryAfterGpuUpload(primKey, keepCpuFacesForSkinning = false)
                        }
                        gpuFaces to baseFaces
                    }
                }
            } else {
                null
            }
            val built: Drawn? = if (o.isAvatar && isJellyDolledAv) {
                val silhouetteFaces = ensureJellyDollSilhouetteFaces(wireframeForSync)
                buildDrawn(
                    o,
                    sig,
                    silhouetteFaces,
                    ownsFaces = false,
                    ownedFaces = null,
                    ownerAvatarLocalId = o.localId,
                    isGpuSkinned = false,
                    boneCount = 0,
                    activeJointIndices = null,
                    castShadows = castShadows,
                    isSelfAvatar = false,
                    geometryKind = geomKind,
                    pendingSceneAdditions = sceneAddBatch,
                    morphTargetBuffer = null,
                    isJellyDolled = true,
                )
            } else if (o.isAvatar) {
                val useGpuAvatar = effectiveGpuSkinningEnabled
                val avatarState = avatarRenderer.stateFor(o.localId)
                val avatarVertexMorphs = if (isSelfAv) {
                    avatarState?.cachedBodyMorphWeights ?: ClassicVertexMorphWeights.NEUTRAL
                } else {
                    avatarState?.effectiveVertexMorphs ?: ClassicVertexMorphWeights.NEUTRAL
                }
                val avatarMorphRev = avatarState?.vertexMorphRevision ?: 0L
                val activeJoints: IntArray?
                val avatarMorphTargetBuffer: MorphTargetBuffer?
                val faces = if (useGpuAvatar) {
                    val neutralCompacted = AvatarBodyMesh.COMPACTED_MESH
                    val neutralMaxIdx = (neutralCompacted.boneCount - 1).coerceIn(0, SharedBoneStagingBuffer.MAX_GPU_BONES)
                    val neutralCacheKey = RiggedMeshCacheKey(
                        assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                        lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                        maxBoneIndex = neutralMaxIdx,
                        maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                        meshLevelCompacted = true,
                    )
                    val cachedNeutralFaces = riggedMeshCache[neutralCacheKey]
                    val cachedNeutralJoints = riggedCompactedActiveJoints[neutralCacheKey]
                    val sharedNeutralFaces = if (cachedNeutralFaces != null && cachedNeutralJoints != null) {
                        cachedNeutralFaces
                    } else {
                        val builtNeutral = avatarRenderer.buildGpuSkinnedAvatarBodyFaces(
                            neutralCompacted,
                            retainWireframeIndices = wireframeForSync,
                        )
                        if (builtNeutral.isNotEmpty()) {
                            riggedMeshCache[neutralCacheKey] = builtNeutral
                            riggedCompactedActiveJoints[neutralCacheKey] = neutralCompacted.activeJointIndices
                            riggedCompactedJointBounds[neutralCacheKey] = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS
                        }
                        builtNeutral
                    }
                    activeJoints = riggedCompactedActiveJoints[neutralCacheKey] ?: neutralCompacted.activeJointIndices
                    avatarMorphTargetBuffer = if (sharedNeutralFaces.isNotEmpty()) {
                        ensureSharedAvatarMorphTargetBuffer()
                    } else {
                        null
                    }
                    sharedNeutralFaces
                } else {
                    activeJoints = null
                    avatarMorphTargetBuffer = null
                    avatarRenderer.buildAvatarBodyFaces(
                        o.localId,
                        o.scale.z,
                        retainWireframeIndices = wireframeForSync,
                    )
                }
                val ownsAvatarFaces = !useGpuAvatar
                val boneCount = if (useGpuAvatar && activeJoints != null) activeJoints.size else 0
                val avatarJointBounds = if (useGpuAvatar && activeJoints != null) {
                    AvatarBodyMesh.COMPACTED_JOINT_BOUNDS
                } else {
                    AvatarBodyMesh.JOINT_BOUNDS
                }
                val hasInitialBounds = useGpuAvatar &&
                    avatarRenderer.evaluateInitialAvatarBodyBounds(
                        avatarLocalId = o.localId,
                        fallbackScaleZ = o.scale.z,
                        outBounds = initialPosedBoundsScratch,
                        activeJointIndices = activeJoints,
                        jointBounds = avatarJointBounds,
                    )
                buildDrawn(
                    o, sig, faces, ownsFaces = ownsAvatarFaces, ownedFaces = null, ownerAvatarLocalId = o.localId,
                    riggedSkin = if (useGpuAvatar) AvatarBodyMesh.SKIN else null,
                    jointBounds = avatarJointBounds,
                    initialPosedBounds = if (hasInitialBounds) initialPosedBoundsScratch else null,
                    isGpuSkinned = useGpuAvatar, boneCount = boneCount,
                    activeJointIndices = activeJoints,
                    castShadows = castShadows,
                    isSelfAvatar = isSelfAv, geometryKind = geomKind,
                    pendingSceneAdditions = sceneAddBatch,
                    morphTargetBuffer = avatarMorphTargetBuffer,
                    mouselookSelfHidden = c.mouselookSelfHidden,
                    classicHeadMouselookHidden = classicHeadMouselookHidden,
                )?.also { avatarDrawn ->
                    if (useGpuAvatar) {
                        avatarRenderer.uploadInitialAvatarBodyBones(o.localId, o.scale.z, avatarDrawn, rm)
                        if (avatarDrawn.morphTargetBuffer != null) {
                            avatarRenderer.uploadAvatarBodyMorphWeights(avatarVertexMorphs, avatarDrawn, rm)
                        }
                    }
                    avatarDrawn.appliedPoseRevision = avatarState?.poseRevision ?: -1L
                    avatarDrawn.appliedVertexMorphRevision = avatarMorphRev
                    avatarDrawn.appliedVertexMorphs = avatarVertexMorphs
                }
            } else if ((c.ownerAvatar != null || animeshRoot != null) && o.sculpt?.kind == SculptKind.MESH) {
                buildRiggedOrStaticMeshDrawn(
                    o = o,
                    ownerAvatar = c.ownerAvatar,
                    animeshRoot = animeshRoot,
                    sig = sig,
                    lod = meshLod!!,
                    dist = dist,
                    selfLocalId = selfLocalId,
                    castShadows = castShadows,
                    isSelfAttachment = isSelfAtt,
                    attachmentPointName = attPointName,
                    assetStr = assetStr,
                    geomKind = geomKind,
                    onMissingAsset = { assetId -> if (meshes.failure(assetId) != null) failed++ else pending++ },
                    pendingSceneAdditions = sceneAddBatch,
                    mouselookSelfHidden = c.mouselookSelfHidden,
                )
            } else if (o.flexible != null && o.sculpt == null && o.pcode == PCode.PRIM && flexReady != null) {
                val (uploaded, baseFaces) = flexReady
                buildDrawn(
                    o, sig, uploaded, ownsFaces = true, baseFlexMesh = baseFaces,
                    ownerAvatarLocalId = c.ownerAvatar?.localId, castShadows = castShadows,
                    isBodyAttachment = isBodyAtt, isSelfAttachment = isSelfAtt, attachmentPointName = attPointName,
                    meshLod = meshLod, geometryKind = geomKind,
                    pendingSceneAdditions = sceneAddBatch,
                    mouselookSelfHidden = c.mouselookSelfHidden,
                )
            } else if (o.flexible != null && o.sculpt == null && o.pcode == PCode.PRIM) {
                null
            } else {
                val faces = facesFor(o, dist, lodOverride = meshLod)
                if (faces == null) {
                    when {
                        o.sculpt?.kind == SculptKind.MESH -> if (meshes.failure(o.sculpt!!.assetId) != null) failed++ else pending++
                        o.sculpt != null -> if (sculpts.failure(o.sculpt!!.assetId) != null) skippedSculpts++ else pending++
                    }
                    null
                } else {
                    buildDrawn(
                        o, sig, faces, ownerAvatarLocalId = c.ownerAvatar?.localId, castShadows = castShadows,
                        isBodyAttachment = isBodyAtt, isSelfAttachment = isSelfAtt, attachmentPointName = attPointName,
                        meshAssetId = assetStr, meshLod = meshLod, geometryKind = geomKind,
                        pendingSceneAdditions = sceneAddBatch,
                        mouselookSelfHidden = c.mouselookSelfHidden,
                    )
                }
            }
            d = DrawnRetentionPolicy.resolveDrawn(
                existing = existing,
                signatureMatches = false,
                created = created,
                maxCreatePerSync = budget.maxCreatePerSync,
                onCapDeferred = { forceSync = true },
                buildReplacement = { built },
                onReplace = { old, replacement ->
                    if (old != null) destroyDrawn(old)
                    drawn[o.localId] = replacement
                    syncMultiFaceBlendTracking(replacement)
                    ownedDrawnGeometryTracker.onReplace(old?.ownedGeometryBytes ?: 0L, replacement.ownedGeometryBytes)
                    readyAttachmentsVersion++
                    created++
                },
            )
        }
        d
    }
}

private fun WorldRendererSceneSyncDelegate.flushStaticSingletonsAndEvict(
    state: SyncObjectsFrameState,
    now: Long,
): Set<UUID> = with(host) {
    with(state) {
        val (instancedBatches, staticSingletons) =
            StaticInstancingPolicy.partitionBatches(
                candidates = pendingStaticInstances,
                localIdOf = { it.candidate.obj.localId },
            )
        val staticSingletonCreateLimit = StaticInstancingPolicy.resolveStaticSingletonCreateLimit(
            maxCreatePerSync = budget.maxCreatePerSync,
            instancedBatchCount = instancedBatches.size,
        )
        sceneAddBatch.clear()
        for (item in staticSingletons) {
            val c = item.candidate
            val o = c.obj
            val existing = drawn[o.localId]
            val d = DrawnRetentionPolicy.resolveDrawn(
                existing = existing,
                signatureMatches = existing != null && existing.signature == item.sig,
                created = created,
                maxCreatePerSync = staticSingletonCreateLimit,
                onCapDeferred = { forceSync = true },
                buildReplacement = {
                    buildDrawn(
                        o,
                        item.sig,
                        item.faces,
                        ownerAvatarLocalId = if (o.isAvatar) o.localId else null,
                        castShadows = item.castShadows,
                        meshAssetId = item.assetStr,
                        meshLod = item.meshLod,
                        geometryKind = item.geomKind,
                        pendingSceneAdditions = sceneAddBatch,
                        isJellyDolled = o.isAvatar,
                    )
                },
                onReplace = { old, replacement ->
                    if (old != null) destroyDrawn(old)
                    drawn[o.localId] = replacement
                    syncMultiFaceBlendTracking(replacement)
                    ownedDrawnGeometryTracker.onReplace(old?.ownedGeometryBytes ?: 0L, replacement.ownedGeometryBytes)
                    readyAttachmentsVersion++
                    created++
                },
            )
            if (d == null) {
                if (created >= staticSingletonCreateLimit) {
                    keep += o.localId
                }
                continue
            }
            if (d === existing && (d.appliedCastShadows != item.castShadows || d.appliedTransparentShadows != transparentShadowsEnabled)) {
                setDrawnCastShadows(d, item.castShadows, transparentShadowsEnabled)
                d.appliedCastShadows = item.castShadows
                d.appliedTransparentShadows = transparentShadowsEnabled
            }
            keep += o.localId
            val hasPendingPreview = d.appliedPreview.any { it } || d.appliedPbrPreview.any { it }
            if (StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                    reusedExistingDrawn = d === existing,
                    reusedPreparedCandidate = item.reusedFromCache,
                    singletonSyncedOnce = d.staticSingletonSynced,
                    hasPendingPreviewMip = hasPendingPreview,
                    highlightTransparentChanged = d.lastSingletonHighlightTransparent != highlightTransparentForSync,
                )
            ) {
                refreshTextures(d, o, distMeters = item.distMeters)
                d.staticSingletonSynced = true
                d.lastSingletonHighlightTransparent = highlightTransparentForSync
            }
            if (o.isAvatar) {
                val yawRot = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(c.rot)
                val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
                applyTransformAndMarkProjectorShadow(
                    d,
                    c.pos.x,
                    c.pos.y,
                    c.pos.z,
                    yawRot.x,
                    yawRot.y,
                    yawRot.z,
                    yawRot.w,
                    hScale,
                    hScale,
                    hScale,
                    isAvatar = true,
                    isAvatarOrAnimeshBounds = true,
                )
            } else {
                applyTransformAndMarkProjectorShadow(
                    d,
                    c.pos.x,
                    c.pos.y,
                    c.pos.z,
                    c.rot.x,
                    c.rot.y,
                    c.rot.z,
                    c.rot.w,
                    abs(o.scale.x),
                    abs(o.scale.y),
                    abs(o.scale.z),
                    isAvatar = false,
                )
            }
        }
        sceneAddBatch.flush { entities -> scene.addEntities(entities) }
        syncNeighborObjects(
            nowNanos = now,
            camVec = camVec,
            drawDist = drawDist,
            filter = filter,
            derenderedIds = derenderedIds,
        )
        sceneAddBatch.flush { entities -> scene.addEntities(entities) }
        val maxBatchCreations = StaticInstancingPolicy.resolveMaxBatchCreations(
            maxCreatePerSync = budget.maxCreatePerSync,
            created = created,
            instancedBatchCount = instancedBatches.size,
        )
        val batchSyncResult = staticInstancePool.syncBatches(
            groups = instancedBatches,
            maxBatchCreations = maxBatchCreations,
            deferredMemberIds = deferredPooledStaticIds,
            onRetainDeferredMember = { localId ->
                if (drawn[localId] != null) {
                    keep += localId
                }
            },
        )
        created += batchSyncResult.createdOrRebuilt
        if (batchSyncResult.deferred) {
            forceSync = true
        }
        val _ = preparedStaticCandidateCache.pruneNotIn(visibleStaticCandidateIds)
        sharedPool.pumpAsyncStreams(textureFetcherRef)
        val newlyUploaded = gpuTextures.drainPriorityQueueAndCollectUploaded(budget.maxUploadsPerFrame)
        pendingEvictedDrawn.clear()
        sceneRemoveBatch.clear()
        try {
            val it = drawn.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key !in keep) {
                    val evicted = e.value
                    if (occludedLocalIds.isNotEmpty() &&
                        e.key in occludedLocalIds &&
                        evicted.occludedFramesRetained < OCCLUSION_BUFFER_RETENTION_FRAMES
                    ) {
                        evicted.occludedFramesRetained++
                        continue
                    }
                    it.remove()
                    ownedDrawnGeometryTracker.onRemove(evicted.ownedGeometryBytes)
                    readyAttachmentsVersion++
                    if (evicted.owner === scene) {
                        pendingEvictedDrawn += evicted
                        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(
                            evicted.entity,
                            evicted.blendEntity,
                            evicted.headEntity,
                        ) { ent ->
                            sceneRemoveBatch.add(ent)
                        }
                    } else {
                        destroyDrawn(evicted)
                    }
                }
            }
            if (pendingEvictedDrawn.isNotEmpty()) {
                sceneRemoveBatch.flushRemoveAndDestroy(
                    removeBatch = { entities -> scene.removeEntities(entities) },
                    destroyEntity = { ent ->
                        if (rm.hasComponent(ent)) rm.destroy(ent)
                        engine.destroyEntity(ent)
                        EntityManager.get().destroy(ent)
                    },
                )
                for (i in pendingEvictedDrawn.indices) {
                    val evicted = pendingEvictedDrawn[i]
                    touchDrawnTextures(evicted)
                    finishDestroyDrawn(evicted)
                }
            }
        } finally {
            pendingEvictedDrawn.clear()
        }
        avatarRevealCoordinator.pruneAbsent(drawn.keys)
        newlyUploaded
    }
}

private fun WorldRendererSceneSyncDelegate.applyVisibilityMaintenanceAndStats(
    state: SyncObjectsFrameState,
    now: Long,
    preUploadedTextures: Set<UUID>,
    newlyUploaded: Set<UUID>,
    activeAspect: Double = host.aspect,
) {
    with(host) {
        with(state) {
            // Issue #51 + software Hi-Z occlusion: hide camera-enclosing alpha sheets and
            // briefly occluded entities while preserving GPU buffers; restore immediately on exit/unhide.
            sceneRemoveBatch.clear()
            sceneAddBatch.clear()
            for ((localId, d) in drawn) {
                val prevHidden = d.isHiddenInScene
                val hideByAlpha = CameraInsideAlphaPolicy.shouldHide(
                    shaderPaths = d.appliedShaderPath,
                    isAvatarOrAttachment = d.ownerAvatarLocalId != null || d.isSelfAvatar ||
                        d.isBodyAttachment || d.isSelfAttachment,
                    eye = eyeForAlpha,
                    center = d.worldCenterPos,
                    halfExtents = d.worldHalfExtents,
                    worldRot = d.worldCenterRot,
                )
                val hideByOcclusion = localId !in keep && occludedLocalIds.isNotEmpty() && localId in occludedLocalIds
                if (!hideByOcclusion) {
                    d.occludedFramesRetained = 0
                }
                d.hiddenByCameraInsideAlpha = hideByAlpha
                d.hiddenByOcclusion = hideByOcclusion
                val nowHidden = d.isHiddenInScene
                if (nowHidden != prevHidden) {
                    setDrawnSceneHidden(d, nowHidden, hideBatch = sceneRemoveBatch, showBatch = sceneAddBatch)
                }
            }
            sceneRemoveBatch.flush { entities -> scene.removeEntities(entities) }
            sceneAddBatch.flush { entities -> scene.addEntities(entities) }
            val uploadedForDrawnRefresh = TextureUploadPropagationPolicy.mergeUploadedTextureSets(
                preUploadedTextures,
                uploadedAtSyncEntry,
                newlyUploaded,
            )
            if (uploadedForDrawnRefresh.isNotEmpty()) {
                refreshDrawnTexturesForUploads(uploadedForDrawnRefresh)
                refreshNeighborDrawnTexturesForUploads(uploadedForDrawnRefresh)
            }
            if (TextureUploadPropagationPolicy.shouldForceSyncAfterPostSyncUpload(
                    newlyUploaded = newlyUploaded,
                    markStaticCandidatesDirty = preparedStaticCandidateCache::markDirtyForTextures,
                    hasStaticBatchTexture = staticInstancePool::hasAnyTexture,
                )
            ) {
                forceSync = true
            }
            cpuSkinRequiredIds.retainAll(keep)
            syncAvatarJointOverrides()
            // Re-evaluate progressive BoM classic-slot hiding when drawn attachments or PBR materials
            // changed during sync, avoiding duplicate BoM scans on steady-state sync frames while still
            // hiding replaced classic slots on the exact frame a BoM mesh or material becomes visible.
            val currentMaterialVersion = materialFetcher.completionVersion
            if (readyAttachmentsVersion != readyVersionBeforeSync || currentMaterialVersion != materialVersionBeforeSync) {
                val hiddenChangedAvatars = avatarRenderer.refreshHiddenClassicSlots(
                    session.scene,
                    drawn.keys,
                    readyAttachmentsVersion = readyAttachmentsVersion,
                    materialVersion = currentMaterialVersion,
                    baseColorResolver = ::resolveBaseColorNoFetch,
                    faceCountLookup = attachmentFaceCountLookup,
                    pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
                    isRiggedLookup = attachmentIsRiggedLookup,
                )
                for (avId in hiddenChangedAvatars) {
                    val avDrawn = drawn[avId] ?: continue
                    val avObj = session.scene.get(avId) ?: continue
                    if (avObj.isAvatar) refreshTextures(avDrawn, avObj)
                }
            }
            // Schedule off-thread predictive mipmap preloading and warm ready preview mipmaps on the UI thread.
            if (budget.predictivePreloadsAllowed) {
                runPredictiveTexturePreload(now, activeAspect = activeAspect)
            } else {
                predictivePreloadCoordinator.clearAll()
            }

            val _ = geometryWorker.cancelStaleForRemovedObjects { localId -> session.scene.get(localId) != null }
            val hasPreviewMips = staticInstancePool.hasPreviewMips || drawn.values.any { d ->
                d.appliedPreview.any { it } || d.appliedPbrPreview.any { it }
            }
            hasPendingStreams = pending > 0 ||
                geometryWorker.hasPendingWork() ||
                textureFetcherRef.pending > 0 ||
                materialFetcher.pending > 0 ||
                hasPendingLegacyMaterials(legacyMaterialFetcher) ||
                hasPreviewMips
            if (
                created >= budget.maxCreatePerSync ||
                staticCandidatesPrepared >= budget.maxCreatePerSync ||
                gpuTextures.uploadsDeferredThisFrame ||
                geometryDrainResult.hasMoreReady ||
                geometryWorker.hasReady() ||
                geometryWorker.hasPendingRiggedMeshFailures()
            ) {
                forceSync = true
            }
            if (now - lastA11yTargetsSyncNs >= A11Y_SYNC_INTERVAL_NS) {
                lastA11yTargetsSyncNs = now
                val nextTargets = selectInteractiveTargets(candidates)
                val changed = interactiveTargetsChanged(nearbyInteractiveTargets, nextTargets)
                nearbyInteractiveTargets = nextTargets
                if (changed) {
                    attachedSurface?.invalidateVirtualNodes()
                }
            }
            if ((materials.retiredInstanceCount >= RETIRED_RECLAIM_THRESHOLD || materials.retiredMaterialCount > 0) &&
                now - lastRetiredReclaimNanos >= RETIRED_RECLAIM_INTERVAL_NS
            ) {
                lastRetiredReclaimNanos = now
                reclaimUnusedRetiredMaterials()
            }
            reclaimRetiredGeometry()
            stats = stats.copy(
                objectsInRegion = session.scene.size,
                drawn = drawn.size + neighborDrawn.size + staticInstancePool.totalInstanceCount,
                meshesPending = pending,
                meshesFailed = failed,
                sculptsSkipped = skippedSculpts,
                avatars = avatars,
                attachments = attachments,
                texturesPending = textureFetcherRef.pending,
                culled = culled,
                occluded = occludedCount,
                jellyDolls = avatarRenderer.jellyDollCount(),
                gpuSkinned = drawn.values.count { it.isGpuSkinned },
                waterPrims = waterHiddenLocalIds.size,
                predictivePreloadedMips = textureFetcherRef.preloadedMipCount.toInt(),
                predictiveUpgradedMips = gpuTextures.upgradedOnGpuCount,
            )
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.refreshDrawnTexturesForUploads(uploaded: Set<UUID>) {
    if (uploaded.isEmpty()) return
    with(host) {
        for ((localId, d) in drawn) {
            val o = session.scene.get(localId) ?: continue
            if (drawnNeedsTextureRefresh(d, uploaded)) {
                refreshTextures(d, o)
            }
        }
    }
}

private fun WorldRendererSceneSyncDelegate.drawnNeedsTextureRefresh(d: Drawn, uploaded: Set<UUID>): Boolean = with(host) {
    drawnFacesNeedTextureRefresh(
        faceCount = d.faces.size,
        applied = d.applied,
        appliedNormal = d.appliedNormal,
        appliedMr = d.appliedMr,
        appliedEmissive = d.appliedEmissive,
        desiredBase = d.desiredBase,
        desiredNormal = d.desiredNormal,
        desiredMr = d.desiredMr,
        desiredEmissive = d.desiredEmissive,
        appliedHidden = d.appliedHidden,
        appliedPreview = d.appliedPreview,
        appliedPbrPreview = d.appliedPbrPreview,
        uploaded = uploaded,
        appliedOcclusion = d.appliedOcclusion,
        desiredOcclusion = d.desiredOcclusion,
        appliedSpecular = d.appliedSpecular,
        desiredSpecular = d.desiredSpecular,
        appliedSpecularColor = d.appliedSpecularColor,
        appliedClearcoat = d.appliedClearcoat,
        appliedClearcoatNormal = d.appliedClearcoatNormal,
        appliedSheen = d.appliedSheen,
        appliedAnisotropy = d.appliedAnisotropy,
        appliedIridescence = d.appliedIridescence,
        appliedIridescenceThickness = d.appliedIridescenceThickness,
        appliedTransmission = d.appliedTransmission,
        appliedThickness = d.appliedThickness,
        pendingExtendedTextures = d.pendingExtendedTextures,
    )
}

private fun WorldRenderer.buildPredictivePreloadPolicy(
    budget: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetSnapshot,
): PredictivePreloadPolicy = SharedPredictivePreloadCoordinator.buildPolicy(
    scene = session.scene,
    tierPolicy = RenderTierPolicy.forTier(deviceTier),
    budget = budget,
    avatarQuality = resolveAvatarQualityPolicy(budget),
    worldPbrEnabled = effectivePbrMaterialsEnabled(),
    renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
    friendAvatarIds = friendAvatarIds,
    isAvatarJellyDolled = avatarRenderer::isJellyDolled,
)

internal fun WorldRendererSceneSyncDelegate.schedulePredictiveTexturePreloadAsync(
    nowNanos: Long,
    activeAspect: Double = host.aspect,
) = with(host) {
    val budget = currentBudget
    val allowed = budget.predictivePreloadsAllowed
    val enabled = predictiveTexturePreloadingEnabled
    val policy = if (allowed && enabled) buildPredictivePreloadPolicy(budget) else PredictivePreloadPolicy()
    predictivePreloadCoordinator.scheduleAsync(
        nowNanos = nowNanos,
        allowed = allowed,
        enabled = enabled,
        pose = lastCameraPose,
        aspect = activeAspect.toFloat(),
        fovDegrees = fovDegrees,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        batterySaver = effectiveBatterySaver,
        isResidentFullForColorSpace = { id, cs -> gpuTextures.isResidentFull(id, cs) },
        policy = policy,
    )
}

private fun WorldRendererSceneSyncDelegate.runPredictiveTexturePreload(
    nowNanos: Long,
    activeAspect: Double = host.aspect,
) {
    with(host) {
        val budget = currentBudget
        val allowed = budget.predictivePreloadsAllowed
        val enabled = predictiveTexturePreloadingEnabled
        val policy = if (allowed && enabled) buildPredictivePreloadPolicy(budget) else PredictivePreloadPolicy()
        val _ = predictivePreloadCoordinator.run(
            nowNanos = nowNanos,
            allowed = allowed,
            enabled = enabled,
            pose = lastCameraPose,
            aspect = activeAspect.toFloat(),
            fovDegrees = fovDegrees,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            batterySaver = effectiveBatterySaver,
            warmReadyPrefetches = { maxItems -> gpuTextures.warmReadyPrefetches(maxItems) },
            isResidentFullForColorSpace = { id, cs -> gpuTextures.isResidentFull(id, cs) },
            isResidentForColorSpace = { id, cs -> gpuTextures.peekResident(id, cs) != null },
            recordPrefetchUsageHint = gpuTextures::recordPrefetchHint,
            warmPreviewMipWithUsageHint = gpuTextures::warmPreviewMip,
            policy = policy,
        )
    }
}
