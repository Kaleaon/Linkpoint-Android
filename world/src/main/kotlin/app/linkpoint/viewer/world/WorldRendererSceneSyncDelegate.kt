package app.linkpoint.viewer.world

import androidx.tracing.Trace
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.UnderwaterCaustics
import app.linkpoint.core.env.UnderwaterCausticsConfig
import app.linkpoint.core.env.UnderwaterCausticsPolicy
import app.linkpoint.core.env.WaterRipplePolicy
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.WorldRenderer.CachedPreparedStaticCandidate
import app.linkpoint.viewer.world.WorldRenderer.Companion.A11Y_SYNC_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_ATTACHMENT_MIN_RADIUS
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_EYES_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_GPU_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_HEAD_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_LOWER_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_UPPER_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_READY_FLEX_GEOMETRY_BYTES
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_READY_FLEX_GEOMETRY_ENTRIES
import app.linkpoint.viewer.world.WorldRenderer.Companion.OCCLUSION_BUFFER_RETENTION_FRAMES
import app.linkpoint.viewer.world.WorldRenderer.Companion.PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.RETIRED_RECLAIM_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.RETIRED_RECLAIM_THRESHOLD
import app.linkpoint.viewer.world.WorldRenderer.Companion.SUN_INTENSITY
import app.linkpoint.viewer.world.WorldRenderer.Companion.WHITE_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Drawn
import app.linkpoint.viewer.world.WorldRenderer.FilamentSpecularBinding
import app.linkpoint.viewer.world.WorldRenderer.FilamentTransmissionThicknessBinding
import app.linkpoint.viewer.world.WorldRenderer.MeshCacheKey
import app.linkpoint.viewer.world.WorldRenderer.PendingStaticInstance
import app.linkpoint.viewer.world.WorldRenderer.PrimCacheKey
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ReadyPackedGeometry
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

internal class WorldRendererSceneSyncDelegate(
    private val host: WorldRenderer,
) {
    private val occlusionViewProj = FloatArray(16)
    private var occlusionViewProjValid = false
    private val occlusionPbrAlphaResolver: (SimObject, Int) -> AlphaMode? = ::resolvePbrAlphaModeNoFetch

    private fun buildOcclusionConfig(filter: RenderDebugFilter): OcclusionCullingConfig? {
        if (!SoftwareOcclusionPolicy.isEnabled(host.deviceTier, filter)) return null
        if (!occlusionViewProjValid) return null
        return OcclusionCullingConfig(
            enabled = true,
            viewProj = occlusionViewProj,
            pbrAlphaModeForFace = occlusionPbrAlphaResolver,
        )
    }

    fun update(dt: Float, now: Long) {
        with(host) {
            val activeRegionHandle = session.region.value?.handle ?: 0L
            if (activeRegionHandle != lastFreezeRegionHandle) {
                val previousFreezeRegion = lastFreezeRegionHandle
                lastFreezeRegionHandle = activeRegionHandle
                if (previousFreezeRegion != 0L && freezeFrameEnabled) {
                    freezeFrameEnabled = false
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
            )
            val seatTransform = cameraRig.updateSitFrame(
                scene = session.scene,
                fallbackParentLocalId = own?.parentId ?: 0L,
                nowNanos = now,
            )
            cameraRig.updateFocusTargetPosition(session.scene, now)
            val avatarPos = Vec3(targetX, targetY, targetZ)
            val eyeHeight = avatarRenderer.eyeOffsetZ(own, session.scene, session.isSeated.value)
            lastAvatarEyeHeight = eyeHeight
            val avatarHeadingRad = if (seatTransform != null) {
                CameraRig.yawFromRotation(ownTransform?.second ?: seatTransform.second, session.bodyYawRadians)
            } else {
                session.bodyYawRadians
            }
            cameraRig.stepFollowCam(
                dtSeconds = dt,
                avatarPos = avatarPos,
                avatarEyeHeight = eyeHeight,
                avatarHeadingRad = avatarHeadingRad,
            )
            val _ = cameraRig.stepCameraRail(dt)
            val pose = cameraRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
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
            val cullFovDegrees = (fovDegrees + 8f).coerceAtMost(165f)
            val activeCubemapPose = activeFrameCubemapToken.pose
            frustumCuller = if (activeCubemapPose != null) {
                occlusionViewProjValid = false
                CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                    cubemapPose = activeCubemapPose,
                    near = CAMERA_NEAR,
                    far = effectiveDrawDist + 32f,
                )
            } else if (isEffectiveStereoPreviewActive()) {
                occlusionViewProjValid = false
                val halfW = viewportWidth / 2
                val stereoAspect = halfW.toFloat() / viewportHeight.coerceAtLeast(1)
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
                    far = effectiveDrawDist + 32f,
                )
            } else {
                val safeAspect = aspect.toFloat().coerceAtLeast(0.2f)
                occlusionViewProjValid = OcclusionViewProj.buildFromCamera(
                    pose = pose,
                    aspect = safeAspect,
                    near = CAMERA_NEAR,
                    far = effectiveDrawDist + 32f,
                    outMatrix = occlusionViewProj,
                )
                FrustumCuller.fromCamera(
                    pose = pose.copy(fovYDegrees = cullFovDegrees),
                    aspect = safeAspect,
                    near = CAMERA_NEAR,
                    far = effectiveDrawDist + 32f,
                )
            }
            drainPendingDeviceTier()
            syncDynamicResolution()

            gpuTextures.beginFrame(currentBudget)
            drainPendingTrim()
            drainPendingBudget()
            drainPendingGpuCacheFlush()
            applyReadyReflections()
            val uploadedInUpdate = gpuTextures.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
            if (uploadedInUpdate.isNotEmpty()) {
                val invalidatedStatic = preparedStaticCandidateCache.markDirtyForTextures(uploadedInUpdate)
                if (invalidatedStatic > 0) {
                    forceSync = true
                }
            }
            gpuTextures.pruneMediaTextures(System.currentTimeMillis())
            var mediaFrameCreated = false
            for (event in session.drainMediaFrames()) {
                val impl = session.mediaImplFor(event.objectId, event.faceIndex) ?: continue
                if (gpuTextures.updateMediaFrame(impl.mediaTextureId, event.frame, impl.backgroundColorArgb, impl.needsNewTexture)) {
                    session.markMediaTextureCreated(event.objectId, event.faceIndex)
                    mediaFrameCreated = true
                }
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
            val currentPbrMaterialsEnabled = pbrMaterialsEnabled
            if (currentPbrMaterialsEnabled != lastPbrMaterialsEnabled) {
                lastPbrMaterialsEnabled = currentPbrMaterialsEnabled
                staticInstancePool.destroyAll()
                forceSync = true
                hudRenderer.invalidateTextures()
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
            if (regionHandleForFrame != lastLightRegionHandle && lastLightRegionHandle != 0L) {
                terrain.onRegionChanged()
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
                    syncObjects(now, simDt)
                    posesUpdatedThisFrame = !frozen
                    if (!frozen) {
                        patchActiveMovingTransforms(now)
                    }
                    recomputeDrawnLoadMetrics()
                } else {
                    if (!frozen) {
                        if (motionBatch.localIds.isNotEmpty()) {
                            patchMovedDrawnTransforms(motionBatch.localIds, now)
                        }
                        patchActiveMovingTransforms(now, skipIds = motionBatch.localIds)
                    }
                    scheduleBackgroundCullingIfStale()
                    if (!currentBudget.predictivePreloadsAllowed) {
                        predictivePreloadCoordinator.clearAll()
                    } else if (now - predictivePreloadCoordinator.lastScheduleNanos >= PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS) {
                        schedulePredictiveTexturePreloadAsync(now)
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
            syncLights(dt, shouldSyncNow, regionHandleForFrame)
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
                val terrainUpdate = terrain.update(
                    h = session.heightmap,
                    info = region.terrain,
                    gridX = region.gridX,
                    gridY = region.gridY,
                    nowNanos = now,
                    camX = camPos[0],
                    camY = camPos[1],
                    camZ = camPos[2],
                    effectiveLodFactor = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier),
                    budgetTier = currentBudget.tier,
                    maxChunksPerFrame = maxTerrainChunksPerFrame,
                    shadowRadiusMeters = terrainShadowRadiusMeters,
                )
                if (terrainUpdate.shadowDirty) {
                    projectorShadowSceneMotionDirty = true
                }
                val terrainPbrEnabled = resolveTerrainPbrEnabled(
                    pbrMaterialsEnabled = pbrMaterialsEnabled,
                    allowSecondaryMaterialMaps = currentBudget.allowSecondaryMaterialMaps,
                    batterySaverEnabled = effectiveBatterySaver,
                )
                terrain.updateDetail(
                    region.terrain,
                    textureCapabilityUrl = session.capabilities.value["GetTexture"],
                    pbrEnabled = terrainPbrEnabled,
                    nowNanos = now,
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
                maxDistanceMeters = effectiveDrawDistanceMeters(),
                culler = frustumCuller,
            )
            val enclosingProbe = activeProbeSelectionScratch.enclosingProbe
            enclosingLocalProbeObj = enclosingProbe
            activeLocalProbes = activeProbeSelectionScratch.activeProbes
            if (activeBoxProbeSetTracker.updateFromActiveProbes(activeLocalProbes)) {
                forceSync = true
            }
            if (localProbeAmbiance.update(enclosingProbe, dt) && effectiveDynamicSkyIbl) {
                val _ = ibl.updateLocalProbeAmbiance(localProbeAmbiance.currentAmbiance)
            }
            if (effectiveDynamicSkyIbl && ibl.isTransitioning) {
                if (ibl.stepTransition(engine, scene, dt)) {
                    stats = stats.copy(iblRebuilds = ibl.rebuilds)
                }
            }
            syncEnvironment(now)
            val waterH = session.region.value?.waterHeight ?: 20f
            if (environmentRenderer.updateFrame(waterH, camPos, envTimeSeconds, lighting)) {
                materials.refog(lighting)
            }
            val waterPowerPolicy = currentPowerLoadPolicy()
            val waterPresetLevel = currentGraphicsPreset().level
            val rippleConfig = if (postProcessingSupported && renderDebugFilter.showWater && renderDebugFilter.isolatedLocalId == null) {
                WaterRipplePolicy.resolve(
                    deviceTier = deviceTier,
                    presetLevel = waterPresetLevel,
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
            val causticsConfig = if (renderDebugFilter.showWater && renderDebugFilter.isolatedLocalId == null) {
                UnderwaterCausticsPolicy.resolve(
                    deviceTier = deviceTier,
                    presetLevel = waterPresetLevel,
                    batterySaverEnabled = effectiveBatterySaver,
                    thermalThrottling = waterPowerPolicy.thermalThrottling,
                    conserveMode = waterPowerPolicy.conserveMode,
                )
            } else {
                UnderwaterCausticsConfig.DISABLED
            }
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
                terrain.updateUnderwaterCaustics(
                    strength = if (renderDebugFilter.showTerrain) effectiveStrength else 0f,
                    timeSeconds = envTimeSeconds,
                    colorR = causticsTintScratch[0],
                    colorG = causticsTintScratch[1],
                    colorB = causticsTintScratch[2],
                )
                materials.updateUnderwaterCaustics(
                    strength = effectiveStrength,
                    timeSeconds = envTimeSeconds,
                    colorR = causticsTintScratch[0],
                    colorG = causticsTintScratch[1],
                    colorB = causticsTintScratch[2],
                )
            } else {
                terrain.updateUnderwaterCaustics(0f, 0f, 0f, 0f, 0f)
                materials.updateUnderwaterCaustics(0f, 0f, 0f, 0f, 0f)
            }
            if (!frozen) {
                waterPrimRenderer.updateFrame(camPos, elapsedSeconds)
            }
            if (sunShadowsDirty) {
                syncSunShadows()
            }
            val safeAspect = aspect.toFloat().coerceAtLeast(0.2f)
            val auroraFrame = AuroraAtmosphere.evaluate(
                sample = latestEnvSample,
                cameraPose = pose,
                aspectRatio = safeAspect,
                waterHeight = waterH,
                timeSeconds = elapsedSeconds,
                settings = auroraSettings,
                glowEnabled = glowOn,
            )
            latestAuroraFrame = auroraFrame
            val lookSnap = cinematicLook
            val studioOverride = lookSnap.studioBackdrop.overridesWorldSky
            val showSkyLayer = renderDebugFilter.showSky && renderDebugFilter.isolatedLocalId == null && !studioOverride
            val tierPolicy = RenderTierPolicy.forTier(deviceTier)
            val powerPolicy = currentPowerLoadPolicy()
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
            environmentRenderer.updateAurora(
                aurora = auroraFrame,
                timeSeconds = elapsedSeconds,
                aspect = safeAspect,
                showSky = showSkyLayer,
                effectiveAuroraStrength = effectiveAuroraStrength,
                effectiveGodRaysStrength = effectiveGodRaysStrength,
            )
            syncStudioBackdrop(lookSnap.studioBackdrop)
            syncStudioLight(lookSnap.studioLight, pose)

            val effectsBudget = resolveEffectsBudget()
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
                )
                val targetLightningBoost = if (showWeather) weatherFrame.lightningFlashIntensity * 2.4f else 0f
                if (abs(targetLightningBoost - appliedLightningBoost) > 0.01f) {
                    appliedLightningBoost = targetLightningBoost
                    appliedSunIntensity = applyDirectionalSunLight(
                        engine.lightManager,
                        sunEntity,
                        latestEnvSample.sky,
                        SUN_INTENSITY,
                        appliedLightningBoost,
                        appliedSunIntensity,
                    )
                }
            }
            syncGlow()
            syncQualityPostOptions()
            syncAuroraFog(auroraFrame)
            if (!frozen) {
                stepParticles(simDt)
            }
            val labelsStartNs = System.nanoTime()
            Trace.beginSection("Linkpoint.ProjectedLabels")
            try {
                projectedLabels.update(
                    session = session,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = CAMERA_NEAR,
                    farPlane = effectiveDrawDistanceMeters(),
                    selfLocalId = ownLocalId,
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    nowNanos = now,
                    destroyed = destroyed,
                    cubemapPoseOverride = cubemapPoseOverride,
                    stereoPreviewEnabled = stereoPreviewEnabled,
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
                    maxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
                    isRiggedProvider = pickingSupport::isRiggedMeshObject,
                    riggedHalfExtentsProvider = pickingSupport::riggedHalfExtentsForObject,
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
                    stereoPreviewEnabled = stereoPreviewEnabled,
                    lastStereoEyes = lastStereoEyes,
                )
            } finally {
                Trace.endSection()
            }
            frameUiPhaseNs += (System.nanoTime() - labelsStartNs).coerceAtLeast(0L)
        }
    }

    /**
     * Fast-path O(k) transform patch for objects that received texture-free `ObjectChange.Motion`
     * updates or have active dead-reckoning kinematics without bumping [SceneStore.structuralVersion].
     * Updates Filament `TransformManager` matrices in place and skips `refreshTextures` / `ResolvedPbr.resolve`.
     */
    private fun patchMovedDrawnTransforms(movedIds: LongArray, nowNanos: Long, skipIds: LongArray? = null) {
        with(host) {
            if (movedIds.isEmpty()) return
            val effectiveLodFactor = (lodFactor * currentBudget.lodScaleMultiplier).coerceAtLeast(0.25f)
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
                            val currentMeshLod = staticInstancePool.meshLodFor(localId)
                            if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode)) && currentMeshLod != null) {
                                val dx = wt.first.x - camPos[0]
                                val dy = wt.first.y - camPos[1]
                                val dz = wt.first.z - camPos[2]
                                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                                val desiredLod = MeshLod.selectLodName(dist, meshRadius(o), effectiveLodFactor, currentLod = currentMeshLod)
                                if (desiredLod != currentMeshLod) {
                                    forceSync = true
                                }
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
                    } else if (d.ownerAvatarLocalId != null) {
                        if (localId !in animatedDrawnIds) {
                            val owner = session.scene.get(d.ownerAvatarLocalId)?.takeIf { it.isAvatar } ?: continue
                            val attachRoot = session.scene.attachmentRoot(o) ?: continue
                            val rawAvatarWt = session.scene.interpolatedWorldTransform(owner, nowNanos) ?: continue
                            val avatarWt = avatarRenderer.applySpatialOffset(
                                avatarFullId = owner.fullId,
                                worldPos = rawAvatarWt.first,
                                worldRot = rawAvatarWt.second,
                                isSelf = owner.fullId != null && owner.fullId == session.selfId,
                            )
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
                        if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode)) && d.meshLod != null) {
                            val dx = wt.first.x - camPos[0]
                            val dy = wt.first.y - camPos[1]
                            val dz = wt.first.z - camPos[2]
                            val dist = sqrt(dx * dx + dy * dy + dz * dz)
                            val desiredLod = MeshLod.selectLodName(dist, meshRadius(o), effectiveLodFactor, currentLod = d.meshLod)
                            if (desiredLod != d.meshLod) {
                                forceSync = true
                            }
                        }
                    }
                }
            }
        }
    }

    private fun patchActiveMovingTransforms(nowNanos: Long, skipIds: LongArray? = null) {
        with(host) {
            val activeIds = session.scene.activeMovingLocalIds(nowNanos)
            if (activeIds.isNotEmpty()) {
                patchMovedDrawnTransforms(activeIds, nowNanos, skipIds = skipIds)
            }
        }
    }

    private fun scheduleBackgroundCullingIfStale() {
        with(host) {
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
            val me = session.selfId
            val selfLocalId = resolveLiveSelfAvatar(session.scene, me)?.localId
            val baseFilter = renderDebugFilter
            val autoIsolateForPassthrough = cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported
            val filter = if ((cinematicLook.isolateSelfOnly || autoIsolateForPassthrough) && selfLocalId != null && baseFilter.isolatedLocalId == null) {
                baseFilter.copy(isolatedLocalId = selfLocalId, showSky = false, showWater = false, showTerrain = false)
            } else {
                baseFilter
            }
            bgPrepWorker.scheduleIfStale(
                cullingParams = cullingParams,
                scene = session.scene,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                culler = frustumCuller,
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
                waterHiddenLocalIds = emptySet(),
                isAvatarJellyDolled = avatarRenderer::isJellyDolled,
                derenderedIds = assetBlacklist.objectAndAvatarIds,
                selfAvatarId = me,
                blacklistVersion = blacklistVersion.get(),
                minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(deviceTier, appliedThermalTier, effectiveBatterySaver),
                exemptLocalIds = selectedLocalIds,
                priorVisibleLocalIds = lastVisibleCandidateIds,
                meshDecodeVersion = meshes.decodeCompletionVersion,
                isHeadRiggedMesh = meshes::peekIsHeadRigged,
                jellyDollStateVersion = avatarRenderer.jellyDollStateVersion,
                crowdBudget = SharedCrowdBudgetPolicy.resolve(RenderTierPolicy.forTier(deviceTier), currentBudget),
                maxDrawnObjects = effectiveMaxDrawnObjects(),
                occlusionConfig = buildOcclusionConfig(filter),
            )
        }
    }

    fun syncObjects(now: Long, dt: Float = 0f) {
        with(host) {
            try {
                batchScope.withLocalTransformTransaction {
                    syncObjectsBody(now, dt)
                }
            } finally {
                sceneAddBatch.flush { entities -> scene.addEntities(entities) }
            }
        }
    }

    private fun syncObjectsBody(now: Long, dt: Float = 0f) {
        with(host) {
            val budget = currentBudget
            // Pump any completed/pending async texture streams into RAM & GPU before creating or binding visible objects.
            sharedPool.pumpAsyncStreams(textureFetcherRef)
            gpuTextures.drainPriorityQueueAndCollectUploaded(budget.maxUploadsPerFrame)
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
            syncWaterPrims(now / 1_000_000L)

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
            val readyVersionBeforeSync = readyAttachmentsVersion
            val materialVersionBeforeSync = materialFetcher.completionVersion
            val drawDist = effectiveDrawDistanceMeters()
            val tierPolicyForSync = RenderTierPolicy.forTier(deviceTier)
            val crowdBudget = SharedCrowdBudgetPolicy.resolve(
                tierPolicy = tierPolicyForSync,
                budget = budget,
            )
            // Ensure poses, `.anim` tracks, VisualParams morphs, ARC JellyDolls, and progressive BoM are ready.
            if (!freezeFrameEnabled) {
                val skinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
                    deviceTier = deviceTier,
                    budgetTier = budget.tier,
                    batterySaverEnabled = effectiveBatterySaver,
                    drawDistanceMeters = drawDist,
                    baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
                    baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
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
            val vpHeight = cullingParams.viewportHeightPx
            val currentFov = cullingParams.fovYDegrees
            val exemptIds = selectedLocalIds
            val meshDecodeVer = meshes.decodeCompletionVersion
            val jellyStateVer = avatarRenderer.jellyDollStateVersion
            val culling = (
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
                // Water prims stay in `drawn` with hidden faces so touch/edit picking continues working.
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = avatarRenderer::isJellyDolled,
                derenderedIds = derenderedIds,
                selfAvatarId = me,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = vpHeight,
                fovYDegrees = currentFov,
                exemptLocalIds = exemptIds,
                priorVisibleLocalIds = lastVisibleCandidateIds,
                isHeadRiggedMesh = meshes::peekIsHeadRigged,
                cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
                scratch = sceneCullerScratch,
                occlusionConfig = buildOcclusionConfig(filter),
            )
            cubemapCapture.markSceneSynced(activeFrameCubemapToken)
            val candidates = culling.candidates
            val occludedLocalIds = culling.occludedLocalIds
            val occludedCount = culling.occludedCount
            lastVisibleCandidateIds.clear()
            for (c in candidates) {
                lastVisibleCandidateIds += c.obj.localId
            }
            val budgetedCandidates = SharedSceneCuller.selectDrawBudgetCandidates(
                candidates = candidates,
                maxDrawnObjects = maxObjects,
                minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
            )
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
            val effectiveLodFactor = effectiveWorldLodFactor(lodFactor, budget.lodScaleMultiplier)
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
                ownedDrawnGeometryTracker.clear()
                animatedDrawnIds.clear()
                flexDrawnIds.clear()
                texAnimDrawnIds.clear()
                cpuSkinRequiredIds.clear()
                if (!wireframeForSync) {
                    evictWireframeIndexBuffers()
                }
            }
            sceneAddBatch.clear()
            for (c in budgetedCandidates) {
                if (drawnCount >= maxObjects) break
                val o = c.obj
                val dist = sqrt(c.distSq)
                val effectiveRadius = if (c.ownerAvatar != null) maxOf(meshRadius(o), AVATAR_ATTACHMENT_MIN_RADIUS) else meshRadius(o)
                val currentMeshLod = drawn[o.localId]?.meshLod ?: staticInstancePool.meshLodFor(o.localId)
                val meshLod = if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
                    MeshLod.selectLodName(dist, effectiveRadius, effectiveLodFactor, currentLod = currentMeshLod)
                } else {
                    null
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
                    )
                val sig = signature(o, meshLod, ownerKey, c.attachRoot?.attachmentPoint ?: 0, animeshRootKey)
                val attPointName = c.attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
                val isSelfAv = o.isAvatar && o.localId == selfLocalId
                val isBodyAtt = c.attachRoot != null
                val isSelfAtt = isBodyAtt && c.ownerAvatar?.localId == selfLocalId
                val geomKind = when {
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
                    )
                ) {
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
                        requestedFaces = facesFor(o, dist, lodOverride = meshLod),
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
                                val gpuFaces = flexPacked.map { Geometry.uploadPacked(engine, it) }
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
                    val built: Drawn? = if (o.isAvatar) {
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
                                val builtNeutral = avatarRenderer.buildGpuSkinnedAvatarBodyFaces(neutralCompacted)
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
                            avatarRenderer.buildAvatarBodyFaces(o.localId, o.scale.z)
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
                            jointBounds = avatarJointBounds,
                            initialPosedBounds = if (hasInitialBounds) initialPosedBoundsScratch else null,
                            isGpuSkinned = useGpuAvatar, boneCount = boneCount,
                            activeJointIndices = activeJoints,
                            castShadows = castShadows,
                            isSelfAvatar = isSelfAv, geometryKind = geomKind,
                            pendingSceneAdditions = sceneAddBatch,
                            morphTargetBuffer = avatarMorphTargetBuffer,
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
                        )
                    } else if (o.flexible != null && o.sculpt == null && o.pcode == PCode.PRIM && flexReady != null) {
                        val (uploaded, baseFaces) = flexReady
                        buildDrawn(
                            o, sig, uploaded, ownsFaces = true, baseFlexMesh = baseFaces,
                            ownerAvatarLocalId = c.ownerAvatar?.localId, castShadows = castShadows,
                            isBodyAttachment = isBodyAtt, isSelfAttachment = isSelfAtt, attachmentPointName = attPointName,
                            meshLod = meshLod, geometryKind = geomKind,
                            pendingSceneAdditions = sceneAddBatch,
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
                            ownedDrawnGeometryTracker.onReplace(old?.ownedGeometryBytes ?: 0L, replacement.ownedGeometryBytes)
                            readyAttachmentsVersion++
                            created++
                        },
                    )
                }
                if (d == null) {
                    if (created >= budget.maxCreatePerSync) {
                        keep += o.localId
                    }
                    continue
                }
                if (d === existing && d.appliedCastShadows != castShadows) {
                    setDrawnCastShadows(d, castShadows)
                    d.appliedCastShadows = castShadows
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
            sceneAddBatch.flush { entities -> scene.addEntities(entities) }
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
                            castShadows = item.castShadows,
                            meshAssetId = item.assetStr,
                            meshLod = item.meshLod,
                            geometryKind = item.geomKind,
                            pendingSceneAdditions = sceneAddBatch,
                        )
                    },
                    onReplace = { old, replacement ->
                        if (old != null) destroyDrawn(old)
                        drawn[o.localId] = replacement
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
                if (d === existing && d.appliedCastShadows != item.castShadows) {
                    setDrawnCastShadows(d, item.castShadows)
                    d.appliedCastShadows = item.castShadows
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
            if (newlyUploaded.isNotEmpty()) {
                for ((localId, d) in drawn) {
                    val o = session.scene.get(localId) ?: continue
                    if (drawnNeedsTextureRefresh(d, newlyUploaded)) {
                        refreshTextures(d, o)
                    }
                }
                val invalidatedStatic = preparedStaticCandidateCache.markDirtyForTextures(newlyUploaded)
                if (invalidatedStatic > 0 || staticInstancePool.hasAnyTexture(newlyUploaded)) {
                    forceSync = true
                }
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
                runPredictiveTexturePreload(now)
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
                geometryWorker.hasReady()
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
                drawn = drawn.size + staticInstancePool.totalInstanceCount,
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

    private fun drawnNeedsTextureRefresh(d: Drawn, uploaded: Set<UUID>): Boolean = with(host) {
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
        )
    }

    private fun schedulePredictiveTexturePreloadAsync(nowNanos: Long) = with(host) {
        predictivePreloadCoordinator.scheduleAsync(
            nowNanos = nowNanos,
            allowed = currentBudget.predictivePreloadsAllowed,
            enabled = predictiveTexturePreloadingEnabled,
            pose = lastCameraPose,
            aspect = aspect.toFloat(),
            fovDegrees = fovDegrees,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            batterySaver = effectiveBatterySaver,
            isResidentFullForColorSpace = { id, cs -> gpuTextures.isResidentFull(id, cs) },
        )
    }

    private fun runPredictiveTexturePreload(nowNanos: Long) {
        with(host) {
            val _ = predictivePreloadCoordinator.run(
                nowNanos = nowNanos,
                allowed = currentBudget.predictivePreloadsAllowed,
                enabled = predictiveTexturePreloadingEnabled,
                pose = lastCameraPose,
                aspect = aspect.toFloat(),
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                batterySaver = effectiveBatterySaver,
                warmReadyPrefetches = { maxItems -> gpuTextures.warmReadyPrefetches(maxItems) },
                isResidentFullForColorSpace = { id, cs -> gpuTextures.isResidentFull(id, cs) },
                isResidentForColorSpace = { id, cs -> gpuTextures.peekResident(id, cs) != null },
                recordPrefetchUsageHint = gpuTextures::recordPrefetchHint,
                warmPreviewMipWithUsageHint = gpuTextures::warmPreviewMip,
            )
        }
    }

    /**
     * Killer Frost water prims (studio-plan water prims, Phase 5 track,
     * steps (c)+(d)): compute the render plan for every marked in-world
     * prim, hand the [WaterPrimRender.Plan.Water] entries to
     * [WaterPrimRenderer] for drawing, and record the hidden set for
     * [refreshTextures]. Runs before the candidate loop in [syncObjects],
     * so the hide is in place when the prims' faces refresh.
     *
     * Mesh/sculpt prims reach the plan through the LlMesh→PrimMesh supply
     * ([cpuFacesForPick]: the fetched asset's faces, triangulated so the
     * per-face surface test works per triangle — one LlMesh submesh face,
     * and a sculpt map's single grid face even more so, spans the whole
     * shape); while the asset is still downloading the prim is planned on
     * a later sync. Attachments never carry a marker ([ViewerSession]
     * ignores them at detection). Child prims resolve their world
     * transform through the linkset chain. Displacers ([WaterPrimRender.Plan.Displacer])
     * are collected into world-space cut geometries and handed to both
     * water renderers — the region water takes the cuts straddling its
     * level ([EnvironmentRenderer.setRegionWaterDisplacers]), each prim
     * water instance takes the ones straddling its own level — while the
     * displacer prim's own faces stay drawn (it is a normal prim, not
     * water) and it stays pickable. Sculpt/mesh displacers resolve through
     * the same supply (their cut is bounds-based, so the triangulated mesh
     * works for them too).
     */
    fun syncWaterPrims(nowMs: Long) {
        with(host) {
            val sample = latestEnvSample
            val eye = Vec3(camPos[0], camPos[1], camPos[2])
            if (!renderDebugFilter.showWater || renderDebugFilter.isolatedLocalId != null) {
                waterPrimSyncCache.clear()
                waterHiddenLocalIds = emptySet()
                environmentRenderer.setRegionWaterDisplacers(emptyList())
                val pixelAngle = (Math.toRadians(60.0) / viewportHeight.coerceAtLeast(1)).toFloat()
                waterPrimRenderer.sync(emptyList(), emptyList(), sample, camPos, elapsedSeconds, pixelAngle, lighting)
                return
            }
            val result = waterPrimSyncCache.reconcile(
                nowMs = nowMs,
                waterPrims = session.waterPrims.value,
                scene = session.scene,
                structuralVersion = session.scene.structuralVersion,
                meshDecodeVersion = meshes.decodeCompletionVersion,
                sculptDecodeVersion = sculpts.completionVersion,
                eepWater = sample.water,
                eye = eye,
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
                    val entries = ArrayList<WaterPrimRenderer.Entry>(result.waterEntries.size)
                    for (planned in result.waterEntries) {
                        entries += WaterPrimRenderer.Entry(
                            plan = planned.plan,
                            geometry = planned.geometry,
                            rotation = planned.rotation,
                            walls = planned.walls,
                            underwater = planned.underwater,
                        )
                    }
                    waterHiddenLocalIds = result.hiddenLocalIds
                    environmentRenderer.setRegionWaterDisplacers(result.displacers)
                    val pixelAngle = (Math.toRadians(60.0) / viewportHeight.coerceAtLeast(1)).toFloat()
                    waterPrimRenderer.sync(entries, result.displacers, sample, camPos, elapsedSeconds, pixelAngle, lighting)
                }
            }
        }
    }

    fun signature(
        o: SimObject,
        meshLod: String? = null,
        ownerKey: Long = 0L,
        attachmentPoint: Int = 0,
        animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    ): Int = with(host) {
        computeWorldObjectSignature(
            o = o,
            meshLod = meshLod,
            ownerKey = ownerKey,
            attachmentPoint = attachmentPoint,
            gpuSkinningEnabled = effectiveGpuSkinningEnabled,
            cpuSkinRequired = o.localId in cpuSkinRequiredIds,
            pbrOverridesHash = session.scene.overridesFor(o.localId)?.hashCode() ?: 0,
            animeshRootLocalId = animeshRootLocalId,
            foliageTerrainKey = if (o.isGrass) FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap) else 0L,
        )
    }

    fun clearReadyFlexGeometry() {
        with(host) {
            readyFlexGeometry.clear()
            readyFlexGeometryBytes = 0L
        }
    }

    private fun retainReadyFlexGeometry(key: SharedGeometryKey.Prim, ready: ReadyPackedGeometry) {
        with(host) {
            val maxFlexBytes = minOf(MAX_READY_FLEX_GEOMETRY_BYTES, (sharedPool.maxGeometryPoolBytes / 8L).coerceAtLeast(256L * 1024L))
            if (ready.estimatedBytes > maxFlexBytes) return
            val existing = readyFlexGeometry.remove(key)
            if (existing != null) {
                readyFlexGeometryBytes = (readyFlexGeometryBytes - existing.estimatedBytes).coerceAtLeast(0L)
            }
            val it = readyFlexGeometry.entries.iterator()
            while (it.hasNext() && (readyFlexGeometry.size >= MAX_READY_FLEX_GEOMETRY_ENTRIES || readyFlexGeometryBytes + ready.estimatedBytes > maxFlexBytes)) {
                val victim = it.next().value
                readyFlexGeometryBytes = (readyFlexGeometryBytes - victim.estimatedBytes).coerceAtLeast(0L)
                it.remove()
            }
            if (readyFlexGeometry.size < MAX_READY_FLEX_GEOMETRY_ENTRIES && readyFlexGeometryBytes + ready.estimatedBytes <= maxFlexBytes) {
                readyFlexGeometry[key] = ready
                readyFlexGeometryBytes += ready.estimatedBytes
            }
        }
    }

    private fun snapshotHeightmapForFoliage(): HeightmapSnapshot? {
        with(host) {
            val hm = session.heightmap
            val ver = hm.version
            val cached = cachedHeightmapSnapshot
            if (cached != null && cachedHeightmapSnapshotVersion == ver) return cached
            val fresh = hm.snapshotImmutable()
            cachedHeightmapSnapshot = fresh
            cachedHeightmapSnapshotVersion = ver
            return fresh
        }
    }

    private fun drainReadyGeometry(budget: AdaptiveFrameGovernor.BudgetSnapshot): BackgroundGeometryWorker.DrainResult = with(host) {
        geometryWorker.drainReadyWithinBudget(
            uploadTimeBudgetNs = budget.uploadTimeBudgetNs,
            maxEntries = budget.maxCreatePerSync.coerceAtLeast(1),
        ) { ready ->
            installReadyGeometry(ready)
        }
    }

    private fun installReadyGeometry(ready: ReadyPackedGeometry) {
        with(host) {
            val key = ready.key
            if (sharedPool.isBackendSwapPinned && ready.cpuFaces != null) {
                val _ = sharedPool.putGeometry(key, ready.cpuFaces, filamentPacked = ready.packedFaces)
            }
            val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
            when (key) {
                is SharedGeometryKey.Prim -> {
                    if (ready.cpuFaces != null) {
                        retainReadyFlexGeometry(key, ready)
                    }
                    val cacheKey = PrimCacheKey(key.params, key.mirrorMask, key.detail, key.planarKey)
                    if (primCache[cacheKey] == null) {
                        primCache[cacheKey] = Geometry.uploadPacked(engine, ready.packedFaces, stagingPool)
                    }
                }

                is SharedGeometryKey.Foliage -> {
                    if (foliageCache[key] == null) {
                        foliageCache[key] = Geometry.uploadPacked(engine, ready.packedFaces, stagingPool)
                    }
                }

                is SharedGeometryKey.Sculpt -> {
                    if (sculptCache[key] == null) {
                        sculptCache[key] = Geometry.uploadPacked(engine, ready.packedFaces, stagingPool)
                    }
                }

                is SharedGeometryKey.Mesh -> {
                    val cacheKey = MeshCacheKey(key.assetId, key.lod, key.mirrorMask, key.planarKey)
                    if (meshCache[cacheKey] == null) {
                        meshCache[cacheKey] = Geometry.uploadPacked(engine, ready.packedFaces, stagingPool)
                    }
                }

                is SharedGeometryKey.RiggedMesh -> Unit
            }
        }
    }

    private fun uploadFromSharedOrEnqueue(
        sharedKey: SharedGeometryKey,
        distanceSq: Float,
        localId: Long,
        enqueueOnMiss: Boolean,
        buildSpecProvider: () -> GeometryBuildSpec?,
    ): List<GpuFace>? {
        with(host) {
            val entry = sharedPool.getGeometry(sharedKey)
            if (entry != null) {
                val existingPacked = entry.currentFilamentPacked()
                if (existingPacked != null) {
                    sharedPool.recordPackedHit()
                    val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
                    val uploaded = Geometry.uploadPacked(engine, existingPacked, stagingPool)
                    val _ = sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                    return uploaded
                }
                if (enqueueOnMiss) {
                    val _ = geometryWorker.enqueue(
                        key = sharedKey,
                        spec = GeometryBuildSpec.PackOnly(entry.faces),
                        distanceSq = distanceSq,
                        localId = localId,
                        includeCpuFaces = sharedPool.isBackendSwapPinned,
                    )
                }
                return null
            }
            if (!enqueueOnMiss) return null
            val spec = buildSpecProvider() ?: return null
            val _ = geometryWorker.enqueue(
                key = sharedKey,
                spec = spec,
                distanceSq = distanceSq,
                localId = localId,
                includeCpuFaces = sharedPool.isBackendSwapPinned,
            )
            return null
        }
    }

    fun uploadCachedMeshFaces(
        assetId: UUID,
        lod: String,
        mask: Int,
        scale: Vec3,
        textures: TextureEntry?,
        rawFaces: List<MeshFace>,
        distanceSq: Float = 0f,
        localId: Long = 0L,
    ): List<GpuFace>? {
        with(host) {
            val planarKey = PlanarUvProjector.cacheKey(textures, scale)
            val key = MeshCacheKey(assetId, lod, mask, planarKey)
            meshCache[key]?.let { return it }
            val uploaded = uploadFromSharedOrEnqueue(
                sharedKey = SharedGeometryKey.Mesh(assetId, lod, mask, planarKey),
                distanceSq = distanceSq,
                localId = localId,
                enqueueOnMiss = true,
            ) {
                GeometryBuildSpec.Mesh(
                    rawFaces = rawFaces,
                    mirrorMask = mask,
                    scale = scale,
                    textures = textures,
                )
            } ?: return null
            meshCache[key] = uploaded
            return uploaded
        }
    }

    fun facesForInternal(
        o: SimObject,
        distance: Float,
        lodOverride: String?,
        enqueueOnMiss: Boolean,
    ): List<GpuFace>? {
        with(host) {
            if (o.isAvatar) return avatarRenderer.buildAvatarBodyFaces(o.localId, o.scale.z)
            val distSq = distance * distance
            if (PCode.isFoliage(o.pcode)) {
                val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
                val detailTier = MeshLod.detailFromName(lodOverride) ?: MeshLod.selectDetail(distance, meshRadius(o), lodFactor)
                val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
                val terrainKey = FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap)
                val sharedKey = SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
                foliageCache[sharedKey]?.let { return it }
                val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                    when {
                        PCode.isTree(o.pcode) -> GeometryBuildSpec.FoliageTree(
                            speciesId = o.treeSpecies,
                            detailTier = detailTier,
                            mirrorMask = mask,
                        )

                        PCode.isGrass(o.pcode) -> GeometryBuildSpec.FoliageGrass(
                            speciesId = o.treeSpecies,
                            detailTier = detailTier,
                            mirrorMask = mask,
                            position = o.position,
                            rotation = o.rotation,
                            scale = o.scale,
                            heightmapSnapshot = if (terrainKey != 0L) snapshotHeightmapForFoliage() else null,
                        )

                        else -> null
                    }
                } ?: return null
                foliageCache[sharedKey] = up
                return up
            }
            if (o.pcode != PCode.PRIM) return null
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val s = o.sculpt
            if (s != null) {
                val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
                if (s.kind != SculptKind.MESH) {
                    val detailTier = MeshLod.detailFromName(lodOverride) ?: MeshLod.selectDetail(distance, meshRadius(o), lodFactor)
                    val gridSize = MeshLod.sculptGridForTier(detailTier)
                    val sharedKey = SharedGeometryKey.Sculpt(s.assetId, s.type, mask, gridSize, planarKey)
                    sculptCache[sharedKey]?.let { return it }
                    val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                        if (!sculpts.request(s.assetId)) return@uploadFromSharedOrEnqueue null
                        val image = sculpts.peek(s.assetId) ?: return@uploadFromSharedOrEnqueue null
                        GeometryBuildSpec.Sculpt(
                            image = image,
                            sculptType = s.type,
                            mirrorMask = mask,
                            gridSize = gridSize,
                            scale = o.scale,
                            textures = o.textures,
                        )
                    } ?: return null
                    sculptCache[sharedKey] = up
                    return up
                }
                val lod = resolveWorldMeshLod(distance, meshRadius(o), lodFactor, lodOverride)
                val key = MeshCacheKey(s.assetId, lod, mask, planarKey)
                meshCache[key]?.let { return it }
                val sharedKey = SharedGeometryKey.Mesh(s.assetId, lod, mask, planarKey)
                val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                    val highPriority = distance < AVATAR_SKIN_DISTANCE
                    meshes.request(s.assetId, preferredLod = lod, highPriority = highPriority)
                    val decoded = meshes.peekNonBlocking(s.assetId, lod, highPriority = highPriority)
                        ?: return@uploadFromSharedOrEnqueue null
                    GeometryBuildSpec.Mesh(
                        rawFaces = decoded.faces,
                        mirrorMask = mask,
                        scale = o.scale,
                        textures = o.textures,
                    )
                } ?: return null
                meshCache[key] = up
                return up
            }
            val detailTier = MeshLod.detailFromName(lodOverride) ?: MeshLod.selectDetail(distance, meshRadius(o), lodFactor)
            val detail = MeshLod.primDetailForTier(detailTier)
            val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
            val cacheKey = PrimCacheKey(o.params, mask, detail, planarKey)
            primCache[cacheKey]?.let { return it }
            val sharedKey = SharedGeometryKey.Prim(o.params, mask, detail, planarKey)
            val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                GeometryBuildSpec.Prim(
                    params = o.params,
                    mirrorMask = mask,
                    detail = detail,
                    scale = o.scale,
                    textures = o.textures,
                )
            } ?: return null
            primCache[cacheKey] = up
            return up
        }
    }

    fun faceApp(o: SimObject, f: GpuFace): FaceAppearance? = with(host) {
        when {
            o.isAvatar -> null
            o.isFoliage -> FoliageMeshGenerator.defaultFaceAppearance(o, f.faceIndex)
            else -> o.textures?.face(f.faceIndex)
        }
    }

    fun avatarFallbackAppearance(faceIndex: Int): FaceAppearance = with(host) {
        when (faceIndex) {
            AvatarBodyMesh.FACE_HEAD -> AVATAR_HEAD_FALLBACK
            AvatarBodyMesh.FACE_UPPER -> AVATAR_UPPER_FALLBACK
            AvatarBodyMesh.FACE_LOWER -> AVATAR_LOWER_FALLBACK
            AvatarBodyMesh.FACE_EYES -> AVATAR_EYES_FALLBACK
            else -> AVATAR_HEAD_FALLBACK
        }
    }

    /**
     * Battery Saver / Low-tier override: fall back to unlit `prim_blend` when fragment overdraw
     * budget is constrained (Battery Saver enabled, adaptive governor in `CONSERVE` tier, or
     * constrained [RenderTierPolicy]).
     */
    fun isLitBlendAllowed(): Boolean = with(host) {
        WorldRenderOptimization.isLitBlendAllowed(
            batterySaverActive = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            primLitBlendReady = materials.isPrimLitBlendReady,
        )
    }

    fun isLitRefractionAllowed(): Boolean = with(host) {
        WorldRenderOptimization.isLitRefractionAllowed(
            postProcessingSupported = postProcessingSupported,
            batterySaverActive = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            primLitRefractReady = materials.primLitRefract != null,
            thermalThrottling = currentPowerLoadPolicy().thermalThrottling,
        )
    }

    fun isAvatarSkinSubsurfaceAllowed(masked: Boolean = false): Boolean = with(host) {
        WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            materialReady = if (masked) materials.isAvatarSkinSssMaskReady else materials.isAvatarSkinSssReady,
        )
    }

    fun isTwoPassBlendAllowed(litBlendAllowed: Boolean = host.isLitBlendAllowed()): Boolean = with(host) {
        WorldRenderOptimization.isTwoPassBlendAllowed(
            batterySaverActive = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
            primBlend2PassReady = materials.isPrimBlend2PassReady,
            primLitBlend2PassReady = materials.isPrimLitBlend2PassReady,
            litBlendAllowed = litBlendAllowed,
        )
    }

    fun materialInstanceForFace(d: Drawn, faceIndex: Int): MaterialInstance? {
        with(host) {
            for (p in d.primaryFaceIndices.indices) {
                if (d.primaryFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.entity)
                    return if (inst != 0) rm.getMaterialInstanceAt(inst, p) else null
                }
            }
            if (d.blendEntity != 0) {
                for (p in d.blendFaceIndices.indices) {
                    if (d.blendFaceIndices[p] == faceIndex) {
                        val inst = rm.getInstance(d.blendEntity)
                        return if (inst != 0) rm.getMaterialInstanceAt(inst, p) else null
                    }
                }
            }
            return null
        }
    }

    fun applyFaceMaterialInPlace(d: Drawn, faceIndex: Int, mi: MaterialInstance) {
        with(host) {
            for (p in d.primaryFaceIndices.indices) {
                if (d.primaryFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.entity)
                    if (inst != 0) {
                        rm.setMaterialInstanceAt(inst, p, mi)
                        d.invalidateTexAnimUv(faceIndex)
                    }
                    return
                }
            }
            if (d.blendEntity != 0) {
                for (p in d.blendFaceIndices.indices) {
                    if (d.blendFaceIndices[p] == faceIndex) {
                        val inst = rm.getInstance(d.blendEntity)
                        if (inst != 0) {
                            rm.setMaterialInstanceAt(inst, p, mi)
                            d.invalidateTexAnimUv(faceIndex)
                        }
                        return
                    }
                }
            }
        }
    }

    private fun buildDrawnRenderableComponent(
        entity: Int,
        d: Drawn,
        faceIndices: IntArray,
        priority: Int,
        waterLayerMaskValues: Int?,
        isMirror: Boolean,
        hud: Boolean,
        castShadows: Boolean,
        addToScene: Boolean,
    ) {
        with(host) {
            d.owner.remove(entity)
            if (rm.hasComponent(entity)) {
                rm.destroy(entity)
            }
            val b = RenderableManager.Builder(faceIndices.size)
            if (d.isGpuSkinned && d.boneCount > 0) {
                val sb = d.skinningBuffer
                if (sb != null) {
                    b.skinning(sb, d.boneCount, 0)
                } else {
                    b.skinning(d.boneCount)
                }
            }
            val mtb = d.morphTargetBuffer
            val morphFaceOffsets = if (mtb != null) {
                b.morphing(mtb)
                AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets
            } else {
                null
            }
            val wireframe = !hud && renderDebugFilter.showWireframe
            for ((primIdx, faceIdx) in faceIndices.withIndex()) {
                val f = d.faces[faceIdx]
                val mi = d.faceMaterials[faceIdx] ?: hiddenFaceMaterial()
                bindFaceGeometry(b, primIdx, f, wireframe)
                b.material(primIdx, mi)
                if (morphFaceOffsets != null) {
                    b.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
                }
            }
            b.boundingBox(d.localBoundingBox)
                .priority(priority)
                .culling(true)
                .castShadows(castShadows)
                .receiveShadows(!hud && shadowsSupported)
            if (!hud && isMirror && waterLayerMaskValues == null) {
                b.layerMask(WaterRenderLayers.MIRROR_LAYER_SELECT, WaterRenderLayers.MIRROR_LAYER_VALUES)
            } else if (waterLayerMaskValues != null) {
                b.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, waterLayerMaskValues)
            }
            b.build(engine, entity)
            if (mtb != null) {
                avatarRenderer.applyMorphWeightsToEntity(entity, d.appliedVertexMorphs, rm)
            }
            if (addToScene) {
                if (d.owner === scene) sceneAddBatch.removeIfPresent(entity)
                d.owner.addEntity(entity)
            }
        }
    }

    /**
     * Synchronize Filament renderables, priorities, and water-reflection caster layer masks from
     * the entity's current per-face shader paths, partitioning mixed-face world objects into an
     * opaque/masked primary entity (`PRIORITY_OPAQUE_WORLD`) and a companion blended entity
     * (`PRIORITY_TRANSPARENT_AND_PARTICLES`). No-op for HUD entities.
     */
    fun syncDrawnSplitRenderables(d: Drawn, o: SimObject, hud: Boolean) {
        with(host) {
            if (hud) return
            val isMirror = o.reflectionProbe?.isMirror == true
            val allFacesPbrBlend = d.appliedPbrAlpha.isNotEmpty() && d.appliedPbrAlpha.all { it == AlphaMode.BLEND.name }
            val primaryCastShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                isCompanionBlendEntity = false,
                objectCastShadows = d.appliedCastShadows,
                allFacesPbrBlend = allFacesPbrBlend,
            )
            if (d.appliedCastShadows != primaryCastShadows) {
                d.appliedCastShadows = primaryCastShadows
                setDrawnCastShadows(d, primaryCastShadows)
            }
            val plan = WorldRenderOptimization.resolveSplitRenderablePlan(
                shaderPaths = d.appliedShaderPath,
                isMirror = isMirror,
                hud = false,
            )
            val result = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
                primaryEntity = d.entity,
                currentBlendEntity = d.blendEntity,
                currentPrimaryFaceIndices = d.primaryFaceIndices,
                currentBlendFaceIndices = d.blendFaceIndices,
                plan = plan,
                hiddenInScene = d.isHiddenInScene,
                createCompanionEntity = {
                    EntityManager.get().create().also { ent ->
                        tm.create(ent)
                    }
                },
                destroyCompanionEntity = { ent ->
                    if (d.owner === scene) sceneAddBatch.removeIfPresent(ent)
                    d.owner.remove(ent)
                    if (rm.hasComponent(ent)) rm.destroy(ent)
                    engine.destroyEntity(ent)
                    EntityManager.get().destroy(ent)
                },
                rebuildRenderable = { entity, faceIndices, priority, waterLayerMaskValues, addToScene ->
                    val isCompanionBlend = entity != d.entity
                    buildDrawnRenderableComponent(
                        entity = entity,
                        d = d,
                        faceIndices = faceIndices,
                        priority = priority,
                        waterLayerMaskValues = waterLayerMaskValues,
                        isMirror = isMirror,
                        hud = false,
                        castShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                            isCompanionBlendEntity = isCompanionBlend,
                            objectCastShadows = primaryCastShadows,
                        ),
                        addToScene = addToScene,
                    )
                },
                updatePriorityAndLayer = { entity, priority, waterLayerMaskValues ->
                    val inst = rm.getInstance(entity)
                    if (inst != 0) {
                        rm.setPriority(inst, priority)
                        if (waterLayerMaskValues != null) {
                            rm.setLayerMask(inst, WaterRenderLayers.NON_CASTER_LAYER_SELECT, waterLayerMaskValues)
                        }
                    }
                },
                applyCompanionTransform = { ent ->
                    tm.setTransform(tm.getInstance(ent), d.tx)
                },
                syncSkinningBones = { ent ->
                    if (d.isGpuSkinned && d.boneCount > 0 && (d.skinningBuffer == null || ent == d.entity)) {
                        val fallbackScaleZ = if (o.isAvatar) {
                            o.scale.z
                        } else {
                            d.ownerAvatarLocalId?.let { session.scene.get(it)?.scale?.z } ?: AvatarRig.REST_HEIGHT
                        }
                        avatarRenderer.uploadBonesToEntity(
                            entity = ent,
                            drawn = d,
                            isSystemAvatar = o.isAvatar,
                            objectLocalId = o.localId,
                            fallbackScaleZ = fallbackScaleZ,
                            rm = rm,
                        )
                    }
                },
            )
            d.blendEntity = result.blendEntity
            d.primaryFaceIndices = result.primaryFaceIndices
            d.blendFaceIndices = result.blendFaceIndices
        }
    }

    fun hiddenFaceMaterial(pbr: ResolvedPbr? = null): MaterialInstance = with(host) {
        if (litMaterialSupported) {
            materials.faceLitMasked(INVISIBLE_APPEARANCE, null, pbr, cutoff = 1.0f)
        } else {
            materials.face(
                app = INVISIBLE_APPEARANCE,
                texture = null,
                blend = false,
                light = lighting,
                outputLinear = postProcessingSupported,
                masked = true,
                cutoff = 1.0f,
            )
        }
    }

    internal inline fun resolveExtendedPbrPlan(
        pbr: ResolvedPbr?,
        mediaId: UUID?,
        allowSecondaryMaps: Boolean,
        resolveSecondaryId: (UUID?) -> UUID?,
    ): ExtendedPbrPlan = with(host) {
        if (pbr == null || !allowSecondaryMaps || !pbr.hasExtendedPbrTextures || pbr.legacySpecular != null) {
            return ExtendedPbrPlan()
        }
        val ccId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.CLEARCOAT, mediaId))
        val ccRoughId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.CLEARCOAT_ROUGHNESS, mediaId))
        val ccKhr = pbr.transforms[TextureSlot.CLEARCOAT] ?: TextureTransform()
        val ccRoughKhr = pbr.transforms[TextureSlot.CLEARCOAT_ROUGHNESS] ?: TextureTransform()
        val clearcoatId: UUID?
        val clearcoatKhr: TextureTransform?
        val clearcoatChannelMask: Float
        when {
            ccId != null && ccId == ccRoughId && ccKhr == ccRoughKhr -> {
                clearcoatId = ccId
                clearcoatKhr = ccKhr
                clearcoatChannelMask = 3f
            }

            ccId != null -> {
                clearcoatId = ccId
                clearcoatKhr = ccKhr
                clearcoatChannelMask = 1f
            }

            ccRoughId != null -> {
                clearcoatId = ccRoughId
                clearcoatKhr = ccRoughKhr
                clearcoatChannelMask = 2f
            }

            else -> {
                clearcoatId = null
                clearcoatKhr = null
                clearcoatChannelMask = 0f
            }
        }
        val ccNormalId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.CLEARCOAT_NORMAL, mediaId))
        val ccNormalKhr = if (ccNormalId != null) pbr.transforms[TextureSlot.CLEARCOAT_NORMAL] else null
        val shColorId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.SHEEN_COLOR, mediaId))
        val shRoughId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.SHEEN_ROUGHNESS, mediaId))
        val shColorKhr = pbr.transforms[TextureSlot.SHEEN_COLOR] ?: TextureTransform()
        val shRoughKhr = pbr.transforms[TextureSlot.SHEEN_ROUGHNESS] ?: TextureTransform()
        val sheenId: UUID?
        val sheenKhr: TextureTransform?
        val sheenChannelMask: Float
        val sheenUsesSrgb: Boolean
        when {
            shColorId != null && shColorId == shRoughId && shColorKhr == shRoughKhr -> {
                sheenId = shColorId
                sheenKhr = shColorKhr
                sheenChannelMask = 3f
                sheenUsesSrgb = true
            }

            shColorId != null -> {
                sheenId = shColorId
                sheenKhr = shColorKhr
                sheenChannelMask = 1f
                sheenUsesSrgb = true
            }

            shRoughId != null -> {
                sheenId = shRoughId
                sheenKhr = shRoughKhr
                sheenChannelMask = 2f
                sheenUsesSrgb = false
            }

            else -> {
                sheenId = null
                sheenKhr = null
                sheenChannelMask = 0f
                sheenUsesSrgb = false
            }
        }
        val anisoId = resolveSecondaryId(effectiveSlotTexture(pbr, TextureSlot.ANISOTROPY, mediaId))
        val anisoKhr = if (anisoId != null) pbr.transforms[TextureSlot.ANISOTROPY] else null
        ExtendedPbrPlan(
            clearcoatId = clearcoatId,
            clearcoatKhr = clearcoatKhr,
            clearcoatChannelMask = clearcoatChannelMask,
            clearcoatNormalId = ccNormalId,
            clearcoatNormalKhr = ccNormalKhr,
            sheenId = sheenId,
            sheenKhr = sheenKhr,
            sheenChannelMask = sheenChannelMask,
            sheenUsesSrgb = sheenUsesSrgb,
            anisotropyId = anisoId,
            anisotropyKhr = anisoKhr,
        )
    }

    internal fun fetchExtendedPbrTextures(
        plan: ExtendedPbrPlan,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): ResolvedExtendedPbrTextures = with(host) {
        if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
        val clearcoatTex = fetchLinearSecondaryTexture(
            id = plan.clearcoatId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
        val clearcoatNormalTex = fetchLinearSecondaryTexture(
            id = plan.clearcoatNormalId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
            usage = TextureUsage.TANGENT_NORMAL,
        )
        val sheenTex = if (plan.sheenUsesSrgb) {
            fetchSpecularSecondaryTexture(
                id = plan.sheenId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        } else {
            fetchLinearSecondaryTexture(
                id = plan.sheenId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
        val anisotropyTex = fetchLinearSecondaryTexture(
            id = plan.anisotropyId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
        ResolvedExtendedPbrTextures(
            clearcoatTex = clearcoatTex,
            clearcoatKhr = plan.clearcoatKhr,
            clearcoatChannelMask = plan.clearcoatChannelMask,
            clearcoatNormalTex = clearcoatNormalTex,
            clearcoatNormalKhr = plan.clearcoatNormalKhr,
            sheenTex = sheenTex,
            sheenKhr = plan.sheenKhr,
            sheenChannelMask = plan.sheenChannelMask,
            sheenUsesSrgb = plan.sheenUsesSrgb,
            anisotropyTex = anisotropyTex,
            anisotropyKhr = plan.anisotropyKhr,
        )
    }

    internal fun peekResidentExtendedPbrTextures(plan: ExtendedPbrPlan): ResolvedExtendedPbrTextures = with(host) {
        if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
        val clearcoatTex = plan.clearcoatId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
        val clearcoatNormalTex = plan.clearcoatNormalId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false)
        }
        val sheenTex = plan.sheenId?.let {
            val cs = if (plan.sheenUsesSrgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
            gpuTextures.peekResident(it, cs, allowCompactRgb565 = false)
        }
        val anisotropyTex = plan.anisotropyId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
        ResolvedExtendedPbrTextures(
            clearcoatTex = clearcoatTex,
            clearcoatKhr = plan.clearcoatKhr,
            clearcoatChannelMask = plan.clearcoatChannelMask,
            clearcoatNormalTex = clearcoatNormalTex,
            clearcoatNormalKhr = plan.clearcoatNormalKhr,
            sheenTex = sheenTex,
            sheenKhr = plan.sheenKhr,
            sheenChannelMask = plan.sheenChannelMask,
            sheenUsesSrgb = plan.sheenUsesSrgb,
            anisotropyTex = anisotropyTex,
            anisotropyKhr = plan.anisotropyKhr,
        )
    }

    fun instanceForWithLabel(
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
    ): Pair<MaterialInstance, String> {
        with(host) {
            if (o.isAvatar) {
                val baseApp = if (tex != null) WHITE_APPEARANCE else avatarFallbackAppearance(f.faceIndex)
                val baseNeedsSrgbDecode = tex?.requiresShaderSrgbDecode == true
                if (!litMaterialSupported) {
                    val masked = tex != null && tex.hasAlpha
                    return materials.face(
                        app = baseApp,
                        texture = tex?.texture,
                        blend = false,
                        light = lighting,
                        outputLinear = postProcessingSupported,
                        masked = masked,
                        cutoff = 0.5f,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ) to if (masked) "prim_mask" else "prim"
                }
                val isSkinFace = isClassicAvatarSkinFace(f.faceIndex)
                return if (tex != null && tex.hasAlpha) {
                    if (isSkinFace && isAvatarSkinSubsurfaceAllowed(masked = true)) {
                        materials.faceAvatarSkinSubsurfaceMasked(
                            baseApp,
                            tex.texture,
                            AVATAR_SKIN_PBR,
                            cutoff = 0.5f,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                    } else {
                        materials.faceLitMasked(
                            baseApp,
                            tex.texture,
                            AVATAR_SKIN_PBR,
                            cutoff = 0.5f,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        ) to "prim_lit_mask"
                    }
                } else {
                    if (isSkinFace && isAvatarSkinSubsurfaceAllowed(masked = false)) {
                        materials.faceAvatarSkinSubsurface(
                            baseApp,
                            tex?.texture,
                            AVATAR_SKIN_PBR,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                    } else {
                        materials.faceLit(
                            baseApp,
                            tex?.texture,
                            AVATAR_SKIN_PBR,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        ) to "prim_lit"
                    }
                }
            }
            val app = faceApp(o, f) ?: WHITE_APPEARANCE
            val resolved = pbr ?: resolvePbr(o, f)
            val legacyMat = legacyMaterial ?: resolveLegacyMaterial(o, f.faceIndex, app)
            val mediaIdForFace = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val effectiveRawTexId = effectiveBaseColorTexture(
                resolved,
                if (app.hasTexture) app.textureId else null,
                mediaIdForFace,
            )
            val effectiveResolvedBase = resolveInstanceBaseTexture(resolvedBase, effectiveRawTexId)
            val isInvisibleTex = effectiveResolvedBase.isInvisible
            val effectiveAlpha = if (resolved != null) {
                (app.color[3] * resolved.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
            } else {
                app.color[3]
            }
            if (hud && isInvisibleTex && resolved?.alphaMode != AlphaMode.OPAQUE) {
                return materials.face(INVISIBLE_APPEARANCE, null, blend = true, lighting, outputLinear = false, hud = true) to "prim_blend"
            }
            val isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, f.faceIndex)
            val effectivePbrAlphaMode = resolved?.alphaMode ?: if (isFoliageCard && legacyMat?.diffuseAlphaMode == null) AlphaMode.MASK else null
            val effectivePbrAlphaCutoff = if (resolved?.alphaMode != null) resolved.alphaCutoff else FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
            val resolvedAlpha = AlphaResolver.resolve(
                hud = hud,
                isInvisibleTexture = isInvisibleTex,
                faceAlpha = effectiveAlpha,
                isBom = isBom,
                textureHasAlpha = tex?.hasAlpha == true,
                textureFullyTransparent = tex?.isFullyTransparent == true,
                pbrAlphaMode = effectivePbrAlphaMode,
                pbrAlphaCutoff = effectivePbrAlphaCutoff,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
            )
            val allowLitBlend = isLitBlendAllowed()
            val allowLitRefraction = isLitRefractionAllowed()
            val shader = WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = resolvedAlpha,
                fullbright = app.fullbright,
                glow = app.glow,
                hud = hud,
                allowLitBlend = allowLitBlend,
                allowLit = litMaterialSupported,
                isUnlit = resolved?.unlit == true,
                transmissionFactor = resolved?.transmissionFactor ?: 0f,
                allowLitRefraction = allowLitRefraction,
            )
            // Non-PBR faces convert legacy RenderMaterials into dielectric PBR (metallic = 0),
            // or fall back to FaceAppearance legacy shininess / matte AVATAR_SKIN_PBR / LEGACY_PRIM_PBR
            // — never glTF sDefault (metallic = 1.0).
            val effectivePbr = resolveEffectiveFacePbr(
                pbr = resolved,
                legacyMaterial = legacyMat,
                isBom = isBom,
                isGpuSkinned = f.isGpuSkinned,
                hud = hud,
                shininess = app.shininess,
            )
            val emissiveMask = resolveDiffuseAlphaEmissiveMask(
                pbr = resolved,
                legacyMaterial = legacyMat,
                hud = hud,
            )
            val legacyBumpiness = resolveEffectiveLegacyBumpiness(
                pbr = resolved,
                legacyMaterial = legacyMat,
                bumpiness = app.bumpiness,
                hud = hud,
                allowSecondaryMaps = allowSecondaryMaps,
            )
            val fallbackLegacyBump = if (normalTex == null && legacyBumpiness != 0) {
                if (fallbackLuminanceBumpTex != null && LegacySurfaceMaterial.isLuminanceBump(legacyBumpiness)) {
                    FilamentLegacyBumpCache.Entry(
                        texture = fallbackLuminanceBumpTex.texture,
                        isRg8 = fallbackLuminanceBumpTex.pixelFormat == TexturePixelFormat.RG8,
                    )
                } else {
                    val resolvedDiffuseId = effectiveResolvedBase.textureId
                    val isMediaBase = isSyntheticMediaTextureId(resolvedDiffuseId, mediaIdForFace)
                    legacyBumpCache.getOrCreate(
                        bumpiness = legacyBumpiness,
                        diffuseTextureId = if (isMediaBase) null else resolvedDiffuseId,
                        priorityTier = priorityTier,
                        distanceSq = distanceSq,
                    )
                }
            } else {
                null
            }
            val effectiveNormalTexture = normalTex?.texture ?: fallbackLegacyBump?.texture
            val legacyNormalUv = normalTex != null && resolveLegacyNormalUv(
                pbr = resolved,
                legacyMaterial = legacyMat,
                hud = hud,
            )
            val isolationKey = materialIsolationKeyForFace(o, f.faceIndex, hud)
            val khr = resolved?.textures?.get(TextureSlot.BASE_COLOR)
                ?.let { resolved.transforms[TextureSlot.BASE_COLOR] }
            val normalKhr = normalTex?.let { effectivePbr.transforms[TextureSlot.NORMAL] }
            val mrKhr = mrTex?.let {
                if (resolved != null) {
                    resolved.transforms[TextureSlot.METALLIC_ROUGHNESS]
                } else {
                    effectivePbr.legacySpecular?.specTransform
                }
            }
            val occlusionKhr = occlusionTex?.let { resolved?.transforms?.get(TextureSlot.OCCLUSION) }
            val emissiveKhr = emissiveTex?.let { resolved?.transforms?.get(TextureSlot.EMISSIVE) }
            val effectiveSpecularTexture = specularTextureOverride ?: specularTex?.texture
            val specularKhr = when {
                specularKhrOverride != null -> specularKhrOverride
                effectiveSpecularTexture != null -> resolved?.transforms?.get(TextureSlot.SPECULAR)
                else -> null
            }
            val effectiveSpecularChannelMask = when {
                effectiveSpecularTexture == null -> SpecularChannelMode.MASK_NONE
                specularChannelMask != null -> specularChannelMask
                else -> resolved?.specularChannelMode?.shaderMask ?: SpecularChannelMode.MASK_RGBA
            }
            val normalMapIsRg8 = (normalTex?.pixelFormat == TexturePixelFormat.RG8) ||
                (normalTex == null && fallbackLegacyBump?.isRg8 == true)
            val baseTextureRequiresShaderSrgbDecode = tex?.requiresShaderSrgbDecode == true
            val emissiveTextureRequiresShaderSrgbDecode = emissiveTex?.requiresShaderSrgbDecode == true
            val specularTextureRequiresShaderSrgbDecode =
                specularRequiresSrgbOverride ?: (specularTex?.requiresShaderSrgbDecode == true)
            val doubleSided = resolveFaceDoubleSided(hud, effectivePbr.doubleSided)
            val extPbr = if (effectivePbr.legacySpecular == null) extendedPbrTextures else null
            val hasExtPbrTextures = extPbr?.hasAnyTexture == true
            val extClearcoatTex = extPbr?.clearcoatTex?.texture
            val extClearcoatKhr = extPbr?.clearcoatKhr
            val extClearcoatMask = extPbr?.clearcoatChannelMask ?: 0f
            val extClearcoatNormalTex = extPbr?.clearcoatNormalTex?.texture
            val extClearcoatNormalKhr = extPbr?.clearcoatNormalKhr
            val extClearcoatNormalIsRg8 = extPbr?.clearcoatNormalTex?.pixelFormat == TexturePixelFormat.RG8
            val extSheenTex = extPbr?.sheenTex?.texture
            val extSheenKhr = extPbr?.sheenKhr
            val extSheenMask = extPbr?.sheenChannelMask ?: 0f
            val extSheenNeedsSrgb = extPbr?.sheenUsesSrgb == true && extPbr.sheenTex?.requiresShaderSrgbDecode == true
            val extAnisotropyTex = extPbr?.anisotropyTex?.texture
            val extAnisotropyKhr = extPbr?.anisotropyKhr
            val localProbeId = resolveObjectLocalProbeId(o, hud)
            val useBomSkinSubsurface = isNonPbrBomSkinFace(
                isBom = isBom,
                bomSlot = effectiveResolvedBase.bomSlot,
                pbr = resolved,
                legacyMaterial = legacyMat,
                hud = hud,
                fullbright = app.fullbright,
                shininess = app.shininess,
            )
            return when (shader) {
                WorldRenderOptimization.FilamentFaceShader.HIDDEN ->
                    hiddenFaceMaterial() to "hidden"

                WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
                    if (useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(masked = true)) {
                        materials.faceAvatarSkinSubsurfaceMasked(
                            app, tex?.texture, effectivePbr, khr,
                            effectiveNormalTexture, normalKhr,
                            mrTex?.texture, mrKhr,
                            emissiveTex?.texture, emissiveKhr,
                            cutoff = resolvedAlpha.alphaCutoff,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            normalMapIsRg8 = normalMapIsRg8,
                            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                            isolationKey = isolationKey,
                            occlusionTexture = occlusionTex?.texture,
                            occlusionKhr = occlusionKhr,
                            specularTexture = effectiveSpecularTexture,
                            specularKhr = specularKhr,
                            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                            specularChannelMask = effectiveSpecularChannelMask,
                            localProbeId = localProbeId,
                        ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                    } else {
                        materials.faceLitMasked(
                            app, tex?.texture, effectivePbr, khr,
                            effectiveNormalTexture, normalKhr,
                            mrTex?.texture, mrKhr,
                            emissiveTex?.texture, emissiveKhr,
                            cutoff = resolvedAlpha.alphaCutoff,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            normalMapIsRg8 = normalMapIsRg8,
                            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                            isolationKey = isolationKey,
                            occlusionTexture = occlusionTex?.texture,
                            occlusionKhr = occlusionKhr,
                            specularTexture = effectiveSpecularTexture,
                            specularKhr = specularKhr,
                            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                            specularChannelMask = effectiveSpecularChannelMask,
                            clearcoatTexture = extClearcoatTex,
                            clearcoatKhr = extClearcoatKhr,
                            clearcoatChannelMask = extClearcoatMask,
                            clearcoatNormalTexture = extClearcoatNormalTex,
                            clearcoatNormalKhr = extClearcoatNormalKhr,
                            clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                            sheenTexture = extSheenTex,
                            sheenKhr = extSheenKhr,
                            sheenChannelMask = extSheenMask,
                            sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                            anisotropyTexture = extAnisotropyTex,
                            anisotropyKhr = extAnisotropyKhr,
                            stripTint = canonicalUntinted,
                            localProbeId = localProbeId,
                        ) to WorldRenderOptimization.selectLitExtShaderPath(
                            baseShaderPath = "prim_lit_mask",
                            hasExtendedTexture = hasExtPbrTextures,
                            extMaterialReady = materials.isPrimLitExtMaskReady,
                            hasAnisotropyTexture = extAnisotropyTex != null,
                            extProbeMaterialReady = materials.isPrimLitExtProbeMaskReady,
                        )
                    }

                WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
                    if (!hud && o.reflectionProbe?.isMirror == true &&
                        Materials.shouldUsePlanarMirror(deviceTier, materials.primMirror != null)
                    ) {
                        materials.faceMirror(
                            app = app,
                            mirrorLocalId = o.localId,
                            texture = tex?.texture,
                            pbr = effectivePbr,
                            khr = khr,
                            normalTexture = effectiveNormalTexture,
                            normalKhr = normalKhr,
                            mrTexture = mrTex?.texture,
                            mrKhr = mrKhr,
                            legacyNormalUv = legacyNormalUv,
                            normalMapIsRg8 = normalMapIsRg8,
                            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                            isolationKey = isolationKey,
                        ) to RenderTierPolicy.MATERIAL_PRIM_MIRROR
                    } else if (useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(masked = false)) {
                        materials.faceAvatarSkinSubsurface(
                            app, tex?.texture, effectivePbr, khr,
                            effectiveNormalTexture, normalKhr,
                            mrTex?.texture, mrKhr,
                            emissiveTex?.texture, emissiveKhr,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            normalMapIsRg8 = normalMapIsRg8,
                            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                            isolationKey = isolationKey,
                            occlusionTexture = occlusionTex?.texture,
                            occlusionKhr = occlusionKhr,
                            specularTexture = effectiveSpecularTexture,
                            specularKhr = specularKhr,
                            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                            specularChannelMask = effectiveSpecularChannelMask,
                            localProbeId = localProbeId,
                        ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                    } else {
                        materials.faceLit(
                            app, tex?.texture, effectivePbr, khr,
                            effectiveNormalTexture, normalKhr,
                            mrTex?.texture, mrKhr,
                            emissiveTex?.texture, emissiveKhr,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            normalMapIsRg8 = normalMapIsRg8,
                            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                            isolationKey = isolationKey,
                            occlusionTexture = occlusionTex?.texture,
                            occlusionKhr = occlusionKhr,
                            specularTexture = effectiveSpecularTexture,
                            specularKhr = specularKhr,
                            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                            specularChannelMask = effectiveSpecularChannelMask,
                            clearcoatTexture = extClearcoatTex,
                            clearcoatKhr = extClearcoatKhr,
                            clearcoatChannelMask = extClearcoatMask,
                            clearcoatNormalTexture = extClearcoatNormalTex,
                            clearcoatNormalKhr = extClearcoatNormalKhr,
                            clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                            sheenTexture = extSheenTex,
                            sheenKhr = extSheenKhr,
                            sheenChannelMask = extSheenMask,
                            sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                            anisotropyTexture = extAnisotropyTex,
                            anisotropyKhr = extAnisotropyKhr,
                            stripTint = canonicalUntinted,
                            localProbeId = localProbeId,
                        ) to WorldRenderOptimization.selectLitExtShaderPath(
                            baseShaderPath = "prim_lit",
                            hasExtendedTexture = hasExtPbrTextures,
                            extMaterialReady = materials.isPrimLitExtReady,
                            hasAnisotropyTexture = extAnisotropyTex != null,
                            extProbeMaterialReady = materials.isPrimLitExtProbeReady,
                        )
                    }

                WorldRenderOptimization.FilamentFaceShader.BLEND_LIT -> {
                    val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
                    val baseBlendLabel = Materials.selectLitBlendMaterialName(
                        doubleSided = effectivePbr.doubleSided,
                        allowTwoPassBlend = allowTwoPassBlend,
                    )
                    materials.faceLitBlend(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        allowTwoPassBlend = allowTwoPassBlend,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        clearcoatTexture = extClearcoatTex,
                        clearcoatKhr = extClearcoatKhr,
                        clearcoatChannelMask = extClearcoatMask,
                        clearcoatNormalTexture = extClearcoatNormalTex,
                        clearcoatNormalKhr = extClearcoatNormalKhr,
                        clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                        sheenTexture = extSheenTex,
                        sheenKhr = extSheenKhr,
                        sheenChannelMask = extSheenMask,
                        sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                        anisotropyTexture = extAnisotropyTex,
                        anisotropyKhr = extAnisotropyKhr,
                        stripTint = canonicalUntinted,
                        localProbeId = localProbeId,
                    ) to WorldRenderOptimization.selectLitExtShaderPath(
                        baseShaderPath = baseBlendLabel,
                        hasExtendedTexture = hasExtPbrTextures,
                        extMaterialReady = materials.isPrimLitExtBlendReady,
                        hasAnisotropyTexture = extAnisotropyTex != null,
                        extProbeMaterialReady = materials.isPrimLitExtProbeBlendReady,
                    )
                }

                WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
                    materials.faceLitRefract(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        localProbeId = localProbeId,
                        transmissionThicknessTexture = transmissionThicknessTextureOverride,
                        transmissionKhr = transmissionKhrOverride,
                        thicknessKhr = thicknessKhrOverride,
                        transmissionThicknessChannelMask = transmissionThicknessChannelMask,
                    ) to RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT

                WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
                    materials.face(
                        app,
                        tex?.texture,
                        blend = false,
                        lighting,
                        doubleSided = doubleSided,
                        isolationKey = isolationKey,
                        outputLinear = !hud && postProcessingSupported,
                        hud = hud,
                        pbr = effectivePbr,
                        khr = khr,
                        masked = true,
                        cutoff = resolvedAlpha.alphaCutoff,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTexture = emissiveTex?.texture,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        stripTint = canonicalUntinted,
                    ) to "prim_mask"

                WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND -> {
                    val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
                    materials.face(
                        app,
                        tex?.texture,
                        blend = true,
                        lighting,
                        doubleSided = doubleSided,
                        isolationKey = isolationKey,
                        outputLinear = !hud && postProcessingSupported,
                        hud = hud,
                        pbr = effectivePbr,
                        khr = khr,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        allowTwoPassBlend = allowTwoPassBlend,
                        emissiveTexture = emissiveTex?.texture,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        stripTint = canonicalUntinted,
                    ) to Materials.selectUnlitMaterialName(
                        blend = true,
                        masked = false,
                        doubleSided = doubleSided,
                        allowTwoPassBlend = allowTwoPassBlend,
                        hud = hud,
                    )
                }

                WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE ->
                    materials.face(
                        app,
                        tex?.texture,
                        blend = false,
                        lighting,
                        doubleSided = doubleSided,
                        isolationKey = isolationKey,
                        outputLinear = !hud && postProcessingSupported,
                        hud = hud,
                        pbr = effectivePbr,
                        khr = khr,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTexture = emissiveTex?.texture,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        stripTint = canonicalUntinted,
                    ) to "prim"
            }
        }
    }

    fun resolveLegacyMaterial(o: SimObject, faceIndex: Int, app: FaceAppearance?): LegacyMaterial? {
        with(host) {
            session.scene.localLegacyMaterialsFor(o.localId)?.get(faceIndex)?.let { return it }
            val id = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
            val fetcher = legacyMaterialFetcher ?: return null
            fetcher.request(id)
            return fetcher.peek(id)
        }
    }

    fun resolvePbr(o: SimObject, faceIndex: Int): ResolvedPbr? {
        with(host) {
            if (!pbrMaterialsEnabled) return null
            val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val override = session.scene.overridesFor(o.localId)?.get(faceIndex)
            if (id == null && override == null) return null
            if (id != null) materialFetcher.request(id)
            return ResolvedPbr.resolve(id?.let { materialFetcher.peek(it) }, override)
        }
    }

    fun resolvePbrNoFetch(o: SimObject, faceIndex: Int): ResolvedPbr? {
        with(host) {
            if (!pbrMaterialsEnabled) return null
            val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val override = session.scene.overridesFor(o.localId)?.get(faceIndex)
            if (id == null && override == null) return null
            return ResolvedPbr.resolve(id?.let { materialFetcher.peek(it) }, override)
        }
    }

    private fun resolvePbrAlphaModeNoFetch(o: SimObject, faceIndex: Int): AlphaMode? {
        with(host) {
            if (!pbrMaterialsEnabled) return null
            val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val override = session.scene.overridesFor(o.localId)?.get(faceIndex)
            if (id == null && override == null) return null
            if (override?.alphaMode != null) return override.alphaMode
            if (id != null && materialFetcher.peek(id) == null) return null
            return resolvePbrNoFetch(o, faceIndex)?.alphaMode
        }
    }

    fun resolveBaseColorNoFetch(o: SimObject, faceIndex: Int): UUID? {
        with(host) {
            if (!pbrMaterialsEnabled) return null
            val override = session.scene.overridesFor(o.localId)?.get(faceIndex)
            override?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)?.let { return it }
            val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
            return materialFetcher.peek(id)?.textures?.get(TextureSlot.BASE_COLOR)
        }
    }

    fun isPbrFaceVisibleNoFetch(o: SimObject, faceIndex: Int): Boolean {
        with(host) {
            if (!pbrMaterialsEnabled) return true
            val matOverride = session.scene.overridesFor(o.localId)?.get(faceIndex)
            val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            if (matOverride == null && id == null) return true
            val base = id?.let { materialFetcher.peek(it) }
            return AvatarAppearanceResolver.isPbrFaceVisible(base, matOverride)
        }
    }

    private fun computeLocalHalfExtents(faces: List<GpuFace>): Vec3 {
        with(host) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            for (f in faces) {
                val ctr = f.bounds.center
                val h = f.bounds.halfExtent
                minX = minOf(minX, ctr[0] - h[0])
                minY = minOf(minY, ctr[1] - h[1])
                minZ = minOf(minZ, ctr[2] - h[2])
                maxX = maxOf(maxX, ctr[0] + h[0])
                maxY = maxOf(maxY, ctr[1] + h[1])
                maxZ = maxOf(maxZ, ctr[2] + h[2])
            }
            return Vec3(
                ((maxX - minX) * 0.5f).coerceAtLeast(0.02f),
                ((maxY - minY) * 0.5f).coerceAtLeast(0.02f),
                ((maxZ - minZ) * 0.5f).coerceAtLeast(0.02f),
            )
        }
    }

    private fun buildStaticCandidateFingerprint(
        o: SimObject,
        localHalfExtents: Vec3,
        distMeters: Float,
        sig: Int,
        meshLod: String?,
        castShadows: Boolean,
        tierPolicy: RenderTierPolicy,
        allowLitBlend: Boolean,
        allowTwoPassBlend: Boolean,
        pbrMaterialVersion: Long,
        legacyMaterialVersion: Long,
    ): StaticCandidateFingerprintPlan = with(host) {
        computeStaticCandidateFingerprintPlan(
            scale = o.scale,
            localHalfExtents = localHalfExtents,
            distMeters = distMeters,
            maxTextureDimension = textureFetcherRef.maxDimension,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            tierPolicy = tierPolicy,
            budget = currentBudget,
            allowLitBlend = allowLitBlend,
            allowTwoPassBlend = allowTwoPassBlend,
            pbrMaterialVersion = pbrMaterialVersion,
            legacyMaterialVersion = legacyMaterialVersion,
            localProbeId = resolveObjectLocalProbeId(o, hud = false),
        )
    }

    private fun tryReuseCachedStaticInstanceCandidate(
        candidate: SceneDrawCandidate,
        distMeters: Float,
        sig: Int,
        meshLod: String?,
        castShadows: Boolean,
        tierPolicy: RenderTierPolicy,
        allowLitBlend: Boolean,
        allowTwoPassBlend: Boolean,
        pbrMaterialVersion: Long,
        legacyMaterialVersion: Long,
    ): PendingStaticInstance? {
        with(host) {
            val o = candidate.obj
            val existingCached = preparedStaticCandidateCache.peek(o.localId) ?: return null
            val plan = buildStaticCandidateFingerprint(
                o = o,
                localHalfExtents = existingCached.localHalfExtents,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                tierPolicy = tierPolicy,
                allowLitBlend = allowLitBlend,
                allowTwoPassBlend = allowTwoPassBlend,
                pbrMaterialVersion = pbrMaterialVersion,
                legacyMaterialVersion = legacyMaterialVersion,
            )
            val cached = preparedStaticCandidateCache.getIfValid(o.localId, plan.fingerprint) {
                it.faces.isNotEmpty() && it.materialInstances.all { mi -> safeMaterialNativeObject(mi) != 0L }
            } ?: return null
            return PendingStaticInstance(
                candidate = candidate,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                faces = cached.faces,
                materialInstances = cached.materialInstances,
                faceColors = cached.faceColors,
                shaderPaths = cached.shaderPaths,
                referencedTextures = cached.referencedTextures,
                hasPreviewMip = false,
                localHalfExtents = cached.localHalfExtents,
                geomKind = cached.geomKind,
                assetStr = cached.assetStr,
                batchKey = cached.batchKey,
                reusedFromCache = true,
            )
        }
    }

    private fun resolveOrPrepareStaticInstanceCandidate(
        candidate: SceneDrawCandidate,
        distMeters: Float,
        sig: Int,
        meshLod: String?,
        castShadows: Boolean,
        faces: List<GpuFace>,
        geomKind: String,
        assetStr: String?,
        tierPolicy: RenderTierPolicy,
        allowLitBlend: Boolean,
        allowTwoPassBlend: Boolean,
        pbrMaterialVersion: Long,
        legacyMaterialVersion: Long,
    ): PendingStaticInstance? {
        with(host) {
            if (faces.isEmpty()) return null
            val o = candidate.obj
            val existingCached = preparedStaticCandidateCache.peek(o.localId)
            val localHalfExtents = if (existingCached != null && existingCached.faces == faces) {
                existingCached.localHalfExtents
            } else {
                computeLocalHalfExtents(faces)
            }
            val plan = buildStaticCandidateFingerprint(
                o = o,
                localHalfExtents = localHalfExtents,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                tierPolicy = tierPolicy,
                allowLitBlend = allowLitBlend,
                allowTwoPassBlend = allowTwoPassBlend,
                pbrMaterialVersion = pbrMaterialVersion,
                legacyMaterialVersion = legacyMaterialVersion,
            )
            val cached = preparedStaticCandidateCache.getIfValid(o.localId, plan.fingerprint) {
                it.faces == faces && it.materialInstances.all { mi -> safeMaterialNativeObject(mi) != 0L }
            }
            if (cached != null) {
                return PendingStaticInstance(
                    candidate = candidate,
                    distMeters = distMeters,
                    sig = sig,
                    meshLod = meshLod,
                    castShadows = castShadows,
                    faces = cached.faces,
                    materialInstances = cached.materialInstances,
                    faceColors = cached.faceColors,
                    shaderPaths = cached.shaderPaths,
                    referencedTextures = cached.referencedTextures,
                    hasPreviewMip = false,
                    localHalfExtents = cached.localHalfExtents,
                    geomKind = cached.geomKind,
                    assetStr = cached.assetStr,
                    batchKey = cached.batchKey,
                    reusedFromCache = true,
                )
            }
            return prepareStaticInstanceCandidate(
                candidate = candidate,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                faces = faces,
                geomKind = geomKind,
                assetStr = assetStr,
                localHalfExtents = localHalfExtents,
                targetDim = plan.targetDim,
                fingerprint = plan.fingerprint,
            )
        }
    }

    private fun prepareStaticInstanceCandidate(
        candidate: SceneDrawCandidate,
        distMeters: Float,
        sig: Int,
        meshLod: String?,
        castShadows: Boolean,
        faces: List<GpuFace>,
        geomKind: String,
        assetStr: String?,
        localHalfExtents: Vec3,
        targetDim: Int,
        fingerprint: StaticCandidateInputFingerprint,
    ): PendingStaticInstance? {
        with(host) {
            if (faces.isEmpty()) return null
            val o = candidate.obj
            val geometryKey = resolveStaticGeometryKey(o, meshLod) ?: return null
            val allowSecondaryMaps = fingerprint.allowSecondaryMaps
            val secondaryTargetMaxDimension = fingerprint.secondaryTargetMaxDimension
            val allowLitBlend = fingerprint.allowLitBlend
            val prioTier = if (distMeters <= 36f) PriorityTextureLoadQueue.TIER_WORLD_NEAR else PriorityTextureLoadQueue.TIER_WORLD_DISTANT
            val materialInstances = ArrayList<MaterialInstance>(faces.size)
            val faceColors = FloatArray(faces.size * 4) { 1f }
            val shaderPaths = Array(faces.size) { "uninitialized" }
            val referencedTextures = HashSet<UUID>()
            var hasPreviewMip = false
            var hasUnresolvedPbrMaterial = false
            var hasUnresolvedLegacyMaterial = false
            var matSig = faces.size
            for ((i, f) in faces.withIndex()) {
                val app = faceApp(o, f)
                val pbrId = o.materialIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val pbr = resolvePbr(o, f)
                if (pbrId != null && !isMaterialResolved(pbrId)) {
                    hasUnresolvedPbrMaterial = true
                }
                val legacyId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
                val legacyMat = resolveLegacyMaterial(o, f.faceIndex, app)
                if (legacyId != null && legacyMaterialFetcher != null && legacyMat == null) {
                    hasUnresolvedLegacyMaterial = true
                }
                val faceTexId = if (app?.hasTexture == true) app.textureId else null
                val rawEffectiveId = effectiveBaseColorTexture(pbr, faceTexId, null)
                val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(rawEffectiveId, hasOwnerAvatar = false)
                val rawFaceAlpha = app?.color?.getOrElse(3) { 1f } ?: 1f
                val faceAlpha = if (pbr != null) {
                    (rawFaceAlpha * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
                } else {
                    rawFaceAlpha
                }
                val staticHidden = WorldRenderOptimization.shouldHideTransparentFace(
                    hud = false,
                    isInvisibleTexture = resolvedBase.isInvisible,
                    alpha = faceAlpha,
                    isBom = resolvedBase.isBom,
                    pbrAlphaMode = pbr?.alphaMode,
                    textureFullyTransparent = false,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                )
                val mi: MaterialInstance
                val shaderLabel: String
                if (staticHidden) {
                    mi = hiddenFaceMaterial()
                    shaderLabel = "hidden"
                } else {
                    val effectiveId = resolvedBase.textureId
                    val normalId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            resolveEffectiveNormalTextureId(pbr, legacyMat, null),
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val mrId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            resolveEffectiveMrOrSpecTextureId(pbr, legacyMat, null, hud = false),
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val occlusionId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            effectiveSlotTexture(pbr, TextureSlot.OCCLUSION, null),
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val emissiveId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, null),
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val specularId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            pbr?.specularTextureId,
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val specularColorId = if (allowSecondaryMaps) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            pbr?.specularColorTextureId,
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val specularMode = if (pbr != null && allowSecondaryMaps) {
                        SpecularChannelMode.derive(
                            specularTextureId = specularId,
                            specularTextureTransform = pbr.specularTextureTransform,
                            specularColorTextureId = specularColorId,
                            specularColorTextureTransform = pbr.specularColorTextureTransform,
                        )
                    } else {
                        SpecularChannelMode.NONE
                    }
                    val staticExtPlan = resolveExtendedPbrPlan(
                        pbr = pbr,
                        mediaId = null,
                        allowSecondaryMaps = allowSecondaryMaps,
                    ) { id -> AvatarAppearanceResolver.resolveSecondaryTexture(id, hasOwnerAvatar = false) }
                    val transmissionId = if (allowSecondaryMaps && pbr != null && pbr.transmissionFactor > 0f) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            pbr.transmissionTextureId,
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val thicknessId = if (allowSecondaryMaps && pbr != null && pbr.transmissionFactor > 0f) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            pbr.thicknessTextureId,
                            hasOwnerAvatar = false,
                        )
                    } else {
                        null
                    }
                    val initialBaseColorSpace = baseColorSpaceForFace(
                        hud = false,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        allowLitBlend = allowLitBlend,
                        faceAlpha = faceAlpha,
                        isBom = false,
                        textureHasAlpha = false,
                        textureFullyTransparent = false,
                        pbr = pbr,
                        legacyMat = legacyMat,
                    )
                    var baseColorSpace = initialBaseColorSpace
                    var tex: GpuTexture? = null
                    if (effectiveId != null) {
                        referencedTextures += effectiveId
                        tex = fetchResolvedBaseFaceTexture(
                            effectiveId = effectiveId,
                            isBaseMedia = false,
                            colorSpace = initialBaseColorSpace,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = targetDim,
                        )
                    }
                    if (effectiveId != null && tex != null) {
                        val resolvedBaseColorSpace = baseColorSpaceForFace(
                            hud = false,
                            fullbright = app?.fullbright == true,
                            glow = app?.glow ?: 0f,
                            allowLitBlend = allowLitBlend,
                            faceAlpha = faceAlpha,
                            isBom = false,
                            textureHasAlpha = tex.hasAlpha,
                            textureFullyTransparent = tex.isFullyTransparent,
                            pbr = pbr,
                            legacyMat = legacyMat,
                        )
                        if (resolvedBaseColorSpace != initialBaseColorSpace) {
                            baseColorSpace = resolvedBaseColorSpace
                            tex = fetchResolvedBaseFaceTexture(
                                effectiveId = effectiveId,
                                isBaseMedia = false,
                                colorSpace = resolvedBaseColorSpace,
                                prioritize = false,
                                prioTier = prioTier,
                                distMeters = distMeters,
                                targetDim = targetDim,
                            )
                        }
                    }
                    if (normalId != null) {
                        referencedTextures += normalId
                        val _ = fetchLinearSecondaryTexture(
                            id = normalId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                            usage = TextureUsage.TANGENT_NORMAL,
                        )
                    }
                    if (mrId != null) {
                        referencedTextures += mrId
                        val _ = fetchLinearSecondaryTexture(
                            id = mrId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (occlusionId != null && occlusionId != mrId) {
                        referencedTextures += occlusionId
                        val _ = fetchLinearSecondaryTexture(
                            id = occlusionId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (emissiveId != null) {
                        referencedTextures += emissiveId
                        val _ = fetchEmissiveSecondaryTexture(
                            emissiveId = emissiveId,
                            mediaId = null,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (specularId != null) {
                        referencedTextures += specularId
                        val _ = fetchSpecularSecondaryTexture(
                            id = specularId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (specularColorId != null && specularColorId != specularId) {
                        referencedTextures += specularColorId
                        val _ = fetchSpecularSecondaryTexture(
                            id = specularColorId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (staticExtPlan.hasAnyId) {
                        staticExtPlan.clearcoatId?.let { referencedTextures += it }
                        staticExtPlan.clearcoatNormalId?.let { referencedTextures += it }
                        staticExtPlan.sheenId?.let { referencedTextures += it }
                        staticExtPlan.anisotropyId?.let { referencedTextures += it }
                        val _ = fetchExtendedPbrTextures(
                            plan = staticExtPlan,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (transmissionId != null) {
                        referencedTextures += transmissionId
                        val _ = fetchLinearSecondaryTexture(
                            id = transmissionId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (thicknessId != null && thicknessId != transmissionId) {
                        referencedTextures += thicknessId
                        val _ = fetchLinearSecondaryTexture(
                            id = thicknessId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    val liveTex = if (effectiveId != null) gpuTextures.peekResident(effectiveId, baseColorSpace) else null
                    val liveNormalTex = if (normalId != null) gpuTextures.peekResident(normalId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false) else null
                    val liveMrTex = if (mrId != null) gpuTextures.peekResident(mrId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveOcclusionTex = if (occlusionId != null) gpuTextures.peekResident(occlusionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveEmissiveTex = if (emissiveId != null) gpuTextures.peekResident(emissiveId, TextureColorSpace.SRGB) else null
                    val liveSpecAlphaTex = if (specularId != null) gpuTextures.peekResident(specularId, TextureColorSpace.SRGB, allowCompactRgb565 = false) else null
                    val liveSpecColorTex = when {
                        specularColorId == null -> null
                        specularColorId == specularId -> liveSpecAlphaTex
                        else -> gpuTextures.peekResident(specularColorId, TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    }
                    val staticPackedEntry = if (specularMode == SpecularChannelMode.SPLIT && specularId != null && specularColorId != null && pbr != null) {
                        val splitKey = SplitSpecularKey(
                            specularTextureId = specularId,
                            specularTextureTransform = pbr.specularTextureTransform,
                            specularColorTextureId = specularColorId,
                            specularColorTextureTransform = pbr.specularColorTextureTransform,
                            targetMaxDimension = secondaryTargetMaxDimension,
                        )
                        val packedCpu = splitSpecularPackCache.getOrEnqueue(
                            key = splitKey,
                            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                            onReady = { forceSync = true },
                        )
                        if (packedCpu != null) splitSpecularGpuCache.getOrUpload(splitKey, packedCpu) else null
                    } else {
                        null
                    }
                    val staticSpecSel = resolveProgressiveSpecular(
                        mode = specularMode,
                        specularTexture = liveSpecAlphaTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
                        specularColorTexture = liveSpecColorTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
                        packedTexture = staticPackedEntry?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, false) },
                        packedTransform = staticPackedEntry?.outputTransform,
                    )
                    val liveStaticExtPbr = peekResidentExtendedPbrTextures(staticExtPlan)
                    val liveTransmissionTex = if (transmissionId != null) {
                        gpuTextures.peekResident(transmissionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    } else {
                        null
                    }
                    val liveThicknessTex = when {
                        thicknessId == null -> null
                        thicknessId == transmissionId -> liveTransmissionTex
                        else -> gpuTextures.peekResident(thicknessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    }
                    val staticPackedRefractEntry = if (transmissionId != null && thicknessId != null && transmissionId != thicknessId && pbr != null) {
                        val splitKey = SplitTransmissionThicknessKey(
                            transmissionTextureId = transmissionId,
                            transmissionTransform = pbr.transmissionTextureTransform,
                            thicknessTextureId = thicknessId,
                            thicknessTransform = pbr.thicknessTextureTransform,
                            targetMaxDimension = secondaryTargetMaxDimension,
                        )
                        val packedCpu = splitTransmissionThicknessPackCache.getOrEnqueue(
                            key = splitKey,
                            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                            onReady = { forceSync = true },
                        )
                        if (packedCpu != null) splitTransmissionThicknessGpuCache.getOrUpload(splitKey, packedCpu) else null
                    } else {
                        null
                    }
                    val staticRefractSel = resolveProgressiveTransmissionThickness(
                        transmissionTextureId = transmissionId,
                        transmissionTransform = pbr?.transmissionTextureTransform ?: TextureTransform(),
                        thicknessTextureId = thicknessId,
                        thicknessTransform = pbr?.thicknessTextureTransform ?: TextureTransform(),
                        transmissionTexture = liveTransmissionTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        thicknessTexture = liveThicknessTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        packedTexture = staticPackedRefractEntry?.let { FilamentTransmissionThicknessBinding(it.texture, false) },
                        packedTransform = staticPackedRefractEntry?.outputTransform,
                    )
                    if (liveTex?.isPreviewMip == true || liveNormalTex?.isPreviewMip == true ||
                        liveMrTex?.isPreviewMip == true || liveOcclusionTex?.isPreviewMip == true ||
                        liveEmissiveTex?.isPreviewMip == true || staticSpecSel.texture?.isPreviewMip == true ||
                        liveStaticExtPbr.hasPreviewMip || staticRefractSel.texture?.isPreviewMip == true
                    ) {
                        hasPreviewMip = true
                    }
                    val resolvedPair = instanceForWithLabel(
                        o = o,
                        f = f,
                        tex = liveTex,
                        pbr = pbr,
                        hud = false,
                        normalTex = liveNormalTex,
                        mrTex = liveMrTex,
                        emissiveTex = liveEmissiveTex,
                        legacyMaterial = legacyMat,
                        occlusionTex = liveOcclusionTex,
                        specularTextureOverride = staticSpecSel.texture?.texture,
                        specularRequiresSrgbOverride = staticSpecSel.texture?.requiresShaderSrgbDecode,
                        specularKhrOverride = if (staticSpecSel.texture != null) staticSpecSel.transform else null,
                        specularChannelMask = staticSpecSel.channelMask,
                        extendedPbrTextures = liveStaticExtPbr,
                        transmissionThicknessTextureOverride = staticRefractSel.texture?.texture,
                        transmissionKhrOverride = if (staticRefractSel.texture != null) staticRefractSel.transmissionTransform else null,
                        thicknessKhrOverride = if (staticRefractSel.texture != null) staticRefractSel.thicknessTransform else null,
                        transmissionThicknessChannelMask = staticRefractSel.channelMask,
                        allowSecondaryMaps = allowSecondaryMaps,
                        resolvedBase = resolvedBase,
                        canonicalUntinted = true,
                    )
                    mi = resolvedPair.first
                    shaderLabel = resolvedPair.second
                    if (StaticInstancingPolicy.supportsPerInstanceTint(shaderLabel) &&
                        safeMaterialNativeObject(mi) != 0L &&
                        mi.material.hasParameter("uInstanceColors")
                    ) {
                        val tint = LitMaterial.resolveFaceTint(app ?: WHITE_APPEARANCE, pbr)
                        val colorBase = i * 4
                        faceColors[colorBase] = tint[0]
                        faceColors[colorBase + 1] = tint[1]
                        faceColors[colorBase + 2] = tint[2]
                        faceColors[colorBase + 3] = tint[3]
                    }
                }
                materialInstances += mi
                shaderPaths[i] = shaderLabel
                val miHandle = safeMaterialNativeObject(mi)
                matSig = matSig * 31 + miHandle.hashCode()
                matSig = matSig * 31 + shaderLabel.hashCode()
            }
            // Route all-alpha-blend candidates to the per-object buildDrawn path so Filament sorts
            // individual transparent instances back-to-front and Issue #51 hiding stays exact.
            // Mixed-blend candidates (at least one opaque/masked/hidden face + blended face(s))
            // proceed into resolveSplitRenderablePlan with a companion blendEntity.
            if (!StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(shaderPaths)) {
                preparedStaticCandidateCache.remove(o.localId)
                return null
            }
            val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
                shaderPaths = shaderPaths,
                isMirror = false,
                hud = false,
            )
            val batchKey = StaticInstanceBatchKey(
                geometryKey = geometryKey,
                materialSignature = matSig,
                castShadows = castShadows,
                renderPriority = splitPlan.primaryPriority,
                nonCasterLayer = splitPlan.primaryWaterLayerMaskValues == WaterRenderLayers.NON_CASTER_LAYER_VALUES,
                hasMixedBlendCompanion = splitPlan.isMixed,
            )
            preparedStaticCandidateCache.put(
                localId = o.localId,
                value = CachedPreparedStaticCandidate(
                    faces = faces,
                    materialInstances = materialInstances,
                    faceColors = faceColors,
                    shaderPaths = shaderPaths,
                    referencedTextures = referencedTextures,
                    localHalfExtents = localHalfExtents,
                    geomKind = geomKind,
                    assetStr = assetStr,
                    batchKey = batchKey,
                ),
                fingerprint = fingerprint,
                referencedTextures = referencedTextures,
                hasPreviewMip = hasPreviewMip,
                hasUnresolvedPbrMaterial = hasUnresolvedPbrMaterial,
                hasUnresolvedLegacyMaterial = hasUnresolvedLegacyMaterial,
            )
            return PendingStaticInstance(
                candidate = candidate,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                faces = faces,
                materialInstances = materialInstances,
                faceColors = faceColors,
                shaderPaths = shaderPaths,
                referencedTextures = referencedTextures,
                hasPreviewMip = hasPreviewMip,
                localHalfExtents = localHalfExtents,
                geomKind = geomKind,
                assetStr = assetStr,
                batchKey = batchKey,
                reusedFromCache = false,
            )
        }
    }

    fun buildDrawn(
        o: SimObject,
        sig: Int,
        faces: List<GpuFace>,
        target: Scene = host.scene,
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
    ): Drawn? {
        with(host) {
            if (faces.isEmpty()) return null
            val entity = EntityManager.get().create()
            tm.create(entity) // object transforms are set per frame
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            val apps = ArrayList<FaceAppearance?>(faces.size)
            val initialMaterials = arrayOfNulls<MaterialInstance>(faces.size)
            val initialShaderPaths = Array(faces.size) { "uninitialized" }
            val initialPbrAlpha = arrayOfNulls<String>(faces.size)
            val initialInvisibleTex = BooleanArray(faces.size)
            val initialFaceAlpha = FloatArray(faces.size) { 1f }
            val ownerAvatar = if (!o.isAvatar && !hud && ownerAvatarLocalId != null) {
                session.scene.get(ownerAvatarLocalId)
            } else {
                null
            }
            val ownerAppearance = ownerAvatar?.let { session.scene.avatarAppearance(it.fullId) }
            val ownerBomOverride: ((Int) -> UUID?)? = if (ownerAvatar != null && ownerAvatar.fullId == session.selfId) {
                session.localTextures::resolveBomOverride
            } else {
                null
            }
            for ((i, f) in faces.withIndex()) {
                val app = faceApp(o, f)
                apps += app
                val pbr = if (o.isAvatar) null else resolvePbr(o, f)
                val mediaId = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val rawTexId = effectiveBaseColorTexture(pbr, if (app?.hasTexture == true) app.textureId else null, mediaId)
                val resolvedBase = if (o.isAvatar) {
                    null
                } else {
                    AvatarAppearanceResolver.resolveFaceTexture(
                        id = rawTexId,
                        hasOwnerAvatar = ownerAvatar != null,
                        state = ownerAppearance,
                        avatarObjectTextures = ownerAvatar?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                }
                val (mi, shaderLabel) = instanceForWithLabel(
                    o,
                    f,
                    null,
                    pbr,
                    hud = hud,
                    isBom = resolvedBase?.isBom == true,
                    allowSecondaryMaps = false,
                    resolvedBase = resolvedBase,
                )
                initialMaterials[i] = mi
                initialShaderPaths[i] = shaderLabel
                initialPbrAlpha[i] = pbr?.alphaMode?.name
                initialFaceAlpha[i] = app?.color?.getOrElse(3) { 1f } ?: 1f
                initialInvisibleTex[i] = resolvedBase?.isInvisible ?: AvatarTextureSlots.isInvisibleTexture(rawTexId)
                val bx = f.bounds
                val ctr = bx.center
                val h = bx.halfExtent
                minX = minOf(minX, ctr[0] - h[0])
                minY = minOf(minY, ctr[1] - h[1])
                minZ = minOf(minZ, ctr[2] - h[2])
                maxX = maxOf(maxX, ctr[0] + h[0])
                maxY = maxOf(maxY, ctr[1] + h[1])
                maxZ = maxOf(maxZ, ctr[2] + h[2])
            }
            val (rawLocalHalfExtents, localBoundingBox) = resolveInitialDrawnBounds(
                minX = minX,
                minY = minY,
                minZ = minZ,
                maxX = maxX,
                maxY = maxY,
                maxZ = maxZ,
                isGpuSkinnedRigged = isGpuSkinned && (isRiggedAttachment || isAnimesh || o.isAvatar),
                initialPosedBounds = initialPosedBounds,
            )
            val cullingLocalHalfExtents = cullingLocalHalfExtentsFromBox(rawLocalHalfExtents, localBoundingBox)
            // Spot/sun shadows: HUD prims never cast/receive; distant/tiny/alpha prims skip shadow casting.
            val effectiveCastShadows = !hud && castShadows && shadowsSupported
            val isMirror = !hud && o.reflectionProbe?.isMirror == true
            val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
                shaderPaths = initialShaderPaths,
                isMirror = isMirror,
                hud = hud,
            )
            val skinningBuffer = if (isGpuSkinned && boneCount > 0) {
                SkinningBuffer.Builder()
                    .boneCount(boneCount)
                    .initialize(true)
                    .build(engine)
            } else {
                null
            }
            val b = RenderableManager.Builder(splitPlan.primaryFaceIndices.size)
            if (skinningBuffer != null) {
                b.skinning(skinningBuffer, boneCount, 0)
            }
            val morphFaceOffsets = if (morphTargetBuffer != null) {
                b.morphing(morphTargetBuffer)
                AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets
            } else {
                null
            }
            val wireframe = !hud && renderDebugFilter.showWireframe
            for ((primIdx, faceIdx) in splitPlan.primaryFaceIndices.withIndex()) {
                val f = faces[faceIdx]
                bindFaceGeometry(b, primIdx, f, wireframe)
                b.material(primIdx, initialMaterials[faceIdx]!!)
                if (morphFaceOffsets != null) {
                    b.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
                }
            }
            b.boundingBox(localBoundingBox)
                .priority(splitPlan.primaryPriority)
                .culling(true)
                .castShadows(effectiveCastShadows)
                .receiveShadows(!hud && shadowsSupported)
            if (isMirror) {
                b.layerMask(WaterRenderLayers.MIRROR_LAYER_SELECT, WaterRenderLayers.MIRROR_LAYER_VALUES)
            } else {
                splitPlan.primaryWaterLayerMaskValues?.let { layerValues ->
                    b.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
                }
            }
            b.build(engine, entity)
            if (pendingSceneAdditions != null) {
                pendingSceneAdditions.add(entity)
            } else {
                target.addEntity(entity)
            }

            var blendEntity = 0
            if (splitPlan.isMixed) {
                blendEntity = EntityManager.get().create()
                tm.create(blendEntity)
                val bb = RenderableManager.Builder(splitPlan.blendFaceIndices.size)
                if (skinningBuffer != null) {
                    bb.skinning(skinningBuffer, boneCount, 0)
                }
                if (morphTargetBuffer != null) {
                    bb.morphing(morphTargetBuffer)
                }
                for ((primIdx, faceIdx) in splitPlan.blendFaceIndices.withIndex()) {
                    val f = faces[faceIdx]
                    bindFaceGeometry(bb, primIdx, f, wireframe)
                    bb.material(primIdx, initialMaterials[faceIdx]!!)
                    if (morphFaceOffsets != null) {
                        bb.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
                    }
                }
                bb.boundingBox(localBoundingBox)
                    .priority(splitPlan.blendPriority ?: FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(true)
                    .castShadows(false)
                    .receiveShadows(!hud && shadowsSupported)
                splitPlan.blendWaterLayerMaskValues?.let { layerValues ->
                    bb.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
                }
                bb.build(engine, blendEntity)
                if (pendingSceneAdditions != null) {
                    pendingSceneAdditions.add(blendEntity)
                } else {
                    target.addEntity(blendEntity)
                }
            }
            return Drawn(
                entity = entity,
                signature = sig,
                faces = faces,
                apps = apps,
                owner = target,
                ownsFaces = ownsFaces,
                ownedFaces = ownedFaces,
                isRiggedAttachment = isRiggedAttachment,
                isAnimesh = isAnimesh,
                animeshRootLocalId = animeshRootLocalId,
                ownerAvatarLocalId = ownerAvatarLocalId,
                riggedSkin = riggedSkin,
                jointBounds = jointBounds,
                cpuSkinningFaces = cpuSkinningFaces,
                baseFlexMesh = baseFlexMesh,
                isGpuSkinned = isGpuSkinned,
                boneCount = boneCount,
                skinningBuffer = skinningBuffer,
                morphTargetBuffer = morphTargetBuffer,
                activeJointIndices = activeJointIndices,
                appliedCastShadows = effectiveCastShadows,
                isSelfAvatar = isSelfAvatar,
                isBodyAttachment = isBodyAttachment,
                isSelfAttachment = isSelfAttachment,
                attachmentPointName = attachmentPointName,
                meshAssetId = meshAssetId,
                meshLod = meshLod,
                geometryKind = geometryKind,
                localHalfExtents = rawLocalHalfExtents,
                cullingLocalHalfExtents = cullingLocalHalfExtents,
                isolatedMaterialKey = if (o.textureAnim?.isEnabled == true) o.localId else 0L,
                mirrorLocalId = if (isMirror) o.localId else 0L,
            ).also { d ->
                d.blendEntity = blendEntity
                d.primaryFaceIndices = splitPlan.primaryFaceIndices
                d.blendFaceIndices = splitPlan.blendFaceIndices
                d.localBoundingBox = localBoundingBox
                if (isAnimesh && riggedSkin != null) {
                    if (initialPosedBounds != null && initialPosedBounds.size >= MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE) {
                        d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                            initialPosedBounds[0],
                            initialPosedBounds[1],
                            initialPosedBounds[2],
                            initialPosedBounds[3],
                            initialPosedBounds[4],
                            initialPosedBounds[5],
                        )
                    } else if (!isGpuSkinned) {
                        val ctr = localBoundingBox.center
                        val he = localBoundingBox.halfExtent
                        d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                            ctr[0],
                            ctr[1],
                            ctr[2],
                            he[0],
                            he[1],
                            he[2],
                        )
                    }
                }
                val initialLitBlendAllowed = isLitBlendAllowed()
                val initialTwoPassBlendAllowed = !hud && isTwoPassBlendAllowed(initialLitBlendAllowed)
                val initialCoreLitGeneration = materials.coreLitMaterialGeneration
                for (i in faces.indices) {
                    d.faceMaterials[i] = initialMaterials[i]
                    d.appliedShaderPath[i] = initialShaderPaths[i]
                    d.appliedPbrAlpha[i] = initialPbrAlpha[i]
                    d.appliedInvisibleTex[i] = initialInvisibleTex[i]
                    d.appliedFaceAlpha[i] = initialFaceAlpha[i]
                    d.appliedLitBlendAllowed[i] = initialLitBlendAllowed
                    d.appliedTwoPassBlendAllowed[i] = initialTwoPassBlendAllowed
                    d.appliedAllowSecondaryMaps[i] = false
                    d.appliedCoreLitGeneration[i] = initialCoreLitGeneration
                }
                d.appliedLocalProbeId = resolveObjectLocalProbeId(o, hud)
            }
        }
    }

    internal fun resolveObjectLocalProbeId(o: SimObject, hud: Boolean): Long = with(host) {
        if (hud || activeLocalProbes.isEmpty()) return@with 0L
        if (!session.scene.worldPosition(o, objectLocalProbePosScratch)) return@with 0L
        ReflectionProbeEvaluator.findEnclosingProbeAmong(
            scene = session.scene,
            pointX = objectLocalProbePosScratch[0],
            pointY = objectLocalProbePosScratch[1],
            pointZ = objectLocalProbePosScratch[2],
            candidates = activeLocalProbes,
            boxOnly = true,
        )?.localId ?: 0L
    }

    private fun ensureSharedAvatarMorphTargetBuffer(): MorphTargetBuffer = with(host) {
        sharedAvatarMorphTargetBufferCache.getOrCreate {
            val table = AvatarBodyMesh.MORPH_TARGETS
            val mtb = MorphTargetBuffer.Builder()
                .vertexCount(table.totalVertices)
                .count(table.targetCount)
                .withPositions(true)
                .withTangents(true)
                .build(engine)
            try {
                for (target in table.targets) {
                    mtb.setPositionsAt(engine, target.targetIndex, target.positionDeltas, table.totalVertices)
                    mtb.setTangentsAt(engine, target.targetIndex, target.morphedTangents, table.totalVertices)
                }
                mtb
            } catch (t: Throwable) {
                engine.destroyMorphTargetBuffer(mtb)
                throw t
            }
        }
    }
}

/**
 * Resolve the per-primitive `MorphTargetBuffer` vertex offset for an avatar body face.
 *
 * Consolidated avatar body faces (`isConsolidated == true`) already bake each face's base vertex
 * into the shared `IndexBuffer`, so `gl_VertexID` indexes directly into the consolidated
 * `MorphTargetBuffer` at offset `0`. Non-consolidated single-face buffers index from `0` and
 * therefore offset into the shared `MorphTargetBuffer` by `faceVertexOffsets[faceIndex]`.
 */
internal fun resolveAvatarMorphVertexOffset(
    faceIndex: Int,
    isConsolidated: Boolean,
    faceVertexOffsets: IntArray = AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets,
): Int = if (isConsolidated) 0 else faceVertexOffsets.getOrElse(faceIndex) { 0 }
