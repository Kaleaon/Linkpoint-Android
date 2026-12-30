package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.ColorSpace
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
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
    fun isOffscreenSnapshotEligible(): Boolean = with(host) {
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

    fun shouldRefreshOffscreenPassesForSnapshot(
        request: PendingHiResSnapshotRequest,
        liveViewportWidth: Int,
        liveViewportHeight: Int,
    ): Boolean = with(host) {
        val maxDim = resolveMaxOffscreenSnapshotDimensionPx()
        val (capW, capH, _) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
            requestedWidth = request.width,
            requestedHeight = request.height,
            maxDimensionPx = maxDim,
        )
        OffscreenHiResSnapshotPolicy.requiresOffscreenAspectRefresh(
            liveViewportWidth = liveViewportWidth,
            liveViewportHeight = liveViewportHeight,
            snapshotWidth = capW,
            snapshotHeight = capH,
            arCoreCustomProjectionActive = arCoreSessionActive && arCoreCustomProjection != null,
        )
    }

    fun executeOffscreenHiResSnapshotPass(
        request: PendingHiResSnapshotRequest,
        liveViewportWidth: Int = host.viewportWidth,
        liveViewportHeight: Int = host.viewportHeight,
        liveAspect: Double = host.aspect,
        preparedOffscreen: PreparedOffscreenFrame? = null,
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
            val arCoreCustomProjectionActive = arCoreSessionActive && arCoreCustomProjection != null
            val refreshOffscreenForAspect = OffscreenHiResSnapshotPolicy.requiresOffscreenAspectRefresh(
                liveViewportWidth = liveViewportWidth,
                liveViewportHeight = liveViewportHeight,
                snapshotWidth = capW,
                snapshotHeight = capH,
                arCoreCustomProjectionActive = arCoreCustomProjectionActive,
            )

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
                val focusDistanceMeters = OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                    dofEnabled = view.depthOfFieldOptions.enabled,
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
                    isPostProcessingEnabled = view.isPostProcessingEnabled
                    isShadowingEnabled = view.isShadowingEnabled
                    shadowType = view.shadowType
                    softShadowOptions = view.softShadowOptions
                    fogOptions = view.fogOptions
                    bloomOptions = view.bloomOptions
                    depthOfFieldOptions = view.depthOfFieldOptions
                    vignetteOptions = view.vignetteOptions
                    colorGrading = view.colorGrading
                    dithering = view.dithering
                    blendMode = if (arCoreSessionActive) View.BlendMode.TRANSLUCENT else view.blendMode
                    renderQuality = view.renderQuality
                    isScreenSpaceRefractionEnabled = view.isScreenSpaceRefractionEnabled
                    // Single-frame offscreen render has no prior temporal history; disable TAA and
                    // keep FXAA/MSAA anti-aliasing active for sharp edges.
                    temporalAntiAliasingOptions = View.TemporalAntiAliasingOptions().apply {
                        enabled = false
                    }
                    antiAliasing = if (view.antiAliasing == View.AntiAliasing.NONE && view.temporalAntiAliasingOptions.enabled) {
                        View.AntiAliasing.FXAA
                    } else {
                        view.antiAliasing
                    }
                    multiSampleAntiAliasingOptions = view.multiSampleAntiAliasingOptions
                    ambientOcclusionOptions = view.ambientOcclusionOptions
                    screenSpaceReflectionsOptions = view.screenSpaceReflectionsOptions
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

                val rendered = if (refreshOffscreenForAspect) {
                    val snapshotAspect = capW.toDouble() / capH.toDouble()
                    val snapshotAspectF = snapshotAspect.toFloat().coerceAtLeast(0.2f)
                    val safeLiveAspect = if (liveAspect.isFinite() && liveAspect > 0.0) {
                        liveAspect
                    } else if (liveViewportWidth > 0 && liveViewportHeight > 0) {
                        liveViewportWidth.toDouble() / liveViewportHeight.toDouble()
                    } else {
                        snapshotAspect
                    }
                    val liveAspectF = safeLiveAspect.toFloat().coerceAtLeast(0.2f)
                    val liveAuroraFrame = latestAuroraFrame
                    val livePowerPolicy = preparedOffscreen?.powerPolicy ?: currentPowerLoadPolicy()
                    val studioOverride = cinematicLook.studioBackdrop.overridesWorldSky
                    val showSkyLayer = renderDebugFilter.showSky && renderDebugFilter.isolatedLocalId == null && !studioOverride
                    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
                    val capOptionalPostFx = !livePowerPolicy.allowOptionalPostFx || tierPolicy.capOptionalPostFx
                    val snapshotTimeSeconds = elapsedSeconds
                    val waterH = preparedOffscreen?.regionWaterHeight ?: environmentRenderer.currentRegionWaterHeight
                    val runRefraction = preparedOffscreen?.runRefraction == true
                    val visibleMirror = preparedOffscreen?.visibleMirror
                    val runPlanarMirror = visibleMirror != null
                    val runWaterPlanarReflection = preparedOffscreen?.runWaterPlanarReflection == true

                    OffscreenSnapshotAspectRefreshScope.runWithRefresh(
                        isCancelled = { request.cancelled.get() || destroyed || teardownAbandoned },
                        applySnapshotAspectAndRenderPasses = {
                            val snapshotAuroraFrame = AuroraAtmosphere.evaluate(
                                sample = latestEnvSample,
                                cameraPose = lastCameraPose,
                                aspectRatio = snapshotAspectF,
                                waterHeight = waterH,
                                timeSeconds = snapshotTimeSeconds,
                                settings = auroraSettings,
                                glowEnabled = glowOn,
                            )
                            val snapshotAuroraStrength = FilamentRenderPolicy.resolveSkyAuroraStrength(
                                rawStrength = snapshotAuroraFrame.auroraStrength,
                                showSky = showSkyLayer,
                                filter = renderDebugFilter,
                                capOptionalPostFx = capOptionalPostFx,
                            )
                            val snapshotGodRaysStrength = FilamentRenderPolicy.resolveGodRaysStrength(
                                rawStrength = snapshotAuroraFrame.godRaysStrength,
                                showSky = showSkyLayer,
                                filter = renderDebugFilter,
                                capOptionalPostFx = capOptionalPostFx,
                            )
                            environmentRenderer.updateAurora(
                                aurora = snapshotAuroraFrame,
                                timeSeconds = snapshotTimeSeconds,
                                aspect = snapshotAspectF,
                                showSky = showSkyLayer,
                                effectiveAuroraStrength = snapshotAuroraStrength,
                                effectiveGodRaysStrength = snapshotGodRaysStrength,
                            )
                            camera.setProjection(
                                fovDegrees.toDouble(),
                                snapshotAspect,
                                CAMERA_NEAR.toDouble(),
                                CAMERA_FAR.toDouble(),
                                Camera.Fov.VERTICAL,
                            )
                            if (shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                                    redrawRefraction = runRefraction,
                                    redrawLocalProbe = false,
                                    redrawPlanarMirror = runPlanarMirror,
                                    redrawWaterPlanarReflection = runWaterPlanarReflection,
                                    hasBoundParticleSceneDepthTexture = activeParticleSceneDepthTexture != null,
                                    hasActiveParticles = hasActiveParticlesThisFrame,
                                    hasBoundGodRaysSceneDepthTexture = environmentRenderer.hasBoundGodRaysSceneDepth,
                                    hasActiveGodRays = environmentRenderer.isGodRaysActive,
                                    hasBoundVisionSphereSceneDepthTexture = visionSphereOverlay.hasBoundSceneDepth,
                                    hasActiveVisionSphere = visionSphereOverlay.isActive,
                                )
                            ) {
                                bindParticleSceneDepthMap(null)
                            }
                            WaterRefractionPassScope.renderMonoPasses(
                                runRefraction = runRefraction,
                                redrawRefraction = runRefraction,
                                redrawLocalProbe = false,
                                redrawPlanarMirror = runPlanarMirror,
                                redrawWaterPlanarReflection = runWaterPlanarReflection,
                                unbindRefraction = { bindWaterRefractionMap(null) },
                                unbindWaterPlanarReflection = { environmentRenderer.bindPlanarReflectionMap(null, null) },
                                renderRefractionPass = {
                                    if (runRefraction) {
                                        refractionPass.resize(capW, capH)
                                        refractionPass.render(renderer)
                                    }
                                },
                                renderLocalProbePass = {},
                                renderPlanarMirrorPass = {
                                    if (visibleMirror != null) {
                                        materials.bindPlanarMirrorMap(null, null)
                                        planarMirrorPass.resize(capW, capH)
                                        val matrix = planarMirrorPass.render(
                                            renderer = renderer,
                                            mainCameraPose = lastCameraPose,
                                            fovYDegrees = fovDegrees.toDouble(),
                                            aspect = snapshotAspect,
                                            mirror = visibleMirror,
                                            cameraNear = CAMERA_NEAR,
                                            cameraFar = CAMERA_FAR,
                                        )
                                        if (matrix != null && planarMirrorPass.isReady) {
                                            materials.bindPlanarMirrorMap(
                                                texture = planarMirrorPass.texture,
                                                mirrorMatrix = matrix.copyOf(),
                                                activeMirrorLocalId = visibleMirror.localId,
                                                maxLod = planarMirrorPass.maxLod,
                                            )
                                        }
                                    }
                                },
                                renderWaterPlanarReflectionPass = {
                                    if (runWaterPlanarReflection) {
                                        environmentRenderer.bindPlanarReflectionMap(null, null)
                                        waterPlanarReflectionPass.resize(capW, capH)
                                        val matrix = waterPlanarReflectionPass.render(
                                            renderer = renderer,
                                            mainCameraPose = lastCameraPose,
                                            fovYDegrees = fovDegrees.toDouble(),
                                            aspect = snapshotAspect,
                                            waterHeight = waterH,
                                            cameraNear = CAMERA_NEAR,
                                            cameraFar = CAMERA_FAR,
                                        )
                                        if (matrix != null && waterPlanarReflectionPass.isReady) {
                                            environmentRenderer.bindPlanarReflectionMap(
                                                texture = waterPlanarReflectionPass.texture,
                                                reflectionMatrix = matrix.copyOf(),
                                                maxLod = waterPlanarReflectionPass.maxLod,
                                            )
                                        }
                                    }
                                },
                                bindMonoRefraction = { bindWaterRefractionMap(refractionPass.texture, refractionPass.depthTexture) },
                                renderMainView = {
                                    val particleDepthDecision = resolveParticleSceneDepthPlan(
                                        hasActiveParticles = hasActiveParticlesThisFrame,
                                        deviceTier = deviceTier,
                                        batterySaverEnabled = effectiveBatterySaver || livePowerPolicy.batterySaverEnabled,
                                        conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                                            livePowerPolicy.conserveMode,
                                        refractionActiveAndValid = runRefraction && refractionPass.isReady,
                                        hasRefractionDepthTexture = refractionPass.depthTexture != null,
                                        sceneDepthPassHasViewportSize = postProcessingSupported && capW > 0 && capH > 0,
                                        sceneDepthPassReady = sceneDepthPass.isReady,
                                        redrawSceneDepthThisFrame = true,
                                        hasValidSceneDepthTexture = false,
                                        hasActiveGodRays = environmentRenderer.isGodRaysActive,
                                        hasActiveVisionSphere = visionSphereOverlay.isActive,
                                    )
                                    if (particleDepthDecision.shouldRunSceneDepthPass) {
                                        visionSphereOverlay.unbindAllSceneDepthConsumers(host)
                                        sceneDepthPass.resize(capW, capH)
                                        renderSceneDepthPassWithDepthOnlyOverride(renderer)
                                    }
                                    val nextParticleDepth = selectParticleSceneDepthTexture(
                                        decision = particleDepthDecision,
                                        refractionDepthTexture = refractionPass.depthTexture,
                                        sceneDepthTexture = sceneDepthPass.depthTexture,
                                    )
                                    visionSphereOverlay.syncMainViewSceneDepth(host, nextParticleDepth)
                                },
                            )
                        },
                        renderSnapshot = {
                            if (arCoreSessionActive) {
                                arCoreSceneLayer?.renderCameraBackground(renderer, capW, capH, target = builtTarget)
                            }
                            renderer.render(builtView)
                        },
                        restoreLiveCameraProjection = {
                            if (!teardownAbandoned && liveViewportWidth > 0 && liveViewportHeight > 0) {
                                camera.setProjection(
                                    fovDegrees.toDouble(),
                                    safeLiveAspect,
                                    CAMERA_NEAR.toDouble(),
                                    CAMERA_FAR.toDouble(),
                                    Camera.Fov.VERTICAL,
                                )
                            }
                        },
                        restoreLiveOffscreenTargetsAndInvalidateCaches = {
                            if (!teardownAbandoned) {
                                bindWaterRefractionMap(null)
                                visionSphereOverlay.unbindAllSceneDepthConsumers(host)
                                materials.bindPlanarMirrorMap(null, null)
                                environmentRenderer.bindPlanarReflectionMap(null, null)
                                if (liveViewportWidth > 0 && liveViewportHeight > 0) {
                                    refractionPass.resize(liveViewportWidth, liveViewportHeight)
                                    sceneDepthPass.resize(liveViewportWidth, liveViewportHeight)
                                    planarMirrorPass.resize(liveViewportWidth, liveViewportHeight)
                                    waterPlanarReflectionPass.resize(liveViewportWidth, liveViewportHeight)
                                    monoOffscreenTargetSize.recordSize(liveViewportWidth, liveViewportHeight)
                                }
                                refractionPassActiveNow = false
                                monoRefractionTargetValid = false
                                monoRefractionLastPose = null
                                monoRefractionFramesSinceRedraw = 0
                                monoRefractionLastWaterBoundsCount = -1
                                sceneDepthTargetValid = false
                                sceneDepthWasActive = false
                                sceneDepthLastPose = null
                                sceneDepthFramesSinceRedraw = 0
                                planarMirrorTargetValid = false
                                planarMirrorWasActive = false
                                planarMirrorLastLocalId = null
                                planarMirrorLastPose = null
                                planarMirrorFramesSinceRedraw = 0
                                planarMirrorLastMatrix = null
                                waterPlanarReflectionTargetValid = false
                                waterPlanarReflectionWasActive = false
                                waterPlanarReflectionLastWaterHeight = Float.NaN
                                waterPlanarReflectionLastPose = null
                                waterPlanarReflectionFramesSinceRedraw = 0
                                waterPlanarReflectionLastMatrix = null
                            }
                        },
                        restoreLiveGodRayUniforms = {
                            if (!teardownAbandoned) {
                                val restoredAurora = liveAuroraFrame ?: AuroraAtmosphere.evaluate(
                                    sample = latestEnvSample,
                                    cameraPose = lastCameraPose,
                                    aspectRatio = liveAspectF,
                                    waterHeight = waterH,
                                    timeSeconds = snapshotTimeSeconds,
                                    settings = auroraSettings,
                                    glowEnabled = glowOn,
                                )
                                val restoredAuroraStrength = FilamentRenderPolicy.resolveSkyAuroraStrength(
                                    rawStrength = restoredAurora.auroraStrength,
                                    showSky = showSkyLayer,
                                    filter = renderDebugFilter,
                                    capOptionalPostFx = capOptionalPostFx,
                                )
                                val restoredGodRaysStrength = FilamentRenderPolicy.resolveGodRaysStrength(
                                    rawStrength = restoredAurora.godRaysStrength,
                                    showSky = showSkyLayer,
                                    filter = renderDebugFilter,
                                    capOptionalPostFx = capOptionalPostFx,
                                )
                                environmentRenderer.updateAurora(
                                    aurora = restoredAurora,
                                    timeSeconds = snapshotTimeSeconds,
                                    aspect = liveAspectF,
                                    showSky = showSkyLayer,
                                    effectiveAuroraStrength = restoredAuroraStrength,
                                    effectiveGodRaysStrength = restoredGodRaysStrength,
                                )
                            }
                        },
                    )
                } else {
                    if (arCoreSessionActive) {
                        arCoreSceneLayer?.renderCameraBackground(renderer, capW, capH, target = builtTarget)
                    }
                    renderer.render(builtView)
                    true
                }
                if (!rendered) {
                    return
                }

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
                            val copy = ByteArray(byteCount)
                            buf.rewind()
                            buf.get(copy)
                            OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
                                rgbaBytes = copy,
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
        )
    }

    fun effectiveMaxDrawnObjects(): Int = with(host) {
        WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
            userMaxDrawnObjects = maxDrawnObjects,
            drawnObjectsScale = currentBudget.drawnObjectsScale,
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
                appliedThermalTier != ThermalHeadroomTier.NORMAL
            return currentBudget.toFilamentPowerLoadPolicy(
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = thermalThrottling,
                gpuOverloaded = framePacing.isGpuOverloaded,
            )
        }
    }

    fun releaseRefractionTargets() {
        with(host) {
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
            opts.quality = when (profile.upscalingQuality) {
                FilamentQualityLevel.ULTRA -> View.QualityLevel.ULTRA
                FilamentQualityLevel.HIGH -> View.QualityLevel.HIGH
                FilamentQualityLevel.MEDIUM -> View.QualityLevel.MEDIUM
                FilamentQualityLevel.LOW -> View.QualityLevel.LOW
            }
            opts.sharpness = profile.upscalingSharpness
            view.dynamicResolutionOptions = opts
            environmentDelegate.syncActiveSecondaryViews()
            val fsrActive = profile.enabled && profile.upscalingQuality == FilamentQualityLevel.ULTRA
            if (appliedDynamicResolutionEnabled != profile.enabled || appliedDynamicResolutionFsrActive != fsrActive) {
                appliedDynamicResolutionEnabled = profile.enabled
                appliedDynamicResolutionFsrActive = fsrActive
                qualityPostDirty = true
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
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity) { ent ->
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
                WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity) { ent ->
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
            materials.terrainMaterialInstance?.let { mi ->
                val handle = safeMaterialNativeObject(mi)
                if (handle != 0L) out.add(handle)
            }
        }
    }
}
