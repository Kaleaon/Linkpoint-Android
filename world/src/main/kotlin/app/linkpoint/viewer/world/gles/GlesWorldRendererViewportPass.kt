package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.Matrix
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.OffscreenPassFramePlan
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WeatherRenderer
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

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
    objectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip> = emptyList(),
    offscreenPlan: OffscreenPassFramePlan,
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
                thermalThrottling = effectiveThermalThrottling,
                thermalPreThrottle = isThermalPreThrottle,
            )

    // 0. Optional half-resolution ES 3.0 planar water reflection pass (before main opaque rendering)
    val canRunPlanarReflection = renderWaterPlanarReflectionPass(
        vx = vx,
        vy = vy,
        vw = vw,
        vh = vh,
        pose = pose,
        fov = fov,
        vpAspect = vpAspect,
        es3Pipeline = es3Pipeline,
        instancingEnabled = instancingEnabled,
        linearSceneOutput = linearSceneOutput,
        directToneMap = directToneMap,
        shaderTimeSeconds = shaderTimeSeconds,
        allowOptionalPostForViewport = allowOptionalPostForViewport,
        lib = lib,
        tex = tex,
        env = env,
        buckets = buckets,
        aurora = aurora,
        post = post,
        effectiveFilter = effectiveFilter,
        studioOverride = studioOverride,
        allowRedraw = offscreenPlan.shouldExecute(OffscreenPassKind.WATER_PLANAR_REFLECTION),
    )

    // 0b & 0c. Optional ES 3.0 local reflection probe cubemap capture and planar mirror reflection pass
    val waterPrimEffectsEnabled = renderLocalProbeAndMirrorReflectionPasses(
        vx = vx,
        vy = vy,
        vw = vw,
        vh = vh,
        pose = pose,
        fov = fov,
        vpAspect = vpAspect,
        es3Pipeline = es3Pipeline,
        instancingEnabled = instancingEnabled,
        linearSceneOutput = linearSceneOutput,
        directToneMap = directToneMap,
        shaderTimeSeconds = shaderTimeSeconds,
        allowOptionalPostForViewport = allowOptionalPostForViewport,
        lib = lib,
        tex = tex,
        env = env,
        buckets = buckets,
        aurora = aurora,
        post = post,
        effectiveFilter = effectiveFilter,
        studioOverride = studioOverride,
        studioBackdrop = studioBackdrop,
        sceneClearRgb = sceneClearRgb,
        offscreenPlan = offscreenPlan,
    )

    // 1. Sky dome + night sky aurora (rotation-only view matrix)
    if (effectiveFilter.showSky && !studioOverride) {
        viewMat.copyInto(skyViewMat, destinationOffset = 0, startIndex = 0, endIndex = 16)
        skyViewMat[12] = 0f
        skyViewMat[13] = 0f
        skyViewMat[14] = 0f
        Matrix.multiplyMM(skyViewProjMat, 0, projMat, 0, skyViewMat, 0)
        val cloudShadingTier =
            resolveGlesCloudShadingTier(
                presetLevel = basePresetLevel,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = effectiveThermalThrottling,
                gpuOverloaded = framePacing.isGpuOverloaded,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                postProcessingSupported = softwareRendererCaps.allowOffscreenPostProcessing,
                volumetricCloudsEnabled = volumetricCloudsEnabled,
                es3Pipeline = es3Pipeline,
                pictureInPictureMode = pictureInPictureMode,
                isOffscreenReflectionPass = false,
            )
        env.drawSky(
            lib[GlesShaderProgramId.SKY],
            skyViewProjMat,
            shaderTimeSeconds,
            aurora,
            directToneMap = directToneMap,
            allowAurora = allowOptionalPostForViewport && !pictureInPictureMode,
            counters = frameCounters,
            cloudsProgram = if (env.hasActiveClouds) lib[GlesShaderProgramId.SKY_CLOUDS] else null,
            cloudsPaused = auroraSettings.cloudsPaused,
            cloudShadingTier = cloudShadingTier,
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
            ensureGlesRefractionSnapshot(
                alreadyCapturedThisFrame = refractionCapturedThisFrame,
                refractionReady = post?.isWaterRefractionReady == true,
                offscreenReflectionPassActive = offscreenReflectionPassActive,
            ) {
                post?.capturePreWaterSnapshot(vx, vy, vw, vh) == true
            }
        if (refractCaptured) {
            refractionCapturedThisFrame = true
        }
        if (
            isGlesRefractionDepthCaptured(
                refractionCaptured = refractCaptured,
                waterRefractionDepthTexId = post?.waterRefractionDepthTexId ?: 0,
                isMsaaActive = post?.isMsaaActive == true,
                offscreenReflectionPassActive = offscreenReflectionPassActive,
            )
        ) {
            waterDepthCapturedInPass = true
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
            waterPrimEffectsEnabled = waterPrimEffectsEnabled,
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

    // 4b. Opaque transmissive glTF PBR faces (KHR_materials_transmission / KHR_materials_volume)
    val mainTransmissiveItems = reflectionCulling.filterMainTransparent(buckets.transmissive)
    if (mainTransmissiveItems.isNotEmpty()) {
        val transmissiveRefractReady =
            ensureGlesRefractionSnapshot(
                alreadyCapturedThisFrame = refractionCapturedThisFrame,
                refractionReady = post?.isWaterRefractionReady == true,
                offscreenReflectionPassActive = offscreenReflectionPassActive,
            ) {
                post?.capturePreWaterSnapshot(vx, vy, vw, vh) == true
            }
        if (transmissiveRefractReady) {
            refractionCapturedThisFrame = true
        }
        if (
            isGlesRefractionDepthCaptured(
                refractionCaptured = transmissiveRefractReady,
                waterRefractionDepthTexId = post?.waterRefractionDepthTexId ?: 0,
                isMsaaActive = post?.isMsaaActive == true,
                offscreenReflectionPassActive = offscreenReflectionPassActive,
            )
        ) {
            waterDepthCapturedInPass = true
        }
        val refractTexId =
            if (transmissiveRefractReady && !offscreenReflectionPassActive) {
                post?.waterRefractionColorTexId ?: 0
            } else {
                0
            }
        val transPassState = resolveGlesTransmissivePassState(refractTexId)
        if (transPassState.blendEnabled) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(transPassState.blendSrcFactor, transPassState.blendDstFactor)
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
        }
        GLES20.glDepthMask(transPassState.depthWriteEnabled)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        drawBucket(
            mainTransmissiveItems,
            lib,
            tex,
            env,
            aurora,
            directToneMap,
            isTransparentPass = false,
            cameraPos = viewCamPos,
            counters = frameCounters,
            wireframe = effectiveFilter.showWireframe && cubemapPoseOverride == null,
            refractColorTexId = refractTexId,
        )
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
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
    if (effectiveFilter.showWireframe &&
        cubemapPoseOverride == null &&
        GlesGeometryBuilder.wireframeGpuBytesRevision != lastReconciledWireframeBytesRevision
    ) {
        reconcileWireframeGpuMemoryAccounting(evictOverflow = true)
    }

    renderViewportOverlaysAndEffects(
        vx = vx,
        vy = vy,
        vw = vw,
        vh = vh,
        pose = pose,
        fov = fov,
        vpAspect = vpAspect,
        lib = lib,
        tex = tex,
        env = env,
        aurora = aurora,
        post = post,
        effectiveFilter = effectiveFilter,
        studioOverride = studioOverride,
        directToneMap = directToneMap,
        categoryBeacons = categoryBeacons,
        allowScreenSpaceOverlays = allowScreenSpaceOverlays,
        objectUpdateBlips = objectUpdateBlips,
        es3Pipeline = es3Pipeline,
        linearSceneOutput = linearSceneOutput,
        shaderTimeSeconds = shaderTimeSeconds,
        initialWaterDepthCapturedInPass = waterDepthCapturedInPass,
        offscreenPlan = offscreenPlan,
    )
}

private fun GlesWorldRenderer.renderViewportOverlaysAndEffects(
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
    aurora: AuroraAtmosphereFrame,
    post: GlesPostBloomPass?,
    effectiveFilter: RenderDebugFilter,
    studioOverride: Boolean,
    directToneMap: Boolean,
    categoryBeacons: List<CategoryBeacon>,
    allowScreenSpaceOverlays: Boolean,
    objectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip>,
    es3Pipeline: Boolean,
    linearSceneOutput: Boolean,
    shaderTimeSeconds: Float,
    initialWaterDepthCapturedInPass: Boolean,
    offscreenPlan: OffscreenPassFramePlan,
) {
    var waterDepthCapturedInPass = initialWaterDepthCapturedInPass
    if (shouldRenderGlesWorldOverlays(cubemapPoseOverride)) {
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
        renderBuildStudioGhostOverlaysPass(
            program = lib[GlesShaderProgramId.PRIM_UNLIT],
            viewProj = viewProjMat,
            whiteTextureId = tex.whiteTextureId,
            isEs3 = es3Pipeline,
            directToneMap = directToneMap,
        )
        parcelHighlightOverlayRenderer.syncAndDraw(
            program = lib[GlesShaderProgramId.PRIM_UNLIT],
            viewProj = viewProjMat,
            whiteTextureId = tex.whiteTextureId,
            highlightedLocalIds = parcelHighlightedLocalIds,
            cameraPos = Vec3(viewCamPos[0], viewCamPos[1], viewCamPos[2]),
            deviceTier = deviceTier,
            isEs3 = es3Pipeline,
            directToneMap = directToneMap,
            counters = frameCounters,
        )
        // 5d. On-demand 3D Render Metadata overlay suite (depth-tested GL_LINES)
        val metaCamPos = Vec3(viewCamPos[0], viewCamPos[1], viewCamPos[2])
        val metaCamForward = (lastCameraPose.center - lastCameraPose.eye)
            .normalized(1e-6f, Vec3(1f, 0f, 0f))
        renderMetadataOverlayRenderer.syncAndDraw(
            program = lib[GlesShaderProgramId.PARTICLE],
            viewProj = viewProjMat,
            whiteTextureId = tex.whiteTextureId,
            filter = effectiveFilter,
            cameraPos = metaCamPos,
            cameraForward = metaCamForward,
            maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
            nowNanos = currentAnimNowNanos,
            linearOutput = linearSceneOutput,
            avatarPoseProvider = { avatarTracker.poseFor(it) },
            meshFacesProvider = { obj ->
                obj.sculpt?.takeIf { it.kind == app.linkpoint.core.scene.SculptKind.MESH }
                    ?.let { meshes.peek(it.assetId)?.faces }
            },
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            budgetTier = currentBudget.tier,
            counters = frameCounters,
        )
    }

    // 6. Particles & 3D sky beacons
    val effectsBudget = resolveEffectsBudget()
    val activeBeaconCuller = if (cubemapPoseOverride != null) null else frustumCuller
    val activeObjectUpdateBlips = if (cubemapPoseOverride != null) emptyList() else objectUpdateBlips
    if (particleBatches.isNotEmpty || activeBeacon != null || categoryBeacons.isNotEmpty() || activeObjectUpdateBlips.isNotEmpty()) {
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
                thermalThrottling = effectiveThermalThrottling,
                thermalPreThrottle = isThermalPreThrottle,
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
            objectUpdateBlips = activeObjectUpdateBlips,
            nowNanos = lastFrameNanos,
        )
    }

    // 7. World-space dynamic weather precipitation (rain, snow, sleet)
    val weatherFrame = latestWeatherFrame
    if (
        effectiveFilter.showSky &&
        !studioOverride &&
        isGlesWeatherPassAllowed(effectsBudget) &&
        weatherFrame.isPrecipitationVisible &&
        !weatherFrame.underwater &&
        !WeatherRenderer.isCameraUnderwater(viewCamPos[2], lighting.waterHeight)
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
            waterHeight = lighting.waterHeight,
        )
    }

    // 8. Sun & Moon crepuscular god rays (additive screen-space scattering)
    val godRaysEligible = softwareRendererCaps.allowOffscreenPostProcessing &&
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
            thermalThrottling = effectiveThermalThrottling,
            thermalPreThrottle = isThermalPreThrottle,
        )
    when (resolveGlesGodRaysFrameAction(godRaysEligible = godRaysEligible, offscreenPlan = offscreenPlan)) {
        GlesGodRaysFrameAction.EXECUTE -> {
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
                thermalThrottling = effectiveThermalThrottling,
                thermalPreThrottle = isThermalPreThrottle,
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
            val godRaysSampleCount = resolveGlesGodRaysSampleCount(
                deviceTier = deviceTier,
                thermalTier = appliedThermalTier,
                budgetTier = currentBudget.tier,
            )
            val useHalfResGodRays = shouldUseGlesHalfResGodRays(
                isEs3 = es3Pipeline,
                activeOffscreen = post?.isOffscreenActive == true,
                fboBroken = post?.isFboBroken == true,
                godRaysFboUnsupported = post?.isGodRaysFboUnsupported == true,
                deviceTier = deviceTier,
                godRaysStrength = aurora.godRaysStrength,
            )
            val drewGodRays = post?.drawGodRays(
                program = lib[GlesShaderProgramId.GOD_RAYS],
                frame = aurora,
                timeSeconds = shaderTimeSeconds,
                aspect = vpAspect,
                linearOutput = linearSceneOutput,
                counters = offscreenFrameCounters,
                sceneDepthTexId = godRaysDepthTexId,
                cameraNear = CAMERA_NEAR,
                cameraFar = CAMERA_FAR,
                sampleCount = godRaysSampleCount,
                allowHalfRes = useHalfResGodRays,
                sceneViewportX = vx,
                sceneViewportY = vy,
                sceneViewportW = vw,
                sceneViewportH = vh,
            ) == true
            if (drewGodRays) {
                godRaysExecutedThisFrame = true
            }
        }

        GlesGodRaysFrameAction.DEFER_SKIP_DRAW -> {
            // Deferred by OffscreenPassBudgetArbiter: skip drawGodRays completely so GLES never
            // falls back to full-resolution inline raymarching, and retain any allocated target
            // across transient deferrals.
        }

        GlesGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET -> {
            post?.releaseGodRaysTarget()
        }
    }
}

private fun GlesWorldRenderer.renderBuildStudioGhostOverlaysPass(
    program: GlesProgram?,
    viewProj: FloatArray,
    whiteTextureId: Int,
    isEs3: Boolean,
    directToneMap: Boolean,
) {
    arrayGhostOverlayRenderer.syncAndDraw(
        program = program,
        viewProj = viewProj,
        whiteTextureId = whiteTextureId,
        preview = arrayGhostPreview,
        isEs3 = isEs3,
        directToneMap = directToneMap,
        counters = frameCounters,
    )
    sitTargetGhostOverlayRenderer.syncAndDraw(
        program = program,
        viewProj = viewProj,
        whiteTextureId = whiteTextureId,
        preview = sitTargetGhostPreview,
        isEs3 = isEs3,
        directToneMap = directToneMap,
        counters = frameCounters,
    )
}

/**
 * Returns `true` when world-space overlays (parcel property lines/tints/ban lines, physics shapes,
 * array ghost preview, sit-target ghost preview, parcel highlight, and render metadata) should run
 * in the current pass.
 *
 * 360-degree cubemap face captures provide a non-null [cubemapPoseOverride] and skip these passes
 * without clearing cached GPU overlay buffers.
 */
internal fun shouldRenderGlesWorldOverlays(cubemapPoseOverride: CameraPose?): Boolean = cubemapPoseOverride == null
