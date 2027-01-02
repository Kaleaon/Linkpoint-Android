package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.OffscreenPassFramePlan
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

internal fun GlesWorldRenderer.renderLocalProbeAndMirrorReflectionPasses(
    vx: Int,
    vy: Int,
    vw: Int,
    vh: Int,
    pose: CameraPose,
    fov: Float,
    vpAspect: Float,
    es3Pipeline: Boolean,
    instancingEnabled: Boolean,
    linearSceneOutput: Boolean,
    directToneMap: Boolean,
    shaderTimeSeconds: Float,
    allowOptionalPostForViewport: Boolean,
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
    offscreenPlan: OffscreenPassFramePlan,
): Boolean {
    // 0b. Optional ES 3.0 amortized local reflection probe cubemap capture (1 face/frame)
    val probePass = localProbeCapturePass
    if (probePass != null) {
        val canRunLocalProbe = GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
            isEs3 = es3Pipeline,
            fboBroken = post?.isFboBroken == true || probePass.isBroken,
            optionalPostAllowed = allowOptionalPostForViewport,
            dynamicSkyIbl = dynamicSkyIbl,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = activeFrameEffectiveStereoActive,
            cubemapOverrideActive = cubemapPoseOverride != null,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
            deviceTier = deviceTier,
            allowLocalProbeCaptureBudget = currentBudget.allowLocalProbeCapture,
        )
        if (!canRunLocalProbe) {
            if (probePass.hasAllocatedTargets) {
                probePass.releaseTargets()
            }
            reflectionCulling.resetLocalProbePass()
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
                allowCapture = offscreenPlan.shouldExecute(OffscreenPassKind.LOCAL_PROBE),
                allowDynamicRecapture = !effectiveBatterySaver,
                wantHdrColorTarget = probeCaptureColorSpace.wantHdrColorTarget,
                restoreFbo = probeRestoreFbo,
                restoreViewportX = vx,
                restoreViewportY = vy,
                restoreWidth = vw,
                restoreHeight = vh,
                counters = offscreenFrameCounters,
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
                            counters = offscreenFrameCounters,
                            cloudsProgram = if (env.hasActiveClouds) lib[GlesShaderProgramId.SKY_CLOUDS] else null,
                            cloudsPaused = auroraSettings.cloudsPaused,
                            cloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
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
                            frustumCuller = probePass.activeFaceFrustumCuller,
                            maxDrawDistance = effectiveDrawDistanceMeters(),
                            uboReady = es3Pipeline && uniformBuffers.isReady,
                            lightCount = activeLights.size,
                            lightPosRange = lightPosRangeBuf,
                            lightColorInt = lightColorIntBuf,
                            projectors = activeProjectors,
                            projectorBuffers = projectorUniformBuffers,
                            counters = offscreenFrameCounters,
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
                    val probeTransmissive = reflectionCulling.filterLocalProbeTransmissive(buckets.transmissive, faceCamPos)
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
                            counters = offscreenFrameCounters,
                        )
                        drawTransmissiveReflectionBucket(
                            items = probeTransmissive,
                            lib = lib,
                            tex = tex,
                            env = env,
                            aurora = aurora,
                            directToneMap = probeCaptureColorSpace.directToneMap,
                            cameraPos = faceCamPos,
                            viewProj = faceVp,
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

    val waterPrimEffectsEnabled = WaterPrimEffectsPolicy.isEnabled(
        deviceTier = deviceTier,
        effectsBudgetTier = effectsBudgetTier.toCoreQualityTier(),
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = isThermalThrottling,
        conserveMode = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        gpuOverloaded = framePacing.isGpuOverloaded,
    )

    // 0c. Optional ES 3.0 half-resolution (<= 512 px) oblique planar mirror reflection pass
    val mirrorPass = planarMirrorPass
    if (mirrorPass != null) {
        val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
            isEs3 = es3Pipeline,
            fboBroken = post?.isFboBroken == true || mirrorPass.isBroken,
            optionalPostAllowed = allowOptionalPostForViewport,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = activeFrameEffectiveStereoActive,
            cubemapOverrideActive = cubemapPoseOverride != null,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
            hasReflectionProbes = session.scene.hasReflectionProbes,
            deviceTier = deviceTier,
            allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
            shadowDetail = effectiveShadowDetail,
        )
        if (!canRunMirror) {
            val _ = handleGlesPlanarMirrorDisabled(
                canRunMirror = false,
                hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
                releaseTargets = mirrorPass::releaseTargets,
                markSkippedThisFrame = mirrorPass::markSkippedThisFrame,
                resetCullingState = reflectionCulling::resetPlanarMirrorPass,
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
                val allowMirrorRedraw = offscreenPlan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR)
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
                } else if (!allowMirrorRedraw) {
                    // Deferred by OffscreenPassBudgetArbiter: reuse cached target only when it
                    // matches the active mirror ID, without binding FBO or releasing targets.
                    val _ = mirrorPass.reuseDeferredCachedTarget(visibleMirror)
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
                                counters = offscreenFrameCounters,
                                cloudsProgram = if (env.hasActiveClouds) lib[GlesShaderProgramId.SKY_CLOUDS] else null,
                                cloudsPaused = auroraSettings.cloudsPaused,
                                cloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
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
                                counters = offscreenFrameCounters,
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
                        val mirrorTransmissive =
                            reflectionCulling.filterPlanarMirrorTransmissive(buckets.transmissive, mirrorPass.mirrorCamPos)
                        val mirrorTransparent =
                            if (GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                                    deviceTier = deviceTier,
                                    gpuOverloaded = framePacing.isGpuOverloaded,
                                    thermalThrottling = isThermalThrottling,
                                    budgetTier = currentBudget.tier,
                                )
                            ) {
                                reflectionCulling.filterPlanarMirrorTransparent(buckets.transparent, mirrorPass.mirrorCamPos)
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
                            counters = offscreenFrameCounters,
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
                                counters = offscreenFrameCounters,
                                underwaterCameraZ = viewCamPos[2],
                                waterPrimEffectsEnabled = waterPrimEffectsEnabled,
                            )
                        }
                        drawTransmissiveReflectionBucket(
                            items = mirrorTransmissive,
                            lib = lib,
                            tex = tex,
                            env = env,
                            aurora = aurora,
                            directToneMap = mirrorCaptureColorSpace.directToneMap,
                            cameraPos = mirrorPass.mirrorCamPos,
                            viewProj = mirrorPass.mirrorViewProjMat,
                            suppressUnderwaterCamFog = suppressMirrorUnderwaterFog,
                        )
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
                                    counters = offscreenFrameCounters,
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
    return waterPrimEffectsEnabled
}
