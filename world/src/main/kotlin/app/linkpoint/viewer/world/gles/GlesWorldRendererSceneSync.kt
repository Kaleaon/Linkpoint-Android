package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.TextureSlot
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
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldLightResolver
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

internal fun GlesWorldRenderer.updateSceneAndCamera(
    dt: Float,
    nowNanos: Long,
) {
    val regionHandle = session.region.value?.handle ?: 0L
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
    val currentPhototoolsExposureOverride = CinematicLook.hasPhototoolsExposureOverride(currentLook)
    val envSynced =
        nowNanos - lastEnvSyncNanos > 500_000_000L ||
            currentBounceLevel != lastSyncedBounceLightLevel ||
            currentAdaptiveExposure != lastSyncedAdaptiveExposureEnabled ||
            currentPhototoolsExposureOverride != lastSyncedPhototoolsExposureOverride
    if (envSynced) {
        val interiorDt = if (lastInteriorSyncNanos == 0L) {
            1f
        } else {
            ((nowNanos - lastInteriorSyncNanos) / 1e9).toFloat()
        }
        lastEnvSyncNanos = nowNanos
        lastInteriorSyncNanos = nowNanos
        lastSyncedBounceLightLevel = currentBounceLevel
        lastSyncedAdaptiveExposureEnabled = currentAdaptiveExposure
        lastSyncedPhototoolsExposureOverride = currentPhototoolsExposureOverride
        latestEnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
        envPasses?.updateEnvironment(latestEnvSample, waterHeight, camPos, lighting)
        lighting.lightColor.copyInto(baseSunLightColor, destinationOffset = 0, startIndex = 0, endIndex = 3)
        adaptiveExposureEv = syncGlesInteriorLighting(
            lighting = lighting,
            bounceLight = bounceLight,
            adaptiveExposure = adaptiveExposure,
            bounceLightLevel = currentBounceLevel,
            adaptiveExposureEnabled = currentAdaptiveExposure,
            dtSeconds = interiorDt,
            sky = latestEnvSample.sky,
            look = currentLook,
        )
    }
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
            pbrMaterialsEnabled = pbrMaterialsEnabled,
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
        val effectiveLod = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier)
        envPasses?.updateTerrain(
            session.heightmap,
            region.terrain,
            region.gridX,
            region.gridY,
            nowNanos,
            step = minTerrainStep,
            requestMaterial = if (pbrMaterialsEnabled) requestTerrainMaterial else null,
            peekMaterial = if (pbrMaterialsEnabled) peekTerrainMaterial else null,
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
        sunShadowSceneMotionDirty = true
        projectorShadowSceneMotionDirty = true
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
    val jellyDollStateVer = avatarTracker.jellyDollStateVersion
    val shouldRunSceneSync = shouldRunGlesSceneSync(
        forceSync = forceSync,
        cubemapNeedsSync = cubemapCapture.needsSceneSync(activeFrameCubemapToken),
        structuralVersion = structuralVer,
        lastStructuralVersion = lastStructuralVersion,
        jellyDollStateVersion = jellyDollStateVer,
        lastJellyDollStateVersion = lastJellyDollStateVersion,
        nowNanos = nowNanos,
        lastSyncNanos = lastSyncNanos,
    )
    hudStreamPollAllowed = shouldRunSceneSync
    glesTraceSection("Linkpoint.SceneSync") {
        if (shouldRunSceneSync) {
            lastStructuralVersion = structuralVer
            lastJellyDollStateVersion = jellyDollStateVer
            lastSyncNanos = nowNanos
            forceSync = false
            syncSceneObjects(selfAv?.localId, nowNanos)
            if (!frozen && patchActiveMovingTransforms(nowNanos)) {
                sunShadowSceneMotionDirty = true
                projectorShadowSceneMotionDirty = true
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
                    if (patchMovedDrawnTransforms(motionBatch.localIds, nowNanos)) {
                        sunShadowSceneMotionDirty = true
                        projectorShadowSceneMotionDirty = true
                    }
                }
                if (patchActiveMovingTransforms(nowNanos, skipIds = motionBatch.localIds)) {
                    sunShadowSceneMotionDirty = true
                    projectorShadowSceneMotionDirty = true
                }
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
    val effectiveLodFactor = (lodFactor * currentBudget.lodScaleMultiplier).coerceAtLeast(0.25f)
    val avatarQuality = resolveAvatarQualityPolicy()
    for (i in movedIds.indices) {
        val localId = movedIds[i]
        if (skipIds != null && skipIds.isNotEmpty() && localId in skipIds) continue
        val d = drawn[localId] ?: continue
        val o = session.scene.get(localId) ?: continue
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
            val desiredLod = MeshLod.selectLodName(dist, rad, objectLodFactor, currentLod = d.meshLod)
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
                bgPrepWorker.consumeIfFresh(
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
    val budgetedCandidates = SharedSceneCuller.selectDrawBudgetCandidates(
        candidates = candidates,
        maxDrawnObjects = maxObjects,
        minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
        maxSecondaryReflectionObjects = secondaryBudget,
    )
    reflectionCulling.recordReflectionOnlyCandidates(budgetedCandidates)
    val avatarsCount = culling.avatarsCount
    val attachmentsCount = culling.attachmentsCount
    val culled = culling.culledCount
    var meshesPending = 0
    var meshesFailed = 0
    var drawSetMutated = false

    var created = 0
    var gpuSkinnedCount = 0
    pendingRiggedAttachmentOwners.clear()
    val maxBonesSupported = shaders?.maxBonesForRiggedMesh() ?: GlesShaderCatalog.MAX_GPU_BONES_ES2
    lastAppliedMaxBonesSupported = maxBonesSupported
    val canGpuSkin = gpuSkinningEnabled && useEs3Pipeline && glContext.supportsHardwareSkinning
    val effectiveLodFactor = (lodFactor * budget.lodScaleMultiplier).coerceAtLeast(0.25f)

    val totalKeepLimit = maxObjects + secondaryBudget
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
                MeshLod.selectLodName(dist, rad, objectLodFactor, currentLod = drawn[o.localId]?.meshLod)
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
                        touchDrawnTextures(old)
                        old.destroy()
                        dynamicDrawnIndex.remove(o.localId)
                    }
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
        val hideByOcclusion = localId !in keep && occludedLocalIds.isNotEmpty() && localId in occludedLocalIds
        if (!hideByOcclusion) {
            d.occludedFramesRetained = 0
        }
        if (d.hiddenByOcclusion != hideByOcclusion) {
            if (!hideByOcclusion && d.baseFlexMesh != null) {
                d.needsFlexiResync = true
            }
            d.hiddenByOcclusion = hideByOcclusion
            drawSetMutated = true
        }
    }
    avatarRevealCoordinator.pruneAbsent(drawn.keys)
    if (drawSetMutated) {
        retainedDrawCache.invalidate()
        sunShadowSceneMotionDirty = true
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
    val maxLights = resolveGlesMaxPointLights(
        maxGlesLocalLights = effectsBudget.maxGlesLocalLights,
        isEs3 = useEs3Pipeline,
        deviceTier = deviceTier,
    )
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
    var dynamicLightRevision = SharedWorldLightResolver.computeDynamicLightRevision(
        scene = session.scene,
        poseCoordinator = avatarTracker,
        nowNanos = nowNanos,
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
            maxLocalLights = maxLights,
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
    // thermal cap). Prioritizes Key, Rim, then Fill when maxLights < 3, and
    // emits nothing (and claims no thermal cap) when maxLights == 0.
    val studioPartition = if (maxLights > 0) {
        app.linkpoint.viewer.world.shared.SharedStudioLightBudgetPartitioner.partition(
            resolvedStudioLights = StudioLight.resolveAll(
                state = studioState,
                eye = pose.eye,
                target = pose.center,
                up = pose.up,
                thermalThrottling = thermalThrottling,
            ),
            maxLocalLights = maxLights,
        )
    } else {
        app.linkpoint.viewer.world.shared.StudioLightBudgetPartition.EMPTY
    }
    val resolvedStudioLights = studioPartition.keptStudioLights
    _studioLightThermalCapActive.value = resolvedStudioLights.any { it.thermallyCapped }
    val texCache = textures
    val resolvedProjectors =
        resolveGlesSpotProjectors(
            entries = entries,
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
            maxLights = studioPartition.remainingWorldLocalLights,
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
        maxLights = maxLights,
    )
    val _ = packGlesPointLightUniforms(
        lights = activeLights,
        posRangeOut = lightPosRangeBuf,
        colorFalloffOut = lightColorIntBuf,
        maxLights = maxLights,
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
        maxLocalLights = maxLights,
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
        lodFactor = lodFactor,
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
    )
    if (particleBatches.isNotEmpty) {
        sharedPool.pumpAsyncStreams(textureFetcher)
        textures?.drainPriorityQueueAndCollectUploaded(maxItems = 4)
    }
    stats = stats.copy(particles = result.totalSprites)
}

internal const val GLES_SCENE_SYNC_INTERVAL_NANOS: Long = 200_000_000L

internal fun shouldRunGlesSceneSync(
    forceSync: Boolean,
    cubemapNeedsSync: Boolean,
    structuralVersion: Long,
    lastStructuralVersion: Long,
    jellyDollStateVersion: Long,
    lastJellyDollStateVersion: Long,
    nowNanos: Long,
    lastSyncNanos: Long,
    syncIntervalNanos: Long = GLES_SCENE_SYNC_INTERVAL_NANOS,
): Boolean = forceSync ||
    cubemapNeedsSync ||
    structuralVersion != lastStructuralVersion ||
    jellyDollStateVersion != lastJellyDollStateVersion ||
    nowNanos - lastSyncNanos > syncIntervalNanos

internal fun shouldRetainMouselookHeadForReflections(
    isMouselook: Boolean,
    mouselookSelfVisibility: MouselookSelfVisibility,
    isolatedLocalId: Long?,
    hasAnyActiveReflectionPass: Boolean,
): Boolean = isMouselook &&
    mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
    isolatedLocalId == null &&
    hasAnyActiveReflectionPass

internal fun GlesWorldRenderer.syncRetainedDrawCacheRenderFlags() {
    val currentHighlightTransparent = renderDebugFilter.highlightTransparent
    if (currentHighlightTransparent != lastHighlightTransparent) {
        lastHighlightTransparent = currentHighlightTransparent
        retainedDrawCache.invalidate()
    }
    val currentSecondaryMapsAllowed = currentBudget.allowSecondaryMaterialMaps
    if (currentSecondaryMapsAllowed != lastSecondaryMapsAllowed) {
        lastSecondaryMapsAllowed = currentSecondaryMapsAllowed
        retainedDrawCache.invalidate()
    }
    val currentPbrMaterialsEnabled = pbrMaterialsEnabled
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
