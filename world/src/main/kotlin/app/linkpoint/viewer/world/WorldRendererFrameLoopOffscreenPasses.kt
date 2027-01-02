package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.*

internal class PreparedOffscreenFrame(
    val powerPolicy: FilamentPowerLoadPolicy,
    val structuralVer: Long,
    val skyGgxEligible: Boolean,
    val executeSkyGgx: Boolean,
    val projectorGoboAtlasActive: Boolean,
    val executeProjectorGoboAtlas: Boolean,
    val projectorShadowActive: Boolean,
    val projectorShadowBound: List<SpotProjector>,
    val projectorShadowSlotSize: Int,
    val executeProjectorShadow: Boolean,
    val moderateLoad: Boolean = false,
    val waterBoundsCount: Int = 0,
    val runRefraction: Boolean = false,
    val redrawMonoRefraction: Boolean = false,
    val allowLocalProbe: Boolean = false,
    val probeObj: SimObject? = null,
    val probeParams: ReflectionProbeParams? = null,
    val probeTransform: Pair<Vec3, Quat>? = null,
    val probeCenter: Vec3? = null,
    val localProbeEligible: Boolean = false,
    val executeLocalProbe: Boolean = false,
    val redrawLocalProbeScene: Boolean = false,
    val visibleMirror: ResolvedPlanarMirror? = null,
    val redrawMirror: Boolean = false,
    val regionWaterHeight: Float = 0f,
    val runWaterPlanarReflection: Boolean = false,
    val redrawWaterPlanarReflection: Boolean = false,
    val redrawSceneDepth: Boolean = false,
    val executeGodRays: Boolean = false,
)

/**
 * Runs pre-view GPU passes shared between primary [doFrame] and [renderExternalOnlyFrame]
 * strictly inside an active `renderer.beginFrame` / `renderer.endFrame` window, consuming
 * from the shared [prepared] per-frame offscreen pass plan.
 */
internal fun WorldRendererFrameLoopDelegate.runPreViewFramePasses(
    renderer: Renderer,
    prepared: PreparedOffscreenFrame,
) {
    with(host) {
        // Run GPU GGX prefiltering for any ready level-0 sky cubemap inside beginFrame..endFrame.
        if (prepared.executeSkyGgx) {
            applyReadyReflections(renderer)
        } else if (!prepared.skyGgxEligible) {
            applyReadyReflections(renderer = null)
        }
        if (prepared.projectorGoboAtlasActive) {
            if (prepared.executeProjectorGoboAtlas) {
                runProjectorGoboAtlasComposite(renderer)
            }
        } else if (projectorGoboAtlasPass.isReady ||
            materials.projectorGoboAtlas.hasCachedAtlas ||
            materials.pendingProjectorGoboCompositeRequest != null
        ) {
            unbindAndReleaseProjectorGoboAtlas()
        }
        val hadProjectorShadow = materials.hasBoundProjectorShadow
        val boundProjectors = prepared.projectorShadowBound
        if (prepared.projectorShadowActive) {
            val targetSlotSize = prepared.projectorShadowSlotSize
            collectScopedProjectorNativeHandles(boundProjectors, scopedProjectorNativeHandlesScratch)
            if (prepared.executeProjectorShadow) {
                // Ping-pong depth atlas targets render into the inactive back buffer while lit
                // materials sample the front depth texture, eliminating the pre-render unbind.
                val atlasResult = withOpaqueDepthOnlyOverride {
                    projectorShadowPass.render(renderer, boundProjectors, targetSlotSize)
                }
                materials.bindProjectorShadowMap(
                    shadowTexture = projectorShadowPass.depthTexture,
                    lightSpaceMatrix = atlasResult.lightSpaceMatrix0,
                    lightSpaceMatrix1 = atlasResult.lightSpaceMatrix1,
                    activeSlotCount = atlasResult.activeSlotCount,
                    atlasSlotSize = atlasResult.slotSize,
                    scopedNativeHandles = scopedProjectorNativeHandlesScratch,
                )
                projectorShadowTargetValid = projectorShadowPass.isReady
                projectorShadowLastProjectors = boundProjectors
                projectorShadowFramesSinceRedraw = 0
                projectorShadowLastStructuralVersion = prepared.structuralVer
                projectorShadowSceneMotionDirty = false
                projectorShadowAvatarMoved = false
            } else {
                materials.syncScopedProjectorShadowInstances(scopedProjectorNativeHandlesScratch)
                projectorShadowFramesSinceRedraw++
            }
            projectorShadowWasActive = true
        } else {
            materials.bindProjectorShadowMap(null, null)
            projectorShadowPass.releaseTargets()
            projectorShadowTargetValid = false
            projectorShadowWasActive = false
            projectorShadowLastProjectors = emptyList()
            projectorShadowFramesSinceRedraw = 0
            projectorShadowSceneMotionDirty = false
            projectorShadowAvatarMoved = false
        }
        if (hadProjectorShadow != materials.hasBoundProjectorShadow) {
            forceSync = true
        }
    }
}

/**
 * Evaluates all eligible offscreen passes once per `beginFrame`..`endFrame` window so
 * [runPreViewFramePasses] and [renderMonoOffscreenPassesAndMainView] (including
 * [renderExternalOnlyFrame]) consume from one shared [OffscreenPassBudgetArbiter] frame budget.
 */
internal fun WorldRendererFrameLoopDelegate.prepareOffscreenPassFrame(
    renderer: Renderer,
    includeMonoPasses: Boolean,
    activeWidth: Int,
    activeHeight: Int,
    activeAspect: Double,
): PreparedOffscreenFrame = with(host) {
    if (includeMonoPasses) {
        syncMonoOffscreenTargetSize(activeWidth, activeHeight)
    }
    val powerPolicy = currentPowerLoadPolicy()
    val moderateLoad = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ||
        effectiveShadowDetail <= 1
    val gpuBackpressure = beginFrameBackoff.shouldDeferOptionalWork(
        gpuFallenBehind = renderer.hasGpuFallenBehind(),
    )
    val structuralVer = session.scene.structuralVersion

    // 1. Pre-view pass: Sky GGX prefilter (6-face mip pass in ReflectionsManager).
    val skyGgxEligible = effectiveDynamicSkyIbl &&
        powerPolicy.allowDynamicIblRebuilds &&
        reflections.hasPendingGpuPrefilterWork
    val skyGgxMissingTarget = reflections.reflections == null

    // 1b. Pre-view pass: 2-slot projector gobo atlas blit (single-view pass in ProjectorGoboAtlasPass).
    val projectorGoboAtlasActive = materials.hasDistinctDualProjectorGobos
    val projectorGoboAtlasEligible = projectorGoboAtlasActive &&
        materials.pendingProjectorGoboCompositeRequest != null
    val projectorGoboAtlasMissingTarget = projectorGoboAtlasEligible &&
        (!projectorGoboAtlasPass.isReady || !materials.projectorGoboAtlas.hasCachedAtlas)

    // 2. Pre-view pass: Projector shadow atlas (1 or 2 depth slots in ProjectorShadowPass).
    val boundProjectors = activeBoundProjectors
    val projectorShadowActive = projectorShadowEnabledThisFrame && boundProjectors.isNotEmpty()
    val targetSlotSize = activeProjectorShadowSlotSize
    var projectorShadowEligible = false
    var projectorShadowMissingTarget = false
    if (projectorShadowActive) {
        if (projectorShadowPass.needsResize(targetSlotSize)) {
            materials.bindProjectorShadowMap(null, null)
            projectorShadowPass.releaseTargets()
            projectorShadowTargetValid = false
        }
        val hasValidProjectorTarget =
            projectorShadowTargetValid && projectorShadowPass.isReady && materials.hasBoundProjectorShadow
        projectorShadowMissingTarget = !hasValidProjectorTarget
        projectorShadowEligible = FilamentRenderPolicy.shouldRedrawProjectorShadowPass(
            hasValidTarget = hasValidProjectorTarget,
            wasActivePreviousFrame = projectorShadowWasActive,
            framesSinceLastRedraw = projectorShadowFramesSinceRedraw,
            previousProjectors = projectorShadowLastProjectors,
            currentProjectors = boundProjectors,
            structuralVersionChanged = structuralVer != projectorShadowLastStructuralVersion,
            hasSceneMotion = projectorShadowSceneMotionDirty,
            avatarMoved = projectorShadowAvatarMoved,
            moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
        )
    }

    // 3..6. Mono offscreen passes (Refraction, LocalProbe, PlanarMirror, WaterPlanarReflection).
    var waterBoundsCount = 0
    var runRefraction = false
    var waterRefractionEligible = false
    var waterRefractionMissingTarget = false
    var allowLocalProbe = false
    var probeObj: SimObject? = null
    var probeParams: ReflectionProbeParams? = null
    var probeTransform: Pair<Vec3, Quat>? = null
    var probeCenter: Vec3? = null
    var localProbePendingWork = LocalProbeCaptureScheduler.PendingWork.NONE
    var localProbeEligible = false
    var localProbeMissingTarget = false
    var visibleMirror: ResolvedPlanarMirror? = null
    var planarMirrorEligible = false
    var planarMirrorMissingTarget = false
    var regionWaterHeight = 0f
    var runWaterPlanarReflection = false
    var waterPlanarReflectionEligible = false
    var waterPlanarReflectionMissingTarget = false
    var sceneDepthEligible = false
    var sceneDepthMissingTarget = false
    var godRaysEligible = false

    if (includeMonoPasses) {
        val camForward = (Vec3(targetX, targetY, targetZ + 1f) - Vec3(camPos[0], camPos[1], camPos[2])).normalized()
        val lowBudgetOrOverloaded =
            currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                !currentBudget.allowWaterRefraction ||
                !powerPolicy.allowWaterRefraction
        val activeWaterBounds = waterPrimRenderer.activeWaterPrimBounds
        waterBoundsCount = activeWaterBounds.size
        runRefraction = FilamentRenderPolicy.shouldRunRefractionPass(
            showWater = renderDebugFilter.showWater,
            isolatedObject = renderDebugFilter.isolatedLocalId != null,
            isUnderwater = environmentRenderer.isEyeUnderwater,
            hasWaterPrims = waterPrimRenderer.hasActiveWaterPrims,
            cameraZ = camPos[2],
            regionWaterHeight = environmentRenderer.currentRegionWaterHeight,
            cameraForwardZ = camForward.z,
            shadowDetail = effectiveShadowDetail,
            batterySaver = effectiveBatterySaver,
            gpuOverloaded = lowBudgetOrOverloaded,
            deviceTier = deviceTier,
            powerPolicy = powerPolicy,
        ) && postProcessingSupported &&
            refractionPass.hasViewportSize &&
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lastCameraPose,
                aspect = activeAspect.toFloat(),
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                waterHeight = environmentRenderer.currentRegionWaterHeight,
                waterPrimBounds = activeWaterBounds,
                eyeInsideWaterPrim = waterPrimRenderer.isEyeInsideAnyWaterPrim,
                near = CAMERA_NEAR,
            )
        val hasValidRefractionTarget = monoRefractionTargetValid && refractionPass.isReady
        waterRefractionMissingTarget = runRefraction && !hasValidRefractionTarget
        waterRefractionEligible = runRefraction && FilamentRenderPolicy.shouldRedrawRefractionPass(
            hasValidTarget = hasValidRefractionTarget,
            wasActivePreviousFrame = refractionPassActiveNow,
            framesSinceLastRedraw = monoRefractionFramesSinceRedraw,
            previousPose = monoRefractionLastPose,
            currentPose = lastCameraPose,
            moderateLoad = moderateLoad,
            waterVisibilityChanged = waterBoundsCount != monoRefractionLastWaterBoundsCount,
        )

        allowLocalProbe = gpuMipmapGenerationSupported &&
            postProcessingSupported &&
            FilamentRenderPolicy.shouldRunLocalProbeCapture(
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowLocalProbeCapture = currentBudget.allowLocalProbeCapture,
            )
        if (allowLocalProbe) {
            val probeResolution = FilamentRenderPolicy.resolveLocalProbeResolution(
                deviceTier = deviceTier,
                effectsBudgetTier = effectsBudgetTier.toCoreQualityTier(),
                powerPolicy = powerPolicy,
                moderateLoad = moderateLoad,
            )
            val _ = localProbeCapturePass.updateResolution(
                size = probeResolution.size,
                levels = probeResolution.mipLevels,
                onBeforeRelease = {
                    materials.unbindLocalBoxProbeToWhiteCubemap()
                    detachLocalProbeFromIbl()
                },
            )
            val activeProbes = activeLocalProbes
            val captureCandidates = probeCaptureCandidatesScratch
            captureCandidates.clear()
            for (candidateObj in activeProbes) {
                val params = candidateObj.reflectionProbe ?: continue
                if (params.isMirror) continue
                val _ = captureCandidates.add(
                    LocalProbeCaptureScheduler.ProbeCaptureCandidate(
                        localId = candidateObj.localId,
                        isDynamic = params.isDynamic,
                    ),
                )
            }
            val selectedCandidate = localProbeCapturePass.selectNextCaptureCandidate(
                candidates = captureCandidates,
                structuralVersion = structuralVer,
                allowCapture = true,
                allowDynamicRecapture = powerPolicy.allowDynamicProbeRecapture,
            )
            probeObj = if (selectedCandidate != null) {
                activeProbes.firstOrNull { it.localId == selectedCandidate.localId }
            } else {
                enclosingLocalProbeObj
            }
            probeParams = probeObj?.reflectionProbe
            probeTransform = if (probeObj != null && probeParams != null && !probeParams.isMirror) {
                session.scene.worldTransform(probeObj)
            } else {
                null
            }
            probeCenter = probeTransform?.first
            localProbePendingWork = localProbeCapturePass.peekPendingWork(
                probeLocalId = probeObj?.localId,
                probeCenter = probeCenter,
                probe = probeParams,
                structuralVersion = structuralVer,
                moderateLoad = moderateLoad,
                allowCapture = true,
                allowDynamicRecapture = powerPolicy.allowDynamicProbeRecapture,
            )
            localProbeEligible = localProbePendingWork != LocalProbeCaptureScheduler.PendingWork.NONE
            localProbeMissingTarget = localProbeEligible &&
                !localProbeCapturePass.hasReadyTextureFor(probeObj?.localId)
        }

        val allowPlanarMirror = postProcessingSupported && FilamentRenderPolicy.shouldRunPlanarMirrorPass(
            isolatedObject = renderDebugFilter.isolatedLocalId != null,
            shadowDetail = effectiveShadowDetail,
            deviceTier = deviceTier,
            powerPolicy = powerPolicy,
            allowPlanarMirrors = currentBudget.allowPlanarMirrors,
        ) && planarMirrorPass.hasViewportSize && session.scene.hasReflectionProbes
        visibleMirror = if (allowPlanarMirror) {
            val mirrorCuller = FrustumCuller.fromCamera(
                pose = lastCameraPose.copy(fovYDegrees = fovDegrees),
                aspect = activeAspect.toFloat().coerceAtLeast(0.2f),
                near = CAMERA_NEAR,
                far = effectiveDrawDistanceMeters().coerceAtLeast(CAMERA_NEAR + 1f),
            )
            PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = lastCameraPose.eye,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                culler = mirrorCuller,
            )
        } else {
            null
        }
        val hasValidMirrorTarget =
            planarMirrorTargetValid && planarMirrorPass.isReady && materials.hasBoundPlanarMirror
        planarMirrorMissingTarget = visibleMirror != null && !hasValidMirrorTarget
        planarMirrorEligible = visibleMirror != null && FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
            hasValidTarget = hasValidMirrorTarget,
            wasActivePreviousFrame = planarMirrorWasActive,
            framesSinceLastRedraw = planarMirrorFramesSinceRedraw,
            previousMirrorLocalId = planarMirrorLastLocalId,
            currentMirrorLocalId = visibleMirror.localId,
            previousPose = planarMirrorLastPose,
            currentPose = lastCameraPose,
            structuralVersionChanged = structuralVer != planarMirrorLastStructuralVersion,
            moderateLoad = moderateLoad,
        )

        regionWaterHeight = environmentRenderer.currentRegionWaterHeight
        val allowWaterPlanarReflection = postProcessingSupported &&
            waterPlanarReflectionPass.hasViewportSize &&
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                showWater = renderDebugFilter.showWater,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                pictureInPictureMode = pictureInPictureMode,
                cameraZ = lastCameraPose.eye.z,
                waterHeight = regionWaterHeight,
                shadowDetail = effectiveShadowDetail,
                batterySaver = effectiveBatterySaver,
                gpuOverloaded = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowWaterPlanarReflection = currentBudget.allowPlanarMirrors,
            )
        runWaterPlanarReflection = allowWaterPlanarReflection &&
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lastCameraPose,
                aspect = activeAspect.toFloat().coerceAtLeast(0.2f),
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                waterHeight = regionWaterHeight,
                near = CAMERA_NEAR,
            )
        val hasValidWaterReflectionTarget = waterPlanarReflectionTargetValid &&
            waterPlanarReflectionPass.isReady &&
            waterPlanarReflectionLastMatrix != null
        waterPlanarReflectionMissingTarget = runWaterPlanarReflection && !hasValidWaterReflectionTarget
        waterPlanarReflectionEligible = runWaterPlanarReflection &&
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = hasValidWaterReflectionTarget,
                wasActivePreviousFrame = waterPlanarReflectionWasActive,
                framesSinceLastRedraw = waterPlanarReflectionFramesSinceRedraw,
                previousWaterHeight = waterPlanarReflectionLastWaterHeight,
                currentWaterHeight = regionWaterHeight,
                previousPose = waterPlanarReflectionLastPose,
                currentPose = lastCameraPose,
                structuralVersionChanged = structuralVer != waterPlanarReflectionLastStructuralVersion,
                moderateLoad = moderateLoad,
            )

        val particleSoftDepthAllowed = visionSphereOverlay.resolveSoftDepthAllowed(
            host = host,
            hasActiveParticles = hasActiveParticlesThisFrame,
            effectiveBatterySaver = effectiveBatterySaver || powerPolicy.batterySaverEnabled,
            conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE || powerPolicy.conserveMode,
            gpuOverloaded = powerPolicy.gpuOverloaded,
            thermalThrottling = powerPolicy.thermalThrottling,
            allowOptionalPostFx = currentBudget.allowOptionalPostFx && powerPolicy.allowOptionalPostFx,
            allowDedicatedSceneDepthPass = currentBudget.allowWaterRefraction,
        )
        // Reserve no duplicate depth pass when refraction can redraw. If its optional
        // budget is deferred, the main-view binding below rejects incompatible cached depth.
        val refractionSuppliesParticleDepth = runRefraction &&
            (
                (
                    hasValidRefractionTarget && refractionPass.depthTexture != null &&
                        FilamentRenderPolicy.isParticleDepthPoseCompatible(monoRefractionLastPose, lastCameraPose)
                    ) ||
                    waterRefractionEligible
                )
        val runSceneDepth = particleSoftDepthAllowed && !refractionSuppliesParticleDepth
        val hasValidSceneDepthTarget =
            sceneDepthTargetValid && sceneDepthPass.isReady && sceneDepthPass.depthTexture != null
        sceneDepthMissingTarget = runSceneDepth && !hasValidSceneDepthTarget
        sceneDepthEligible = runSceneDepth && FilamentRenderPolicy.shouldRedrawSceneDepthPass(
            hasValidTarget = hasValidSceneDepthTarget,
            wasActivePreviousFrame = sceneDepthWasActive,
            framesSinceLastRedraw = sceneDepthFramesSinceRedraw,
            previousPose = sceneDepthLastPose,
            currentPose = lastCameraPose,
            moderateLoad = moderateLoad,
        )
        godRaysEligible = shouldRunFilamentHalfResGodRays(
            hasActiveGodRays = environmentRenderer.isGodRaysActive,
            godRaysStrength = environmentRenderer.activeGodRaysStrength,
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            hasViewportSize = godRaysPass.hasViewportSize,
        )
    }

    val plan = offscreenPassCoordinator.planFrame(
        OffscreenFramePassCandidates(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            powerPolicy = powerPolicy,
            moderateLoad = moderateLoad,
            gpuBackpressure = gpuBackpressure,
            skyGgxPrefilterEligible = skyGgxEligible,
            skyGgxPrefilterMissingTarget = skyGgxMissingTarget,
            projectorShadowEligible = projectorShadowEligible,
            projectorShadowSlotCount = boundProjectors.size.coerceAtMost(ProjectorShadowPass.MAX_ATLAS_SLOTS),
            projectorShadowMissingTarget = projectorShadowMissingTarget,
            projectorGoboAtlasEligible = projectorGoboAtlasEligible,
            projectorGoboAtlasMissingTarget = projectorGoboAtlasMissingTarget,
            waterRefractionEligible = waterRefractionEligible,
            waterRefractionMissingTarget = waterRefractionMissingTarget,
            planarMirrorEligible = planarMirrorEligible,
            planarMirrorMissingTarget = planarMirrorMissingTarget,
            waterPlanarReflectionEligible = waterPlanarReflectionEligible,
            waterPlanarReflectionMissingTarget = waterPlanarReflectionMissingTarget,
            sceneDepthEligible = sceneDepthEligible,
            sceneDepthMissingTarget = sceneDepthMissingTarget,
            localProbeEligible = localProbeEligible,
            localProbePrefiltering = localProbePendingWork == LocalProbeCaptureScheduler.PendingWork.PREFILTER_MIP,
            localProbeMissingTarget = localProbeMissingTarget,
            godRaysEligible = godRaysEligible,
        ),
    )

    val executeSkyGgx = skyGgxEligible && plan.shouldExecute(OffscreenPassKind.SKY_GGX_PREFILTER)
    val executeProjectorGoboAtlas = projectorGoboAtlasEligible &&
        plan.shouldExecute(OffscreenPassKind.PROJECTOR_GOBO_ATLAS)
    val executeProjectorShadow = projectorShadowEligible && plan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW)
    val redrawMonoRefraction = waterRefractionEligible && plan.shouldExecute(OffscreenPassKind.WATER_REFRACTION)
    val executeLocalProbe = localProbeEligible && plan.shouldExecute(OffscreenPassKind.LOCAL_PROBE)
    val redrawLocalProbeScene = executeLocalProbe &&
        localProbePendingWork == LocalProbeCaptureScheduler.PendingWork.CAPTURE_FACE
    val redrawMirror = planarMirrorEligible && plan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR)
    val redrawWaterPlanarReflection = waterPlanarReflectionEligible &&
        plan.shouldExecute(OffscreenPassKind.WATER_PLANAR_REFLECTION)
    val redrawSceneDepth = sceneDepthEligible && plan.shouldExecute(OffscreenPassKind.SCENE_DEPTH)
    val executeGodRays = godRaysEligible && plan.shouldExecute(OffscreenPassKind.GOD_RAYS)

    lastFrameOffscreenProjectorShadowSlots = if (executeProjectorShadow) {
        boundProjectors.size.coerceAtMost(ProjectorShadowPass.MAX_ATLAS_SLOTS)
    } else {
        0
    }
    lastFrameOffscreenLocalProbeSceneRedraw = redrawLocalProbeScene
    lastFrameOffscreenMirrorRedraw = redrawMirror
    lastFrameOffscreenWaterReflectionRedraw = redrawWaterPlanarReflection
    lastFrameOffscreenRefractionPasses = if (redrawMonoRefraction) 1 else 0
    lastFrameOffscreenSceneDepthRedraw = redrawSceneDepth

    PreparedOffscreenFrame(
        powerPolicy = powerPolicy,
        structuralVer = structuralVer,
        skyGgxEligible = skyGgxEligible,
        executeSkyGgx = executeSkyGgx,
        projectorGoboAtlasActive = projectorGoboAtlasActive,
        executeProjectorGoboAtlas = executeProjectorGoboAtlas,
        projectorShadowActive = projectorShadowActive,
        projectorShadowBound = boundProjectors,
        projectorShadowSlotSize = targetSlotSize,
        executeProjectorShadow = executeProjectorShadow,
        moderateLoad = moderateLoad,
        waterBoundsCount = waterBoundsCount,
        runRefraction = runRefraction,
        redrawMonoRefraction = redrawMonoRefraction,
        allowLocalProbe = allowLocalProbe,
        probeObj = probeObj,
        probeParams = probeParams,
        probeTransform = probeTransform,
        probeCenter = probeCenter,
        localProbeEligible = localProbeEligible,
        executeLocalProbe = executeLocalProbe,
        redrawLocalProbeScene = redrawLocalProbeScene,
        visibleMirror = visibleMirror,
        redrawMirror = redrawMirror,
        regionWaterHeight = regionWaterHeight,
        runWaterPlanarReflection = runWaterPlanarReflection,
        redrawWaterPlanarReflection = redrawWaterPlanarReflection,
        redrawSceneDepth = redrawSceneDepth,
        executeGodRays = executeGodRays,
    )
}

/**
 * Unbinds and resizes mono offscreen targets ([refractionPass] and [planarMirrorPass]) when
 * active presentation dimensions change (entering/resizing external-display-only mode or
 * returning to the primary surface).
 */
internal fun WorldRendererFrameLoopDelegate.syncMonoOffscreenTargetSizeImpl(width: Int, height: Int) {
    with(host) {
        val _ = monoOffscreenTargetSize.syncIfNeeded(
            targetWidth = width,
            targetHeight = height,
            targetsHaveViewportSize = refractionPass.hasViewportSize &&
                planarMirrorPass.hasViewportSize &&
                waterPlanarReflectionPass.hasViewportSize &&
                sceneDepthPass.hasViewportSize &&
                godRaysPass.hasViewportSize,
        ) { targetW, targetH ->
            // Unbind before resizing so no water, particle, or mirror MaterialInstance retains a
            // reference to a texture destroyed inside RefractionPass.resize(), SceneDepthPass.resize(),
            // PlanarMirrorPass.resize(), or WaterPlanarReflectionPass.resize().
            bindWaterRefractionMap(null)
            bindParticleSceneDepthMap(null)
            refractionPassActiveNow = false
            monoRefractionTargetValid = false
            monoRefractionLastPose = null
            monoRefractionFramesSinceRedraw = 0
            monoRefractionLastWaterBoundsCount = -1
            refractionPass.resize(targetW, targetH)
            sceneDepthTargetValid = false
            sceneDepthWasActive = false
            sceneDepthLastPose = null
            sceneDepthFramesSinceRedraw = 0
            sceneDepthPass.resize(targetW, targetH)
            godRaysPass.resize(targetW, targetH)
            environmentRenderer.setGodRaysDirectFallbackSuppressed(false)
            materials.bindPlanarMirrorMap(null, null)
            planarMirrorTargetValid = false
            planarMirrorWasActive = false
            planarMirrorLastLocalId = null
            planarMirrorLastPose = null
            planarMirrorFramesSinceRedraw = 0
            planarMirrorLastMatrix = null
            planarMirrorPass.resize(targetW, targetH)
            environmentRenderer.bindPlanarReflectionMap(null, null)
            waterPlanarReflectionTargetValid = false
            waterPlanarReflectionWasActive = false
            waterPlanarReflectionLastWaterHeight = Float.NaN
            waterPlanarReflectionLastPose = null
            waterPlanarReflectionFramesSinceRedraw = 0
            waterPlanarReflectionLastMatrix = null
            waterPlanarReflectionPass.resize(targetW, targetH)
        }
    }
}

/**
 * Executes the mono offscreen passes ([refractionPass], [localProbeCapturePass],
 * [planarMirrorPass], and [waterPlanarReflectionPass]) according to the shared [prepared]
 * per-frame offscreen pass plan and renders the main [view] for the active viewport.
 */
internal fun WorldRendererFrameLoopDelegate.renderMonoOffscreenPassesAndMainView(
    renderer: Renderer,
    activeWidth: Int,
    activeHeight: Int,
    activeAspect: Double,
    prepared: PreparedOffscreenFrame,
    effectiveStereoActive: Boolean = host.activeFrameEffectiveStereoActive,
) {
    with(host) {
        val powerPolicy = prepared.powerPolicy
        val moderateLoad = prepared.moderateLoad
        val waterBoundsCount = prepared.waterBoundsCount
        val runRefraction = prepared.runRefraction
        val redrawMonoRefraction = prepared.redrawMonoRefraction
        val allowLocalProbe = prepared.allowLocalProbe
        val probeObj = prepared.probeObj
        val probeParams = prepared.probeParams
        val probeTransform = prepared.probeTransform
        val probeCenter = prepared.probeCenter
        val redrawLocalProbe = prepared.redrawLocalProbeScene
        val deferLocalProbeStep = prepared.localProbeEligible && !prepared.executeLocalProbe
        val visibleMirror = prepared.visibleMirror
        val structuralVer = prepared.structuralVer
        val redrawMirror = prepared.redrawMirror
        val regionWaterHeight = prepared.regionWaterHeight
        val runWaterPlanarReflection = prepared.runWaterPlanarReflection
        val redrawWaterPlanarReflection = prepared.redrawWaterPlanarReflection
        if (shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = redrawMonoRefraction,
                redrawLocalProbe = redrawLocalProbe,
                redrawPlanarMirror = redrawMirror,
                redrawWaterPlanarReflection = redrawWaterPlanarReflection,
                hasBoundParticleSceneDepthTexture = activeParticleSceneDepthTexture != null,
                hasActiveParticles = hasActiveParticlesThisFrame,
                hasBoundGodRaysSceneDepthTexture = environmentRenderer.hasBoundGodRaysSceneDepth,
                hasActiveGodRays = environmentRenderer.isGodRaysActive,
                hasBoundVisionSphereSceneDepthTexture = visionSphereOverlay.hasBoundSceneDepth,
                hasActiveVisionSphere = visionSphereOverlay.isActive,
            )
        ) {
            // Keep main-view depth unbound whenever RefractionPass redraws (preventing a
            // depth read-write feedback loop) or when consumers need isolation during a
            // redrawing probe, mirror, or water reflection pass.
            bindParticleSceneDepthMap(null)
        }
        WaterRefractionPassScope.renderMonoPasses(
            runRefraction = runRefraction,
            redrawRefraction = redrawMonoRefraction,
            redrawLocalProbe = redrawLocalProbe,
            redrawPlanarMirror = redrawMirror,
            redrawWaterPlanarReflection = redrawWaterPlanarReflection,
            unbindRefraction = { bindWaterRefractionMap(null) },
            unbindWaterPlanarReflection = { environmentRenderer.bindPlanarReflectionMap(null, null) },
            renderRefractionPass = {
                if (runRefraction) {
                    if (redrawMonoRefraction) {
                        refractionPass.render(renderer)
                        monoRefractionTargetValid = refractionPass.isReady
                        monoRefractionLastPose = lastCameraPose
                        monoRefractionFramesSinceRedraw = 0
                        monoRefractionLastWaterBoundsCount = waterBoundsCount
                    } else {
                        monoRefractionFramesSinceRedraw++
                    }
                    refractionPassActiveNow = true
                } else {
                    refractionPassActiveNow = false
                    monoRefractionFramesSinceRedraw = 0
                    monoRefractionLastWaterBoundsCount = waterBoundsCount
                    if (FilamentRenderPolicy.shouldReleaseRefractionTarget(effectiveShadowDetail, powerPolicy, deviceTier)) {
                        releaseRefractionTargets()
                    }
                }
            },
            renderLocalProbePass = {
                // Amortized local reflection probe cubemap capture (1 face/frame into double-buffered staging).
                if (allowLocalProbe) {
                    val _ = localProbeCapturePass.stepAndRender(
                        renderer = renderer,
                        probeLocalId = probeObj?.localId,
                        probeCenter = probeCenter,
                        probe = probeParams,
                        structuralVersion = structuralVer,
                        cameraNear = CAMERA_NEAR,
                        cameraFar = CAMERA_FAR,
                        moderateLoad = moderateLoad,
                        allowCapture = true,
                        allowDynamicRecapture = powerPolicy.allowDynamicProbeRecapture,
                        deferStep = deferLocalProbeStep,
                    )
                    // Keep global IndirectLightManager bound strictly to the camera-enclosing
                    // probe for diffuse SH irradiance and sky fallback, while per-object box
                    // probe buckets supply localized specular reflections across up to 4 probes.
                    val cameraProbeObj = enclosingLocalProbeObj
                    val cameraLocalProbe = cameraProbeObj?.let { localProbeCapturePass.readyResultFor(it.localId) }
                    val nextLocalCubemap = cameraLocalProbe?.texture
                    val nextLocalSh = cameraLocalProbe?.shIrradiance
                    if (nextLocalCubemap !== activeLocalProbeTexture || nextLocalSh !== activeLocalProbeSh) {
                        val transitionSec = if (localProbeCapturePass.hasPendingRetired) {
                            0f
                        } else {
                            IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS
                        }
                        activeLocalProbeTexture = nextLocalCubemap
                        activeLocalProbeSh = nextLocalSh
                        if (ibl.updateReflections(
                                engine = engine,
                                scene = scene,
                                reflections = nextLocalCubemap ?: reflections.reflections,
                                shOverride = nextLocalSh,
                                transitionSeconds = transitionSec,
                            )
                        ) {
                            stats = stats.copy(iblRebuilds = ibl.rebuilds)
                        }
                    }
                    val boundProbeIds = boundLocalBoxProbeIdsScratch
                    boundProbeIds.clear()
                    val maxMipLevel = (localProbeCapturePass.cubemapLevels - 1).toFloat()
                    val skyProbeScale = ibl.skyProbeScale
                    val cameraProbeId = cameraProbeObj?.localId
                    val transformScratch = localProbeTransformScratch
                    val diffuseShScratch = localProbeDiffuseShScratch
                    for (candidateObj in activeLocalProbes) {
                        val params = candidateObj.reflectionProbe ?: continue
                        if (params.isMirror) continue
                        val readyProbe = localProbeCapturePass.readyResultFor(candidateObj.localId) ?: continue
                        if (!session.scene.worldTransformInto(candidateObj, transformScratch)) continue
                        val isCameraProbe = candidateObj.localId == cameraProbeId
                        val useNativeIbl = LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                            isCameraProbe = isCameraProbe,
                            iblInstalled = ibl.installed,
                            boundReflectionsMatchesProbe = ibl.boundReflections === readyProbe.texture,
                            isReflectionsTransitioning = ibl.isReflectionsTransitioning,
                            probeHasSh = readyProbe.shIrradiance != null,
                            isUsingLocalProbeSh = ibl.isUsingLocalProbeSh,
                        )
                        val probeWeight = LocalBoxProbeBindingLogic.resolveBucketProbeWeight()
                        val probeIblIntensity = LocalBoxProbeBindingLogic.resolveRadianceScale(skyProbeScale, params.ambiance)
                        val probeDiffuseSh = LocalBoxProbeBindingLogic.resolveScaledProbeDiffuseSh(
                            readyProbe.shIrradiance,
                            ibl.resolveEffectiveIblIntensityForProbe(params.ambiance, lighting.ambient),
                            diffuseShScratch,
                        )
                        materials.bindLocalBoxProbeBucketFromTransform(
                            probeLocalId = candidateObj.localId,
                            probeTexture = readyProbe.texture,
                            centerX = transformScratch[0],
                            centerY = transformScratch[1],
                            centerZ = transformScratch[2],
                            rotX = transformScratch[3],
                            rotY = transformScratch[4],
                            rotZ = transformScratch[5],
                            rotW = transformScratch[6],
                            halfExtentX = candidateObj.scale.x * 0.5f,
                            halfExtentY = candidateObj.scale.y * 0.5f,
                            halfExtentZ = candidateObj.scale.z * 0.5f,
                            maxMipLevel = maxMipLevel,
                            iblIntensity = probeIblIntensity,
                            weight = probeWeight,
                            isSphere = !params.isBox,
                            useNativeIbl = useNativeIbl,
                            diffuseSh12 = probeDiffuseSh,
                        )
                        val _ = boundProbeIds.add(candidateObj.localId)
                    }
                    materials.unbindInactiveLocalBoxProbes(boundProbeIds)
                    localProbeCapturePass.destroyRetired(
                        onBeforeRetire = { retired ->
                            materials.unbindLocalBoxProbeIfRetiring(retired)
                            if (ibl.snapReflectionsIfRetiring(engine, scene, retired, reflections.reflections)) {
                                stats = stats.copy(iblRebuilds = ibl.rebuilds)
                            }
                        },
                    )
                } else {
                    materials.unbindLocalBoxProbeIfBound()
                    detachLocalProbeFromIbl()
                    if (FilamentRenderPolicy.shouldReleaseLocalProbeTargets(
                            dynamicSkyIbl = effectiveDynamicSkyIbl,
                            deviceTier = deviceTier,
                            powerPolicy = powerPolicy,
                            allowLocalProbeCapture = currentBudget.allowLocalProbeCapture,
                        ) &&
                        localProbeCapturePass.hasAllocatedTargets
                    ) {
                        localProbeCapturePass.releaseTargets(
                            onBeforeRetire = { materials.unbindLocalBoxProbeToWhiteCubemap() },
                        )
                    }
                }
            },
            renderPlanarMirrorPass = {
                // Dedicated half-res planar mirror reflection pass (MIRROR_LAYER excluded on pass view).
                if (visibleMirror != null) {
                    if (redrawMirror) {
                        // Unbind before writing to prevent a read/write feedback loop.
                        materials.bindPlanarMirrorMap(null, null)
                        val matrix = planarMirrorPass.render(
                            renderer = renderer,
                            mainCameraPose = lastCameraPose,
                            fovYDegrees = fovDegrees.toDouble(),
                            aspect = activeAspect,
                            mirror = visibleMirror,
                            cameraNear = CAMERA_NEAR,
                            cameraFar = CAMERA_FAR,
                        )
                        if (matrix != null && planarMirrorPass.isReady) {
                            val copied = matrix.copyOf()
                            materials.bindPlanarMirrorMap(
                                texture = planarMirrorPass.texture,
                                mirrorMatrix = copied,
                                activeMirrorLocalId = visibleMirror.localId,
                                maxLod = planarMirrorPass.maxLod,
                            )
                            planarMirrorLastMatrix = copied
                            planarMirrorTargetValid = true
                            planarMirrorLastLocalId = visibleMirror.localId
                            planarMirrorLastPose = lastCameraPose
                            planarMirrorFramesSinceRedraw = 0
                            planarMirrorLastStructuralVersion = structuralVer
                        } else {
                            planarMirrorTargetValid = false
                            planarMirrorLastMatrix = null
                        }
                    } else {
                        planarMirrorFramesSinceRedraw++
                        val cachedMatrix = planarMirrorLastMatrix
                        if (cachedMatrix != null &&
                            canReuseDeferredPlanarMirror(
                                hasValidTarget = planarMirrorTargetValid && planarMirrorPass.isReady,
                                renderedMirrorLocalId = planarMirrorLastLocalId,
                                visibleMirrorLocalId = visibleMirror.localId,
                            )
                        ) {
                            materials.bindPlanarMirrorMap(
                                texture = planarMirrorPass.texture,
                                mirrorMatrix = cachedMatrix,
                                activeMirrorLocalId = visibleMirror.localId,
                                maxLod = planarMirrorPass.maxLod,
                            )
                        } else {
                            // Do not relabel another mirror's cached reflection while budget defers redraw.
                            materials.bindPlanarMirrorMap(null, null)
                        }
                    }
                    planarMirrorWasActive = true
                } else {
                    materials.bindPlanarMirrorMap(null, null)
                    planarMirrorWasActive = false
                    planarMirrorLastLocalId = null
                    planarMirrorFramesSinceRedraw = 0
                    if (FilamentRenderPolicy.shouldReleasePlanarMirrorTarget(
                            shadowDetail = effectiveShadowDetail,
                            deviceTier = deviceTier,
                            powerPolicy = powerPolicy,
                            allowPlanarMirrors = currentBudget.allowPlanarMirrors,
                        ) &&
                        planarMirrorPass.isReady
                    ) {
                        planarMirrorPass.releaseTarget()
                        planarMirrorTargetValid = false
                        planarMirrorLastMatrix = null
                    }
                }
            },
            renderWaterPlanarReflectionPass = {
                // Dedicated half-res planar water reflection pass (WATER_LAYER, MIRROR_LAYER, and
                // SCREEN_OVERLAY_LAYER excluded on pass view).
                if (runWaterPlanarReflection) {
                    if (redrawWaterPlanarReflection) {
                        // Unbind before writing to prevent a read/write feedback loop.
                        environmentRenderer.bindPlanarReflectionMap(null, null)
                        val matrix = waterPlanarReflectionPass.render(
                            renderer = renderer,
                            mainCameraPose = lastCameraPose,
                            fovYDegrees = fovDegrees.toDouble(),
                            aspect = activeAspect,
                            waterHeight = regionWaterHeight,
                            cameraNear = CAMERA_NEAR,
                            cameraFar = CAMERA_FAR,
                        )
                        if (matrix != null && waterPlanarReflectionPass.isReady) {
                            val copied = matrix.copyOf()
                            environmentRenderer.bindPlanarReflectionMap(
                                texture = waterPlanarReflectionPass.texture,
                                reflectionMatrix = copied,
                                maxLod = waterPlanarReflectionPass.maxLod,
                            )
                            waterPlanarReflectionLastMatrix = copied
                            waterPlanarReflectionTargetValid = true
                            waterPlanarReflectionLastWaterHeight = regionWaterHeight
                            waterPlanarReflectionLastPose = lastCameraPose
                            waterPlanarReflectionFramesSinceRedraw = 0
                            waterPlanarReflectionLastStructuralVersion = structuralVer
                        } else {
                            waterPlanarReflectionTargetValid = false
                            waterPlanarReflectionLastMatrix = null
                        }
                    } else {
                        waterPlanarReflectionFramesSinceRedraw++
                        val cachedMatrix = waterPlanarReflectionLastMatrix
                        if (cachedMatrix != null) {
                            environmentRenderer.bindPlanarReflectionMap(
                                texture = waterPlanarReflectionPass.texture,
                                reflectionMatrix = cachedMatrix,
                                maxLod = waterPlanarReflectionPass.maxLod,
                            )
                        }
                    }
                    waterPlanarReflectionWasActive = true
                } else {
                    environmentRenderer.bindPlanarReflectionMap(null, null)
                    waterPlanarReflectionWasActive = false
                    waterPlanarReflectionFramesSinceRedraw = 0
                    if (FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                            shadowDetail = effectiveShadowDetail,
                            deviceTier = deviceTier,
                            powerPolicy = powerPolicy,
                            allowWaterPlanarReflection = currentBudget.allowPlanarMirrors,
                            pictureInPictureMode = pictureInPictureMode,
                        ) &&
                        waterPlanarReflectionPass.isReady
                    ) {
                        waterPlanarReflectionPass.releaseTarget()
                        waterPlanarReflectionTargetValid = false
                        waterPlanarReflectionLastMatrix = null
                    }
                }
            },
            bindMonoRefraction = { bindWaterRefractionMap(refractionPass.texture, refractionPass.depthTexture) },
            renderMainView = {
                val particleDepthDecision = resolveParticleSceneDepthPlan(
                    hasActiveParticles = hasActiveParticlesThisFrame,
                    deviceTier = deviceTier,
                    batterySaverEnabled = effectiveBatterySaver || powerPolicy.batterySaverEnabled,
                    conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE || powerPolicy.conserveMode,
                    refractionActiveAndValid = runRefraction && monoRefractionTargetValid && refractionPass.isReady &&
                        FilamentRenderPolicy.isParticleDepthPoseCompatible(monoRefractionLastPose, lastCameraPose),
                    hasRefractionDepthTexture = refractionPass.depthTexture != null,
                    sceneDepthPassHasViewportSize = postProcessingSupported && sceneDepthPass.hasViewportSize,
                    sceneDepthPassReady = sceneDepthPass.isReady,
                    redrawSceneDepthThisFrame = prepared.redrawSceneDepth,
                    hasValidSceneDepthTexture = sceneDepthTargetValid &&
                        sceneDepthPass.isReady &&
                        sceneDepthPass.depthTexture != null &&
                        FilamentRenderPolicy.isParticleDepthPoseCompatible(sceneDepthLastPose, lastCameraPose),
                    hasActiveGodRays = environmentRenderer.isGodRaysActive,
                    hasActiveVisionSphere = visionSphereOverlay.isActive,
                    gpuOverloaded = powerPolicy.gpuOverloaded,
                    thermalThrottling = powerPolicy.thermalThrottling,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx && powerPolicy.allowOptionalPostFx,
                    allowDedicatedSceneDepthPass = currentBudget.allowWaterRefraction,
                )
                if (particleDepthDecision.shouldReleaseSceneDepthTarget) {
                    releaseSceneDepthTarget()
                }
                if (particleDepthDecision.shouldRunSceneDepthPass) {
                    visionSphereOverlay.unbindAllSceneDepthConsumers(host)
                    renderSceneDepthPassWithDepthOnlyOverride(renderer)
                    sceneDepthTargetValid = sceneDepthPass.isReady && sceneDepthPass.depthTexture != null
                    sceneDepthWasActive = true
                    sceneDepthLastPose = lastCameraPose
                    sceneDepthFramesSinceRedraw = 0
                } else if (particleDepthDecision.source == ParticleSceneDepthSource.SCENE_DEPTH_PASS) {
                    sceneDepthFramesSinceRedraw++
                    sceneDepthWasActive = true
                } else {
                    sceneDepthWasActive = false
                    sceneDepthFramesSinceRedraw = 0
                }
                val nextParticleDepth = selectParticleSceneDepthTexture(
                    decision = particleDepthDecision,
                    refractionDepthTexture = refractionPass.depthTexture,
                    sceneDepthTexture = sceneDepthPass.depthTexture,
                )
                visionSphereOverlay.syncMainViewSceneDepth(host, nextParticleDepth)
                val runHalfResGodRays = shouldRunFilamentHalfResGodRays(
                    hasActiveGodRays = environmentRenderer.isGodRaysActive,
                    godRaysStrength = environmentRenderer.activeGodRaysStrength,
                    deviceTier = deviceTier,
                    postProcessingSupported = postProcessingSupported,
                    hasViewportSize = godRaysPass.hasViewportSize,
                )
                when (
                    resolveFilamentGodRaysFrameAction(
                        runHalfResGodRays = runHalfResGodRays,
                        executeGodRaysInPlan = prepared.executeGodRays,
                    )
                ) {
                    FilamentGodRaysFrameAction.EXECUTE_HALF_RES -> {
                        val halfResActive = godRaysPass.renderAndBindComposite(
                            renderer = renderer,
                            depthTexture = nextParticleDepth,
                            cameraNear = CAMERA_NEAR,
                            cameraFar = CAMERA_FAR,
                        )
                        environmentRenderer.setGodRaysDirectFallbackSuppressed(halfResActive)
                    }

                    FilamentGodRaysFrameAction.DEFER_SUPPRESS_DIRECT_FALLBACK -> {
                        godRaysPass.suspendCompositeForDeferral()
                        environmentRenderer.setGodRaysDirectFallbackSuppressed(true)
                    }

                    FilamentGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET -> {
                        if (godRaysPass.isReady || godRaysPass.isCompositeActive) {
                            godRaysPass.releaseTarget()
                        }
                        environmentRenderer.setGodRaysDirectFallbackSuppressed(false)
                    }
                }
                if (arCoreSessionActive) {
                    arCoreSceneLayer?.renderCameraBackground(renderer, activeWidth, activeHeight)
                }
                lookCompareDelegate.renderMainMonoViewWithOptionalSplitWipe(
                    renderer = renderer,
                    view = view,
                    camera = camera,
                    comparison = cinematicLookComparison,
                    appliedColorGrading = appliedColorGrading,
                    effectiveBatterySaver = effectiveBatterySaver,
                    thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
                    stereoPreviewEnabled = effectiveStereoActive,
                    capturingPanorama = cubemapPoseOverride != null,
                    activeWidth = activeWidth,
                    activeHeight = activeHeight,
                    activeAspect = activeAspect,
                    fovDegrees = fovDegrees.toDouble(),
                    near = CAMERA_NEAR.toDouble(),
                    far = CAMERA_FAR.toDouble(),
                    deviceTier = deviceTier,
                    gpuOverloadedOrConserve = framePacing.isGpuOverloaded ||
                        currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                    postProcessingSupported = postProcessingSupported,
                    acquireSplitLeftView = { secondaryViews.acquire(SecondaryViewRole.SPLIT_WIPE_LEFT) },
                    releaseSplitLeftView = { secondaryViews.release(SecondaryViewRole.SPLIT_WIPE_LEFT) },
                    onSplitWipeTemporalSuspendChanged = { onSplitWipeTemporalSuspendChanged() },
                )
            },
        )
    }
}

internal fun WorldRendererFrameLoopDelegate.renderSecondaryExternalFrame(
    extSc: SwapChain,
    frameTimeNanos: Long,
): Long = host.renderSecondaryExternalFrameWithDedicatedView(extSc, frameTimeNanos)

/**
 * Re-renders active view-dependent offscreen passes ([refractionPass], [planarMirrorPass],
 * [waterPlanarReflectionPass], [sceneDepthPass], and half-resolution [godRaysPass]) for a
 * custom-aspect hi-res snapshot at `[snapshotWidth] x [snapshotHeight]` (`[snapshotAspect]`).
 *
 * Must be called strictly inside an isolated snapshot `Renderer.beginFrame`..`Renderer.endFrame`
 * window AFTER `host.camera` projection and Aurora/god-ray uniforms have been updated to
 * [snapshotAspect], and BEFORE `renderer.render(builtView)`. Preserves
 * [shouldUnbindParticleSceneDepthBeforeOffscreenPasses] and [WaterRefractionPassScope] unbind
 * ordering so no offscreen pass creates a texture read-write feedback loop.
 */
internal fun WorldRendererFrameLoopDelegate.refreshOffscreenPassesForSnapshotAspect(
    renderer: Renderer,
    snapshotWidth: Int,
    snapshotHeight: Int,
    snapshotAspect: Double,
    prepared: PreparedOffscreenFrame,
) {
    with(host) {
        val powerPolicy = prepared.powerPolicy
        val snapshotAspectFloat = snapshotAspect.toFloat().coerceAtLeast(0.2f)
        val camForward = (Vec3(targetX, targetY, targetZ + 1f) - Vec3(camPos[0], camPos[1], camPos[2])).normalized()
        val lowBudgetOrOverloaded =
            currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                !currentBudget.allowWaterRefraction ||
                !powerPolicy.allowWaterRefraction
        val activeWaterBounds = waterPrimRenderer.activeWaterPrimBounds
        val regionWaterHeight = environmentRenderer.currentRegionWaterHeight

        val runSnapshotRefraction = postProcessingSupported &&
            FilamentRenderPolicy.shouldRunRefractionPass(
                showWater = renderDebugFilter.showWater,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                isUnderwater = environmentRenderer.isEyeUnderwater,
                hasWaterPrims = waterPrimRenderer.hasActiveWaterPrims,
                cameraZ = camPos[2],
                regionWaterHeight = regionWaterHeight,
                cameraForwardZ = camForward.z,
                shadowDetail = effectiveShadowDetail,
                batterySaver = effectiveBatterySaver,
                gpuOverloaded = lowBudgetOrOverloaded,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
            ) &&
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lastCameraPose,
                aspect = snapshotAspectFloat,
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                waterHeight = regionWaterHeight,
                waterPrimBounds = activeWaterBounds,
                eyeInsideWaterPrim = waterPrimRenderer.isEyeInsideAnyWaterPrim,
                near = CAMERA_NEAR,
            )

        val allowPlanarMirror = postProcessingSupported &&
            FilamentRenderPolicy.shouldRunPlanarMirrorPass(
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                shadowDetail = effectiveShadowDetail,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowPlanarMirrors = currentBudget.allowPlanarMirrors,
            ) &&
            session.scene.hasReflectionProbes
        val snapshotMirror = if (allowPlanarMirror) {
            val mirrorCuller = FrustumCuller.fromCamera(
                pose = lastCameraPose.copy(fovYDegrees = fovDegrees),
                aspect = snapshotAspectFloat,
                near = CAMERA_NEAR,
                far = effectiveDrawDistanceMeters().coerceAtLeast(CAMERA_NEAR + 1f),
            )
            PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = lastCameraPose.eye,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                culler = mirrorCuller,
            )
        } else {
            null
        }
        val runSnapshotPlanarMirror = snapshotMirror != null

        val runSnapshotWaterPlanarReflection = postProcessingSupported &&
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                showWater = renderDebugFilter.showWater,
                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                pictureInPictureMode = pictureInPictureMode,
                cameraZ = lastCameraPose.eye.z,
                waterHeight = regionWaterHeight,
                shadowDetail = effectiveShadowDetail,
                batterySaver = effectiveBatterySaver,
                gpuOverloaded = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                allowWaterPlanarReflection = currentBudget.allowPlanarMirrors,
            ) &&
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lastCameraPose,
                aspect = snapshotAspectFloat,
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                waterHeight = regionWaterHeight,
                near = CAMERA_NEAR,
            )

        if (shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = runSnapshotRefraction,
                redrawLocalProbe = false,
                redrawPlanarMirror = runSnapshotPlanarMirror,
                redrawWaterPlanarReflection = runSnapshotWaterPlanarReflection,
                hasBoundParticleSceneDepthTexture = activeParticleSceneDepthTexture != null,
                hasActiveParticles = hasActiveParticlesThisFrame,
                hasBoundGodRaysSceneDepthTexture = environmentRenderer.hasBoundGodRaysSceneDepth,
                hasActiveGodRays = environmentRenderer.isGodRaysActive,
                hasBoundVisionSphereSceneDepthTexture = visionSphereOverlay.hasBoundSceneDepth,
                hasActiveVisionSphere = visionSphereOverlay.isActive,
            )
        ) {
            visionSphereOverlay.unbindAllSceneDepthConsumers(host)
        }
        godRaysPass.unbindCompositeTexture()

        WaterRefractionPassScope.renderMonoPasses(
            runRefraction = runSnapshotRefraction,
            redrawRefraction = runSnapshotRefraction,
            redrawLocalProbe = false,
            redrawPlanarMirror = runSnapshotPlanarMirror,
            redrawWaterPlanarReflection = runSnapshotWaterPlanarReflection,
            unbindRefraction = { bindWaterRefractionMap(null) },
            unbindWaterPlanarReflection = { environmentRenderer.bindPlanarReflectionMap(null, null) },
            renderRefractionPass = {
                if (runSnapshotRefraction) {
                    refractionPass.resize(snapshotWidth, snapshotHeight)
                    refractionPass.render(renderer)
                }
            },
            renderLocalProbePass = {
                // Local reflection probes are 360-degree cubemaps (aspect-independent).
            },
            renderPlanarMirrorPass = {
                if (snapshotMirror != null) {
                    materials.bindPlanarMirrorMap(null, null)
                    planarMirrorPass.resize(snapshotWidth, snapshotHeight)
                    val matrix = planarMirrorPass.render(
                        renderer = renderer,
                        mainCameraPose = lastCameraPose,
                        fovYDegrees = fovDegrees.toDouble(),
                        aspect = snapshotAspect,
                        mirror = snapshotMirror,
                        cameraNear = CAMERA_NEAR,
                        cameraFar = CAMERA_FAR,
                    )
                    if (matrix != null && planarMirrorPass.isReady) {
                        materials.bindPlanarMirrorMap(
                            texture = planarMirrorPass.texture,
                            mirrorMatrix = matrix.copyOf(),
                            activeMirrorLocalId = snapshotMirror.localId,
                            maxLod = planarMirrorPass.maxLod,
                        )
                    } else {
                        materials.bindPlanarMirrorMap(null, null)
                    }
                } else {
                    materials.bindPlanarMirrorMap(null, null)
                }
            },
            renderWaterPlanarReflectionPass = {
                if (runSnapshotWaterPlanarReflection) {
                    environmentRenderer.bindPlanarReflectionMap(null, null)
                    waterPlanarReflectionPass.resize(snapshotWidth, snapshotHeight)
                    val matrix = waterPlanarReflectionPass.render(
                        renderer = renderer,
                        mainCameraPose = lastCameraPose,
                        fovYDegrees = fovDegrees.toDouble(),
                        aspect = snapshotAspect,
                        waterHeight = regionWaterHeight,
                        cameraNear = CAMERA_NEAR,
                        cameraFar = CAMERA_FAR,
                    )
                    if (matrix != null && waterPlanarReflectionPass.isReady) {
                        environmentRenderer.bindPlanarReflectionMap(
                            texture = waterPlanarReflectionPass.texture,
                            reflectionMatrix = matrix.copyOf(),
                            maxLod = waterPlanarReflectionPass.maxLod,
                        )
                    } else {
                        environmentRenderer.bindPlanarReflectionMap(null, null)
                    }
                } else {
                    environmentRenderer.bindPlanarReflectionMap(null, null)
                }
            },
            bindMonoRefraction = {
                bindWaterRefractionMap(refractionPass.texture, refractionPass.depthTexture)
            },
            renderMainView = {
                val particleDepthDecision = resolveParticleSceneDepthPlan(
                    hasActiveParticles = hasActiveParticlesThisFrame,
                    deviceTier = deviceTier,
                    batterySaverEnabled = effectiveBatterySaver || powerPolicy.batterySaverEnabled,
                    conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                        powerPolicy.conserveMode,
                    refractionActiveAndValid = runSnapshotRefraction && refractionPass.isReady,
                    hasRefractionDepthTexture = refractionPass.depthTexture != null,
                    sceneDepthPassHasViewportSize = postProcessingSupported,
                    sceneDepthPassReady = false,
                    redrawSceneDepthThisFrame = true,
                    hasValidSceneDepthTexture = false,
                    hasActiveGodRays = environmentRenderer.isGodRaysActive,
                    hasActiveVisionSphere = visionSphereOverlay.isActive,
                    gpuOverloaded = powerPolicy.gpuOverloaded,
                    thermalThrottling = powerPolicy.thermalThrottling,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx && powerPolicy.allowOptionalPostFx,
                    allowDedicatedSceneDepthPass = currentBudget.allowWaterRefraction,
                )
                if (particleDepthDecision.shouldRunSceneDepthPass) {
                    visionSphereOverlay.unbindAllSceneDepthConsumers(host)
                    sceneDepthPass.resize(snapshotWidth, snapshotHeight)
                    renderSceneDepthPassWithDepthOnlyOverride(renderer)
                }
                val nextParticleDepth = selectParticleSceneDepthTexture(
                    decision = particleDepthDecision,
                    refractionDepthTexture = refractionPass.depthTexture,
                    sceneDepthTexture = sceneDepthPass.depthTexture,
                )
                visionSphereOverlay.syncMainViewSceneDepth(host, nextParticleDepth)
                val runHalfResGodRays = shouldRunFilamentHalfResGodRays(
                    hasActiveGodRays = environmentRenderer.isGodRaysActive,
                    godRaysStrength = environmentRenderer.activeGodRaysStrength,
                    deviceTier = deviceTier,
                    postProcessingSupported = postProcessingSupported,
                    hasViewportSize = snapshotWidth > 0 && snapshotHeight > 0,
                )
                if (runHalfResGodRays) {
                    godRaysPass.resize(snapshotWidth, snapshotHeight)
                    val halfResActive = godRaysPass.renderAndBindComposite(
                        renderer = renderer,
                        depthTexture = nextParticleDepth,
                        cameraNear = CAMERA_NEAR,
                        cameraFar = CAMERA_FAR,
                    )
                    environmentRenderer.setGodRaysDirectFallbackSuppressed(halfResActive)
                } else {
                    if (godRaysPass.isReady || godRaysPass.isCompositeActive) {
                        godRaysPass.releaseTarget()
                    }
                    environmentRenderer.setGodRaysDirectFallbackSuppressed(false)
                }
            },
        )
    }
}

/**
 * Unbinds snapshot-aspect offscreen maps, restores live-viewport offscreen pass dimensions, and
 * invalidates all cached live pass validity flags (`monoRefractionTargetValid`,
 * `sceneDepthTargetValid`, `waterPlanarReflectionTargetValid`, `planarMirrorTargetValid`) so the
 * next live frame rebuilds live-aspect maps cleanly.
 */
internal fun WorldRendererFrameLoopDelegate.restoreLiveOffscreenPassesAfterSnapshot(
    liveWidth: Int,
    liveHeight: Int,
) {
    with(host) {
        monoOffscreenTargetSize.invalidate()
        if (liveWidth > 0 && liveHeight > 0) {
            syncMonoOffscreenTargetSize(liveWidth, liveHeight)
        } else {
            bindWaterRefractionMap(null)
            bindParticleSceneDepthMap(null)
            refractionPassActiveNow = false
            monoRefractionTargetValid = false
            monoRefractionLastPose = null
            monoRefractionFramesSinceRedraw = 0
            monoRefractionLastWaterBoundsCount = -1
            sceneDepthTargetValid = false
            sceneDepthWasActive = false
            sceneDepthLastPose = null
            sceneDepthFramesSinceRedraw = 0
            godRaysPass.releaseTarget()
            environmentRenderer.setGodRaysDirectFallbackSuppressed(false)
            materials.bindPlanarMirrorMap(null, null)
            planarMirrorTargetValid = false
            planarMirrorWasActive = false
            planarMirrorLastLocalId = null
            planarMirrorLastPose = null
            planarMirrorFramesSinceRedraw = 0
            planarMirrorLastMatrix = null
            environmentRenderer.bindPlanarReflectionMap(null, null)
            waterPlanarReflectionTargetValid = false
            waterPlanarReflectionWasActive = false
            waterPlanarReflectionLastWaterHeight = Float.NaN
            waterPlanarReflectionLastPose = null
            waterPlanarReflectionFramesSinceRedraw = 0
            waterPlanarReflectionLastMatrix = null
        }
    }
}
