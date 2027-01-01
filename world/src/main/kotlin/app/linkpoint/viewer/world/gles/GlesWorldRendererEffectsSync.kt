package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldLightResolver
import java.util.UUID

internal fun GlesWorldRenderer.resolvePbrAlphaModeNoFetch(o: SimObject, faceIndex: Int): AlphaMode? {
    if (!isPbrEnabledForObject(o)) return null
    val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
    val override = session.scene.overridesFor(o.localId)?.get(faceIndex)
    if (id == null && override == null) return null
    if (override?.alphaMode != null) return override.alphaMode
    val base = if (id != null) materialFetcher?.peek(id) ?: return null else null
    return ResolvedPbr.resolve(base, override).alphaMode
}

internal fun GlesWorldRenderer.resolveBaseColorNoFetch(o: SimObject, faceIndex: Int): UUID? {
    if (!isPbrEnabledForObject(o)) return null
    val matOverride = session.scene.overridesFor(o.localId)?.get(faceIndex)
    matOverride?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)?.let { return it }
    val matId = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
    return materialFetcher?.peek(matId)?.textures?.get(TextureSlot.BASE_COLOR)
}

internal fun GlesWorldRenderer.isPbrFaceVisibleNoFetch(o: SimObject, faceIndex: Int): Boolean {
    if (!isPbrEnabledForObject(o)) return true
    val matOverride = session.scene.overridesFor(o.localId)?.get(faceIndex)
    val matId = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
    if (matOverride == null && matId == null) return true
    val base = matId?.let { materialFetcher?.peek(it) }
    return AvatarAppearanceResolver.isPbrFaceVisible(base, matOverride)
}

internal fun GlesWorldRenderer.syncLights(
    eye: Vec3,
    cameraForward: Vec3? = null,
    nowNanos: Long = session.scene.currentTimeNanos(),
    allowPendingProjectorRetry: Boolean = true,
) {
    val effectsBudget = resolveEffectsBudget()
    val maxWorldLights = resolveGlesMaxPointLights(
        maxGlesLocalLights = effectsBudget.maxGlesLocalLights,
        isEs3 = useEs3Pipeline,
        deviceTier = deviceTier,
    )
    val maxStudioLights = if (maxWorldLights == 0) {
        resolveGlesMaxPointLights(
            maxGlesLocalLights = effectsBudget.maxGlesStudioLocalLights,
            isEs3 = useEs3Pipeline,
            deviceTier = deviceTier,
        )
    } else {
        maxWorldLights
    }
    val activeCubemapPose = activeFrameCubemapToken.pose
    val stereoActive = activeCubemapPose == null && isEffectiveStereoPreviewActive()
    val pose = lastCameraPose
    val activePose = activeCubemapPose ?: pose
    val effectiveFovDegrees = if (activeCubemapPose != null) {
        CubemapCaptureCoordinator.CUBEMAP_FOV_Y_DEGREES
    } else {
        fovDegrees
    }
    val effectiveAspect = if (activeCubemapPose != null) {
        CubemapCaptureCoordinator.CUBEMAP_ASPECT
    } else {
        aspect.coerceAtLeast(0.1f)
    }
    val thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL
    val gpuOverloaded = framePacing.isGpuOverloaded
    val sceneVersion = session.scene.lightVersion
    val attachedLightsEnabled = renderAttachedLights
    var dynamicLightRevision = SharedWorldLightResolver.computeDynamicLightRevision(
        scene = session.scene,
        poseCoordinator = avatarTracker,
        nowNanos = nowNanos,
        renderAttachedLights = attachedLightsEnabled,
    )
    val studioState = cinematicLook.studioLight
    dynamicLightRevision = SharedWorldLightResolver.mix64(
        dynamicLightRevision xor if (studioState.enabled) 1L else 0L,
    )
    if (studioState.enabled) {
        dynamicLightRevision = SharedWorldLightResolver.mix64(dynamicLightRevision xor studioState.hashCode().toLong())
        dynamicLightRevision = SharedWorldLightResolver.mix64(
            dynamicLightRevision xor (
                (pose.eye.x.toRawBits().toLong() shl 32) xor
                    (pose.eye.y.toRawBits().toLong() and 0xFFFFFFFFL)
                ),
        )
        dynamicLightRevision = SharedWorldLightResolver.mix64(
            dynamicLightRevision xor (
                (pose.eye.z.toRawBits().toLong() shl 32) xor
                    (pose.up.x.toRawBits().toLong() and 0xFFFFFFFFL)
                ),
        )
        dynamicLightRevision = SharedWorldLightResolver.mix64(
            dynamicLightRevision xor (
                (pose.up.y.toRawBits().toLong() shl 32) xor
                    (pose.up.z.toRawBits().toLong() and 0xFFFFFFFFL)
                ),
        )
        dynamicLightRevision = SharedWorldLightResolver.mix64(
            dynamicLightRevision xor (
                (pose.center.x.toRawBits().toLong() shl 32) xor
                    (pose.center.y.toRawBits().toLong() and 0xFFFFFFFFL)
                ),
        )
        dynamicLightRevision = SharedWorldLightResolver.mix64(
            dynamicLightRevision xor (pose.center.z.toRawBits().toLong() and 0xFFFFFFFFL),
        )
    }
    val es3Detail = if (useEs3Pipeline) 1 else 0
    if (!lightSyncGate.shouldSync(
            sceneVersion = sceneVersion,
            camX = eye.x,
            camY = eye.y,
            camZ = eye.z,
            targetX = activePose.center.x,
            targetY = activePose.center.y,
            targetZ = activePose.center.z,
            maxLocalLights = maxWorldLights,
            maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
            allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
            effectiveSpotShadowDetail = es3Detail,
            effectiveBatterySaver = effectiveBatterySaver,
            gpuOverloaded = gpuOverloaded,
            hasActiveFades = false,
            allowPendingProjectorRetry = allowPendingProjectorRetry,
            thermalThrottling = thermalThrottling,
            dynamicLightRevision = dynamicLightRevision,
            fovYDegrees = effectiveFovDegrees,
            aspect = effectiveAspect,
            stereoPreviewActive = stereoActive,
            cubemapCaptureActive = activeCubemapPose != null,
            renderAttachedLights = attachedLightsEnabled,
        )
    ) {
        return
    }
    val entries = lightEntriesScratch
    entries.clear()
    SharedWorldLightResolver.forEachResolvedWorldLight(
        scene = session.scene,
        poseCoordinator = avatarTracker,
        ownerTransformCache = ownerTransformCache,
        attachmentScratch = attachmentTransformScratch,
        nowNanos = nowNanos,
        renderAttachedLights = attachedLightsEnabled,
    ) { o, light, position, rotation ->
        entries += GlesLightSceneEntry(
            localId = o.localId,
            position = position,
            rotation = rotation,
            scale = o.scale,
            light = light,
            lightImage = o.lightImage,
        )
    }
    // Client-only 3-point studio portrait rig, resolved identically to the
    // Filament renderer (same spherical orbit, Kelvin + RGB gel mixing, and
    // thermal cap). Prioritizes Key, Rim, then Fill when maxStudioLights < 3,
    // stays active when the user sets world local lights to 0 (subject to
    // hardware/thermal caps), and emits nothing when maxStudioLights == 0.
    val studioPartition = if (maxStudioLights > 0) {
        app.linkpoint.viewer.world.shared.SharedStudioLightBudgetPartitioner.partition(
            resolvedStudioLights = StudioLight.resolveAll(
                state = studioState,
                eye = pose.eye,
                target = pose.center,
                up = pose.up,
                thermalThrottling = thermalThrottling,
            ),
            maxLocalLights = maxStudioLights,
        )
    } else {
        app.linkpoint.viewer.world.shared.StudioLightBudgetPartition.EMPTY
    }
    val resolvedStudioLights = studioPartition.keptStudioLights
    _studioLightThermalCapActive.value = resolvedStudioLights.any { it.thermallyCapped }
    val texCache = textures
    val resolvedProjectors =
        resolveGlesSpotProjectors(
            entries = if (maxWorldLights == 0) emptyList() else entries,
            eye = eye,
            effectsBudget = effectsBudget,
            isEs3 = useEs3Pipeline,
            resolveTexture = { texId ->
                val resident = texCache?.peekResident(texId, allowCompactRgb565 = false)
                if (resident != null && resident.glId != 0 && resident.width > 0) {
                    GlesProjectorTextureHandle(
                        glId = resident.glId,
                        width = resident.width,
                        flipY = resident.isTopDown,
                    )
                } else {
                    null
                }
            },
            frustumCuller = frustumCuller,
            cameraForward = cameraForward,
            previousActiveIds = lastActiveProjectorIds,
            previousActiveCount = lastActiveProjectorCount,
            rlvaCameraTextureOverride = rlvaCameraTextureOverride,
        )
    if (resolvedProjectors.projectors.size > lastActiveProjectorIds.size) {
        lastActiveProjectorIds = LongArray(resolvedProjectors.projectors.size)
    }
    for (i in 0 until resolvedProjectors.projectors.size) {
        lastActiveProjectorIds[i] = resolvedProjectors.projectors[i].projector.localId
    }
    lastActiveProjectorCount = resolvedProjectors.projectors.size
    if (texCache != null && effectsBudget.allowProjectorPrefetch) {
        for (texId in resolvedProjectors.prefetchTextureIds) {
            val _ = texCache.get(texId, highPriority = false, allowCompactRgb565 = false)
        }
    }
    val candidates = lightCandidatesScratch
    candidates.clear()
    for (entry in entries) {
        val l = entry.light
        if (l.radius <= 0.05f || l.intensity <= 0.01f) continue
        if (entry.localId in resolvedProjectors.activeLocalIds) continue
        candidates += entry.localId to
            GlesLightUniform(
                x = entry.position.x,
                y = entry.position.y,
                z = entry.position.z,
                radius = l.radius,
                r = l.colorR,
                g = l.colorG,
                b = l.colorB,
                intensity = l.intensity,
                falloff = l.falloff,
            )
    }
    val selected =
        LocalLightBudgeter.selectTopLights(
            candidates = candidates,
            cameraPos = eye,
            maxLights = if (maxWorldLights == 0) 0 else studioPartition.remainingWorldLocalLights,
            maxRangeMeters = effectsBudget.maxLightRangeMeters,
            idOf = { it.first },
            posOf = { Vec3(it.second.x, it.second.y, it.second.z) },
            radiusOf = { it.second.radius },
            intensityOf = { it.second.intensity },
            frustumCuller = frustumCuller,
            cameraForward = cameraForward,
            previousActiveIds = lastBudgetedLightIds,
            previousActiveCount = lastBudgetedLightCount,
        )
    if (selected.size > lastBudgetedLightIds.size) {
        lastBudgetedLightIds = LongArray(selected.size)
    }
    for (i in 0 until selected.size) {
        lastBudgetedLightIds[i] = selected[i].first
    }
    lastBudgetedLightCount = selected.size
    activeLights.clear()
    activeLights += mergeGlesStudioLight(
        selected = selected.map { it.second },
        studioLights = resolvedStudioLights,
        maxLights = maxStudioLights,
    )
    val _ = packGlesPointLightUniforms(
        lights = activeLights,
        posRangeOut = lightPosRangeBuf,
        colorFalloffOut = lightColorIntBuf,
        maxLights = maxStudioLights,
    )
    activeProjectors.clear()
    activeProjectors += resolvedProjectors.projectors
    projectorUniformBuffers.pack(activeProjectors)
    lightSyncGate.recordSynced(
        sceneVersion = sceneVersion,
        camX = eye.x,
        camY = eye.y,
        camZ = eye.z,
        targetX = activePose.center.x,
        targetY = activePose.center.y,
        targetZ = activePose.center.z,
        maxLocalLights = maxWorldLights,
        maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
        allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
        effectiveSpotShadowDetail = es3Detail,
        effectiveBatterySaver = effectiveBatterySaver,
        gpuOverloaded = gpuOverloaded,
        hasPendingProjectorTextures = resolvedProjectors.prefetchTextureIds.isNotEmpty(),
        thermalThrottling = thermalThrottling,
        dynamicLightRevision = dynamicLightRevision,
        fovYDegrees = effectiveFovDegrees,
        aspect = effectiveAspect,
        stereoPreviewActive = stereoActive,
        cubemapCaptureActive = activeCubemapPose != null,
        renderAttachedLights = attachedLightsEnabled,
    )
    entries.clear()
    candidates.clear()
}

internal fun GlesWorldRenderer.syncWaterPrims(nowMs: Long) {
    val prevHidden = waterHiddenLocalIds
    val effectiveFilter =
        resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
    if (!effectiveFilter.showWater || effectiveFilter.isolatedLocalId != null) {
        waterPrimSyncCache.clear()
        waterPrimRenderer.sync(emptyList(), isEs3 = useEs3Pipeline, displacers = emptyList())
        waterHiddenLocalIds = emptySet()
        if (prevHidden.isNotEmpty()) retainedDrawCache.invalidate()
        return
    }
    val waterMap = session.waterPrims.value
    val result = waterPrimSyncCache.reconcile(
        nowMs = nowMs,
        waterPrims = waterMap,
        scene = session.scene,
        structuralVersion = session.scene.structuralVersion,
        meshDecodeVersion = meshes.decodeCompletionVersion,
        sculptDecodeVersion = sculpts.completionVersion,
        eepWater = latestEnvSample.water,
        eye = lastCameraPose.eye,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        lodFactor = effectiveLodFactor(),
        fovDegrees = effectiveLodFovDegrees(),
        maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier,
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaver = effectiveBatterySaver,
        resolveAssetFaces = ::cpuFacesForPick,
    )
    when (result) {
        SharedWaterPrimSyncCache.ReconcileResult.Throttled -> return

        is SharedWaterPrimSyncCache.ReconcileResult.Updated -> {
            val entries = ArrayList<GlesWaterPrimRenderer.Entry>(result.waterEntries.size)
            for (planned in result.waterEntries) {
                entries += GlesWaterPrimRenderer.Entry(
                    plan = planned.plan,
                    geometry = planned.geometry,
                    rotation = planned.rotation,
                    walls = planned.walls,
                    underwater = planned.underwater,
                )
            }
            waterPrimRenderer.sync(entries, isEs3 = useEs3Pipeline, displacers = result.displacers)
            waterHiddenLocalIds = result.hiddenLocalIds
            if (result.hiddenLocalIds != prevHidden) retainedDrawCache.invalidate()
        }
    }
}

private fun GlesWorldRenderer.resolveMutedParticleIds(entries: List<app.linkpoint.core.model.MuteEntry>): Set<UUID> {
    if (entries === cachedMuteEntries) return cachedMutedParticleIds
    val resolved = SharedParticleStepCoordinator.resolveMutedParticleIds(entries)
    cachedMuteEntries = entries
    cachedMutedParticleIds = resolved
    return resolved
}

internal fun GlesWorldRenderer.stepParticles(dt: Float) {
    val effectsBudget = resolveEffectsBudget()
    val effectiveMaxParticles = if (griefPanicShieldActive || safeArrivalOverrideActive) 0 else effectsBudget.maxParticles
    val effectiveFilter =
        resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
    val activeCubemapEye = activeFrameCubemapToken.pose?.eye
    val eyeX = activeCubemapEye?.x ?: camPos[0]
    val eyeY = activeCubemapEye?.y ?: camPos[1]
    val eyeZ = activeCubemapEye?.z ?: camPos[2]
    val result = particleStepCoordinator.step(
        dt = dt,
        scene = session.scene,
        camX = eyeX,
        camY = eyeY,
        camZ = eyeZ,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        filter = effectiveFilter,
        isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
        maxParticles = effectiveMaxParticles,
        particleStepDivisor = effectsBudget.particleStepDivisor,
        frustumCuller = frustumCuller,
        assetBlacklist = assetBlacklist,
        ownLocalId = ownLocalId,
        selfUuid = session.selfId,
        isJellyDolled = avatarTracker::isJellyDolled,
        attachmentWorldTransform = { ownerAvatar, avPos, avRot, attachRoot, o ->
            avatarTracker.attachmentWorldTransform(
                ownerAvatar,
                avPos,
                avRot,
                attachRoot,
                o,
                session.scene,
                isRigged = drawn[o.localId]?.isRiggedAttachment == true,
                isAnimesh = drawn[o.localId]?.isAnimesh == true || session.scene.animeshRoot(o) != null,
            )?.let { it.first to it.second }
        },
        outBatches = particleBatches,
        mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
        isHeadRiggedMesh = meshes::peekIsHeadRigged,
        onSpritesEmitted = { textureId, d2 ->
            if (textureId != FaceAppearance.NULL_ID &&
                textureId != FaceAppearance.BLANK_ID &&
                textures?.peekResident(textureId) == null
            ) {
                textures?.enqueuePriority(
                    textureId,
                    PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    d2,
                    targetMaxDimension = 256,
                    highPriority = false,
                )
            }
        },
        griefGuard = griefGuard,
        wind = SharedParticleStepCoordinator.resolveParticleWind(latestWeatherFrame),
        mutedParticleIds = resolveMutedParticleIds(session.muteList.value),
        previewOverride = particlePreviewOverride,
    )
    if (particleBatches.isNotEmpty) {
        sharedPool.pumpAsyncStreams(textureFetcher)
        textures?.drainPriorityQueueAndCollectUploaded(maxItems = 4)
    }
    stats = stats.copy(particles = result.totalSprites)
}

internal const val GLES_SCENE_SYNC_INTERVAL_NANOS: Long =
    FilamentRenderPolicy.PERIODIC_SCENE_SYNC_INTERVAL_MS * 1_000_000L

internal fun shouldRunGlesSceneSync(
    forceSync: Boolean,
    cubemapNeedsSync: Boolean,
    structuralVersion: Long,
    lastStructuralVersion: Long,
    jellyDollStateVersion: Long,
    lastJellyDollStateVersion: Long,
    nowNanos: Long,
    lastSyncNanos: Long,
    meshDecodeVersion: Long = 0L,
    lastMeshDecodeVersion: Long = 0L,
    materialVersion: Long = 0L,
    lastMaterialVersion: Long = 0L,
    legacyMaterialVersion: Long = 0L,
    lastLegacyMaterialVersion: Long = 0L,
    anyPendingStreams: Boolean = false,
    gpuOverloaded: Boolean = false,
    batterySaver: Boolean = false,
): Boolean {
    val syncIntervalNs = WorldRenderOptimization.syncIntervalNanos(anyPendingStreams)
    val versionForced =
        jellyDollStateVersion != lastJellyDollStateVersion ||
            meshDecodeVersion != lastMeshDecodeVersion ||
            materialVersion != lastMaterialVersion ||
            legacyMaterialVersion != lastLegacyMaterialVersion
    val streamingDue = anyPendingStreams && nowNanos - lastSyncNanos > syncIntervalNs
    return FilamentRenderPolicy.shouldRunSceneSync(
        nowMs = nowNanos / 1_000_000L,
        lastSyncMs = lastSyncNanos / 1_000_000L,
        sceneVersionChanged = structuralVersion != lastStructuralVersion,
        forceSync = forceSync || cubemapNeedsSync || versionForced || streamingDue,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
    )
}

internal fun shouldRetainMouselookHeadForReflections(
    isMouselook: Boolean,
    mouselookSelfVisibility: MouselookSelfVisibility,
    isolatedLocalId: Long?,
    hasAnyActiveReflectionPass: Boolean,
): Boolean = isMouselook &&
    mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
    isolatedLocalId == null &&
    hasAnyActiveReflectionPass

internal fun shouldInvalidateGlesSecondaryMapCache(
    currentWorldSecondaryMapsAllowed: Boolean,
    lastWorldSecondaryMapsAllowed: Boolean,
    currentAvatarSecondaryMapsAllowed: Boolean,
    lastAvatarSecondaryMapsAllowed: Boolean,
): Boolean = currentWorldSecondaryMapsAllowed != lastWorldSecondaryMapsAllowed ||
    currentAvatarSecondaryMapsAllowed != lastAvatarSecondaryMapsAllowed

internal fun GlesWorldRenderer.syncRetainedDrawCacheRenderFlags() {
    val currentHighlightTransparent = renderDebugFilter.highlightTransparent
    if (currentHighlightTransparent != lastHighlightTransparent) {
        lastHighlightTransparent = currentHighlightTransparent
        retainedDrawCache.invalidate()
    }
    val currentSecondaryMapsAllowed = currentBudget.allowSecondaryMaterialMaps
    val currentAvatarSecondaryMapsAllowed = currentBudget.allowAvatarSecondaryMaterialMaps
    if (shouldInvalidateGlesSecondaryMapCache(
            currentWorldSecondaryMapsAllowed = currentSecondaryMapsAllowed,
            lastWorldSecondaryMapsAllowed = lastSecondaryMapsAllowed,
            currentAvatarSecondaryMapsAllowed = currentAvatarSecondaryMapsAllowed,
            lastAvatarSecondaryMapsAllowed = lastAvatarSecondaryMapsAllowed,
        )
    ) {
        lastSecondaryMapsAllowed = currentSecondaryMapsAllowed
        lastAvatarSecondaryMapsAllowed = currentAvatarSecondaryMapsAllowed
        retainedDrawCache.invalidate()
    }
    val currentPbrMaterialsEnabled = effectivePbrMaterialsEnabled()
    if (currentPbrMaterialsEnabled != lastPbrMaterialsEnabled) {
        lastPbrMaterialsEnabled = currentPbrMaterialsEnabled
        retainedDrawCache.invalidate()
        hudPass?.pbrMaterialsEnabled = currentPbrMaterialsEnabled
        hudPass?.markTexturesDirty()
    }
    val currentAvatarPbrMaterialsMode = avatarPbrMaterialsMode
    if (currentAvatarPbrMaterialsMode != lastAvatarPbrMaterialsMode) {
        lastAvatarPbrMaterialsMode = currentAvatarPbrMaterialsMode
        retainedDrawCache.invalidate()
    }
    val currentPbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan
    if (currentPbrAutoDisabledForVulkan != lastPbrAutoDisabledForVulkan) {
        lastPbrAutoDisabledForVulkan = currentPbrAutoDisabledForVulkan
        retainedDrawCache.invalidate()
    }
    val currentRetainMouselookHeadForReflections = shouldRetainMouselookHeadForReflections(
        isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
        mouselookSelfVisibility = renderDebugFilter.mouselookSelfVisibility,
        isolatedLocalId = renderDebugFilter.isolatedLocalId,
        hasAnyActiveReflectionPass = reflectionCulling.hasAnyActivePass,
    )
    if (currentRetainMouselookHeadForReflections != lastRetainMouselookHeadForReflections) {
        lastRetainMouselookHeadForReflections = currentRetainMouselookHeadForReflections
        retainedDrawCache.invalidate()
    }
}
