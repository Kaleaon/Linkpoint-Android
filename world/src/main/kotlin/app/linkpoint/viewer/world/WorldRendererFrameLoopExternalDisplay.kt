package app.linkpoint.viewer.world

import android.view.Display
import android.view.SurfaceView
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.WorldFrameTrace
import com.google.android.filament.*
import kotlinx.coroutines.flow.update

internal fun WorldRendererFrameLoopDelegate.attachExternalDisplayImpl(
    surfaceView: SurfaceView,
    display: Display?,
    onSurfaceReadyChanged: ((ready: Boolean, widthPx: Int, heightPx: Int) -> Unit)?,
) {
    with(host) {
        if (destroyed) return
        val previous = externalSurfaceView
        val sameSurfaceView = previous === surfaceView
        if (previous != null && !sameSurfaceView) {
            detachExternalDisplay()
        }
        externalSurfaceView = surfaceView
        externalDisplay = display ?: surfaceView.display
        onExternalSurfaceReadyChanged = onSurfaceReadyChanged
        externalDisplayMirrorPacer.reset()
        if (!sameSurfaceView) {
            surfaceView.holder.addCallback(externalSurfaceCallback)
        }
        val holder = surfaceView.holder
        if (holder.surface?.isValid == true) {
            var creationFailed = false
            val hasActiveOrPendingExternal =
                swapChainCoordinator.externalSwapChain != null || swapChainCoordinator.hasPendingExternalCreate
            if (!sameSurfaceView || !hasActiveOrPendingExternal) {
                val _ = swapChainCoordinator.onExternalSurfaceCreated {
                    createSwapChainGuarded(
                        isDestroyed = destroyed || externalSurfaceView?.holder !== holder,
                        isSurfaceValid = holder.surface?.isValid == true,
                        create = {
                            engine.createSwapChain(holder.surface, SwapChainFlags.CONFIG_DEFAULT)
                        },
                        onFailure = { t ->
                            creationFailed = true
                            android.util.Log.w("WorldRenderer", "Failed to create external Filament SwapChain", t)
                            externalViewportWidth = 0
                            externalViewportHeight = 0
                            onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
                        },
                    )
                }
            }
            val hasExternalSwapChainOrPending =
                swapChainCoordinator.externalSwapChain != null || swapChainCoordinator.hasPendingExternalCreate
            if (!creationFailed && hasExternalSwapChainOrPending) {
                if (surfaceView.width > 0 && surfaceView.height > 0) {
                    externalViewportWidth = surfaceView.width
                    externalViewportHeight = surfaceView.height
                }
                onExternalSurfaceReadyChanged?.invoke(
                    externalViewportWidth > 0 && externalViewportHeight > 0,
                    externalViewportWidth,
                    externalViewportHeight,
                )
            }
        }
        if (externalDisplayOnlyMode) {
            displayPowerMonitor.updateDisplay(externalDisplay ?: surfaceView.display)
        }
        vsyncDirty = true
    }
}

internal fun WorldRendererFrameLoopDelegate.detachExternalDisplayImpl() {
    with(host) {
        val previous = externalSurfaceView
        externalSurfaceView = null
        externalDisplay = null
        externalViewportWidth = 0
        externalViewportHeight = 0
        val readyCallback = onExternalSurfaceReadyChanged
        onExternalSurfaceReadyChanged = null
        previous?.holder?.removeCallback(externalSurfaceCallback)
        val _ = swapChainCoordinator.onExternalSurfaceDestroyed()
        secondaryViews.release(SecondaryViewRole.EXTERNAL_MIRROR)
        externalDisplayMirrorPacer.reset()
        surfaceFrameRateApplier.reset()
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
        lastAppliedFov = -1.0
        readyCallback?.invoke(false, 0, 0)
    }
}

internal fun WorldRendererFrameLoopDelegate.isExternalSurfaceReady(): Boolean {
    with(host) {
        val sv = externalSurfaceView ?: return false
        return sv.holder.surface?.isValid == true &&
            externalViewportWidth > 0 &&
            externalViewportHeight > 0
    }
}

internal fun WorldRendererFrameLoopDelegate.setScreenOverlayLayerEnabled(enabled: Boolean) {
    with(host) {
        if (!enabled) _visionSphere3dDepthActive.value = false
        if (screenOverlayLayerEnabled == enabled) return
        screenOverlayLayerEnabled = enabled
        view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, enabled)
        syncSecondaryOverlayLayerEnabled(enabled)
    }
}

internal fun WorldRendererFrameLoopDelegate.dispatchPostFrameVideoRecorder(
    displayWidth: Int,
    displayHeight: Int,
    displayAspect: Double,
    frameTimeNanos: Long,
    effectiveStereoActive: Boolean = host.activeFrameEffectiveStereoActive,
) {
    with(host) {
        val activeRecorder = videoRecorder
        val currentVideoState = activeRecorder?.state?.value?.state
        if (activeRecorder != null &&
            (
                currentVideoState == VideoRecordingState.RECORDING ||
                    currentVideoState == VideoRecordingState.ARMED_REPLAY ||
                    currentVideoState == VideoRecordingState.STARTING
                )
        ) {
            val powerState = displayPowerMonitor.telemetry.value.powerState
            val sampledFreeBytes = activeRecorder.sampleFreeStorageBytesIfDue(frameTimeNanos)
            val stopTrigger = if (currentVideoState == VideoRecordingState.ARMED_REPLAY) {
                val liveReplayDecision = evaluateReplayBufferPolicy()
                val trigger = VideoRecordingPolicy.evaluateActiveReplayDisarmReason(
                    decision = liveReplayDecision,
                    availableStorageBytes = sampledFreeBytes,
                    isSevereThermal = powerState.isSevereThermal,
                    lowStorageStopFloorBytes = activeRecorder.activeLowStorageStopFloorBytes,
                    activeResolution = activeRecorder.activeResolution.toPolicyCap(),
                    activeBitrateBps = activeRecorder.activeBitrateBps,
                    activeBufferMaxBytes = activeRecorder.activeReplayBufferMaxBytes,
                )
                if (trigger != null && liveReplayDecision.blockReason != null) {
                    _videoRecordingState.update {
                        it.copy(
                            lastBlockReason = liveReplayDecision.blockReason,
                        )
                    }
                }
                trigger
            } else if (activeRecorder.isTimelapseActive) {
                val liveTimelapseDecision = evaluateTimelapseRecordingPolicy()
                VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                    decision = liveTimelapseDecision,
                    activeMaxEncodedOutputDurationMs = activeRecorder.activeMaxDurationMs,
                    encodedOutputDurationMs = activeRecorder.currentEncodedOutputDurationMs(),
                    availableStorageBytes = sampledFreeBytes,
                    isSevereThermal = powerState.isSevereThermal,
                    lowStorageStopFloorBytes = activeRecorder.activeLowStorageStopFloorBytes,
                    activeResolution = activeRecorder.activeResolution.toPolicyCap(),
                    activeBitrateBps = activeRecorder.activeBitrateBps,
                    writtenTempFileBytes = activeRecorder.currentWrittenTempFileBytes(),
                    activeMaxTempFileBytes = activeRecorder.activeMaxTempFileBytes,
                )
            } else {
                val liveDecision = evaluateVideoRecordingPolicy()
                VideoRecordingPolicy.evaluateActiveStopReason(
                    decision = liveDecision,
                    activeMaxDurationMs = activeRecorder.activeMaxDurationMs,
                    elapsedMs = activeRecorder.currentElapsedMs(frameTimeNanos),
                    availableStorageBytes = sampledFreeBytes,
                    isSevereThermal = powerState.isSevereThermal,
                    lowStorageStopFloorBytes = activeRecorder.activeLowStorageStopFloorBytes,
                    activeResolution = activeRecorder.activeResolution.toPolicyCap(),
                    activeBitrateBps = activeRecorder.activeBitrateBps,
                )
            }
            if (stopTrigger != null) {
                activeRecorder.stop(stopTrigger.toVideoStopReason())
                secondaryViews.release(SecondaryViewRole.VIDEO_RECORDING)
            } else if (cubemapPoseOverride == null && !effectiveStereoActive) {
                val activeArLayer = if (arCoreSessionActive) arCoreSceneLayer else null
                var videoUvsApplied = false
                val videoView = secondaryViews.acquire(SecondaryViewRole.VIDEO_RECORDING)
                val _ = activeRecorder.renderFrameIfDue(
                    renderer = renderer,
                    view = videoView,
                    camera = camera,
                    fovDegrees = fovDegrees,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                    displayAspect = displayAspect,
                    near = CAMERA_NEAR,
                    far = CAMERA_FAR,
                    frameTimeNanos = frameTimeNanos,
                    customProjectionMatrix = if (arCoreSessionActive) arCoreCustomProjection else null,
                    onPrepareVideoAspect = activeArLayer?.let { layer ->
                        { videoAspect ->
                            videoUvsApplied = layer.applyVideoRecordingAspectUvs(
                                displayAspect = displayAspect,
                                videoAspect = videoAspect,
                            )
                        }
                    },
                    onRestoreDisplayAspect = activeArLayer?.let { layer ->
                        {
                            if (videoUvsApplied) {
                                layer.restoreDisplayAspectUvs()
                                videoUvsApplied = false
                            }
                        }
                    },
                    onRenderBackgroundPass = activeArLayer?.let { layer ->
                        { passRenderer, passWidth, passHeight ->
                            layer.renderCameraBackground(passRenderer, passWidth, passHeight)
                        }
                    },
                )
            }
        } else {
            secondaryViews.release(SecondaryViewRole.VIDEO_RECORDING)
            if (activeRecorder != null && currentVideoState == VideoRecordingState.ERROR) {
                activeRecorder.cleanupPendingFaultOnFilamentThread()
            }
        }
    }
}

/**
 * Renders the 3D scene directly onto the external `Presentation` [SwapChain] while skipping
 * redundant primary-screen 3D rendering in Touch Cockpit mode.
 */
internal fun WorldRendererFrameLoopDelegate.renderExternalOnlyFrame(
    extSc: SwapChain,
    frameTimeNanos: Long,
) {
    with(host) {
        drainPendingDeviceTier()
        syncVSyncAndDisplayInfo()
        val decision = currentVSyncDecision
        val capturingCubemap = cubemapPoseOverride != null
        if (!shouldRenderOrSkipFilamentFrame(
                destroyed = destroyed,
                hasRenderer = true,
                shouldRender = framePacing.shouldRenderFrame(
                    frameTimeNanos = frameTimeNanos,
                    capturingCubemap = capturingCubemap,
                ),
                frameTimeNanos = frameTimeNanos,
                skipReason = FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                onSkipFrame = this@renderExternalOnlyFrame::recordAndSkipFrame,
            )
        ) {
            return
        }
        val extW = externalViewportWidth
        val extH = externalViewportHeight
        val extAspect = extW.toDouble() / extH.coerceAtLeast(1)
        val workStartNs = System.nanoTime()
        frameSyncPhaseNs = 0L
        frameAvatarSkinPhaseNs = 0L
        frameUiPhaseNs = 0L
        frameSwapPhaseNs = 0L
        pssSampler.requestSampleIfDue(frameTimeNanos)
        if (!beginFrameBackoff.shouldAttemptBeginFrame(bypassForCapture = capturingCubemap)) {
            val _ = skipFilamentFrameIfAlive(
                destroyed = destroyed,
                hasRenderer = true,
                frameTimeNanos = frameTimeNanos,
                reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                onSkipFrame = this@renderExternalOnlyFrame::recordAndSkipFrame,
            )
            return
        }
        if (renderer.beginFrame(extSc, frameTimeNanos)) {
            framePacing.computePresentationTimeNanos(
                frameTimeNanos = frameTimeNanos,
                telemetry = displayPowerMonitor.telemetry.value,
                bypassForCapture = capturingCubemap,
                decision = decision,
            )?.let(renderer::setPresentationTime)
            beginFrameBackoff.onBeginFrameAccepted()
            consecutiveSkippedBeginFrames = 0L
            val useNativeCompletionCallback = shouldUseNativeFirstFrameCallback(postProcessingSupported)
            if (useNativeCompletionCallback) {
                firstFrameCallbackTracker.attachIfNeeded(extSc)
            }
            framePacing.lastRenderedFrameNanos = frameTimeNanos
            val dt = if (lastFrame == 0L) 0.016f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
            lastFrame = frameTimeNanos
            val effectiveStereoActive = beginFrameEffectiveStereoState(
                cubemapActive = false,
                effectiveStereoPreviewActive = false,
            )
            try {
                var deferredAspectSnapshotRequest: PendingHiResSnapshotRequest? = null
                var deferredAspectSnapshotPrepared: PreparedOffscreenFrame? = null
                WorldFrameTrace.frame {
                    try {
                        update(
                            dt = dt,
                            now = frameTimeNanos,
                            activeWidth = extW,
                            activeHeight = extH,
                            activeAspect = extAspect,
                        )
                        val preparedOffscreen = prepareOffscreenPassFrame(
                            renderer = renderer,
                            includeMonoPasses = true,
                            activeWidth = extW,
                            activeHeight = extH,
                            activeAspect = extAspect,
                        )
                        runPreViewFramePasses(renderer, preparedOffscreen)
                        secondaryViews.release(SecondaryViewRole.EXTERNAL_MIRROR)
                        view.viewport = Viewport(0, 0, extW, extH)
                        camera.setProjection(
                            fovDegrees.toDouble(),
                            extAspect,
                            CAMERA_NEAR.toDouble(),
                            CAMERA_FAR.toDouble(),
                            Camera.Fov.VERTICAL,
                        )
                        lastAppliedFov = -1.0 // force primary viewport/projection restore when returning to single-screen
                        setScreenOverlayLayerEnabled(true)
                        WorldFrameTrace.render {
                            renderMonoOffscreenPassesAndMainView(
                                renderer = renderer,
                                activeWidth = extW,
                                activeHeight = extH,
                                activeAspect = extAspect,
                                prepared = preparedOffscreen,
                                effectiveStereoActive = effectiveStereoActive,
                            )
                        }
                        if (showWornHudsOnExternalDisplay && !pictureInPictureMode && canShowHuds()) {
                            val uiRenderStartNs = System.nanoTime()
                            hudRenderer.setViewport(extW, extH)
                            hudRenderer.render(renderer)
                            if (viewportWidth > 0 && viewportHeight > 0) {
                                hudRenderer.setViewport(viewportWidth, viewportHeight)
                            }
                            frameUiPhaseNs += (System.nanoTime() - uiRenderStartNs).coerceAtLeast(0L)
                        }
                        val hdrRequest = pendingHdrCapture.getAndSet(null)
                        if (hdrRequest != null) {
                            executeOffscreenHdrCapturePass(hdrRequest, extW, extH)
                        }
                        val hiResSnapshotRequest = pendingHiResSnapshotCapture.getAndSet(null)
                        if (hiResSnapshotRequest != null) {
                            if (needsIsolatedAspectSnapshotRefresh(hiResSnapshotRequest, extW, extH)) {
                                deferredAspectSnapshotRequest = hiResSnapshotRequest
                                deferredAspectSnapshotPrepared = preparedOffscreen
                            } else {
                                executeOffscreenHiResSnapshotPass(hiResSnapshotRequest)
                            }
                        }
                    } finally {
                        val swapStartNs = System.nanoTime()
                        val externalSubmissionToken = if (useNativeCompletionCallback) {
                            gpuCompletionTracker.recordSubmissionToken(swapStartNs)
                        } else {
                            0L
                        }
                        var endFrameSucceeded = false
                        try {
                            WorldFrameTrace.swapAndSubmit {
                                renderer.endFrame()
                            }
                            endFrameSucceeded = true
                        } finally {
                            if (!endFrameSucceeded && externalSubmissionToken > 0L) {
                                val _ = gpuCompletionTracker.rollbackSubmission(externalSubmissionToken)
                            }
                            val submitEndNs = System.nanoTime()
                            frameSwapPhaseNs = (submitEndNs - swapStartNs).coerceAtLeast(0L)
                        }
                    }
                }
                drainDeferredTrimReclaimSkipFrameIfNeeded()
                val externalSubmitEndNs = System.nanoTime()
                val externalDrainedGpuCount = if (useNativeCompletionCallback) {
                    gpuCompletionTracker.drainCompletedGpuExecutionsNanos(
                        nowNanos = externalSubmitEndNs,
                        outDurationsNanos = drainedGpuDurationsScratch,
                    )
                } else {
                    0
                }
                val externalFreshGpuNanos = resolveFilamentMeasuredGpuDurationNanos(
                    useNativeCompletionCallback = useNativeCompletionCallback,
                    drainedGpuCount = externalDrainedGpuCount,
                    drainedGpuDurationsScratch = drainedGpuDurationsScratch,
                    swapPhaseNanos = frameSwapPhaseNs,
                )
                val externalPacingGpuNanos = if (externalDrainedGpuCount > 0) {
                    externalFreshGpuNanos
                } else if (useNativeCompletionCallback) {
                    gpuCompletionTracker.latestGpuExecutionNanos(externalSubmitEndNs)
                } else {
                    externalFreshGpuNanos
                }
                if ((!firstFrameGate.hasCompleted || regionFirstFrameGate.isArmed) && !useNativeCompletionCallback) {
                    val _ = mainHandler.post(firstFrameCompletedRunnable)
                }
                val cpuWorkNanos = computeFilamentPrimaryCpuWorkNanos(
                    workStartNanos = workStartNs,
                    primaryFrameEndNanos = externalSubmitEndNs,
                    primarySwapPhaseNanos = frameSwapPhaseNs,
                )
                dispatchPostFrameVideoRecorder(
                    displayWidth = extW,
                    displayHeight = extH,
                    displayAspect = extAspect,
                    frameTimeNanos = frameTimeNanos,
                    effectiveStereoActive = effectiveStereoActive,
                )
                val aspectSnapshotReq = deferredAspectSnapshotRequest
                val aspectSnapshotPrepared = deferredAspectSnapshotPrepared
                if (aspectSnapshotReq != null && aspectSnapshotPrepared != null) {
                    executeIsolatedAspectOffscreenHiResSnapshotPass(
                        request = aspectSnapshotReq,
                        liveWidth = extW,
                        liveHeight = extH,
                        liveAspect = extAspect,
                        prepared = aspectSnapshotPrepared,
                        frameTimeNanos = frameTimeNanos,
                    )
                }
                completePostFrameDeferredDestruction()
                val frameResult = framePacing.recordRenderedFrame(
                    frameTimeNanos = frameTimeNanos,
                    workNanos = cpuWorkNanos,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    explicitGpuFallenBehind = renderer.hasGpuFallenBehind(),
                    targetFps = decision.targetFps,
                    displayRefreshHz = decision.displayRefreshHz,
                    swapInterval = decision.vsyncInterval.coerceAtLeast(1),
                    gpuExecutionNanos = externalPacingGpuNanos,
                    swapWaitNanos = frameSwapPhaseNs,
                    telemetryGpuExecutionNanos = externalFreshGpuNanos,
                    freshGpuExecutionNanos = externalFreshGpuNanos,
                    isSoftwareGlRenderer = isSoftwareGlRenderer,
                    gpuTimingMode = resolveFilamentGpuTimingMode(useNativeCompletionCallback, isSoftwareGlRenderer),
                )
                recordRenderedFrameTelemetry(
                    frameResult = frameResult,
                    drainedGpuDurationsNanos = drainedGpuDurationsScratch,
                    drainedGpuDurationCount = externalDrainedGpuCount,
                )
                performanceHintController.reportActualWorkDuration(
                    totalDurationNanos = frameResult.adpfTotalDurationNanos,
                    cpuDurationNanos = frameResult.adpfCpuDurationNanos,
                    gpuDurationNanos = frameResult.adpfGpuDurationNanos,
                    workPeriodStartTimestampNanos = workStartNs,
                    targetFps = decision.targetFps,
                )
                applyPostFrameGovernorResult(frameResult)
                frames++
            } finally {
                endFrameEffectiveStereoState()
            }
        } else {
            skippedBeginFrameCount++
            beginFrameBackoff.onBeginFrameSkipped()
            consecutiveSkippedBeginFrames = beginFrameBackoff.consecutiveSkippedFrames
            val skippedWorkNanos = System.nanoTime() - workStartNs
            val frameResult = framePacing.recordSkippedFrame(
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workNanos = skippedWorkNanos,
                isSoftwareGlRenderer = isSoftwareGlRenderer,
            )
            recordSkippedFrameTelemetryInternal(
                targetFps = decision.targetFps,
                skippedWorkNanos = skippedWorkNanos,
            )
            performanceHintController.reportActualWorkDuration(
                totalDurationNanos = frameResult.adpfTotalDurationNanos,
                cpuDurationNanos = frameResult.adpfCpuDurationNanos,
                gpuDurationNanos = frameResult.adpfGpuDurationNanos,
                workPeriodStartTimestampNanos = workStartNs,
                targetFps = decision.targetFps,
            )
            applyPostFrameGovernorResult(frameResult)
        }
        updateFpsStatsWindow(frameTimeNanos)
    }
}
