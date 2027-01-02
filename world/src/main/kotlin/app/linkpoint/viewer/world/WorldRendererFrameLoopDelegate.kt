package app.linkpoint.viewer.world

import android.annotation.SuppressLint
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
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.WorldFrameTrace
import com.google.android.filament.*
import kotlinx.coroutines.flow.update

internal class WorldRendererFrameLoopDelegate(
    internal val host: WorldRenderer,
) {
    internal val offscreenPassCoordinator = OffscreenPassFrameCoordinator()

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
            attachViewportSurfaceListeners(sv, context)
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
    ) = attachExternalDisplayImpl(surfaceView, display, onSurfaceReadyChanged)

    fun detachExternalDisplay() = detachExternalDisplayImpl()

    fun syncMonoOffscreenTargetSize(width: Int, height: Int) = syncMonoOffscreenTargetSizeImpl(width, height)

    fun recomputeDrawnLoadMetrics() = recomputeDrawnLoadMetricsImpl()

    fun refreshVisibleDrawLoadForTelemetrySnapshot() = refreshVisibleDrawLoadForTelemetrySnapshotImpl()

    fun estimateShadowAndPassBufferBytes(): Long = estimateShadowAndPassBufferBytesImpl()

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

    internal fun drainDeferredTrimReclaimSkipFrameIfNeeded() {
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
                        createSwapChainGuarded(
                            isDestroyed = destroyed || attachedSurface?.holder !== holder,
                            isSurfaceValid = holder.surface?.isValid == true,
                            create = { engine.createSwapChain(holder.surface, flags) },
                            onFailure = { t -> android.util.Log.w("WorldRenderer", "Failed to create window Filament SwapChain", t) },
                        )?.also { appliedWindowSwapChainFlags = flags }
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
                    createSwapChainGuarded(
                        isDestroyed = destroyed || attachedSurface?.holder !== holder,
                        isSurfaceValid = holder.surface?.isValid == true,
                        create = { engine.createSwapChain(holder.surface, flags) },
                        onFailure = { t -> android.util.Log.w("WorldRenderer", "Failed to create window Filament SwapChain", t) },
                    )?.also { appliedWindowSwapChainFlags = flags }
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
            godRaysPass.resize(width, height)
            environmentRenderer.setGodRaysDirectFallbackSuppressed(false)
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
            syncGlow()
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
                            completePostFrameDeferredDestruction()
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
                framePacing.computePresentationTimeNanos(
                    frameTimeNanos = frameTimeNanos,
                    telemetry = displayPowerMonitor.telemetry.value,
                    bypassForCapture = capturingCubemap,
                    decision = decision,
                )?.let(renderer::setPresentationTime)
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
                val effectiveStereoActive = beginFrameEffectiveStereoState(
                    cubemapActive = frameCubemapToken.pose != null,
                    effectiveStereoPreviewActive = isEffectiveStereoPreviewActive(),
                )
                try {
                    var cubemapRenderedThisFrame = false
                    var deferredAspectSnapshotRequest: PendingHiResSnapshotRequest? = null
                    var deferredAspectSnapshotPrepared: PreparedOffscreenFrame? = null
                    WorldFrameTrace.frame {
                        try {
                            update(dt, frameTimeNanos)
                            val cubemap = cubemapPoseOverride?.takeIf { activeFrameCubemapToken.pose == it }
                            val isStereoFrame = cubemap == null && effectiveStereoActive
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
                                releaseSplitWipeForNonMonoPass()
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
                                        val rightEyeView = secondaryViews.acquire(SecondaryViewRole.STEREO_RIGHT_EYE)
                                        view.setViewportIfChanged(0, 0, halfW, viewportHeight)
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
                                        rightEyeView.setViewportIfChanged(halfW, 0, viewportWidth - halfW, viewportHeight)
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
                                            renderEyeView = { renderer.render(rightEyeView) },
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
                                lastFrameOffscreenRefractionPasses =
                                    (if (runLeftRefraction && leftRefractionFramesSinceRedraw == 0) 1 else 0) +
                                    (if (runRightRefraction && rightRefractionFramesSinceRedraw == 0) 1 else 0)
                                lastStereoApplied = true
                            } else {
                                if (!effectiveStereoActive) {
                                    secondaryViews.release(SecondaryViewRole.STEREO_RIGHT_EYE)
                                }
                                setScreenOverlayLayerEnabled(true)
                                lastAppliedFov = restoreMonoViewportAndProjectionIfNeeded(
                                    arCoreSessionActive = arCoreSessionActive,
                                    arCoreCustomProjection = arCoreCustomProjection,
                                    lastStereoApplied = lastStereoApplied,
                                    lastAppliedFov = lastAppliedFov,
                                    fovDegrees = fovDegrees.toDouble(),
                                    viewportWidth = viewportWidth,
                                    viewportHeight = viewportHeight,
                                    restoreViewport = { width, height ->
                                        view.viewport = Viewport(0, 0, width, height)
                                    },
                                    applyPerspectiveProjection = {
                                        camera.setProjection(
                                            fovDegrees.toDouble(),
                                            aspect,
                                            CAMERA_NEAR.toDouble(),
                                            CAMERA_FAR.toDouble(),
                                            Camera.Fov.VERTICAL,
                                        )
                                    },
                                    applyArCoreCustomProjection = { customProjection ->
                                        camera.setCustomProjection(
                                            customProjection,
                                            CAMERA_NEAR.toDouble(),
                                            CAMERA_FAR.toDouble(),
                                        )
                                    },
                                    cleanupStereoState = {
                                        lastStereoApplied = false
                                        lastStereoEyes = null
                                        monoRefractionTargetValid = false
                                        sceneDepthTargetValid = false
                                        sceneDepthWasActive = false
                                        sceneDepthLastPose = null
                                        sceneDepthFramesSinceRedraw = 0
                                        releaseStereoRefractionTargets()
                                        secondaryViews.release(SecondaryViewRole.STEREO_RIGHT_EYE)
                                        attachedSurface?.invalidateVirtualNodes()
                                    },
                                )
                                WorldFrameTrace.render {
                                    renderMonoOffscreenPassesAndMainView(
                                        renderer = renderer,
                                        activeWidth = viewportWidth,
                                        activeHeight = viewportHeight,
                                        activeAspect = aspect,
                                        prepared = preparedOffscreen,
                                        effectiveStereoActive = effectiveStereoActive,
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
                                val hiResSnapshotRequest = pendingHiResSnapshotCapture.getAndSet(null)
                                if (hiResSnapshotRequest != null) {
                                    if (needsIsolatedAspectSnapshotRefresh(hiResSnapshotRequest, viewportWidth, viewportHeight)) {
                                        deferredAspectSnapshotRequest = hiResSnapshotRequest
                                        deferredAspectSnapshotPrepared = preparedOffscreen
                                    } else {
                                        executeOffscreenHiResSnapshotPass(hiResSnapshotRequest)
                                    }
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
                    finishRenderedFrame(
                        frameTimeNanos = frameTimeNanos,
                        workStartNs = workStartNs,
                        useNativeCompletionCallback = useNativeCompletionCallback,
                        cubemapRenderedThisFrame = cubemapRenderedThisFrame,
                        frameCubemapToken = frameCubemapToken,
                        extSc = extSc,
                        deferredAspectSnapshotRequest = deferredAspectSnapshotRequest,
                        deferredAspectSnapshotPrepared = deferredAspectSnapshotPrepared,
                        capturingCubemap = capturingCubemap,
                        decision = decision,
                        effectiveStereoActive = effectiveStereoActive,
                    )
                } finally {
                    endFrameEffectiveStereoState()
                }
            } else {
                handleSkippedBeginFrame(
                    workStartNs = workStartNs,
                    capturingCubemap = capturingCubemap,
                    decision = decision,
                )
            }
            updateFpsStatsWindow(frameTimeNanos)
        }
    }

    private fun finishRenderedFrame(
        frameTimeNanos: Long,
        workStartNs: Long,
        useNativeCompletionCallback: Boolean,
        cubemapRenderedThisFrame: Boolean,
        frameCubemapToken: CubemapCaptureCoordinator.FrameToken,
        extSc: SwapChain?,
        deferredAspectSnapshotRequest: PendingHiResSnapshotRequest?,
        deferredAspectSnapshotPrepared: PreparedOffscreenFrame?,
        capturingCubemap: Boolean,
        decision: VSyncDecision,
        effectiveStereoActive: Boolean,
    ) {
        with(host) {
            val primarySwapPhaseNs = frameSwapPhaseNs
            val cpuWorkNanos = computeFilamentPrimaryCpuWorkNanos(workStartNs, System.nanoTime(), primarySwapPhaseNs)
            drainDeferredTrimReclaimSkipFrameIfNeeded()
            val submitEndNs = System.nanoTime()
            val drainedGpuCount = if (useNativeCompletionCallback) {
                gpuCompletionTracker.drainCompletedGpuExecutionsNanos(
                    nowNanos = submitEndNs,
                    outDurationsNanos = drainedGpuDurationsScratch,
                )
            } else {
                0
            }
            if ((!firstFrameGate.hasCompleted || regionFirstFrameGate.isArmed) && !useNativeCompletionCallback) {
                val _ = mainHandler.post(firstFrameCompletedRunnable)
            }
            if (cubemapRenderedThisFrame) {
                cubemapCapture.markFrameRendered(frameCubemapToken)
            }
            val gpuFallenBehindBeforeMirror = renderer.hasGpuFallenBehind()
            if (cubemapPoseOverride == null &&
                activeTouchController?.isPointerGestureActive != true &&
                !beginFrameBackoff.shouldDeferOptionalWork(gpuFallenBehind = gpuFallenBehindBeforeMirror)
            ) {
                val _ = drainSecondaryMaterialWarmupsOnIdleFrame(gpuFallenBehind = gpuFallenBehindBeforeMirror)
            }
            var secondaryMirrorSwapPhaseNs = 0L
            if (!externalDisplayOnlyMode &&
                extSc != null &&
                isExternalSurfaceReady() &&
                cubemapPoseOverride == null &&
                !effectiveStereoActive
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
                    // Account secondary endFrame wall time in swap wait, never in native samples.
                    frameSwapPhaseNs += secondaryMirrorSwapPhaseNs
                }
            }
            val gpuFallenBehindNow = gpuFallenBehindBeforeMirror ||
                (secondaryMirrorSwapPhaseNs > 0L && renderer.hasGpuFallenBehind())
            val freshTelemetryGpuDurationNanos = resolveFilamentMeasuredGpuDurationNanos(
                useNativeCompletionCallback = useNativeCompletionCallback,
                drainedGpuCount = drainedGpuCount,
                drainedGpuDurationsScratch = drainedGpuDurationsScratch,
                swapPhaseNanos = frameSwapPhaseNs,
            )
            val pacingGpuDurationNanos = resolveFilamentPacingGpuDurationNanos(
                useNativeCompletionCallback = useNativeCompletionCallback,
                drainedGpuCount = drainedGpuCount,
                freshGpuDurationNanos = freshTelemetryGpuDurationNanos,
                latestNativeGpuDurationNanos = { gpuCompletionTracker.latestGpuExecutionNanos(submitEndNs) },
            )
            dispatchPostFrameVideoRecorder(
                displayWidth = viewportWidth,
                displayHeight = viewportHeight,
                displayAspect = aspect,
                frameTimeNanos = frameTimeNanos,
                effectiveStereoActive = effectiveStereoActive,
            )
            val aspectSnapshotReq = deferredAspectSnapshotRequest
            val aspectSnapshotPrepared = deferredAspectSnapshotPrepared
            if (aspectSnapshotReq != null && aspectSnapshotPrepared != null) {
                executeIsolatedAspectOffscreenHiResSnapshotPass(
                    request = aspectSnapshotReq,
                    liveWidth = viewportWidth,
                    liveHeight = viewportHeight,
                    liveAspect = aspect,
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
                explicitGpuFallenBehind = gpuFallenBehindNow,
                targetFps = decision.targetFps,
                displayRefreshHz = decision.displayRefreshHz,
                swapInterval = decision.vsyncInterval.coerceAtLeast(1),
                gpuExecutionNanos = pacingGpuDurationNanos,
                swapWaitNanos = primarySwapPhaseNs,
                telemetryGpuExecutionNanos = freshTelemetryGpuDurationNanos,
                freshGpuExecutionNanos = freshTelemetryGpuDurationNanos,
                isSoftwareGlRenderer = isSoftwareGlRenderer,
                gpuTimingMode = resolveFilamentGpuTimingMode(useNativeCompletionCallback, isSoftwareGlRenderer),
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
        }
    }

    private fun handleSkippedBeginFrame(
        workStartNs: Long,
        capturingCubemap: Boolean,
        decision: VSyncDecision,
    ) {
        with(host) {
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
                isSoftwareGlRenderer = isSoftwareGlRenderer,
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
    }
    internal fun recordRenderedFrameTelemetry(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
        drainedGpuDurationsNanos: LongArray? = null,
        drainedGpuDurationCount: Int = 0,
    ) {
        with(host) {
            val gpuMem = computeGpuMemoryBreakdown()
            val drawLoad = computeTotalFrameDrawLoad()
            PostFrameGovernorReconciliation.recordRenderedTelemetry(
                frameTelemetry = frameTelemetry,
                frameResult = frameResult,
                syncNanos = frameSyncPhaseNs,
                avatarSkinNanos = frameAvatarSkinPhaseNs,
                uiNanos = frameUiPhaseNs,
                swapNanos = frameSwapPhaseNs,
                drawCalls = drawLoad.mainPassDrawCalls,
                triangleCount = drawLoad.mainPassTriangleCount,
                textureBytes = gpuMem.textureBytes,
                geometryBytes = gpuMem.geometryBytes,
                shadowBufferBytes = gpuMem.passBufferBytes,
                gpuWaitNanos = frameResult.measuredGpuDurationNanos,
                drainedGpuDurationsNanos = drainedGpuDurationsNanos,
                drainedGpuDurationCount = drainedGpuDurationCount,
                offscreenDrawCalls = drawLoad.offscreenDrawCalls,
                offscreenTriangleCount = drawLoad.offscreenTriangleCount,
            )
        }
    }

    private fun recordSkippedFrameTelemetry(targetFps: Float, skippedWorkNanos: Long) {
        with(host) {
            PostFrameGovernorReconciliation.recordSkippedTelemetry(frameTelemetry, targetFps, skippedWorkNanos)
        }
    }

    internal fun recordSkippedFrameTelemetryInternal(targetFps: Float, skippedWorkNanos: Long) = recordSkippedFrameTelemetry(targetFps, skippedWorkNanos)
}
