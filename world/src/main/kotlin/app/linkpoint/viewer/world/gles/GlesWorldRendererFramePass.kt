package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.Matrix
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

internal fun GlesWorldRenderer.renderFrame(frameTimeNanos: Long) {
    val lib = shaders ?: return
    frameCounters.reset()
    godRaysExecutedThisFrame = false
    refractionCapturedThisFrame = false
    val animNowNanos = if (freezeFrameEnabled && lastSimFrameNanos != 0L) lastSimFrameNanos else frameTimeNanos
    currentAnimNowNanos = animNowNanos
    val activeShadowDetail = if (softwareRendererCaps.allowShadowMaps) shadowDetail else 0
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
    val currentSplitSpecularReadyGeneration = splitSpecularPackCache.readyGeneration
    if (currentSplitSpecularReadyGeneration != lastSplitSpecularReadyGeneration) {
        lastSplitSpecularReadyGeneration = currentSplitSpecularReadyGeneration
        retainedDrawCache.invalidate()
    }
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
            affectedIds = scratchAffectedObjectIds,
            abortWhenCacheDirty = true,
        ) { id, items ->
            val _ = retainedDrawCache.replaceObjectItems(id, items)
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
                    affectedIds = scratchAffectedObjectIds,
                    abortWhenCacheDirty = false,
                ) { id, items ->
                    spliceObjectItemsInScratch(scratchDrawItems, id, items)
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
        thermalThrottling = isThermalThrottling,
        deviceTier = deviceTier,
    )
    val shadowRenderTerrain = effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null
    val mainShadowOpaqueItems = reflectionCulling.filterMainOpaque(buckets.opaque)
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
        opaqueItems = mainShadowOpaqueItems,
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
        thermalThrottling = isThermalThrottling,
        deviceTier = deviceTier,
        structuralVersion = session.scene.structuralVersion,
        hasDynamicSceneMotion = sunShadowSceneMotionDirty,
        counters = frameCounters,
    )
    if (env.shadowRedrawnThisFrame || !env.shadowActiveThisFrame) {
        sunShadowSceneMotionDirty = false
    }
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
        opaqueItems = mainShadowOpaqueItems,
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
        counters = frameCounters,
    )
    if (env.projectorShadowRedrawnThisFrame || !env.projectorShadowActiveThisFrame) {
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
    val frameEffectsBudget = resolveEffectsBudget()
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
        val thermalThrottling = isThermalThrottling
        val postProcessingSupported =
            isEs3 && !fboBroken && softwareRendererCaps.allowOffscreenPostProcessing && !pictureInPictureMode
        val allowOptionalPost = softwareRendererCaps.allowOffscreenPostProcessing &&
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
        val activeAdaptiveExposure = adaptiveExposureEnabled
        val ssaoRequested = activeSsaoQuality != app.linkpoint.viewer.world.SsaoQuality.OFF
        val depthTexUnsupported = post?.isDepthTexUnsupported == true
        val wantVisionSphere = isVisionSphereRenderActive()
        val wantVisionSphereDepth = wantVisionSphere && postProcessingSupported && !depthTexUnsupported
        val gradeToneMapperActive =
            grade.toneMapper != ToneMapperCurve.NEUTRAL ||
                (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.let { it.toneMapper != ToneMapperCurve.NEUTRAL } == true)
        val postBloomProgram = resolveGlesOffscreenPostProgram(
            lib = lib,
            isEs3 = isEs3,
            fboBroken = fboBroken,
            bloomEnabled = aurora.bloomEnabled,
            gradeActive = grade.active || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.active == true),
            allowOptionalPost = allowOptionalPost,
            ssaoActive = ssaoRequested,
            ssrEnabled = activeSsrEnabled,
            adaptiveExposureActive = activeAdaptiveExposure,
            depthTexUnsupported = depthTexUnsupported,
            toneMapperActive = gradeToneMapperActive,
            adaptiveExposureEv = adaptiveExposureEv,
            visionSphereActive = wantVisionSphereDepth,
            postProcessingSupported = postProcessingSupported,
        )
        val wantOffscreenPost = postBloomProgram != null
        val allowOptionalPostPasses = wantOffscreenPost && allowOptionalPost
        val wantBloom = allowOptionalPostPasses && aurora.bloomEnabled
        val wantDofDepth = allowOptionalPostPasses &&
            (grade.dofEnabled || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.dofEnabled == true))
        val wantWaterRefraction = shouldUseGlesWaterRefraction(
            isEs3 = isEs3,
            fboBroken = fboBroken,
            allowOptionalPost = allowOptionalPost,
            deviceTier = deviceTier,
            allowWaterRefractionBudget = currentBudget.allowWaterRefraction,
            showWater = effectiveFilter.showWater,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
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
        )
        val wantOffscreenScene = wantOffscreenPost || isScaled || wantWaterRefraction || wantParticleSoftDepth || wantGodRaysDepth || wantVisionSphereDepth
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
            ) == true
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
        )
        if (usePostComposite) {
            val liveDofTargetDistance = if (wantDofDepth) {
                val dofGrade = if (grade.dofEnabled) grade else (resolvedGrade.referenceGrade ?: grade)
                val cameraTargetDistance = CinematicLook.computeAutoFocusDistanceMeters(
                    pose = lastCameraPose,
                    fallbackMeters = dofGrade.dofFocusDistanceMeters,
                )
                val resolvedDistance = CinematicLook.resolveLiveDofFocusDistanceMeters(
                    grade = dofGrade,
                    cameraTargetDistanceMeters = cameraTargetDistance,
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
                counters = frameCounters,
                referenceGrade = resolvedGrade.referenceGrade,
                splitWipeEnabled = resolvedGrade.splitWipeEnabled,
                splitWipeRatio = resolvedGrade.splitRatio,
                visionSphere = visionSphereState,
                visionSphereEnabled = wantVisionSphereDepth,
                visionSphereOriginView = GlesPostBloomPass.resolveVisionSphereOriginView(visionSphereState, viewMat, lastAvatarHeadWorld),
                allowOptionalPost = allowOptionalPost,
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

internal fun GlesWorldRenderer.renderWorldViewport(
    vx: Int,
    vy: Int,
    vw: Int,
    vh: Int,
    pose: CameraPose,
    fov: Float,
    vpAspect: Float,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    buckets: GlesDrawListBuckets<GlesMeshBuffer>,
    aurora: AuroraAtmosphereFrame,
    post: GlesPostBloomPass?,
    effectiveFilter: RenderDebugFilter,
    studioOverride: Boolean,
    studioBackdrop: StudioBackdropMode,
    sceneClearRgb: FloatArray,
    directToneMap: Boolean,
    categoryBeacons: List<CategoryBeacon>,
    allowScreenSpaceOverlays: Boolean = true,
) {
    GLES20.glViewport(vx, vy, vw, vh)
    viewCamPos[0] = pose.eye.x
    viewCamPos[1] = pose.eye.y
    viewCamPos[2] = pose.eye.z
    Matrix.setLookAtM(
        viewMat,
        0,
        pose.eye.x,
        pose.eye.y,
        pose.eye.z,
        pose.center.x,
        pose.center.y,
        pose.center.z,
        pose.up.x,
        pose.up.y,
        pose.up.z,
    )
    Matrix.perspectiveM(projMat, 0, fov, vpAspect.coerceAtLeast(0.1f), CAMERA_NEAR, CAMERA_FAR)
    Matrix.multiplyMM(viewProjMat, 0, projMat, 0, viewMat, 0)

    val es3Pipeline = useEs3Pipeline
    val instancingEnabled = es3Pipeline && uniformBuffers.isReady && uniformBuffers.isInstanceReady
    if (es3Pipeline && uniformBuffers.isReady) {
        uniformBuffers.uploadFrame(
            viewProj = viewProjMat,
            fogColor = aurora.skyFogHorizonColor,
            waterHeight = lighting.waterHeight,
            fogDensity = aurora.skyFogDensity,
            fogHeightFalloff = aurora.skyFogHeightFalloff,
            bloomStrength = aurora.bloomStrength,
            toneMapEnabled = if (directToneMap) 1f else 0f,
            fogInscatter = aurora.fogInscatterColor,
            waterFogColor = lighting.fogColor,
            waterFogDensity = lighting.fogDensity,
            waterFogKS = lighting.fogKS,
            camPos = viewCamPos,
            lightCount = activeLights.size,
            lightDir = lighting.lightDir,
            lightColor = lighting.lightColor,
            ambientColor = lighting.ambient,
            lightPosRange = lightPosRangeBuf,
            lightColorInt = lightColorIntBuf,
        )
    }

    val linearSceneOutput = !directToneMap
    val shaderTimeSeconds = wrapGlesShaderTime(elapsedSeconds)
    val allowOptionalPostForViewport =
        softwareRendererCaps.allowOffscreenPostProcessing &&
            isGlesOptionalPostAllowed(
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = isThermalThrottling,
            )

    // 0. Optional half-resolution ES 3.0 planar water reflection pass (before main opaque rendering)
    val canRunPlanarReflection =
        GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
            isEs3 = es3Pipeline,
            fboBroken = post?.isFboBroken == true,
            optionalPostAllowed = allowOptionalPostForViewport,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = stereoPreviewEnabled,
            cubemapOverrideActive = cubemapPoseOverride != null,
            showWater = effectiveFilter.showWater,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
            cameraZ = viewCamPos[2],
            waterHeight = lighting.waterHeight,
        )
    val reflPass = waterReflectionPass
    if (reflPass != null) {
        val reflRestoreFbo = post?.activeSceneFboId ?: 0
        if (!es3Pipeline || post?.isFboBroken == true || !allowOptionalPostForViewport ||
            pictureInPictureMode || !effectiveFilter.showWater
        ) {
            reflPass.releaseTargets()
        } else if (!canRunPlanarReflection) {
            reflPass.markSkippedThisFrame()
        } else if (reflPass.beginPass(vw, vh, wantHdrColorTarget = linearSceneOutput, restoreFbo = reflRestoreFbo)) {
            runWithMirroredWindingGuard(
                setFrontFace = GLES20::glFrontFace,
                setOffscreenReflectionPassActive = { offscreenReflectionPassActive = it },
                onCompleted = {
                    reflPass.endPass(
                        restoreFbo = reflRestoreFbo,
                        restoreViewportX = vx,
                        restoreViewportY = vy,
                        restoreWidth = vw,
                        restoreHeight = vh,
                    )
                },
                onAborted = {
                    reflPass.markSkippedThisFrame()
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, reflRestoreFbo)
                    GLES20.glViewport(vx, vy, vw.coerceAtLeast(1), vh.coerceAtLeast(1))
                },
            ) {
                val reflCamPos = reflectionCulling.reflCamPos
                val reflectionClipZ = reflectionCulling.prepareReflectionPassMatrices(viewMat, projMat, skyViewMat, viewCamPos, lighting.waterHeight)
                val suppressReflUnderwaterFog =
                    GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(viewCamPos[2], reflCamPos[2], lighting.waterHeight)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthFunc(GLES20.GL_LESS)
                GLES20.glDepthMask(true)
                if (es3Pipeline && uniformBuffers.isReady) {
                    uniformBuffers.uploadFrame(
                        viewProj = reflectionCulling.reflViewProjMat,
                        fogColor = aurora.skyFogHorizonColor,
                        waterHeight = lighting.waterHeight,
                        fogDensity = aurora.skyFogDensity,
                        fogHeightFalloff = aurora.skyFogHeightFalloff,
                        bloomStrength = aurora.bloomStrength,
                        toneMapEnabled = if (directToneMap) 1f else 0f,
                        fogInscatter = aurora.fogInscatterColor,
                        waterFogColor = lighting.fogColor,
                        waterFogDensity = lighting.fogDensity,
                        waterFogKS = lighting.fogKS,
                        camPos = reflCamPos,
                        lightCount = activeLights.size,
                        lightDir = lighting.lightDir,
                        lightColor = lighting.lightColor,
                        ambientColor = lighting.ambient,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        waterClipZ = reflectionClipZ,
                        suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                    )
                }
                if (effectiveFilter.showSky && !studioOverride) {
                    env.drawSky(
                        lib[GlesShaderProgramId.SKY],
                        reflectionCulling.reflSkyViewProjMat,
                        shaderTimeSeconds,
                        aurora,
                        directToneMap = directToneMap,
                        allowAurora = false,
                        counters = frameCounters,
                    )
                }
                if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                    env.drawTerrain(
                        lib[GlesShaderProgramId.TERRAIN],
                        reflectionCulling.reflViewProjMat,
                        lighting,
                        reflCamPos,
                        aurora,
                        linearOutput = linearSceneOutput,
                        frustumCuller = reflectionCulling.reflectionFrustumCuller,
                        maxDrawDistance = effectiveDrawDistanceMeters(),
                        uboReady = es3Pipeline && uniformBuffers.isReady,
                        lightCount = activeLights.size,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        projectors = activeProjectors,
                        projectorBuffers = projectorUniformBuffers,
                        counters = frameCounters,
                        skyIbl = skyIblManager,
                        iblAmbiance = localProbeAmbiance.currentAmbiance,
                        waterClipZ = reflectionClipZ,
                        suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                    )
                }
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
                GLES20.glEnable(GLES20.GL_CULL_FACE)
                GLES20.glCullFace(GLES20.GL_BACK)
                val reflOpaque = reflectionCulling.filterReflectionOpaque(buckets.opaque)
                val reflOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                    sourceOpaque = buckets.opaque,
                    sourceBatches = buckets.opaqueBatches,
                    filteredOpaque = reflOpaque,
                    scratch = filteredOpaqueBatchScratch,
                    instancingEnabled = instancingEnabled,
                )
                val reflTransparent =
                    if (GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                            deviceTier = deviceTier,
                            gpuOverloaded = framePacing.isGpuOverloaded,
                            thermalThrottling = isThermalThrottling,
                            budgetTier = currentBudget.tier,
                        )
                    ) {
                        reflectionCulling.filterReflectionTransparent(buckets.transparent)
                    } else {
                        emptyList()
                    }
                offscreenReflectionPassActive = true
                drawBucket(
                    reflOpaque,
                    lib,
                    tex,
                    env,
                    aurora,
                    directToneMap,
                    isTransparentPass = false,
                    cameraPos = reflCamPos,
                    viewProj = reflectionCulling.reflViewProjMat,
                    batches = reflOpaqueBatches,
                    counters = frameCounters,
                    suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                )
                if (reflTransparent.isNotEmpty()) {
                    GLES20.glEnable(GLES20.GL_BLEND)
                    GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                    GLES20.glDepthMask(false)
                    GLES20.glEnable(GLES20.GL_CULL_FACE)
                    GLES20.glCullFace(GLES20.GL_BACK)
                    try {
                        drawBucket(
                            reflTransparent,
                            lib,
                            tex,
                            env,
                            aurora,
                            directToneMap,
                            isTransparentPass = true,
                            cameraPos = reflCamPos,
                            viewProj = reflectionCulling.reflViewProjMat,
                            counters = frameCounters,
                            suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                        )
                    } finally {
                        GLES20.glDepthMask(true)
                        GLES20.glDisable(GLES20.GL_BLEND)
                        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                        GLES20.glEnable(GLES20.GL_CULL_FACE)
                        GLES20.glCullFace(GLES20.GL_BACK)
                    }
                }
            }
            if (es3Pipeline && uniformBuffers.isReady) {
                uniformBuffers.uploadFrame(
                    viewProj = viewProjMat,
                    fogColor = aurora.skyFogHorizonColor,
                    waterHeight = lighting.waterHeight,
                    fogDensity = aurora.skyFogDensity,
                    fogHeightFalloff = aurora.skyFogHeightFalloff,
                    bloomStrength = aurora.bloomStrength,
                    toneMapEnabled = if (directToneMap) 1f else 0f,
                    fogInscatter = aurora.fogInscatterColor,
                    waterFogColor = lighting.fogColor,
                    waterFogDensity = lighting.fogDensity,
                    waterFogKS = lighting.fogKS,
                    camPos = viewCamPos,
                    lightCount = activeLights.size,
                    lightDir = lighting.lightDir,
                    lightColor = lighting.lightColor,
                    ambientColor = lighting.ambient,
                    lightPosRange = lightPosRangeBuf,
                    lightColorInt = lightColorIntBuf,
                    waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                    suppressUnderwaterCamFog = false,
                )
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            GLES20.glDepthMask(true)
        }
    }

    // 0b. Optional ES 3.0 amortized local reflection probe cubemap capture (1 face/frame)
    val probePass = localProbeCapturePass
    if (probePass != null) {
        val canRunLocalProbe = GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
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
        if (!canRunLocalProbe) {
            if (probePass.hasAllocatedTargets) {
                probePass.releaseTargets()
            }
            activeLocalProbeTexId = 0
            activeLocalProbeUniforms = null
            localProbeCrossFade.reset()
        } else {
            val probeObj = enclosingLocalProbeObj
            val probeParams = probeObj?.reflectionProbe
            val probeTransform = if (probeObj != null && probeParams != null && !probeParams.isMirror) {
                session.scene.worldTransform(probeObj)
            } else {
                null
            }
            val probeRestoreFbo = post?.activeSceneFboId ?: 0
            val probeCaptureColorSpace = resolveGlesOffscreenReflectionCaptureColorSpace(
                sceneLinearOutput = linearSceneOutput,
            )
            var capturedFace = false
            val readyProbeTex = probePass.stepAndRender(
                probeLocalId = probeObj?.localId,
                probeCenter = probeTransform?.first,
                probe = probeParams,
                structuralVersion = reflectionCacheVersion(),
                cameraNear = CAMERA_NEAR,
                cameraFar = CAMERA_FAR,
                moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
                allowCapture = true,
                allowDynamicRecapture = !effectiveBatterySaver,
                wantHdrColorTarget = probeCaptureColorSpace.wantHdrColorTarget,
                restoreFbo = probeRestoreFbo,
                restoreViewportX = vx,
                restoreViewportY = vy,
                restoreWidth = vw,
                restoreHeight = vh,
            ) { faceVp, faceSkyVp, faceCamPos ->
                capturedFace = true
                val probeClearRgb = resolveGlesClearColor(
                    studioBackdrop,
                    lighting.sky,
                    linearOutput = probeCaptureColorSpace.linearOutput,
                )
                GLES20.glClearColor(probeClearRgb[0], probeClearRgb[1], probeClearRgb[2], 1f)
                try {
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDepthFunc(GLES20.GL_LESS)
                    GLES20.glDepthMask(true)
                    GLES20.glFrontFace(GLES20.GL_CCW)
                    if (es3Pipeline && uniformBuffers.isReady) {
                        uniformBuffers.uploadFrame(
                            viewProj = faceVp,
                            fogColor = aurora.skyFogHorizonColor,
                            waterHeight = lighting.waterHeight,
                            fogDensity = aurora.skyFogDensity,
                            fogHeightFalloff = aurora.skyFogHeightFalloff,
                            bloomStrength = aurora.bloomStrength,
                            toneMapEnabled = probeCaptureColorSpace.toneMapEnabled,
                            fogInscatter = aurora.fogInscatterColor,
                            waterFogColor = lighting.fogColor,
                            waterFogDensity = lighting.fogDensity,
                            waterFogKS = lighting.fogKS,
                            camPos = faceCamPos,
                            lightCount = activeLights.size,
                            lightDir = lighting.lightDir,
                            lightColor = lighting.lightColor,
                            ambientColor = lighting.ambient,
                            lightPosRange = lightPosRangeBuf,
                            lightColorInt = lightColorIntBuf,
                            waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                        )
                    }
                    if (effectiveFilter.showSky && !studioOverride) {
                        env.drawSky(
                            lib[GlesShaderProgramId.SKY],
                            faceSkyVp,
                            shaderTimeSeconds,
                            aurora,
                            directToneMap = probeCaptureColorSpace.directToneMap,
                            allowAurora = false,
                            counters = frameCounters,
                        )
                    }
                    if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                        env.drawTerrain(
                            lib[GlesShaderProgramId.TERRAIN],
                            faceVp,
                            lighting,
                            faceCamPos,
                            aurora,
                            linearOutput = probeCaptureColorSpace.linearOutput,
                            frustumCuller = null,
                            maxDrawDistance = effectiveDrawDistanceMeters(),
                            uboReady = es3Pipeline && uniformBuffers.isReady,
                            lightCount = activeLights.size,
                            lightPosRange = lightPosRangeBuf,
                            lightColorInt = lightColorIntBuf,
                            projectors = activeProjectors,
                            projectorBuffers = projectorUniformBuffers,
                            counters = frameCounters,
                            skyIbl = skyIblManager,
                            iblAmbiance = localProbeAmbiance.currentAmbiance,
                            waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                        )
                    }
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glDepthMask(true)
                    GLES20.glEnable(GLES20.GL_CULL_FACE)
                    GLES20.glCullFace(GLES20.GL_BACK)
                    val probeOpaque = reflectionCulling.filterLocalProbeOpaque(buckets.opaque)
                    val probeOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                        sourceOpaque = buckets.opaque,
                        sourceBatches = buckets.opaqueBatches,
                        filteredOpaque = probeOpaque,
                        scratch = filteredOpaqueBatchScratch,
                        instancingEnabled = instancingEnabled,
                    )
                    offscreenReflectionPassActive = true
                    try {
                        drawBucket(
                            probeOpaque,
                            lib,
                            tex,
                            env,
                            aurora,
                            probeCaptureColorSpace.directToneMap,
                            isTransparentPass = false,
                            cameraPos = faceCamPos,
                            viewProj = faceVp,
                            batches = probeOpaqueBatches,
                            counters = frameCounters,
                        )
                    } finally {
                        offscreenReflectionPassActive = false
                    }
                } finally {
                    GLES20.glClearColor(sceneClearRgb[0], sceneClearRgb[1], sceneClearRgb[2], 1f)
                }
            }
            if (capturedFace && es3Pipeline && uniformBuffers.isReady) {
                uniformBuffers.uploadFrame(
                    viewProj = viewProjMat,
                    fogColor = aurora.skyFogHorizonColor,
                    waterHeight = lighting.waterHeight,
                    fogDensity = aurora.skyFogDensity,
                    fogHeightFalloff = aurora.skyFogHeightFalloff,
                    bloomStrength = aurora.bloomStrength,
                    toneMapEnabled = if (directToneMap) 1f else 0f,
                    fogInscatter = aurora.fogInscatterColor,
                    waterFogColor = lighting.fogColor,
                    waterFogDensity = lighting.fogDensity,
                    waterFogKS = lighting.fogKS,
                    camPos = viewCamPos,
                    lightCount = activeLights.size,
                    lightDir = lighting.lightDir,
                    lightColor = lighting.lightColor,
                    ambientColor = lighting.ambient,
                    lightPosRange = lightPosRangeBuf,
                    lightColorInt = lightColorIntBuf,
                    waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                )
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            GLES20.glDepthMask(true)

            val readyProbeScale = probeObj?.scale
            val hasReadyLocalProbe = isGlesLocalProbeReadyToBind(
                readyProbeTex = readyProbeTex,
                probeParams = probeParams,
                hasProbeTransform = probeTransform != null && readyProbeScale != null,
            )
            val probeBinding = resolveGlesLocalProbeBinding(
                crossFade = localProbeCrossFade,
                dtSeconds = lastFrameDtSeconds,
                readyProbeTex = readyProbeTex,
                hasReadyBoxProbe = hasReadyLocalProbe,
                previousTexId = activeLocalProbeTexId,
                previousUniforms = activeLocalProbeUniforms,
                isTextureCached = probePass::isCachedTexture,
            ) { fadeWeight ->
                val params = checkNotNull(probeParams)
                val transform = checkNotNull(probeTransform)
                val scale = checkNotNull(readyProbeScale)
                buildGlesLocalProbeUniforms(
                    probeParams = params,
                    center = transform.first,
                    rotation = transform.second,
                    scale = scale,
                    cubemapLevels = probePass.cubemapLevels,
                    reflectionProbeAmbiance = latestEnvSample.sky.reflectionProbeAmbiance,
                    weight = fadeWeight,
                )
            }
            activeLocalProbeTexId = probeBinding.texId
            activeLocalProbeUniforms = probeBinding.uniforms
            probePass.destroyRetired()
        }
    }

    // 0c. Optional ES 3.0 half-resolution (<= 512 px) oblique planar mirror reflection pass
    val mirrorPass = planarMirrorPass
    if (mirrorPass != null) {
        val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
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
        )
        if (!canRunMirror) {
            val _ = handleGlesPlanarMirrorDisabled(
                canRunMirror = false,
                hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
                releaseTargets = mirrorPass::releaseTargets,
                markSkippedThisFrame = mirrorPass::markSkippedThisFrame,
            )
        } else {
            val visibleMirror = reflectionCulling.activePlanarMirror ?: PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = pose.eye,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                culler = frustumCuller,
            )
            val mirrorRestoreFbo = post?.activeSceneFboId ?: 0
            val structuralVer = reflectionCacheVersion()
            val moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL
            val mirrorCaptureColorSpace = resolveGlesOffscreenReflectionCaptureColorSpace(
                sceneLinearOutput = linearSceneOutput,
            )
            if (visibleMirror == null) {
                mirrorPass.markSkippedThisFrame()
            } else {
                val shouldRedrawMirror = mirrorPass.shouldRedrawForFrame(
                    viewportWidth = vw,
                    viewportHeight = vh,
                    wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                    activeMirrorLocalId = visibleMirror.localId,
                    currentPose = pose,
                    structuralVersion = structuralVer,
                    moderateLoad = moderateLoad,
                )
                if (!shouldRedrawMirror && mirrorPass.reuseCachedTarget(visibleMirror)) {
                    // Cached mirror FBO texture and mirrorViewProjMat rebound without redrawing.
                } else if (
                    mirrorPass.beginPass(
                        viewportWidth = vw,
                        viewportHeight = vh,
                        wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                        restoreFbo = mirrorRestoreFbo,
                    )
                ) {
                    val _ = mirrorPass.prepareMatrices(
                        mainCameraPose = pose,
                        fovYDegrees = fov.toDouble(),
                        aspect = vpAspect.coerceAtLeast(0.1f).toDouble(),
                        mirror = visibleMirror,
                        cameraNear = CAMERA_NEAR,
                        cameraFar = CAMERA_FAR,
                    )
                    val mirrorClearRgb = resolveGlesClearColor(
                        studioBackdrop,
                        lighting.sky,
                        linearOutput = mirrorCaptureColorSpace.linearOutput,
                    )
                    GLES20.glClearColor(mirrorClearRgb[0], mirrorClearRgb[1], mirrorClearRgb[2], 1f)
                    runWithMirroredWindingGuard(
                        setFrontFace = GLES20::glFrontFace,
                        setOffscreenReflectionPassActive = { offscreenReflectionPassActive = it },
                        onCompleted = {
                            mirrorPass.endPass(
                                activeMirror = visibleMirror,
                                restoreFbo = mirrorRestoreFbo,
                                restoreViewportX = vx,
                                restoreViewportY = vy,
                                restoreWidth = vw,
                                restoreHeight = vh,
                                cameraPose = pose,
                                structuralVersion = structuralVer,
                            )
                        },
                        onAborted = {
                            mirrorPass.markSkippedThisFrame()
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mirrorRestoreFbo)
                            GLES20.glViewport(vx, vy, vw.coerceAtLeast(1), vh.coerceAtLeast(1))
                        },
                        onFinallyRestore = {
                            GLES20.glClearColor(sceneClearRgb[0], sceneClearRgb[1], sceneClearRgb[2], 1f)
                        },
                    ) {
                        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                        GLES20.glDepthFunc(GLES20.GL_LESS)
                        GLES20.glDepthMask(true)
                        val suppressMirrorUnderwaterFog =
                            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(viewCamPos[2], mirrorPass.mirrorCamPos[2], lighting.waterHeight)
                        if (es3Pipeline && uniformBuffers.isReady) {
                            uniformBuffers.uploadFrame(
                                viewProj = mirrorPass.mirrorViewProjMat,
                                fogColor = aurora.skyFogHorizonColor,
                                waterHeight = lighting.waterHeight,
                                fogDensity = aurora.skyFogDensity,
                                fogHeightFalloff = aurora.skyFogHeightFalloff,
                                bloomStrength = aurora.bloomStrength,
                                toneMapEnabled = mirrorCaptureColorSpace.toneMapEnabled,
                                fogInscatter = aurora.fogInscatterColor,
                                waterFogColor = lighting.fogColor,
                                waterFogDensity = lighting.fogDensity,
                                waterFogKS = lighting.fogKS,
                                camPos = mirrorPass.mirrorCamPos,
                                lightCount = activeLights.size,
                                lightDir = lighting.lightDir,
                                lightColor = lighting.lightColor,
                                ambientColor = lighting.ambient,
                                lightPosRange = lightPosRangeBuf,
                                lightColorInt = lightColorIntBuf,
                                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                                suppressUnderwaterCamFog = suppressMirrorUnderwaterFog,
                            )
                        }
                        if (effectiveFilter.showSky && !studioOverride) {
                            env.drawSky(
                                lib[GlesShaderProgramId.SKY],
                                mirrorPass.mirrorSkyViewProjMat,
                                shaderTimeSeconds,
                                aurora,
                                directToneMap = mirrorCaptureColorSpace.directToneMap,
                                allowAurora = false,
                                counters = frameCounters,
                            )
                        }
                        if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                            env.drawTerrain(
                                lib[GlesShaderProgramId.TERRAIN],
                                mirrorPass.mirrorViewProjMat,
                                lighting,
                                mirrorPass.mirrorCamPos,
                                aurora,
                                linearOutput = mirrorCaptureColorSpace.linearOutput,
                                frustumCuller = reflectionCulling.planarMirrorFrustumCuller,
                                maxDrawDistance = effectiveDrawDistanceMeters(),
                                uboReady = es3Pipeline && uniformBuffers.isReady,
                                lightCount = activeLights.size,
                                lightPosRange = lightPosRangeBuf,
                                lightColorInt = lightColorIntBuf,
                                projectors = activeProjectors,
                                projectorBuffers = projectorUniformBuffers,
                                counters = frameCounters,
                                skyIbl = skyIblManager,
                                iblAmbiance = localProbeAmbiance.currentAmbiance,
                                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                                suppressUnderwaterCamFog = suppressMirrorUnderwaterFog,
                            )
                        }
                        GLES20.glDisable(GLES20.GL_BLEND)
                        GLES20.glDepthMask(true)
                        GLES20.glEnable(GLES20.GL_CULL_FACE)
                        GLES20.glCullFace(GLES20.GL_BACK)
                        val mirrorOpaque = reflectionCulling.filterPlanarMirrorOpaque(buckets.opaque)
                        val mirrorOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                            sourceOpaque = buckets.opaque,
                            sourceBatches = buckets.opaqueBatches,
                            filteredOpaque = mirrorOpaque,
                            scratch = filteredOpaqueBatchScratch,
                            instancingEnabled = instancingEnabled,
                        )
                        val mirrorTransparent =
                            if (GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                                    deviceTier = deviceTier,
                                    gpuOverloaded = framePacing.isGpuOverloaded,
                                    thermalThrottling = isThermalThrottling,
                                    budgetTier = currentBudget.tier,
                                )
                            ) {
                                reflectionCulling.filterPlanarMirrorTransparent(buckets.transparent)
                            } else {
                                emptyList()
                            }
                        offscreenReflectionPassActive = true
                        drawBucket(
                            mirrorOpaque,
                            lib,
                            tex,
                            env,
                            aurora,
                            mirrorCaptureColorSpace.directToneMap,
                            isTransparentPass = false,
                            cameraPos = mirrorPass.mirrorCamPos,
                            viewProj = mirrorPass.mirrorViewProjMat,
                            batches = mirrorOpaqueBatches,
                            counters = frameCounters,
                            suppressUnderwaterCamFog = suppressMirrorUnderwaterFog,
                        )
                        if (effectiveFilter.showWater && effectiveFilter.isolatedLocalId == null) {
                            env.drawWater(
                                lib[GlesShaderProgramId.WATER],
                                mirrorPass.mirrorViewProjMat,
                                lighting.waterHeight,
                                shaderTimeSeconds,
                                lighting,
                                mirrorPass.mirrorCamPos,
                                waterPrimRenderer.activePrims,
                                linearOutput = mirrorCaptureColorSpace.linearOutput,
                                frustumCuller = reflectionCulling.planarMirrorFrustumCuller,
                                viewMatrix = mirrorPass.mirrorViewMat,
                                viewportWidth = mirrorPass.allocatedWidth.coerceAtLeast(1),
                                viewportHeight = mirrorPass.allocatedHeight.coerceAtLeast(1),
                                cameraNear = CAMERA_NEAR,
                                cameraFar = CAMERA_FAR,
                                refractColorTexId = 0,
                                refractDepthTexId = 0,
                                planarReflectionTexId = 0,
                                planarReflectionMatrix = null,
                                planarReflectionMaxLod = 0f,
                                regionDisplacers = waterPrimRenderer.regionDisplacerCuts(lighting.waterHeight),
                                counters = frameCounters,
                                underwaterCameraZ = viewCamPos[2],
                            )
                        }
                        if (mirrorTransparent.isNotEmpty()) {
                            GLES20.glEnable(GLES20.GL_BLEND)
                            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                            GLES20.glDepthMask(false)
                            GLES20.glEnable(GLES20.GL_CULL_FACE)
                            GLES20.glCullFace(GLES20.GL_BACK)
                            try {
                                drawBucket(
                                    mirrorTransparent,
                                    lib,
                                    tex,
                                    env,
                                    aurora,
                                    mirrorCaptureColorSpace.directToneMap,
                                    isTransparentPass = true,
                                    cameraPos = mirrorPass.mirrorCamPos,
                                    viewProj = mirrorPass.mirrorViewProjMat,
                                    counters = frameCounters,
                                    suppressUnderwaterCamFog = suppressMirrorUnderwaterFog,
                                )
                            } finally {
                                GLES20.glDepthMask(true)
                                GLES20.glDisable(GLES20.GL_BLEND)
                                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                                GLES20.glEnable(GLES20.GL_CULL_FACE)
                                GLES20.glCullFace(GLES20.GL_BACK)
                            }
                        } else {
                            GLES20.glEnable(GLES20.GL_CULL_FACE)
                            GLES20.glCullFace(GLES20.GL_BACK)
                        }
                    }
                    if (es3Pipeline && uniformBuffers.isReady) {
                        uniformBuffers.uploadFrame(
                            viewProj = viewProjMat,
                            fogColor = aurora.skyFogHorizonColor,
                            waterHeight = lighting.waterHeight,
                            fogDensity = aurora.skyFogDensity,
                            fogHeightFalloff = aurora.skyFogHeightFalloff,
                            bloomStrength = aurora.bloomStrength,
                            toneMapEnabled = if (directToneMap) 1f else 0f,
                            fogInscatter = aurora.fogInscatterColor,
                            waterFogColor = lighting.fogColor,
                            waterFogDensity = lighting.fogDensity,
                            waterFogKS = lighting.fogKS,
                            camPos = viewCamPos,
                            lightCount = activeLights.size,
                            lightDir = lighting.lightDir,
                            lightColor = lighting.lightColor,
                            ambientColor = lighting.ambient,
                            lightPosRange = lightPosRangeBuf,
                            lightColorInt = lightColorIntBuf,
                            waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                            suppressUnderwaterCamFog = false,
                        )
                    }
                    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDepthFunc(GLES20.GL_LESS)
                    GLES20.glDepthMask(true)
                } else {
                    mirrorPass.markSkippedThisFrame()
                }
            }
        }
    }

    // 1. Sky dome + night sky aurora (rotation-only view matrix)
    if (effectiveFilter.showSky && !studioOverride) {
        viewMat.copyInto(skyViewMat, destinationOffset = 0, startIndex = 0, endIndex = 16)
        skyViewMat[12] = 0f
        skyViewMat[13] = 0f
        skyViewMat[14] = 0f
        Matrix.multiplyMM(skyViewProjMat, 0, projMat, 0, skyViewMat, 0)
        env.drawSky(
            lib[GlesShaderProgramId.SKY],
            skyViewProjMat,
            shaderTimeSeconds,
            aurora,
            directToneMap = directToneMap,
            allowAurora =
            softwareRendererCaps.allowOffscreenPostProcessing &&
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = effectiveBatterySaver,
                    deviceTier = deviceTier,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    thermalThrottling = isThermalThrottling,
                ) &&
                !pictureInPictureMode,
            counters = frameCounters,
        )
    }

    // 2 & 3. Opaque terrain + prims/meshes/avatars (write ES 3.0 MRT material mask when SSR is active)
    post?.beginOpaqueMaterialMaskPass()
    try {
        // 2. Terrain heightmap
        if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
            val activeTerrainCuller = if (cubemapPoseOverride != null) null else frustumCuller
            val activeTerrainDrawDistance =
                if (cubemapPoseOverride != null) Float.POSITIVE_INFINITY else effectiveDrawDistanceMeters()
            env.drawTerrain(
                lib[GlesShaderProgramId.TERRAIN],
                viewProjMat,
                lighting,
                viewCamPos,
                aurora,
                linearOutput = linearSceneOutput,
                frustumCuller = activeTerrainCuller,
                maxDrawDistance = activeTerrainDrawDistance,
                uboReady = es3Pipeline && uniformBuffers.isReady,
                lightCount = activeLights.size,
                lightPosRange = lightPosRangeBuf,
                lightColorInt = lightColorIntBuf,
                projectors = activeProjectors,
                projectorBuffers = projectorUniformBuffers,
                counters = frameCounters,
                skyIbl = skyIblManager,
                iblAmbiance = localProbeAmbiance.currentAmbiance,
            )
        }

        // 3. Opaque prims, meshes, sculpts, avatars, attachments
        if (pendingWireframeBufferEvict && !effectiveFilter.showWireframe) {
            pendingWireframeBufferEvict = false
            evictWireframeBuffersAndIndices()
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        val mainOpaque = reflectionCulling.filterMainOpaque(buckets.opaque)
        val mainOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = mainOpaque,
            scratch = filteredOpaqueBatchScratch,
            instancingEnabled = instancingEnabled,
        )
        drawBucket(
            mainOpaque,
            lib,
            tex,
            env,
            aurora,
            directToneMap,
            isTransparentPass = false,
            cameraPos = viewCamPos,
            batches = mainOpaqueBatches,
            counters = frameCounters,
            wireframe = effectiveFilter.showWireframe && cubemapPoseOverride == null,
        )
    } finally {
        post?.endOpaqueMaterialMaskPass()
    }

    // 4. Water surface & marked water prims
    var waterDepthCapturedInPass = false
    if (effectiveFilter.showWater && effectiveFilter.isolatedLocalId == null) {
        val refractCaptured =
            if (post?.isWaterRefractionReady == true) {
                post.capturePreWaterSnapshot(vx, vy, vw, vh)
            } else {
                false
            }
        if (refractCaptured) {
            refractionCapturedThisFrame = true
            if ((post?.waterRefractionDepthTexId ?: 0) != 0) {
                waterDepthCapturedInPass = true
            }
        }
        val activeWaterCuller = if (cubemapPoseOverride != null) null else frustumCuller
        env.drawWater(
            lib[GlesShaderProgramId.WATER],
            viewProjMat,
            lighting.waterHeight,
            shaderTimeSeconds,
            lighting,
            viewCamPos,
            waterPrimRenderer.activePrims,
            linearOutput = linearSceneOutput,
            frustumCuller = activeWaterCuller,
            viewMatrix = viewMat,
            viewportWidth = vw,
            viewportHeight = vh,
            cameraNear = CAMERA_NEAR,
            cameraFar = CAMERA_FAR,
            refractColorTexId = if (refractCaptured) post?.waterRefractionColorTexId ?: 0 else 0,
            refractDepthTexId = if (refractCaptured) post?.waterRefractionDepthTexId ?: 0 else 0,
            planarReflectionTexId = if (canRunPlanarReflection) waterReflectionPass?.reflectionTextureId ?: 0 else 0,
            planarReflectionMatrix = if (canRunPlanarReflection) reflectionCulling.reflViewProjMat else null,
            planarReflectionMaxLod = if (canRunPlanarReflection) waterReflectionPass?.maxLod ?: 0f else 0f,
            regionDisplacers = waterPrimRenderer.regionDisplacerCuts(lighting.waterHeight),
            counters = frameCounters,
        )
        waterPrimRenderer.collectWallDrawItems(
            tex.whiteTextureId,
            viewCamPos,
            scratchWaterWallItems,
            frustumCuller = activeWaterCuller,
        )
        if (scratchWaterWallItems.isNotEmpty()) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            drawBucket(
                scratchWaterWallItems,
                lib,
                tex,
                env,
                aurora,
                directToneMap,
                isTransparentPass = true,
                cameraPos = viewCamPos,
                counters = frameCounters,
            )
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
    }

    // 5. Transparent faces (back-to-front)
    val mainTransparentItems = reflectionCulling.filterMainTransparent(buckets.transparent)
    if (mainTransparentItems.isNotEmpty()) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        drawBucket(
            mainTransparentItems,
            lib,
            tex,
            env,
            aurora,
            directToneMap,
            isTransparentPass = true,
            cameraPos = viewCamPos,
            counters = frameCounters,
            wireframe = effectiveFilter.showWireframe && cubemapPoseOverride == null,
        )
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    }

    // 5b. 3D terrain-draped parcel overlays (property lines, land ownership tints, 40m ban lines)
    val effectivePropertyLines = showPropertyLines || effectiveFilter.showPropertyLines
    val effectiveLandOwners = showLandOwners || effectiveFilter.showLandOwners
    val effectiveBanMode = if (banLineMode != BanLineMode.HIDE) banLineMode else effectiveFilter.banLineMode
    parcelOverlayRenderer.syncAndDraw(
        program = lib[GlesShaderProgramId.PARTICLE],
        viewProj = viewProjMat,
        whiteTextureId = tex.whiteTextureId,
        overlay = session.parcelOverlayState,
        heightmap = session.heightmap,
        showPropertyLines = effectivePropertyLines,
        showLandOwners = effectiveLandOwners,
        banLineMode = effectiveBanMode,
        avatarPos = session.agentPosition.value,
        linearOutput = linearSceneOutput,
        counters = frameCounters,
    )

    // 5c. On-demand Physics Shapes collision debug overlay (GL_TRIANGLES fill + GL_LINES outline)
    if (cubemapPoseOverride == null) {
        physicsOverlayRenderer.syncAndDraw(
            program = lib[GlesShaderProgramId.PRIM_UNLIT],
            viewProj = viewProjMat,
            whiteTextureId = tex.whiteTextureId,
            filter = effectiveFilter,
            cameraPos = Vec3(viewCamPos[0], viewCamPos[1], viewCamPos[2]),
            maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
            nowNanos = currentAnimNowNanos,
            isEs3 = es3Pipeline,
            directToneMap = directToneMap,
            counters = frameCounters,
        )
    }

    // 6. Particles & 3D sky beacons
    val effectsBudget = resolveEffectsBudget()
    val activeBeaconCuller = if (cubemapPoseOverride != null) null else frustumCuller
    if (particleBatches.isNotEmpty || activeBeacon != null || categoryBeacons.isNotEmpty()) {
        val allowParticleSoftDepth =
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true,
                depthTexUnsupported = post?.isDepthTexUnsupported == true,
                allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
                pictureInPictureMode = pictureInPictureMode,
                hasActiveParticles = particleBatches.isNotEmpty,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            )
        val candidateDepthTexId = post?.waterRefractionDepthTexId ?: 0
        val particleDepthPlan =
            resolveGlesParticleDepthPlan(
                isEs3 = es3Pipeline,
                allowSoftDepthFade = allowParticleSoftDepth,
                hasActiveParticles = particleBatches.isNotEmpty,
                waterDepthCapturedThisFrame = waterDepthCapturedInPass,
                refractDepthTexReady = candidateDepthTexId != 0,
            )
        val particleDepthTexId =
            when {
                !particleDepthPlan.enabled -> 0

                particleDepthPlan.shouldBlitDepthOnly -> {
                    if (post?.captureSceneDepthSnapshot(vx, vy, vw, vh) == true) {
                        waterDepthCapturedInPass = true
                        post.waterRefractionDepthTexId
                    } else {
                        0
                    }
                }

                else -> candidateDepthTexId
            }
        val rx = viewMat[0]
        val ry = viewMat[4]
        val rz = viewMat[8]
        val ux = viewMat[1]
        val uy = viewMat[5]
        val uz = viewMat[9]
        env.drawParticlesAndBeacon(
            program = lib[GlesShaderProgramId.PARTICLE],
            viewProj = viewProjMat,
            particleBatches = particleBatches,
            beacon = activeBeacon,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            maxSpritesTotal = effectsBudget.maxParticles,
            linearOutput = linearSceneOutput,
            categoryBeacons = categoryBeacons,
            beaconHalfWidth = effectiveFilter.beaconWidthMeters,
            frustumCuller = activeBeaconCuller,
            cameraPos = viewCamPos,
            lighting = lighting,
            bloomStrength = aurora.bloomStrength,
            counters = frameCounters,
            aurora = aurora,
            viewportWidth = vw,
            viewportHeight = vh,
            cameraNear = CAMERA_NEAR,
            cameraFar = CAMERA_FAR,
            sceneDepthTexId = particleDepthTexId,
            softFadeDistance = app.linkpoint.viewer.world.ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS,
        )
    }

    // 7. World-space dynamic weather precipitation (rain, snow, sleet)
    val weatherFrame = latestWeatherFrame
    if (
        effectiveFilter.showSky &&
        !studioOverride &&
        effectsBudget.allowWeather &&
        weatherFrame.isPrecipitationVisible &&
        softwareRendererCaps.allowOffscreenPostProcessing &&
        isGlesOptionalPostAllowed(
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = isThermalThrottling,
        )
    ) {
        env.drawWeatherPrecip(
            program = lib[GlesShaderProgramId.WEATHER_PRECIP],
            viewProj = viewProjMat,
            frame = weatherFrame,
            cameraPos = viewCamPos,
            timeSeconds = shaderTimeSeconds,
            maxDropCount = effectsBudget.maxWeatherDrops,
            linearOutput = linearSceneOutput,
            counters = frameCounters,
        )
    }

    // 8. Sun & Moon crepuscular god rays (additive screen-space scattering)
    if (softwareRendererCaps.allowOffscreenPostProcessing &&
        shouldDrawGlesGodRays(
            allowScreenSpaceOverlays = allowScreenSpaceOverlays,
            showSky = effectiveFilter.showSky,
            studioOverride = studioOverride,
            showGodRays = effectiveFilter.showGodRays,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
            godRaysStrength = aurora.godRaysStrength,
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = isThermalThrottling,
        )
    ) {
        // Track whether particles captured the depth snapshot when particles block ran above.
        val allowGodRaysDepth = shouldUseGlesGodRaysDepthOcclusion(
            isEs3 = es3Pipeline,
            fboBroken = post?.isFboBroken == true,
            depthTexUnsupported = post?.isDepthTexUnsupported == true,
            allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
            pictureInPictureMode = pictureInPictureMode,
            drawGodRays = true,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx,
            gpuOverloaded = framePacing.isGpuOverloaded,
            thermalThrottling = isThermalThrottling,
        )
        val candidateGodRaysDepthTexId = post?.waterRefractionDepthTexId ?: 0
        val godRaysDepthPlan = resolveGlesGodRaysDepthPlan(
            isEs3 = es3Pipeline,
            allowDepthOcclusion = allowGodRaysDepth,
            drawGodRays = true,
            depthSnapshotCapturedThisFrame = waterDepthCapturedInPass,
            refractDepthTexReady = candidateGodRaysDepthTexId != 0,
        )
        val godRaysDepthTexId =
            when {
                !godRaysDepthPlan.enabled -> 0

                godRaysDepthPlan.shouldBlitDepthOnly -> {
                    if (post?.captureSceneDepthSnapshot(vx, vy, vw, vh) == true) {
                        post.waterRefractionDepthTexId
                    } else {
                        0
                    }
                }

                else -> candidateGodRaysDepthTexId
            }
        val drewGodRays = post?.drawGodRays(
            lib[GlesShaderProgramId.GOD_RAYS],
            aurora,
            shaderTimeSeconds,
            vpAspect,
            linearOutput = linearSceneOutput,
            counters = frameCounters,
            sceneDepthTexId = godRaysDepthTexId,
            cameraNear = CAMERA_NEAR,
            cameraFar = CAMERA_FAR,
        ) == true
        if (drewGodRays) {
            godRaysExecutedThisFrame = true
        }
    }
}

internal fun GlesWorldRenderer.collectOwnedRiggedAttachments(
    avatarLocalId: Long,
    outIds: MutableCollection<Long>,
) {
    for (candidateId in dynamicDrawnIndex.animatedDrawnIds) {
        val candidate = drawn[candidateId] ?: continue
        if (candidate.isRiggedAttachment && candidate.ownerAvatarLocalId == avatarLocalId) {
            val _ = outIds.add(candidateId)
        }
    }
}

/**
 * Execute an offscreen mirrored reflection pass (`GL_CW` winding due to negative-determinant
 * reflection transforms) while unconditionally restoring `GL_CCW` winding,
 * `offscreenReflectionPassActive = false`, and framebuffer/viewport/clear-color state even if a
 * draw call throws.
 */
internal inline fun runWithMirroredWindingGuard(
    setFrontFace: (Int) -> Unit,
    setOffscreenReflectionPassActive: (Boolean) -> Unit,
    onCompleted: () -> Unit,
    onAborted: () -> Unit,
    onFinallyRestore: () -> Unit = {},
    block: () -> Unit,
) {
    var completed = false
    setFrontFace(GLES20.GL_CW)
    try {
        block()
        completed = true
    } finally {
        setOffscreenReflectionPassActive(false)
        setFrontFace(GLES20.GL_CCW)
        try {
            if (completed) {
                onCompleted()
            } else {
                onAborted()
            }
        } finally {
            onFinallyRestore()
        }
    }
}
