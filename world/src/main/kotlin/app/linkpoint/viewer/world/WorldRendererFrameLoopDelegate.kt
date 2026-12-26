package app.linkpoint.viewer.world

import android.annotation.SuppressLint
import android.os.Looper
import android.view.Choreographer
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.view.isVisible
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.BACKGROUND_WARMUP_INTERVAL_NS
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.SOFTWARE_GL_MAX_SURFACE_DIMENSION
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuTimingMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.WorldFrameTrace
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import kotlin.math.abs

internal class WorldRendererFrameLoopDelegate(
    private val host: WorldRenderer,
) {
    private val offscreenPassCoordinator = OffscreenPassFrameCoordinator()

    private class PreparedOffscreenFrame(
        val powerPolicy: FilamentPowerLoadPolicy,
        val structuralVer: Long,
        val skyGgxEligible: Boolean,
        val executeSkyGgx: Boolean,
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
    )

    fun attach(sv: WorldSurfaceView) {
        with(host) {
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedSurface,
                newSurface = sv,
                holderOf = { it.holder },
                removeCallback = { it.removeCallback(this) },
                addCallback = { it.addCallback(this) },
                onReplaceSurface = {
                    frameMetricsBridge.detach()
                    surfaceFrameRateApplier.reset()
                    swapChainCoordinator.onSurfaceDestroyed()
                    framePacing.resetPresentedTimestamp()
                    offscreenPassCoordinator.reset()
                    externalDisplayMirrorPacer.reset()
                    viewportWidth = 0
                    viewportHeight = 0
                },
                onAttachSurface = { surfaceView ->
                    attachedSurface = surfaceView
                    displayPowerMonitor.updateDisplay(surfaceView.display)
                    if (started) {
                        frameMetricsBridge.attach(surfaceView)
                    }
                    vsyncDirty = true
                },
            )
            sv.onSurfaceTap = { x, y -> dispatchViewportTap(sv, x, y) }
            sv.onSurfaceDoubleTap = { x, y -> dispatchViewportDoubleTap(sv, x, y) }
            sv.virtualNodesProvider = { width, height -> buildVirtualAccessibilityNodes(width, height) }
            sv.virtualNodeClickHandler = { node, width, height -> handleVirtualNodeClick(node, width, height) }
            activeTouchController?.dispatchCancel()
            val touchController = createTouchController().apply {
                setTouchInputSuppressed(viewportTouchSuppressed)
            }
            activeTouchController = touchController
            sv.isPointerGestureActiveProvider = { touchController.isPointerGestureActive }
            sv.isViewportPointerSuppressedProvider = { isViewportHoverSuppressed() }
            sv.onMouseHover = { x, y, width, height -> dispatchViewportHover(sv, x, y, width, height) }
            sv.onMouseHoverExit = { clearViewportHover() }
            sv.setOnTouchListener(touchController)
        }
    }

    fun cancelActiveTouchGestures() {
        with(host) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                activeTouchController?.dispatchCancel()
            } else {
                val _ = mainHandler.post { activeTouchController?.dispatchCancel() }
            }
        }
    }

    private fun dispatchViewportHover(sv: WorldSurfaceView, hoverX: Float, hoverY: Float, viewWidth: Int, viewHeight: Int) {
        with(host) {
            if (isViewportHoverSuppressed()) {
                clearViewportHover()
                return
            }
            viewportPicker.dispatchViewportHover(
                hoverX = hoverX,
                hoverY = hoverY,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                resolveHudLabel = { localId, hudRootId -> resolveHoverHudLabel(localId, hudRootId) },
                resolveWorldLabel = { hit -> resolveHoverWorldLabel(hit) },
                postToMainThread = { action -> sv.post(action) },
                onHoverTarget = { target ->
                    if (isViewportHoverSuppressed()) {
                        _hoveredWorldTarget.value = null
                        if (attachedSurface === sv) {
                            sv.clearMouseHoverState(notifyExit = false)
                        }
                        return@dispatchViewportHover
                    }
                    _hoveredWorldTarget.value = target
                    if (attachedSurface === sv) {
                        sv.applyHoverPointerIcon(target?.isInteractive == true)
                    }
                },
                isHoverSuppressed = { isViewportHoverSuppressed() },
            )
        }
    }

    internal fun clearViewportHover() {
        with(host) {
            viewportPicker.clearHover()
            _hoveredWorldTarget.value = null
            if (Looper.myLooper() == Looper.getMainLooper()) {
                attachedSurface?.clearMouseHoverState(notifyExit = false)
            } else {
                val _ = mainHandler.post {
                    attachedSurface?.clearMouseHoverState(notifyExit = false)
                }
            }
        }
    }

    fun setArCorePassthroughConfig(
        enabled: Boolean,
        liveLightMatchEnabled: Boolean,
    ) {
        with(host) {
            val wasEnabled = arCorePassthroughRequested
            arCorePassthroughRequested = enabled && arCorePassthroughSupported
            arCoreLiveLightMatchRequested = enabled && liveLightMatchEnabled && arCorePassthroughSupported
            if (!arCorePassthroughRequested && wasEnabled) {
                arCoreResetAnchorRequested = false
                pendingArCoreTapX = Float.NaN
                pendingArCoreTapY = Float.NaN
            }
        }
    }

    fun attachExternalDisplay(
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

    fun detachExternalDisplay() {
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
            externalDisplayMirrorPacer.reset()
            surfaceFrameRateApplier.reset()
            displayPowerMonitor.updateDisplay(attachedSurface?.display)
            vsyncDirty = true
            lastAppliedFov = -1.0
            readyCallback?.invoke(false, 0, 0)
        }
    }

    private fun isExternalSurfaceReady(): Boolean {
        with(host) {
            val sv = externalSurfaceView ?: return false
            return sv.holder.surface?.isValid == true &&
                externalViewportWidth > 0 &&
                externalViewportHeight > 0
        }
    }

    private fun setScreenOverlayLayerEnabled(enabled: Boolean) {
        with(host) {
            if (screenOverlayLayerEnabled == enabled) return
            screenOverlayLayerEnabled = enabled
            view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, enabled)
        }
    }

    private fun dispatchPostFrameVideoRecorder(
        displayWidth: Int,
        displayHeight: Int,
        displayAspect: Double,
        frameTimeNanos: Long,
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
                } else if (cubemapPoseOverride == null && !stereoPreviewEnabled) {
                    val activeArLayer = if (arCoreSessionActive) arCoreSceneLayer else null
                    var videoUvsApplied = false
                    val _ = activeRecorder.renderFrameIfDue(
                        renderer = renderer,
                        view = view,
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
            } else if (activeRecorder != null && currentVideoState == VideoRecordingState.ERROR) {
                activeRecorder.cleanupPendingFaultOnFilamentThread()
            }
        }
    }

    /**
     * Renders the 3D scene directly onto the external `Presentation` [SwapChain] while skipping
     * redundant primary-screen 3D rendering in Touch Cockpit mode.
     */
    private fun renderExternalOnlyFrame(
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
                    onSkipFrame = ::recordAndSkipFrame,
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
                    onSkipFrame = ::recordAndSkipFrame,
                )
                return
            }
            if (renderer.beginFrame(extSc, frameTimeNanos)) {
                beginFrameBackoff.onBeginFrameAccepted()
                consecutiveSkippedBeginFrames = 0L
                val useNativeCompletionCallback = shouldUseNativeFirstFrameCallback(postProcessingSupported)
                if (useNativeCompletionCallback) {
                    firstFrameCallbackTracker.attachIfNeeded(extSc)
                }
                framePacing.lastRenderedFrameNanos = frameTimeNanos
                val dt = if (lastFrame == 0L) 0.016f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
                lastFrame = frameTimeNanos
                WorldFrameTrace.frame {
                    try {
                        update(dt, frameTimeNanos)
                        val preparedOffscreen = prepareOffscreenPassFrame(
                            renderer = renderer,
                            includeMonoPasses = true,
                            activeWidth = extW,
                            activeHeight = extH,
                            activeAspect = extAspect,
                        )
                        runPreViewFramePasses(renderer, preparedOffscreen)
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
                if (!firstFrameGate.hasCompleted && !useNativeCompletionCallback) {
                    val _ = mainHandler.post(firstFrameCompletedRunnable)
                }
                dispatchPostFrameVideoRecorder(
                    displayWidth = extW,
                    displayHeight = extH,
                    displayAspect = extAspect,
                    frameTimeNanos = frameTimeNanos,
                )
                textureDestroyer.onFrameCompleted()
                val totalWorkNanos = (System.nanoTime() - workStartNs).coerceAtLeast(0L)
                val cpuWorkNanos = (totalWorkNanos - frameSwapPhaseNs).coerceAtLeast(0L)
                val frameResult = framePacing.recordRenderedFrame(
                    frameTimeNanos = frameTimeNanos,
                    workNanos = cpuWorkNanos,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    explicitGpuFallenBehind = renderer.hasGpuFallenBehind(),
                    targetFps = decision.targetFps,
                    displayRefreshHz = decision.displayRefreshHz,
                    gpuExecutionNanos = externalPacingGpuNanos,
                    swapWaitNanos = frameSwapPhaseNs,
                    telemetryGpuExecutionNanos = externalFreshGpuNanos,
                    freshGpuExecutionNanos = externalFreshGpuNanos,
                    isSoftwareGlRenderer = !postProcessingSupported,
                    gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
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
                    isSoftwareGlRenderer = !postProcessingSupported,
                )
                recordSkippedFrameTelemetry(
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

    /**
     * Runs pre-view GPU passes shared between primary [doFrame] and [renderExternalOnlyFrame]
     * strictly inside an active `renderer.beginFrame` / `renderer.endFrame` window, consuming
     * from the shared [prepared] per-frame offscreen pass plan.
     */
    private fun runPreViewFramePasses(
        renderer: Renderer,
        prepared: PreparedOffscreenFrame,
    ) {
        with(host) {
            // Run GPU GGX prefiltering for any ready level-0 sky cubemap strictly inside the
            // active beginFrame / endFrame window when granted budget by the offscreen pass arbiter.
            // When deferred, leave any in-flight pendingPrefilter intact for the next frame; when
            // no GPU prefilter work is pending, allow zero-pass CPU-prefiltered installs via null.
            if (prepared.executeSkyGgx) {
                applyReadyReflections(renderer)
            } else if (!prepared.skyGgxEligible) {
                applyReadyReflections(renderer = null)
            }
            val boundProjectors = prepared.projectorShadowBound
            if (prepared.projectorShadowActive) {
                val targetSlotSize = prepared.projectorShadowSlotSize
                collectScopedProjectorNativeHandles(boundProjectors, scopedProjectorNativeHandlesScratch)
                if (prepared.executeProjectorShadow) {
                    // Ping-pong depth atlas targets render into the inactive back buffer while lit
                    // materials sample the front depth texture, eliminating the pre-render unbind.
                    val atlasResult = projectorShadowPass.render(renderer, boundProjectors, targetSlotSize)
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
        }
    }

    /**
     * Evaluates all eligible offscreen passes once per `beginFrame`..`endFrame` window so
     * [runPreViewFramePasses] and [renderMonoOffscreenPassesAndMainView] (including
     * [renderExternalOnlyFrame]) consume from one shared [OffscreenPassBudgetArbiter] frame budget.
     */
    private fun prepareOffscreenPassFrame(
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
                    presetLevel = currentGraphicsPreset().level,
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

            val particleSoftDepthAllowed = hasActiveParticlesThisFrame &&
                postProcessingSupported &&
                sceneDepthPass.hasViewportSize &&
                shouldEnableParticleSoftDepthFade(
                    deviceTier = deviceTier,
                    batterySaverEnabled = effectiveBatterySaver || powerPolicy.batterySaverEnabled,
                    conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE || powerPolicy.conserveMode,
                    hasSceneDepthTexture = true,
                )
            val refractionSuppliesParticleDepth = runRefraction &&
                (
                    (hasValidRefractionTarget && refractionPass.depthTexture != null) ||
                        (waterRefractionEligible && !refractionPass.isReady)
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
            ),
        )

        val executeSkyGgx = skyGgxEligible && plan.shouldExecute(OffscreenPassKind.SKY_GGX_PREFILTER)
        val executeProjectorShadow = projectorShadowEligible && plan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW)
        val redrawMonoRefraction = waterRefractionEligible && plan.shouldExecute(OffscreenPassKind.WATER_REFRACTION)
        val executeLocalProbe = localProbeEligible && plan.shouldExecute(OffscreenPassKind.LOCAL_PROBE)
        val redrawLocalProbeScene = executeLocalProbe &&
            localProbePendingWork == LocalProbeCaptureScheduler.PendingWork.CAPTURE_FACE
        val redrawMirror = planarMirrorEligible && plan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR)
        val redrawWaterPlanarReflection = waterPlanarReflectionEligible &&
            plan.shouldExecute(OffscreenPassKind.WATER_PLANAR_REFLECTION)
        val redrawSceneDepth = sceneDepthEligible && plan.shouldExecute(OffscreenPassKind.SCENE_DEPTH)

        PreparedOffscreenFrame(
            powerPolicy = powerPolicy,
            structuralVer = structuralVer,
            skyGgxEligible = skyGgxEligible,
            executeSkyGgx = executeSkyGgx,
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
        )
    }

    /**
     * Unbinds and resizes mono offscreen targets ([refractionPass] and [planarMirrorPass]) when
     * active presentation dimensions change (entering/resizing external-display-only mode or
     * returning to the primary surface).
     */
    fun syncMonoOffscreenTargetSize(width: Int, height: Int) {
        with(host) {
            val _ = monoOffscreenTargetSize.syncIfNeeded(
                targetWidth = width,
                targetHeight = height,
                targetsHaveViewportSize = refractionPass.hasViewportSize &&
                    planarMirrorPass.hasViewportSize &&
                    waterPlanarReflectionPass.hasViewportSize &&
                    sceneDepthPass.hasViewportSize,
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
    private fun renderMonoOffscreenPassesAndMainView(
        renderer: Renderer,
        activeWidth: Int,
        activeHeight: Int,
        activeAspect: Double,
        prepared: PreparedOffscreenFrame,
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
                )
            ) {
                // Keep main-view depth unbound whenever RefractionPass redraws (preventing a
                // depth read-write feedback loop) or when active particles need isolation during
                // a redrawing probe, mirror, or water reflection pass.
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
                        val iblIntensity = LocalBoxProbeBindingLogic.resolveRadianceScale(ibl.skyProbeScale)
                        val cameraProbeId = cameraProbeObj?.localId
                        val transformScratch = localProbeTransformScratch
                        for (candidateObj in activeLocalProbes) {
                            val params = candidateObj.reflectionProbe ?: continue
                            if (params.isMirror || !params.isBox) continue
                            val readyTex = localProbeCapturePass.readyTextureFor(candidateObj.localId) ?: continue
                            if (!session.scene.worldTransformInto(candidateObj, transformScratch)) continue
                            val probeWeight = if (candidateObj.localId == cameraProbeId) {
                                ibl.specularCrossFadeWeight
                            } else {
                                1f
                            }
                            materials.bindLocalBoxProbeBucketFromTransform(
                                probeLocalId = candidateObj.localId,
                                probeTexture = readyTex,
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
                                iblIntensity = iblIntensity,
                                weight = probeWeight,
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
                                shadowDetail = shadowDetail,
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
                        refractionActiveAndValid = runRefraction && monoRefractionTargetValid && refractionPass.isReady,
                        hasRefractionDepthTexture = refractionPass.depthTexture != null,
                        sceneDepthPassHasViewportSize = postProcessingSupported && sceneDepthPass.hasViewportSize,
                        sceneDepthPassReady = sceneDepthPass.isReady,
                        redrawSceneDepthThisFrame = prepared.redrawSceneDepth,
                        hasValidSceneDepthTexture = sceneDepthTargetValid &&
                            sceneDepthPass.isReady &&
                            sceneDepthPass.depthTexture != null,
                    )
                    if (particleDepthDecision.shouldReleaseSceneDepthTarget) {
                        releaseSceneDepthTarget()
                    }
                    if (particleDepthDecision.shouldRunSceneDepthPass) {
                        bindParticleSceneDepthMap(null)
                        sceneDepthPass.render(renderer)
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
                    bindParticleSceneDepthMap(nextParticleDepth)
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
                        stereoPreviewEnabled = stereoPreviewEnabled,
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
                    )
                },
            )
        }
    }

    /**
     * Secondary render pass to [extSc] when mirroring alongside the primary window, following
     * the same viewport and projection save/restore pattern as `ViewportVideoRecorder`.
     *
     * Returns the measured secondary swap submission duration in nanoseconds (`0L` if skipped
     * or if `renderer.beginFrame` returned `false`).
     */
    private fun renderSecondaryExternalFrame(
        extSc: SwapChain,
        frameTimeNanos: Long,
    ): Long {
        with(host) {
            val extW = externalViewportWidth
            val extH = externalViewportHeight
            if (extW <= 0 || extH <= 0) return 0L
            val extAspect = extW.toDouble() / extH.coerceAtLeast(1)
            return try {
                view.viewport = Viewport(0, 0, extW, extH)
                camera.setProjection(
                    fovDegrees.toDouble(),
                    extAspect,
                    CAMERA_NEAR.toDouble(),
                    CAMERA_FAR.toDouble(),
                    Camera.Fov.VERTICAL,
                )
                executeSecondaryExternalMirrorPass(
                    beginFrameBackoff = beginFrameBackoff,
                    mirrorPacer = externalDisplayMirrorPacer,
                    beginFrame = { renderer.beginFrame(extSc, frameTimeNanos) },
                    renderPass = {
                        renderSecondaryExternalFramePasses(
                            arCoreSessionActive = arCoreSessionActive,
                            renderArCoreBackground = {
                                arCoreSceneLayer?.renderCameraBackground(renderer, extW, extH)
                            },
                            renderMainView = {
                                renderer.render(view)
                            },
                            shouldRenderHuds = showWornHudsOnExternalDisplay && !pictureInPictureMode && canShowHuds(),
                            renderHuds = {
                                hudRenderer.setViewport(extW, extH)
                                hudRenderer.render(renderer)
                            },
                        )
                    },
                    endFrame = {
                        WorldFrameTrace.swapAndSubmit {
                            renderer.endFrame()
                        }
                    },
                    onConsecutiveSkipsUpdated = { skips ->
                        consecutiveSkippedBeginFrames = skips
                    },
                )
            } finally {
                if (viewportWidth > 0 && viewportHeight > 0) {
                    view.viewport = Viewport(0, 0, viewportWidth, viewportHeight)
                    camera.setProjection(
                        fovDegrees.toDouble(),
                        aspect,
                        CAMERA_NEAR.toDouble(),
                        CAMERA_FAR.toDouble(),
                        Camera.Fov.VERTICAL,
                    )
                    hudRenderer.setViewport(viewportWidth, viewportHeight)
                }
            }
        }
    }

    fun recomputeDrawnLoadMetrics() {
        with(host) {
            var calls = staticInstancePool.totalDrawCalls
            var tris = staticInstancePool.totalTriangleCount
            for (d in drawn.values) {
                val faces = d.faces
                val hidden = d.appliedHidden
                for (i in faces.indices) {
                    if (i < hidden.size && hidden[i]) continue
                    calls++
                    tris += faces[i].indexCount / 3
                }
            }
            cachedDrawnDrawCalls = calls
            cachedDrawnTriangleCount = tris
        }
    }

    private fun computeTotalFrameDrawLoad(out: FilamentDrawLoadAccumulator = host.frameDrawLoad): FilamentDrawLoadAccumulator {
        with(host) {
            var particleCalls = weatherRenderer.activeDrawCalls
            var particleTris = weatherRenderer.activeTriangleCount
            for (i in 0 until particleBatches.size) {
                val batch = particleBatches[i].batch
                particleCalls += batch.activeDrawCalls
                particleTris += batch.activeTriangleCount
            }
            return out.populate(
                primAndAvatarDrawCalls = cachedDrawnDrawCalls,
                primAndAvatarTriangles = cachedDrawnTriangleCount,
                terrainDrawCalls = terrain.activeDrawCalls,
                terrainTriangles = terrain.activeTriangleCount,
                skyAndWaterDrawCalls = environmentRenderer.activeDrawCalls + waterPrimRenderer.activeDrawCalls,
                skyAndWaterTriangles = environmentRenderer.activeTriangleCount + waterPrimRenderer.activeTriangleCount,
                particleDrawCalls = particleCalls,
                particleTriangles = particleTris,
                hudDrawCalls = hudRenderer.activeDrawCalls,
                hudTriangles = hudRenderer.activeTriangleCount,
            )
        }
    }

    fun estimateShadowAndPassBufferBytes(): Long {
        with(host) {
            var bytes = 0L
            if (stats.sunShadowsActive) {
                val baseMapSize = when {
                    shadowDetail >= 3 -> 2048L
                    shadowDetail == 2 -> 1024L
                    else -> 512L
                }
                val scaled = (baseMapSize * shadowResolutionScale.coerceIn(0.5f, 1.5f)).toLong().coerceAtLeast(256L)
                val cascades = if (shadowDetail >= 3) {
                    4L
                } else if (shadowDetail == 2) {
                    2L
                } else {
                    1L
                }
                bytes += scaled * scaled * 4L * cascades
            }
            if (projectorShadowPass.isReady) {
                // Ping-pong depth targets (2 x 1024x1024 x 4 bytes).
                bytes += 2L * 1024L * 1024L * 4L
            }
            bytes += StereoRefractionPassScope.estimateRefractionPassBufferBytes(
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                monoReady = refractionPass.isReady,
                leftReady = refractionPassLeft?.isReady == true,
                rightReady = refractionPassRight?.isReady == true,
            )
            if (planarMirrorPass.isReady && viewportWidth > 0 && viewportHeight > 0) {
                val mw = (viewportWidth / 2L).coerceAtLeast(1L)
                val mh = (viewportHeight / 2L).coerceAtLeast(1L)
                bytes += mw * mh * 4L
            }
            if (waterPlanarReflectionPass.isReady && viewportWidth > 0 && viewportHeight > 0) {
                val (ww, wh) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
                bytes += ww.toLong() * wh.toLong() * 8L
            }
            return bytes
        }
    }

    private fun publishFrameTelemetryStats(frameCount: Int, avgFrameMs: Float, nowNanos: Long) {
        with(host) {
            val snap = frameTelemetry.snapshot(nowNanos)
            val sim = session.simTelemetry.value
            val circuit = session.currentCircuit
            val liveRtt = sim.pingRttMs ?: circuit?.lastPingRttMs?.takeIf { it >= 0L }
            val liveLoss = if (sim.hasLiveSample) sim.packetLossRatio else circuit?.telemetrySnapshot()?.windowPacketLossRatio
            val j2k = app.linkpoint.core.image.J2kDecoder.telemetrySnapshot()
            val thermalGov = framePacing.buildThermalGovernorTelemetry(displayPowerMonitor.telemetry.value.powerState)
            val trackedGpuMb = if (snap.trackedGpuMemoryMb > 0) {
                snap.trackedGpuMemoryMb
            } else {
                FramePacingTelemetry.bytesToMb(totalTrackedGpuTextureBytes())
            }
            stats = stats.copy(
                fps = frameCount,
                vramUsedMb = trackedGpuMb,
                frameTimeMs = avgFrameMs,
                p50FrameMs = snap.p50FrameMs,
                p95FrameMs = snap.p95FrameMs,
                p99FrameMs = snap.p99FrameMs,
                cpuFrameMs = snap.cpuFrameMs,
                gpuFrameMs = snap.gpuFrameMs,
                jankFrames = snap.jankFrames,
                frameSampleCount = snap.sampleCount,
                jankPercent = snap.jankPercent,
                uiToSwapMs = snap.uiToSwapMs,
                frameMetricsActive = snap.frameMetricsActive,
                syncPhaseMs = snap.syncPhaseMs,
                avatarSkinPhaseMs = snap.avatarSkinPhaseMs,
                uiPhaseMs = snap.uiPhaseMs,
                swapPhaseMs = snap.swapPhaseMs,
                drawCalls = snap.drawCalls,
                triangleCount = snap.triangleCount,
                textureMemoryMb = snap.textureMemoryMb,
                geometryMemoryMb = snap.geometryMemoryMb,
                shadowBufferMemoryMb = snap.shadowBufferMemoryMb,
                trackedGpuMemoryMb = trackedGpuMb,
                nativePssMb = snap.nativePssMb,
                graphicsPssMb = snap.graphicsPssMb,
                totalPssMb = snap.totalPssMb,
                gpuDurationMeanMs = snap.gpuDurationMeanMs,
                gpuDurationP50Ms = snap.gpuDurationP50Ms,
                gpuDurationP95Ms = snap.gpuDurationP95Ms,
                gpuDurationSampleCount = snap.gpuDurationSampleCount,
                gpuDurationSource = snap.gpuDurationSource,
                uiFrameTelemetry = frameTelemetry.toUiDiagnosticsTelemetry(snapshot = snap),
                simFps = sim.simFps,
                timeDilation = sim.timeDilation,
                pingRttMs = liveRtt,
                packetLossRatio = liveLoss,
                eventQueueLatencyMs = session.eventQueueLatencyMs,
                j2kMeanDecodeMs = j2k.meanDecodeMs,
                j2kDecodeMegapixelsPerSec = j2k.decodeMegapixelsPerSec,
                j2kDecodeMegabytesPerSec = j2k.decodeMegabytesPerSec,
                textureCacheHitRate = textureFetcherRef.cacheHitRate,
                gpuTextureEvictions = gpuTextures.gpuTextureEvictions,
                gpuTextureEvictedBytes = gpuTextures.gpuTextureEvictedBytes,
                thermalGovernor = thermalGov,
                budgetTier = thermalGov.budgetTier,
                thermalPressure = thermalGov.thermalPressure,
                thermalHeadroom = thermalGov.thermalHeadroom,
                thermalHeadroomTier = thermalGov.thermalHeadroomTier,
                androidGameMode = thermalGov.androidGameMode,
                gpuOverloaded = thermalGov.gpuOverloaded,
                preferPowerEfficiency = thermalGov.preferPowerEfficiency,
                emaFrameTimeMs = thermalGov.emaFrameTimeMs,
                skipFrameIdleCount = skipFrameStats.idleCount,
                skipFrameSpuriousCount = skipFrameStats.spuriousCount,
                skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
                skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
            )
        }
    }

    private fun updateFpsStatsWindow(frameTimeNanos: Long) {
        with(host) {
            val sample = app.linkpoint.viewer.world.shared.FpsWindowRollover.evaluate(
                frames = frames,
                fpsClockNanos = fpsClock,
                frameTimeNanos = frameTimeNanos,
            ) ?: return
            publishFrameTelemetryStats(sample.normalizedFps, sample.avgFrameMs, frameTimeNanos)
            frames = 0
            fpsClock = frameTimeNanos
        }
    }

    private fun resolveHoverHudLabel(localId: Long, hudRootId: Long): String {
        with(host) {
            val prim = session.scene.get(localId)
            val root = session.scene.get(hudRootId)
            val primProps = session.objectPropertiesFor(localId, prim?.fullId)
            val rootProps = session.objectPropertiesFor(hudRootId, root?.fullId)
            return primProps?.name?.takeIf { it.isNotBlank() }
                ?: prim?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: rootProps?.name?.takeIf { it.isNotBlank() }
                ?: root?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: "HUD #$localId"
        }
    }

    private fun resolveHoverWorldLabel(hit: PickHit): String {
        with(host) {
            val targetId = hit.fullId ?: hit.obj.fullId
            return if (hit.isAvatar) {
                targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                    ?: "Resident"
            } else {
                val props = session.objectPropertiesFor(hit.obj.localId, targetId)
                props?.name?.takeIf { it.isNotBlank() }
                    ?: targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                    ?: "Object #${hit.obj.localId}"
            }
        }
    }

    fun start() {
        with(host) {
            if (!started) {
                started = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
                externalDisplayMirrorPacer.reset()
                frameTelemetry.resetWindow()
                vsyncDirty = true
                displayPowerMonitor.start(attachedSurface?.display)
                frameMetricsBridge.attach(attachedSurface)
                pssSampler.start()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun stop() {
        with(host) {
            cubemapCapture.onLifecycleStoppedOrDestroyed()
            val recorder = videoRecorder
            if (recorder != null) {
                handleVideoRecorderLifecycleStop(
                    currentState = recorder.state.value.state,
                    stopRecording = { reason -> recorder.stop(reason) },
                    disarmReplay = { reason -> recorder.disarmReplayBuffer(reason) },
                    cleanupPendingFault = { recorder.cleanupPendingFaultOnFilamentThread() },
                )
            }
            activeTouchController?.dispatchCancel()
            hudControls.cancelActiveHudGrab()
            worldTouchGrab.cancelActiveGrab()
            if (arCoreSessionActive || arCoreEglBridge != null || arCoreSceneLayer != null || arCoreCustomProjection != null) {
                teardownArCorePassthroughResources()
            }
            started = false
            lastFrame = 0L
            clearFirstFrameCallback()
            gpuCompletionTracker.reset()
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
            beginFrameBackoff.reset()
            consecutiveSkippedBeginFrames = 0L
            externalDisplayMirrorPacer.reset()
            projectedLabels.reset()
            gizmoController.reset()
            frameMetricsBridge.detach()
            pssSampler.stop()
            displayPowerMonitor.stop()
            Choreographer.getInstance().removeFrameCallback(this)
            trimDispatcher.onStopped()
        }
    }

    fun recordAndSkipFrame(
        frameTimeNanos: Long,
        hint: Renderer.SkipFrameHint,
    ) {
        with(host) {
            if (destroyed) return
            skipFrameStats.record(hint)
            renderer.skipFrame(frameTimeNanos, hint)
        }
    }

    private fun drainDeferredTrimReclaimSkipFrameIfNeeded() {
        with(host) {
            if (!pendingTrimReclaimMemorySkipFrame) return
            pendingTrimReclaimMemorySkipFrame = false
            val _ = reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = destroyed,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = false,
                inFrame = false,
                onSkipFrame = ::recordAndSkipFrame,
            )
        }
    }

    fun surfaceCreated(holder: SurfaceHolder) {
        with(host) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            if (holder.surface.isValid) {
                lastBackgroundWarmupNanos = 0L
                framePacing.resetPresentedTimestamp()
                beginFrameBackoff.reset()
                consecutiveSkippedBeginFrames = 0L
                externalDisplayMirrorPacer.reset()
                // On software OpenGL ES (SwiftShader/llvmpipe/emulator), defer SwapChain creation until
                // surfaceChanged confirms dimensions are within SOFTWARE_GL_MAX_SURFACE_DIMENSION so
                // holder.setFixedSize() never mutates an ANativeWindow with a live EGLSurface bound on
                // Filament's backend thread. Real GPUs and Vulkan create the SwapChain immediately.
                if (!shouldDeferSwapChainCreationUntilSurfaceChanged(postProcessingSupported)) {
                    // Use CONFIG_DEFAULT normally so Display P3 wide-color-gamut Activity windows are not clamped to
                    // sRGB and unlit sRGB materials are never double-encoded; switch to CONFIG_TRANSPARENT only while
                    // Camera Passthrough is active on hardware that supports translucent blending.
                    val flags = desiredWindowSwapChainFlags()
                    val _ = swapChainCoordinator.onSurfaceCreated {
                        if (destroyed || attachedSurface?.holder !== holder || !holder.surface.isValid) {
                            null
                        } else {
                            engine.createSwapChain(holder.surface, flags).also {
                                appliedWindowSwapChainFlags = flags
                            }
                        }
                    }
                }
                surfaceFrameRateApplier.reset()
                vsyncDirty = true
            }
        }
    }

    fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        with(host) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            if (width <= 0 || height <= 0) {
                viewportWidth = 0
                viewportHeight = 0
                return
            }
            val cappedSize = resolveSoftwareGlFixedSurfaceSize(
                width = width,
                height = height,
                postProcessingSupported = postProcessingSupported,
                maxDimension = SOFTWARE_GL_MAX_SURFACE_DIMENSION,
            )
            if (cappedSize != null) {
                // Software OpenGL ES (SwiftShader/llvmpipe/emulator) rasterises
                // every pixel on the CPU at full surface resolution; with
                // post-processing and dynamic resolution gated off there, a
                // 1080x2400 surface saturates the emulator host until even the
                // test watchdog thread stops scheduling (Publish #661 soak:
                // teleport-cycle-6, then 55 s of logcat silence). Cap the
                // surface's long edge and let the compositor upscale; the
                // follow-up surfaceChanged carries the capped size and creates
                // the SwapChain safely. Vulkan and real GPUs keep the native surface.
                holder.setFixedSize(cappedSize.first, cappedSize.second)
                return
            }
            if (swapChainCoordinator.windowSwapChain == null && holder.surface.isValid) {
                val flags = desiredWindowSwapChainFlags()
                val _ = swapChainCoordinator.onSurfaceCreated {
                    if (destroyed || attachedSurface?.holder !== holder || !holder.surface.isValid) {
                        null
                    } else {
                        engine.createSwapChain(holder.surface, flags).also {
                            appliedWindowSwapChainFlags = flags
                        }
                    }
                }
            }
            view.viewport = Viewport(0, 0, width, height)
            viewportWidth = width
            viewportHeight = height
            aspect = width.toDouble() / height.coerceAtLeast(1)
            val currentFov = fovDegrees.toDouble()
            camera.setProjection(currentFov, aspect, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble(), Camera.Fov.VERTICAL)
            lastAppliedFov = currentFov
            hudRenderer.setViewport(width, height)
            // Unbind before resizing so no water MaterialInstance retains a
            // reference to a texture destroyed inside RefractionPass.resize(),
            // then immediately rebind the new mono target instead of waiting up
            // to ~1 s for the next throttled syncEnvironment().
            bindWaterRefractionMap(null)
            bindParticleSceneDepthMap(null)
            refractionPassActiveNow = false
            monoRefractionTargetValid = false
            monoRefractionLastPose = null
            monoRefractionFramesSinceRedraw = 0
            monoRefractionLastWaterBoundsCount = -1
            leftRefractionTargetValid = false
            leftRefractionWasActive = false
            leftRefractionLastPose = null
            leftRefractionFramesSinceRedraw = 0
            rightRefractionTargetValid = false
            rightRefractionWasActive = false
            rightRefractionLastPose = null
            rightRefractionFramesSinceRedraw = 0
            refractionPass.resize(width, height)
            sceneDepthTargetValid = false
            sceneDepthWasActive = false
            sceneDepthLastPose = null
            sceneDepthFramesSinceRedraw = 0
            sceneDepthPass.resize(width, height)
            materials.bindPlanarMirrorMap(null, null)
            planarMirrorTargetValid = false
            planarMirrorWasActive = false
            planarMirrorLastLocalId = null
            planarMirrorLastPose = null
            planarMirrorFramesSinceRedraw = 0
            planarMirrorLastMatrix = null
            planarMirrorPass.resize(width, height)
            environmentRenderer.bindPlanarReflectionMap(null, null)
            waterPlanarReflectionTargetValid = false
            waterPlanarReflectionWasActive = false
            waterPlanarReflectionLastWaterHeight = Float.NaN
            waterPlanarReflectionLastPose = null
            waterPlanarReflectionFramesSinceRedraw = 0
            waterPlanarReflectionLastMatrix = null
            waterPlanarReflectionPass.resize(width, height)
            monoOffscreenTargetSize.recordSize(width, height)
            // Defer stereo left/right refraction targets until stereo VR preview is actually active.
            stereoRefractionWidth = 0
            stereoRefractionHeight = 0
            displayPowerMonitor.updateDisplay(attachedSurface?.display)
            framePacing.resetPresentedTimestamp()
            vsyncDirty = true
        }
    }

    fun surfaceDestroyed(holder: SurfaceHolder) {
        with(host) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            activeTouchController?.dispatchCancel()
            worldTouchGrab.cancelActiveGrab()
            surfaceFrameRateApplier.reset()
            swapChainCoordinator.onSurfaceDestroyed()
            externalDisplayMirrorPacer.reset()
            lastBackgroundWarmupNanos = 0L
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
        }
    }

    @SuppressLint("UseKtx")
    fun doFrame(frameTimeNanos: Long) {
        with(host) {
            if (!started || destroyed) return
            Choreographer.getInstance().postFrameCallback(this)
            if (swapChainCoordinator.hasPendingDestroy) {
                swapChainCoordinator.drainPending()
            }
            val extSc = swapChainCoordinator.externalSwapChain
            if (externalDisplayOnlyMode && extSc != null && isExternalSurfaceReady()) {
                renderExternalOnlyFrame(extSc, frameTimeNanos)
                return
            }
            val sc = swapChainCoordinator.windowSwapChain
            if (sc == null) {
                framePacing.resetPresentedTimestamp()
                val hasVisibleAttachedSurface = attachedSurface?.isVisible == true
                if (shouldRunHeadlessBackgroundWarmup(
                        backgroundWarmupEnabled = backgroundWarmupEnabled,
                        effectiveBatterySaver = effectiveBatterySaver,
                        hasVisibleAttachedSurface = hasVisibleAttachedSurface,
                        pocketModeEnabled = pocketModeEnabled,
                    )
                ) {
                    val hsc = swapChainCoordinator.ensureHeadlessSwapChain {
                        runCatching { engine.createSwapChain(1, 1, 0L) }.getOrNull()
                    } ?: return
                    if (lastBackgroundWarmupNanos == 0L || frameTimeNanos - lastBackgroundWarmupNanos >= BACKGROUND_WARMUP_INTERVAL_NS) {
                        if (renderer.beginFrame(hsc, frameTimeNanos)) {
                            val dt = if (lastBackgroundWarmupNanos == 0L) {
                                0.05f
                            } else {
                                ((frameTimeNanos - lastBackgroundWarmupNanos) / 1e9f).coerceIn(0f, 0.25f)
                            }
                            lastBackgroundWarmupNanos = frameTimeNanos
                            lastFrame = frameTimeNanos
                            try {
                                // Pump a 1x1 headless frame window so Filament flushes pending texture and
                                // geometry uploads without executing main viewport or refraction render passes.
                                update(dt, frameTimeNanos)
                            } finally {
                                renderer.endFrame()
                            }
                            drainDeferredTrimReclaimSkipFrameIfNeeded()
                            textureDestroyer.onFrameCompleted()
                        }
                    }
                } else if (swapChainCoordinator.headlessSwapChain != null) {
                    swapChainCoordinator.retireHeadlessSwapChain()
                }
                return
            }
            val surfaceReady = attachedSurface?.let {
                it.isVisible && it.holder.surface?.isValid == true
            } == true
            if (!surfaceReady || viewportWidth <= 0 || viewportHeight <= 0) {
                framePacing.resetPresentedTimestamp()
                return
            }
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
                    onSkipFrame = ::recordAndSkipFrame,
                )
            ) {
                return
            }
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
                    onSkipFrame = ::recordAndSkipFrame,
                )
                return
            }
            if (renderer.beginFrame(sc, frameTimeNanos)) {
                renderedFrameCount++
                beginFrameBackoff.onBeginFrameAccepted()
                consecutiveSkippedBeginFrames = 0L
                val useNativeCompletionCallback = shouldUseNativeFirstFrameCallback(postProcessingSupported)
                if (useNativeCompletionCallback) {
                    firstFrameCallbackTracker.attachIfNeeded(sc)
                }
                framePacing.lastRenderedFrameNanos = frameTimeNanos
                val dt = if (lastFrame == 0L) 0.016f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
                lastFrame = frameTimeNanos
                val frameCubemapToken = cubemapCapture.beginFrame()
                activeFrameCubemapToken = frameCubemapToken
                var cubemapRenderedThisFrame = false
                WorldFrameTrace.frame {
                    try {
                        update(dt, frameTimeNanos)
                        val cubemap = cubemapPoseOverride?.takeIf { activeFrameCubemapToken.pose == it }
                        val isStereoFrame = cubemap == null && isEffectiveStereoPreviewActive()
                        val preparedOffscreen = prepareOffscreenPassFrame(
                            renderer = renderer,
                            includeMonoPasses = cubemap == null && !isStereoFrame,
                            activeWidth = viewportWidth,
                            activeHeight = viewportHeight,
                            activeAspect = aspect,
                        )
                        runPreViewFramePasses(renderer, preparedOffscreen)
                        if (cubemap != null) {
                            // 360-degree panorama cubemap capture pass: 90° square projection.
                            setScreenOverlayLayerEnabled(false)
                            val side = minOf(viewportWidth, viewportHeight).coerceAtLeast(1)
                            val x0 = (viewportWidth - side) / 2
                            val y0 = (viewportHeight - side) / 2
                            view.viewport = Viewport(x0, y0, side, side)
                            camera.setProjection(90.0, 1.0, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble(), Camera.Fov.VERTICAL)
                            camera.lookAt(
                                cubemap.eye.x.toDouble(), cubemap.eye.y.toDouble(), cubemap.eye.z.toDouble(),
                                cubemap.center.x.toDouble(), cubemap.center.y.toDouble(), cubemap.center.z.toDouble(),
                                cubemap.up.x.toDouble(), cubemap.up.y.toDouble(), cubemap.up.z.toDouble(),
                            )
                            PlanarReflectionPassScope.renderPanoramaPass(
                                unbindPlanarReflection = {
                                    unbindPlanarMirrorForNonMonoPass()
                                    unbindWaterPlanarReflectionForNonMonoPass()
                                },
                                renderPanoramaView = {
                                    WaterRefractionPassScope.renderPanoramaPass(
                                        unbindRefraction = {
                                            bindWaterRefractionMap(null)
                                            bindParticleSceneDepthMap(null)
                                        },
                                        renderPanoramaView = { renderer.render(view) },
                                    )
                                },
                            )
                            cubemapRenderedThisFrame = true
                            lastAppliedFov = -1.0 // force restore after cubemap capture finishes
                        } else if (isStereoFrame) {
                            // OpenXR-ready stereoscopic side-by-side preview (dual eye pass).
                            setScreenOverlayLayerEnabled(false)
                            val halfW = viewportWidth / 2
                            val stereoAspect = halfW.toDouble() / viewportHeight.coerceAtLeast(1)
                            val (leftEye, rightEye) = lastStereoEyes ?: cameraRig.resolveStereoEyes(
                                Vec3(targetX, targetY, targetZ),
                                avatarEyeHeight = lastAvatarEyeHeight,
                                headTrackingPaused = stereoHeadTrackingPaused,
                            ).also { lastStereoEyes = it }
                            camera.setProjection(fovDegrees.toDouble(), stereoAspect, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble(), Camera.Fov.VERTICAL)
                            val stereoForward = (Vec3(targetX, targetY, targetZ + 1f) - Vec3(camPos[0], camPos[1], camPos[2])).normalized()
                            val powerPolicy = currentPowerLoadPolicy()
                            val lowBudgetOrOverloaded =
                                currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                                    !currentBudget.allowWaterRefraction ||
                                    !powerPolicy.allowWaterRefraction
                            val effectiveWaterDrawDist = effectiveDrawDistanceMeters()
                            val moderateLoad = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ||
                                effectiveShadowDetail <= 1
                            val runStereoRefractionBase = postProcessingSupported && FilamentRenderPolicy.shouldRunRefractionPass(
                                showWater = renderDebugFilter.showWater,
                                isolatedObject = renderDebugFilter.isolatedLocalId != null,
                                isUnderwater = environmentRenderer.isEyeUnderwater,
                                hasWaterPrims = waterPrimRenderer.hasActiveWaterPrims,
                                cameraZ = camPos[2],
                                regionWaterHeight = environmentRenderer.currentRegionWaterHeight,
                                cameraForwardZ = stereoForward.z,
                                shadowDetail = effectiveShadowDetail,
                                batterySaver = effectiveBatterySaver,
                                gpuOverloaded = lowBudgetOrOverloaded,
                                deviceTier = deviceTier,
                                powerPolicy = powerPolicy,
                            )
                            if (!runStereoRefractionBase &&
                                FilamentRenderPolicy.shouldReleaseRefractionTarget(effectiveShadowDetail, powerPolicy, deviceTier)
                            ) {
                                releaseRefractionTargets()
                            }
                            val stereoPasses = StereoRefractionPassScope.preparePassesIfEligible(
                                runStereoRefractionBase = runStereoRefractionBase,
                                ensurePasses = ::ensureStereoRefractionPasses,
                                needsResize = { left, right ->
                                    stereoRefractionWidth != viewportWidth ||
                                        stereoRefractionHeight != viewportHeight ||
                                        !left.hasViewportSize ||
                                        !right.hasViewportSize
                                },
                                onResize = { left, right ->
                                    bindWaterRefractionMap(null)
                                    bindParticleSceneDepthMap(null)
                                    left.resize(halfW, viewportHeight)
                                    right.resize(viewportWidth - halfW, viewportHeight)
                                    leftRefractionTargetValid = false
                                    leftRefractionWasActive = false
                                    leftRefractionLastPose = null
                                    leftRefractionFramesSinceRedraw = 0
                                    rightRefractionTargetValid = false
                                    rightRefractionWasActive = false
                                    rightRefractionLastPose = null
                                    rightRefractionFramesSinceRedraw = 0
                                    stereoRefractionWidth = viewportWidth
                                    stereoRefractionHeight = viewportHeight
                                },
                            )
                            val leftPass = stereoPasses?.first
                            val rightPass = stereoPasses?.second
                            val waterHeight = environmentRenderer.currentRegionWaterHeight
                            val waterPrimBounds = waterPrimRenderer.activeWaterPrimBounds
                            val eyeInsideWaterPrim = waterPrimRenderer.isEyeInsideAnyWaterPrim
                            val runLeftRefraction = runStereoRefractionBase &&
                                leftPass != null &&
                                leftPass.hasViewportSize &&
                                FilamentRenderPolicy.isWaterVisibleInFrustum(
                                    pose = leftEye,
                                    aspect = stereoAspect.toFloat(),
                                    fovDegrees = fovDegrees,
                                    drawDistanceMeters = effectiveWaterDrawDist,
                                    waterHeight = waterHeight,
                                    waterPrimBounds = waterPrimBounds,
                                    eyeInsideWaterPrim = eyeInsideWaterPrim,
                                    near = CAMERA_NEAR,
                                )
                            var runRightRefraction = false
                            PlanarReflectionPassScope.renderStereoPass(
                                unbindPlanarReflection = {
                                    unbindPlanarMirrorForNonMonoPass()
                                    unbindWaterPlanarReflectionForNonMonoPass()
                                },
                                renderStereoEyes = {
                                    view.viewport = Viewport(0, 0, halfW, viewportHeight)
                                    camera.lookAt(
                                        leftEye.eye.x.toDouble(), leftEye.eye.y.toDouble(), leftEye.eye.z.toDouble(),
                                        leftEye.center.x.toDouble(), leftEye.center.y.toDouble(), leftEye.center.z.toDouble(),
                                        leftEye.up.x.toDouble(), leftEye.up.y.toDouble(), leftEye.up.z.toDouble(),
                                    )
                                    val redrawLeft = runLeftRefraction && FilamentRenderPolicy.shouldRedrawRefractionPass(
                                        hasValidTarget = leftRefractionTargetValid && leftPass.isReady,
                                        wasActivePreviousFrame = leftRefractionWasActive,
                                        framesSinceLastRedraw = leftRefractionFramesSinceRedraw,
                                        previousPose = leftRefractionLastPose,
                                        currentPose = leftEye,
                                        moderateLoad = moderateLoad,
                                    )
                                    WaterRefractionPassScope.renderStereoEyePass(
                                        runRefraction = runLeftRefraction,
                                        redrawRefraction = redrawLeft,
                                        unbindRefraction = {
                                            bindWaterRefractionMap(null)
                                            bindParticleSceneDepthMap(null)
                                        },
                                        renderRefractionPass = {
                                            if (leftPass != null) {
                                                leftPass.render(renderer)
                                                leftRefractionTargetValid = leftPass.isReady
                                                leftRefractionLastPose = leftEye
                                                leftRefractionFramesSinceRedraw = 0
                                            }
                                        },
                                        bindEyeRefraction = {
                                            if (leftPass != null) {
                                                bindWaterRefractionMap(leftPass.texture, leftPass.depthTexture)
                                                bindParticleSceneDepthMap(if (leftPass.texture != null) leftPass.depthTexture else null)
                                            }
                                        },
                                        renderEyeView = { renderer.render(view) },
                                    )
                                    if (runLeftRefraction) {
                                        if (!redrawLeft) {
                                            leftRefractionFramesSinceRedraw++
                                        }
                                        leftRefractionWasActive = true
                                    } else {
                                        leftRefractionWasActive = false
                                        leftRefractionFramesSinceRedraw = 0
                                    }
                                    runRightRefraction = runStereoRefractionBase &&
                                        rightPass != null &&
                                        rightPass.hasViewportSize &&
                                        FilamentRenderPolicy.isWaterVisibleInFrustum(
                                            pose = rightEye,
                                            aspect = stereoAspect.toFloat(),
                                            fovDegrees = fovDegrees,
                                            drawDistanceMeters = effectiveWaterDrawDist,
                                            waterHeight = waterHeight,
                                            waterPrimBounds = waterPrimBounds,
                                            eyeInsideWaterPrim = eyeInsideWaterPrim,
                                            near = CAMERA_NEAR,
                                        )
                                    view.viewport = Viewport(halfW, 0, viewportWidth - halfW, viewportHeight)
                                    camera.lookAt(
                                        rightEye.eye.x.toDouble(), rightEye.eye.y.toDouble(), rightEye.eye.z.toDouble(),
                                        rightEye.center.x.toDouble(), rightEye.center.y.toDouble(), rightEye.center.z.toDouble(),
                                        rightEye.up.x.toDouble(), rightEye.up.y.toDouble(), rightEye.up.z.toDouble(),
                                    )
                                    val redrawRight = runRightRefraction && FilamentRenderPolicy.shouldRedrawRefractionPass(
                                        hasValidTarget = rightRefractionTargetValid && rightPass?.isReady == true,
                                        wasActivePreviousFrame = rightRefractionWasActive,
                                        framesSinceLastRedraw = rightRefractionFramesSinceRedraw,
                                        previousPose = rightRefractionLastPose,
                                        currentPose = rightEye,
                                        moderateLoad = moderateLoad,
                                    )
                                    WaterRefractionPassScope.renderStereoEyePass(
                                        runRefraction = runRightRefraction,
                                        redrawRefraction = redrawRight,
                                        unbindRefraction = {
                                            bindWaterRefractionMap(null)
                                            bindParticleSceneDepthMap(null)
                                        },
                                        renderRefractionPass = {
                                            if (rightPass != null) {
                                                rightPass.render(renderer)
                                                rightRefractionTargetValid = rightPass.isReady
                                                rightRefractionLastPose = rightEye
                                                rightRefractionFramesSinceRedraw = 0
                                            }
                                        },
                                        bindEyeRefraction = {
                                            if (rightPass != null) {
                                                bindWaterRefractionMap(rightPass.texture, rightPass.depthTexture)
                                                bindParticleSceneDepthMap(if (rightPass.texture != null) rightPass.depthTexture else null)
                                            }
                                        },
                                        renderEyeView = { renderer.render(view) },
                                    )
                                    if (runRightRefraction) {
                                        if (!redrawRight) {
                                            rightRefractionFramesSinceRedraw++
                                        }
                                        rightRefractionWasActive = true
                                    } else {
                                        rightRefractionWasActive = false
                                        rightRefractionFramesSinceRedraw = 0
                                    }
                                },
                            )
                            refractionPassActiveNow = runLeftRefraction || runRightRefraction
                            lastStereoApplied = true
                        } else {
                            setScreenOverlayLayerEnabled(true)
                            if (!arCoreSessionActive && (lastStereoApplied || abs(lastAppliedFov - fovDegrees.toDouble()) > 0.05)) {
                                view.viewport = Viewport(0, 0, viewportWidth, viewportHeight)
                                camera.setProjection(fovDegrees.toDouble(), aspect, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble(), Camera.Fov.VERTICAL)
                                lastAppliedFov = fovDegrees.toDouble()
                                if (lastStereoApplied) {
                                    lastStereoApplied = false
                                    lastStereoEyes = null
                                    monoRefractionTargetValid = false
                                    sceneDepthTargetValid = false
                                    sceneDepthWasActive = false
                                    sceneDepthLastPose = null
                                    sceneDepthFramesSinceRedraw = 0
                                    releaseStereoRefractionTargets()
                                    attachedSurface?.invalidateVirtualNodes()
                                }
                            }
                            WorldFrameTrace.render {
                                renderMonoOffscreenPassesAndMainView(
                                    renderer = renderer,
                                    activeWidth = viewportWidth,
                                    activeHeight = viewportHeight,
                                    activeAspect = aspect,
                                    prepared = preparedOffscreen,
                                )
                            }
                            if (!pictureInPictureMode && canShowHuds()) {
                                val uiRenderStartNs = System.nanoTime()
                                CoreTrace.section("Linkpoint.HudRender") {
                                    hudRenderer.render(renderer) // the HUD view composites over the world in the same frame
                                }
                                frameUiPhaseNs += (System.nanoTime() - uiRenderStartNs).coerceAtLeast(0L)
                            }
                            val hdrRequest = pendingHdrCapture.getAndSet(null)
                            if (hdrRequest != null) {
                                executeOffscreenHdrCapturePass(hdrRequest, viewportWidth, viewportHeight)
                            }
                        }
                    } finally {
                        val swapStartNs = System.nanoTime()
                        val submissionToken = if (useNativeCompletionCallback) {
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
                            if (!endFrameSucceeded && submissionToken > 0L) {
                                val _ = gpuCompletionTracker.rollbackSubmission(submissionToken)
                            }
                            frameSwapPhaseNs = (System.nanoTime() - swapStartNs).coerceAtLeast(0L)
                        }
                    }
                }
                drainDeferredTrimReclaimSkipFrameIfNeeded()
                val gpuFallenBehindBeforeMirror = renderer.hasGpuFallenBehind()
                var secondaryMirrorSwapPhaseNs = 0L
                if (!externalDisplayOnlyMode &&
                    extSc != null &&
                    isExternalSurfaceReady() &&
                    cubemapPoseOverride == null &&
                    !stereoPreviewEnabled
                ) {
                    val powerState = displayPowerMonitor.telemetry.value.powerState
                    val mirrorGpuOverloaded = framePacing.isGpuOverloaded ||
                        beginFrameBackoff.shouldDeferOptionalWork(gpuFallenBehind = gpuFallenBehindBeforeMirror)
                    val mirrorMode = resolveExternalDisplayMirrorMode(
                        deviceTier = deviceTier,
                        budget = currentBudget,
                        powerState = powerState,
                        batterySaverEnabled = effectiveBatterySaver,
                        appliedThermalTier = appliedThermalTier,
                        gpuOverloaded = mirrorGpuOverloaded,
                    )
                    if (externalDisplayMirrorPacer.shouldRenderFrame(mirrorMode)) {
                        secondaryMirrorSwapPhaseNs = renderSecondaryExternalFrame(extSc, frameTimeNanos)
                        frameSwapPhaseNs += secondaryMirrorSwapPhaseNs
                    }
                }
                val gpuFallenBehindNow = gpuFallenBehindBeforeMirror ||
                    (secondaryMirrorSwapPhaseNs > 0L && renderer.hasGpuFallenBehind())
                val submitEndNs = System.nanoTime()
                val drainedGpuCount = if (useNativeCompletionCallback) {
                    gpuCompletionTracker.drainCompletedGpuExecutionsNanos(
                        nowNanos = submitEndNs,
                        outDurationsNanos = drainedGpuDurationsScratch,
                    )
                } else {
                    0
                }
                val freshTelemetryGpuDurationNanos = resolveFilamentMeasuredGpuDurationNanos(
                    useNativeCompletionCallback = useNativeCompletionCallback,
                    drainedGpuCount = drainedGpuCount,
                    drainedGpuDurationsScratch = drainedGpuDurationsScratch,
                    swapPhaseNanos = frameSwapPhaseNs,
                    secondarySwapPhaseNanos = secondaryMirrorSwapPhaseNs,
                )
                if (useNativeCompletionCallback && drainedGpuCount > 0 && secondaryMirrorSwapPhaseNs > 0L) {
                    drainedGpuDurationsScratch[drainedGpuCount - 1] += secondaryMirrorSwapPhaseNs
                }
                val pacingGpuDurationNanos = if (drainedGpuCount > 0) {
                    freshTelemetryGpuDurationNanos
                } else if (useNativeCompletionCallback) {
                    val latestGpuNanos = gpuCompletionTracker.latestGpuExecutionNanos(submitEndNs)
                    if (latestGpuNanos > 0L) {
                        latestGpuNanos + secondaryMirrorSwapPhaseNs
                    } else {
                        freshTelemetryGpuDurationNanos
                    }
                } else {
                    freshTelemetryGpuDurationNanos
                }
                if (!firstFrameGate.hasCompleted && !useNativeCompletionCallback) {
                    val _ = mainHandler.post(firstFrameCompletedRunnable)
                }
                if (cubemapRenderedThisFrame) {
                    cubemapCapture.markFrameRendered(frameCubemapToken)
                }
                if (cubemapPoseOverride == null &&
                    activeTouchController?.isPointerGestureActive != true &&
                    !beginFrameBackoff.shouldDeferOptionalWork(gpuFallenBehind = gpuFallenBehindNow)
                ) {
                    val _ = drainSecondaryMaterialWarmupsOnIdleFrame(gpuFallenBehind = gpuFallenBehindNow)
                }
                dispatchPostFrameVideoRecorder(
                    displayWidth = viewportWidth,
                    displayHeight = viewportHeight,
                    displayAspect = aspect,
                    frameTimeNanos = frameTimeNanos,
                )
                textureDestroyer.onFrameCompleted()
                val totalWorkNanos = (System.nanoTime() - workStartNs).coerceAtLeast(0L)
                val cpuWorkNanos = (totalWorkNanos - frameSwapPhaseNs).coerceAtLeast(0L)
                val frameResult = framePacing.recordRenderedFrame(
                    frameTimeNanos = frameTimeNanos,
                    workNanos = cpuWorkNanos,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    explicitGpuFallenBehind = gpuFallenBehindNow,
                    targetFps = decision.targetFps,
                    displayRefreshHz = decision.displayRefreshHz,
                    gpuExecutionNanos = pacingGpuDurationNanos,
                    swapWaitNanos = frameSwapPhaseNs,
                    telemetryGpuExecutionNanos = freshTelemetryGpuDurationNanos,
                    freshGpuExecutionNanos = freshTelemetryGpuDurationNanos,
                    isSoftwareGlRenderer = !postProcessingSupported,
                    gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
                )
                recordRenderedFrameTelemetry(
                    frameResult = frameResult,
                    drainedGpuDurationsNanos = drainedGpuDurationsScratch,
                    drainedGpuDurationCount = drainedGpuCount,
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
            } else {
                // Filament skipped this frame because the GPU/backend thread is still busy.
                // Do not enqueue more update() uploads onto the backed-up command stream,
                // and notify the frame-health tracker, governor, and ADPF across all VSync modes.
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
                    isSoftwareGlRenderer = !postProcessingSupported,
                )
                recordSkippedFrameTelemetry(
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

    private fun applyPostFrameGovernorResult(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
    ) {
        with(host) {
            PostFrameGovernorReconciliation.apply(
                frameResult = frameResult,
                lastBudgetAllowSecondaryMaps = lastBudgetAllowSecondaryMaps,
                onVsyncDirty = { vsyncDirty = true },
                onDynamicResDirty = { dynamicResDirty = true },
                onSunShadowsDirty = { sunShadowsDirty = true },
                onQualityPostDirty = { qualityPostDirty = true },
                onSecondaryMaterialMapsChanged = { allowSecondaryMaps ->
                    lastBudgetAllowSecondaryMaps = allowSecondaryMaps
                    staticInstancePool.destroyAll()
                    forceSync = true
                    hudRenderer.invalidateTextures()
                },
                onBudgetTierChanged = {
                    hudRenderer.invalidateTextures()
                    lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                        previousEffectiveCeiling = lastEffectiveMaxAvatarComplexity,
                        userMaxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
                        avatarComplexityScale = frameResult.budget.avatarComplexityScale,
                        deviceTier = deviceTier,
                    ) {
                        forceSync = true
                    }
                },
            )
        }
    }

    private fun recordRenderedFrameTelemetry(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
        drainedGpuDurationsNanos: LongArray? = null,
        drainedGpuDurationCount: Int = 0,
    ) {
        with(host) {
            val geometryBytes = totalTrackedGeometryBytes()
            val drawLoad = computeTotalFrameDrawLoad()
            PostFrameGovernorReconciliation.recordRenderedTelemetry(
                frameTelemetry = frameTelemetry,
                frameResult = frameResult,
                syncNanos = frameSyncPhaseNs,
                avatarSkinNanos = frameAvatarSkinPhaseNs,
                uiNanos = frameUiPhaseNs,
                swapNanos = frameSwapPhaseNs,
                drawCalls = drawLoad.drawCalls,
                triangleCount = drawLoad.triangleCount,
                textureBytes = totalTrackedGpuTextureBytes(),
                geometryBytes = geometryBytes,
                shadowBufferBytes = estimateShadowAndPassBufferBytes(),
                gpuWaitNanos = frameResult.measuredGpuDurationNanos,
                drainedGpuDurationsNanos = drainedGpuDurationsNanos,
                drainedGpuDurationCount = drainedGpuDurationCount,
            )
        }
    }

    private fun recordSkippedFrameTelemetry(
        targetFps: Float,
        skippedWorkNanos: Long,
    ) {
        with(host) {
            PostFrameGovernorReconciliation.recordSkippedTelemetry(
                frameTelemetry = frameTelemetry,
                targetFps = targetFps,
                workNanos = skippedWorkNanos,
            )
        }
    }
}
