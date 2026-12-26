package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Drawn
import app.linkpoint.viewer.world.WorldRenderer.HdrCaptureGpuResources
import app.linkpoint.viewer.world.WorldRenderer.PendingHdrCaptureRequest
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import com.google.android.filament.*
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
    /** Single-pointer camera pitch adjustment in radians. */
    fun nudgeCameraPitch(deltaRadians: Float) {
        with(host) {
            cameraRig.orbit(deltaYaw = 0f, deltaPitch = deltaRadians)
            attachedSurface?.invalidateVirtualNodes()
        }
    }

    fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) = with(host) {
        hudControls.setGlobalHudLayout(globalScale, paddingH, paddingTop, paddingBottom)
    }

    /** Restore multi-HUD visibility and per-HUD layout offsets/scale across an in-place engine swap. */
    fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long>,
        layouts: Map<Long, HudLayoutTransform>,
        knownWornHudIds: List<Long>,
    ) = with(host) {
        hudControls.restoreHudLayout(
            displayedHudId = displayedHudId,
            scaleFactor = scaleFactor,
            offsetX = offsetX,
            offsetY = offsetY,
            visibleHudIds = visibleHudIds,
            layouts = layouts,
            knownWornHudIds = knownWornHudIds,
        )
    }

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
