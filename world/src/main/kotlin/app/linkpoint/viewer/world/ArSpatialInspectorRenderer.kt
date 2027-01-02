package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.max

/**
 * Isolated, lifecycle-managed Filament renderer powering the shared AR Spatial Inspector.
 *
 * - Runs inside [FilamentEngineWorkload.BUILD_STUDIO] arena ceilings and [MemoryBudgetProfile]
 *   limits so inspecting large linksets or multi-LOD meshes never causes OOM on mid-tier devices.
 * - Supports both 6DoF ARCore passthrough (camera background quad, shadow-catcher ground plane,
 *   cyan placement ring, 3D metric bounds wireframe, and Environmental HDR Live Light Match) and
 *   an interactive 3D orbit studio fallback with a procedural metric floor grid when ARCore is
 *   unavailable or camera permission is denied.
 * - Renders Offline Build Studio linksets, converted `LLMesh` packages across all 4 LODs, and
 *   cloned in-world `SimObject` linksets with cached textures.
 */
class ArSpatialInspectorRenderer(
    internal val context: Context,
    internal val subject: ArSpatialInspectorSubject,
    deviceTier: DeviceTier,
    internal val memoryBudgetProfile: MemoryBudgetProfile,
    internal val assetCacheManager: AssetCacheManager? = null,
    internal val gridKey: String = GridCacheKey.DEFAULT,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    settings: StudioRenderSettings = StudioRenderSettings(),
    internal val onTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)? = null,
    internal val onArSessionFailed: ((String) -> Unit)? = null,
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback,
    ArSpatialInspectorViewportRenderer {

    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    @Volatile
    internal var currentSettings: StudioRenderSettings = settings

    @Volatile
    internal var started: Boolean = false

    @Volatile
    internal var paused: Boolean = false

    @Volatile
    internal var destroyed: Boolean = false

    @Volatile
    internal var arModeRequested: Boolean = false

    @Volatile
    internal var liveLightMatchRequested: Boolean = true

    @Volatile
    internal var showBoundsOverlay: Boolean = true

    @Volatile
    internal var activeLod: ArSpatialMeshLod = ArSpatialMeshLod.defaultForTier(deviceTier)

    @Volatile
    internal var subjectScaleRequested: Float =
        ArCoreCoordinateBridge.computeTabletopAutoFitScale(subject.boundsSizeMeters)

    @Volatile
    internal var subjectGeometryDirty: Boolean = true

    @Volatile
    internal var lightingDirty: Boolean = true

    @Volatile
    internal var arResetAnchorRequested: Boolean = false

    @Volatile
    internal var pendingTapX: Float = Float.NaN

    @Volatile
    internal var pendingTapY: Float = Float.NaN

    @Volatile
    internal var cameraState: BuildStudioCameraState = defaultOrbitCameraFor(subject)

    internal val pendingTrim = PendingTrimSignal()
    internal val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    internal val stoppedGpuCacheFlushDispatch = ArInspectorStoppedGpuCacheFlushDispatch(
        pending = pendingGpuCacheFlush,
        hasActiveFrame = { started && !paused && frameScheduled },
        isDestroyed = { destroyed },
    )
    internal val stoppedGpuCacheFlushRetries = ArInspectorStoppedGpuCacheFlushRetries()
    internal val pendingGpuCacheFlushDrainRunnable: Runnable = Runnable {
        if (stoppedGpuCacheFlushDispatch.beginDrain()) {
            drainPendingGpuCacheFlush(fromStoppedHandler = true)
        }
    }
    internal val pendingDeviceTier = PendingDeviceTierSignal()
    internal val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started && !paused && frameScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )
    internal val displayPowerMonitor = DevicePowerDisplayMonitor(context).apply {
        updateAppBatterySaver(settings.batterySaverEnabled)
    }
    internal val pacingCoordinator = SharedFramePacingCoordinator(deviceTier = deviceTier)
    internal val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    internal val performanceHintController = RenderPerformanceHintController.create(context)
    internal val skipFrameStats = FilamentSkipFrameStatsTracker()

    internal val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.BUILD_STUDIO,
                isSoftwareOpenGlEs = api == FilamentBackendApi.OPENGL_ES &&
                    !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false),
            )
        },
        onVulkanInitFailed = { t ->
            RenderBackendProbe.recordVulkanInitFailureAutoFallback(
                context = context,
                filamentApiPreference = filamentApiPreference,
                error = t,
            )
            Log.w(TAG, "Filament Vulkan init failed in ArSpatialInspectorRenderer; falling back to OpenGL ES", t)
        },
    )
    internal val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi

    internal val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)
    internal val litMaterialSupported: Boolean = postProcessingSupported
    internal val initialPowerState: DevicePowerState = displayPowerMonitor.telemetry.value.powerState
    internal var renderProfile: ArSpatialInspectorRenderProfile = resolveArSpatialInspectorRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = initialPowerState.effectiveBatterySaver,
        thermalTier = initialPowerState.thermalTier,
        gameMode = initialPowerState.gameMode,
    )
    internal var appliedRenderProfile: ArSpatialInspectorRenderProfile? = null
    internal var viewQualityDirty: Boolean = true
    internal var vsyncDirty: Boolean = true
    internal var appliedCoreLitMaterialGeneration: Int = -1

    internal val coreHandles = FilamentCoreHandles<Renderer, Scene, View, Camera>()
    internal val renderer: Renderer? get() = coreHandles.renderer
    internal val scene: Scene? get() = coreHandles.scene
    internal val view: View? get() = coreHandles.view
    internal val camera: Camera? get() = coreHandles.camera
    internal var materials: Materials? = null
    internal var colorGrading: ColorGrading? = null
    internal val lightingRig = OfflineStudioLightingRig()
    internal var arHdrIndirectLight: IndirectLight? = null
    internal var arLightingOverrideActive: Boolean = false

    internal var arCoreEglBridge: ArCoreEglFrameBridge? = null
    internal var arCoreSceneLayer: ArCoreFilamentSceneLayer? = null
    internal var arCoreSessionActive: Boolean = false
    internal var arCoreCameraFrameSubmitted: Boolean = false
    internal var arCoreLayerRetirementPending: Boolean = false
    internal var arCoreLayerRetirementFailed: Boolean = false
    internal var appliedFramePassPolicy: ArSpatialInspectorFramePassPolicy? = null
    internal var lastReportedTracking: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
    internal var lastFrameNanos: Long = 0L

    internal val floorGrid = OfflineStudioFloorGrid(StudioFloorGridPalette.AR_SPATIAL_INSPECTOR)

    internal val subjectEntities = ArrayList<Int>()
    internal val subjectFaces = ArrayList<GpuFace>()
    internal var boundsBoxEntity3d: Int = 0
    internal var boundsBoxVb3d: VertexBuffer? = null
    internal var boundsBoxIb3d: IndexBuffer? = null
    internal var boundsBoxMi3d: MaterialInstance? = null
    internal var boundsBoxAttached3d: Boolean = false

    internal val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    internal val allowGpuMipmapGeneration: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)
    internal val studioUploadCapabilities: StudioTextureUploadCapabilities =
        StudioTextureUploadCapabilities.probe(
            engine = engine,
            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
        )
    internal val stagingBufferPool = DressingRoomStagingBufferPool()
    internal val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    internal val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    internal val textureLoadQueue = BuildStudioTextureLoadQueue()
    internal val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
    internal var textureLoadJob: Job? = null
    internal var extendedPbrMaterialsJob: Job? = null
    internal var activeRequiredUsages: Map<UUID, Set<TextureUsage>> = emptyMap()

    @Volatile
    internal var attachedSurface: SurfaceView? = null
    internal val surfaceLease = ArInspectorSurfaceLease<SurfaceHolder>()
    internal val concealedCameraSurfaces = ArInspectorSurfaceVisibilityLease<SurfaceView>()
    internal var width: Int = 1
    internal var height: Int = 1

    @Volatile
    internal var frameScheduled: Boolean = false

    internal val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            val _ = swapChainCoordinator.drainPending()
        }
    }
    internal val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
        flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
        destroySwapChain = { sc -> engine.destroySwapChain(sc) },
        scheduleDeferredDrain = { delayMs ->
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
            val _ = mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )

    init {
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        coreHandles.createAll(engine)
        applyStudioCameraExposure(camera)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
            loadProfile = MaterialLoadProfile.STUDIO,
        )
        view?.apply {
            this.scene = this@ArSpatialInspectorRenderer.scene
            this.camera = this@ArSpatialInspectorRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            if (postProcessingSupported) {
                colorGrading = buildStudioColorGrading(engine)
                this.colorGrading = this@ArSpatialInspectorRenderer.colorGrading
            }
        }
        val _ = syncViewQuality()
        applyStudioLighting()
        buildFloorGrid()
        build3dFallbackBoundsWireframe()
        enqueueSubjectTextures()
        scheduleExtendedPbrMaterialAttachment()
    }

    internal fun scheduleExtendedPbrMaterialAttachment() {
        if (destroyed) return
        val mats = materials ?: return
        val loaded = buildSet {
            if (mats.isPrimLitExtReady) {
                val _ = add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
            }
            if (mats.isPrimLitExtMaskReady) {
                val _ = add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)
            }
            if (mats.isPrimLitExtBlendReady) {
                val _ = add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)
            }
        }
        val missing = selectBuildStudioExtendedPbrMaterialNames(
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            loadedMaterialNames = loaded,
        )
        if (missing.isEmpty()) return
        extendedPbrMaterialsJob?.cancel()
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        extendedPbrMaterialsJob = loadScope.launch {
            for (name in missing) {
                val payload = MobileMaterialCompiler.prepareOptionalMaterialPayload(
                    context = context,
                    name = name,
                    targetApi = targetApi,
                )
                withContext(Dispatchers.Main) {
                    if (destroyed) return@withContext
                    val currentMats = materials ?: return@withContext
                    if (currentMats.attachOptionalMaterial(name, payload)) {
                        subjectGeometryDirty = true
                        if (started && !paused && swapChainCoordinator.windowSwapChain != null) {
                            scheduleNextFrame()
                        }
                    }
                }
            }
        }
    }

    override fun attach(surfaceView: SurfaceView) {
        if (destroyed) return
        if (attachedSurface === surfaceView) return
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedSurface,
            newSurface = surfaceView,
            holderOf = { it.holder },
            removeCallback = { it.removeCallback(this) },
            addCallback = { it.addCallback(this) },
            onReplaceSurface = {
                surfaceFrameRateApplier.reset()
                pacingCoordinator.resetPresentationPacing()
                surfaceLease.clear()
                cancelScheduledFrame()
                if (arCoreCameraFrameSubmitted) attachedSurface?.let(::concealCameraSurface)
                deactivateArCoreSession()
                val _ = swapChainCoordinator.onSurfaceDestroyed()
            },
            onAttachSurface = { nextSurfaceView ->
                attachedSurface = nextSurfaceView
                surfaceLease.attach(nextSurfaceView.holder)
                started = true
                if (paused) {
                    hideArSurfaceWhilePaused()
                } else {
                    restoreOwnedSurfaceVisibility(nextSurfaceView)
                    displayPowerMonitor.start(nextSurfaceView.display)
                }
                vsyncDirty = true
                viewQualityDirty = true
            },
        )
        val holder = surfaceView.holder
        val surface = holder.surface
        if (!surfaceLease.ready && surface != null && surface.isValid) {
            width = surfaceView.width.coerceAtLeast(1)
            height = surfaceView.height.coerceAtLeast(1)
            surfaceCreated(holder)
        }
        scheduleNextFrame()
    }

    override fun setPaused(paused: Boolean) {
        val wasPaused = this.paused
        this.paused = paused
        if (paused) {
            displayPowerMonitor.stop()
            cancelScheduledFrame()
            pacingCoordinator.resetPresentationPacing()
            hideArSurfaceWhilePaused()
            deactivateArCoreSession()
            trimDispatcher.onStopped()
            stoppedGpuCacheFlushDispatch.onPause(wasPaused = wasPaused, post = ::postStoppedGpuCacheFlushDrain)
        } else if (started && !destroyed) {
            attachedSurface?.let(::restoreOwnedSurfaceVisibility)
            if (surfaceLease.ready) displayPowerMonitor.start(attachedSurface?.display)
            vsyncDirty = true
            viewQualityDirty = true
            scheduleNextFrame()
        }
    }

    override fun setArModeEnabled(enabled: Boolean) {
        if (arModeRequested == enabled) return
        arModeRequested = enabled
        lightingDirty = true
        vsyncDirty = true
        if (!enabled) {
            deactivateArCoreSession()
        } else if (paused) {
            hideArSurfaceWhilePaused()
        }
    }

    internal fun hideArSurfaceWhilePaused() {
        val surface = attachedSurface ?: return
        if (arModeRequested || arCoreSessionActive) concealCameraSurface(surface)
    }

    internal fun concealCameraSurface(surface: SurfaceView) {
        if (concealedCameraSurfaces.conceal(surface, surface.isVisible)) surface.isInvisible = true
    }

    internal fun restoreOwnedSurfaceVisibility(surface: SurfaceView) {
        if (concealedCameraSurfaces.restore(surface, surface.isInvisible)) surface.isVisible = true
    }

    override fun setSubjectScale(scale: Float) {
        val clamped = ArCoreCoordinateBridge.clampSubjectScale(scale)
        subjectScaleRequested = clamped
        arCoreEglBridge?.setSubjectScale(clamped)
    }

    override fun setSelectedLod(lod: ArSpatialMeshLod) {
        if (activeLod == lod) return
        activeLod = lod
        subjectGeometryDirty = true
    }

    override fun setLiveLightMatchEnabled(enabled: Boolean) {
        if (liveLightMatchRequested == enabled) return
        liveLightMatchRequested = enabled
        if (!enabled) {
            arCoreEglBridge?.resetLightSmoother()
            lightingDirty = true
        }
    }

    override fun setShowBoundsOverlay(visible: Boolean) {
        showBoundsOverlay = visible
    }

    override fun requestTapAnchor(screenX: Float, screenY: Float) {
        if (!screenX.isFinite() || !screenY.isFinite()) return
        pendingTapX = screenX
        pendingTapY = screenY
    }

    override fun adjustAnchorYaw(deltaYawRad: Float) {
        if (!deltaYawRad.isFinite()) return
        if (arModeRequested) {
            arCoreEglBridge?.adjustAnchorYaw(deltaYawRad)
        } else {
            cameraState = cameraState.orbit(deltaYawRad, 0f)
        }
    }

    override fun orbit3dCamera(deltaX: Float, deltaY: Float) {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return
        cameraState = cameraState.orbit(deltaX, deltaY)
    }

    override fun zoom3dCamera(pinchRatio: Float) {
        if (!pinchRatio.isFinite() || pinchRatio <= 0f) return
        cameraState = cameraState.zoom(pinchRatio)
    }

    override fun reset3dCamera() {
        cameraState = defaultOrbitCameraFor(subject)
    }

    override fun requestReanchor() {
        arResetAnchorRequested = true
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) {
        if (destroyed) return
        if (flushTextures || flushGeometry || flushMedia) {
            stoppedGpuCacheFlushRetries.reset()
        }
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
        scheduleStoppedGpuCacheFlushDrain()
    }

    internal fun postStoppedGpuCacheFlushDrain(delayMs: Long): Boolean = mainHandler.postDelayed(pendingGpuCacheFlushDrainRunnable, delayMs)

    internal fun scheduleStoppedGpuCacheFlushDrain(delayMs: Long = 0L) {
        stoppedGpuCacheFlushDispatch.schedule(delayMs = delayMs, post = ::postStoppedGpuCacheFlushDrain)
    }

    override fun applyDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        pendingDeviceTier.request(tier)
        if (!frameScheduled) {
            val _ = mainHandler.post {
                if (!destroyed) {
                    drainPendingDeviceTier()
                }
            }
        }
    }

    override fun updateSettings(settings: StudioRenderSettings) {
        if (destroyed || settings == currentSettings) return
        val vsyncChanged = settings.vsyncMode != currentSettings.vsyncMode ||
            settings.batterySaverEnabled != currentSettings.batterySaverEnabled ||
            settings.frameRateCap != currentSettings.frameRateCap
        currentSettings = settings
        displayPowerMonitor.updateAppBatterySaver(settings.batterySaverEnabled)
        viewQualityDirty = true
        if (vsyncChanged) {
            val _ = pacingCoordinator.resetLoadState()
            vsyncDirty = true
        }
        if (!frameScheduled) {
            val _ = mainHandler.post {
                if (!destroyed && !frameScheduled) {
                    syncVSyncAndDisplayInfo()
                }
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (destroyed || !holder.surface.isValid) return
        if (surfaceLease.currentGeneration(holder) != null &&
            (swapChainCoordinator.windowSwapChain != null || swapChainCoordinator.hasPendingWindowCreate)
        ) {
            return
        }
        val generation = surfaceLease.created(holder) ?: return
        if (!paused) displayPowerMonitor.start(attachedSurface?.display)
        surfaceFrameRateApplier.reset()
        pacingCoordinator.resetPresentationPacing()
        vsyncDirty = true
        viewQualityDirty = true
        recreateSwapChain(holder, generation)
        scheduleNextFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (destroyed) return
        val generation = surfaceLease.currentGeneration(holder) ?: return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        if (!paused) displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
        viewQualityDirty = true
        if (swapChainCoordinator.windowSwapChain == null && !swapChainCoordinator.hasPendingWindowCreate) {
            recreateSwapChain(holder, generation)
        }
        updateViewportAndProjection()
        scheduleNextFrame()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (destroyed || !surfaceLease.destroyed(holder)) return
        displayPowerMonitor.stop()
        surfaceFrameRateApplier.reset()
        pacingCoordinator.resetPresentationPacing()
        cancelScheduledFrame()
        deactivateArCoreSession()
        val _ = swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
        scheduleStoppedGpuCacheFlushDrain()
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (destroyed || !started || paused || !surfaceLease.ready) return
        val holder = surfaceLease.holder ?: return
        if (!holder.surface.isValid) {
            surfaceDestroyed(holder)
            return
        }

        drainPendingTrim(fromStoppedHandler = false)
        if (destroyed) return
        if (pendingGpuCacheFlush.isPending) {
            drainPendingGpuCacheFlush(fromStoppedHandler = false)
        }
        val _ = swapChainCoordinator.drainPending()
        drainPendingDeviceTier()

        val telemetry = displayPowerMonitor.telemetry.value
        syncVSyncAndDisplayInfo(telemetry)
        if (!pacingCoordinator.shouldRenderFrame(frameTimeNanos)) {
            val _ = skipFilamentFrameIfAlive(
                destroyed = destroyed,
                hasRenderer = renderer != null,
                frameTimeNanos = frameTimeNanos,
                reason = FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                onSkipFrame = ::recordAndSkipFrame,
            )
            scheduleNextFrame()
            return
        }

        val workStartNs = System.nanoTime()
        pacingCoordinator.lastRenderedFrameNanos = frameTimeNanos
        val dt = if (lastFrameNanos > 0L) {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.1f)
        } else {
            0.016f
        }
        lastFrameNanos = frameTimeNanos

        val currentCoreLitGeneration = materials?.coreLitMaterialGeneration
        if (
            currentCoreLitGeneration != null &&
            WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                appliedCoreLitGeneration = appliedCoreLitMaterialGeneration,
                currentCoreLitGeneration = currentCoreLitGeneration,
            )
        ) {
            subjectGeometryDirty = true
        }
        if (subjectGeometryDirty) {
            subjectGeometryDirty = false
            rebuildSubjectGeometry()
        }

        val swapChain = swapChainCoordinator.windowSwapChain
        val activeRenderer = renderer
        val activeView = view
        if (swapChain != null && activeRenderer != null && activeView != null) {
            val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = textureLoadJob?.isActive == true || textureLoadQueue.isBatchRunning,
                startTextureLoad = ::enqueueSubjectTextures,
            )
            if (arModeRequested) {
                stepArCoreFrame(dt)
            } else {
                step3dOrbitStudioFrame()
            }
            val framePassPolicy = resolveArInspectorFramePassPolicy(
                arModeRequested = arModeRequested,
                arCoreSessionActive = arCoreSessionActive,
                hasSubmittedCameraFrame = arCoreCameraFrameSubmitted,
            )
            applyFramePassPolicy(framePassPolicy)
            if (activeRenderer.beginFrame(swapChain, frameTimeNanos)) {
                pacingCoordinator.computePresentationTimeNanos(
                    frameTimeNanos = frameTimeNanos,
                    telemetry = telemetry,
                )?.let(activeRenderer::setPresentationTime)
                if (framePassPolicy.renderCameraBackground) {
                    arCoreSceneLayer?.renderCameraBackground(activeRenderer, width, height)
                }
                activeRenderer.render(activeView)
                activeRenderer.endFrame()
                val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
                performanceHintController.reportActualWorkDuration(
                    totalDurationNanos = workNanos,
                    cpuDurationNanos = workNanos,
                    gpuDurationNanos = 0L,
                    workPeriodStartTimestampNanos = workStartNs,
                    targetFps = pacingCoordinator.currentVSyncDecision.targetFps,
                )
                val completion = pacingCoordinator.recordRenderedFrame(
                    frameTimeNanos = frameTimeNanos,
                    workNanos = workNanos,
                    batterySaverEnabled = telemetry.powerState.effectiveBatterySaver,
                    thermalPressure = telemetry.powerState.thermalPressure,
                    explicitGpuFallenBehind = activeRenderer.hasGpuFallenBehind(),
                )
                if (completion.vsyncDirty) {
                    vsyncDirty = true
                }
                if (completion.renderScaleDirty || completion.shadowsDirty || completion.postProcessingDirty) {
                    viewQualityDirty = true
                }
            } else {
                val _ = skipFilamentFrameIfAlive(
                    destroyed = destroyed,
                    hasRenderer = true,
                    frameTimeNanos = frameTimeNanos,
                    reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                    onSkipFrame = ::recordAndSkipFrame,
                )
            }
        }
        scheduleNextFrame()
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        pacingCoordinator.resetPresentationPacing()
        cancelScheduledFrame()
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        stoppedGpuCacheFlushDispatch.cancel()
        pendingGpuCacheFlush.clear()
        textureLoadQueue.clear()
        textureLoadJob?.cancel()
        textureLoadJob = null
        extendedPbrMaterialsJob?.cancel()
        extendedPbrMaterialsJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        surfaceLease.holder?.removeCallback(this)
        surfaceLease.clear()
        if (arCoreCameraFrameSubmitted) attachedSurface?.let(::concealCameraSurface)
        attachedSurface = null
        concealedCameraSurfaces.clear()
        arCoreCameraFrameSubmitted = false

        val _ = destroyArSpatialInspectorRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament flushAndWait($waitedNanos ns) timed out during AR inspector destroy")
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament post-swapchain flushAndWait($waitedNanos ns) timed out during AR inspector destroy")
            },
            destroyArCoreSceneLayer = {
                val layerFlushed = if (arCoreLayerRetirementFailed) {
                    false
                } else {
                    runCatching { arCoreSceneLayer?.destroy() ?: true }.getOrDefault(false)
                }
                arCoreSceneLayer = null
                arCoreLayerRetirementPending = false
                layerFlushed
            },
            releaseArCoreBridge = {
                arCoreEglBridge?.release()
                arCoreEglBridge = null
                arCoreSessionActive = false
                arLightingOverrideActive = false
                lastReportedTracking = ArCoreTrackingStatus.INACTIVE
            },
            abandonArCoreSceneLayerCpuOnly = {
                arCoreSceneLayer = null
                arCoreLayerRetirementPending = false
            },
            destroyRemainingSceneResources = {
                clearSubjectGeometry()
                clearFloorGrid()
                clear3dFallbackBoundsWireframe()
                clearArHdrIndirectLight()
                lightingRig.destroy(engine, scene)
                val _ = textureBudgetController.evictAll(
                    onBeforeDestroyTexture = { tex -> materials?.onBeforeDestroyTexture(tex, null) },
                    destroyTexture = { tex -> engine.destroyTexture(tex) },
                )
                materials?.destroy()
                materials = null
                view?.colorGrading = null
                colorGrading?.let { engine.destroyColorGrading(it) }
                colorGrading = null
                true
            },
            abandonRemainingResourcesCpuOnly = {
                subjectEntities.clear()
                subjectFaces.clear()
                floorGrid.abandonCpuOnly()
                boundsBoxEntity3d = 0
                boundsBoxVb3d = null
                boundsBoxIb3d = null
                boundsBoxMi3d = null
                arHdrIndirectLight = null
                textureBudgetController.clearCpuOnly()
                lightingRig.abandonCpuOnly()
                colorGrading = null
                materials = null
            },
            destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
            abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
            releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
            destroyEngineAndCoreHandles = {
                coreHandles.destroyAll(engine)
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                coreHandles.clearReferences()
                Log.e(TAG, "Abandoned stalled Filament teardown in ArSpatialInspectorRenderer at $stage")
            },
        )
    }

    internal fun scheduleNextFrame() {
        if (destroyed || !started || paused || !surfaceLease.ready || frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    internal fun cancelScheduledFrame() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(this)
            frameScheduled = false
        }
    }

    internal fun recreateSwapChain(holder: SurfaceHolder, generation: Long) {
        val surface = holder.surface
        if (surface == null || !surface.isValid) return
        val _ = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed || !surfaceLease.isCurrentReady(holder, generation),
                isSurfaceValid = surface.isValid && holder.surface === surface,
                create = { engine.createSwapChain(surface) },
                onFailure = { t ->
                    Log.w(TAG, "Failed to create Filament SwapChain in ArSpatialInspectorRenderer", t)
                },
            )
        }
        updateViewportAndProjection()
    }

    internal fun updateViewportAndProjection() {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        view?.viewport = Viewport(0, 0, w, h)
        if (!arModeRequested) {
            val aspect = w.toDouble() / h.toDouble()
            camera?.setProjection(
                BuildStudioCameraState.DEFAULT_FOV_DEGREES.toDouble(),
                aspect,
                NEAR_PLANE_3D_METERS.toDouble(),
                FAR_PLANE_3D_METERS.toDouble(),
                Camera.Fov.VERTICAL,
            )
        }
    }

    internal fun applyFramePassPolicy(policy: ArSpatialInspectorFramePassPolicy) {
        val activeView = view ?: return
        val activeRenderer = renderer ?: return
        if (appliedFramePassPolicy == policy) return
        activeView.blendMode = if (policy.translucentMainView) {
            View.BlendMode.TRANSLUCENT
        } else {
            View.BlendMode.OPAQUE
        }
        activeRenderer.clearOptions = Renderer.ClearOptions().apply {
            clear = policy.clearSwapChain
            clearColor = doubleArrayOf(0.0, 0.0, 0.0, policy.clearAlpha)
            discard = policy.discardBeforeClear
        }
        appliedFramePassPolicy = policy
    }

    internal fun step3dOrbitStudioFrame() {
        val sc = scene ?: return
        setFloorGridVisible(true)
        if (lightingDirty) {
            lightingDirty = false
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            applyStudioLighting()
        }
        sc.skybox = lightingRig.skybox
        applyFramePassPolicy(
            resolveArInspectorFramePassPolicy(
                arModeRequested = false,
                arCoreSessionActive = false,
                hasSubmittedCameraFrame = false,
            ),
        )
        update3dFallbackBoundsWireframe()
        updateViewportAndProjection()
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    internal fun buildFloorGrid() = floorGrid.build(
        engine,
        scene,
        materials,
        currentLighting(),
        composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f, 1f, 1f),
        postProcessingSupported,
    )

    internal fun setFloorGridVisible(visible: Boolean) = floorGrid.setVisible(scene, visible)

    internal fun clearFloorGrid() = floorGrid.clear(engine, scene)

    internal val trimHost: FilamentBuildStudioTrimHost<Texture> = FilamentEngineBuildStudioTrimHost(
        engine = engine,
        logTag = TAG,
        logScope = "AR inspector",
        materialsProvider = { materials },
        stagingBufferPool = stagingBufferPool,
        textureLoadQueue = textureLoadQueue,
        onCancelTextureLoadJobs = { textureLoadJob = textureLoadJob?.cancel().let { null } },
        onClearSceneGeometry = { clearSubjectGeometry() },
        onReclaimRetiredMaterials = { reclaimUnusedRetiredMaterials() },
        onMarkSceneGeometryDirty = { subjectGeometryDirty = true },
        onRequestPostDrainFrame = { fromStopped ->
            if (!fromStopped && started && !paused && swapChainCoordinator.windowSwapChain != null) scheduleNextFrame()
        },
    )

    private fun recordAndSkipFrame(
        frameTimeNanos: Long,
        hint: Renderer.SkipFrameHint,
    ) {
        val activeRenderer = renderer ?: return
        if (destroyed) return
        skipFrameStats.record(hint)
        activeRenderer.skipFrame(frameTimeNanos, hint)
    }

    internal fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        val _ = reclaimFilamentMemoryOnTrimIfNeeded(
            destroyed = destroyed,
            hasRenderer = renderer != null,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            inFrame = false,
            onSkipFrame = ::recordAndSkipFrame,
        )
        val _ = trimCoordinator.drainTrim(tier, trimHost, textureLoadQueue, trimDispatcher, fromStoppedHandler) {
            if (arCoreSessionActive || arCoreEglBridge != null || arCoreSceneLayer != null) deactivateArCoreSession()
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            lightingDirty = true
        }
    }

    internal fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val _ = trimCoordinator.drainGpuCacheFlush(pendingGpuCacheFlush, trimHost, textureLoadQueue, fromStoppedHandler) { completed ->
            if (!completed) {
                stoppedGpuCacheFlushRetries.scheduleAfterTimeout(fromStoppedHandler, started && !paused && frameScheduled, destroyed, ::scheduleStoppedGpuCacheFlushDrain)
            } else {
                stoppedGpuCacheFlushRetries.reset()
            }
        }
    }

    internal fun currentLighting(): Lighting {
        val preset = DressingRoomLightingPreset.SOFT_STUDIO
        return Lighting(
            lightDir = floatArrayOf(-preset.keyDirection[0], -preset.keyDirection[1], -preset.keyDirection[2]),
            lightColor = preset.keyColor,
            ambient = preset.ambientSh,
        )
    }

    companion object {
        internal const val TAG = "ArSpatialInspector"
        private const val NEAR_PLANE_3D_METERS = 0.05f
        private const val FAR_PLANE_3D_METERS = 500.0f
        internal const val AR_INDIRECT_LIGHT_INTENSITY = 28_000f
        internal const val MAX_PRIM_FACES = 9

        internal fun defaultOrbitCameraFor(subject: ArSpatialInspectorSubject): BuildStudioCameraState {
            val center = Vec3(0f, 0f, subject.boundsSizeMeters.z * 0.5f)
            val radius = max(0.35f, subject.boundingRadiusMeters)
            return BuildStudioCameraState.reset().focusOn(center, radius)
        }
    }
}
