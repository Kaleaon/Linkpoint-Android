package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.DrawnRetentionPolicy
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.resolveGlesTerrainTriplanarEnabled
import app.linkpoint.viewer.world.resolveTerrainPbrEnabled
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import kotlin.math.abs
import kotlin.math.sqrt

internal fun GlesWorldRenderer.updateSceneAndCamera(
    dt: Float,
    nowNanos: Long,
) {
    val regionHandle = session.region.value?.handle ?: 0L
    val _ = regionFirstFrameGate.onRegionHandleObserved(regionHandle)
    var regionChanged = false
    if (regionHandle != lastRegionHandle) {
        val previousRegion = lastRegionHandle
        lastRegionHandle = regionHandle
        if (previousRegion != 0L) {
            regionChanged = true
            freezeFrameEnabled = false
            cachedHeightmapSnapshot = null
            cachedHeightmapSnapshotVersion = -1
            envPasses?.resetTerrainForRegionChange()
            neighborTrimCooldown.clear()
            enclosingLocalProbeObj = null
            localProbeAmbiance.reset()
            bgPrepWorker.invalidate()
            frameTelemetry.resetWindow()
            skipFrameStats.reset()
            forceSync = true
        }
    }
    val frozen = freezeFrameEnabled
    if (freezeFrameClock.consumeResumeEdge(frozen)) {
        forceSync = true
        retainedDrawCache.invalidate()
    }
    val simDt = freezeFrameClock.advance(dt, frozen)
    if (!frozen) {
        lastSimFrameNanos = nowNanos
    }
    drainPendingDeviceTier()
    drainPendingTrim(nowNanos = nowNanos)
    drainPendingBudget()
    drainPendingGpuCacheFlush()
    textures?.let {
        if (drainAndUploadGlesMediaFrames(session, it, retainedDrawCache)) {
            hudMediaFrameCreatedThisFrame = true
            hudPass?.markTexturesDirty()
        }
    }
    val selfId = session.selfId
    val selfAv = selfId?.let { session.scene.findByFullId(it)?.takeIf { o -> o.isAvatar } }
    ownLocalId = selfAv?.localId
    val selfTransform = selfAv?.let { session.scene.interpolatedWorldTransform(it, nowNanos) }
    if (!frozen) {
        if (selfTransform != null) {
            val pos = selfTransform.first
            targetX = pos.x
            targetY = pos.y
            targetZ = pos.z
        } else if (selfAv == null) {
            session.agentPosition.value?.let { rp ->
                targetX = rp.x
                targetY = rp.y
                targetZ = rp.z
            }
        }
    }
    cameraRig.applyDistanceLimits(
        minMeters = session.rlva.minCameraDistanceMeters(),
        maxMeters = session.rlva.maxCameraDistanceMeters(),
        allowCameraUnlock = session.rlva.canUnlockCamera(),
        minZoomFactor = session.rlva.minCameraZoomFactor(),
        maxZoomFactor = session.rlva.maxCameraZoomFactor(),
        minFovRadians = session.rlva.minCameraFovRadians(),
        maxFovRadians = session.rlva.maxCameraFovRadians(),
    )
    val nextCamAvDist = session.rlva.maxAvatarVisibleDistanceMeters()
    val nextCamTextures = session.rlva.cameraTextureOverride()
    var rlvaVisualChanged = false
    if (nextCamAvDist != rlvaMaxAvatarDistanceMeters) {
        rlvaMaxAvatarDistanceMeters = nextCamAvDist
        rlvaVisualChanged = true
    }
    if (nextCamTextures != rlvaCameraTextureOverride) {
        rlvaCameraTextureOverride = nextCamTextures
        rlvaVisualChanged = true
    }
    if (rlvaVisualChanged) {
        rlvaVisualEpoch++
        forceSync = true
        retainedDrawCache.invalidate()
        invalidateReflectionCachesForRlvaEpochChange()
    }
    val seatTransform = cameraRig.updateSitFrame(
        scene = session.scene,
        fallbackParentLocalId = selfAv?.parentId ?: 0L,
        nowNanos = nowNanos,
    )
    cameraRig.updateSeatedAvatarRotation(if (seatTransform != null) selfTransform?.second else null)
    cameraRig.updateFocusTargetPosition(session.scene, nowNanos)
    val avatarPos = Vec3(targetX, targetY, targetZ)
    val eyeHeight = avatarTracker.eyeOffsetZ(selfAv, session.scene, session.isSeated.value)
    lastAvatarEyeHeight = eyeHeight
    lastAvatarHeadWorld = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + eyeHeight)
    val avatarHeadingRad = if (seatTransform != null) {
        CameraRig.yawFromRotation(selfTransform?.second ?: seatTransform.second, session.bodyYawRadians)
    } else {
        session.bodyYawRadians
    }
    cameraRig.updateSeatedHeading(if (seatTransform != null) avatarHeadingRad else null)
    cameraRig.stepFollowCam(
        dtSeconds = dt,
        avatarPos = avatarPos,
        avatarEyeHeight = eyeHeight,
        avatarHeadingRad = avatarHeadingRad,
    )
    val _ = cameraRig.stepCameraRail(dt)
    val pose = cameraRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
    lastCameraPose = pose
    camPos[0] = pose.eye.x
    camPos[1] = pose.eye.y
    camPos[2] = pose.eye.z
    onCameraPoseUpdated?.invoke(pose)
    onSpatialPoseUpdated?.invoke(pose, avatarPos)

    val stereoActiveForFrame = isEffectiveStereoPreviewActive()
    val stereoEyesForFrame = if (stereoActiveForFrame) {
        cameraRig.resolveStereoEyes(
            avatarPos,
            avatarEyeHeight = lastAvatarEyeHeight,
            headTrackingPaused = stereoHeadTrackingPaused,
        )
    } else {
        null
    }
    if (stereoEyesForFrame != null) {
        lastStereoEyes = stereoEyesForFrame
    }
    val activeCubemapPose = activeFrameCubemapToken.pose
    val activePose = activeCubemapPose ?: pose
    val drawDistForCull = effectiveDrawDistanceMeters()
    val frustumFarDist = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
        effectiveWorldDrawDistanceMeters = drawDistForCull,
        effectiveAvatarDrawDistanceMeters = resolveAvatarQualityPolicy().effectiveAvatarDrawDistanceMeters,
    )
    frustumCuller =
        if (activeCubemapPose != null) {
            occlusionViewProjValid = false
            CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                cubemapPose = activeCubemapPose,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        } else if (stereoEyesForFrame != null) {
            occlusionViewProjValid = false
            val halfW = viewportWidth / 2
            val stereoAspect = halfW.toFloat() / viewportHeight.coerceAtLeast(1)
            val (leftEye, rightEye) = stereoEyesForFrame
            FrustumCuller.fromStereoEyes(
                leftEye = leftEye.copy(fovYDegrees = fovDegrees),
                rightEye = rightEye.copy(fovYDegrees = fovDegrees),
                stereoAspect = stereoAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        } else {
            val safeAspect = aspect.coerceAtLeast(0.1f)
            val monoPose = pose.copy(fovYDegrees = fovDegrees)
            occlusionViewProjValid = OcclusionViewProj.buildFromCamera(
                pose = monoPose,
                aspect = safeAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
                outMatrix = occlusionViewProj,
            )
            FrustumCuller.fromCamera(
                pose = monoPose,
                aspect = safeAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        }

    val region = session.region.value
    val waterHeight = region?.waterHeight ?: 20f
    val enclosingProbe = ReflectionProbeEvaluator.findEnclosingProbe(
        session.scene,
        camPos[0],
        camPos[1],
        camPos[2],
        includeMirrors = false,
        previousProbeLocalId = enclosingLocalProbeObj?.localId,
        hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
    )
    enclosingLocalProbeObj = enclosingProbe
    val _ = localProbeAmbiance.update(enclosingProbe, dt)
    lastFrameDtSeconds = dt

    val syncFilter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfAv?.localId)
    val thermalThrottling = effectiveThermalThrottling
    val allowPostSync = softwareRendererCaps.allowOffscreenPostProcessing &&
        isGlesOptionalPostAllowed(
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = thermalThrottling,
        )
    val drawDistSync = effectiveDrawDistanceMeters()
    val safeAspectSync = aspect.coerceAtLeast(0.1f)
    val reflEligible = GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
        isEs3 = useEs3Pipeline,
        fboBroken = postBloomPass?.isFboBroken == true || waterReflectionPass?.isBroken == true,
        optionalPostAllowed = allowPostSync,
        pictureInPictureMode = pictureInPictureMode,
        stereoPreviewEnabled = stereoActiveForFrame,
        cubemapOverrideActive = activeCubemapPose != null,
        showWater = syncFilter.showWater,
        isolatedLocalId = syncFilter.isolatedLocalId,
        cameraZ = camPos[2],
        waterHeight = waterHeight,
        allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
        shadowDetail = effectiveShadowDetail,
    ) && FilamentRenderPolicy.isWaterVisibleInFrustum(
        pose = pose,
        aspect = safeAspectSync.coerceAtLeast(0.2f),
        fovDegrees = fovDegrees,
        drawDistanceMeters = drawDistSync,
        waterHeight = waterHeight,
        near = CAMERA_NEAR,
    )
    reflectionCulling.updateFrustum(reflEligible, pose, fovDegrees, safeAspectSync, CAMERA_NEAR, drawDistSync, waterHeight)
    val localProbePass = localProbeCapturePass
    val localProbeEligible = localProbePass != null && GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
        isEs3 = useEs3Pipeline,
        fboBroken = postBloomPass?.isFboBroken == true || localProbePass.isBroken,
        optionalPostAllowed = allowPostSync,
        dynamicSkyIbl = dynamicSkyIbl,
        pictureInPictureMode = pictureInPictureMode,
        stereoPreviewEnabled = stereoActiveForFrame,
        cubemapOverrideActive = activeCubemapPose != null,
        isolatedLocalId = syncFilter.isolatedLocalId,
        deviceTier = deviceTier,
        allowLocalProbeCaptureBudget = currentBudget.allowLocalProbeCapture,
    )
    val localProbeWillCaptureFace = localProbeEligible && localProbePass.willCaptureFace(
        probeLocalId = enclosingProbe?.localId,
        probe = enclosingProbe?.reflectionProbe,
        structuralVersion = reflectionCacheVersion(),
        moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
        allowCapture = true,
        allowDynamicRecapture = !effectiveBatterySaver,
    )
    val enclosingProbeTransform = if (localProbeWillCaptureFace && enclosingProbe != null) {
        session.scene.worldTransform(enclosingProbe)
    } else {
        null
    }
    reflectionCulling.updateLocalProbeVolume(
        eligible = localProbeWillCaptureFace,
        probeLocalId = enclosingProbe?.localId,
        probeCenter = enclosingProbeTransform?.first,
        probeScale = enclosingProbe?.scale,
        drawDistanceMeters = drawDistSync,
    )
    val mirrorEligible = planarMirrorPass != null && GlesPlanarMirrorPass.shouldRenderPlanarMirror(
        isEs3 = useEs3Pipeline,
        fboBroken = postBloomPass?.isFboBroken == true || planarMirrorPass?.isBroken == true,
        optionalPostAllowed = allowPostSync,
        pictureInPictureMode = pictureInPictureMode,
        stereoPreviewEnabled = stereoActiveForFrame,
        cubemapOverrideActive = activeCubemapPose != null,
        isolatedLocalId = syncFilter.isolatedLocalId,
        hasReflectionProbes = session.scene.hasReflectionProbes,
        deviceTier = deviceTier,
        allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
        shadowDetail = effectiveShadowDetail,
    )
    val visibleMirrorForSync = if (mirrorEligible) {
        PlanarMirrorMath.findNearestVisibleMirror(
            scene = session.scene,
            cameraEye = pose.eye,
            drawDistanceMeters = drawDistSync,
            culler = frustumCuller,
        )
    } else {
        null
    }
    reflectionCulling.updatePlanarMirrorFrustum(
        eligible = mirrorEligible,
        mirror = visibleMirrorForSync,
        pose = pose,
        fovDegrees = fovDegrees,
        safeAspect = safeAspectSync,
        near = CAMERA_NEAR,
        farDist = drawDistSync,
    )
    val currentBounceLevel = bounceLightLevel
    val currentAdaptiveExposure = resolveGlesAdaptiveExposureEnabled(
        requestedEnabled = adaptiveExposureEnabled,
        isEs3 = useEs3Pipeline,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        gpuOverloaded = framePacing.isGpuOverloaded,
    )
    val currentLook = cinematicLook
    val envSynced =
        nowNanos - lastEnvSyncNanos > 500_000_000L ||
            currentBounceLevel != lastSyncedBounceLightLevel
    if (envSynced) {
        val interiorDt = if (lastInteriorSyncNanos == 0L) {
            1f
        } else {
            ((nowNanos - lastInteriorSyncNanos) / 1e9).toFloat()
        }
        lastEnvSyncNanos = nowNanos
        lastInteriorSyncNanos = nowNanos
        lastSyncedBounceLightLevel = currentBounceLevel
        latestEnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
        envPasses?.updateEnvironment(latestEnvSample, waterHeight, camPos, lighting)
        lighting.lightColor.copyInto(baseSunLightColor, destinationOffset = 0, startIndex = 0, endIndex = 3)
        syncGlesBounceLight(
            lighting = lighting,
            bounceLight = bounceLight,
            bounceLightLevel = currentBounceLevel,
            dtSeconds = interiorDt,
        )
    }
    reflectionCulling.updateShadowVolumes(
        isEs3 = useEs3Pipeline,
        shadowDetail = effectiveShadowDetail,
        batterySaverEnabled = effectiveBatterySaver,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        allowSpotShadows = currentBudget.allowSpotShadows,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        focusPos = pose.center,
        drawDistanceMeters = drawDistSync,
        lightDir = lighting.lightDir,
        activeProjectors = activeProjectors,
    )
    val dynamicIblFlag = dynamicSkyIbl
    val allowDynamicIblRebuild = shouldAllowGlesDynamicSkyIblRebuild(
        dynamicSkyIbl = dynamicIblFlag,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = thermalThrottling,
        budgetAllowsDynamicIblRebuilds = currentBudget.allowDynamicIblRebuilds,
        isGpuOverloaded = framePacing.isGpuOverloaded,
    )
    if (envSynced ||
        lastAppliedDynamicSkyIbl != dynamicIblFlag ||
        lastAllowedDynamicSkyIblRebuild != allowDynamicIblRebuild
    ) {
        lastAppliedDynamicSkyIbl = dynamicIblFlag
        lastAllowedDynamicSkyIblRebuild = allowDynamicIblRebuild
        skyIblManager?.syncEnvironment(
            sample = latestEnvSample,
            ambient = lighting.ambient,
            dynamicEnabled = dynamicIblFlag,
            allowRebuild = allowDynamicIblRebuild,
        )
    }
    val _ = skyIblManager?.pollAndUpload(allowDynamicUpload = allowDynamicIblRebuild)
    val rippleConfig = resolveGlesWaterRippleConfig(
        deviceTier = deviceTier,
        effectsBudgetTier = effectsBudgetTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
        appliedThermalTier = appliedThermalTier,
        budgetTier = currentBudget.tier,
        showWater = syncFilter.showWater,
        isolatedLocalId = syncFilter.isolatedLocalId,
    )
    if (!frozen || !rippleConfig.enabled) {
        envPasses?.updateWaterRipples(
            avatarX = avatarPos.x,
            avatarY = avatarPos.y,
            avatarZ = avatarPos.z,
            waterHeight = waterHeight,
            dtSeconds = dt,
            config = rippleConfig,
        )
    }
    if (!frozen) {
        evaluateWeatherForFrame(pose.eye, waterHeight, nowNanos, elapsedSeconds)
    }
    latestAuroraFrame =
        AuroraAtmosphere.evaluate(
            sample = latestEnvSample,
            cameraPose = pose.copy(fovYDegrees = fovDegrees),
            aspectRatio = aspect,
            waterHeight = waterHeight,
            timeSeconds = elapsedSeconds,
            settings = auroraSettings,
            glowEnabled = glowOn,
        )
    if (region != null) {
        val es3Pipeline = useEs3Pipeline
        val minTerrainStep =
            if (envPasses?.useTerrainPbrArrays == true) {
                TerrainLodPolicy.STEP_FULL
            } else {
                TerrainLodPolicy.STEP_MEDIUM
            }
        val maxTerrainChunksPerFrame =
            minOf(
                GlesTerrainChunkUpdater.resolveMaxChunksPerFrame(
                    deviceTier = deviceTier,
                    isEs3 = es3Pipeline,
                    budgetTier = currentBudget.tier,
                    batterySaverEnabled = effectiveBatterySaver,
                ),
                softwareRendererCaps.maxTerrainChunksPerFrame,
            )
        val terrainThermalThrottling =
            displayPowerMonitor.telemetry.value.powerState.thermalThrottling ||
                appliedThermalTier != ThermalHeadroomTier.NORMAL
        val terrainPbrEnabled = resolveTerrainPbrEnabled(
            pbrMaterialsEnabled = effectivePbrMaterialsEnabled(),
            allowSecondaryMaterialMaps = currentBudget.allowSecondaryMaterialMaps,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = terrainThermalThrottling,
            gpuOverloaded = framePacing.isGpuOverloaded,
        )
        val terrainTriplanar = resolveGlesTerrainTriplanarEnabled(
            es3Pipeline = es3Pipeline,
            allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            preset = currentGraphicsPreset(),
            deviceTier = deviceTier,
            thermalThrottling = terrainThermalThrottling,
            gpuOverloaded = framePacing.isGpuOverloaded,
            terrainTriplanarRequested = terrainTriplanarEnabled,
        )
        val (triplanarFadeStart, triplanarFadeEnd) = WorldRenderOptimization.resolveTerrainTriplanarFadeBounds(
            enabled = terrainTriplanar,
            deviceTier = deviceTier,
        )
        val regionSnapshots = app.linkpoint.viewer.world.TerrainEdgeStitcher.buildRegionSnapshots(
            rootHandle = region.handle,
            rootRegion = region,
            rootHeightmap = session.heightmap,
            neighbors = session.worldRegions.neighborEntries(excludeHandle = region.handle),
        )
        val rootNeighbors = app.linkpoint.viewer.world.TerrainEdgeStitcher.resolveAdjacentHeights(
            targetHandle = region.handle,
            targetSizeX = region.regionSizeX,
            targetSizeY = region.regionSizeY,
            candidates = regionSnapshots,
        )
        val rootScaleX = (region.regionSizeX.coerceAtLeast(256f)) / 256f
        val rootScaleY = (region.regionSizeY.coerceAtLeast(256f)) / 256f
        val effectiveLod = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
        val terrainMaterialsAllowed = effectivePbrMaterialsEnabled()
        envPasses?.updateTerrain(
            session.heightmap,
            region.terrain,
            region.gridX,
            region.gridY,
            nowNanos,
            step = minTerrainStep,
            requestMaterial = if (terrainMaterialsAllowed) requestTerrainMaterial else null,
            peekMaterial = if (terrainMaterialsAllowed) peekTerrainMaterial else null,
            pbrEnabled = terrainPbrEnabled,
            textureCapabilityUrl = session.capabilities.value["GetTexture"],
            useTriplanar = terrainTriplanar,
            triplanarFadeStartMeters = triplanarFadeStart,
            triplanarFadeEndMeters = triplanarFadeEnd,
            maxChunksPerFrame = maxTerrainChunksPerFrame,
            camX = camPos[0],
            camY = camPos[1],
            camZ = camPos[2],
            effectiveLodFactor = effectiveLod,
            budgetTier = currentBudget.tier,
            minStep = minTerrainStep,
            rlvaCameraTextureOverride = rlvaCameraTextureOverride,
            offsetX = 0f,
            offsetY = 0f,
            scaleX = rootScaleX,
            scaleY = rootScaleY,
            neighbors = rootNeighbors,
        )
        envPasses?.updateNeighborTerrains(
            rootRegion = region,
            rootHeightmap = session.heightmap,
            worldRegions = session.worldRegions,
            nowNanos = nowNanos,
            camX = camPos[0],
            camY = camPos[1],
            camZ = camPos[2],
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            effectiveLodFactor = effectiveLod,
            budgetTier = currentBudget.tier,
            maxChunksPerFrame = maxTerrainChunksPerFrame,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = effectiveThermalThrottling,
            gpuOverloaded = framePacing.isGpuOverloaded,
            memoryTrimSuppressed = neighborTrimCooldown.isSuppressed(nowNanos),
        )
    }

    val frameAvatarQuality = resolveAvatarQualityPolicy()
    val frameIsolatedLocalId = renderDebugFilter.isolatedLocalId
    val frameAvatarVisibilityFilter = AvatarVisibilityFilter(
        renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
        friendAvatarIds = friendAvatarIds,
        maxAvatarDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
        isolatedLocalId = frameIsolatedLocalId,
        selfLocalId = selfAv?.localId,
        ownAvatarId = selfId,
    )
    val frameSkinDistances = if (!frozen) {
        resolveAvatarSkinDistances(
            avatarDrawDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
        )
    } else {
        null
    }
    if (frameSkinDistances != null) {
        val avatarPoseStartNs = System.nanoTime()
        val effectiveMaxArc = effectiveMaxAvatarComplexity()
        lastEffectiveMaxAvatarComplexity = effectiveMaxArc
        val crowdBudget = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            budget = currentBudget,
            userMaxNonImpostorAvatars = maxNonImpostorAvatars,
        )
        SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
            animatedIds = animatedDrawnIds,
            outRadii = animeshCullRadii,
            lookupDrawn = { drawn[it] },
            isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
            animeshRootIdOf = { d, localId -> d.animeshRootLocalId ?: localId },
            posedCullRadiusOf = { it.posedCullRadius },
        )
        avatarTracker.updatePoses(
            scene = session.scene,
            dt = simDt,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = activePose.eye,
            readyAttachmentIds = drawn.keys,
            readyAttachmentsVersion = readyAttachmentsVersion,
            materialVersion = materialFetcher?.completionVersion ?: 0L,
            baseColorResolver = ::resolveBaseColorNoFetch,
            pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
            triangleLookup = attachmentTriangleLookup,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            frustumCuller = frustumCuller,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = currentBudget.tier,
            maxSkinDistanceMeters = frameSkinDistances.activeDistanceMeters(
                gpuSkinningEnabled && useEs3Pipeline && glContext.supportsHardwareSkinning,
            ),
            nameLookup = attachmentNameLookup,
            effectiveMaxAvatarComplexity = effectiveMaxArc,
            faceCountLookup = attachmentFaceCountLookup,
            isRiggedLookup = attachmentIsRiggedLookup,
            maxNonImpostorAvatars = crowdBudget.maxNonImpostorAvatars,
            maxActiveWorldAnimesh = crowdBudget.maxActiveWorldAnimesh,
            exemptMaxAvatarComplexity = crowdBudget.exemptMaxAvatarComplexity,
            maxMorphedRemoteAvatars = crowdBudget.maxMorphedRemoteAvatars,
            avatarMorphMaxDistanceMeters = crowdBudget.avatarMorphMaxDistanceMeters,
            animeshCullRadiusLookup = if (animeshCullRadii.isEmpty()) null else animeshCullRadiusLookup,
            deviceTier = deviceTier,
            maxAvatarDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
            isolatedLocalId = frameIsolatedLocalId,
            avatarVisibilityFilter = frameAvatarVisibilityFilter,
        )
        frameAvatarSkinPhaseNs += (System.nanoTime() - avatarPoseStartNs).coerceAtLeast(0L)
    }

    val syncStartNs = System.nanoTime()
    val structuralVer = session.scene.structuralVersion
    val motionBatch = session.scene.drainMotionDirty(SceneStore.MotionConsumer.GLES)
    hudPass?.recordMotionDirty(motionBatch)
    waterPrimSyncCache.noteMotionDirty(motionBatch.localIds, motionBatch.overflowed)
    if (motionBatch.overflowed) {
        forceSync = true
        if (reflectionCulling.sunShadowCullingVolume != null) {
            sunShadowSceneMotionDirty = true
        }
        if (reflectionCulling.projectorShadowFrustums.isNotEmpty()) {
            projectorShadowSceneMotionDirty = true
        }
    }
    if (lastAppliedMaxBonesSupported >= 0 && shaders?.maxBonesForRiggedMesh() != lastAppliedMaxBonesSupported) {
        forceSync = true
    }
    val isMouselookNow = cameraRig.mode == CameraMode.MOUSELOOK
    mouselookSelfVisibilitySnapshot = MouselookSelfVisibilitySnapshot.resolve(
        scene = session.scene,
        isMouselook = isMouselookNow,
        visibility = renderDebugFilter.mouselookSelfVisibility,
        selfLocalId = selfAv?.localId,
        selfAvatarId = session.selfId,
        isHeadRiggedMesh = meshes::peekIsHeadRigged,
        previous = mouselookSelfVisibilitySnapshot,
    )
    val _ = hudControls.syncHudVisibilityIfChanged()
    if (isMouselookNow != lastSyncedMouselook &&
        renderDebugFilter.mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
    ) {
        forceSync = true
        retainedDrawCache.invalidate()
    }
    val effectiveLodFov = effectiveLodFovDegrees()
    if (fovLodSyncDebouncer.shouldTriggerSync(effectiveLodFov, nowNanos)) {
        forceSync = true
    }
    val jellyDollStateVer = avatarTracker.jellyDollStateVersion
    val meshDecodeVer = meshes.decodeCompletionVersion
    val materialVer = materialFetcher?.completionVersion ?: 0L
    val legacyMaterialVer = legacyMaterialFetcher?.completionVersion ?: 0L
    val anyPendingStreams = stats.meshesPending > 0 ||
        hasPendingDrawTextures ||
        hasPendingMaterialsInBuild ||
        hudPass?.hasPendingHudAssets == true
    val shouldRunSceneSync = shouldRunGlesSceneSync(
        forceSync = forceSync,
        cubemapNeedsSync = cubemapCapture.needsSceneSync(activeFrameCubemapToken),
        structuralVersion = structuralVer,
        lastStructuralVersion = lastStructuralVersion,
        jellyDollStateVersion = jellyDollStateVer,
        lastJellyDollStateVersion = lastJellyDollStateVersion,
        nowNanos = nowNanos,
        lastSyncNanos = lastSyncNanos,
        meshDecodeVersion = meshDecodeVer,
        lastMeshDecodeVersion = lastSyncedMeshDecodeVersion,
        materialVersion = materialVer,
        lastMaterialVersion = lastSyncedMaterialCompletionVersion,
        legacyMaterialVersion = legacyMaterialVer,
        lastLegacyMaterialVersion = lastSyncedLegacyMaterialCompletionVersion,
        anyPendingStreams = anyPendingStreams,
        gpuOverloaded = framePacing.isGpuOverloaded || currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaver = effectiveBatterySaver,
    )
    hudStreamPollAllowed = shouldRunSceneSync
    glesTraceSection("Linkpoint.SceneSync") {
        if (shouldRunSceneSync) {
            lastStructuralVersion = structuralVer
            lastJellyDollStateVersion = jellyDollStateVer
            lastSyncedMeshDecodeVersion = meshDecodeVer
            lastSyncedMaterialCompletionVersion = materialVer
            lastSyncedLegacyMaterialCompletionVersion = legacyMaterialVer
            lastSyncNanos = nowNanos
            forceSync = false
            fovLodSyncDebouncer.recordSynced(effectiveLodFov, nowNanos)
            syncSceneObjects(selfAv?.localId, nowNanos)
            if (!frozen) {
                val _ = patchActiveMovingTransforms(nowNanos)
            }
            val hudSyncStartNs = System.nanoTime()
            glesTraceSection("Linkpoint.HudSync") { updateWornHuds() }
            frameUiPhaseNs += (System.nanoTime() - hudSyncStartNs).coerceAtLeast(0L)
            syncWaterPrims(nowNanos / 1_000_000L)
            if (regionChanged) {
                evictInactiveCachesOnRegionChange()
            }
        } else {
            if (!frozen) {
                if (motionBatch.localIds.isNotEmpty()) {
                    val _ = patchMovedDrawnTransforms(motionBatch.localIds, nowNanos)
                }
                val _ = patchActiveMovingTransforms(nowNanos, skipIds = motionBatch.localIds)
            }
            scheduleBackgroundCullingIfStale(selfAv?.localId)
            if (!currentBudget.predictivePreloadsAllowed) {
                predictivePreloadCoordinator.clearAll()
            } else if (nowNanos - predictivePreloadCoordinator.lastScheduleNanos >= PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS) {
                textures?.let { schedulePredictiveTexturePreloadAsync(it, nowNanos) }
            }
        }
        if (regionChanged) {
            lastBudgetedLightCount = 0
            lastActiveProjectorCount = 0
        }
        val activeForward = (activePose.center - activePose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val lightNowNanos = if (frozen && lastSimFrameNanos != 0L) lastSimFrameNanos else nowNanos
        syncLights(
            eye = activePose.eye,
            cameraForward = activeForward,
            nowNanos = lightNowNanos,
            allowPendingProjectorRetry = shouldRunSceneSync,
        )
    }
    val glesLocalLightLum = if (currentAdaptiveExposure) {
        glesLocalLightsExposureLuminance(
            lights = activeLights,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            fwdX = pose.center.x - pose.eye.x,
            fwdY = pose.center.y - pose.eye.y,
            fwdZ = pose.center.z - pose.eye.z,
        )
    } else {
        0f
    }
    adaptiveExposureEv = updateGlesAdaptiveExposure(
        lighting = lighting,
        adaptiveExposure = adaptiveExposure,
        adaptiveExposureEnabled = currentAdaptiveExposure,
        dtSeconds = dt,
        sky = latestEnvSample.sky,
        look = currentLook,
        probeSh = null,
        localProbeAmbiance = localProbeAmbiance.currentAmbiance,
        localLightLuminance = glesLocalLightLum,
    )
    frameSyncPhaseNs += (System.nanoTime() - syncStartNs).coerceAtLeast(0L)

    if (frameSkinDistances != null) {
        val dynGeoStartNs = System.nanoTime()
        app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.AvatarSkin") {
            stepDynamicGeometry(
                dt = simDt,
                nowNanos = nowNanos,
                skinDistances = frameSkinDistances,
                maxAvatarDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
                isolatedLocalId = frameIsolatedLocalId,
            )
        }
        frameAvatarSkinPhaseNs += (System.nanoTime() - dynGeoStartNs).coerceAtLeast(0L)
        stepParticles(simDt)
    }
    val labelsStartNs = System.nanoTime()
    val labelEffectsBudget = resolveEffectsBudget()
    val labelFarPlane = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
        effectiveWorldDrawDistanceMeters = effectiveDrawDistanceMeters(),
        effectiveAvatarDrawDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
    )
    lastSelfAvatarLocalId = selfAv?.localId
    glesTraceSection("Linkpoint.ProjectedLabels") {
        projectedLabels.update(
            session = session,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = CAMERA_NEAR,
            farPlane = labelFarPlane,
            selfLocalId = selfAv?.localId,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = nowNanos,
            destroyed = destroyed,
            cubemapPoseOverride = cubemapPoseOverride,
            stereoPreviewEnabled = stereoPreviewEnabled,
            lastStereoEyes = lastStereoEyes,
            derenderedIds = assetBlacklist.objectAndAvatarIds,
            hudHoverLabelsProvider = {
                hudPass?.projectedHoverLabels(effectiveVisibleHudIds, ::hudTransformFor, viewportWidth, viewportHeight).orEmpty()
            },
            avatarPoseProvider = { avatarTracker.poseFor(it) },
            hideSelfAttachments = isMouselookNow && renderDebugFilter.hideSelfInMouselook,
            hideSelfHeadOnly = isMouselookNow &&
                renderDebugFilter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY,
            minUpdateIntervalNanos = labelEffectsBudget.worldLabelUpdateIntervalNs,
            maxLabels = labelEffectsBudget.maxVisibleWorldLabels,
            maxScriptErrorBadges = labelEffectsBudget.maxVisibleScriptErrorBadges,
            maxDistanceMeters = labelEffectsBudget.maxWorldLabelDistanceMeters,
            positionChangeThresholdPx = labelEffectsBudget.worldLabelPositionThresholdPx,
            mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
            avatarComplexityProvider = { avatarTracker.complexityReportForLocalId(it) },
            maxAvatarComplexity = effectiveMaxAvatarComplexity(),
            isRiggedProvider = pickingSupport::isRiggedMeshObject,
            riggedHalfExtentsProvider = pickingSupport::riggedHalfExtentsForObject,
            maxAvatarDistanceMeters = frameAvatarQuality.effectiveAvatarDrawDistanceMeters,
            isolatedLocalId = frameIsolatedLocalId,
            avatarVisibilityFilter = frameAvatarVisibilityFilter,
        )
        gizmoController.updateFrame(
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = CAMERA_NEAR,
            farPlane = effectiveDrawDistanceMeters(),
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = nowNanos,
            destroyed = destroyed,
            cubemapPoseOverride = cubemapPoseOverride,
            stereoPreviewEnabled = stereoPreviewEnabled,
            lastStereoEyes = lastStereoEyes,
        )
    }
    frameUiPhaseNs += (System.nanoTime() - labelsStartNs).coerceAtLeast(0L)
}

/**
 * Fast-path O(k) transform patch for objects that received texture-free `ObjectChange.Motion`
 * updates without bumping [SceneStore.structuralVersion]. Updates `d.tx` in place (shared with
 * cached [GlesDrawItem.modelMatrix]), requests an in-place transparent re-sort when a moved
 * object has transparent faces, and triggers a full [retainedDrawCache] invalidation only when
 * mesh LOD changes.
 */
internal fun GlesWorldRenderer.patchMovedDrawnTransforms(movedIds: LongArray, nowNanos: Long, skipIds: LongArray? = null): Boolean {
    var invalidateDrawCache = false
    var resortTransparentDrawCache = false
    var anyDrawnMoved = false
    val sunShadowVol = reflectionCulling.sunShadowCullingVolume
    val projectorFrustums = reflectionCulling.projectorShadowFrustums
    val effectiveLodFactor = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
    val lodFovDegrees = effectiveLodFovDegrees()
    val avatarQuality = resolveAvatarQualityPolicy()
    for (i in movedIds.indices) {
        val localId = movedIds[i]
        if (skipIds != null && skipIds.isNotEmpty() && localId in skipIds) continue
        val d = drawn[localId] ?: continue
        val o = session.scene.get(localId) ?: continue
        val prevPosX = d.worldCenterPos.x
        val prevPosY = d.worldCenterPos.y
        val prevPosZ = d.worldCenterPos.z
        val prevRad = d.worldHalfExtents.length().coerceAtLeast(0.5f)
        val ownerAv = d.ownerAvatarLocalId?.let { session.scene.get(it) }
        val attachRoot = if (ownerAv != null) session.scene.attachmentRoot(o) else null
        val rawWt = if (ownerAv != null && attachRoot != null) {
            session.scene.interpolatedWorldTransform(ownerAv, nowNanos)
        } else {
            session.scene.interpolatedWorldTransform(o, nowNanos)
        } ?: continue
        val wt = when {
            ownerAv != null && attachRoot != null -> avatarTracker.applySpatialOffset(
                avatarFullId = ownerAv.fullId,
                worldPos = rawWt.first,
                worldRot = rawWt.second,
                isSelf = ownerAv.fullId != null && ownerAv.fullId == session.selfId,
            )

            o.isAvatar -> avatarTracker.applySpatialOffset(
                avatarFullId = o.fullId,
                worldPos = rawWt.first,
                worldRot = rawWt.second,
                isSelf = o.fullId != null && o.fullId == session.selfId,
            )

            else -> rawWt
        }
        updateObjectTransform(d, o, wt.first, wt.second, ownerAv, attachRoot, nowNanos = nowNanos)
        anyDrawnMoved = true
        val nextRad = d.worldHalfExtents.length().coerceAtLeast(0.5f)
        if (!sunShadowSceneMotionDirty && sunShadowVol != null) {
            if (glesObjectIntersectsSunShadowVolume(prevPosX, prevPosY, prevPosZ, prevRad, sunShadowVol) ||
                glesObjectIntersectsSunShadowVolume(d.worldCenterPos.x, d.worldCenterPos.y, d.worldCenterPos.z, nextRad, sunShadowVol)
            ) {
                sunShadowSceneMotionDirty = true
            }
        }
        if (!projectorShadowSceneMotionDirty && projectorFrustums.isNotEmpty()) {
            if (glesObjectIntersectsAnyProjectorShadow(prevPosX, prevPosY, prevPosZ, prevRad, projectorFrustums) ||
                glesObjectIntersectsAnyProjectorShadow(d.worldCenterPos.x, d.worldCenterPos.y, d.worldCenterPos.z, nextRad, projectorFrustums)
            ) {
                projectorShadowSceneMotionDirty = true
            }
        }
        if (d.hasTransparentFace) {
            resortTransparentDrawCache = true
        }
        if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode)) && d.meshLod != null) {
            val dx = wt.first.x - camPos[0]
            val dy = wt.first.y - camPos[1]
            val dz = wt.first.z - camPos[2]
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            val rawRad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
            val rad = if (ownerAv != null) maxOf(rawRad, AVATAR_ATTACHMENT_MIN_RADIUS) else rawRad
            val objectLodFactor = if (ownerAv != null) avatarQuality.effectiveAvatarLodFactor else effectiveLodFactor
            val desiredLod = MeshLod.selectLodName(
                dist,
                rad,
                objectLodFactor,
                currentLod = d.meshLod,
                fovDegrees = lodFovDegrees,
            )
            if (desiredLod != d.meshLod) {
                forceSync = true
                invalidateDrawCache = true
            }
        }
    }
    if (invalidateDrawCache) {
        retainedDrawCache.invalidate()
    } else if (resortTransparentDrawCache) {
        retainedDrawCache.invalidateTransparentSort()
    }
    return anyDrawnMoved
}

internal fun GlesWorldRenderer.patchActiveMovingTransforms(nowNanos: Long, skipIds: LongArray? = null): Boolean {
    val activeIds = session.scene.activeMovingLocalIds(nowNanos)
    if (activeIds.isNotEmpty()) {
        return patchMovedDrawnTransforms(activeIds, nowNanos, skipIds = skipIds)
    }
    return false
}

internal fun GlesWorldRenderer.currentGraphicsPreset(): GraphicsPreset = GraphicsPreset.byLevel(basePresetLevel)

internal fun GlesWorldRenderer.syncAnisotropy(tex: GlesTextureCache) {
    val powerState = displayPowerMonitor.telemetry.value.powerState
    val targetAnisotropy = WorldRenderOptimization.resolveAnisotropyLevel(
        requestedAnisotropyLevel = anisotropyLevel,
        batterySaverEnabled = effectiveBatterySaver,
        thermalTier = powerState.thermalTier,
        thermalThrottling = powerState.thermalThrottling,
        deviceTier = deviceTier,
        conserveMode = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        gpuOverloaded = framePacing.isGpuOverloaded,
    )
    val _ = tex.setAnisotropy(targetAnisotropy)
    val _ = legacyBumpCache.setAnisotropy(targetAnisotropy)
    val _ = splitSpecularGpuCache.setAnisotropy(targetAnisotropy)
    val _ = splitTransmissionThicknessGpuCache.setAnisotropy(targetAnisotropy)
    val _ = splitClearcoatGpuCache.setAnisotropy(targetAnisotropy)
    val _ = splitSheenGpuCache.setAnisotropy(targetAnisotropy)
    val _ = envPasses?.setAnisotropy(targetAnisotropy)
}

internal fun GlesWorldRenderer.resolveEffectsBudget(): ResolvedEffectsBudget = SharedEffectsBudgetResolver.resolve(
    preset = currentGraphicsPreset(),
    deviceTier = deviceTier,
    drawDistanceMeters = drawDistanceMeters,
    governorBudget = currentBudget,
    batterySaverEnabled = effectiveBatterySaver,
    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
    baseWeatherShelterCheckIntervalNs = WEATHER_SHELTER_CHECK_INTERVAL_NS,
    effectsBudgetTier = effectsBudgetTier,
    userMaxLocalLights = maxLocalLights,
)

internal fun GlesWorldRenderer.evaluateWeatherForFrame(
    cameraEye: Vec3,
    waterHeight: Float,
    nowNanos: Long,
    timeSeconds: Float,
): WeatherFrame {
    val effectsBudget = resolveEffectsBudget()
    val wSettings = weatherSettings
    val effectiveFilter =
        resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
    val allowWeatherEffects = effectiveFilter.showSky &&
        !cinematicLook.studioBackdrop.overridesWorldSky &&
        effectsBudget.allowWeather
    val weatherActiveSetting = allowWeatherEffects &&
        wSettings.precipitationKind != PrecipitationKind.NONE &&
        wSettings.intensity > 0.01f
    if (weatherActiveSetting &&
        effectsBudget.allowWeatherShelterQuery &&
        wSettings.shelterCullingEnabled &&
        nowNanos - lastWeatherShelterCheckNs > effectsBudget.weatherShelterCheckIntervalNs
    ) {
        lastWeatherShelterCheckNs = nowNanos
        val nearbyForShelter = ArrayList<SimObject>(64)
        session.scene.queryVisibleWorldObjects(
            camX = cameraEye.x,
            camY = cameraEye.y,
            camZ = cameraEye.z,
            maxDistanceMeters = 36f,
            culler = null,
            outObjects = nearbyForShelter,
        )
        cachedWeatherSheltered = WeatherEngine.isCameraSheltered(cameraEye, nearbyForShelter, waterHeight)
    } else if (!weatherActiveSetting || !effectsBudget.allowWeatherShelterQuery || !wSettings.shelterCullingEnabled) {
        cachedWeatherSheltered = false
    }
    val weatherFrame =
        WeatherEngine.evaluate(
            settings = wSettings,
            cameraEye = cameraEye,
            waterHeight = waterHeight,
            timeSeconds = timeSeconds,
            overheadRoofDetected = cachedWeatherSheltered,
        )
    latestWeatherFrame = weatherFrame
    val lightningFlash = if (allowWeatherEffects) weatherFrame.lightningFlashIntensity else 0f
    modulateSunLightForLightning(baseSunLightColor, lightningFlash, modulatedSunLightColor)
    lighting.lightColor = modulatedSunLightColor
    return weatherFrame
}

internal fun GlesWorldRenderer.scheduleBackgroundCullingIfStale(selfLocalId: Long?) {
    if (destroyed) return
    val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
        cubemapOverride = activeFrameCubemapToken.pose,
        monoPose = lastCameraPose,
        monoCamPos = Vec3(camPos[0], camPos[1], camPos[2]),
        stereoEyes = lastStereoEyes,
        stereoPreviewEnabled = stereoPreviewEnabled,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        fovDegrees = fovDegrees,
    )
    if (cullingParams.bypassBackgroundPrepCache) return
    val filter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfLocalId)
    val avatarQuality = resolveAvatarQualityPolicy()
    bgPrepWorker.scheduleIfStale(
        cullingParams = cullingParams,
        scene = session.scene,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        culler = frustumCuller,
        filter = filter,
        selfLocalId = selfLocalId,
        isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
        waterHiddenLocalIds = waterHiddenLocalIds,
        isAvatarJellyDolled = avatarTracker::isJellyDolled,
        derenderedIds = assetBlacklist.objectAndAvatarIds,
        selfAvatarId = session.selfId,
        blacklistVersion = blacklistVersion.get(),
        minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
            deviceTier = deviceTier,
            thermalTier = framePacing.appliedThermalTier,
            batterySaverEnabled = effectiveBatterySaver,
        ),
        exemptLocalIds = selectedLocalIds,
        priorVisibleLocalIds = lastVisibleCandidateIds,
        meshDecodeVersion = meshes.decodeCompletionVersion,
        isHeadRiggedMesh = meshes::peekIsHeadRigged,
        jellyDollStateVersion = avatarTracker.jellyDollStateVersion,
        crowdBudget = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            budget = currentBudget,
            userMaxNonImpostorAvatars = maxNonImpostorAvatars,
        ),
        maxDrawnObjects = effectiveMaxDrawnObjects(),
        reflectionCuller = reflectionCulling.reflectionFrustumCuller,
        waterHeight = session.region.value?.waterHeight ?: lighting.waterHeight,
        localProbeVolume = reflectionCulling.localProbeCullingVolume,
        planarMirrorCuller = reflectionCulling.planarMirrorFrustumCuller,
        planarMirrorLocalId = reflectionCulling.activePlanarMirror?.localId,
        sunShadowVolume = reflectionCulling.sunShadowCullingVolume,
        projectorShadowFrustums = reflectionCulling.projectorShadowFrustums,
        occlusionConfig = buildOcclusionConfig(
            filter = filter,
            thermalTier = framePacing.appliedThermalTier,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
        ),
        friendAvatarIds = friendAvatarIds,
        friendIdsVersion = friendIdsVersion.get(),
        maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
        maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
        isRiggedMesh = meshes::peekIsRigged,
        alwaysShowFriends = avatarTracker.alwaysShowFriends,
        avatarOverrides = avatarTracker.avatarOverrides,
        avatarOverridesVersion = avatarTracker.avatarOverridesVersion,
    )
}

internal fun GlesWorldRenderer.syncSceneObjects(
    selfLocalId: Long?,
    nowNanos: Long,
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
    val cullingPose = activeCubemapPose ?: if (stereoPreviewEnabled && viewportWidth >= 2) {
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
    val vpHeight = cullingParams.viewportHeightPx
    val currentFov = cullingParams.fovYDegrees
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
    val culling =
        (
            if (cullingParams.bypassBackgroundPrepCache) {
                null
            } else {
                bgPrepWorker.peekIfFresh(
                    sceneVersion = sceneVersion,
                    camPos = camVec,
                    drawDistanceMeters = drawDist,
                    isMouselook = isMouselook,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = blVer,
                    camForward = camForward,
                    minScreenSizePx = minScreenSizePx,
                    viewportHeightPx = vpHeight,
                    fovYDegrees = currentFov,
                    exemptLocalIds = exemptIds,
                    meshDecodeVersion = meshDecodeVer,
                    jellyDollStateVersion = jellyStateVer,
                    cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                    maxDrawnObjects = maxObjects,
                    minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
                    reflectionEnabled = reflCuller != null,
                    waterHeight = reflWaterHeight,
                    localProbeLocalId = localProbeVol?.probeLocalId,
                    planarMirrorLocalId = mirrorLocalId,
                    friendIdsVersion = friendIdsVersion.get(),
                    maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
                    maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
                    alwaysShowFriends = avatarTracker.alwaysShowFriends,
                    avatarOverridesVersion = avatarOverridesVer,
                    occlusionEnabled = occlusionEnabled,
                    sunShadowVolume = sunShadowVol,
                    projectorShadowFrustums = projectorFrustums,
                )
            }
            ) ?: SharedSceneCuller.collectCandidates(
            scene = session.scene,
            camX = camVec.x,
            camY = camVec.y,
            camZ = camVec.z,
            drawDistanceMeters = drawDist,
            culler = culler,
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = isMouselook,
            waterHiddenLocalIds = waterHiddenLocalIds,
            isJellyDolled = avatarTracker::isJellyDolled,
            derenderedIds = derenderedIds,
            selfAvatarId = selfUuid,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = vpHeight,
            fovYDegrees = currentFov,
            exemptLocalIds = exemptIds,
            priorVisibleLocalIds = lastVisibleCandidateIds,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
            reflectionCuller = reflCuller,
            mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
            localProbeVolume = localProbeVol,
            planarMirrorCuller = mirrorCuller,
            sunShadowVolume = sunShadowVol,
            projectorShadowFrustums = projectorFrustums,
            scratch = sceneCullerScratch,
            occlusionConfig = buildOcclusionConfig(
                filter = filter,
                thermalTier = framePacing.appliedThermalTier,
                batterySaverEnabled = effectiveBatterySaver,
                budgetTier = budget.tier,
            ),
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
            maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
            isRiggedMesh = meshes::peekIsRigged,
            alwaysShowFriends = avatarTracker.alwaysShowFriends,
            avatarOverrides = avatarTracker.avatarOverrides,
        )
    cubemapCapture.markSceneSynced(activeFrameCubemapToken)
    val candidates = culling.candidates
    val occludedLocalIds = culling.occludedLocalIds
    val occludedCount = culling.occludedCount
    lastVisibleCandidateIds.clear()
    for (c in candidates) {
        lastVisibleCandidateIds += c.obj.localId
    }
    val secondaryBudget = if (reflCuller != null || localProbeVol != null || mirrorCuller != null) {
        SharedSceneCuller.DEFAULT_MAX_SECONDARY_REFLECTION_OBJECTS
    } else {
        0
    }
    val shadowBudget =
        when {
            sunShadowVol != null -> reflectionCulling.sunShadowMaxCasters
            projectorFrustums.isNotEmpty() -> SharedSceneCuller.DEFAULT_MAX_SHADOW_ONLY_OBJECTS
            else -> 0
        }
    val budgetedCandidates = SharedSceneCuller.selectDrawBudgetCandidates(
        candidates = candidates,
        maxDrawnObjects = maxObjects,
        minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
        maxSecondaryReflectionObjects = secondaryBudget,
        maxShadowOnlyObjects = shadowBudget,
    )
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

    val totalKeepLimit = maxObjects + secondaryBudget + shadowBudget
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
