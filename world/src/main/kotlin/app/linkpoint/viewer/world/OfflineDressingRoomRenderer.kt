package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.HydratedOfflineAvatar
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Viewport-facing contract implemented by [OfflineDressingRoomRenderer] so
 * `OfflineDressingRoomSheet` can be unit-tested in Robolectric without loading native
 * Filament libraries.
 */
interface DressingRoomViewportRenderer :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    fun attach(textureView: TextureView)

    fun updateSettings(settings: DressingRoomRenderSettings)

    fun updateCamera(next: DressingRoomCameraState)

    fun setPosePreset(preset: DressingRoomPosePreset)

    fun setLightingPreset(preset: DressingRoomLightingPreset)

    fun capturePortraitBitmap(
        capturePolicy: PixelCopyCapturePolicy,
        onResult: (Bitmap?) -> Unit,
    )

    fun destroy()
}

/**
 * Lightweight standalone Filament 3D renderer for the Offline Companion Hub dressing room.
 *
 * Modeled on [PlanetRenderer]:
 * - Creates its own memory-budgeted Filament [Engine] via [FilamentEngineConfigFactory] with
 *   [FilamentEngineWorkload.DRESSING_ROOM] and software OpenGL ES hardening flags.
 * - Populates an isolated offline [SceneStore] from [OutfitAppearanceSnapshot], resolves cached
 *   meshes, textures, and glTF PBR materials solely from [AssetCacheManager], and drives skeletal
 *   skinning, `VisualParams` morphs, `selfPoserOverrides`, and BoM slot hiding via [AvatarRenderer].
 * - Releases every native Filament resource deterministically in [destroy].
 */
class OfflineDressingRoomRenderer(
    private val context: Context,
    internal val snapshot: OutfitAppearanceSnapshot,
    private val gridKey: String,
    private val assetCacheManager: AssetCacheManager,
    deviceTier: DeviceTier,
    private val memoryBudgetProfile: MemoryBudgetProfile,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    settings: DressingRoomRenderSettings = DressingRoomRenderSettings(),
    private val gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    private val onAssetsLoaded: (DressingRoomAssetAudit) -> Unit = {},
) : TextureView.SurfaceTextureListener,
    Choreographer.FrameCallback,
    DressingRoomViewportRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var destroyed = false

    @Volatile
    internal var teardownAbandoned: Boolean = false

    @Volatile
    private var cameraState: DressingRoomCameraState = DressingRoomCameraState.reset()

    @Volatile
    private var posePreset: DressingRoomPosePreset = DressingRoomPosePreset.NEUTRAL

    @Volatile
    internal var lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO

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
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val pacingCoordinator = SharedFramePacingCoordinator(deviceTier = deviceTier)
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val performanceHintController = RenderPerformanceHintController.create(context)
    internal val skipFrameStats = FilamentSkipFrameStatsTracker()

    @Volatile
    private var currentSettings: DressingRoomRenderSettings = settings

    @Volatile
    private var viewQualityDirty: Boolean = true

    @Volatile
    private var vsyncDirty: Boolean = true

    internal var appliedCoreLitMaterialGeneration: Int = -1

    private val frameScheduler = DressingRoomFrameScheduler(
        postFrameCallback = { Choreographer.getInstance().postFrameCallback(this) },
        removeFrameCallback = { Choreographer.getInstance().removeFrameCallback(this) },
        onResetPresentationPacing = { pacingCoordinator.resetPresentationPacing() },
    )

    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { frameScheduler.isFrameCallbackScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val portraitCaptureCoordinator = DressingRoomPortraitCaptureCoordinator(
        scheduleTimeout = { runnable, delayMs ->
            val _ = mainHandler.postDelayed(runnable, delayMs)
        },
        cancelTimeout = { runnable ->
            mainHandler.removeCallbacks(runnable)
        },
    )

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.DRESSING_ROOM,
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
            Log.w(TAG, "Filament Vulkan init failed in OfflineDressingRoomRenderer; falling back to OpenGL ES", t)
        },
        isAsynchronousModeEnabled = { engine -> engine.isAsynchronousModeEnabled() },
    )
    internal val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason
    val isAsynchronousModeEnabled: Boolean = engineInitResult.asynchronousModeEnabled

    internal val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)

    internal val litMaterialSupported: Boolean = postProcessingSupported

    internal var renderProfile: DressingRoomRenderProfile = resolveDressingRoomRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = settings.batterySaverEnabled,
    )
    private var appliedRenderProfile: DressingRoomRenderProfile? = null
    private val dynResOptions = View.DynamicResolutionOptions()

    internal val offlineScene = SceneStore()
    internal val hydrated: HydratedOfflineAvatar = snapshot.hydrateIntoScene(offlineScene)
    internal val avatarRenderer = AvatarRenderer(engine = engine, animFetcher = null, sharedPool = null)

    private val coreHandles = FilamentCoreHandles<Renderer, Scene, View, Camera>()
    private val renderer: Renderer? get() = coreHandles.renderer
    internal val scene: Scene? get() = coreHandles.scene
    private val view: View? get() = coreHandles.view
    private val camera: Camera? get() = coreHandles.camera
    internal var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    internal val shadowCatcherFloor = OfflineStudioShadowCatcherFloor(
        context = context,
        sizeMeters = OfflineStudioShadowCatcherFloor.DRESSING_ROOM_FLOOR_SIZE_METERS,
        initialFloorZ = resolveDressingRoomShadowFloorZ(DEFAULT_AVATAR_HEIGHT),
    )

    private val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    private val allowGpuMipmapGeneration: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)
    private val studioUploadCapabilities: StudioTextureUploadCapabilities =
        StudioTextureUploadCapabilities.probe(
            engine = engine,
            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
        )
    private val stagingBufferPool = DressingRoomStagingBufferPool()
    internal val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    private val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    private val trimCoordinator = DressingRoomTrimCoordinator(uploadedTextures, textureBudgetController)
    internal val drawnEntities = ArrayList<Int>()
    internal val drawnFaces = ArrayList<GpuFace>()

    @Volatile
    private var decodedAssets: OfflineDecodedOutfitAssets? = null

    @Volatile
    private var decodedAssetsVersion: Long = 0L
    internal var decodedTextureMetadata: Map<UUID, TextureData> = emptyMap()
    private var loadJob: Job? = null
    private var avatarSkinSssMaterialsJob: Job? = null

    private fun setDecodedAssets(assets: OfflineDecodedOutfitAssets?) {
        decodedAssets = assets
        decodedAssetsVersion++
    }

    @Volatile
    private var attachedTextureView: TextureView? = null
    private var attachedSurfaceTexture: SurfaceTexture? = null
    private var attachedSurface: Surface? = null
    private var width: Int = 1
    private var height: Int = 1
    private var lastFrameNs: Long = 0L

    private val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            swapChainCoordinator.drainPending()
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
        displayPowerMonitor.updateAppBatterySaver(currentSettings.batterySaverEnabled)
        view?.apply {
            this.scene = this@OfflineDressingRoomRenderer.scene
            this.camera = this@OfflineDressingRoomRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            isScreenSpaceRefractionEnabled = renderProfile.screenSpaceRefractionEnabled
            if (postProcessingSupported) {
                colorGrading = ColorGrading.Builder()
                    .toneMapper(ToneMapper.ACES())
                    .build(engine)
                this.colorGrading = this@OfflineDressingRoomRenderer.colorGrading
            }
        }
        val _ = syncViewQuality()
        applyStudioLighting(lightingPreset)
        avatarRenderer.selfPoserOverrides = posePreset.resolveBoneOverrides()
        val _ = loadScope.launch(Dispatchers.Main) {
            displayPowerMonitor.telemetry.drop(1).collect { telemetry ->
                if (!destroyed) {
                    val qualityChanged = syncVSyncAndDisplayInfo(telemetry)
                    if (qualityChanged) {
                        frameScheduler.markViewQualityDirty()
                    }
                }
            }
        }
        startOfflineAssetLoad()
        scheduleAvatarSkinSubsurfaceMaterialAttachment()
    }

    private fun scheduleAvatarSkinSubsurfaceMaterialAttachment() {
        if (destroyed) return
        val mats = materials ?: return
        val loaded = buildSet {
            if (mats.isAvatarSkinSssReady) {
                val _ = add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)
            }
            if (mats.isAvatarSkinSssMaskReady) {
                val _ = add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)
            }
        }
        val missing = selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            loadedMaterialNames = loaded,
        )
        if (missing.isEmpty()) return
        avatarSkinSssMaterialsJob?.cancel()
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        avatarSkinSssMaterialsJob = loadScope.launch {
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
                        frameScheduler.markSceneDirty()
                    }
                }
            }
        }
    }

    internal fun isAvatarSkinSubsurfaceAllowed(
        mats: Materials,
        masked: Boolean,
    ): Boolean = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        materialReady = if (masked) mats.isAvatarSkinSssMaskReady else mats.isAvatarSkinSssReady,
    )

    private fun startOfflineAssetLoad() {
        loadJob?.cancel()
        val budget = DressingRoomTextureBudget.forDeviceTier(deviceTier)
        loadJob = loadScope.launch {
            val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = gridKey,
                assetCacheManager = assetCacheManager,
                maxTextureDim = budget.maxTextureDim,
                maxSourcePixels = budget.maxSourcePixels,
                maxDecodedBytes = budget.maxDecodedBytes,
                gridCacheKeyResolver = gridCacheKeyResolver,
                deviceTier = deviceTier,
                uploadCapabilities = studioUploadCapabilities,
            )
            withContext(Dispatchers.Main) {
                if (destroyed) return@withContext
                uploadCachedTextures(loaded)
                trimCoordinator.onTexturesUploaded()
                decodedTextureMetadata = loaded.textures.mapValues { (_, texData) ->
                    TextureData(
                        width = texData.width,
                        height = texData.height,
                        hasAlpha = texData.hasAlpha,
                        levels = emptyList(),
                        isFullyTransparent = texData.isFullyTransparent,
                        isTopDown = texData.isTopDown,
                    )
                }
                setDecodedAssets(loaded.withoutTextureBuffers())
                registerRiggedJointOverrides(loaded.meshes)
                frameScheduler.markSceneDirty()
                onAssetsLoaded(loaded.audit)
            }
        }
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
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
        if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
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
        if (!frameScheduler.isFrameCallbackScheduled) {
            val _ = mainHandler.post {
                if (!destroyed) {
                    drainPendingDeviceTier()
                    if (!frameScheduler.isFrameCallbackScheduled) {
                        val _ = syncVSyncAndDisplayInfo()
                    }
                }
            }
        }
    }

    override fun updateSettings(settings: DressingRoomRenderSettings) {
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
        frameScheduler.markViewQualityDirty()
        if (!frameScheduler.isFrameCallbackScheduled) {
            val _ = mainHandler.post {
                if (!destroyed && !frameScheduler.isFrameCallbackScheduled) {
                    val _ = syncVSyncAndDisplayInfo()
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
        val _ = pacingCoordinator.updateDeviceTier(nextTier)
        val _ = pacingCoordinator.resetLoadState()
        viewQualityDirty = true
        vsyncDirty = true
        val evictedTextures = textureBudgetController.enforceTierCap(
            deviceTier = nextTier,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room tier-cap eviction ($nextTier); deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
        )
        if (evictedTextures > 0 || coreLitSwapped) {
            reclaimUnusedRetiredMaterials()
        }
        val previousSubsurfaceAllowed = RenderTierPolicy.forTier(previousTier).allowAvatarSkinSubsurface && litMaterialSupported
        val nextSubsurfaceAllowed = RenderTierPolicy.forTier(nextTier).allowAvatarSkinSubsurface && litMaterialSupported
        if (!nextSubsurfaceAllowed) {
            avatarSkinSssMaterialsJob?.cancel()
            avatarSkinSssMaterialsJob = null
        } else {
            scheduleAvatarSkinSubsurfaceMaterialAttachment()
        }
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        frameScheduler.markViewQualityDirty()
        if (evictedTextures > 0 || coreLitSwapped || previousSubsurfaceAllowed != nextSubsurfaceAllowed) {
            frameScheduler.markSceneDirty()
        }
        if (upgraded && swapChainCoordinator.windowSwapChain != null && loadJob?.isActive != true) {
            startOfflineAssetLoad()
        }
    }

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
        val _ = reclaimFilamentMemoryOnTrimIfNeeded(
            destroyed = destroyed,
            hasRenderer = renderer != null,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            inFrame = false,
            onSkipFrame = ::recordAndSkipFrame,
        )
        val completed = trimCoordinator.executeTrim(
            tier = tier,
            nonEssentialPbrTextureIds = decodedAssets?.nonEssentialPbrTextureIds.orEmpty(),
            fromStoppedHandler = fromStoppedHandler,
            isFrameCallbackScheduled = frameScheduler.isFrameCallbackScheduled,
            clearDrawnScene = ::clearDrawnScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room memory trim ($tier); deferring GPU teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = { aggressive ->
                materials?.trimCaches(aggressive)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            markSceneDirty = {
                frameScheduler.markSceneDirty()
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
        )
        if (!completed) {
            val _ = trimDispatcher.scheduleRetry(tier)
        } else {
            trimDispatcher.resetRetries()
        }
    }

    private fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val request = pendingGpuCacheFlush.consume() ?: return
        val completed = trimCoordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            cancelAssetLoad = {
                loadJob?.cancel()
                loadJob = null
            },
            clearDrawnScene = ::clearDrawnScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room GPU cache flush; deferring teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = {
                materials?.trimCaches(aggressive = false)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            clearDecodedAssets = {
                decodedTextureMetadata = emptyMap()
                setDecodedAssets(null)
            },
            markSceneDirty = {
                if (!fromStoppedHandler || frameScheduler.isFrameCallbackScheduled) {
                    frameScheduler.markSceneDirty()
                }
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
        )
        if (!completed) {
            pendingGpuCacheFlush.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
    }

    private fun syncViewQuality(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ): Boolean {
        val v = view ?: return false
        val powerState = telemetry.powerState
        val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = currentSettings.batterySaverEnabled,
            powerState = powerState,
        )
        val nextProfile = resolveDressingRoomRenderProfile(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            batterySaverEnabled = effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            gameMode = powerState.gameMode,
        )
        val previousProfile = appliedRenderProfile
        renderProfile = nextProfile
        val profileChanged = previousProfile != nextProfile
        if (!viewQualityDirty && !profileChanged) return false
        viewQualityDirty = false
        appliedRenderProfile = nextProfile

        val resProfile = nextProfile.resolutionProfile
        val spatialUpscalingActive = resProfile.spatialUpscalingActive
        v.isScreenSpaceRefractionEnabled = nextProfile.screenSpaceRefractionEnabled
        v.antiAliasing = if (nextProfile.antiAliasingEnabled && !spatialUpscalingActive) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        applyFilamentViewBufferAndDithering(
            view = v,
            hdrColorBufferQuality = nextProfile.hdrColorBufferQuality,
            dithering = if (spatialUpscalingActive) FilamentDithering.NONE else nextProfile.dithering,
        )
        dynResOptions.enabled = resProfile.enabled
        dynResOptions.minScale = resProfile.minScale
        dynResOptions.maxScale = resProfile.maxScale
        dynResOptions.homogeneousScaling = resProfile.homogeneousScaling
        dynResOptions.quality = resProfile.upscalingQuality.toFilamentViewQualityLevel()
        dynResOptions.sharpness = resProfile.upscalingSharpness
        v.dynamicResolutionOptions = dynResOptions
        applyStudioViewShadowAndSsao(
            view = v,
            shadowsEnabled = nextProfile.shadowsEnabled,
            ssaoEnabled = nextProfile.ssaoEnabled,
            ssaoResolution = nextProfile.ssaoResolution,
            ssaoQuality = nextProfile.ssaoQuality,
        )
        lightingRig.setKeyLightShadows(
            engine = engine,
            enabled = nextProfile.shadowsEnabled,
            shadowMapSize = nextProfile.shadowMapSize,
            shadowFarMeters = DRESSING_ROOM_SHADOW_FAR_METERS,
        )
        shadowCatcherFloor.setVisible(
            engine = engine,
            scene = scene,
            visible = nextProfile.shadowsEnabled,
        )
        val _ = materials?.setAnisotropy(nextProfile.anisotropyLevel)
        if (
            previousProfile != null &&
            previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled
        ) {
            frameScheduler.markSceneDirty()
        }
        return profileChanged
    }

    private fun syncVSyncAndDisplayInfo(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ): Boolean {
        val r = renderer ?: return false
        val settings = currentSettings
        val telemetryChanged = telemetry != pacingCoordinator.appliedDisplayTelemetry
        val qualityChanged = if (telemetryChanged || viewQualityDirty) {
            syncViewQuality(telemetry)
        } else {
            false
        }
        val forceSync = vsyncDirty
        val effectiveFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = settings.frameRateCap,
            capTo30Fps = renderProfile.capTo30Fps,
        )
        val sync = pacingCoordinator.syncDisplayTelemetry(
            telemetry = telemetry,
            vsyncMode = settings.vsyncMode,
            frameRateCap = effectiveFrameRateCap,
            batterySaverEnabled = settings.batterySaverEnabled,
            forceSync = forceSync,
        )
        vsyncDirty = false
        if (sync.displayInfoDirty) {
            r.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
        }
        if (sync.vsyncDirty) {
            val decision = sync.decision
            r.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
            surfaceFrameRateApplier.apply(attachedSurface, decision)
            performanceHintController.updateTargetFps(decision.targetFps)
        }
        if (sync.preferPowerEfficiencyChanged || forceSync) {
            performanceHintController.setPreferPowerEfficiency(sync.preferPowerEfficiency)
        }
        return qualityChanged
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
                portraitCaptureCoordinator.cancelPending()
                surfaceFrameRateApplier.reset()
                val _ = pacingCoordinator.resetOnLifecycleTransition(
                    resetRenderedTimestamp = false,
                    resetLoadState = true,
                )
                frameScheduler.onSurfaceDestroyed()
                releaseAttachedSurfaceAndSwapChain()
                trimDispatcher.onStopped()
                if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
                    scheduleStoppedGpuCacheFlushDrain()
                }
            },
            onAttachSurface = { nextTextureView ->
                attachedTextureView = nextTextureView
                displayPowerMonitor.start(nextTextureView.display)
                vsyncDirty = true
            },
        )
        val surfaceTexture = textureView.surfaceTexture
        if (textureView.isAvailable && surfaceTexture != null) {
            width = textureView.width.coerceAtLeast(1)
            height = textureView.height.coerceAtLeast(1)
            recreateSwapChain(surfaceTexture)
        }
        frameScheduler.onStarted()
    }

    override fun updateCamera(next: DressingRoomCameraState) {
        if (cameraState == next) return
        cameraState = next
        frameScheduler.markCameraDirty()
    }

    override fun setPosePreset(preset: DressingRoomPosePreset) {
        if (posePreset == preset) return
        posePreset = preset
        avatarRenderer.selfPoserOverrides = preset.resolveBoneOverrides()
        frameScheduler.markPoseDirty()
    }

    override fun setLightingPreset(preset: DressingRoomLightingPreset) {
        if (lightingPreset == preset) return
        lightingPreset = preset
        markOfflineLightingPresetDirty(frameScheduler, litMaterialSupported)
    }

    /**
     * Captures a portrait [Bitmap] from the active 3D [TextureView] via [TextureView.getBitmap],
     * bounded by [capturePolicy]. Submits a frame to Filament and waits for
     * [onSurfaceTextureUpdated] (with a bounded timeout fallback) before reading back pixels.
     * Invokes [onResult] with `null` if the texture surface is not ready or torn down mid-capture.
     */
    override fun capturePortraitBitmap(
        capturePolicy: PixelCopyCapturePolicy,
        onResult: (Bitmap?) -> Unit,
    ) {
        val textureView = attachedTextureView
        val surface = attachedSurface
        if (
            destroyed ||
            !frameScheduler.started ||
            textureView == null ||
            !textureView.isAvailable ||
            surface == null ||
            !surface.isValid ||
            swapChainCoordinator.windowSwapChain == null ||
            renderer == null ||
            view == null ||
            width <= 1 ||
            height <= 1
        ) {
            onResult(null)
            return
        }
        portraitCaptureCoordinator.startCapture(
            capturePolicy = capturePolicy,
            onResult = onResult,
            onTimeout = ::readBackPortraitBitmap,
        )
        // Ensure a valid frame is rendered to the surface before reading back the TextureView, even when idle.
        val _ = renderFrameForCapture(System.nanoTime())
    }

    private fun readBackPortraitBitmap(
        capturePolicy: PixelCopyCapturePolicy,
        onResult: (Bitmap?) -> Unit,
    ) {
        val textureView = attachedTextureView
        val surface = attachedSurface
        if (
            destroyed ||
            !frameScheduler.started ||
            textureView == null ||
            !textureView.isAvailable ||
            surface == null ||
            !surface.isValid ||
            width <= 1 ||
            height <= 1
        ) {
            onResult(null)
            return
        }
        executeBoundedDressingRoomTextureCapture(
            srcWidth = width,
            srcHeight = height,
            capturePolicy = capturePolicy,
            captureBitmap = { targetWidth, targetHeight ->
                textureView.getBitmap(targetWidth, targetHeight)
            },
            onResult = onResult,
        )
    }

    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, attachedTextureView?.surfaceTexture)) {
            return
        }
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        displayPowerMonitor.start(attachedTextureView?.display)
        surfaceFrameRateApplier.reset()
        pacingCoordinator.resetPresentationPacing()
        vsyncDirty = true
        recreateSwapChain(surfaceTexture)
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
        frameScheduler.markSurfaceDirty()
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return true
        portraitCaptureCoordinator.cancelPending()
        displayPowerMonitor.stop()
        surfaceFrameRateApplier.reset()
        val _ = pacingCoordinator.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
        frameScheduler.onSurfaceDestroyed()
        releaseAttachedSurfaceAndSwapChain()
        trimDispatcher.onStopped()
        if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
        val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return
        if (!portraitCaptureCoordinator.hasPending) return
        val _ = portraitCaptureCoordinator.onSurfaceTextureUpdated(::readBackPortraitBitmap)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        if (swapChainCoordinator.hasPendingDestroy) {
            swapChainCoordinator.drainPending()
        }
        if (pendingTrim.isPending) {
            drainPendingTrim(fromStoppedHandler = false)
        }
        if (pendingGpuCacheFlush.isPending) {
            drainPendingGpuCacheFlush(fromStoppedHandler = false)
        }
        drainPendingDeviceTier()
        val _ = syncVSyncAndDisplayInfo()
        val sc = swapChainCoordinator.windowSwapChain
        val r = renderer
        val v = view
        if (sc == null || r == null || v == null) {
            frameScheduler.onSurfaceDestroyed()
            return
        }
        val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
            hasValidSwapChain = true,
            isLoadRunning = loadJob?.isActive == true,
            startAssetLoad = ::startOfflineAssetLoad,
        )
        val _ = frameScheduler.onDoFrame(
            frameTimeNanos = frameTimeNanos,
            vsyncDecision = pacingCoordinator.currentVSyncDecision,
            onSkippedFrame = { vsyncTimeNanos, reason ->
                val _ = skipFilamentFrameIfAlive(
                    destroyed = destroyed,
                    hasRenderer = true,
                    frameTimeNanos = vsyncTimeNanos,
                    reason = reason,
                    onSkipFrame = ::recordAndSkipFrame,
                )
            },
        ) { needLighting, needPose, needScene, needCamera, needSurface ->
            renderSingleFrame(
                frameTimeNanos = frameTimeNanos,
                sc = sc,
                r = r,
                v = v,
                needLighting = needLighting,
                needPose = needPose,
                needScene = needScene,
                needCamera = needCamera || needSurface,
            )
        }
    }

    private fun renderFrameForCapture(frameTimeNanos: Long): Boolean {
        if (destroyed) return false
        val sc = swapChainCoordinator.windowSwapChain ?: return false
        val r = renderer ?: return false
        val v = view ?: return false
        val submitted = frameScheduler.renderForCapture(frameTimeNanos) { needLighting, needPose, needScene, _, _ ->
            renderSingleFrame(
                frameTimeNanos = frameTimeNanos,
                sc = sc,
                r = r,
                v = v,
                needLighting = needLighting,
                needPose = needPose,
                needScene = needScene,
                needCamera = true,
                capturingPortrait = true,
            )
        }
        if (submitted) {
            engine.flush()
        }
        return submitted
    }

    private fun renderSingleFrame(
        frameTimeNanos: Long,
        sc: SwapChain,
        r: Renderer,
        v: View,
        needLighting: Boolean,
        needPose: Boolean,
        needScene: Boolean,
        needCamera: Boolean,
        capturingPortrait: Boolean = false,
    ): Boolean {
        val workStartNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
        }
        lastFrameNs = frameTimeNanos

        if (needLighting) {
            applyStudioLighting(lightingPreset)
        }
        val currentCoreLitGeneration = materials?.coreLitMaterialGeneration
        val coreLitDirty = currentCoreLitGeneration != null &&
            WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                appliedCoreLitGeneration = appliedCoreLitMaterialGeneration,
                currentCoreLitGeneration = currentCoreLitGeneration,
            )
        if (needPose || needScene || coreLitDirty) {
            val loaded = decodedAssets
            val meshDecodeVersion = decodedAssetsVersion
            val loadedMeshes = loaded?.meshes.orEmpty()
            val readyAttachmentIds = resolveReadyOfflineAttachmentIds(
                scene = offlineScene,
                attachmentLocalIds = hydrated.attachmentLocalIds,
                loadedMeshes = loadedMeshes,
            )
            val faceCountLookup: (SimObject) -> Int? = { obj ->
                resolveOfflineAttachmentFaceCount(obj, loadedMeshes)
            }
            val isRiggedLookup: (SimObject) -> Boolean = { obj ->
                resolveOfflineAttachmentIsRigged(obj, loadedMeshes)
            }
            avatarRenderer.updatePoses(
                scene = offlineScene,
                dt = dt,
                nowNanos = frameTimeNanos,
                ownAvatarId = hydrated.avatarFullId,
                cameraPos = cameraState.eyePosition(),
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = { obj, faceIdx -> resolveAttachmentPbr(obj, faceIdx, loaded) },
                meshDecodeVersion = meshDecodeVersion,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
                gpuMorphTargetsSupported = false,
            )
            rebuildAvatarAndAttachments(
                loaded = loaded,
                readyAttachmentIds = readyAttachmentIds,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
            )
        }
        if (needCamera) {
            updateCameraTransform()
        }
        if (r.beginFrame(sc, frameTimeNanos)) {
            val telemetry = pacingCoordinator.appliedDisplayTelemetry ?: displayPowerMonitor.telemetry.value
            pacingCoordinator.computePresentationTimeNanos(
                frameTimeNanos = frameTimeNanos,
                telemetry = telemetry,
                bypassForCapture = capturingPortrait,
            )?.let(r::setPresentationTime)
            r.render(v)
            r.endFrame()
            val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
            performanceHintController.reportActualWorkDuration(
                totalDurationNanos = workNanos,
                cpuDurationNanos = workNanos,
                gpuDurationNanos = 0L,
                workPeriodStartTimestampNanos = workStartNs,
                targetFps = pacingCoordinator.currentVSyncDecision.targetFps,
            )
            return true
        }
        return false
    }

    private fun recreateSwapChain(surfaceTexture: SurfaceTexture) {
        if (destroyed) return
        if (attachedSurfaceTexture === surfaceTexture && attachedSurface?.isValid == true && swapChainCoordinator.windowSwapChain != null) {
            view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
            updateProjection()
            frameScheduler.onSurfaceReady()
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
                    Log.w(TAG, "Failed to create Filament SwapChain in OfflineDressingRoomRenderer", t)
                },
            )
        }
        if (created == null && !swapChainCoordinator.hasPendingWindowCreate) {
            releaseAttachedSurface()
            return
        }
        view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        updateProjection()
        frameScheduler.onSurfaceReady()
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
        camera?.setProjection(38.0, aspect, 0.1, 25.0, Camera.Fov.VERTICAL)
    }

    private fun updateCameraTransform() {
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    private fun applyStudioLighting(preset: DressingRoomLightingPreset) {
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = preset,
            castKeyShadows = renderProfile.shadowsEnabled,
            shadowMapSize = renderProfile.shadowMapSize,
            shadowFarMeters = DRESSING_ROOM_SHADOW_FAR_METERS,
        )
    }

    private fun uploadCachedTextures(loaded: OfflineDecodedOutfitAssets) {
        val keys = collectDressingRoomTextureKeys(snapshot, loaded.materials)
        if (keys.isEmpty()) return
        val requiredUsages = LinkedHashMap<UUID, LinkedHashSet<app.linkpoint.core.image.TextureUsage>>()
        val orderedPrepared = LinkedHashMap<DressingRoomTextureKey, TextureData>(keys.size)
        for (key in keys) {
            val usages = requiredUsages.getOrPut(key.id) { LinkedHashSet() }
            val _ = usages.add(key.usage)
            val prepared = loaded.preparedTextures[key]
                ?: loaded.textures[key.id]?.takeIf { it.levels.isNotEmpty() }?.let { raw ->
                    prepareStudioTextureMipChain(
                        base = raw,
                        usage = key.usage,
                        capabilities = studioUploadCapabilities,
                    )
                }
                ?: continue
            orderedPrepared[key] = prepared
        }
        if (orderedPrepared.isEmpty()) return
        val _ = textureBudgetController.commitPreparedTextures(
            prepared = orderedPrepared,
            deviceTier = deviceTier,
            requiredUsages = requiredUsages,
        ) { key, texData ->
            uploadStudioTexture(
                engine = engine,
                texData = texData,
                colorSpace = key.colorSpace,
                usage = key.usage,
                capabilities = studioUploadCapabilities,
                stagingBufferPool = stagingBufferPool,
            )
        }
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        portraitCaptureCoordinator.cancelPending()
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        pendingGpuCacheFlushDrainScheduled.set(false)
        pendingGpuCacheFlush.clear()
        frameScheduler.onDestroyed()
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        loadJob?.cancel()
        loadJob = null
        avatarSkinSssMaterialsJob?.cancel()
        avatarSkinSssMaterialsJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        setDecodedAssets(null)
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
                    Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room renderer destroy")
                },
                onPostSwapChainFlushTimeout = { waitedNanos ->
                    Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room swapchain destroy")
                },
                destroySceneResources = {
                    clearDrawnScene()
                    shadowCatcherFloor.destroy(engine, scene)
                    avatarRenderer.clear()
                    setDecodedAssets(null)
                    lightingRig.destroy(engine, scene)
                    view?.colorGrading = null
                    colorGrading?.let { engine.destroyColorGrading(it) }
                    colorGrading = null
                    materials?.destroy()
                    materials = null
                    val _ = textureBudgetController.evictAll(
                        onBeforeDestroyTexture = {},
                        destroyTexture = { tex -> engine.destroyTexture(tex) },
                    )
                    true
                },
                abandonResourcesCpuOnly = {
                    abandonDressingRoomResourcesCpuOnly()
                },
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

    private fun abandonDressingRoomResourcesCpuOnly() {
        stagingBufferPool.close()
        drawnEntities.clear()
        drawnFaces.clear()
        textureBudgetController.clearCpuOnly()
        setDecodedAssets(null)
        avatarRenderer.clearCpuOnly()
        shadowCatcherFloor.abandonCpuOnly()
        lightingRig.abandonCpuOnly()
        colorGrading = null
        materials = null
        coreHandles.clearReferences()
    }

    companion object {
        private const val TAG = "OfflineDressingRoom"
        internal const val DEFAULT_AVATAR_HEIGHT = 1.8f
        internal val DEFAULT_FACE_APPEARANCE = DEFAULT_OFFLINE_FACE_APPEARANCE
    }
}

/**
 * Pure-Kotlin coordinator that tracks a single pending portrait capture request while waiting for
 * `TextureView.SurfaceTextureListener.onSurfaceTextureUpdated` to latch a newly presented Filament
 * frame, with a bounded timeout fallback and deterministic cancellation on lifecycle transitions.
 */
internal class DressingRoomPortraitCaptureCoordinator(
    private val scheduleTimeout: (Runnable, Long) -> Unit,
    private val cancelTimeout: (Runnable) -> Unit,
    private val timeoutMs: Long = DEFAULT_PORTRAIT_CAPTURE_TIMEOUT_MS,
) {
    private class PendingCapture(
        val capturePolicy: PixelCopyCapturePolicy,
        val onResult: (Bitmap?) -> Unit,
        val timeoutRunnable: Runnable,
    )

    private var pending: PendingCapture? = null

    val hasPending: Boolean
        get() = pending != null

    fun startCapture(
        capturePolicy: PixelCopyCapturePolicy,
        onResult: (Bitmap?) -> Unit,
        onTimeout: (PixelCopyCapturePolicy, (Bitmap?) -> Unit) -> Unit,
    ) {
        cancelPending()
        lateinit var request: PendingCapture
        val timeoutRunnable = Runnable {
            if (pending === request) {
                pending = null
                onTimeout(request.capturePolicy, request.onResult)
            }
        }
        request = PendingCapture(
            capturePolicy = capturePolicy,
            onResult = onResult,
            timeoutRunnable = timeoutRunnable,
        )
        pending = request
        scheduleTimeout(timeoutRunnable, timeoutMs)
    }

    fun onSurfaceTextureUpdated(
        capture: (PixelCopyCapturePolicy, (Bitmap?) -> Unit) -> Unit,
    ): Boolean {
        val request = pending ?: return false
        pending = null
        cancelTimeout(request.timeoutRunnable)
        capture(request.capturePolicy, request.onResult)
        return true
    }

    fun cancelPending() {
        val request = pending ?: return
        pending = null
        cancelTimeout(request.timeoutRunnable)
        request.onResult(null)
    }

    companion object {
        internal const val DEFAULT_PORTRAIT_CAPTURE_TIMEOUT_MS = 500L
    }
}

internal fun executeBoundedDressingRoomTextureCapture(
    srcWidth: Int,
    srcHeight: Int,
    capturePolicy: PixelCopyCapturePolicy,
    captureBitmap: (targetWidth: Int, targetHeight: Int) -> Bitmap?,
    onResult: (Bitmap?) -> Unit,
) {
    if (srcWidth <= 1 || srcHeight <= 1) {
        onResult(null)
        return
    }
    val (copyWidth, copyHeight) = SnapshotCapture.computeBoundedCaptureDimensions(
        srcW = srcWidth,
        srcH = srcHeight,
        capturePolicy = capturePolicy,
    )
    val captured = runCatching {
        captureBitmap(copyWidth, copyHeight)
    }.getOrNull()
    if (captured == null || captured.isRecycled) {
        onResult(null)
        return
    }
    if (captured.width <= copyWidth && captured.height <= copyHeight) {
        onResult(captured)
        return
    }
    val scaled = runCatching {
        captured.scale(copyWidth, copyHeight, true)
    }.getOrNull()
    if (scaled == null) {
        captured.recycle()
        onResult(null)
        return
    }
    if (scaled !== captured) {
        captured.recycle()
    }
    onResult(scaled)
}
