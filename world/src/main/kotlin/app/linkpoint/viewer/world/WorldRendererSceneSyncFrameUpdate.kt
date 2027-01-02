package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.core.env.UnderwaterCaustics
import app.linkpoint.core.env.UnderwaterCausticsConfig
import app.linkpoint.core.env.UnderwaterCausticsPolicy
import app.linkpoint.core.env.WaterRipplePolicy
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_ATTACHMENT_MIN_RADIUS
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.SUN_INTENSITY
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SecondaryPassVisibilityVolumes
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

internal fun WorldRendererSceneSyncDelegate.buildOcclusionConfig(
    filter: RenderDebugFilter,
    thermalTier: ThermalHeadroomTier = host.appliedThermalTier,
    batterySaverEnabled: Boolean = host.effectiveBatterySaver,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = host.currentBudget.tier,
): OcclusionCullingConfig? = WorldRendererSceneSyncDelegate.buildOcclusionConfig(
    deviceTier = host.deviceTier,
    filter = filter,
    viewProjValid = occlusionViewProjValid,
    viewProj = occlusionViewProj,
    pbrAlphaModeForFace = occlusionPbrAlphaResolver,
    textureHasAlpha = occlusionTextureHasAlphaResolver,
    meshOccluderProxyBox = occlusionMeshProxyBoxResolver,
    heightmapSnapshot = if (filter.showTerrain) snapshotHeightmapForFoliage() else null,
    thermalTier = thermalTier,
    batterySaverEnabled = batterySaverEnabled,
    budgetTier = budgetTier,
)

internal fun WorldRendererSceneSyncDelegate.updateImpl(
    dt: Float,
    now: Long,
    activeWidth: Int = host.viewportWidth,
    activeHeight: Int = host.viewportHeight,
    activeAspect: Double = host.aspect,
) {
    with(host) {
        val activeRegionHandle = session.region.value?.handle ?: 0L
        if (activeRegionHandle != lastFreezeRegionHandle) {
            val previousFreezeRegion = lastFreezeRegionHandle
            lastFreezeRegionHandle = activeRegionHandle
            if (previousFreezeRegion != 0L) {
                cameraRig.resetMotionDamping()
                if (freezeFrameEnabled) {
                    freezeFrameEnabled = false
                }
            }
        }
        val frozen = freezeFrameEnabled
        if (freezeFrameClock.consumeResumeEdge(frozen)) {
            forceSync = true
        }
        val simDt = freezeFrameClock.advance(dt, frozen)
        val own = resolveLiveSelfAvatar(session.scene, session.selfId)
        ownLocalId = own?.localId
        val ownTransform = own?.let { session.scene.interpolatedWorldTransform(it, now) }
        val ownPos = ownTransform?.first
        val rp = session.agentPosition.value
        if (!frozen) {
            if (ownPos != null) {
                targetX = ownPos.x
                targetY = ownPos.y
                targetZ = ownPos.z
            } else if (rp != null) {
                targetX = rp.x
                targetY = rp.y
                targetZ = rp.z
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
        if (nextCamAvDist != rlvaMaxAvatarDistanceMeters) {
            rlvaMaxAvatarDistanceMeters = nextCamAvDist
            forceSync = true
        }
        if (nextCamTextures != rlvaCameraTextureOverride) {
            rlvaCameraTextureOverride = nextCamTextures
            staticInstancePool.destroyAll()
            forceSync = true
        }
        val seatTransform = cameraRig.updateSitFrame(
            scene = session.scene,
            fallbackParentLocalId = own?.parentId ?: 0L,
            nowNanos = now,
        )
        cameraRig.updateSeatedAvatarRotation(if (seatTransform != null) ownTransform?.second else null)
        cameraRig.updateFocusTargetPosition(session.scene, now)
        val avatarPos = Vec3(targetX, targetY, targetZ)
        val eyeHeight = avatarRenderer.eyeOffsetZ(own, session.scene, session.isSeated.value)
        lastAvatarEyeHeight = eyeHeight
        lastAvatarHeadWorld = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + eyeHeight)
        val avatarHeadingRad = if (seatTransform != null) {
            CameraRig.yawFromRotation(ownTransform?.second ?: seatTransform.second, session.bodyYawRadians)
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
        val pose = cameraRig.resolveMono(
            avatarPos = avatarPos,
            avatarEyeHeight = eyeHeight,
            dtSeconds = dt,
            terrainHeightAt = terrainHeightSampler,
        )
        lastCameraPose = pose
        onCameraPoseUpdated?.invoke(pose)
        onSpatialPoseUpdated?.invoke(pose, avatarPos)
        camPos[0] = pose.eye.x
        camPos[1] = pose.eye.y
        camPos[2] = pose.eye.z
        camera.lookAt(
            pose.eye.x.toDouble(), pose.eye.y.toDouble(), pose.eye.z.toDouble(),
            pose.center.x.toDouble(), pose.center.y.toDouble(), pose.center.z.toDouble(),
            pose.up.x.toDouble(), pose.up.y.toDouble(), pose.up.z.toDouble(),
        )
        val avatarFootPos = ArCoreCoordinateBridge.resolveAvatarFootPosition(avatarPos)
        syncArCorePassthroughFrame(dt = dt, avatarFootPos = avatarFootPos)
        val effectiveDrawDist = effectiveDrawDistanceMeters()
        val frustumFarDist = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
            effectiveWorldDrawDistanceMeters = effectiveDrawDist,
            effectiveAvatarDrawDistanceMeters = resolveAvatarQualityPolicy().effectiveAvatarDrawDistanceMeters,
            marginMeters = 32f,
        )
        val cullFovDegrees = (fovDegrees + 8f).coerceAtMost(165f)
        val activeCubemapPose = activeFrameCubemapToken.pose
        val stereoPreviewActive = activeCubemapPose == null && activeFrameEffectiveStereoActive
        frustumCuller = if (activeCubemapPose != null) {
            occlusionViewProjValid = false
            CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                cubemapPose = activeCubemapPose,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        } else if (stereoPreviewActive) {
            occlusionViewProjValid = false
            val stereoAspect = resolveActiveStereoAspect(activeWidth, activeHeight)
            val (leftEye, rightEye) = cameraRig.resolveStereoEyes(
                avatarPos,
                avatarEyeHeight = lastAvatarEyeHeight,
                headTrackingPaused = stereoHeadTrackingPaused,
            )
            lastStereoEyes = leftEye to rightEye
            FrustumCuller.fromStereoEyes(
                leftEye = leftEye.copy(fovYDegrees = cullFovDegrees),
                rightEye = rightEye.copy(fovYDegrees = cullFovDegrees),
                stereoAspect = stereoAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        } else {
            val safeAspect = resolveSafeViewportAspect(activeAspect)
            occlusionViewProjValid = OcclusionViewProj.buildFromCamera(
                pose = pose,
                aspect = safeAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
                outMatrix = occlusionViewProj,
            )
            FrustumCuller.fromCamera(
                pose = pose.copy(fovYDegrees = cullFovDegrees),
                aspect = safeAspect,
                near = CAMERA_NEAR,
                far = frustumFarDist,
            )
        }
        ReflectionProbeEvaluator.selectActiveProbesInto(
            scene = session.scene,
            camX = camPos[0],
            camY = camPos[1],
            camZ = camPos[2],
            out = activeProbeSelectionScratch,
            maxCount = LocalProbeCapturePass.MAX_CACHED_PROBES,
            includeMirrors = false,
            previousCameraProbeLocalId = enclosingLocalProbeObj?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
            maxDistanceMeters = effectiveDrawDist,
            culler = frustumCuller,
        )
        enclosingLocalProbeObj = activeProbeSelectionScratch.enclosingProbe
        activeLocalProbes = activeProbeSelectionScratch.activeProbes
        if (activeBoxProbeSetTracker.updateFromActiveProbes(activeLocalProbes)) {
            forceSync = true
        }
        collectSecondaryPassVisibilityVolumes(
            pose = pose,
            cullFovDegrees = cullFovDegrees,
            effectiveDrawDist = effectiveDrawDist,
            includeMonoPasses = activeCubemapPose == null && !stereoPreviewActive,
            activeAspect = activeAspect,
        )
        drainPendingDeviceTier()
        syncDynamicResolution()

        gpuTextures.beginFrame(currentBudget)
        drainPendingTrim(nowNanos = now)
        drainPendingBudget()
        drainPendingGpuCacheFlush()
        applyReadyReflections()
        val uploadedInUpdate = gpuTextures.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
        if (uploadedInUpdate.isNotEmpty()) {
            val invalidatedStatic = preparedStaticCandidateCache.markDirtyForTextures(uploadedInUpdate)
            if (TextureUploadPropagationPolicy.shouldForceSyncAfterFrameUpdateUpload(
                    invalidatedStaticCandidates = invalidatedStatic,
                    hasStaticBatchTexture = { staticInstancePool.hasAnyTexture(uploadedInUpdate) },
                )
            ) {
                forceSync = true
            }
        }
        gpuTextures.pruneMediaTextures(System.currentTimeMillis())
        var mediaFrameCreated = false
        for (event in session.drainMediaFrames()) {
            try {
                val impl = session.mediaImplFor(event.objectId, event.faceIndex) ?: continue
                if (gpuTextures.updateMediaFrame(impl.mediaTextureId, event.frame, impl.backgroundColorArgb, impl.needsNewTexture)) {
                    session.markMediaTextureCreated(event.objectId, event.faceIndex)
                    mediaFrameCreated = true
                }
            } finally {
                event.frame.release()
            }
        }
        val changedParcelMediaIds = HashSet<UUID>()
        for (evictId in session.drainParcelVideoEvictions()) {
            if (gpuTextures.evictMedia(evictId)) {
                val _ = changedParcelMediaIds.add(evictId)
            }
        }
        for (event in session.drainParcelVideoFrames()) {
            try {
                val wasResident = gpuTextures.hasResidentMedia(event.mediaId)
                if (gpuTextures.updateMediaFrame(
                        event.mediaId,
                        event.frame,
                        event.backgroundColorArgb,
                        event.clearFirst,
                    )
                ) {
                    if (!wasResident || event.clearFirst) {
                        val _ = changedParcelMediaIds.add(event.mediaId)
                    }
                }
            } finally {
                event.frame.release()
            }
        }
        if (changedParcelMediaIds.isNotEmpty()) {
            val _ = preparedStaticCandidateCache.markDirtyForTextures(changedParcelMediaIds)
            mediaFrameCreated = true
        }
        if (mediaFrameCreated) {
            forceSync = true
        }
        val isMouselookNow = cameraRig.mode == CameraMode.MOUSELOOK
        mouselookSelfVisibilitySnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = session.scene,
            isMouselook = isMouselookNow,
            visibility = renderDebugFilter.mouselookSelfVisibility,
            selfLocalId = ownLocalId,
            selfAvatarId = session.selfId,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            previous = mouselookSelfVisibilitySnapshot,
        )
        val _ = hudControls.syncHudVisibilityIfChanged()
        if (isMouselookNow != lastSyncedMouselook &&
            renderDebugFilter.mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        ) {
            forceSync = true
        }
        val currentPbrMaterialsEnabled = effectivePbrMaterialsEnabled()
        if (currentPbrMaterialsEnabled != lastPbrMaterialsEnabled) {
            lastPbrMaterialsEnabled = currentPbrMaterialsEnabled
            staticInstancePool.destroyAll()
            forceSync = true
            hudRenderer.invalidateTextures()
        }
        val currentAvatarPbrMaterialsMode = avatarPbrMaterialsMode
        if (currentAvatarPbrMaterialsMode != lastAvatarPbrMaterialsMode) {
            lastAvatarPbrMaterialsMode = currentAvatarPbrMaterialsMode
            forceSync = true
        }
        val currentPbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan
        if (currentPbrAutoDisabledForVulkan != lastPbrAutoDisabledForVulkan) {
            lastPbrAutoDisabledForVulkan = currentPbrAutoDisabledForVulkan
            forceSync = true
        }
        val structuralVer = session.scene.structuralVersion
        val structuralChanged = structuralVer != lastStructuralVersion
        val materialVer = materialFetcher.completionVersion
        val legacyMaterialVer = resolveLegacyMaterialCompletionVersion(legacyMaterialFetcher)
        val materialChanged = materialVer != lastMaterialCompletionVersion ||
            legacyMaterialVer != lastLegacyMaterialCompletionVersion
        val motionBatch = session.scene.drainMotionDirty(SceneStore.MotionConsumer.FILAMENT)
        waterPrimSyncCache.noteMotionDirty(motionBatch.localIds, motionBatch.overflowed)
        if (motionBatch.overflowed) {
            projectorShadowSceneMotionDirty = true
            forceSync = true
        }
        val regionHandleForFrame = session.region.value?.handle ?: 0L
        val _ = regionFirstFrameGate.onRegionHandleObserved(regionHandleForFrame)
        val previousLightRegionHandle = lastLightRegionHandle
        val _ = onRegionChangedBeforeSync(regionHandleForFrame)
        if (regionHandleForFrame != previousLightRegionHandle && previousLightRegionHandle != 0L) {
            frameTelemetry.resetWindow()
            skipFrameStats.reset()
        }
        val effectiveLodFov = effectiveLodFovDegrees()
        val fovZoomPolicy = resolveFovZoomPolicy()
        if (fovLodSyncDebouncer.shouldTriggerSync(effectiveLodFov, now, fovZoomPolicy)) {
            forceSync = true
        }
        val anyPendingStreams = hasPendingStreams || hudRenderer.hasPendingHudAssets || geometryWorker.hasPendingWork()
        val syncIntervalNs = WorldRenderOptimization.syncIntervalNanos(anyPendingStreams)
        val shouldSyncNow = FilamentRenderPolicy.shouldRunSceneSync(
            nowMs = now / 1_000_000L,
            lastSyncMs = lastSync / 1_000_000L,
            sceneVersionChanged = structuralChanged,
            forceSync = forceSync ||
                geometryWorker.hasReady() ||
                geometryWorker.hasPendingRiggedMeshFailures() ||
                cubemapCapture.needsSceneSync(activeFrameCubemapToken) ||
                materialChanged ||
                (anyPendingStreams && now - lastSync > syncIntervalNs),
            gpuOverloaded = framePacing.isGpuOverloaded || currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaver = effectiveBatterySaver,
        )
        var posesUpdatedThisFrame = false
        val syncStartNs = System.nanoTime()
        CoreTrace.section("Linkpoint.SceneSync") {
            if (shouldSyncNow) {
                lastStructuralVersion = structuralVer
                lastMaterialCompletionVersion = materialVer
                lastLegacyMaterialCompletionVersion = legacyMaterialVer
                lastSync = now
                forceSync = false
                fovLodSyncDebouncer.recordSynced(effectiveLodFov, now, fovZoomPolicy)
                syncObjects(
                    now = now,
                    dt = simDt,
                    preUploadedTextures = uploadedInUpdate,
                    activeWidth = activeWidth,
                    activeHeight = activeHeight,
                    activeAspect = activeAspect,
                )
                posesUpdatedThisFrame = !frozen
                if (!frozen) {
                    patchActiveMovingTransforms(now)
                }
                recomputeDrawnLoadMetrics()
                lastDrawLoadCameraSignature = computeFilamentCameraDrawLoadSignature(
                    camX = pose.eye.x,
                    camY = pose.eye.y,
                    camZ = pose.eye.z,
                    targetX = pose.center.x,
                    targetY = pose.center.y,
                    targetZ = pose.center.z,
                    fovDegrees = fovDegrees,
                )
            } else {
                if (!frozen) {
                    if (motionBatch.localIds.isNotEmpty()) {
                        patchMovedDrawnTransforms(motionBatch.localIds, now)
                    }
                    patchActiveMovingTransforms(now, skipIds = motionBatch.localIds)
                }
                if (uploadedInUpdate.isNotEmpty()) {
                    refreshDrawnTexturesForUploads(uploadedInUpdate)
                }
                scheduleBackgroundCullingIfStale(
                    activeWidth = activeWidth,
                    activeHeight = activeHeight,
                )
                if (!currentBudget.predictivePreloadsAllowed) {
                    predictivePreloadCoordinator.clearAll()
                } else if (now - predictivePreloadCoordinator.lastScheduleNanos >= PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS) {
                    schedulePredictiveTexturePreloadAsync(now, activeAspect = activeAspect)
                }
            }
            staticInstancePool.flushDirtyBatches()
        }
        frameSyncPhaseNs += (System.nanoTime() - syncStartNs).coerceAtLeast(0L)
        if (!frozen) {
            val avatarSkinStartNs = System.nanoTime()
            CoreTrace.section("Linkpoint.AvatarSkin") {
                updateAvatarsEveryFrame(simDt, now, posesAlreadyUpdated = posesUpdatedThisFrame)
            }
            frameAvatarSkinPhaseNs += (System.nanoTime() - avatarSkinStartNs).coerceAtLeast(0L)
            stepDynamicEffects(now)
        }
        updateDynamicBlendOrders(pose)
        syncBeacon(now)
        val hudSyncStartNs = System.nanoTime()
        CoreTrace.section("Linkpoint.HudSync") {
            hudRenderer.sync(
                structuralVersion = structuralVer,
                motionBatch = motionBatch,
                mediaFrameCreated = mediaFrameCreated,
                allowStreamPoll = shouldSyncNow,
            )
        }
        frameUiPhaseNs += (System.nanoTime() - hudSyncStartNs).coerceAtLeast(0L)
        updateEnvironmentWaterAndEffects(
            dt = dt,
            now = now,
            activeWidth = activeWidth,
            activeHeight = activeHeight,
            activeAspect = activeAspect,
            frozen = frozen,
            simDt = simDt,
            avatarPos = avatarPos,
            pose = pose,
            isMouselookNow = isMouselookNow,
            regionHandleForFrame = regionHandleForFrame,
            shouldSyncNow = shouldSyncNow,
        )
    }
}

private fun WorldRendererSceneSyncDelegate.updateEnvironmentWaterAndEffects(
    dt: Float,
    now: Long,
    activeWidth: Int,
    activeHeight: Int,
    activeAspect: Double,
    frozen: Boolean,
    simDt: Float,
    avatarPos: Vec3,
    pose: CameraPose,
    isMouselookNow: Boolean,
    regionHandleForFrame: Long,
    shouldSyncNow: Boolean,
) {
    with(host) {
        val lookSnap = cinematicLook
        val powerPolicy = currentPowerLoadPolicy()
        val effectsBudget = resolveEffectsBudget()
        val studioLocalLightBudget = if (effectsBudget.maxFilamentLocalLights == 0) {
            effectsBudget.maxFilamentStudioLocalLights
        } else {
            effectsBudget.maxFilamentLocalLights
        }
        val remainingWorldLocalLights = syncStudioLight(
            state = lookSnap.studioLight,
            pose = pose,
            maxFilamentLocalLights = studioLocalLightBudget,
            powerPolicy = powerPolicy,
        )
        syncLights(
            dt = dt,
            shouldSyncNow = shouldSyncNow,
            regionHandle = regionHandleForFrame,
            nowNanos = now,
            effectsBudget = effectsBudget,
            maxWorldLocalLights = minOf(remainingWorldLocalLights, effectsBudget.maxFilamentLocalLights),
        )
        val region = session.region.value
        if (region != null && region.handle != 0L) {
            val maxTerrainChunksPerFrame = FilamentTerrainChunkController.resolveMaxChunksPerFrame(
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
            )
            val terrainShadowRadiusMeters = TerrainLodPolicy.resolveShadowRadiusMeters(
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
                shadowsEnabled = shadowsSupported && sunShadowsEnabled(effectiveShadowDetail),
            )
            val terrainPowerPolicy = currentPowerLoadPolicy()
            val terrainPbrEnabled = resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = effectivePbrMaterialsEnabled(),
                allowSecondaryMaterialMaps = currentBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = terrainPowerPolicy.thermalThrottling,
                gpuOverloaded = terrainPowerPolicy.gpuOverloaded,
            )
            syncMultiRegionTerrain(
                region = region,
                nowNanos = now,
                maxTerrainChunksPerFrame = maxTerrainChunksPerFrame,
                terrainShadowRadiusMeters = terrainShadowRadiusMeters,
                terrainPbrEnabled = terrainPbrEnabled,
            )
        } else if (terrainCoordinator.hasNeighbors) {
            destroyAllNeighborTerrains()
        }
        val enclosingProbe = enclosingLocalProbeObj
        if (localProbeAmbiance.update(enclosingProbe, dt) && effectiveDynamicSkyIbl) {
            val _ = ibl.updateLocalProbeAmbiance(localProbeAmbiance.currentAmbiance)
        }
        if (effectiveDynamicSkyIbl && ibl.isTransitioning) {
            if (ibl.stepTransition(engine, scene, dt)) {
                stats = stats.copy(iblRebuilds = ibl.rebuilds)
            }
        }
        syncEnvironment(
            now = now,
            activeWidth = activeWidth,
            activeHeight = activeHeight,
        )
        syncAdaptiveExposure(dt, pose)
        val waterH = session.region.value?.waterHeight ?: 20f
        if (environmentRenderer.updateFrame(waterH, camPos, envTimeSeconds, lighting, cloudsPaused = auroraSettings.cloudsPaused)) {
            materials.refog(lighting)
        }
        val waterPowerPolicy = currentPowerLoadPolicy()
        val waterEffectsTier = effectsBudgetTier.toCoreQualityTier()
        syncRegionWaterMeshAndRipples(
            waterPowerPolicy = waterPowerPolicy,
            waterEffectsTier = waterEffectsTier,
            avatarPos = avatarPos,
            waterH = waterH,
            simDt = simDt,
            frozen = frozen,
        )
        val causticsConfig = if (renderDebugFilter.showWater && renderDebugFilter.isolatedLocalId == null) {
            UnderwaterCausticsPolicy.resolve(
                deviceTier = deviceTier,
                effectsBudgetTier = waterEffectsTier,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = waterPowerPolicy.thermalThrottling,
                conserveMode = waterPowerPolicy.conserveMode,
                gpuOverloaded = waterPowerPolicy.gpuOverloaded,
            )
        } else {
            UnderwaterCausticsConfig.DISABLED
        }
        waterPrimRenderer.setEffectsEnabled(causticsConfig.enabled)
        if (causticsConfig.enabled) {
            UnderwaterCaustics.resolveTintColor(
                lightDiffuseR = lighting.lightColor[0],
                lightDiffuseG = lighting.lightColor[1],
                lightDiffuseB = lighting.lightColor[2],
                lightDirZ = lighting.lightDir[2],
                outRgb = causticsTintScratch,
            )
            val hasCausticLight =
                causticsTintScratch[0] > 1e-4f ||
                    causticsTintScratch[1] > 1e-4f ||
                    causticsTintScratch[2] > 1e-4f
            val effectiveStrength = if (hasCausticLight) causticsConfig.strength else 0f
            val causticsTime = if (frozen) envTimeSeconds.coerceAtLeast(0f) else UnderwaterCausticsStateCache.LIVE_TIME_SENTINEL
            terrainCoordinator.updateUnderwaterCaustics(
                strength = if (renderDebugFilter.showTerrain) effectiveStrength else 0f,
                timeSeconds = causticsTime,
                colorR = causticsTintScratch[0],
                colorG = causticsTintScratch[1],
                colorB = causticsTintScratch[2],
                frozen = frozen,
            )
            materials.updateUnderwaterCaustics(
                strength = effectiveStrength,
                timeSeconds = causticsTime,
                colorR = causticsTintScratch[0],
                colorG = causticsTintScratch[1],
                colorB = causticsTintScratch[2],
                frozen = frozen,
            )
        } else {
            terrainCoordinator.updateUnderwaterCaustics(0f, UnderwaterCausticsStateCache.LIVE_TIME_SENTINEL, 0f, 0f, 0f)
            materials.updateUnderwaterCaustics(0f, UnderwaterCausticsStateCache.LIVE_TIME_SENTINEL, 0f, 0f, 0f)
        }
        if (!frozen) {
            waterPrimRenderer.updateFrame(camPos, elapsedSeconds)
        }
        if (sunShadowsDirty) {
            syncSunShadows(
                activeWidth = activeWidth,
                activeHeight = activeHeight,
            )
        }
        val auroraFrame = applyAuroraAndGodRaysForAspect(
            aspectRatio = activeAspect,
            powerPolicy = powerPolicy,
            cameraPose = pose,
            waterHeight = waterH,
            timeSeconds = elapsedSeconds,
            studioOverride = lookSnap.studioBackdrop.overridesWorldSky,
        )
        val studioOverride = lookSnap.studioBackdrop.overridesWorldSky
        val showSkyLayer = renderDebugFilter.showSky && renderDebugFilter.isolatedLocalId == null && !studioOverride
        syncStudioBackdrop(lookSnap.studioBackdrop)

        if (!frozen) {
            val wSettings = weatherSettings
            val showWeather = showSkyLayer && !studioOverride && effectsBudget.allowWeather
            val weatherActiveSetting = showWeather &&
                wSettings.precipitationKind != PrecipitationKind.NONE &&
                wSettings.intensity > 0.01f
            if (weatherActiveSetting &&
                effectsBudget.allowWeatherShelterQuery &&
                wSettings.shelterCullingEnabled &&
                now - lastWeatherShelterCheckNs > effectsBudget.weatherShelterCheckIntervalNs
            ) {
                lastWeatherShelterCheckNs = now
                val nearbyForShelter = ArrayList<SimObject>(64)
                session.scene.queryVisibleWorldObjects(
                    camX = pose.eye.x,
                    camY = pose.eye.y,
                    camZ = pose.eye.z,
                    maxDistanceMeters = 36f,
                    culler = null,
                    outObjects = nearbyForShelter,
                )
                cachedWeatherSheltered = WeatherEngine.isCameraSheltered(pose.eye, nearbyForShelter, waterH)
            } else if (!weatherActiveSetting || !effectsBudget.allowWeatherShelterQuery || !wSettings.shelterCullingEnabled) {
                cachedWeatherSheltered = false
            }
            val weatherFrame = WeatherEngine.evaluate(
                settings = wSettings,
                cameraEye = pose.eye,
                waterHeight = waterH,
                timeSeconds = elapsedSeconds,
                overheadRoofDetected = cachedWeatherSheltered,
            )
            latestWeatherFrame = weatherFrame
            weatherRenderer.update(
                frame = weatherFrame,
                cameraPos = camPos,
                timeSeconds = elapsedSeconds,
                enabledByFilter = showWeather,
                maxDropCount = effectsBudget.maxWeatherDrops,
                waterHeight = waterH,
            )
            val comfort = effectiveVisualComfortSettings()
            val rawLightningBoost = if (showWeather) weatherFrame.lightningFlashIntensity * 2.4f else 0f
            val targetLightningBoost = rawLightningBoost * comfort.lightningBoostMultiplier
            val targetSunIntensity = resolveHorizonAttenuatedSunIntensity(
                sample = latestEnvSample,
                baseSunIntensity = SUN_INTENSITY,
                lightningBoost = rawLightningBoost,
                visualComfort = comfort,
            )
            if (abs(targetLightningBoost - appliedLightningBoost) > 0.01f ||
                abs(targetSunIntensity - appliedSunIntensity) > 1e-2f
            ) {
                appliedLightningBoost = targetLightningBoost
                appliedSunIntensity = applyDirectionalSunLight(
                    lm = engine.lightManager,
                    sunEntity = sunEntity,
                    sample = latestEnvSample,
                    baseSunIntensity = SUN_INTENSITY,
                    lightningBoost = rawLightningBoost,
                    previousIntensity = appliedSunIntensity,
                    visualComfort = comfort,
                    dtSeconds = simDt,
                )
            }
        }
        syncGlow()
        syncQualityPostOptions()
        syncAuroraFog(auroraFrame)
        if (!frozen) {
            stepParticles(simDt)
        }
        updateProjectedLabelsAndGizmo(
            pose = pose,
            now = now,
            isMouselookNow = isMouselookNow,
            effectsBudget = effectsBudget,
        )
    }
}

private fun WorldRenderer.syncRegionWaterMeshAndRipples(
    waterPowerPolicy: FilamentPowerLoadPolicy,
    waterEffectsTier: app.linkpoint.core.EffectsQualityTier,
    avatarPos: Vec3,
    waterH: Float,
    simDt: Float,
    frozen: Boolean,
) {
    val waterMeshConfig = RegionWaterMeshPolicy.resolve(
        deviceTier = deviceTier,
        effectsBudgetTier = waterEffectsTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = waterPowerPolicy.thermalThrottling,
        conserveMode = waterPowerPolicy.conserveMode,
        gpuOverloaded = waterPowerPolicy.gpuOverloaded,
    )
    val _ = environmentRenderer.updateWaterMeshPolicy(waterMeshConfig)
    val rippleConfig = if (postProcessingSupported && renderDebugFilter.showWater && renderDebugFilter.isolatedLocalId == null) {
        WaterRipplePolicy.resolve(
            deviceTier = deviceTier,
            effectsBudgetTier = waterEffectsTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = waterPowerPolicy.thermalThrottling,
            conserveMode = waterPowerPolicy.conserveMode,
        )
    } else {
        WaterRippleTierConfig.DISABLED
    }
    if (!frozen) {
        environmentRenderer.updateWaterRipples(
            avatarX = avatarPos.x,
            avatarY = avatarPos.y,
            avatarZ = avatarPos.z,
            waterHeight = waterH,
            dtSeconds = simDt,
            config = rippleConfig,
        )
    }
}

private fun WorldRenderer.updateProjectedLabelsAndGizmo(
    pose: CameraPose,
    now: Long,
    isMouselookNow: Boolean,
    effectsBudget: ResolvedEffectsBudget,
) {
    val effectiveStereoActive = activeFrameEffectiveStereoActive
    val labelsStartNs = System.nanoTime()
    val labelAvatarQuality = resolveAvatarQualityPolicy()
    val labelFarPlane = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
        effectiveWorldDrawDistanceMeters = effectiveDrawDistanceMeters(),
        effectiveAvatarDrawDistanceMeters = labelAvatarQuality.effectiveAvatarDrawDistanceMeters,
    )
    val labelVisibilityFilter = AvatarVisibilityFilter(
        renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
        friendAvatarIds = friendAvatarIds,
        maxAvatarDistanceMeters = labelAvatarQuality.effectiveAvatarDrawDistanceMeters,
        isolatedLocalId = renderDebugFilter.isolatedLocalId,
        selfLocalId = ownLocalId,
        ownAvatarId = session.selfId,
        avatarOverrides = avatarRenderer.avatarOverrides,
    )
    CoreTrace.section("Linkpoint.ProjectedLabels") {
        projectedLabels.update(
            session = session,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = CAMERA_NEAR,
            farPlane = labelFarPlane,
            selfLocalId = ownLocalId,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = now,
            destroyed = destroyed,
            cubemapPoseOverride = cubemapPoseOverride,
            stereoPreviewEnabled = effectiveStereoActive,
            lastStereoEyes = lastStereoEyes,
            derenderedIds = assetBlacklist.objectAndAvatarIds,
            hudHoverLabelsProvider = { hudRenderer.projectedHoverLabels(viewportWidth, viewportHeight) },
            avatarPoseProvider = { avatarRenderer.poseFor(it) },
            hideSelfAttachments = isMouselookNow && renderDebugFilter.hideSelfInMouselook,
            hideSelfHeadOnly = isMouselookNow &&
                renderDebugFilter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY,
            minUpdateIntervalNanos = effectsBudget.worldLabelUpdateIntervalNs,
            maxLabels = effectsBudget.maxVisibleWorldLabels,
            maxScriptErrorBadges = effectsBudget.maxVisibleScriptErrorBadges,
            maxDistanceMeters = effectsBudget.maxWorldLabelDistanceMeters,
            positionChangeThresholdPx = effectsBudget.worldLabelPositionThresholdPx,
            mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
            avatarComplexityProvider = { avatarRenderer.complexityReportForLocalId(it) },
            maxAvatarComplexity = effectiveMaxAvatarComplexity(),
            isRiggedProvider = pickingSupport::isRiggedMeshObject,
            riggedHalfExtentsProvider = pickingSupport::riggedHalfExtentsForObject,
            maxAvatarDistanceMeters = labelAvatarQuality.effectiveAvatarDrawDistanceMeters,
            isolatedLocalId = renderDebugFilter.isolatedLocalId,
            avatarVisibilityFilter = labelVisibilityFilter,
        )
        gizmoController.updateFrame(
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = CAMERA_NEAR,
            farPlane = effectiveDrawDistanceMeters(),
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = now,
            destroyed = destroyed,
            cubemapPoseOverride = cubemapPoseOverride,
            stereoPreviewEnabled = effectiveStereoActive,
            lastStereoEyes = lastStereoEyes,
        )
    }
    frameUiPhaseNs += (System.nanoTime() - labelsStartNs).coerceAtLeast(0L)
}

internal fun shouldForceSyncForMovedMeshLod(
    obj: SimObject,
    worldPos: Vec3,
    camX: Float,
    camY: Float,
    camZ: Float,
    currentMeshLod: String?,
    effectiveLodFactor: Float,
    isAvatarAttachment: Boolean,
    fovDegrees: Float = CameraRig.DEFAULT_FOV_DEGREES,
    maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
): Boolean {
    if (obj.isAvatar || currentMeshLod == null) return false
    if (obj.pcode != PCode.PRIM && !PCode.isFoliage(obj.pcode)) return false
    val dx = worldPos.x - camX
    val dy = worldPos.y - camY
    val dz = worldPos.z - camZ
    val dist = sqrt(dx * dx + dy * dy + dz * dz)
    val baseRadius = SharedWorldPickingSupport.meshRadius(obj)
    val effectiveRadius = if (isAvatarAttachment) {
        maxOf(baseRadius, AVATAR_ATTACHMENT_MIN_RADIUS)
    } else {
        baseRadius
    }
    val desiredLod = MeshLod.selectLodName(
        dist,
        effectiveRadius,
        effectiveLodFactor,
        currentLod = currentMeshLod,
        fovDegrees = fovDegrees,
        maxFovZoomMultiplier = maxFovZoomMultiplier,
    )
    return desiredLod != currentMeshLod
}

/**
 * Collect active visibility volumes for secondary render passes (sun shadows, projector shadows,
 * planar mirrors, water planar reflections, and local reflection probes) before avatar pose
 * stepping and rigged skinning run.
 */
private fun WorldRendererSceneSyncDelegate.collectSecondaryPassVisibilityVolumes(
    pose: CameraPose,
    cullFovDegrees: Float,
    effectiveDrawDist: Float,
    includeMonoPasses: Boolean,
    activeAspect: Double = host.aspect,
) {
    with(host) {
        val volumes = secondaryPassVisibility
        volumes.clear()

        if (projectorShadowEnabledThisFrame && activeProjectorFrustums.isNotEmpty()) {
            volumes.setProjectorFrustums(activeProjectorFrustums)
        }

        val sunCascades = FilamentRenderPolicy.resolveSunCascadeCount(
            shadowDetail = effectiveShadowDetail,
            gpuOverloaded = framePacing.isGpuOverloaded,
            batterySaver = effectiveBatterySaver,
            cascadeReduction = currentBudget.sunCascadeReduction,
            deviceTier = deviceTier,
        )
        val sunShadowsActive = shadowsSupported && resolveSunShadowCastingEnabled(
            shadowDetail = effectiveShadowDetail,
            gpuOverloaded = framePacing.isGpuOverloaded,
            batterySaver = effectiveBatterySaver,
            cascadeReduction = currentBudget.sunCascadeReduction,
            deviceTier = deviceTier,
            cascades = sunCascades,
        )
        if (sunShadowsActive) {
            val sunShadowRange = WorldRenderOptimization.resolveFilamentSunShadowFar(
                drawDistanceMeters = effectiveDrawDist,
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
                cameraFar = CAMERA_FAR,
            )
            volumes.setSunShadow(
                originX = pose.eye.x,
                originY = pose.eye.y,
                originZ = pose.eye.z,
                rangeMeters = sunShadowRange,
            )
        }

        if (!includeMonoPasses) return

        val powerPolicy = currentPowerLoadPolicy()
        val safeAspect = resolveSafeViewportAspect(activeAspect)
        val cullFar = effectiveDrawDist + 32f

        val allowPlanarMirror = postProcessingSupported && FilamentRenderPolicy.shouldRunPlanarMirrorPass(
            isolatedObject = renderDebugFilter.isolatedLocalId != null,
            shadowDetail = effectiveShadowDetail,
            deviceTier = deviceTier,
            powerPolicy = powerPolicy,
            allowPlanarMirrors = currentBudget.allowPlanarMirrors,
        ) && planarMirrorPass.hasViewportSize && session.scene.hasReflectionProbes
        if (allowPlanarMirror) {
            val visibleMirror = PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = pose.eye,
                drawDistanceMeters = effectiveDrawDist,
                culler = frustumCuller,
            )
            if (visibleMirror != null) {
                volumes.planarMirrorFrustum = SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum(
                    cameraPose = pose,
                    mirror = visibleMirror,
                    cullFovDegrees = cullFovDegrees,
                    aspect = safeAspect,
                    cameraNear = CAMERA_NEAR,
                    far = cullFar,
                )
            }
        }

        val regionWaterHeight = session.region.value?.waterHeight ?: environmentRenderer.currentRegionWaterHeight
        val allowWaterPlanarReflection = postProcessingSupported &&
            waterPlanarReflectionPass.hasViewportSize &&
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                showWater = renderDebugFilter.showWater,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                pictureInPictureMode = pictureInPictureMode,
                cameraZ = pose.eye.z,
                waterHeight = regionWaterHeight,
                shadowDetail = effectiveShadowDetail,
                batterySaver = effectiveBatterySaver,
                gpuOverloaded = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowWaterPlanarReflection = currentBudget.allowPlanarMirrors,
            ) &&
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = pose,
                aspect = safeAspect,
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDist,
                waterHeight = regionWaterHeight,
                near = CAMERA_NEAR,
            )
        if (allowWaterPlanarReflection) {
            volumes.waterReflectionFrustum = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
                cameraPose = pose,
                waterHeight = regionWaterHeight,
                cullFovDegrees = cullFovDegrees,
                aspect = safeAspect,
                cameraNear = CAMERA_NEAR,
                far = cullFar,
            )
        }

        val allowLocalProbe = gpuMipmapGenerationSupported &&
            postProcessingSupported &&
            FilamentRenderPolicy.shouldRunLocalProbeCapture(
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowLocalProbeCapture = currentBudget.allowLocalProbeCapture,
            )
        if (allowLocalProbe) {
            val activeProbeObj = enclosingLocalProbeObj
                ?: activeLocalProbes.firstOrNull { it.reflectionProbe?.isMirror == false }
            if (activeProbeObj != null && session.scene.worldTransformInto(activeProbeObj, localProbeTransformScratch)) {
                val captureRadius = SecondaryPassVisibilityVolumes.resolveLocalProbeCaptureRadius(
                    scaleX = activeProbeObj.scale.x,
                    scaleY = activeProbeObj.scale.y,
                    scaleZ = activeProbeObj.scale.z,
                    drawDistanceMeters = effectiveDrawDist,
                )
                volumes.setLocalProbe(
                    centerX = localProbeTransformScratch[0],
                    centerY = localProbeTransformScratch[1],
                    centerZ = localProbeTransformScratch[2],
                    captureRadiusMeters = captureRadius,
                )
            }
        }
    }
}

/**
 * Fast-path O(k) transform patch for objects that received texture-free `ObjectChange.Motion`
 * updates or have active dead-reckoning kinematics without bumping [SceneStore.structuralVersion].
 * Updates Filament `TransformManager` matrices in place and skips `refreshTextures` / `ResolvedPbr.resolve`.
 */
private fun WorldRendererSceneSyncDelegate.patchMovedDrawnTransforms(movedIds: LongArray, nowNanos: Long, skipIds: LongArray? = null) {
    with(host) {
        if (movedIds.isEmpty()) return
        val effectiveLodFactor = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
        val lodFovDegrees = effectiveLodFovDegrees()
        val maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier
        val avatarQuality = resolveAvatarQualityPolicy()
        batchScope.withLocalTransformTransaction {
            for (i in movedIds.indices) {
                val localId = movedIds[i]
                if (skipIds != null && skipIds.isNotEmpty() && localId in skipIds) continue
                val d = drawn[localId]
                val o = session.scene.get(localId) ?: continue
                if (d == null) {
                    val wt = session.scene.interpolatedWorldTransform(o, nowNanos) ?: continue
                    if (staticInstancePool.updateMemberTransform(localId, o, wt.first, wt.second)) {
                        projectorShadowSceneMotionDirty = true
                        if (staticInstancePool.needsSpatialCellRelocation(localId, wt.first)) {
                            forceSync = true
                        }
                        if (shouldForceSyncForMovedMeshLod(
                                obj = o,
                                worldPos = wt.first,
                                camX = camPos[0],
                                camY = camPos[1],
                                camZ = camPos[2],
                                currentMeshLod = staticInstancePool.meshLodFor(localId),
                                effectiveLodFactor = effectiveLodFactor,
                                isAvatarAttachment = false,
                                fovDegrees = lodFovDegrees,
                                maxFovZoomMultiplier = maxFovZoomMultiplier,
                            )
                        ) {
                            forceSync = true
                        }
                    }
                    continue
                }
                if (o.isAvatar || (d.isAnimesh && d.riggedSkin != null && d.ownerAvatarLocalId == null)) {
                    val poseTarget = if (d.isAnimesh && d.animeshRootLocalId != null && d.animeshRootLocalId != o.localId) {
                        session.scene.get(d.animeshRootLocalId) ?: o
                    } else {
                        o
                    }
                    val rawWt = session.scene.interpolatedWorldTransform(poseTarget, nowNanos) ?: continue
                    val wt = if (o.isAvatar) {
                        avatarRenderer.applySpatialOffset(
                            avatarFullId = o.fullId,
                            worldPos = rawWt.first,
                            worldRot = rawWt.second,
                            isSelf = o.fullId != null && o.fullId == session.selfId,
                        )
                    } else {
                        rawWt
                    }
                    applyTransformAndMarkProjectorShadow(
                        d,
                        wt.first.x,
                        wt.first.y,
                        wt.first.z,
                        wt.second.x,
                        wt.second.y,
                        wt.second.z,
                        wt.second.w,
                        1f,
                        1f,
                        1f,
                        isAvatar = true,
                        isAvatarOrAnimeshBounds = true,
                    )
                    if (shouldForceSyncForMovedMeshLod(
                            obj = o,
                            worldPos = wt.first,
                            camX = camPos[0],
                            camY = camPos[1],
                            camZ = camPos[2],
                            currentMeshLod = d.meshLod,
                            effectiveLodFactor = effectiveLodFactor,
                            isAvatarAttachment = false,
                            fovDegrees = lodFovDegrees,
                            maxFovZoomMultiplier = maxFovZoomMultiplier,
                        )
                    ) {
                        forceSync = true
                    }
                } else if (d.ownerAvatarLocalId != null) {
                    val owner = session.scene.get(d.ownerAvatarLocalId)?.takeIf { it.isAvatar } ?: continue
                    val rawAvatarWt = session.scene.interpolatedWorldTransform(owner, nowNanos) ?: continue
                    val avatarWt = avatarRenderer.applySpatialOffset(
                        avatarFullId = owner.fullId,
                        worldPos = rawAvatarWt.first,
                        worldRot = rawAvatarWt.second,
                        isSelf = owner.fullId != null && owner.fullId == session.selfId,
                    )
                    var lodWorldPos = avatarWt.first
                    if (localId !in animatedDrawnIds) {
                        val attachRoot = session.scene.attachmentRoot(o) ?: continue
                        val tr = avatarRenderer.attachmentWorldTransform(
                            owner,
                            avatarWt.first,
                            avatarWt.second,
                            attachRoot,
                            o,
                            session.scene,
                            d.isRiggedAttachment,
                            isAnimesh = d.isAnimesh && d.riggedSkin != null,
                            nowNanos = nowNanos,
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
                            isAvatarOrAnimeshBounds = false,
                        )
                        lodWorldPos = tr.first
                    }
                    if (shouldForceSyncForMovedMeshLod(
                            obj = o,
                            worldPos = lodWorldPos,
                            camX = camPos[0],
                            camY = camPos[1],
                            camZ = camPos[2],
                            currentMeshLod = d.meshLod,
                            effectiveLodFactor = avatarQuality.effectiveAvatarLodFactor,
                            isAvatarAttachment = true,
                            fovDegrees = lodFovDegrees,
                            maxFovZoomMultiplier = maxFovZoomMultiplier,
                        )
                    ) {
                        forceSync = true
                    }
                } else {
                    val wt = session.scene.interpolatedWorldTransform(o, nowNanos) ?: continue
                    applyTransformAndMarkProjectorShadow(
                        d,
                        wt.first.x,
                        wt.first.y,
                        wt.first.z,
                        wt.second.x,
                        wt.second.y,
                        wt.second.z,
                        wt.second.w,
                        abs(o.scale.x),
                        abs(o.scale.y),
                        abs(o.scale.z),
                        isAvatar = false,
                    )
                    if (shouldForceSyncForMovedMeshLod(
                            obj = o,
                            worldPos = wt.first,
                            camX = camPos[0],
                            camY = camPos[1],
                            camZ = camPos[2],
                            currentMeshLod = d.meshLod,
                            effectiveLodFactor = effectiveLodFactor,
                            isAvatarAttachment = false,
                            fovDegrees = lodFovDegrees,
                            maxFovZoomMultiplier = maxFovZoomMultiplier,
                        )
                    ) {
                        forceSync = true
                    }
                }
            }
        }
    }
}

private fun WorldRendererSceneSyncDelegate.patchActiveMovingTransforms(nowNanos: Long, skipIds: LongArray? = null) {
    with(host) {
        val activeIds = session.scene.activeMovingLocalIds(nowNanos)
        if (activeIds.isNotEmpty()) {
            patchMovedDrawnTransforms(activeIds, nowNanos, skipIds = skipIds)
        }
    }
}

private fun WorldRendererSceneSyncDelegate.scheduleBackgroundCullingIfStale(
    activeWidth: Int = host.viewportWidth,
    activeHeight: Int = host.viewportHeight,
    effectiveStereoActive: Boolean = host.activeFrameEffectiveStereoActive,
) {
    with(host) {
        if (destroyed) return
        val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = activeFrameCubemapToken.pose,
            monoPose = lastCameraPose,
            monoCamPos = Vec3(camPos[0], camPos[1], camPos[2]),
            stereoEyes = lastStereoEyes,
            stereoPreviewEnabled = effectiveStereoActive,
            viewportWidth = activeWidth,
            viewportHeight = activeHeight,
            fovDegrees = fovDegrees,
        )
        if (cullingParams.bypassBackgroundPrepCache) return
        val me = session.selfId
        val selfLocalId = resolveLiveSelfAvatar(session.scene, me)?.localId
        val baseFilter = renderDebugFilter
        val autoIsolateForPassthrough = cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported
        val filter = if ((cinematicLook.isolateSelfOnly || autoIsolateForPassthrough) && selfLocalId != null && baseFilter.isolatedLocalId == null) {
            baseFilter.copy(isolatedLocalId = selfLocalId, showSky = false, showWater = false, showTerrain = false)
        } else {
            baseFilter
        }
        val avatarQuality = resolveAvatarQualityPolicy()
        scheduleBackgroundCullingIfStale(
            cullingParams = cullingParams,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            culler = frustumCuller,
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
            minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(deviceTier, appliedThermalTier, effectiveBatterySaver),
            exemptLocalIds = selectedLocalIds,
            jellyDollStateVersion = avatarRenderer.jellyDollStateVersion,
            crowdBudget = SharedCrowdBudgetPolicy.resolve(
                tierPolicy = RenderTierPolicy.forTier(deviceTier),
                budget = currentBudget,
                userMaxNonImpostorAvatars = maxNonImpostorAvatars,
            ),
            maxDrawnObjects = effectiveMaxDrawnObjects(),
            occlusionConfig = buildOcclusionConfig(
                filter = filter,
                thermalTier = appliedThermalTier,
                batterySaverEnabled = effectiveBatterySaver,
                budgetTier = currentBudget.tier,
            ),
            maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
            maxAttachmentsPerAvatar = avatarQuality.maxAttachmentsPerAvatar,
            alwaysShowFriends = avatarRenderer.alwaysShowFriends,
            avatarOverrides = avatarRenderer.avatarOverrides,
            avatarOverridesVersion = avatarRenderer.avatarOverridesVersion,
            retainMouselookSelfForReflections = secondaryPassVisibility.hasAnyReflectionOrProbeVolume,
        )
    }
}

internal fun WorldRendererSceneSyncDelegate.updateDynamicBlendOrders(pose: CameraPose) {
    with(host) {
        val trackedCount = multiFaceBlendDrawn.size
        if (trackedCount == 0) return
        val camX = camPos[0]
        val camY = camPos[1]
        val camZ = camPos[2]
        val rawFwdX = pose.center.x - pose.eye.x
        val rawFwdY = pose.center.y - pose.eye.y
        val rawFwdZ = pose.center.z - pose.eye.z
        val fwdLenSq = rawFwdX * rawFwdX + rawFwdY * rawFwdY + rawFwdZ * rawFwdZ
        val camFwdX: Float
        val camFwdY: Float
        val camFwdZ: Float
        if (fwdLenSq > 1e-12f) {
            val invLen = 1f / sqrt(fwdLenSq)
            camFwdX = rawFwdX * invLen
            camFwdY = rawFwdY * invLen
            camFwdZ = rawFwdZ * invLen
        } else {
            camFwdX = 0f
            camFwdY = 1f
            camFwdZ = 0f
        }
        val scratch = blendOrderScratch
        for (i in 0 until trackedCount) {
            val d = multiFaceBlendDrawn[i]
            if (d.isHiddenInScene) continue
            val targetEntity = d.blendOrderEntity
            if (targetEntity == 0) continue
            val faceIndices = d.blendOrderFaceIndices
            val appliedRanks = d.appliedBlendOrders ?: continue
            val state = d.blendOrderState ?: continue
            val inst = rm.getInstance(targetEntity)
            if (inst == 0) continue
            val _ = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
                faceIndices = faceIndices,
                faceLocalSortCenters = d.faceLocalSortCenters,
                modelMatrix = d.tx,
                camX = camX,
                camY = camY,
                camZ = camZ,
                camFwdX = camFwdX,
                camFwdY = camFwdY,
                camFwdZ = camFwdZ,
                transformRevision = d.transformRevision,
                state = state,
                appliedRanks = appliedRanks,
                scratch = scratch,
            ) { primIdx, newBlendOrder ->
                rm.setBlendOrderAt(inst, primIdx, newBlendOrder)
            }
        }
    }
}

/**
 * Evaluates [AuroraAtmosphere] for [aspectRatio] and applies the resulting sky aurora and
 * crepuscular god-ray screen uniforms to both [WorldRenderer.environmentRenderer] and
 * [WorldRenderer.godRaysPass]. Reused for live-frame updates as well as snapshot-aspect
 * refreshes and `finally` restoration.
 */
internal fun WorldRenderer.applyAuroraAndGodRaysForAspect(
    aspectRatio: Double,
    powerPolicy: FilamentPowerLoadPolicy,
    cameraPose: CameraPose = lastCameraPose,
    waterHeight: Float = environmentRenderer.currentRegionWaterHeight,
    timeSeconds: Float = elapsedSeconds,
    studioOverride: Boolean = cinematicLook.studioBackdrop.overridesWorldSky,
): AuroraAtmosphereFrame {
    val safeAspect = aspectRatio.toFloat().coerceAtLeast(0.2f)
    val auroraFrame = AuroraAtmosphere.evaluate(
        sample = latestEnvSample,
        cameraPose = cameraPose,
        aspectRatio = safeAspect,
        waterHeight = waterHeight,
        timeSeconds = timeSeconds,
        settings = auroraSettings,
        glowEnabled = glowOn,
    )
    latestAuroraFrame = auroraFrame
    val showSkyLayer = renderDebugFilter.showSky && renderDebugFilter.isolatedLocalId == null && !studioOverride
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val capOptionalPostFx = !powerPolicy.allowOptionalPostFx || tierPolicy.capOptionalPostFx
    val effectiveAuroraStrength = FilamentRenderPolicy.resolveSkyAuroraStrength(
        rawStrength = auroraFrame.auroraStrength,
        showSky = showSkyLayer,
        filter = renderDebugFilter,
        capOptionalPostFx = capOptionalPostFx,
    )
    val effectiveGodRaysStrength = FilamentRenderPolicy.resolveGodRaysStrength(
        rawStrength = auroraFrame.godRaysStrength,
        showSky = showSkyLayer,
        filter = renderDebugFilter,
        capOptionalPostFx = capOptionalPostFx,
    )
    val godRaysSampleCount = FilamentRenderPolicy.resolveGodRaysSampleCount(
        deviceTier = deviceTier,
        thermalPreThrottle = appliedThermalTier == ThermalHeadroomTier.PRE_THROTTLE,
        thermalThrottled = appliedThermalTier == ThermalHeadroomTier.THROTTLED,
        budgetTier = currentBudget.tier.toOffscreenPassBudgetTier(),
    )
    environmentRenderer.updateAurora(
        aurora = auroraFrame,
        timeSeconds = timeSeconds,
        aspect = safeAspect,
        showSky = showSkyLayer,
        effectiveAuroraStrength = effectiveAuroraStrength,
        effectiveGodRaysStrength = effectiveGodRaysStrength,
        godRaysSampleCount = godRaysSampleCount,
    )
    godRaysPass.syncUniforms(
        aurora = auroraFrame,
        timeSeconds = timeSeconds,
        aspect = safeAspect,
        effectiveStrength = effectiveGodRaysStrength,
        sampleCount = godRaysSampleCount,
    )
    return auroraFrame
}

internal fun WorldRenderer.handleRegionChangeForFrame(regionHandleForFrame: Long) {
    if (regionHandleForFrame != lastLightRegionHandle && lastLightRegionHandle != 0L) {
        terrain.onRegionChanged()
        neighborTrimCooldown.clear()
        frameTelemetry.resetWindow()
        skipFrameStats.reset()
        forceSync = true
    }
}
