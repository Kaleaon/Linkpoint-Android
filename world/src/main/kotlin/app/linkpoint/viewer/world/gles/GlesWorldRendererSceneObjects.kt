package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.DrawnRetentionPolicy
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import kotlin.math.abs
import kotlin.math.sqrt

internal fun GlesWorldRenderer.syncSceneObjects(
    selfLocalId: Long?,
    nowNanos: Long,
    effectiveStereoActive: Boolean = activeFrameEffectiveStereoActive,
) {
    val budget = currentBudget
    val filter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfLocalId)
    if (pendingWireframeCacheRefresh && renderDebugFilter.showWireframe) {
        pendingWireframeCacheRefresh = false
        invalidateGeometryCachesMissingWireframeIndices()
        retainedDrawCache.invalidate()
    }
    val isMouselook = cameraRig.mode == CameraMode.MOUSELOOK
    lastSyncedMouselook = isMouselook
    val drawDist = effectiveDrawDistanceMeters()
    val culler = frustumCuller
    val sceneVersion = session.scene.structuralVersion
    val activeCubemapPose = activeFrameCubemapToken.pose
    val cullingPose = activeCubemapPose ?: if (effectiveStereoActive && viewportWidth >= 2) {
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
        stereoPreviewEnabled = effectiveStereoActive,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        fovDegrees = fovDegrees,
    )
    val camVec = cullingParams.camPos
    val keep = HashSet<Long>()
    val blacklist = assetBlacklist
    val blVer = blacklistVersion.get()
    val derenderedIds = blacklist.objectAndAvatarIds
    val selfUuid = session.selfId
    val minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
        deviceTier = deviceTier,
        thermalTier = framePacing.appliedThermalTier,
        batterySaverEnabled = effectiveBatterySaver,
    )
    val exemptIds = selectedLocalIds
    val meshDecodeVer = meshes.decodeCompletionVersion
    val maxObjects = effectiveMaxDrawnObjects()
    val crowdBudget = SharedCrowdBudgetPolicy.resolve(
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        budget = budget,
        userMaxNonImpostorAvatars = maxNonImpostorAvatars,
    )
    val avatarQuality = resolveAvatarQualityPolicy(budget)
    val jellyStateVer = avatarTracker.jellyDollStateVersion
    val avatarOverridesVer = avatarTracker.avatarOverridesVersion
    val reflCuller = reflectionCulling.reflectionFrustumCuller
    val reflWaterHeight = session.region.value?.waterHeight ?: lighting.waterHeight
    val localProbeVol = reflectionCulling.localProbeCullingVolume
    val mirrorCuller = reflectionCulling.planarMirrorFrustumCuller
    val mirrorLocalId = if (mirrorCuller != null) reflectionCulling.activePlanarMirror?.localId else null
    val sunShadowVol = reflectionCulling.sunShadowCullingVolume
    val projectorFrustums = reflectionCulling.projectorShadowFrustums
    val occlusionEnabled = occlusionViewProjValid && SoftwareOcclusionPolicy.isEnabled(
        deviceTier = deviceTier,
        filter = filter,
        thermalTier = framePacing.appliedThermalTier,
        batterySaverEnabled = effectiveBatterySaver,
        budgetTier = budget.tier,
    )
    val shadowBudget =
        when {
            sunShadowVol != null -> reflectionCulling.sunShadowMaxCasters
            projectorFrustums.isNotEmpty() -> SharedSceneCuller.DEFAULT_MAX_SHADOW_ONLY_OBJECTS
            else -> 0
        }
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
        selfAvatarId = selfUuid,
        camForward = camForward,
        minScreenSizePx = minScreenSizePx,
        exemptLocalIds = exemptIds,
        meshDecodeVersion = meshDecodeVer,
        jellyDollStateVersion = jellyStateVer,
        crowdBudget = crowdBudget,
        maxDrawnObjects = maxObjects,
        maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
        maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
        alwaysShowFriends = avatarTracker.alwaysShowFriends,
        avatarOverrides = avatarTracker.avatarOverrides,
        avatarOverridesVersion = avatarOverridesVer,
        occlusionEnabled = occlusionEnabled,
        occlusionConfig = buildOcclusionConfig(
            filter = filter,
            thermalTier = framePacing.appliedThermalTier,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = budget.tier,
        ),
        waterHiddenLocalIds = waterHiddenLocalIds,
        reflectionCuller = reflCuller,
        waterHeight = reflWaterHeight,
        localProbeVolume = localProbeVol,
        planarMirrorCuller = mirrorCuller,
        planarMirrorLocalId = mirrorLocalId,
        sunShadowVolume = sunShadowVol,
        projectorShadowFrustums = projectorFrustums,
        maxShadowOnlyObjects = shadowBudget,
        useNonDestructiveBackgroundPrepPeek = true,
    )
    val culling = cullingOutcome.culling
    val candidates = culling.candidates
    val occludedLocalIds = culling.occludedLocalIds
    val occludedCount = culling.occludedCount
    val budgetedCandidates = cullingOutcome.budgetedCandidates
    reflectionCulling.recordReflectionOnlyCandidates(budgetedCandidates)
    val avatarsCount = culling.avatarsCount
    val attachmentsCount = culling.attachmentsCount
    val culled = culling.culledCount
    var meshesPending = 0
    var meshesFailed = 0
    var drawSetMutated = false
    var sunShadowDirty = false
    var projectorShadowDirty = false
    fun markShadowDirtyIfInVolume(posX: Float, posY: Float, posZ: Float, radius: Float) {
        if (!sunShadowDirty && glesObjectIntersectsSunShadowVolume(posX, posY, posZ, radius, sunShadowVol)) {
            sunShadowDirty = true
        }
        if (!projectorShadowDirty && glesObjectIntersectsAnyProjectorShadow(posX, posY, posZ, radius, projectorFrustums)) {
            projectorShadowDirty = true
        }
    }

    var created = 0
    var gpuSkinnedCount = 0
    pendingRiggedAttachmentOwners.clear()
    val maxBonesSupported = shaders?.maxBonesForRiggedMesh() ?: GlesShaderCatalog.MAX_GPU_BONES_ES2
    lastAppliedMaxBonesSupported = maxBonesSupported
    val canGpuSkin = gpuSkinningEnabled && useEs3Pipeline && glContext.supportsHardwareSkinning
    val effectiveLodFactor = effectiveWorldLodFactor(lodFactor, budget.lodScaleMultiplier, deviceTier)
    val lodFovDegrees = effectiveLodFovDegrees()
    val maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier

    val totalKeepLimit = maxObjects + cullingOutcome.secondaryBudget + cullingOutcome.shadowBudget
    for (c in budgetedCandidates) {
        if (keep.size >= totalKeepLimit) break
        val o = c.obj
        val attachRoot = c.attachRoot
        val ownerAv = c.ownerAvatar
        val dist = sqrt(c.distSq)
        val rawRad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
        val rad = if (ownerAv != null) maxOf(rawRad, AVATAR_ATTACHMENT_MIN_RADIUS) else rawRad
        val objectLodFactor = if (ownerAv != null) avatarQuality.effectiveAvatarLodFactor else effectiveLodFactor
        val lod =
            if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
                MeshLod.selectLodName(
                    dist,
                    rad,
                    objectLodFactor,
                    currentLod = drawn[o.localId]?.meshLod,
                    fovDegrees = lodFovDegrees,
                    maxFovZoomMultiplier = maxFovZoomMultiplier,
                )
            } else {
                null
            }
        val isJellyAv = o.isAvatar && o.localId != selfLocalId && avatarTracker.isJellyDolled(o.localId)
        val sig = objectSignature(
            o = o,
            lod = lod,
            ownerKey = ownerAv?.localId ?: 0L,
            maxBonesSupported = maxBonesSupported,
            attachmentPoint = attachRoot?.attachmentPoint ?: 0,
            isJellyDolled = isJellyAv,
        )

        val existing = drawn[o.localId]
        val avatarStateForMorph = if (o.isAvatar) avatarTracker.stateFor(o.localId) else null
        val isSelfAvatarForMorph = o.isAvatar && o.localId == selfLocalId
        val wantsDedicatedMorphFaces = o.isAvatar && (
            isSelfAvatarForMorph ||
                (avatarStateForMorph != null && avatarStateForMorph.vertexMorphEligible && !avatarStateForMorph.cachedBodyMorphWeights.isNeutral)
            )
        val needsAvatarMorphOwnershipUpgrade = o.isAvatar &&
            existing != null &&
            existing.isGpuSkinned &&
            !existing.hasOwnedFaces &&
            wantsDedicatedMorphFaces
        val needsAvatarMorphOwnershipDowngrade = o.isAvatar &&
            existing != null &&
            existing.isGpuSkinned &&
            existing.hasOwnedFaces &&
            !isSelfAvatarForMorph &&
            !wantsDedicatedMorphFaces
        val needsWireframeRebuild = renderDebugFilter.showWireframe &&
            existing != null &&
            existing.faces.any { it.wireframeTriangleIndices == null }
        val d =
            DrawnRetentionPolicy.resolveDrawn(
                existing = existing,
                signatureMatches = existing != null &&
                    existing.signature == sig &&
                    !needsAvatarMorphOwnershipUpgrade &&
                    !needsAvatarMorphOwnershipDowngrade &&
                    !needsWireframeRebuild,
                created = created,
                maxCreatePerSync = budget.maxCreatePerSync,
                onCapDeferred = { forceSync = true },
                buildReplacement = {
                    buildDrawnObject(
                        o,
                        sig,
                        lod,
                        ownerAv,
                        attachRoot,
                        selfLocalId,
                        canGpuSkin,
                        maxBonesSupported,
                    ).also { built ->
                        if (built == null) {
                            val s = o.sculpt
                            if (s?.kind == SculptKind.MESH) {
                                if (meshes.failure(s.assetId) != null) {
                                    meshesFailed++
                                } else {
                                    meshesPending++
                                    if (ownerAv != null) {
                                        pendingRiggedAttachmentOwners += ownerAv.localId
                                    }
                                }
                            }
                        }
                    }
                },
                onReplace = { old, replacement ->
                    drawn[o.localId] = replacement
                    ownedDrawnGeometryTracker.onReplace(old, replacement)
                    if (old != null) {
                        markShadowDirtyIfInVolume(
                            old.worldCenterPos.x,
                            old.worldCenterPos.y,
                            old.worldCenterPos.z,
                            old.worldHalfExtents.length().coerceAtLeast(0.5f),
                        )
                        touchDrawnTextures(old)
                        old.destroy()
                        dynamicDrawnIndex.remove(o.localId)
                    }
                    markShadowDirtyIfInVolume(c.pos.x, c.pos.y, c.pos.z, rad)
                    dynamicDrawnIndex.register(o, replacement)
                    readyAttachmentsVersion++
                    created++
                    drawSetMutated = true
                },
            )
        if (d == null) {
            if (created >= budget.maxCreatePerSync) {
                keep += o.localId
            }
            continue
        }

        keep += o.localId
        if (d.isGpuSkinned) gpuSkinnedCount++
        updateObjectTransform(d, o, c.pos, c.rot, ownerAv, attachRoot, nowNanos = nowNanos)
    }

    if (syncNeighborObjects(
            nowNanos = nowNanos,
            camVec = camVec,
            drawDist = drawDist,
            filter = filter,
            derenderedIds = derenderedIds,
        )
    ) {
        drawSetMutated = true
    }

    val toRemove = ArrayList<Long>()
    for ((localId, d) in drawn.entries) {
        if (localId !in keep) {
            if (occludedLocalIds.isNotEmpty() &&
                localId in occludedLocalIds &&
                d.occludedFramesRetained < WorldRenderer.OCCLUSION_BUFFER_RETENTION_FRAMES
            ) {
                d.occludedFramesRetained++
                continue
            }
            toRemove += localId
        }
    }
    for (id in toRemove) {
        drawn.remove(id)?.let { removed ->
            markShadowDirtyIfInVolume(
                removed.worldCenterPos.x,
                removed.worldCenterPos.y,
                removed.worldCenterPos.z,
                removed.worldHalfExtents.length().coerceAtLeast(0.5f),
            )
            ownedDrawnGeometryTracker.onRemove(removed)
            touchDrawnTextures(removed)
            removed.destroy()
        }
        dynamicDrawnIndex.remove(id)
        pendingTextureIndex.clearObject(RegionObjectKey(0L, id))
        avatarRevealCoordinator.remove(id)
        readyAttachmentsVersion++
        drawSetMutated = true
    }
    for ((localId, d) in drawn.entries) {
        val hideByOcclusion = occludedLocalIds.isNotEmpty() && localId in occludedLocalIds
        if (!hideByOcclusion) {
            d.occludedFramesRetained = 0
        }
        if (d.hiddenByOcclusion != hideByOcclusion) {
            if (!hideByOcclusion && d.baseFlexMesh != null) {
                d.needsFlexiResync = true
            }
            d.hiddenByOcclusion = hideByOcclusion
            markShadowDirtyIfInVolume(
                d.worldCenterPos.x,
                d.worldCenterPos.y,
                d.worldCenterPos.z,
                d.worldHalfExtents.length().coerceAtLeast(0.5f),
            )
            drawSetMutated = true
        }
        if (d.builtAsShadowOnly && !reflectionCulling.isShadowOnly(localId)) {
            drawSetMutated = true
        }
    }
    avatarRevealCoordinator.pruneAbsent(drawn.keys)
    if (drawSetMutated) {
        retainedDrawCache.invalidate()
    }
    if (sunShadowDirty) {
        sunShadowSceneMotionDirty = true
    }
    if (projectorShadowDirty) {
        projectorShadowSceneMotionDirty = true
    }

    val currentMaterialVersion = materialFetcher?.completionVersion ?: 0L
    val materialVersionChanged = currentMaterialVersion != lastBomMaterialVersion
    if (
        GlesAvatarSyncCoordinator.syncJointOverridesAndBom(
            drawn = drawn,
            avatarTracker = avatarTracker,
            scene = session.scene,
            drawSetMutated = drawSetMutated,
            readyAttachmentsVersion = readyAttachmentsVersion,
            materialVersion = currentMaterialVersion,
            baseColorResolver = ::resolveBaseColorNoFetch,
            faceCountLookup = attachmentFaceCountLookup,
            materialVersionChanged = materialVersionChanged,
            pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
            isRiggedLookup = attachmentIsRiggedLookup,
        )
    ) {
        retainedDrawCache.invalidate()
    }
    lastBomMaterialVersion = currentMaterialVersion

    if (budget.predictivePreloadsAllowed) {
        textures?.let { runPredictiveTexturePreload(it, nowNanos) }
    } else {
        predictivePreloadCoordinator.clearAll()
    }
    reclaimRetiredGeometry()

    if (drawSetMutated || nowNanos - lastA11ySyncNanos >= 1_000_000_000L) {
        lastA11ySyncNanos = nowNanos
        var a11yFp = (displayedHudId?.hashCode() ?: 0) * 31 + wornHuds.size
        for ((localId, d) in drawn.entries) {
            if (d.hiddenByOcclusion || localId == selfLocalId || d.isBodyAttachment) continue
            val o = session.scene.get(localId) ?: continue
            val interactive =
                o.isAvatar ||
                    (o.updateFlags and 0x00000084L) != 0L ||
                    !o.text.isNullOrBlank() ||
                    session.objectPropertiesFor(o.localId, o.fullId)?.name?.isNotBlank() == true
            if (!interactive) continue
            a11yFp = a11yFp * 31 + localId.hashCode()
            a11yFp = a11yFp * 31 + (d.worldCenterPos.x * 10f).toInt()
            a11yFp = a11yFp * 31 + (d.worldCenterPos.y * 10f).toInt()
            a11yFp = a11yFp * 31 + (d.worldCenterPos.z * 10f).toInt()
        }
        if (drawSetMutated || a11yFp != lastA11ySyncFingerprint) {
            lastA11ySyncFingerprint = a11yFp
            attachedSurface?.invalidateVirtualNodes()
        }
    }

    stats =
        stats.copy(
            objectsInRegion = session.scene.size,
            drawn = drawn.size,
            meshesPending = meshesPending,
            meshesFailed = meshesFailed,
            avatars = avatarsCount,
            attachments = attachmentsCount,
            culled = culled,
            occluded = occludedCount,
            jellyDolls = avatarTracker.jellyDollCount(),
            gpuSkinned = gpuSkinnedCount,
            lights = activeLights.size,
            waterPrims = waterPrimRenderer.activeCount,
            engineLabel = glContext.engineLabel,
        )
}

private const val TERRAIN_OCCLUSION_CAMERA_CLEARANCE_M: Float = 0.25f

internal fun GlesWorldRenderer.snapshotHeightmapForOcclusion(): HeightmapSnapshot? {
    val hm = session.heightmap
    val ver = hm.version
    val cached = cachedHeightmapSnapshot
    if (cached != null && cachedHeightmapSnapshotVersion == ver) return cached
    val fresh = hm.snapshotImmutable()
    cachedHeightmapSnapshot = fresh
    cachedHeightmapSnapshotVersion = ver
    return fresh
}

private fun GlesWorldRenderer.isCameraAboveTerrainForOcclusion(snapshot: HeightmapSnapshot): Boolean {
    val camX = camPos[0]
    val camY = camPos[1]
    val maxCoord = (Heightmap.SIZE - 1).toFloat()
    if (camX < 0f || camX > maxCoord || camY < 0f || camY > maxCoord) return true
    val terrainHeight = snapshot.at(camX, camY) ?: return true
    if (!terrainHeight.isFinite()) return true
    return camPos[2] > terrainHeight + TERRAIN_OCCLUSION_CAMERA_CLEARANCE_M
}

internal fun GlesWorldRenderer.buildOcclusionConfig(
    filter: RenderDebugFilter,
    thermalTier: ThermalHeadroomTier = framePacing.appliedThermalTier,
    batterySaverEnabled: Boolean = effectiveBatterySaver,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = currentBudget.tier,
): OcclusionCullingConfig? {
    if (!SoftwareOcclusionPolicy.isEnabled(
            deviceTier = deviceTier,
            filter = filter,
            thermalTier = thermalTier,
            batterySaverEnabled = batterySaverEnabled,
            budgetTier = budgetTier,
        )
    ) {
        return null
    }
    if (!occlusionViewProjValid) return null
    val heightmapSnapshot =
        if (filter.showTerrain && filter.isolatedLocalId == null) {
            snapshotHeightmapForOcclusion()?.takeIf { isCameraAboveTerrainForOcclusion(it) }
        } else {
            null
        }
    return OcclusionCullingConfig(
        enabled = true,
        viewProj = occlusionViewProj,
        pbrAlphaModeForFace = occlusionPbrAlphaResolver,
        textureHasAlpha = occlusionTextureAlphaResolver,
        meshOccluderProxyBox = if (filter.showMeshes) occlusionMeshProxyBoxResolver else null,
        heightmapSnapshot = heightmapSnapshot,
    )
}

internal fun glesObjectIntersectsSunShadowVolume(
    posX: Float,
    posY: Float,
    posZ: Float,
    radius: Float,
    sunShadowVolume: SunShadowCullingVolume?,
): Boolean = sunShadowVolume != null && sunShadowVolume.intersectsSphere(posX, posY, posZ, radius)

internal fun glesObjectIntersectsAnyProjectorShadow(
    posX: Float,
    posY: Float,
    posZ: Float,
    radius: Float,
    projectorShadowFrustums: List<FrustumCuller>,
): Boolean {
    for (i in projectorShadowFrustums.indices) {
        if (projectorShadowFrustums[i].intersectsSphere(posX, posY, posZ, radius)) {
            return true
        }
    }
    return false
}
