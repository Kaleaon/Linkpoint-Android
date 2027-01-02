package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shouldRunHeadlessBackgroundWarmup
import kotlin.math.roundToInt

internal fun GlesWorldRenderer.executeDoFrame(frameTimeNanos: Long) {
    if (!glInitialized) return
    if (!glContext.hasWindowSurface) {
        framePacing.resetPresentedTimestamp()
        presentationPacing.reset()
        if (
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = backgroundWarmupEnabled,
                effectiveBatterySaver = effectiveBatterySaver,
                hasVisibleAttachedSurface = false,
                pocketModeEnabled = pocketModeEnabled,
            )
        ) {
            if (lastBackgroundWarmupNanos == 0L ||
                frameTimeNanos - lastBackgroundWarmupNanos >= BACKGROUND_WARMUP_INTERVAL_NS
            ) {
                val dt =
                    if (lastBackgroundWarmupNanos == 0L) {
                        0.05f
                    } else {
                        ((frameTimeNanos - lastBackgroundWarmupNanos) / 1e9f).coerceIn(0f, 0.25f)
                    }
                lastBackgroundWarmupNanos = frameTimeNanos
                lastFrameNanos = frameTimeNanos
                when (glContext.makeCurrentOffscreenStatus()) {
                    GlesEglStatus.OK -> {
                        textures?.beginFrame(currentBudget)
                        beginFrameEffectiveStereoState(
                            cubemapActive = activeFrameCubemapToken.pose != null,
                            effectiveStereoPreviewActive = false,
                        )
                        try {
                            updateSceneAndCamera(dt, frameTimeNanos)
                        } finally {
                            endFrameEffectiveStereoState()
                        }
                    }

                    GlesEglStatus.CONTEXT_LOST -> {
                        handleContextLost()
                    }

                    GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> Unit
                }
            }
        } else {
            skipFrameStats.recordIdle()
        }
        return
    }
    lastBackgroundWarmupNanos = 0L

    drainPendingDeviceTier()
    syncVSyncAndDisplayInfo()
    if (reconcileEs2WindowMsaaIfNeeded(nowNanos = frameTimeNanos) && (!glInitialized || !glContext.hasWindowSurface)) {
        return
    }
    applySurfaceScaleIfNeeded(attachedSurface?.holder)
    val decision = currentVSyncDecision
    val capturingCubemap = cubemapPoseOverride != null
    if (!framePacing.shouldRenderFrame(
            frameTimeNanos = frameTimeNanos,
            capturingCubemap = capturingCubemap,
        )
    ) {
        skipFrameStats.recordSpurious()
        return
    }
    framePacing.lastRenderedFrameNanos = frameTimeNanos
    val dt = if (lastFrameNanos == 0L) 0.016f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, 0.1f)
    lastFrameNanos = frameTimeNanos

    val makeCurrentStartNs = System.nanoTime()
    when (val makeCurrentStatus = glContext.makeCurrentWindowStatus()) {
        GlesEglStatus.OK -> {
            val _ = glContext.setSwapInterval(
                GlesPresentationPacingPolicy.resolveFallbackSwapInterval(
                    decision = decision,
                    supportsPresentationTime = glContext.supportsPresentationTime,
                ),
            )
        }

        GlesEglStatus.CONTEXT_LOST -> {
            handleContextLost()
            return
        }

        GlesEglStatus.SURFACE_ERROR -> {
            skipFrameStats.recordDisplayStuffed()
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = makeCurrentStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = makeCurrentStartNs,
                workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            handleSurfaceError()
            return
        }

        GlesEglStatus.NOT_READY -> {
            skipFrameStats.recordDisplayStuffed()
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = makeCurrentStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = makeCurrentStartNs,
                workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
            return
        }
    }
    val tex = textures ?: return
    val workStartNs = System.nanoTime()
    frameSyncPhaseNs = 0L
    frameAvatarSkinPhaseNs = 0L
    frameUiPhaseNs = 0L
    pssSampler.requestSampleIfDue(frameTimeNanos)
    tex.beginFrame(currentBudget)
    syncAnisotropy(tex)

    val frameCubemapToken = cubemapCapture.beginFrame()
    activeFrameCubemapToken = frameCubemapToken
    beginFrameEffectiveStereoState(
        cubemapActive = frameCubemapToken.pose != null,
        effectiveStereoPreviewActive = isEffectiveStereoPreviewActive(),
    )
    val drainedGpuSampleCount = gpuTimerRing.drainCompleted(
        outDurationsNanos = drainedGpuDurationsScratch,
        nowNanos = workStartNs,
    )
    val pacingGpuExecutionNanos = gpuTimerRing.latestGpuExecutionNanos()
    val telemetry = displayPowerMonitor.telemetry.value
    var swapStartNs = 0L
    var workNanos = 0L
    val swapStatus = try {
        app.linkpoint.viewer.world.shared.WorldFrameTrace.frame {
            updateSceneAndCamera(dt, frameTimeNanos)
            val _ = gpuTimerRing.beginFrameQuery()
            try {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.render {
                    renderFrame(frameTimeNanos)
                }
            } finally {
                gpuTimerRing.endFrameQuery()
            }
            val presentationTimeNanos = if (glContext.supportsPresentationTime) {
                presentationPacing.computePresentationTimeNanos(
                    frameTimeNanos = frameTimeNanos,
                    decision = decision,
                    telemetry = telemetry,
                    capturingCubemap = capturingCubemap,
                )
            } else {
                presentationPacing.reset()
                null
            }
            swapStartNs = System.nanoTime()
            workNanos = swapStartNs - workStartNs
            app.linkpoint.viewer.world.shared.WorldFrameTrace.swapAndSubmit {
                glContext.swapBuffersStatus(presentationTimeNanos)
            }
        }
    } finally {
        endFrameEffectiveStereoState()
    }
    when (swapStatus) {
        GlesEglStatus.OK -> {
            cubemapCapture.markFrameRendered(frameCubemapToken)
            if (firstFrameGate.onBackendFrameCompleted()) {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.first3DFrame {}
            }
            if (regionFirstFrameGate.onBackendFrameCompleted()) {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.regionFirst3DFrame {}
            }
        }

        GlesEglStatus.CONTEXT_LOST -> {
            handleContextLost()
            return
        }

        GlesEglStatus.SURFACE_ERROR -> {
            skipFrameStats.recordDisplayStuffed()
            if (drainedGpuSampleCount > 0) {
                frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
            }
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = swapStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = telemetry.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = workStartNs,
                workNanos = workNanos,
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            handleSurfaceError()
            return
        }

        GlesEglStatus.NOT_READY -> {
            skipFrameStats.recordDisplayStuffed()
            if (drainedGpuSampleCount > 0) {
                frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
            }
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = swapStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = telemetry.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = workStartNs,
                workNanos = workNanos,
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
            return
        }
    }
    val swapWaitNanos = (System.nanoTime() - swapStartNs).coerceAtLeast(0L)

    val gpuMem = computeGpuMemoryBreakdown()
    val freshGpuExecutionNanos = gpuTimerRing.consumeFreshGpuExecutionNanos()
    val frameResult = reportGlesFramePacingAndAdpf(
        framePacing = framePacing,
        frameTelemetry = frameTelemetry,
        performanceHintController = performanceHintController,
        frameTimeNanos = frameTimeNanos,
        workStartNanos = workStartNs,
        workNanos = workNanos,
        swapWaitNanos = swapWaitNanos,
        measuredGpuExecutionNanos = pacingGpuExecutionNanos,
        telemetryGpuExecutionNanos = freshGpuExecutionNanos,
        batterySaverEnabled = batterySaverEnabled,
        telemetry = telemetry,
        capturingCubemap = capturingCubemap,
        decision = decision,
        appliedSwapInterval = glContext.appliedSwapInterval,
        syncNanos = frameSyncPhaseNs,
        avatarSkinNanos = frameAvatarSkinPhaseNs,
        uiNanos = frameUiPhaseNs,
        drawCalls = frameCounters.drawCalls,
        triangleCount = frameCounters.triangleCount,
        textureBytes = gpuMem.textureBytes,
        geometryBytes = gpuMem.geometryBytes,
        shadowBufferBytes = gpuMem.passBufferBytes,
        freshGpuExecutionNanos = freshGpuExecutionNanos,
        isSoftwareGlRenderer = softwareRendererCaps.isSoftwareRenderer,
        drainedGpuDurationsNanos = drainedGpuDurationsScratch,
        drainedGpuDurationCount = drainedGpuSampleCount,
        offscreenDrawCalls = offscreenFrameCounters.drawCalls,
        offscreenTriangleCount = offscreenFrameCounters.triangleCount,
    )
    applyPostFrameGovernorResult(frameResult)

    frames++
    val fpsSample = app.linkpoint.viewer.world.shared.FpsWindowRollover.evaluate(
        frames = frames,
        fpsClockNanos = fpsClock,
        frameTimeNanos = frameTimeNanos,
    )
    if (fpsSample != null) {
        publishFrameTelemetryStats(
            frameCount = fpsSample.normalizedFps,
            avgFrameMs = fpsSample.avgFrameMs,
            nowNanos = frameTimeNanos,
            effectiveBatterySaver = effectiveBatterySaver,
            vsyncStatus = decision.statusBadge,
            targetFps = decision.targetFps.roundToInt(),
            tex = tex,
        )
        frames = 0
        fpsClock = frameTimeNanos
    }
}

internal fun GlesWorldRenderer.applyPostFrameGovernorResult(
    frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
) {
    if (frameResult.vsyncDirty) {
        vsyncDirty = true
    }
    if (frameResult.renderScaleDirty) {
        renderScaleDirty = true
    }
    if (frameResult.budgetTierChanged) {
        forceSync = true
        val conserveBudgetNow = frameResult.budget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE
        if (conserveBudgetNow != lastObservedEs2MsaaConserveBudget) {
            lastObservedEs2MsaaConserveBudget = conserveBudgetNow
            es2WindowMsaaReconcileDirty = true
        }
    }
    lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
        previousEffectiveCeiling = lastEffectiveMaxAvatarComplexity,
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = frameResult.budget.avatarComplexityScale,
        deviceTier = deviceTier,
    ) {
        forceSync = true
    }
}

internal fun GlesWorldRenderer.reconcileWireframeGpuMemoryAccounting(
    evictOverflow: Boolean = false,
) {
    val currentRevision = GlesGeometryBuilder.wireframeGpuBytesRevision
    if (!evictOverflow && currentRevision == lastReconciledWireframeBytesRevision) return
    lastReconciledWireframeBytesRevision = currentRevision
    val prim: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = primCache
    val foliage: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = foliageCache
    val mesh: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = meshCache
    val rigged: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = riggedMeshCache
    val sculpt: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = sculptCache
    val _ = prim?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = foliage?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = mesh?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = rigged?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = sculpt?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val tracker: GlesOwnedGeometryTracker? = ownedDrawnGeometryTracker
    val drawnMap: Map<Long, GlesDrawnObject>? = drawn
    val neighborMap: Map<*, GlesDrawnObject>? = neighborDrawn
    if (tracker != null && (drawnMap != null || neighborMap != null)) {
        val _ = tracker.reconcile(
            drawn = drawnMap?.values ?: emptyList(),
            neighborDrawn = neighborMap?.values ?: emptyList(),
        )
    }
    if (evictOverflow &&
        (
            (prim?.pendingRetirementCount ?: 0) > 0 ||
                (foliage?.pendingRetirementCount ?: 0) > 0 ||
                (mesh?.pendingRetirementCount ?: 0) > 0 ||
                (rigged?.pendingRetirementCount ?: 0) > 0 ||
                (sculpt?.pendingRetirementCount ?: 0) > 0
            )
    ) {
        val activeBuffers = collectActiveMeshBuffers()
        val _ = prim?.sweepPending(activeBuffers) { it.destroy() }
        val _ = foliage?.sweepPending(activeBuffers) { it.destroy() }
        val _ = mesh?.sweepPending(activeBuffers) { it.destroy() }
        val _ = rigged?.sweepPending(activeBuffers) { it.destroy() }
        val _ = sculpt?.sweepPending(activeBuffers) { it.destroy() }
    }
}

internal fun GlesWorldRenderer.computeGpuMemoryBreakdown(
    out: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown = gpuMemoryBreakdown,
): app.linkpoint.viewer.world.shared.GpuMemoryBreakdown {
    reconcileWireframeGpuMemoryAccounting(evictOverflow = false)
    val tex = textures
    val prim: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = primCache
    val foliage: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = foliageCache
    val mesh: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = meshCache
    val rigged: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = riggedMeshCache
    val sculpt: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = sculptCache
    val sharedGeometryBytes =
        (prim?.totalEstimatedBytes ?: 0L) +
            (foliage?.totalEstimatedBytes ?: 0L) +
            (mesh?.totalEstimatedBytes ?: 0L) +
            (rigged?.totalEstimatedBytes ?: 0L) +
            (sculpt?.totalEstimatedBytes ?: 0L)
    val legacyBump: GlesLegacyBumpCache? = legacyBumpCache
    val splitSpec: GlesSplitSpecularCache? = splitSpecularGpuCache
    val splitTransThick: GlesSplitTransmissionThicknessCache? = splitTransmissionThicknessGpuCache
    val splitClearcoat: GlesSplitClearcoatCache? = splitClearcoatGpuCache
    val splitSheen: GlesSplitSheenCache? = splitSheenGpuCache
    val diffuseTransmission: GlesDiffuseTransmissionCache? = diffuseTransmissionGpuCache
    val ownedGeom: GlesOwnedGeometryTracker? = ownedDrawnGeometryTracker
    val waterPrims: GlesWaterPrimRenderer? = waterPrimRenderer
    val parcelOverlay: GlesParcelOverlayRenderer? = parcelOverlayRenderer
    val physicsOverlay: GlesPhysicsOverlayRenderer? = physicsOverlayRenderer
    val renderMetadataOverlay: GlesRenderMetadataOverlayRenderer? = renderMetadataOverlayRenderer
    val arrayGhostOverlay: GlesArrayGhostOverlayRenderer? = arrayGhostOverlayRenderer
    val sitTargetGhostOverlay: GlesSitTargetGhostOverlayRenderer? = sitTargetGhostOverlayRenderer
    val ubo: GlesUniformBuffers? = uniformBuffers
    return app.linkpoint.viewer.world.shared.GpuMemoryBreakdown.populate(
        out = out,
        cachedTextureBytes = tex?.textureBytesUsed ?: 0L,
        mediaTextureBytes = tex?.mediaTextureBytesUsed ?: 0L,
        legacyBumpTextureBytes = legacyBump?.estimatedGpuBytes ?: 0L,
        skyIblTextureBytes = skyIblManager?.estimatedGpuBytes ?: 0L,
        splitSpecularTextureBytes =
        (splitSpec?.estimatedGpuBytes ?: 0L) +
            (splitClearcoat?.estimatedGpuBytes ?: 0L) +
            (splitSheen?.estimatedGpuBytes ?: 0L) +
            (diffuseTransmission?.estimatedGpuBytes ?: 0L),
        splitTransmissionThicknessTextureBytes = splitTransThick?.estimatedGpuBytes ?: 0L,
        environmentTextureBytes = envPasses?.estimatedGpuTextureBytes ?: 0L,
        sharedGeometryCacheBytes = sharedGeometryBytes,
        ownedDrawnGeometryBytes = ownedGeom?.totalBytes ?: 0L,
        environmentGeometryBytes = envPasses?.estimatedGeometryBytes ?: 0L,
        waterPrimGeometryBytes = waterPrims?.estimatedGeometryBytes ?: 0L,
        parcelOverlayGeometryBytes = parcelOverlay?.estimatedGeometryBytes ?: 0L,
        physicsOverlayGeometryBytes = physicsOverlay?.estimatedGeometryBytes ?: 0L,
        renderMetadataOverlayGeometryBytes = renderMetadataOverlay?.estimatedGeometryBytes ?: 0L,
        arrayGhostOverlayGeometryBytes = arrayGhostOverlay?.estimatedGeometryBytes ?: 0L,
        sitTargetGhostOverlayGeometryBytes = sitTargetGhostOverlay?.estimatedGeometryBytes ?: 0L,
        hudGeometryBytes = hudPass?.estimatedGeometryBytes ?: 0L,
        postPassGeometryBytes = postBloomPass?.estimatedGeometryBytes ?: 0L,
        shadowTargetBytes = envPasses?.shadowTargetBytes ?: 0L,
        postTargetBytes = postBloomPass?.allocatedTargetBytes ?: 0L,
        waterReflectionTargetBytes = waterReflectionPass?.allocatedTargetBytes ?: 0L,
        localProbeTargetBytes = localProbeCapturePass?.allocatedTargetBytes ?: 0L,
        planarMirrorTargetBytes = planarMirrorPass?.allocatedTargetBytes ?: 0L,
        pboStagingBytes = tex?.pboRingBytes ?: 0L,
        uniformBufferBytes = ubo?.estimatedGpuBytes ?: 0L,
    )
}

internal fun GlesWorldRenderer.buildVirtualAccessibilityNodes(
    width: Int,
    height: Int,
): List<VirtualWorldNode> {
    if (destroyed || width <= 0 || height <= 0) return emptyList()
    val isStereo = isEffectiveStereoPreviewActive(width)
    val hudNodes = if (isStereo) {
        emptyList()
    } else {
        hudPass?.virtualNodes(effectiveVisibleHudIds, ::hudTransformFor, width, height).orEmpty()
    }
    val stereoEyes = if (isStereo) {
        lastStereoEyes ?: cameraRig.resolveStereoEyes(
            Vec3(targetX, targetY, targetZ),
            headTrackingPaused = stereoHeadTrackingPaused,
        )
    } else {
        null
    }
    val activePose = stereoEyes?.first ?: lastCameraPose
    val vpWidth = if (isStereo) (width / 2).coerceAtLeast(1) else width
    val sceneNodes =
        GlesSceneDiagnostics.projectVirtualWorldNodes(
            session = session,
            pose = activePose,
            fovDegrees = fovDegrees,
            selfLocalId = ownLocalId,
            width = width,
            height = height,
            viewportOffsetX = 0,
            viewportWidth = vpWidth,
            nearPlane = CAMERA_NEAR,
            farPlane = CAMERA_FAR,
            strings = app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.fromContext(context),
        )
    if (hudNodes.isEmpty()) return sceneNodes
    val combined = ArrayList<VirtualWorldNode>(hudNodes.size + sceneNodes.size)
    combined.addAll(hudNodes)
    combined.addAll(sceneNodes)
    return combined
}

internal fun GlesWorldRenderer.syncVSyncAndDisplayInfo() {
    val telemetry = displayPowerMonitor.telemetry.value
    val force = vsyncDirty
    vsyncDirty = false
    val previousEffectiveArc = effectiveMaxAvatarComplexity()
    val previousEffectiveBatterySaver = effectiveBatterySaver
    val syncResult = framePacing.syncDisplayTelemetry(
        telemetry = telemetry,
        vsyncMode = vsyncMode,
        frameRateCap = frameRateCap,
        batterySaverEnabled = batterySaverEnabled,
        forceSync = force,
    )
    val thermalThrottlingNow = effectiveThermalThrottling
    val conserveBudgetNow = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE
    if (effectiveBatterySaver != previousEffectiveBatterySaver ||
        thermalThrottlingNow != lastObservedEs2MsaaThermalThrottling ||
        conserveBudgetNow != lastObservedEs2MsaaConserveBudget
    ) {
        lastObservedEs2MsaaThermalThrottling = thermalThrottlingNow
        lastObservedEs2MsaaConserveBudget = conserveBudgetNow
        es2WindowMsaaReconcileDirty = true
    }
    if (syncResult.renderScaleDirty) {
        renderScaleDirty = true
    }
    if (syncResult.budgetTierChanged) {
        forceSync = true
    }
    SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
        dirty = syncResult.workerConcurrencyDirty,
        maxBackgroundWorkers = syncResult.maxBackgroundWorkers,
        powerConstrained = syncResult.workerConcurrencyConstrained,
        sharedPool = sharedPool,
        textureFetcher = textureFetcher,
        thermalTier = syncResult.thermalTier,
        effectiveBatterySaver = syncResult.effectiveBatterySaver,
    )
    lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
        previousEffectiveCeiling = previousEffectiveArc,
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = currentBudget.avatarComplexityScale,
        deviceTier = deviceTier,
    ) {
        forceSync = true
    }
    if (syncResult.vsyncDirty) {
        presentationPacing.onVSyncDecisionChanged(syncResult.decision)
        applySurfaceFrameRate(attachedSurface?.holder?.surface, syncResult.decision)
        performanceHintController.updateTargetFps(syncResult.decision.targetFps)
        stats = stats.copy(
            batterySaverActive = effectiveBatterySaver,
            vsyncStatus = syncResult.decision.statusBadge,
            targetFps = syncResult.decision.targetFps.roundToInt(),
        )
    }
    if (syncResult.preferPowerEfficiencyChanged || syncResult.vsyncDirty) {
        performanceHintController.setPreferPowerEfficiency(syncResult.preferPowerEfficiency)
    }
}
