package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedSubObjectOverlay
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Standalone, strictly offline Filament 3D renderer for Build Studio prim and linkset staging.
 *
 * Modeled on [OfflineDressingRoomRenderer]:
 * - Initializes an isolated Filament [Engine] via [createFilamentEngineWithFallback] and
 *   [FilamentEngineConfigFactory.createEngine] using [FilamentEngineWorkload.BUILD_STUDIO]
 *   (20 MiB arena ceiling on constrained devices).
 * - Manages [TextureView] / [SurfaceTexture] / [SwapChain] creation and teardown through
 *   [SwapChainLifecycleCoordinator] and [destroyFilamentRendererBounded] without main-thread ANRs.
 * - Renders a procedural studio floor grid at `z = 0`, three-point studio lighting, and all prims
 *   and linksets from its private offline [SceneStore] via [PrimVolume.build] and [Materials].
 * - Wires [SharedWorldPickingSupport] + [WorldPicker] and [ViewportGizmoController] directly to
 *   the private [SceneStore] with zero `ViewerSession` or network dependencies.
 */
class OfflineBuildStudioRenderer(
    internal val context: Context,
    deviceTier: DeviceTier,
    internal val memoryBudgetProfile: MemoryBudgetProfile,
    internal val assetCacheManager: AssetCacheManager? = null,
    internal val localAssetStore: StudioLocalAssetStore? = null,
    internal val gridKey: String = GridCacheKey.DEFAULT,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    settings: StudioRenderSettings = StudioRenderSettings(),
    internal val gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    val session: OfflineBuildStudioSession = OfflineBuildStudioSession(),
    private val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = { null },
    private val projectMeshBytesProvider: (UUID) -> ByteArray? = { null },
    private val projectSculptBytesProvider: (UUID) -> ByteArray? = { null },
    internal val editableMeshProvider: (Long) -> EditableStudioMesh? = { null },
    assetResolver: BuildStudioAsyncAssetResolver? = null,
) : TextureView.SurfaceTextureListener,
    Choreographer.FrameCallback,
    BuildStudioViewportRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    internal val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var currentSettings: StudioRenderSettings = settings

    @Volatile
    internal var started = false

    @Volatile
    internal var destroyed = false

    @Volatile
    internal var teardownAbandoned: Boolean = false

    @Volatile
    internal var cameraState: BuildStudioCameraState = BuildStudioCameraState.reset()

    @Volatile
    internal var lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO

    @Volatile
    private var lightingDirty: Boolean = true

    @Volatile
    internal var sceneGeometryDirty: Boolean = true

    internal val dirtyPrimGeometryIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile
    internal var sceneTransformsDirty: Boolean = false

    @Volatile
    private var stageAnchorDirty: Boolean = true

    private var stageAnchor: BuildStudioStageAnchor = resolveBuildStudioStageAnchor(
        scene = session.scene,
        cameraTarget = cameraState.target,
    )

    internal var appliedCoreLitMaterialGeneration: Int = -1

    private val pendingTrim = PendingTrimSignal()
    private val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    private val pendingGpuCacheFlushDrainScheduled = AtomicBoolean(false)
    private val pendingGpuCacheFlushDrainRunnable: Runnable = Runnable {
        pendingGpuCacheFlushDrainScheduled.set(false)
        if (!destroyed) {
            drainPendingGpuCacheFlush(fromStoppedHandler = true)
        }
    }
    private val pendingDeviceTier = PendingDeviceTierSignal()
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context).apply {
        updateAppBatterySaver(settings.batterySaverEnabled)
    }
    private val vsyncController = AdaptiveVSyncController()
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val performanceHintController = RenderPerformanceHintController.create(context)
    internal val skipFrameStats = FilamentSkipFrameStatsTracker()
    private var appliedDisplayTelemetry: DisplayPowerTelemetry? = null
    internal var appliedRenderProfile: BuildStudioRenderProfile? = null
    private var vsyncDirty: Boolean = true
    private var profileDirty: Boolean = true

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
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
            Log.w(TAG, "Filament Vulkan init failed in OfflineBuildStudioRenderer; falling back to OpenGL ES", t)
        },
    )
    internal val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason

    internal val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)

    internal val litMaterialSupported: Boolean = postProcessingSupported

    private val initialPowerState: DevicePowerState = displayPowerMonitor.telemetry.value.powerState
    internal val initialRenderProfile: BuildStudioRenderProfile = resolveBuildStudioRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = initialPowerState.effectiveBatterySaver,
        thermalTier = initialPowerState.thermalTier,
        gameMode = initialPowerState.gameMode,
    )
    private var currentVSyncDecision: VSyncDecision = vsyncController.resolve(
        mode = settings.vsyncMode,
        displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
        power = initialPowerState,
        userFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = settings.frameRateCap,
            capTo30Fps = initialRenderProfile.capTo30Fps,
        ),
        deviceTier = deviceTier,
    )

    internal val framePacer: BuildStudioFramePacer = BuildStudioFramePacer(
        capTo30Fps = initialRenderProfile.capTo30Fps,
        scheduleFrame = { Choreographer.getInstance().postFrameCallback(this) },
        cancelFrame = { Choreographer.getInstance().removeFrameCallback(this) },
        initialVSyncDecision = currentVSyncDecision,
    )

    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { framePacer.isFrameScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val coreHandles = FilamentCoreHandles<Renderer, Scene, View, Camera>()
    private val renderer: Renderer? get() = coreHandles.renderer
    internal val scene: Scene? get() = coreHandles.scene
    private val view: View? get() = coreHandles.view
    internal val camera: Camera? get() = coreHandles.camera
    internal var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    private val shadowCatcherFloor = OfflineStudioShadowCatcherFloor(
        context = context,
        sizeMeters = OfflineStudioShadowCatcherFloor.BUILD_STUDIO_FLOOR_SIZE_METERS,
        initialFloorZ = stageAnchor.shadowFloorZ,
        initialCenterX = stageAnchor.floorOrigin.x,
        initialCenterY = stageAnchor.floorOrigin.y,
    )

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
    internal val textureDestroyer = FilamentTextureDestroyer(engine)
    internal val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    internal val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    internal val splitClearcoatGpuCache: FilamentSplitClearcoatCache = FilamentSplitClearcoatCache(
        engine = engine,
        textureDestroyer = textureDestroyer,
        maxEntries = memoryBudgetProfile.gpuSplitClearcoatCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitClearcoatCacheBytes,
    ).apply {
        onBeforeDestroyTexture = { tex -> materials?.onBeforeDestroyTexture(tex, null) }
    }
    internal val splitSheenGpuCache: FilamentSplitSheenCache = FilamentSplitSheenCache(
        engine = engine,
        supportsSrgb8A8 = supportsSrgbTextureUpload,
        textureDestroyer = textureDestroyer,
        maxEntries = memoryBudgetProfile.gpuSplitSheenCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitSheenCacheBytes,
    ).apply {
        onBeforeDestroyTexture = { tex -> materials?.onBeforeDestroyTexture(tex, null) }
    }
    internal val attemptedSplitClearcoatKeys = LinkedHashSet<app.linkpoint.viewer.world.shared.SplitClearcoatKey>()
    internal val attemptedSplitSheenKeys = LinkedHashSet<app.linkpoint.viewer.world.shared.SplitSheenKey>()
    internal val splitExtendedPackScheduler =
        BuildStudioSplitExtendedPbrPackScheduler<PackedClearcoatResult, PackedSheenResult>()
    internal val textureLoadQueue = BuildStudioTextureLoadQueue()
    internal val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
    internal val assetResolver: BuildStudioAsyncAssetResolver = assetResolver ?: BuildStudioAsyncAssetResolver(
        projectBaseMaterialProvider = projectBaseMaterialProvider,
        projectMeshBytesProvider = projectMeshBytesProvider,
        projectSculptBytesProvider = projectSculptBytesProvider,
        assetCacheManager = assetCacheManager,
        effectiveGridKeyProvider = ::effectiveGridKey,
        deviceTierProvider = { this.deviceTier },
        memoryBudgetProfile = memoryBudgetProfile,
    )
    internal var textureLoadJob: Job? = null
    internal var assetResolutionJob: Job? = null
    private var extendedPbrMaterialsJob: Job? = null
    internal var activeRequiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap()
    internal var activeRequiredUsages: Map<UUID, Set<TextureUsage>> = emptyMap()

    internal val floorGrid = OfflineStudioFloorGrid(StudioFloorGridPalette.BUILD_STUDIO)
    internal val arrayGhostOverlayRenderer = FilamentArrayGhostOverlayRenderer()
    internal val sitTargetGhostOverlayRenderer = FilamentSitTargetGhostOverlayRenderer()
    internal val particleDelegate = OfflineBuildStudioParticleDelegate(this)

    @Volatile
    private var arrayGhostPreview: ProceduralArrayGhostPreview? = null

    @Volatile
    private var sitTargetGhostPreview: SitTargetGhostPreview? = null

    @Volatile
    internal var particlePreviewOverride: ParticlePreviewOverride? = null

    internal val uploadedPrimsByLocalId = LinkedHashMap<Long, UploadedStudioPrim<GpuFace>>()
    internal val primLightEntitiesByLocalId = LinkedHashMap<Long, Int>()
    internal val primLightEntities = ArrayList<Int>()

    @Volatile
    private var attachedTextureView: TextureView? = null
    private var attachedSurfaceTexture: SurfaceTexture? = null
    private var attachedSurface: Surface? = null
    private var width: Int = 1
    private var height: Int = 1

    private val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            val _ = swapChainCoordinator.drainPending()
        }
    }
    private val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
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

    override val gizmoState: StateFlow<ProjectedGizmoState>
        get() = session.gizmoState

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
            this.scene = this@OfflineBuildStudioRenderer.scene
            this.camera = this@OfflineBuildStudioRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            isScreenSpaceRefractionEnabled = initialRenderProfile.screenSpaceRefractionEnabled
            if (postProcessingSupported) {
                colorGrading = buildStudioColorGrading(engine)
                this.colorGrading = this@OfflineBuildStudioRenderer.colorGrading
            }
        }
        applyRenderProfileToView(initialRenderProfile)
        appliedRenderProfile = initialRenderProfile
        profileDirty = false
        applyStudioLighting(lightingPreset)
        buildFloorGrid()
        scheduleExtendedPbrMaterialAttachment()
    }

    private fun scheduleExtendedPbrMaterialAttachment() {
        if (destroyed) return
        val mats = materials ?: return
        val loaded = buildSet {
            if (mats.isPrimLitExtReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
            }
            if (mats.isPrimLitExtMaskReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)
            }
            if (mats.isPrimLitExtBlendReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)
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
                        sceneGeometryDirty = true
                        framePacer.markDirty(started = started, destroyed = destroyed)
                    }
                }
            }
        }
    }

    override fun attach(textureView: TextureView) {
        if (destroyed) return
        if (attachedTextureView === textureView) return
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedTextureView,
            newSurface = textureView,
            holderOf = { it },
            removeCallback = { view ->
                if (view.surfaceTextureListener === this) {
                    view.surfaceTextureListener = null
                }
            },
            addCallback = { view ->
                view.surfaceTextureListener = this
            },
            onReplaceSurface = {
                surfaceFrameRateApplier.reset()
                framePacer.resetPresentationPacing()
                releaseAttachedSurfaceAndSwapChain()
            },
            onAttachSurface = { nextTextureView ->
                attachedTextureView = nextTextureView
                displayPowerMonitor.start(nextTextureView.display)
                vsyncDirty = true
                profileDirty = true
            },
        )
        val surfaceTexture = textureView.surfaceTexture
        if (textureView.isAvailable && surfaceTexture != null) {
            width = textureView.width.coerceAtLeast(1)
            height = textureView.height.coerceAtLeast(1)
            recreateSwapChain(surfaceTexture)
        }
        if (!started) {
            started = true
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setPaused(paused: Boolean) {
        framePacer.setPaused(paused = paused, started = started, destroyed = destroyed)
        if (paused) {
            particleDelegate.onPaused()
            trimDispatcher.onStopped()
        }
    }

    override fun updateCamera(next: BuildStudioCameraState) {
        if (cameraState == next) return
        cameraState = next
        if (shouldMarkBuildStudioStageAnchorDirtyForCamera(stageAnchor, next.target)) {
            stageAnchorDirty = true
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setLightingPreset(preset: DressingRoomLightingPreset) {
        if (lightingPreset == preset) return
        lightingPreset = preset
        lightingDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    /** Marks prim geometry/materials/linkset membership dirty (triggers a prim scene rebuild on next frame). */
    override fun markSceneGeometryDirty() {
        sceneGeometryDirty = true
        assetResolver.pruneUnreferenced(session.scene.snapshot())
        assetResolver.clearMisses()
        framePacer.markDirty(started = started, destroyed = destroyed)
        scheduleAsyncAssetResolution()
        scheduleCachedTextureLoads()
    }

    /** Marks only prim transforms dirty (updates Filament transforms in-place without rebuilding geometry). */
    override fun markSceneTransformsDirty() {
        sceneTransformsDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun configureGizmo(config: ViewportGizmoConfig) {
        val previousSelected = session.selectedLocalIds
        session.configureGizmo(config)
        val nextSelected = session.selectedLocalIds
        if (nextSelected != previousSelected) {
            if (nextSelected.any { it !in uploadedPrimsByLocalId }) {
                sceneGeometryDirty = true
            }
            scheduleAsyncAssetResolution()
            scheduleCachedTextureLoads()
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
        session.setGizmoCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = transform@{ updates, isFinal, beforePositions ->
                    if (session.gizmoController.isMeasureMode) return@transform
                    markSceneTransformsDirty()
                    callbacks?.onBuildTransformApply?.invoke(updates, isFinal, beforePositions)
                },
                onPoserSelectBone = { bone ->
                    callbacks?.onPoserSelectBone?.invoke(bone)
                },
                onPoserBoneDrag = { bone, rot, isFinal ->
                    callbacks?.onPoserBoneDrag?.invoke(bone, rot, isFinal)
                },
                onMeasurePinDrag = { pin, worldPoint, isFinal ->
                    callbacks?.onMeasurePinDrag?.invoke(pin, worldPoint, isFinal)
                },
                onHapticEvent = { haptic ->
                    callbacks?.onHapticEvent?.invoke(haptic)
                },
                onBuildTransformCancel = {
                    callbacks?.onBuildTransformCancel?.invoke()
                },
                onSubObjectTranslate = { localId, localDelta, isFinal ->
                    callbacks?.onSubObjectTranslate?.invoke(localId, localDelta, isFinal)
                    markPrimGeometryDirty(localId)
                },
                onSubObjectTranslateCancel = {
                    callbacks?.onSubObjectTranslateCancel?.invoke()
                    framePacer.markDirty(started = started, destroyed = destroyed)
                },
            ),
        )
    }

    override val subObjectOverlayState: StateFlow<ProjectedSubObjectOverlay>
        get() = session.subObjectOverlayState

    override fun markPrimGeometryDirty(localId: Long) {
        if (destroyed) return
        val _ = dirtyPrimGeometryIds.add(localId)
        session.reprojectSubObjectOverlay()
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun configureSubObjectOverlay(
        localId: Long?,
        mode: SubObjectEditMode,
        selectedIds: Set<Int>,
    ) {
        session.configureSubObjectOverlay(localId, mode, selectedIds)
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun pickSubObjectAtPixels(
        xPx: Float,
        yPx: Float,
        density: Float,
    ): Int? = session.pickSubObjectAtPixels(xPx, yPx, density)

    fun onStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = session.onStylusHover(action, xPx, yPx)

    override fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int,
    ): Boolean = session.onGizmoGrabDown(xPx, yPx, toolType)

    override fun onGizmoGrabMove(xPx: Float, yPx: Float) {
        session.onGizmoGrabMove(xPx, yPx)
        if (!session.gizmoController.isMeasureMode) {
            markSceneTransformsDirty()
        }
    }

    override fun onGizmoGrabUp(xPx: Float, yPx: Float) {
        session.onGizmoGrabUp(xPx, yPx)
        if (!session.gizmoController.isMeasureMode) {
            markSceneTransformsDirty()
        }
    }

    override fun onGizmoGrabCancel() {
        session.onGizmoGrabCancel()
        if (!session.gizmoController.isMeasureMode) {
            markSceneTransformsDirty()
        }
    }

    override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = session.pickAtPixels(
        xPx = xPx,
        yPx = yPx,
        viewportWidth = width,
        viewportHeight = height,
        cameraState = cameraState,
        fovYDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
    )

    override fun selectInMarqueePixels(
        rect: app.linkpoint.viewer.world.shared.MarqueeSelectionRect,
        candidateFilter: ((app.linkpoint.core.scene.SimObject, app.linkpoint.core.scene.Vec3) -> Boolean)?,
        selectBySurrounding: Boolean,
    ): List<Long> = session.selectInMarqueePixels(
        rect = rect,
        viewportWidth = width,
        viewportHeight = height,
        cameraState = cameraState,
        fovYDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
        candidateFilter = candidateFilter,
        selectBySurrounding = selectBySurrounding,
    )

    override fun pickGroundPlaneAtPixels(xPx: Float, yPx: Float): app.linkpoint.core.scene.Vec3? = session.pickGroundPlaneAtPixels(
        xPx = xPx,
        yPx = yPx,
        viewportWidth = width,
        viewportHeight = height,
        cameraState = cameraState,
        fovYDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
    )

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) {
        if (destroyed) return
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
        if (pendingGpuCacheFlush.isPending && !framePacer.isFrameScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
    }

    private fun scheduleStoppedGpuCacheFlushDrain() {
        if (!destroyed && pendingGpuCacheFlushDrainScheduled.compareAndSet(false, true)) {
            val _ = mainHandler.post(pendingGpuCacheFlushDrainRunnable)
        }
    }

    override fun applyDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        pendingDeviceTier.request(tier)
        if (!framePacer.isFrameScheduled) {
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
        profileDirty = true
        if (vsyncChanged) {
            vsyncController.resetLoadState()
            vsyncDirty = true
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
        if (!framePacer.isFrameScheduled) {
            val _ = mainHandler.post {
                if (!destroyed && !framePacer.isFrameScheduled) {
                    syncVSyncAndDisplayInfo()
                }
            }
        }
    }

    private fun drainPendingDeviceTier() {
        val nextTier = pendingDeviceTier.consume() ?: return
        if (nextTier == deviceTier) return
        val previousTier = deviceTier
        deviceTier = nextTier
        val previousCoreLitGeneration = materials?.coreLitMaterialGeneration
        materials?.updateDeviceTier(nextTier)
        val coreLitSwapped = materials?.let { mats ->
            previousCoreLitGeneration != null && mats.coreLitMaterialGeneration != previousCoreLitGeneration
        } == true
        vsyncController.resetLoadState()
        vsyncDirty = true
        profileDirty = true
        syncRenderProfile()
        syncVSyncAndDisplayInfo()
        val prioritizedPrims = prioritizedDrawnPrims()
        val prioritizedTextureIds = collectActiveBuildStudioTextureIds(
            objects = prioritizedPrims,
            overridesForObject = session.scene::overridesFor,
            baseMaterialLookup = ::lookupCachedBaseMaterial,
            legacyMaterialsForObject = session.scene::localLegacyMaterialsFor,
            particlePreviewOverride = particlePreviewOverride,
        )
        assetResolver.enforceBudget(
            deviceTier = nextTier,
            prioritizedObjects = prioritizedPrims,
        )
        val evictedTextures = textureBudgetController.enforceTierCap(
            deviceTier = nextTier,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio tier-cap eviction ($nextTier); deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                particleDelegate.onBeforeDestroyTexture(tex)
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            prioritizedTextureIds = prioritizedTextureIds,
        )
        val previousExtendedPbrEnabled = isBuildStudioExtendedPbrEnabled(previousTier, allowLit = litMaterialSupported)
        val nextExtendedPbrEnabled = isBuildStudioExtendedPbrEnabled(nextTier, allowLit = litMaterialSupported)
        applyBuildStudioTierTransitionCleanup(
            evictedTextures = evictedTextures,
            coreLitSwapped = coreLitSwapped,
            nextExtendedPbrEnabled = nextExtendedPbrEnabled,
            clearSplitExtendedPbr = {
                extendedPbrMaterialsJob?.cancel()
                extendedPbrMaterialsJob = null
                splitExtendedPackScheduler.invalidate()
                val clearedCount = splitClearcoatGpuCache.size + splitSheenGpuCache.size
                splitClearcoatGpuCache.clear()
                splitSheenGpuCache.clear()
                attemptedSplitClearcoatKeys.clear()
                attemptedSplitSheenKeys.clear()
                clearedCount
            },
            reclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials,
            scheduleExtendedPbrAttachment = ::scheduleExtendedPbrMaterialAttachment,
        )
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        sceneGeometryDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
        if ((upgraded || previousExtendedPbrEnabled != nextExtendedPbrEnabled) &&
            swapChainCoordinator.windowSwapChain != null &&
            !framePacer.isPaused
        ) {
            scheduleCachedTextureLoads()
        }
    }

    private val trimHost: FilamentBuildStudioTrimHost<Texture> = FilamentEngineBuildStudioTrimHost(
        engine = engine,
        logTag = TAG,
        logScope = "build studio",
        materialsProvider = { materials },
        stagingBufferPool = stagingBufferPool,
        textureLoadQueue = textureLoadQueue,
        onCancelTextureLoadJobs = {
            textureLoadJob?.cancel()
            textureLoadJob = null
            splitExtendedPackScheduler.invalidate()
            assetResolutionJob?.cancel()
            assetResolutionJob = null
        },
        onClearSceneGeometry = {
            clearPrimScene()
            particleDelegate.clearGpuResources()
            scene?.let { arrayGhostOverlayRenderer.clearGpuResources(engine, it) }
            scene?.let { sitTargetGhostOverlayRenderer.clearGpuResources(engine, it) }
        },
        onEvictAuxiliaryGpuTextures = {
            val evictedCount = splitClearcoatGpuCache.size + splitSheenGpuCache.size
            splitClearcoatGpuCache.clear()
            splitSheenGpuCache.clear()
            attemptedSplitClearcoatKeys.clear()
            attemptedSplitSheenKeys.clear()
            textureDestroyer.flushAll()
            evictedCount
        },
        onReclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials,
        onClearSessionCaches = {
            attemptedSplitClearcoatKeys.clear()
            attemptedSplitSheenKeys.clear()
            session.clearCaches()
            this.assetResolver.clearAll()
        },
        onMarkSceneGeometryDirty = { sceneGeometryDirty = true },
        onRequestPostDrainFrame = { _ ->
            if (
                shouldRequestPostDrainFrame(
                    started = started,
                    paused = framePacer.isPaused,
                    hasSwapChain = swapChainCoordinator.windowSwapChain != null,
                )
            ) {
                framePacer.markDirty(started = started, destroyed = destroyed)
            }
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

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        if (tier.isAggressive) {
            destroy()
            return
        }
        val _ = reclaimFilamentMemoryOnTrimIfNeeded(
            destroyed = destroyed,
            hasRenderer = renderer != null,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            inFrame = false,
            onSkipFrame = ::recordAndSkipFrame,
        )
        val _ = trimCoordinator.drainTrim(
            tier = tier,
            host = trimHost,
            textureLoadQueue = textureLoadQueue,
            trimDispatcher = trimDispatcher,
            fromStoppedHandler = fromStoppedHandler,
        )
    }

    private fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val _ = trimCoordinator.drainGpuCacheFlush(
            pendingSignal = pendingGpuCacheFlush,
            host = trimHost,
            textureLoadQueue = textureLoadQueue,
            fromStoppedHandler = fromStoppedHandler,
        )
    }

    private fun applyRenderProfileToView(profile: BuildStudioRenderProfile) {
        val activeView = view ?: return
        val resProfile = profile.resolutionProfile
        val spatialUpscalingActive = resProfile.spatialUpscalingActive
        activeView.isScreenSpaceRefractionEnabled = profile.screenSpaceRefractionEnabled
        activeView.antiAliasing = if (profile.antiAliasingEnabled && !spatialUpscalingActive) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        applyFilamentViewBufferAndDithering(
            view = activeView,
            hdrColorBufferQuality = profile.hdrColorBufferQuality,
            dithering = if (spatialUpscalingActive) FilamentDithering.NONE else profile.dithering,
        )
        activeView.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = resProfile.enabled
            minScale = resProfile.minScale
            maxScale = resProfile.maxScale
            homogeneousScaling = resProfile.homogeneousScaling
            quality = resProfile.upscalingQuality.toFilamentViewQualityLevel()
            sharpness = resProfile.upscalingSharpness
        }
        applyStudioViewShadowAndSsao(
            view = activeView,
            shadowsEnabled = profile.shadowsEnabled,
            ssaoEnabled = profile.ssaoEnabled,
            ssaoResolution = profile.ssaoResolution,
            ssaoQuality = profile.ssaoQuality,
        )
        lightingRig.setKeyLightShadows(
            engine = engine,
            enabled = profile.shadowsEnabled,
            shadowMapSize = profile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
        )
        shadowCatcherFloor.setVisible(
            engine = engine,
            scene = scene,
            visible = profile.shadowsEnabled,
        )
        val _ = materials?.setAnisotropy(profile.anisotropyLevel)
    }

    private fun syncRenderProfile() {
        val powerState = displayPowerMonitor.telemetry.value.powerState
        val nextProfile = resolveBuildStudioRenderProfile(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            batterySaverEnabled = powerState.effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            gameMode = powerState.gameMode,
        )
        val previousProfile = appliedRenderProfile
        if (!profileDirty && nextProfile == previousProfile) return
        profileDirty = false
        appliedRenderProfile = nextProfile
        applyRenderProfileToView(nextProfile)
        if (
            previousProfile != null &&
            previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled
        ) {
            markSceneGeometryDirty()
        }
    }

    private fun syncVSyncAndDisplayInfo() {
        val r = renderer ?: return
        val telemetry = displayPowerMonitor.telemetry.value
        val telemetryChanged = telemetry != appliedDisplayTelemetry
        if (telemetryChanged || profileDirty) {
            syncRenderProfile()
        }
        val forceSync = vsyncDirty
        if (!telemetryChanged && !forceSync) return
        if (telemetryChanged) {
            r.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
            appliedDisplayTelemetry = telemetry
        }
        val activeProfile = appliedRenderProfile ?: initialRenderProfile
        val settings = currentSettings
        val effectiveFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = settings.frameRateCap,
            capTo30Fps = activeProfile.capTo30Fps,
        )
        val decision = vsyncController.resolve(
            mode = settings.vsyncMode,
            displayRefreshHz = telemetry.refreshRateHz,
            power = telemetry.powerState,
            userFrameRateCap = effectiveFrameRateCap,
            deviceTier = deviceTier,
        )
        if (decision != currentVSyncDecision || forceSync) {
            currentVSyncDecision = decision
            framePacer.updateVSyncDecision(decision)
            r.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
            surfaceFrameRateApplier.apply(attachedSurface, decision)
            performanceHintController.updateTargetFps(decision.targetFps)
        }
        val powerState = telemetry.powerState
        val preferPowerEfficiency = SharedFramePacingCoordinator.resolvePreferPowerEfficiency(
            effectiveBatterySaver = powerState.effectiveBatterySaver,
            powerState = powerState,
        )
        performanceHintController.setPreferPowerEfficiency(preferPowerEfficiency)
        vsyncDirty = false
    }

    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, attachedTextureView?.surfaceTexture)) {
            return
        }
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        displayPowerMonitor.start(attachedTextureView?.display)
        surfaceFrameRateApplier.reset()
        framePacer.resetPresentationPacing()
        vsyncDirty = true
        profileDirty = true
        recreateSwapChain(surfaceTexture)
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        view?.viewport = Viewport(0, 0, this.width, this.height)
        updateProjection()
        displayPowerMonitor.updateDisplay(attachedTextureView?.display)
        vsyncDirty = true
        profileDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return true
        displayPowerMonitor.stop()
        surfaceFrameRateApplier.reset()
        framePacer.resetPresentationPacing()
        releaseAttachedSurfaceAndSwapChain()
        trimDispatcher.onStopped()
        if (pendingGpuCacheFlush.isPending && !framePacer.isFrameScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        if (swapChainCoordinator.hasPendingDestroy) {
            val _ = swapChainCoordinator.drainPending()
        }
        if (pendingTrim.isPending) {
            drainPendingTrim(fromStoppedHandler = false)
            if (destroyed) return
        }
        if (pendingGpuCacheFlush.isPending) {
            drainPendingGpuCacheFlush(fromStoppedHandler = false)
        }
        drainPendingDeviceTier()
        syncVSyncAndDisplayInfo()
        val sc = swapChainCoordinator.windowSwapChain
        val r = renderer
        val v = view
        if (sc != null && r != null && v != null && started && !framePacer.isPaused) {
            val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = textureLoadJob?.isActive == true || textureLoadQueue.isBatchRunning,
                startTextureLoad = {
                    scheduleAsyncAssetResolution()
                    scheduleCachedTextureLoads()
                },
            )
        }
        val _ = framePacer.onDoFrame(
            frameTimeNanos = frameTimeNanos,
            started = started,
            destroyed = destroyed,
            hasSurface = sc != null && r != null && v != null,
            onSkippedFrame = { vsyncTimeNanos, reason ->
                val _ = skipFilamentFrameIfAlive(
                    destroyed = destroyed,
                    hasRenderer = r != null,
                    frameTimeNanos = vsyncTimeNanos,
                    reason = reason,
                    onSkipFrame = ::recordAndSkipFrame,
                )
            },
            renderFrame = {
                val activeSc = sc ?: return@onDoFrame false
                val activeRenderer = r ?: return@onDoFrame false
                val activeView = v ?: return@onDoFrame false
                val workStartNs = System.nanoTime()

                val needsStageAnchorRefresh = stageAnchorDirty || sceneGeometryDirty || sceneTransformsDirty
                if (lightingDirty) {
                    lightingDirty = false
                    if (needsStageAnchorRefresh) {
                        stageAnchorDirty = false
                        syncStageAnchorInPlace(updateLightingRig = false)
                    }
                    applyStudioLighting(lightingPreset)
                }
                val currentCoreLitGeneration = materials?.coreLitMaterialGeneration
                if (
                    currentCoreLitGeneration != null &&
                    WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                        appliedCoreLitGeneration = appliedCoreLitMaterialGeneration,
                        currentCoreLitGeneration = currentCoreLitGeneration,
                    )
                ) {
                    sceneGeometryDirty = true
                }
                if (sceneGeometryDirty) {
                    sceneGeometryDirty = false
                    sceneTransformsDirty = false
                    dirtyPrimGeometryIds.clear()
                    rebuildPrimScene()
                    stageAnchorDirty = true
                } else {
                    if (dirtyPrimGeometryIds.isNotEmpty()) {
                        drainDirtyPrimGeometryRebuilds(
                            dirtyPrimGeometryIds = dirtyPrimGeometryIds,
                            rebuildSinglePrim = ::rebuildSinglePrim,
                            reclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials,
                            markStageAnchorDirty = { stageAnchorDirty = true },
                        )
                    }
                    if (sceneTransformsDirty) {
                        sceneTransformsDirty = false
                        syncPrimTransformsInPlace()
                        stageAnchorDirty = true
                    }
                }
                if (stageAnchorDirty) {
                    stageAnchorDirty = false
                    syncStageAnchorInPlace(updateLightingRig = true)
                }
                val activeScene = scene
                val activeMaterials = materials
                if (activeScene != null && activeMaterials != null) {
                    arrayGhostOverlayRenderer.sync(
                        engine = engine,
                        scene = activeScene,
                        tm = engine.transformManager,
                        materials = activeMaterials,
                        lighting = currentLighting(),
                        preview = arrayGhostPreview,
                    )
                    sitTargetGhostOverlayRenderer.sync(
                        engine = engine,
                        scene = activeScene,
                        tm = engine.transformManager,
                        materials = activeMaterials,
                        lighting = currentLighting(),
                        preview = sitTargetGhostPreview,
                    )
                }

                updateCameraTransform()
                val keepAnimatingParticles = particleDelegate.stepParticles(frameTimeNanos)
                framePacer.setContinuousAnimation(
                    active = keepAnimatingParticles,
                    started = started,
                    destroyed = destroyed,
                )
                session.updateGizmoFrame(
                    cameraState = cameraState,
                    fovDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
                    nearPlane = NEAR_PLANE_METERS,
                    farPlane = FAR_PLANE_METERS,
                    viewportWidth = width,
                    viewportHeight = height,
                    nowNanos = frameTimeNanos,
                    destroyed = destroyed,
                )

                if (activeRenderer.beginFrame(activeSc, frameTimeNanos)) {
                    val telemetry = appliedDisplayTelemetry ?: displayPowerMonitor.telemetry.value
                    framePacer.computePresentationTimeNanos(
                        frameTimeNanos = frameTimeNanos,
                        telemetry = telemetry,
                    )?.let(activeRenderer::setPresentationTime)
                    activeRenderer.render(activeView)
                    activeRenderer.endFrame()
                    textureDestroyer.onFrameCompleted()
                    val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
                    performanceHintController.reportActualWorkDuration(
                        totalDurationNanos = workNanos,
                        cpuDurationNanos = workNanos,
                        gpuDurationNanos = 0L,
                        workPeriodStartTimestampNanos = workStartNs,
                        targetFps = currentVSyncDecision.targetFps,
                    )
                    true
                } else {
                    false
                }
            },
        )
    }

    private fun recreateSwapChain(surfaceTexture: SurfaceTexture) {
        if (destroyed) return
        if (attachedSurfaceTexture === surfaceTexture && attachedSurface?.isValid == true && swapChainCoordinator.windowSwapChain != null) {
            view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
            updateProjection()
            return
        }
        releaseAttachedSurfaceAndSwapChain()
        val surface = runCatching { Surface(surfaceTexture) }.getOrNull() ?: return
        if (!surface.isValid) {
            surface.release()
            return
        }
        attachedSurfaceTexture = surfaceTexture
        attachedSurface = surface
        val created = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed,
                isSurfaceValid = surface.isValid,
                create = { engine.createSwapChain(surface) },
                onFailure = { t ->
                    Log.w(TAG, "Failed to create Filament SwapChain in OfflineBuildStudioRenderer", t)
                },
            )
        }
        if (created == null && !swapChainCoordinator.hasPendingWindowCreate) {
            releaseAttachedSurface()
            return
        }
        view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        updateProjection()
    }

    private fun releaseAttachedSurfaceAndSwapChain() {
        val _ = swapChainCoordinator.onSurfaceDestroyed()
        releaseAttachedSurface()
    }

    private fun releaseAttachedSurface() {
        attachedSurface?.release()
        attachedSurface = null
        attachedSurfaceTexture = null
    }

    private fun updateProjection() {
        val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
        camera?.setProjection(
            BuildStudioCameraState.DEFAULT_FOV_DEGREES.toDouble(),
            aspect,
            NEAR_PLANE_METERS.toDouble(),
            FAR_PLANE_METERS.toDouble(),
            Camera.Fov.VERTICAL,
        )
    }

    private fun updateCameraTransform() {
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    private fun applyStudioLighting(preset: DressingRoomLightingPreset) {
        val activeProfile = appliedRenderProfile ?: initialRenderProfile
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = preset,
            castKeyShadows = activeProfile.shadowsEnabled,
            shadowMapSize = activeProfile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
            pointLightCenterX = stageAnchor.lightCenter.x,
            pointLightCenterY = stageAnchor.lightCenter.y,
            pointLightCenterZ = stageAnchor.lightCenter.z,
        )
    }

    private fun syncStageAnchorInPlace(updateLightingRig: Boolean) {
        val nextAnchor = resolveBuildStudioStageAnchor(
            scene = session.scene,
            cameraTarget = cameraState.target,
        )
        val previousAnchor = stageAnchor
        stageAnchor = nextAnchor
        val _ = applyBuildStudioStageAnchorUpdate(
            currentAnchor = previousAnchor,
            nextAnchor = nextAnchor,
            updateGridTransform = ::syncFloorGridTransformInPlace,
            updateShadowFloor = { centerX, centerY, floorZ ->
                shadowCatcherFloor.setFloorCenter(
                    engine = engine,
                    nextCenterX = centerX,
                    nextCenterY = centerY,
                    nextFloorZ = floorZ,
                )
            },
            updatePointLightCenter = { lightCenter ->
                if (updateLightingRig) {
                    lightingRig.setPointLightCenter(
                        engine = engine,
                        preset = lightingPreset,
                        centerX = lightCenter.x,
                        centerY = lightCenter.y,
                        centerZ = lightCenter.z,
                    )
                }
            },
        )
    }

    private fun syncFloorGridTransformInPlace(transform: FloatArray) = floorGrid.setTransform(engine, transform)

    private fun buildFloorGrid() = floorGrid.build(
        engine,
        scene,
        materials,
        currentLighting(),
        composeTrsMatrix(stageAnchor.floorOrigin, Quat.IDENTITY, 1f),
        postProcessingSupported,
    )

    private fun clearFloorGrid() = floorGrid.clear(engine, scene)

    override fun setArrayGhostPreview(preview: ProceduralArrayGhostPreview?) {
        arrayGhostPreview = preview
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setSitTargetGhostPreview(preview: SitTargetGhostPreview?) {
        sitTargetGhostPreview = preview
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setParticlePreviewOverride(override: ParticlePreviewOverride?) {
        val previous = particlePreviewOverride
        if (previous == override) return
        particlePreviewOverride = override
        if (previous?.params?.textureId != override?.params?.textureId) {
            scheduleCachedTextureLoads()
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        pendingGpuCacheFlushDrainScheduled.set(false)
        pendingGpuCacheFlush.clear()
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        textureLoadQueue.clear()
        textureLoadJob?.cancel()
        textureLoadJob = null
        splitExtendedPackScheduler.invalidate()
        assetResolutionJob?.cancel()
        assetResolutionJob = null
        extendedPbrMaterialsJob?.cancel()
        extendedPbrMaterialsJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        framePacer.cancelAll()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        session.clearCaches()
        attachedTextureView?.let { view ->
            if (view.surfaceTextureListener === this) {
                view.surfaceTextureListener = null
            }
        }
        attachedTextureView = null
        try {
            val _ = destroyFilamentRendererBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = { ns -> engine.flushAndWait(ns) },
                hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
                onInitialFlushTimeout = { waitedNanos ->
                    Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio renderer destroy")
                },
                onPostSwapChainFlushTimeout = { waitedNanos ->
                    Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio swapchain destroy")
                },
                destroySceneResources = {
                    clearPrimScene()
                    particleDelegate.clearGpuResources()
                    clearFloorGrid()
                    scene?.let { arrayGhostOverlayRenderer.destroy(engine, it) }
                        ?: arrayGhostOverlayRenderer.abandonCpuOnly()
                    scene?.let { sitTargetGhostOverlayRenderer.destroy(engine, it) }
                        ?: sitTargetGhostOverlayRenderer.abandonCpuOnly()
                    shadowCatcherFloor.destroy(engine, scene)
                    lightingRig.destroy(engine, scene)
                    view?.colorGrading = null
                    colorGrading?.let { engine.destroyColorGrading(it) }
                    colorGrading = null
                    materials?.destroy()
                    materials = null
                    splitClearcoatGpuCache.onBeforeDestroyTexture = null
                    splitClearcoatGpuCache.destroy()
                    splitSheenGpuCache.onBeforeDestroyTexture = null
                    splitSheenGpuCache.destroy()
                    attemptedSplitClearcoatKeys.clear()
                    attemptedSplitSheenKeys.clear()
                    val _ = textureBudgetController.evictAll(
                        onBeforeDestroyTexture = {},
                        destroyTexture = { tex -> engine.destroyTexture(tex) },
                    )
                    assetResolver.clearAll()
                    activeRequiredColorSpaces = emptyMap()
                    true
                },
                abandonResourcesCpuOnly = {
                    abandonBuildStudioResourcesCpuOnly()
                },
                flushAllTextures = { textureDestroyer.flushAll() },
                destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
                abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
                releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
                destroyEngineAndCoreHandles = {
                    coreHandles.destroyAll(engine)
                    engine.destroy()
                },
                onAbandonStalledBackend = { stage ->
                    teardownAbandoned = true
                    coreHandles.clearReferences()
                    Log.e(
                        TAG,
                        "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
                    )
                },
            )
        } finally {
            releaseAttachedSurface()
        }
    }

    private fun abandonBuildStudioResourcesCpuOnly() {
        stagingBufferPool.close()
        uploadedPrimsByLocalId.clear()
        primLightEntities.clear()
        primLightEntitiesByLocalId.clear()
        floorGrid.abandonCpuOnly()
        particleDelegate.abandonCpuOnly()
        arrayGhostOverlayRenderer.abandonCpuOnly()
        sitTargetGhostOverlayRenderer.abandonCpuOnly()
        textureLoadQueue.clear()
        textureBudgetController.clearCpuOnly()
        splitClearcoatGpuCache.onBeforeDestroyTexture = null
        splitClearcoatGpuCache.clearCpuOnly()
        splitSheenGpuCache.onBeforeDestroyTexture = null
        splitSheenGpuCache.clearCpuOnly()
        textureDestroyer.clearCpuOnly()
        attemptedSplitClearcoatKeys.clear()
        attemptedSplitSheenKeys.clear()
        assetResolver.clearAll()
        activeRequiredColorSpaces = emptyMap()
        shadowCatcherFloor.abandonCpuOnly()
        lightingRig.abandonCpuOnly()
        colorGrading = null
        materials = null
        coreHandles.clearReferences()
    }

    companion object {
        internal const val TAG = "OfflineBuildStudio"
        const val NEAR_PLANE_METERS: Float = 0.05f
        const val FAR_PLANE_METERS: Float = 200f
        internal val DEFAULT_FACE_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.85f, 0.85f, 0.85f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        internal fun shouldRequestPostDrainFrame(
            started: Boolean,
            paused: Boolean,
            hasSwapChain: Boolean,
        ): Boolean = (started && !paused && hasSwapChain) || paused

        internal fun drainDirtyPrimGeometryRebuilds(
            dirtyPrimGeometryIds: MutableSet<Long>,
            rebuildSinglePrim: (Long) -> Unit,
            reclaimRetiredMaterials: () -> Unit,
            markStageAnchorDirty: () -> Unit,
        ) {
            if (dirtyPrimGeometryIds.isEmpty()) return
            val toRebuild = ArrayList<Long>(dirtyPrimGeometryIds.size)
            val iter = dirtyPrimGeometryIds.iterator()
            while (iter.hasNext()) {
                toRebuild += iter.next()
                iter.remove()
            }
            for (id in toRebuild) {
                rebuildSinglePrim(id)
            }
            reclaimRetiredMaterials()
            markStageAnchorDirty()
        }
    }
}
