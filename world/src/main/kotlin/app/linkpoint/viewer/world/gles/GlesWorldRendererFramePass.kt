package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.OffscreenPassFramePlan
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget

internal fun GlesWorldRenderer.renderFrame(frameTimeNanos: Long) {
    val lib = shaders ?: return
    frameCounters.reset()
    offscreenFrameCounters.reset()
    godRaysExecutedThisFrame = false
    refractionCapturedThisFrame = false
    val animNowNanos = if (freezeFrameEnabled && lastSimFrameNanos != 0L) lastSimFrameNanos else frameTimeNanos
    currentAnimNowNanos = animNowNanos
    val activeShadowDetail = effectiveShadowDetail
    lib.beginFrame(softwareRendererCaps.maxShaderCompilesPerFrame)
    uniformBuffers.beginFrame()
    lib.updateWarmupPolicy(deviceTier = deviceTier, shadowDetail = activeShadowDetail)
    if (lib.updateShaderProfile(deviceTier)) {
        drawShadowState.reset()
    }
    val tex = textures ?: return
    val env = envPasses ?: return
    val post = postBloomPass
    val aurora = latestAuroraFrame

    sharedPool.pumpAsyncStreams(textureFetcher)
    val preUploaded = tex.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
    if (preUploaded.isNotEmpty()) {
        hudPass?.markTexturesDirty()
    }
    val matVersion = materialFetcher?.completionVersion ?: 0L
    val legacyMatVersion = legacyMaterialFetcher?.completionVersion ?: 0L
    if (matVersion != lastBomMaterialVersion) {
        val bomHiddenChanged = avatarTracker.refreshHiddenClassicSlots(
            session.scene,
            drawn.keys,
            readyAttachmentsVersion = readyAttachmentsVersion,
            materialVersion = matVersion,
            baseColorResolver = ::resolveBaseColorNoFetch,
            faceCountLookup = attachmentFaceCountLookup,
            pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
            isRiggedLookup = attachmentIsRiggedLookup,
        ).isNotEmpty()
        lastBomMaterialVersion = matVersion
        if (bomHiddenChanged) {
            retainedDrawCache.invalidate()
        }
    }
    if (shouldInvalidateDrawCacheForTextures(
            textureUpdateRequiresRebuild = false,
            hasPendingDrawTextures = hasPendingDrawTextures,
            materialVersion = matVersion,
            lastMaterialVersion = lastMaterialCompletionVersion,
            legacyMaterialVersion = legacyMatVersion,
            lastLegacyMaterialVersion = lastLegacyMaterialCompletionVersion,
        )
    ) {
        retainedDrawCache.invalidate()
    }
    lastMaterialCompletionVersion = matVersion
    lastLegacyMaterialCompletionVersion = legacyMatVersion
    syncSplitMaterialPackGenerations()
    syncRetainedDrawCacheRenderFlags()
    val drawListStartNs = System.nanoTime()

    // Step tracked LOADING / REVEALING avatars before getOrRebuild without scanning non-avatar
    // objects, and intersect preUploaded UUIDs with pendingTextureIndex so only affected
    // objects are patched in place.
    scratchAffectedObjectIds.clear()
    stepAvatarReveals(tex, scratchAffectedObjectIds)
    if (preUploaded.isNotEmpty()) {
        val _ = pendingTextureIndex.collectAffectedObjects(preUploaded, scratchAffectedObjectIds)
    }
    // Particle, HUD, terrain, prewarm and direct get paths share the same cache.
    // They can upload a previously missing world texture without returning its UUID here.
    val _ = pendingTextureIndex.collectRecordedUploads(scratchAffectedObjectIds)
    if (scratchAffectedObjectIds.isNotEmpty() && !retainedDrawCache.isDirty) {
        rebuildAffectedObjects(
            tex = tex,
            affectedKeys = scratchAffectedObjectIds,
            abortWhenCacheDirty = true,
        ) { keys, items ->
            val _ = retainedDrawCache.replaceObjectsBatch(keys, items)
        }
        hasPendingDrawTextures =
            pendingTextureIndex.isNotEmpty || hasPendingMaterialsInBuild || tex.uploadsDeferredThisFrame
    }

    @Suppress("ktlint:standard:multiline-expression-wrapping")
    val buckets = retainedDrawCache.getOrRebuild(
        sceneVersion = session.scene.structuralVersion,
        glowOn = glowOn,
        camX = camPos[0],
        camY = camPos[1],
        camZ = camPos[2],
        hasPendingTextures = false,
    ) {
        isBuildingDrawItems = true
        try {
            val pending = buildDrawItems(tex)
            val postUploaded = if (pending && tex.canAcceptForegroundUpload()) {
                sharedPool.pumpAsyncStreams(textureFetcher)
                tex.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
            } else {
                emptySet()
            }
            // A later object's direct get can also upload a texture needed by an earlier
            // object in this same draw-list build, even when the foreground budget is spent.
            scratchAffectedObjectIds.clear()
            val matchedDrain = pendingTextureIndex.collectAffectedObjects(postUploaded, scratchAffectedObjectIds)
            val matchedNotification = pendingTextureIndex.collectRecordedUploads(scratchAffectedObjectIds)
            if (matchedDrain || matchedNotification) {
                rebuildAffectedObjects(
                    tex = tex,
                    affectedKeys = scratchAffectedObjectIds,
                    abortWhenCacheDirty = false,
                ) { keys, items ->
                    spliceObjectsBatchInScratch(scratchDrawItems, keys, items)
                }
            }
            hasPendingDrawTextures =
                pendingTextureIndex.isNotEmpty || hasPendingMaterialsInBuild || tex.uploadsDeferredThisFrame
            scratchDrawItems
        } finally {
            isBuildingDrawItems = false
        }
    }
    frameSyncPhaseNs += (System.nanoTime() - drawListStartNs).coerceAtLeast(0L)

    val lookSnap = cinematicLook
    val splitAvailability = CinematicLook.resolveLiveSplitWipeAvailability(
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
        stereoPreviewEnabled = stereoPreviewEnabled,
        isFilamentBackend = false,
        capturingPanorama = activeFrameCubemapToken.pose != null,
        isGles3PostProcessSupported = useEs3Pipeline && post?.isFboBroken != true,
        deviceTier = deviceTier,
        gpuOverloadedOrConserve = framePacing.isGpuOverloaded ||
            currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
    )
    val resolvedGrade = resolveEffectiveGlesCinematicGrade(
        look = lookSnap,
        comparison = cinematicLookComparison,
        liveSplitWipeAllowed = splitAvailability.available,
        sky = latestEnvSample.sky,
    )
    val grade = resolvedGrade.activeGrade
    val effectiveFilter = resolveEffectiveGlesRenderFilter(renderDebugFilter, lookSnap.isolateSelfOnly, ownLocalId)
    val studioOverride = lookSnap.studioBackdrop.overridesWorldSky
    val clearRgb = resolveGlesClearColor(lookSnap.studioBackdrop, lighting.sky)

    val es3Pipeline = useEs3Pipeline
    val primaryProjector = activeProjectors.firstOrNull()?.projector
    val secondaryProjector = activeProjectors.getOrNull(1)?.projector
    val sunShadowPrograms = resolveGlesSunShadowPrograms(
        lib = lib,
        isEs3 = es3Pipeline,
        shadowDetail = activeShadowDetail,
        batterySaverEnabled = effectiveBatterySaver,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = effectiveThermalThrottling,
        deviceTier = deviceTier,
    )
    val frameEffectsBudget = resolveEffectsBudget()
    currentTexAnimFrameIndex = texAnimFrameCounter++
    currentTexAnimStepDivisor = frameEffectsBudget.textureAnimStepDivisor
    currentMaxTexAnimDistanceMeters = frameEffectsBudget.maxTextureAnimDistanceMeters
    val shadowRenderTerrain = effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null
    val projectorShadowPrograms =
        if (sunShadowPrograms.depth != null) {
            sunShadowPrograms
        } else {
            resolveGlesProjectorShadowPrograms(
                lib = lib,
                isEs3 = es3Pipeline,
                hasActiveProjector = primaryProjector != null,
                shadowDetail = activeShadowDetail,
                batterySaverEnabled = effectiveBatterySaver,
                gpuOverloaded = framePacing.isGpuOverloaded,
                allowSpotShadows = currentBudget.allowSpotShadows,
                sunCascadeReduction = currentBudget.sunCascadeReduction,
                deviceTier = deviceTier,
            )
        }
    val offscreenPlan = planGlesOffscreenPassesForFrame(
        es3Pipeline = es3Pipeline,
        env = env,
        post = post,
        effectiveFilter = effectiveFilter,
        activeShadowDetail = activeShadowDetail,
        shadowRenderTerrain = shadowRenderTerrain,
        sunShadowDepthProgram = sunShadowPrograms.depth,
        projectorShadowDepthProgram = projectorShadowPrograms.depth,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        cubemapActive = activeFrameCubemapToken.pose != null,
        stereoActive = isEffectiveStereoPreviewActive(),
        studioOverride = studioOverride,
        godRaysStrength = aurora.godRaysStrength,
    )
    val sunShadowOpaqueItems = reflectionCulling.filterSunShadowOpaque(buckets.opaque)
    env.renderSunShadowMap(
        depthProgram = sunShadowPrograms.depth,
        riggedDepthProgram = sunShadowPrograms.riggedDepth,
        maskedDepthProgram = sunShadowPrograms.maskedDepth,
        maskedRiggedDepthProgram = sunShadowPrograms.maskedRiggedDepth,
        depthInstancedProgram = sunShadowPrograms.depthInstanced,
        maskedDepthInstancedProgram = sunShadowPrograms.maskedDepthInstanced,
        whiteTextureId = tex.whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = animNowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = es3Pipeline && uniformBuffers.isReady,
        opaqueItems = sunShadowOpaqueItems,
        lighting = lighting,
        focusPos = lastCameraPose.center,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = activeShadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = effectiveBatterySaver,
        renderTerrain = shadowRenderTerrain,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = effectiveThermalThrottling,
        deviceTier = deviceTier,
        structuralVersion = session.scene.structuralVersion,
        hasDynamicSceneMotion = sunShadowSceneMotionDirty,
        counters = offscreenFrameCounters,
        cameraPosX = lastCameraPose.eye.x,
        cameraPosY = lastCameraPose.eye.y,
        cameraPosZ = lastCameraPose.eye.z,
        textureAnimFrameIndex = currentTexAnimFrameIndex,
        textureAnimStepDivisor = frameEffectsBudget.textureAnimStepDivisor,
        maxTextureAnimDistanceMeters = frameEffectsBudget.maxTextureAnimDistanceMeters,
        allowRedraw = offscreenPlan.shouldExecute(OffscreenPassKind.SUN_SHADOW),
    )
    if (env.shadowRedrawnThisFrame || (!env.shadowActiveThisFrame && !offscreenPlan.isDeferred(OffscreenPassKind.SUN_SHADOW))) {
        sunShadowSceneMotionDirty = false
    }
    val projectorShadowOpaqueItems = reflectionCulling.filterProjectorShadowOpaque(buckets.opaque)
    env.renderProjectorShadowMap(
        depthProgram = projectorShadowPrograms.depth,
        riggedDepthProgram = projectorShadowPrograms.riggedDepth,
        maskedDepthProgram = projectorShadowPrograms.maskedDepth,
        maskedRiggedDepthProgram = projectorShadowPrograms.maskedRiggedDepth,
        depthInstancedProgram = projectorShadowPrograms.depthInstanced,
        maskedDepthInstancedProgram = projectorShadowPrograms.maskedDepthInstanced,
        whiteTextureId = tex.whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = animNowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = es3Pipeline && uniformBuffers.isReady,
        opaqueItems = projectorShadowOpaqueItems,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        shadowDetail = activeShadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = effectiveBatterySaver,
        renderTerrain = shadowRenderTerrain,
        allowSpotShadows = currentBudget.allowSpotShadows,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        gpuOverloaded = framePacing.isGpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = session.scene.structuralVersion,
        hasDynamicSceneMotion = projectorShadowSceneMotionDirty,
        counters = offscreenFrameCounters,
        cameraPosX = lastCameraPose.eye.x,
        cameraPosY = lastCameraPose.eye.y,
        cameraPosZ = lastCameraPose.eye.z,
        textureAnimFrameIndex = currentTexAnimFrameIndex,
        textureAnimStepDivisor = frameEffectsBudget.textureAnimStepDivisor,
        maxTextureAnimDistanceMeters = frameEffectsBudget.maxTextureAnimDistanceMeters,
        allowRedraw = offscreenPlan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW),
    )
    if (env.projectorShadowRedrawnThisFrame || (!env.projectorShadowActiveThisFrame && !offscreenPlan.isDeferred(OffscreenPassKind.PROJECTOR_SHADOW))) {
        projectorShadowSceneMotionDirty = false
    }
    projectorUniformBuffers.packShadow(
        enabled = es3Pipeline && env.projectorShadowActiveThisFrame && env.projectorShadowMapTexId != 0,
        viewProj = env.projectorShadowViewProjMatrix,
        shadowMapTexId = env.projectorShadowMapTexId,
        shadowMapSize = env.projectorShadowMapSize,
        activeSlotCount = env.projectorShadowActiveSlotCount,
    )

    val cubemap = activeFrameCubemapToken.pose
    val frameBeaconCuller = if (cubemap != null) null else frustumCuller
    val frameBeaconPose = cubemap ?: lastCameraPose
    val frameCategoryBeacons =
        if (effectiveFilter.hasActiveCategoryBeacons) {
            val effectiveBeaconRangeMeters =
                minOf(effectiveFilter.beaconRangeMeters, effectiveDrawDistanceMeters()).coerceAtLeast(0f)
            categoryBeaconCollector.collect(
                scene = session.scene,
                cameraPosX = frameBeaconPose.eye.x,
                cameraPosY = frameBeaconPose.eye.y,
                cameraPosZ = frameBeaconPose.eye.z,
                cameraLookAtX = frameBeaconPose.center.x,
                cameraLookAtY = frameBeaconPose.center.y,
                cameraLookAtZ = frameBeaconPose.center.z,
                enabledCategoryMask = effectiveFilter.enabledBeaconCategoryMask,
                maxRangeMeters = effectiveBeaconRangeMeters,
                maxBeacons = frameEffectsBudget.maxCategoryBeacons,
                refreshIntervalNs = frameEffectsBudget.categoryBeaconRefreshIntervalNs,
                nowNanos = lastFrameNanos,
                frustumCuller = frameBeaconCuller,
                columnHeightMeters = CATEGORY_BEACON_HEIGHT_METERS,
                columnHalfWidthMeters = effectiveFilter.beaconWidthMeters,
            )
        } else {
            categoryBeaconCollector.clear()
            emptyList()
        }
    session.scene.captureObjectUpdateBlips = effectiveFilter.showObjectUpdates
    val frameObjectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip> =
        if (!effectiveFilter.showObjectUpdates) {
            session.scene.clearObjectUpdateBlips()
            objectUpdateBlipScratch.clear()
            emptyList()
        } else if (cubemap != null) {
            objectUpdateBlipScratch.clear()
            emptyList()
        } else {
            val _ = session.scene.collectActiveObjectUpdateBlips(lastFrameNanos, objectUpdateBlipScratch)
            objectUpdateBlipScratch
        }
    if (cubemap != null) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glClearColor(clearRgb[0], clearRgb[1], clearRgb[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        val side = minOf(viewportWidth, viewportHeight).coerceAtLeast(1)
        val x0 = (viewportWidth - side) / 2
        val y0 = (viewportHeight - side) / 2
        renderWorldViewport(
            x0,
            y0,
            side,
            side,
            cubemap,
            90f,
            1f,
            lib,
            tex,
            env,
            buckets,
            aurora,
            post,
            effectiveFilter = effectiveFilter,
            studioOverride = studioOverride,
            studioBackdrop = lookSnap.studioBackdrop,
            sceneClearRgb = clearRgb,
            directToneMap = true,
            categoryBeacons = frameCategoryBeacons,
            allowScreenSpaceOverlays = false,
            offscreenPlan = offscreenPlan,
        )
        val cubemapViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
        _visionSphere3dDepthActive.value = false
        lastPostPassTelemetry.update(
            usePostComposite = false,
            toneMapper = grade.toneMapper,
            runBloom = false,
            appliedBloomStrength = 0f,
            bloomLevels = 0,
            godRaysActive = godRaysExecutedThisFrame,
            godRaysStrength = aurora.godRaysStrength,
            refractionPassActive = refractionCapturedThisFrame,
            bloomHighlightClamp = 0f,
            viewFogEnabled = cubemapViewFogEnabled,
            viewFogIblColor = cubemapViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f,
        )
    } else if (isEffectiveStereoPreviewActive()) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glClearColor(clearRgb[0], clearRgb[1], clearRgb[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        val halfW = viewportWidth / 2
        val stereoAspect = halfW.toFloat() / viewportHeight.coerceAtLeast(1)
        val (leftEye, rightEye) =
            lastStereoEyes ?: cameraRig.resolveStereoEyes(
                Vec3(targetX, targetY, targetZ),
                avatarEyeHeight = lastAvatarEyeHeight,
                headTrackingPaused = stereoHeadTrackingPaused,
            ).also { lastStereoEyes = it }
        renderWorldViewport(
            0,
            0,
            halfW,
            viewportHeight,
            leftEye,
            fovDegrees,
            stereoAspect,
            lib,
            tex,
            env,
            buckets,
            aurora,
            post,
            effectiveFilter = effectiveFilter,
            studioOverride = studioOverride,
            studioBackdrop = lookSnap.studioBackdrop,
            sceneClearRgb = clearRgb,
            directToneMap = true,
            categoryBeacons = frameCategoryBeacons,
            allowScreenSpaceOverlays = false,
            offscreenPlan = offscreenPlan,
        )
        renderWorldViewport(
            halfW,
            0,
            viewportWidth - halfW,
            viewportHeight,
            rightEye,
            fovDegrees,
            stereoAspect,
            lib,
            tex,
            env,
            buckets,
            aurora,
            post,
            effectiveFilter = effectiveFilter,
            studioOverride = studioOverride,
            studioBackdrop = lookSnap.studioBackdrop,
            sceneClearRgb = clearRgb,
            directToneMap = true,
            categoryBeacons = frameCategoryBeacons,
            allowScreenSpaceOverlays = false,
            offscreenPlan = offscreenPlan,
        )
        val stereoViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
        _visionSphere3dDepthActive.value = false
        lastPostPassTelemetry.update(
            usePostComposite = false,
            toneMapper = grade.toneMapper,
            runBloom = false,
            appliedBloomStrength = 0f,
            bloomLevels = 0,
            godRaysActive = godRaysExecutedThisFrame,
            godRaysStrength = aurora.godRaysStrength,
            refractionPassActive = refractionCapturedThisFrame,
            bloomHighlightClamp = 0f,
            viewFogEnabled = stereoViewFogEnabled,
            viewFogIblColor = stereoViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f,
        )
    } else {
        renderMonoFramePass(
            frameTimeNanos = frameTimeNanos,
            animNowNanos = animNowNanos,
            lib = lib,
            tex = tex,
            env = env,
            post = post,
            aurora = aurora,
            matVersion = matVersion,
            legacyMatVersion = legacyMatVersion,
            buckets = buckets,
            lookSnap = lookSnap,
            splitAvailability = splitAvailability,
            resolvedGrade = resolvedGrade,
            effectiveFilter = effectiveFilter,
            studioOverride = studioOverride,
            clearRgb = clearRgb,
            frameEffectsBudget = frameEffectsBudget,
            offscreenPlan = offscreenPlan,
            frameCategoryBeacons = frameCategoryBeacons,
            frameObjectUpdateBlips = frameObjectUpdateBlips,
        )
    }
    maybeWarmUpDeferredShaders(lib)
}

private fun GlesWorldRenderer.maybeWarmUpDeferredShaders(lib: GlesShaderLibrary) {
    if (shouldRunGlesShaderWarmup(
            allowShaderWarmup = softwareRendererCaps.allowShaderWarmup,
            pointerGestureActive = activeTouchController?.isPointerGestureActive == true,
            capturingCubemap = activeFrameCubemapToken.pose != null,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
        )
    ) {
        if (lib.hasPendingDeferredPrograms) {
            val _ = lib.warmUpNext(GlesShaderLibrary.DEFAULT_WARMUP_PER_FRAME)
        } else if (useEs3Pipeline && uniformBuffers.isInstanceReady && lib.hasPendingInstancedPrograms) {
            val _ = lib.warmUpInstancedNext(GlesShaderLibrary.DEFAULT_WARMUP_PER_FRAME)
        }
    }
    val currentMaxBones = lib.maxBonesForRiggedMesh()
    if (lastAppliedMaxBonesSupported >= 0 && currentMaxBones != lastAppliedMaxBonesSupported) {
        forceSync = true
    }
}

private fun GlesWorldRenderer.planGlesOffscreenPassesForFrame(
    es3Pipeline: Boolean,
    env: GlesEnvironmentPasses,
    post: GlesPostBloomPass?,
    effectiveFilter: RenderDebugFilter,
    activeShadowDetail: Int,
    shadowRenderTerrain: Boolean,
    sunShadowDepthProgram: GlesProgram?,
    projectorShadowDepthProgram: GlesProgram?,
    primaryProjector: app.linkpoint.core.scene.SpotProjector?,
    secondaryProjector: app.linkpoint.core.scene.SpotProjector?,
    cubemapActive: Boolean,
    stereoActive: Boolean,
    studioOverride: Boolean,
    godRaysStrength: Float,
): OffscreenPassFramePlan {
    val thermalThrottling = effectiveThermalThrottling
    val thermalPreThrottle = isThermalPreThrottle
    val moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL
    val powerPolicy = FilamentPowerLoadPolicy(
        batterySaverEnabled = effectiveBatterySaver,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        conserveMode = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        thermalPreThrottle = thermalPreThrottle,
    )
    val sunEligibility = env.evaluateSunShadowRedrawEligibility(
        depthProgram = sunShadowDepthProgram,
        lighting = lighting,
        focusPos = lastCameraPose.center,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = activeShadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = effectiveBatterySaver,
        renderTerrain = shadowRenderTerrain,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        structuralVersion = session.scene.structuralVersion,
        hasDynamicSceneMotion = sunShadowSceneMotionDirty,
    )
    val projectorEligibility = env.evaluateProjectorShadowRedrawEligibility(
        depthProgram = projectorShadowDepthProgram,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        shadowDetail = activeShadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = effectiveBatterySaver,
        renderTerrain = shadowRenderTerrain,
        allowSpotShadows = currentBudget.allowSpotShadows,
        sunCascadeReduction = currentBudget.sunCascadeReduction,
        gpuOverloaded = framePacing.isGpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = session.scene.structuralVersion,
        hasDynamicSceneMotion = projectorShadowSceneMotionDirty,
    )

    var waterEligible = false
    var waterMissingTarget = false
    var localProbeEligible = false
    var localProbePrefiltering = false
    var localProbeMissingTarget = false
    var mirrorEligible = false
    var mirrorMissingTarget = false
    var godRaysEligible = false

    if (!cubemapActive && !stereoActive) {
        val allowOptionalPostForViewport =
            softwareRendererCaps.allowOffscreenPostProcessing &&
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = effectiveBatterySaver,
                    deviceTier = deviceTier,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    thermalThrottling = thermalThrottling,
                    thermalPreThrottle = thermalPreThrottle,
                )
        val structuralVer = reflectionCacheVersion()
        val precheckW = if (lastMonoRenderWidth > 0) lastMonoRenderWidth else viewportWidth
        val precheckH = if (lastMonoRenderHeight > 0) lastMonoRenderHeight else viewportHeight
        val precheckLinearOutput = lastMonoLinearSceneOutput

        val reflPass = waterReflectionPass
        if (reflPass != null && GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true || reflPass.isBroken,
                optionalPostAllowed = allowOptionalPostForViewport,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                showWater = effectiveFilter.showWater,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                cameraZ = lastCameraPose.eye.z,
                waterHeight = lighting.waterHeight,
                allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
                shadowDetail = activeShadowDetail,
            )
        ) {
            val waterVisibleInFrustum = FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lastCameraPose,
                aspect = aspect.coerceAtLeast(0.2f),
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                waterHeight = lighting.waterHeight,
                near = CAMERA_NEAR,
            )
            if (waterVisibleInFrustum) {
                waterMissingTarget = !reflPass.hasValidTargetFor(
                    viewportWidth = precheckW,
                    viewportHeight = precheckH,
                    wantHdrColorTarget = precheckLinearOutput,
                )
                waterEligible = reflPass.shouldRedrawForFrame(
                    viewportWidth = precheckW,
                    viewportHeight = precheckH,
                    wantHdrColorTarget = precheckLinearOutput,
                    currentWaterHeight = lighting.waterHeight,
                    currentPose = lastCameraPose,
                    structuralVersion = structuralVer,
                    moderateLoad = moderateLoad,
                )
            }
        }

        val probePass = localProbeCapturePass
        if (probePass != null && GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true || probePass.isBroken,
                optionalPostAllowed = allowOptionalPostForViewport,
                dynamicSkyIbl = dynamicSkyIbl,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                deviceTier = deviceTier,
                allowLocalProbeCaptureBudget = currentBudget.allowLocalProbeCapture,
            )
        ) {
            val probeObj = enclosingLocalProbeObj
            val probeParams = probeObj?.reflectionProbe
            val probeCenter = if (probeObj != null && probeParams != null && !probeParams.isMirror) {
                session.scene.worldTransform(probeObj)?.first
            } else {
                null
            }
            val pendingWork = probePass.peekPendingWork(
                probeLocalId = probeObj?.localId,
                probeCenter = probeCenter,
                probe = probeParams,
                structuralVersion = structuralVer,
                moderateLoad = moderateLoad,
                allowCapture = true,
                allowDynamicRecapture = !effectiveBatterySaver,
            )
            localProbeEligible = pendingWork != LocalProbeCaptureScheduler.PendingWork.NONE
            localProbePrefiltering = pendingWork == LocalProbeCaptureScheduler.PendingWork.PREFILTER_MIP
            localProbeMissingTarget = localProbeEligible && !probePass.hasReadyTextureFor(probeObj?.localId)
        }

        val mirrorPass = planarMirrorPass
        if (mirrorPass != null && GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true || mirrorPass.isBroken,
                optionalPostAllowed = allowOptionalPostForViewport,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                hasReflectionProbes = session.scene.hasReflectionProbes,
                deviceTier = deviceTier,
                allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
                shadowDetail = activeShadowDetail,
            )
        ) {
            val visibleMirror = reflectionCulling.activePlanarMirror ?: PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = lastCameraPose.eye,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                culler = frustumCuller,
            )
            if (visibleMirror != null) {
                val mirrorCaptureColorSpace = resolveGlesOffscreenReflectionCaptureColorSpace(
                    sceneLinearOutput = precheckLinearOutput,
                )
                mirrorMissingTarget = !mirrorPass.hasValidTargetFor(
                    viewportWidth = precheckW,
                    viewportHeight = precheckH,
                    wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                ) || mirrorPass.lastRenderedMirrorLocalId != visibleMirror.localId
                mirrorEligible = mirrorPass.shouldRedrawForFrame(
                    viewportWidth = precheckW,
                    viewportHeight = precheckH,
                    wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                    activeMirrorLocalId = visibleMirror.localId,
                    currentPose = lastCameraPose,
                    structuralVersion = structuralVer,
                    moderateLoad = moderateLoad,
                )
            }
        }

        godRaysEligible = post != null &&
            softwareRendererCaps.allowOffscreenPostProcessing &&
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = effectiveFilter.showSky,
                studioOverride = studioOverride,
                showGodRays = effectiveFilter.showGodRays,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                godRaysStrength = godRaysStrength,
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = thermalThrottling,
                thermalPreThrottle = thermalPreThrottle,
            )
    }

    return offscreenPassCoordinator.planFrame(
        GlesOffscreenFramePassCandidates(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            powerPolicy = powerPolicy,
            moderateLoad = moderateLoad,
            gpuBackpressure = framePacing.isGpuOverloaded,
            sunShadowEligible = sunEligibility.eligible,
            sunShadowCascadeCount = sunEligibility.cascadeCount,
            sunShadowMissingTarget = sunEligibility.missingTarget,
            projectorShadowEligible = projectorEligibility.eligible,
            projectorShadowSlotCount = projectorEligibility.slotCount,
            projectorShadowMissingTarget = projectorEligibility.missingTarget,
            waterPlanarReflectionEligible = waterEligible,
            waterPlanarReflectionMissingTarget = waterMissingTarget,
            localProbeEligible = localProbeEligible,
            localProbePrefiltering = localProbePrefiltering,
            localProbeMissingTarget = localProbeMissingTarget,
            planarMirrorEligible = mirrorEligible,
            planarMirrorMissingTarget = mirrorMissingTarget,
            godRaysEligible = godRaysEligible,
        ),
    )
}

private fun GlesWorldRenderer.renderMonoFramePass(
    frameTimeNanos: Long,
    animNowNanos: Long,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    post: GlesPostBloomPass?,
    aurora: AuroraAtmosphereFrame,
    matVersion: Long,
    legacyMatVersion: Long,
    buckets: GlesDrawListBuckets<GlesMeshBuffer>,
    lookSnap: CinematicLookSettings,
    splitAvailability: LiveSplitWipeAvailability,
    resolvedGrade: GlesResolvedCinematicGrade,
    effectiveFilter: RenderDebugFilter,
    studioOverride: Boolean,
    clearRgb: FloatArray,
    frameEffectsBudget: ResolvedEffectsBudget,
    offscreenPlan: OffscreenPassFramePlan,
    frameCategoryBeacons: List<CategoryBeacon>,
    frameObjectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip>,
) {
    val grade = resolvedGrade.activeGrade
    if (lastStereoEyes != null) {
        lastStereoEyes = null
        attachedSurface?.invalidateVirtualNodes()
    }
    val isEs3 = useEs3Pipeline
    val fboBroken = post?.isFboBroken == true
    val profile = resolveActiveRenderResolutionProfile()
    val forceScaleUpdate = renderScaleDirty
    renderScaleDirty = false
    val targetScale =
        renderScaleController.update(
            profile = profile,
            isEs3 = isEs3,
            fboBroken = fboBroken,
            emaFrameTimeMs = currentBudget.emaFrameTimeMs,
            targetFrameTimeMs = currentBudget.targetFrameTimeMs,
            nowNanos = frameTimeNanos,
            forceImmediate = forceScaleUpdate,
        )
    val thermalThrottling = effectiveThermalThrottling
    val thermalPreThrottle = isThermalPreThrottle
    val postProcessingSupported =
        isEs3 && !fboBroken && softwareRendererCaps.allowOffscreenPostProcessing && !pictureInPictureMode
    val allowOptionalPost = softwareRendererCaps.allowOffscreenPostProcessing &&
        isGlesOptionalPostAllowed(
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = thermalThrottling,
            thermalPreThrottle = thermalPreThrottle,
        ) && !pictureInPictureMode
    val allowCoreAntiAliasing = softwareRendererCaps.allowOffscreenPostProcessing &&
        isGlesOptionalPostAllowed(
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = thermalThrottling,
        ) && !pictureInPictureMode
    val isScaled = softwareRendererCaps.allowOffscreenPostProcessing &&
        shouldUseGlesOffscreenScaledScene(
            isEs3 = isEs3,
            fboBroken = fboBroken,
            targetScale = targetScale,
            deviceTier = deviceTier,
            fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied,
            allowOptionalPost = allowOptionalPost,
        )
    val resolvedQualityPost = resolveGlesQualityPostOptions(
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        dynamicSkyIbl = dynamicSkyIbl,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = thermalThrottling,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        deviceTier = deviceTier,
        gpuOverloaded = framePacing.isGpuOverloaded,
        postProcessingSupported = postProcessingSupported,
    )
    val activeSsaoQuality = resolvedQualityPost.ssaoQuality
    val activeSsrEnabled = resolvedQualityPost.ssrEnabled
    val activeAdaptiveExposure = resolveGlesAdaptiveExposureEnabled(
        requestedEnabled = adaptiveExposureEnabled,
        isEs3 = isEs3,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalPreThrottle = thermalPreThrottle,
    )
    val ssaoRequested = activeSsaoQuality != app.linkpoint.viewer.world.SsaoQuality.OFF
    val depthTexUnsupported = post?.isDepthTexUnsupported == true
    val wantVisionSphere = isVisionSphereRenderActive()
    val wantVisionSphereDepth = wantVisionSphere && postProcessingSupported && !depthTexUnsupported
    val gradeToneMapperActive =
        grade.toneMapper != ToneMapperCurve.NEUTRAL ||
            (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.let { it.toneMapper != ToneMapperCurve.NEUTRAL } == true)
    val gradeActive =
        grade.active || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.active == true)
    val dofRequested =
        allowOptionalPost &&
            postProcessingSupported &&
            !depthTexUnsupported &&
            (grade.dofEnabled || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.dofEnabled == true))
    val depthTextureRequiredForPost =
        dofRequested ||
            ((ssaoRequested || activeSsrEnabled) && allowOptionalPost && postProcessingSupported && !depthTexUnsupported) ||
            wantVisionSphereDepth
    val exposurePostActive =
        activeAdaptiveExposure || (adaptiveExposureEv.isFinite() && kotlin.math.abs(adaptiveExposureEv) > 1e-4f)
    val depthPostActive = (ssaoRequested || activeSsrEnabled) && !depthTexUnsupported
    val hasPostCompositeInputs =
        (allowOptionalPost && (aurora.bloomEnabled || gradeActive || gradeToneMapperActive || exposurePostActive || depthPostActive)) ||
            wantVisionSphereDepth
    val hdrColorTargetRequested = allowOptionalPost && postProcessingSupported && hasPostCompositeInputs
    val aaPlan = GlesAntiAliasingPolicy.resolve(
        requestedMode = antiAliasingMode,
        isEs3 = isEs3,
        maxSamples = glContext.maxSamples,
        fboBroken = fboBroken,
        dofActive = dofRequested,
        depthTextureRequired = depthTextureRequiredForPost,
        isSoftwareRenderer = softwareRendererCaps.isSoftwareRenderer,
        allowOptionalPost = allowCoreAntiAliasing,
        msaaUnsupported = post?.isMsaaUnsupported == true,
        es2EglMsaaSamples = glContext.eglConfigSamples,
        preferHdrColorTarget = hdrColorTargetRequested,
        maxHdrSamples = glContext.maxHdrMsaaSamples,
        hdrMsaaUnsupported = post?.isHdrMsaaUnsupported == true,
    )
    val postBloomProgram = resolveGlesOffscreenPostProgram(
        lib = lib,
        isEs3 = isEs3,
        fboBroken = fboBroken,
        bloomEnabled = aurora.bloomEnabled,
        gradeActive = gradeActive,
        allowOptionalPost = allowOptionalPost,
        ssaoActive = ssaoRequested,
        ssrEnabled = activeSsrEnabled,
        adaptiveExposureActive = activeAdaptiveExposure,
        depthTexUnsupported = depthTexUnsupported,
        toneMapperActive = gradeToneMapperActive,
        adaptiveExposureEv = adaptiveExposureEv,
        visionSphereActive = wantVisionSphereDepth,
        postProcessingSupported = postProcessingSupported,
        fxaaActive = aaPlan.useFxaa,
        allowCoreAntiAliasing = allowCoreAntiAliasing,
    )
    val wantOffscreenPost = postBloomProgram != null && hasPostCompositeInputs
    val allowOptionalPostPasses = wantOffscreenPost && allowOptionalPost
    val wantBloom = allowOptionalPostPasses && aurora.bloomEnabled
    val wantDofDepth = allowOptionalPostPasses &&
        (grade.dofEnabled || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.dofEnabled == true))
    val wantFxaaOnly = aaPlan.useFxaa && !wantOffscreenPost && postBloomProgram != null
    val wantFxaaLdrTarget = aaPlan.useFxaa && wantOffscreenPost
    val wantWaterRefraction = shouldUseGlesWaterRefraction(
        isEs3 = isEs3,
        fboBroken = fboBroken,
        allowOptionalPost = allowOptionalPost,
        deviceTier = deviceTier,
        allowWaterRefractionBudget = currentBudget.allowWaterRefraction,
        showWater = effectiveFilter.showWater,
        isolatedLocalId = effectiveFilter.isolatedLocalId,
        hasTransmissiveItems = buckets.transmissive.isNotEmpty(),
    )
    val wantParticleSoftDepth = shouldUseGlesParticleSoftDepthFade(
        isEs3 = isEs3,
        fboBroken = fboBroken,
        depthTexUnsupported = depthTexUnsupported,
        allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
        pictureInPictureMode = pictureInPictureMode,
        hasActiveParticles = particleBatches.isNotEmpty,
        deviceTier = deviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        thermalPreThrottle = thermalPreThrottle,
    )
    val wantGodRays = shouldDrawGlesGodRays(
        allowScreenSpaceOverlays = !stereoPreviewEnabled,
        showSky = effectiveFilter.showSky,
        studioOverride = studioOverride,
        showGodRays = effectiveFilter.showGodRays,
        isolatedLocalId = effectiveFilter.isolatedLocalId,
        godRaysStrength = aurora.godRaysStrength,
        batterySaverEnabled = effectiveBatterySaver,
        deviceTier = deviceTier,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        thermalPreThrottle = thermalPreThrottle,
    )
    val wantGodRaysDepth = shouldUseGlesGodRaysDepthOcclusion(
        isEs3 = isEs3,
        fboBroken = fboBroken,
        depthTexUnsupported = depthTexUnsupported,
        allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
        pictureInPictureMode = pictureInPictureMode,
        drawGodRays = wantGodRays,
        deviceTier = deviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
        gpuOverloaded = framePacing.isGpuOverloaded,
        thermalThrottling = thermalThrottling,
        thermalPreThrottle = thermalPreThrottle,
    )
    val wantOffscreenScene =
        wantOffscreenPost || aaPlan.requiresOffscreenScene || isScaled || wantWaterRefraction || wantParticleSoftDepth || wantGodRaysDepth || wantVisionSphereDepth
    val needSceneResolveTarget = wantOffscreenPost || isScaled || wantWaterRefraction
    val (sceneW, sceneH) = resolveGlesOffscreenSceneDimensions(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        targetScale = targetScale,
        wantOffscreenScene = wantOffscreenScene,
        fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied,
    )
    val usingOffscreen =
        post?.beginScenePass(
            sceneWidth = sceneW,
            sceneHeight = sceneH,
            wantOffscreenScene = wantOffscreenScene,
            wantBloom = wantBloom,
            wantDofDepth = wantDofDepth,
            wantHdrColorTarget = allowOptionalPostPasses,
            wantWaterRefraction = wantWaterRefraction,
            wantSsao = allowOptionalPostPasses && ssaoRequested,
            wantSsr = allowOptionalPostPasses && activeSsrEnabled,
            wantParticleDepthSnapshot = wantParticleSoftDepth || wantGodRaysDepth,
            wantVisionSphereDepth = wantVisionSphereDepth,
            wantMsaaSamples = aaPlan.msaaSamples,
            wantFxaaLdrTarget = wantFxaaLdrTarget,
            needSceneResolveTarget = needSceneResolveTarget,
        ) == true
    val refractionMapsAllowedNow =
        deviceTier != DeviceTier.CONSTRAINED &&
            allowOptionalPost &&
            post?.isWaterRefractionReady == true
    when (evaluateGlesRefractionMapTransition(lastGlesRefractionMapsAllowed, refractionMapsAllowedNow)) {
        GlesRefractionMapTransition.DISABLED -> {
            splitTransmissionThicknessPackCache.clear()
            if (splitTransmissionThicknessGpuCache.size > 0) {
                splitTransmissionThicknessGpuCache.clear()
            }
            retainedDrawCache.invalidate()
        }

        GlesRefractionMapTransition.ENABLED -> {
            retainedDrawCache.invalidate()
            forceSync = true
        }

        GlesRefractionMapTransition.UNCHANGED -> Unit
    }
    lastGlesRefractionMapsAllowed = refractionMapsAllowedNow
    val fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied
    val observedSurfaceScale = surfaceScaleState.observedScale(viewportWidth, viewportHeight)
    val usesFixedSurfaceScaling = fixedSurfaceScaled ||
        (
            (!isEs3 || fboBroken || !softwareRendererCaps.allowOffscreenPostProcessing || deviceTier == DeviceTier.CONSTRAINED) &&
                observedSurfaceScale < 0.999f
            )
    val effectiveScale =
        when {
            usesFixedSurfaceScaling -> observedSurfaceScale
            usingOffscreen -> targetScale
            else -> 1.0f
        }
    val dynamicResActive =
        (isEs3 && softwareRendererCaps.allowOffscreenPostProcessing && post?.isFboBroken != true && profile.enabled) ||
            (usesFixedSurfaceScaling && effectiveScale < 0.999f)
    syncAppliedRenderScaleStats(scale = effectiveScale, dynamicResActive = dynamicResActive)

    val renderW = if (usingOffscreen) sceneW else viewportWidth
    val renderH = if (usingOffscreen) sceneH else viewportHeight
    val hdrColorTargetActive = usingOffscreen && post.isHdrColorTargetActive
    val usePostComposite =
        usingOffscreen &&
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = usingOffscreen,
                wantOffscreenPost = wantOffscreenPost,
                isHdrColorTargetActive = hdrColorTargetActive,
            )
    val sceneColorSpace =
        GlesPostBloomPass.resolveSceneColorSpace(
            usePostComposite = usePostComposite,
            isHdrColorTargetActive = hdrColorTargetActive,
        )
    val activeClearRgb =
        resolveGlesClearColor(
            lookSnap.studioBackdrop,
            lighting.sky,
            linearOutput = sceneColorSpace.linearOutput,
        )

    GLES20.glClearColor(activeClearRgb[0], activeClearRgb[1], activeClearRgb[2], 1f)
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    GLES20.glDepthFunc(GLES20.GL_LESS)
    lastMonoRenderWidth = renderW
    lastMonoRenderHeight = renderH
    lastMonoLinearSceneOutput = sceneColorSpace.linearOutput
    renderWorldViewport(
        0,
        0,
        renderW,
        renderH,
        lastCameraPose,
        fovDegrees,
        aspect,
        lib,
        tex,
        env,
        buckets,
        aurora,
        post,
        effectiveFilter = effectiveFilter,
        studioOverride = studioOverride,
        studioBackdrop = lookSnap.studioBackdrop,
        sceneClearRgb = activeClearRgb,
        directToneMap = sceneColorSpace.directToneMap,
        categoryBeacons = frameCategoryBeacons,
        allowScreenSpaceOverlays = true,
        objectUpdateBlips = frameObjectUpdateBlips,
        offscreenPlan = offscreenPlan,
    )
    if (usePostComposite) {
        val liveDofTargetDistance = if (wantDofDepth) {
            val dofGrade = if (grade.dofEnabled) grade else (resolvedGrade.referenceGrade ?: grade)
            val resolvedDistance = resolveLiveDofFocusDistanceForFrame(
                grade = dofGrade,
                nowNanos = animNowNanos,
            )
            if (CinematicLook.shouldUpdateLiveDofFocusDistance(appliedDofFocusDistanceMeters, resolvedDistance)) {
                appliedDofFocusDistanceMeters = resolvedDistance
                _liveDofFocusDistanceMeters.value = resolvedDistance
            }
            appliedDofFocusDistanceMeters
        } else {
            null
        }
        val visionSphereState = rlvaVisionSphere
        post.finishAndComposite(
            program = postBloomProgram,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            frame = aurora,
            grade = grade,
            cameraNear = CAMERA_NEAR,
            cameraFar = CAMERA_FAR,
            cameraTargetDistanceMeters = liveDofTargetDistance,
            ssaoQuality = activeSsaoQuality,
            ssrEnabled = activeSsrEnabled,
            adaptiveExposureEnabled = activeAdaptiveExposure,
            adaptiveExposureEv = adaptiveExposureEv,
            fovDegrees = fovDegrees,
            aspect = aspect,
            counters = offscreenFrameCounters,
            referenceGrade = resolvedGrade.referenceGrade,
            splitWipeEnabled = resolvedGrade.splitWipeEnabled,
            splitWipeRatio = resolvedGrade.splitRatio,
            visionSphere = visionSphereState,
            visionSphereEnabled = wantVisionSphereDepth,
            visionSphereOriginView = GlesPostBloomPass.resolveVisionSphereOriginView(visionSphereState, viewMat, lastAvatarHeadWorld),
            allowOptionalPost = allowOptionalPost,
            fxaaEnabled = aaPlan.useFxaa,
        )
    } else if (usingOffscreen && wantFxaaOnly && !post.isMsaaActive) {
        post.finishAndFxaaToDefault(
            program = postBloomProgram,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            counters = offscreenFrameCounters,
        )
    } else if (usingOffscreen) {
        post.finishAndBlitToDefault(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
        )
    }
    val glesViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
    val glesViewFogIblColor = glesViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f
    val livePostCompositeActive = usePostComposite && post.lastCompositeExecuted
    _visionSphere3dDepthActive.value = wantVisionSphereDepth && livePostCompositeActive && post.isSceneDepthTexAllocated
    val liveBloomActive = livePostCompositeActive && post.lastBloomExecuted
    lastPostPassTelemetry.update(
        usePostComposite = livePostCompositeActive,
        toneMapper = if (allowOptionalPost) grade.toneMapper else ToneMapperCurve.NEUTRAL,
        runBloom = liveBloomActive,
        appliedBloomStrength = if (livePostCompositeActive) post.lastAppliedBloomStrength else 0f,
        bloomLevels = if (livePostCompositeActive) post.lastBloomLevels else 0,
        godRaysActive = godRaysExecutedThisFrame,
        godRaysStrength = aurora.godRaysStrength,
        refractionPassActive = refractionCapturedThisFrame,
        bloomHighlightClamp = if (liveBloomActive) FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP else 0f,
        viewFogEnabled = glesViewFogEnabled,
        viewFogIblColor = glesViewFogIblColor,
    )
    if (!pictureInPictureMode && hudControls.canShowHud()) {
        val hudDrawStartNs = System.nanoTime()
        val hudChanged = glesTraceSection("Linkpoint.HudRender") {
            hudPass?.syncAndDraw(
                program = lib[GlesShaderProgramId.HUD],
                visibleHudIds = effectiveVisibleHudIds,
                transformFor = ::hudTransformFor,
                elapsedSeconds = elapsedSeconds,
                nowNanos = animNowNanos,
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = multiHudState.stateRevision,
                materialCompletionVersion = matVersion,
                legacyMaterialCompletionVersion = legacyMatVersion,
                mediaFrameCreated = hudMediaFrameCreatedThisFrame,
                allowStreamPoll = hudStreamPollAllowed,
                counters = frameCounters,
                hudTextureAnimStepDivisor = frameEffectsBudget.hudTextureAnimStepDivisor,
            ) == true
        }
        frameUiPhaseNs += (System.nanoTime() - hudDrawStartNs).coerceAtLeast(0L)
        if (hudChanged) {
            attachedSurface?.invalidateVirtualNodes()
        }
    }
    hudMediaFrameCreatedThisFrame = false
    hudStreamPollAllowed = false
}
