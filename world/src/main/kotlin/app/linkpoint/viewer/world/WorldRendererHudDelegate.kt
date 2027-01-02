package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.util.Log
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import com.google.android.filament.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class WorldRendererHudDelegate(
    private val host: WorldRenderer,
) {
    /**
     * Returns true when this device, OS version (API 34+), power mode, and Filament GPU backend
     * support on-demand offscreen `RGBA16F` linear HDR snapshot capture.
     */
    fun isHdrSnapshotEligible(
        batterySaverActive: Boolean,
        thermalProtectionActive: Boolean,
    ): Boolean = with(host) {
        isHdrSnapshotRenderStateEligible(
            deviceTier = deviceTier,
            batterySaverActive = batterySaverActive || effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive || appliedThermalTier == ThermalHeadroomTier.THROTTLED,
            started = started,
            destroyed = destroyed,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            stereoPreviewEnabled = stereoPreviewEnabled,
            cubemapCaptureActive = cubemapPoseOverride != null,
            externalDisplayOnlyMode = externalDisplayOnlyMode,
            externalViewportWidth = externalViewportWidth,
            externalViewportHeight = externalViewportHeight,
        ) && isRgba16fColorAttachmentSupported()
    }

    private fun isRgba16fColorAttachmentSupported(): Boolean {
        with(host) {
            cachedRgba16fRenderable?.let { return it }
            val supported = runCatching {
                Texture.isTextureFormatSupported(engine, Texture.InternalFormat.RGBA16F) &&
                    Texture.isTextureFormatMipmappable(engine, Texture.InternalFormat.RGBA16F)
            }.getOrDefault(false)
            cachedRgba16fRenderable = supported
            return supported
        }
    }

    /**
     * Queue a one-shot offscreen linear `RGBA16F` Filament render pass on the next frame and
     * asynchronously read back the half-float pixels via `Renderer.readPixels`.
     *
     * Releases all temporary GPU textures, `RenderTarget`, and native readback buffers on both
     * completion and cancellation. Returns `null` when ineligible or timed out so callers fall
     * back cleanly to the standard SDR `PixelCopy` path.
     */
    suspend fun captureHdrLinearFrame(
        maxEdgePx: Int,
        timeoutMs: Long,
    ): HdrLinearFrame? {
        with(host) {
            if (!isHdrSnapshotEligible(effectiveBatterySaver, appliedThermalTier == ThermalHeadroomTier.THROTTLED)) return null
            val clampedMaxEdge = maxEdgePx.coerceIn(64, 2048)
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<HdrLinearFrame?> { cont ->
                    val request = PendingHdrCaptureRequest(
                        maxEdgePx = clampedMaxEdge,
                        onComplete = { frame ->
                            if (cont.isActive) cont.resume(frame)
                        },
                    )
                    val previous = pendingHdrCapture.getAndSet(request)
                    if (previous != null) {
                        previous.cancelled.set(true)
                        previous.finish(null)
                    }
                    cont.invokeOnCancellation {
                        request.cancelled.set(true)
                        val _ = pendingHdrCapture.compareAndSet(request, null)
                    }
                }
            }
        }
    }

    fun executeOffscreenHdrCapturePass(
        request: PendingHdrCaptureRequest,
        srcW: Int,
        srcH: Int,
    ) {
        with(host) {
            if (
                request.cancelled.get() ||
                destroyed ||
                teardownAbandoned ||
                !isHdrSnapshotEligible(effectiveBatterySaver, appliedThermalTier == ThermalHeadroomTier.THROTTLED)
            ) {
                request.finish(null)
                return
            }
            if (srcW <= 0 || srcH <= 0) {
                request.finish(null)
                return
            }
            val longest = maxOf(srcW, srcH)
            val (capW, capH) = if (longest > request.maxEdgePx) {
                val scale = request.maxEdgePx.toDouble() / longest.toDouble()
                (srcW * scale).roundToInt().coerceAtLeast(1) to (srcH * scale).roundToInt().coerceAtLeast(1)
            } else {
                srcW to srcH
            }

            var colorTex: Texture? = null
            var depthTex: Texture? = null
            var hdrTarget: RenderTarget? = null
            var hdrView: View? = null
            var resources: HdrCaptureGpuResources? = null
            var submitted = false

            try {
                val builtColor = Texture.Builder()
                    .width(capW)
                    .height(capH)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.RGBA16F)
                    .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.BLIT_SRC)
                    .build(engine)
                colorTex = builtColor
                val builtDepth = Texture.Builder()
                    .width(capW)
                    .height(capH)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.DEPTH24)
                    .usage(Texture.Usage.DEPTH_ATTACHMENT)
                    .build(engine)
                depthTex = builtDepth
                val builtTarget = RenderTarget.Builder()
                    .texture(RenderTarget.AttachmentPoint.COLOR0, builtColor)
                    .texture(RenderTarget.AttachmentPoint.DEPTH, builtDepth)
                    .build(engine)
                hdrTarget = builtTarget

                // Render active camera view through a dedicated linear HDR View (post-processing
                // disabled so Filament writes scene-referred radiance > 1.0 directly into RGBA16F
                // without mutating the main viewport View).
                val builtView = engine.createView().apply {
                    scene = host.scene
                    camera = host.camera
                    renderTarget = builtTarget
                    viewport = Viewport(0, 0, capW, capH)
                    isPostProcessingEnabled = false
                    blendMode = if (arCoreSessionActive) View.BlendMode.TRANSLUCENT else View.BlendMode.OPAQUE
                    isShadowingEnabled = view.isShadowingEnabled
                    shadowType = view.shadowType
                    fogOptions = view.fogOptions
                    antiAliasing = View.AntiAliasing.NONE
                    isScreenSpaceRefractionEnabled = false
                    dithering = View.Dithering.NONE
                    dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
                        enabled = false
                    }
                    setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, visionSphereOverlay.isActive)
                    setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
                }
                hdrView = builtView

                val gpuResources = HdrCaptureGpuResources(builtColor, builtDepth, builtTarget, builtView)
                resources = gpuResources

                if (arCoreSessionActive) {
                    arCoreSceneLayer?.renderCameraBackground(renderer, capW, capH, target = builtTarget)
                }
                renderer.render(builtView)

                val byteCount = capW * capH * 8
                val allocatedBuffer = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
                var directBuffer: ByteBuffer? = allocatedBuffer
                val exposureEv = appliedCinematicGrade?.exposureEv ?: 0f
                inFlightHdrResources.track(gpuResources)

                renderer.readRenderTargetPixels(
                    renderTarget = builtTarget,
                    xOffset = 0,
                    yOffset = 0,
                    width = capW,
                    height = capH,
                    buffer = allocatedBuffer,
                    format = Texture.Format.RGBA,
                    type = Texture.Type.HALF,
                    callbackExecutor = { runnable -> val _ = mainHandler.post(runnable) },
                ) {
                    finishHdrReadbackCallback(
                        cancelled = request.cancelled.get(),
                        destroyed = destroyed,
                        teardownAbandoned = { teardownAbandoned },
                        hasBuffer = directBuffer != null,
                        readFrame = {
                            val buf = directBuffer ?: return@finishHdrReadbackCallback null
                            val copy = ByteArray(byteCount)
                            buf.rewind()
                            buf.get(copy)
                            HdrLinearFrame(
                                halfFloatRgba = copy,
                                width = capW,
                                height = capH,
                                exposureEv = exposureEv,
                                isBottomUp = true,
                            )
                        },
                        finishRequest = request::finish,
                        clearBuffer = { directBuffer = null },
                        tracker = inFlightHdrResources,
                        handle = gpuResources,
                        releaseNative = { it.release(engine, textureDestroyer) },
                    )
                }
                submitted = true
            } catch (_: Exception) {
                request.finish(null)
            } finally {
                if (!submitted) {
                    val res = resources
                    if (res != null) {
                        inFlightHdrResources.finishHandle(res, teardownAbandoned) {
                            it.release(engine, textureDestroyer)
                        }
                    } else if (!teardownAbandoned) {
                        hdrView?.let { val _ = runCatching { engine.destroyView(it) } }
                        hdrTarget?.let { val _ = runCatching { engine.destroyRenderTarget(it) } }
                        colorTex?.let { textureDestroyer.enqueue(it) }
                        depthTex?.let { textureDestroyer.enqueue(it) }
                    }
                    request.finish(null)
                }
            }
        }
    }

    /**
     * Returns true when this Filament renderer can execute an on-demand offscreen high-resolution
     * `RenderTarget` snapshot pass.
     */
    fun isOffscreenSnapshotEligible(
        batterySaverActive: Boolean = false,
        thermalProtectionActive: Boolean = false,
    ): Boolean = with(host) {
        OffscreenHiResSnapshotPolicy.isRenderStateEligible(
            started = started,
            destroyed = destroyed,
            teardownAbandoned = teardownAbandoned,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            stereoPreviewEnabled = stereoPreviewEnabled,
            cubemapCaptureActive = cubemapPoseOverride != null,
            externalDisplayOnlyMode = externalDisplayOnlyMode,
            externalViewportWidth = externalViewportWidth,
            externalViewportHeight = externalViewportHeight,
            isSoftwareGlRenderer = isSoftwareGlRenderer,
            deviceTier = deviceTier,
            batterySaverActive = batterySaverActive || effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive || appliedThermalTier == ThermalHeadroomTier.THROTTLED,
        )
    }

    /**
     * Resolve the maximum safe offscreen snapshot edge dimension in pixels from the GPU's
     * `GL_MAX_TEXTURE_SIZE` and this device's RAM/tier ceiling.
     */
    fun resolveMaxOffscreenSnapshotDimensionPx(): Int = with(host) {
        OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
            gpuMaxTextureSizePx = RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false),
            deviceTier = deviceTier,
            totalPhysicalRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
            isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
        )
    }

    /**
     * Queue a one-shot offscreen Filament render pass at `[width] x [height]` on the next frame
     * and asynchronously read back RGBA8 pixels off the Android UI thread via `Renderer.readPixels`.
     *
     * Releases all temporary GPU textures, `RenderTarget`, `View`, `Camera`, and native readback
     * buffers immediately after readback finishes (or on cancellation/error). Returns `null` when
     * ineligible, timed out, or allocation fails so callers fall back cleanly to `PixelCopy`.
     */
    suspend fun captureOffscreenSnapshotBitmap(
        width: Int,
        height: Int,
        preferredColorSpace: ColorSpace? = null,
        timeoutMs: Long = 5_000L,
    ): Bitmap? {
        with(host) {
            if (!isOffscreenSnapshotEligible()) return null
            val maxDim = resolveMaxOffscreenSnapshotDimensionPx()
            val (clampedW, clampedH, _) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
                requestedWidth = width,
                requestedHeight = height,
                maxDimensionPx = maxDim,
            )
            if (clampedW <= 0 || clampedH <= 0) return null
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    val request = PendingHiResSnapshotRequest(
                        width = clampedW,
                        height = clampedH,
                        preferredColorSpace = preferredColorSpace,
                        onComplete = { bitmap ->
                            if (cont.isActive) {
                                cont.resume(bitmap) { _, _, _ ->
                                    if (bitmap != null && !bitmap.isRecycled) {
                                        bitmap.recycle()
                                    }
                                }
                            } else if (bitmap != null && !bitmap.isRecycled) {
                                bitmap.recycle()
                            }
                        },
                    )
                    val previous = pendingHiResSnapshotCapture.getAndSet(request)
                    if (previous != null) {
                        previous.cancelled.set(true)
                        previous.finish(null)
                    }
                    cont.invokeOnCancellation {
                        request.cancelled.set(true)
                        val _ = pendingHiResSnapshotCapture.compareAndSet(request, null)
                    }
                }
            }
        }
    }

    /**
     * Returns `true` when [request] will render at an aspect ratio differing from
     * `[liveWidth] x [liveHeight]` beyond [OffscreenHiResSnapshotPolicy.ASPECT_MISMATCH_TOLERANCE]
     * and therefore must execute in an isolated headless `beginFrame`/`endFrame` window so
     * snapshot-aspect offscreen pass refreshes never corrupt live-view draw calls.
     */
    fun needsIsolatedAspectSnapshotRefresh(
        request: PendingHiResSnapshotRequest,
        liveWidth: Int,
        liveHeight: Int,
    ): Boolean = with(host) {
        if (request.cancelled.get() || destroyed || teardownAbandoned || !isOffscreenSnapshotEligible()) {
            return false
        }
        val maxDim = resolveMaxOffscreenSnapshotDimensionPx()
        val (capW, capH, _) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
            requestedWidth = request.width,
            requestedHeight = request.height,
            maxDimensionPx = maxDim,
        )
        OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
            liveViewportWidth = liveWidth,
            liveViewportHeight = liveHeight,
            snapshotWidth = capW,
            snapshotHeight = capH,
            arCoreCustomProjectionActive = arCoreSessionActive && arCoreCustomProjection != null,
        )
    }

    /**
     * Executes an aspect-mismatched offscreen hi-res snapshot in a dedicated headless-swapchain
     * `renderer.beginFrame`..`renderer.endFrame` window after the live frame finishes, refreshing
     * active offscreen passes and god-ray uniforms for `capW / capH` and unconditionally restoring
     * live camera projection, god-ray uniforms, offscreen target dimensions, and cache validity
     * flags in `finally`.
     */
    fun executeIsolatedAspectOffscreenHiResSnapshotPass(
        request: PendingHiResSnapshotRequest,
        liveWidth: Int,
        liveHeight: Int,
        liveAspect: Double,
        prepared: PreparedOffscreenFrame,
        frameTimeNanos: Long,
    ) {
        with(host) {
            if (
                request.cancelled.get() ||
                destroyed ||
                teardownAbandoned ||
                !isOffscreenSnapshotEligible()
            ) {
                request.finish(null)
                return
            }
            val maxDim = resolveMaxOffscreenSnapshotDimensionPx()
            val (capW, capH, _) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
                requestedWidth = request.width,
                requestedHeight = request.height,
                maxDimensionPx = maxDim,
            )
            if (capW <= 0 || capH <= 0) {
                request.finish(null)
                return
            }
            val hsc = swapChainCoordinator.ensureHeadlessSwapChain {
                runCatching { engine.createSwapChain(1, 1, 0L) }.getOrNull()
            }
            if (hsc == null) {
                request.finish(null)
                return
            }
            if (!renderer.beginFrame(hsc, frameTimeNanos)) {
                if (request.cancelled.get() || !pendingHiResSnapshotCapture.compareAndSet(null, request)) {
                    request.finish(null)
                }
                return
            }
            val snapshotAspect = capW.toDouble() / capH.toDouble()
            try {
                OffscreenSnapshotAspectRefreshScope.execute(
                    refreshForSnapshotAspect = true,
                    applySnapshotCameraProjection = {
                        camera.setProjection(
                            fovDegrees.toDouble(),
                            snapshotAspect,
                            CAMERA_NEAR.toDouble(),
                            CAMERA_FAR.toDouble(),
                            Camera.Fov.VERTICAL,
                        )
                    },
                    applySnapshotAuroraUniforms = {
                        val _ = applyAuroraAndGodRaysForAspect(
                            aspectRatio = snapshotAspect,
                            powerPolicy = prepared.powerPolicy,
                        )
                    },
                    refreshSnapshotOffscreenPasses = {
                        frameLoopDelegate.refreshOffscreenPassesForSnapshotAspect(
                            renderer = renderer,
                            snapshotWidth = capW,
                            snapshotHeight = capH,
                            snapshotAspect = snapshotAspect,
                            prepared = prepared,
                        )
                    },
                    renderSnapshotView = {
                        executeOffscreenHiResSnapshotPass(request)
                    },
                    endSnapshotFrame = {
                        renderer.endFrame()
                    },
                    restoreLiveCameraProjection = {
                        val customProjection = arCoreCustomProjection
                        if (arCoreSessionActive && customProjection != null) {
                            camera.setCustomProjection(
                                customProjection,
                                CAMERA_NEAR.toDouble(),
                                CAMERA_FAR.toDouble(),
                            )
                        } else if (liveAspect.isFinite() && liveAspect > 0.0) {
                            camera.setProjection(
                                fovDegrees.toDouble(),
                                liveAspect,
                                CAMERA_NEAR.toDouble(),
                                CAMERA_FAR.toDouble(),
                                Camera.Fov.VERTICAL,
                            )
                        }
                        lastAppliedFov = -1.0
                    },
                    restoreLiveAuroraUniforms = {
                        if (liveAspect.isFinite() && liveAspect > 0.0) {
                            val _ = applyAuroraAndGodRaysForAspect(
                                aspectRatio = liveAspect,
                                powerPolicy = prepared.powerPolicy,
                            )
                        }
                    },
                    restoreLiveOffscreenTargetsAndInvalidateCaches = {
                        frameLoopDelegate.restoreLiveOffscreenPassesAfterSnapshot(
                            liveWidth = liveWidth,
                            liveHeight = liveHeight,
                        )
                    },
                )
            } catch (_: Throwable) {
                request.finish(null)
            }
        }
    }

    fun executeOffscreenHiResSnapshotPass(
        request: PendingHiResSnapshotRequest,
    ) {
        with(host) {
            if (
                request.cancelled.get() ||
                destroyed ||
                teardownAbandoned ||
                !isOffscreenSnapshotEligible()
            ) {
                request.finish(null)
                return
            }
            val maxDim = resolveMaxOffscreenSnapshotDimensionPx()
            val (capW, capH, _) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
                requestedWidth = request.width,
                requestedHeight = request.height,
                maxDimensionPx = maxDim,
            )
            if (capW <= 0 || capH <= 0) {
                request.finish(null)
                return
            }

            var colorTex: Texture? = null
            var depthTex: Texture? = null
            var target: RenderTarget? = null
            var offscreenView: View? = null
            var offscreenCameraEntity = 0
            var resources: OffscreenSnapshotGpuResources? = null
            var submitted = false

            try {
                val builtColor = Texture.Builder()
                    .width(capW)
                    .height(capH)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.RGBA8)
                    .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.BLIT_SRC)
                    .build(engine)
                colorTex = builtColor
                val builtDepth = Texture.Builder()
                    .width(capW)
                    .height(capH)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.DEPTH24)
                    .usage(Texture.Usage.DEPTH_ATTACHMENT)
                    .build(engine)
                depthTex = builtDepth
                val builtTarget = RenderTarget.Builder()
                    .texture(RenderTarget.AttachmentPoint.COLOR0, builtColor)
                    .texture(RenderTarget.AttachmentPoint.DEPTH, builtDepth)
                    .build(engine)
                target = builtTarget

                offscreenCameraEntity = EntityManager.get().create()
                val offscreenCamera = engine.createCamera(offscreenCameraEntity)
                val modelMatrix = DoubleArray(16)
                val _ = host.camera.getModelMatrix(modelMatrix)
                offscreenCamera.setModelMatrix(modelMatrix)
                offscreenCamera.setExposure(
                    host.camera.aperture,
                    host.camera.shutterSpeed,
                    host.camera.sensitivity,
                )
                val stripHeavyPostFx = OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                    width = capW,
                    height = capH,
                    deviceTier = deviceTier,
                    totalPhysicalRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
                    isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
                )
                val focusDistanceMeters = OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                    dofEnabled = !stripHeavyPostFx && view.depthOfFieldOptions.enabled,
                    appliedFocusDistanceMeters = host.appliedDofFocusDistanceMeters,
                )
                if (focusDistanceMeters != null) {
                    offscreenCamera.setFocusDistance(focusDistanceMeters)
                }
                val customProjection = arCoreCustomProjection
                if (arCoreSessionActive && customProjection != null) {
                    offscreenCamera.setCustomProjection(
                        customProjection,
                        CAMERA_NEAR.toDouble(),
                        CAMERA_FAR.toDouble(),
                    )
                } else {
                    offscreenCamera.setProjection(
                        fovDegrees.toDouble(),
                        capW.toDouble() / capH.toDouble(),
                        CAMERA_NEAR.toDouble(),
                        CAMERA_FAR.toDouble(),
                        Camera.Fov.VERTICAL,
                    )
                }

                val builtView = engine.createView().apply {
                    scene = host.scene
                    camera = offscreenCamera
                    renderTarget = builtTarget
                    viewport = Viewport(0, 0, capW, capH)
                    setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
                    setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, screenOverlayLayerEnabled)
                    setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
                    isPostProcessingEnabled = view.isPostProcessingEnabled
                    isShadowingEnabled = view.isShadowingEnabled
                    shadowType = view.shadowType
                    softShadowOptions = view.softShadowOptions
                    fogOptions = view.fogOptions
                    bloomOptions = if (stripHeavyPostFx) {
                        View.BloomOptions().apply { enabled = false }
                    } else {
                        view.bloomOptions
                    }
                    depthOfFieldOptions = if (stripHeavyPostFx) {
                        View.DepthOfFieldOptions().apply { enabled = false }
                    } else {
                        view.depthOfFieldOptions
                    }
                    vignetteOptions = view.vignetteOptions
                    colorGrading = view.colorGrading
                    dithering = view.dithering
                    blendMode = if (arCoreSessionActive) View.BlendMode.TRANSLUCENT else view.blendMode
                    renderQuality = view.renderQuality
                    isScreenSpaceRefractionEnabled = view.isScreenSpaceRefractionEnabled
                    // Single-frame offscreen render has no prior temporal history; disable TAA and
                    // keep FXAA anti-aliasing active for sharp edges.
                    temporalAntiAliasingOptions = View.TemporalAntiAliasingOptions().apply {
                        enabled = false
                    }
                    antiAliasing = if (view.antiAliasing == View.AntiAliasing.NONE && view.temporalAntiAliasingOptions.enabled) {
                        View.AntiAliasing.FXAA
                    } else {
                        view.antiAliasing
                    }
                    multiSampleAntiAliasingOptions = if (stripHeavyPostFx) {
                        View.MultiSampleAntiAliasingOptions().apply { enabled = false }
                    } else {
                        view.multiSampleAntiAliasingOptions
                    }
                    ambientOcclusionOptions = if (stripHeavyPostFx) {
                        View.AmbientOcclusionOptions().apply { enabled = false }
                    } else {
                        view.ambientOcclusionOptions
                    }
                    screenSpaceReflectionsOptions = if (stripHeavyPostFx) {
                        View.ScreenSpaceReflectionsOptions().apply { enabled = false }
                    } else {
                        view.screenSpaceReflectionsOptions
                    }
                    guardBandOptions = view.guardBandOptions
                    dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
                        enabled = false
                    }
                }
                offscreenView = builtView

                val gpuResources = OffscreenSnapshotGpuResources(
                    colorTexture = builtColor,
                    depthTexture = builtDepth,
                    renderTarget = builtTarget,
                    offscreenView = builtView,
                    cameraEntity = offscreenCameraEntity,
                )
                resources = gpuResources

                val byteCountLong = capW.toLong() * capH.toLong() * 4L
                if (byteCountLong <= 0L || byteCountLong > Int.MAX_VALUE.toLong()) {
                    return
                }
                val byteCount = byteCountLong.toInt()
                val allocatedBuffer = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
                var directBuffer: ByteBuffer? = allocatedBuffer

                if (arCoreSessionActive) {
                    arCoreSceneLayer?.renderCameraBackground(renderer, capW, capH, target = builtTarget)
                }
                renderer.render(builtView)

                inFlightOffscreenSnapshotResources.track(gpuResources)
                val backgroundExecutor = Dispatchers.Default.asExecutor()
                renderer.readRenderTargetPixels(
                    renderTarget = builtTarget,
                    xOffset = 0,
                    yOffset = 0,
                    width = capW,
                    height = capH,
                    buffer = allocatedBuffer,
                    format = Texture.Format.RGBA,
                    type = Texture.Type.UBYTE,
                    callbackExecutor = backgroundExecutor,
                ) {
                    finishOffscreenSnapshotReadbackCallback(
                        cancelled = request.cancelled.get(),
                        destroyed = destroyed,
                        teardownAbandoned = { teardownAbandoned },
                        hasBuffer = directBuffer != null,
                        decodeBitmap = {
                            val buf = directBuffer ?: return@finishOffscreenSnapshotReadbackCallback null
                            directBuffer = null
                            buf.rewind()
                            OffscreenHiResSnapshotPolicy.decodeRgba8BufferToBitmap(
                                rgbaBuffer = buf,
                                width = capW,
                                height = capH,
                                preferredColorSpace = request.preferredColorSpace,
                                isBottomUp = true,
                            )
                        },
                        finishRequest = request::finish,
                        clearBuffer = { directBuffer = null },
                        tracker = inFlightOffscreenSnapshotResources,
                        handle = gpuResources,
                        scheduleNativeCleanup = { cleanup ->
                            val _ = mainHandler.post(cleanup)
                        },
                        releaseNative = { it.release(engine, textureDestroyer) },
                    )
                }
                submitted = true
            } catch (oom: OutOfMemoryError) {
                val _ = runCatching {
                    Log.e(
                        "OffscreenHiResSnapshot",
                        "Out of memory preparing offscreen ${capW}x$capH snapshot readback; falling back to PixelCopy",
                        oom,
                    )
                }
                request.finish(null)
            } catch (_: Throwable) {
                request.finish(null)
            } finally {
                if (!submitted) {
                    val res = resources
                    if (res != null) {
                        inFlightOffscreenSnapshotResources.finishHandle(res, teardownAbandoned) {
                            it.release(engine, textureDestroyer)
                        }
                    } else if (!teardownAbandoned) {
                        offscreenView?.let { v ->
                            val _ = runCatching {
                                v.colorGrading = null
                                v.scene = null
                                v.camera = null
                                v.renderTarget = null
                                engine.destroyView(v)
                            }
                        }
                        target?.let { val _ = runCatching { engine.destroyRenderTarget(it) } }
                        if (offscreenCameraEntity != 0) {
                            val _ = runCatching { engine.destroyCameraComponent(offscreenCameraEntity) }
                            val _ = runCatching { EntityManager.get().destroy(offscreenCameraEntity) }
                        }
                        colorTex?.let { textureDestroyer.enqueue(it) }
                        depthTex?.let { textureDestroyer.enqueue(it) }
                    }
                    request.finish(null)
                }
            }
        }
    }

    fun effectiveDrawDistanceMeters(): Float = with(host) {
        WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
            userDrawDistanceMeters = drawDistanceMeters,
            drawDistanceScale = currentBudget.drawDistanceScale,
            deviceTier = deviceTier,
        )
    }

    fun effectiveMaxDrawnObjects(): Int = with(host) {
        WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
            userMaxDrawnObjects = maxDrawnObjects,
            drawnObjectsScale = currentBudget.drawnObjectsScale,
            deviceTier = deviceTier,
        )
    }

    fun effectiveMaxAvatarComplexity(): Int = with(host) {
        WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
            userMaxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
            avatarComplexityScale = currentBudget.avatarComplexityScale,
            deviceTier = deviceTier,
        )
    }

    fun currentGraphicsQualitySnapshot(): GraphicsQualitySnapshot = with(host) {
        GraphicsQualitySnapshot(
            drawDistanceMeters = drawDistanceMeters,
            maxDrawnObjects = maxDrawnObjects,
            lodFactor = lodFactor,
            dynamicResolutionEnabled = dynamicResolutionEnabled,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            glowOn = glowOn,
            bounceLightLevel = bounceLightLevel,
            adaptiveExposure = adaptiveExposureEnabled,
            dynamicSkyIbl = dynamicSkyIbl,
            gpuSkinningEnabled = gpuSkinningEnabled,
            vramBudgetMb = lastResolvedBudget.vramBudgetMb,
            maxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
            antiAliasingMode = antiAliasingMode,
            ssaoQuality = ssaoQuality,
            ssrEnabled = ssrEnabled,
            maxTextureDimension = textureFetcherRef.maxDimension.takeIf { it > 0 }
                ?: WorldRenderOptimization.DEFAULT_MAX_TEXTURE_DIMENSION,
            avatarPhysicsDetail = avatarRenderer.avatarPhysicsDetail,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            basePresetLevel = basePresetLevel,
            anisotropyLevel = anisotropyLevel,
            terrainTriplanarEnabled = terrainTriplanarEnabled,
            volumetricCloudsEnabled = volumetricCloudsEnabled,
            softShadowPcssEnabled = softShadowPcssEnabled,
            effectsBudgetTier = effectsBudgetTier,
        )
    }

    fun resolveEffectsBudget(): ResolvedEffectsBudget = with(host) {
        SharedEffectsBudgetResolver.resolve(
            preset = currentGraphicsPreset(),
            deviceTier = deviceTier,
            drawDistanceMeters = drawDistanceMeters,
            governorBudget = currentBudget,
            batterySaverEnabled = effectiveBatterySaver,
            thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
            lightFarClipMeters = LIGHT_FAR_CLIP,
            effectsBudgetTier = effectsBudgetTier,
            userMaxLocalLights = maxLocalLights,
        )
    }

    fun isEffectiveStereoPreviewActive(width: Int = host.viewportWidth): Boolean = with(host) {
        shouldAllowStereoPreviewForRenderer(
            stereoPreviewEnabled = stereoPreviewEnabled,
            viewportWidth = width,
            deviceTier = deviceTier,
            effectiveBatterySaver = effectiveBatterySaver,
            appliedThermalTier = appliedThermalTier,
            powerStateThermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
            budgetTier = currentBudget.tier,
        )
    }

    fun currentPowerLoadPolicy(): FilamentPowerLoadPolicy {
        with(host) {
            val powerState = displayPowerMonitor.telemetry.value.powerState
            val thermalThrottling = powerState.thermalThrottling ||
                appliedThermalTier == ThermalHeadroomTier.THROTTLED
            val thermalPreThrottle = !thermalThrottling &&
                appliedThermalTier == ThermalHeadroomTier.PRE_THROTTLE
            return currentBudget.toFilamentPowerLoadPolicy(
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = thermalThrottling,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalPreThrottle = thermalPreThrottle,
            )
        }
    }

    fun releaseRefractionTargets() {
        with(host) {
            if (!isLitRefractionAllowed()) {
                splitTransmissionThicknessPackCache.clear()
                if (splitTransmissionThicknessGpuCacheLazy.isInitialized() &&
                    splitTransmissionThicknessGpuCache.size > 0
                ) {
                    splitTransmissionThicknessGpuCache.clear()
                }
            }
            if (!refractionPass.isReady && refractionPassLeft?.isReady != true && refractionPassRight?.isReady != true) {
                return
            }
            bindWaterRefractionMap(null)
            val boundParticleDepth = activeParticleSceneDepthTexture
            if (boundParticleDepth != null &&
                (
                    boundParticleDepth === refractionPass.depthTexture ||
                        boundParticleDepth === refractionPassLeft?.depthTexture ||
                        boundParticleDepth === refractionPassRight?.depthTexture
                    )
            ) {
                bindParticleSceneDepthMap(null)
            }
            if (environmentRenderer.isGodRaysSceneDepthBoundTo(refractionPass.depthTexture)) {
                bindGodRaysSceneDepthMap(null)
            }
            if (godRaysPass.isSceneDepthBoundTo(refractionPass.depthTexture)) {
                godRaysPass.unbindSceneDepth()
            }
            refractionPass.releaseTarget()
            refractionPassLeft?.releaseTarget()
            refractionPassRight?.releaseTarget()
            monoRefractionTargetValid = false
            monoRefractionLastPose = null
            monoRefractionFramesSinceRedraw = 0
            leftRefractionTargetValid = false
            leftRefractionWasActive = false
            leftRefractionLastPose = null
            leftRefractionFramesSinceRedraw = 0
            rightRefractionTargetValid = false
            rightRefractionWasActive = false
            rightRefractionLastPose = null
            rightRefractionFramesSinceRedraw = 0
            refractionPassActiveNow = false
        }
    }

    fun releaseStereoRefractionTargets() {
        with(host) {
            val left = refractionPassLeft
            val right = refractionPassRight
            StereoRefractionPassScope.releaseStereoTargets(
                leftReady = left?.isReady == true,
                rightReady = right?.isReady == true,
                unbindStereoTextures = {
                    bindWaterRefractionMap(null)
                    val boundParticleDepth = activeParticleSceneDepthTexture
                    if (boundParticleDepth != null &&
                        (
                            boundParticleDepth === left?.depthTexture ||
                                boundParticleDepth === right?.depthTexture
                            )
                    ) {
                        bindParticleSceneDepthMap(null)
                    }
                },
                releaseLeft = { left?.releaseTarget() },
                releaseRight = { right?.releaseTarget() },
                resetState = {
                    leftRefractionTargetValid = false
                    leftRefractionWasActive = false
                    leftRefractionLastPose = null
                    leftRefractionFramesSinceRedraw = 0
                    rightRefractionTargetValid = false
                    rightRefractionWasActive = false
                    rightRefractionLastPose = null
                    rightRefractionFramesSinceRedraw = 0
                },
            )
        }
    }

    fun releaseSceneDepthTarget() {
        with(host) {
            val boundParticleDepth = activeParticleSceneDepthTexture
            if (boundParticleDepth != null && boundParticleDepth === sceneDepthPass.depthTexture) {
                bindParticleSceneDepthMap(null)
            }
            if (environmentRenderer.isGodRaysSceneDepthBoundTo(sceneDepthPass.depthTexture)) {
                bindGodRaysSceneDepthMap(null)
            }
            if (godRaysPass.isSceneDepthBoundTo(sceneDepthPass.depthTexture)) {
                godRaysPass.unbindSceneDepth()
            }
            if (visionSphereOverlay.isSceneDepthBoundTo(sceneDepthPass.depthTexture)) {
                visionSphereOverlay.bindSceneDepthMap(null)
            }
            if (sceneDepthPass.isReady) {
                sceneDepthPass.releaseTarget()
            }
            sceneDepthTargetValid = false
            sceneDepthWasActive = false
            sceneDepthLastPose = null
            sceneDepthFramesSinceRedraw = 0
        }
    }

    fun syncDynamicResolution() {
        with(host) {
            if (!dynamicResDirty) return
            dynamicResDirty = false
            val profile = WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = FilamentRenderPolicy.resolveDynamicResolutionEnabled(
                    userEnabled = dynamicResolutionEnabled,
                    filter = renderDebugFilter,
                ),
                drawDistanceMeters = drawDistanceMeters,
                maxDrawnObjects = maxDrawnObjects,
                batterySaverEnabled = effectiveBatterySaver,
                pictureInPictureMode = pictureInPictureMode,
                thermalTier = appliedThermalTier,
                governorMaxScale = currentBudget.dynamicResMaxScale,
                governorMinScale = currentBudget.dynamicResMinScale,
                deviceTier = deviceTier,
                gameMode = displayPowerMonitor.telemetry.value.powerState.gameMode,
                dynamicResolutionSupported = postProcessingSupported,
            )
            val opts = View.DynamicResolutionOptions()
            opts.enabled = profile.enabled
            opts.minScale = profile.minScale
            opts.maxScale = profile.maxScale
            opts.homogeneousScaling = profile.homogeneousScaling
            opts.quality = when (profile.upscalingQuality) {
                FilamentQualityLevel.ULTRA -> View.QualityLevel.ULTRA
                FilamentQualityLevel.HIGH -> View.QualityLevel.HIGH
                FilamentQualityLevel.MEDIUM -> View.QualityLevel.MEDIUM
                FilamentQualityLevel.LOW -> View.QualityLevel.LOW
            }
            opts.sharpness = profile.upscalingSharpness
            view.dynamicResolutionOptions = opts
            environmentDelegate.syncActiveSecondaryViews()
            val spatialUpscalingActive = profile.spatialUpscalingActive
            val minScaleChanged = appliedDynamicResolutionMinScale != profile.minScale
            if (
                appliedDynamicResolutionEnabled != profile.enabled ||
                appliedDynamicResolutionFsrActive != spatialUpscalingActive ||
                minScaleChanged
            ) {
                appliedDynamicResolutionEnabled = profile.enabled
                appliedDynamicResolutionFsrActive = spatialUpscalingActive
                appliedDynamicResolutionMinScale = profile.minScale
                qualityPostDirty = true
                syncGlow()
            }
            stats = stats.copy(
                batterySaverActive = effectiveBatterySaver,
                maxRenderScalePercent = (profile.maxScale * 100f).roundToInt(),
            )
        }
    }

    fun syncVSyncAndDisplayInfo() {
        with(host) {
            val telemetry = displayPowerMonitor.telemetry.value
            val force = vsyncDirty
            vsyncDirty = false
            val previousEffectiveArc = effectiveMaxAvatarComplexity()
            val syncResult = framePacing.syncDisplayTelemetry(
                telemetry = telemetry,
                vsyncMode = vsyncMode,
                // Software OpenGL ES rasterises on the CPU; pacing it at the
                // display refresh saturates the host until unrelated threads
                // stop scheduling (Publish #661/#662 soak wedges, watchdog
                // heartbeat silent). 24 FPS is the existing lowest user cap.
                frameRateCap = if (postProcessingSupported) frameRateCap else FrameRateCap.FPS_24,
                batterySaverEnabled = batterySaverEnabled,
                forceSync = force,
            )
            lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                previousEffectiveCeiling = previousEffectiveArc,
                userMaxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
                avatarComplexityScale = currentBudget.avatarComplexityScale,
                deviceTier = deviceTier,
            ) {
                forceSync = true
            }
            if (syncResult.displayInfoDirty) {
                renderer.displayInfo = Renderer.DisplayInfo(
                    telemetry.refreshRateHz,
                    telemetry.presentationDeadlineNanos,
                    telemetry.appVsyncOffsetNanos,
                )
            }
            if (syncResult.renderScaleDirty) {
                dynamicResDirty = true
                syncDynamicResolution()
            }
            if (syncResult.shadowsDirty) {
                sunShadowsDirty = true
            }
            if (syncResult.postProcessingDirty) {
                syncGlow()
                syncQualityPostOptions()
            }
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = syncResult.workerConcurrencyDirty,
                maxBackgroundWorkers = syncResult.maxBackgroundWorkers,
                powerConstrained = syncResult.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textureFetcherRef,
                thermalTier = syncResult.thermalTier,
                effectiveBatterySaver = syncResult.effectiveBatterySaver,
            )
            if (syncResult.vsyncDirty) {
                val decision = syncResult.decision
                renderer.frameRateOptions = Renderer.FrameRateOptions(
                    decision.headRoomRatio,
                    decision.scaleRate,
                    decision.historySize,
                    decision.vsyncInterval,
                )
                val activeFrameRateSurface = if (externalDisplayOnlyMode && externalSurfaceView?.holder?.surface?.isValid == true) {
                    externalSurfaceView?.holder?.surface
                } else {
                    attachedSurface?.holder?.surface
                }
                if (postProcessingSupported) {
                    applySurfaceFrameRate(activeFrameRateSurface, decision)
                }
                performanceHintController.updateTargetFps(decision.targetFps)
                stats = stats.copy(
                    vsyncStatus = decision.statusBadge,
                    targetFps = decision.targetFps.roundToInt(),
                )
            }
            if (syncResult.preferPowerEfficiencyChanged || syncResult.vsyncDirty) {
                performanceHintController.setPreferPowerEfficiency(syncResult.preferPowerEfficiency)
            }
        }
    }

    private fun applyTransformIfChanged(
        d: Drawn,
        px: Float,
        py: Float,
        pz: Float,
        qx: Float,
        qy: Float,
        qz: Float,
        qw: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ): Boolean {
        with(host) {
            Geometry.transform(px, py, pz, qx, qy, qz, qw, sx, sy, sz, out = scratchTx)
            if (scratchTx.contentEquals(d.tx)) {
                return false
            }
            scratchTx.copyInto(d.tx, destinationOffset = 0, startIndex = 0, endIndex = 16)
            d.transformRevision++
            d.appliedAttachmentTransformSignature = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
            d.worldCenterPos = Vec3(px, py, pz)
            d.worldCenterRot = Quat(qx, qy, qz, qw)
            d.appliedScale = Vec3(sx, sy, sz)
            d.worldHalfExtents = Vec3(
                maxOf(0.04f, abs(sx) * d.localHalfExtents.x),
                maxOf(0.04f, abs(sy) * d.localHalfExtents.y),
                maxOf(0.04f, abs(sz) * d.localHalfExtents.z),
            )
            d.cullingWorldHalfExtents = Vec3(
                maxOf(0.04f, abs(sx) * d.cullingLocalHalfExtents.x),
                maxOf(0.04f, abs(sy) * d.cullingLocalHalfExtents.y),
                maxOf(0.04f, abs(sz) * d.cullingLocalHalfExtents.z),
            )
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity, d.headEntity) { ent ->
                tm.setTransform(tm.getInstance(ent), d.tx)
            }
            return true
        }
    }

    fun drawnBoundRadius(d: Drawn, isAvatarOrAnimesh: Boolean = false): Float {
        with(host) {
            val he = d.worldHalfExtents
            val r = sqrt(he.x * he.x + he.y * he.y + he.z * he.z)
            return if (isAvatarOrAnimesh) maxOf(r, 2.5f) else maxOf(r, 0.5f)
        }
    }

    fun anyProjectorFrustumIntersects(
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
    ): Boolean {
        with(host) {
            val frustums = activeProjectorFrustums
            for (i in frustums.indices) {
                if (frustums[i].intersectsSphere(cx, cy, cz, radius)) return true
            }
            return false
        }
    }

    fun markProjectorShadowDirtyIfInFrustum(
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
        isAvatar: Boolean,
    ) {
        with(host) {
            if (!anyProjectorFrustumIntersects(cx, cy, cz, radius)) return
            if (isAvatar) {
                projectorShadowAvatarMoved = true
            } else {
                projectorShadowSceneMotionDirty = true
            }
        }
    }

    fun applyTransformAndMarkProjectorShadow(
        d: Drawn,
        px: Float,
        py: Float,
        pz: Float,
        qx: Float,
        qy: Float,
        qz: Float,
        qw: Float,
        sx: Float,
        sy: Float,
        sz: Float,
        isAvatar: Boolean,
        isAvatarOrAnimeshBounds: Boolean = isAvatar,
    ) {
        with(host) {
            val prevX = d.worldCenterPos.x
            val prevY = d.worldCenterPos.y
            val prevZ = d.worldCenterPos.z
            val prevR = drawnBoundRadius(d, isAvatarOrAnimeshBounds)
            if (!applyTransformIfChanged(d, px, py, pz, qx, qy, qz, qw, sx, sy, sz)) return
            if (activeProjectorFrustums.isEmpty()) return
            val newR = drawnBoundRadius(d, isAvatarOrAnimeshBounds)
            if (anyProjectorFrustumIntersects(prevX, prevY, prevZ, prevR) ||
                anyProjectorFrustumIntersects(px, py, pz, newR)
            ) {
                if (isAvatar) {
                    projectorShadowAvatarMoved = true
                } else {
                    projectorShadowSceneMotionDirty = true
                }
            }
        }
    }

    fun collectScopedProjectorNativeHandles(
        projectors: List<SpotProjector>,
        out: MutableSet<Long>,
    ) {
        with(host) {
            out.clear()
            if (projectors.isEmpty()) return
            val rm = engine.renderableManager
            for (d in drawn.values) {
                val radius = drawnBoundRadius(d, d.isAnimesh || d.isRiggedAttachment || d.ownerAvatarLocalId != null)
                if (!intersectsAnyProjectorInfluenceSphere(
                        projectors = projectors,
                        cx = d.worldCenterPos.x,
                        cy = d.worldCenterPos.y,
                        cz = d.worldCenterPos.z,
                        radius = radius,
                    )
                ) {
                    continue
                }
                WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity, d.headEntity) { ent ->
                    val ri = rm.getInstance(ent)
                    if (ri == 0) return@forEachEntity
                    val primCount = rm.getPrimitiveCount(ri)
                    for (i in 0 until primCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, i))
                        if (handle != 0L) out.add(handle)
                    }
                }
            }
            staticInstancePool.collectScopedProjectorMaterialHandles(projectors, out)
            for (mi in materials.terrainMaterialInstances) {
                val handle = safeMaterialNativeObject(mi)
                if (handle != 0L) out.add(handle)
            }
        }
    }
}
