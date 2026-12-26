package app.linkpoint.viewer.world

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import android.view.View as AndroidView

/**
 * Viewport contract consumed by `ArSpatialInspectorSheet` so Compose UI and Robolectric tests
 * can verify live [applyDeviceTier] propagation and lifecycle stability without requiring a
 * native Filament engine.
 */
interface ArSpatialInspectorViewportRenderer :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    fun attach(surfaceView: SurfaceView)

    fun setPaused(paused: Boolean)

    fun setArModeEnabled(enabled: Boolean)

    fun setSubjectScale(scale: Float)

    fun setSelectedLod(lod: ArSpatialMeshLod)

    fun setLiveLightMatchEnabled(enabled: Boolean)

    fun setShowBoundsOverlay(visible: Boolean)

    fun requestTapAnchor(screenX: Float, screenY: Float)

    fun adjustAnchorYaw(deltaYawRad: Float)

    fun orbit3dCamera(deltaX: Float, deltaY: Float)

    fun zoom3dCamera(pinchRatio: Float)

    fun reset3dCamera()

    fun requestReanchor()

    fun destroy()
}

/**
 * Pure-Kotlin render quality and frame-pacing profile for [ArSpatialInspectorRenderer].
 */
internal data class ArSpatialInspectorRenderProfile(
    val deviceTier: DeviceTier,
    val capTo30Fps: Boolean,
    val antiAliasingEnabled: Boolean,
    val dithering: FilamentDithering,
    val screenSpaceRefractionEnabled: Boolean,
    val allowLitBlend: Boolean,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val anisotropyLevel: Float = 0f,
    val shadowsEnabled: Boolean = false,
    val shadowMapSize: Int = 0,
    val ssaoEnabled: Boolean = false,
    val ssaoResolution: Float = 0.5f,
    val ssaoQuality: FilamentQualityLevel = FilamentQualityLevel.LOW,
)

internal fun resolveArSpatialInspectorRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): ArSpatialInspectorRenderProfile {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    val thermalThrottled = thermalTier == ThermalHeadroomTier.THROTTLED
    val dynamicResolutionEnabled = tierPolicy.forceDynamicResolution ||
        isConstrained ||
        effectiveBatteryEco ||
        thermalTier != ThermalHeadroomTier.NORMAL
    val resolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        drawDistanceMeters = tierDefaults.drawDistanceMeters,
        maxDrawnObjects = tierDefaults.maxDrawnObjects,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        deviceTier = deviceTier,
        gameMode = gameMode,
        dynamicResolutionSupported = postProcessingSupported,
    )
    val reducedQuality = isConstrained || effectiveBatteryEco || thermalThrottled
    val anisotropyLevel = if (!postProcessingSupported || reducedQuality) {
        WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
    } else {
        val tierAnisotropy = when (deviceTier) {
            DeviceTier.CONSTRAINED -> WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
            DeviceTier.STANDARD -> 4f
            DeviceTier.HIGH_END -> WorldRenderOptimization.MAX_ANISOTROPY_LEVEL
        }
        if (thermalTier == ThermalHeadroomTier.PRE_THROTTLE) {
            minOf(tierAnisotropy, WorldRenderOptimization.THERMAL_PRE_THROTTLE_MAX_ANISOTROPY_LEVEL)
        } else {
            tierAnisotropy
        }
    }
    val shadowsEnabled = postProcessingSupported && !reducedQuality
    val rawShadowMapSize = if (!shadowsEnabled) {
        0
    } else if (deviceTier == DeviceTier.HIGH_END && thermalTier != ThermalHeadroomTier.PRE_THROTTLE) {
        HIGH_END_STUDIO_SHADOW_MAP_SIZE
    } else {
        DEFAULT_STUDIO_SHADOW_MAP_SIZE
    }
    val shadowMapSize = if (shadowsEnabled) {
        minOf(rawShadowMapSize, tierPolicy.maxShadowMapSize.coerceAtLeast(DEFAULT_STUDIO_SHADOW_MAP_SIZE))
    } else {
        0
    }
    val ssaoEnabled = postProcessingSupported && !reducedQuality
    val ssaoResolution = if (ssaoEnabled && deviceTier == DeviceTier.HIGH_END && thermalTier != ThermalHeadroomTier.PRE_THROTTLE) {
        1.0f
    } else {
        0.5f
    }
    val ssaoQuality = when {
        !ssaoEnabled -> FilamentQualityLevel.LOW
        deviceTier == DeviceTier.HIGH_END && thermalTier != ThermalHeadroomTier.PRE_THROTTLE -> FilamentQualityLevel.HIGH
        else -> FilamentQualityLevel.MEDIUM
    }
    val dithering = if (postProcessingSupported && !reducedQuality) {
        tierPolicy.dithering
    } else {
        FilamentDithering.NONE
    }
    val screenSpaceRefractionEnabled = postProcessingSupported &&
        tierPolicy.allowScreenSpaceRefraction &&
        !reducedQuality
    return ArSpatialInspectorRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = reducedQuality,
        antiAliasingEnabled = postProcessingSupported && !reducedQuality,
        dithering = dithering,
        screenSpaceRefractionEnabled = screenSpaceRefractionEnabled,
        allowLitBlend = tierPolicy.allowLitBlend,
        resolutionProfile = resolutionProfile,
        anisotropyLevel = anisotropyLevel,
        shadowsEnabled = shadowsEnabled,
        shadowMapSize = shadowMapSize,
        ssaoEnabled = ssaoEnabled,
        ssaoResolution = ssaoResolution,
        ssaoQuality = ssaoQuality,
    )
}

/**
 * Routes [WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT] to `BLEND_LIT` or `OPAQUE_LIT`
 * whenever screen-space refraction is disabled by tier policy or live power/thermal state.
 */
internal fun resolveArInspectorFaceShader(
    shader: WorldRenderOptimization.FilamentFaceShader,
    allowScreenSpaceRefraction: Boolean,
    allowLitBlend: Boolean,
): WorldRenderOptimization.FilamentFaceShader = if (shader == WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT && !allowScreenSpaceRefraction) {
    if (allowLitBlend) {
        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT
    } else {
        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT
    }
} else {
    shader
}

/**
 * Resolves the effective [FrameRateCap] for [ArSpatialInspectorRenderer].
 *
 * In active ARCore passthrough mode, preserves smooth ARCore camera cadence unless thermal
 * throttling, Battery Saver, or Game Mode Battery mandates a 30 FPS cap. In 3D orbit studio mode,
 * obeys [ArSpatialInspectorRenderProfile.capTo30Fps].
 */
internal fun resolveArInspectorFrameRateCap(
    arModeActive: Boolean,
    profile: ArSpatialInspectorRenderProfile,
    powerState: DevicePowerState,
): FrameRateCap {
    val forceAr30FpsCap = powerState.effectiveBatterySaver ||
        powerState.thermalTier == ThermalHeadroomTier.THROTTLED ||
        powerState.gameMode == AndroidGameMode.BATTERY
    val capTo30Fps = if (arModeActive) forceAr30FpsCap else profile.capTo30Fps
    return PlanetRendererConfig.resolveEffectiveFrameRateCap(
        userFrameRateCap = FrameRateCap.AUTO,
        capTo30Fps = capTo30Fps,
    )
}

/**
 * Pure-Kotlin view blend, swapchain clear, and camera background pass policy for
 * [ArSpatialInspectorRenderer].
 */
internal data class ArSpatialInspectorFramePassPolicy(
    val translucentMainView: Boolean,
    val clearSwapChain: Boolean,
    val clearAlpha: Double,
    val discardBeforeClear: Boolean,
    val renderCameraBackground: Boolean,
)

/**
 * Resolves the dual-view ARCore passthrough vs. 3D orbit studio pass policy for
 * [ArSpatialInspectorRenderer].
 *
 * - Active ARCore passthrough with at least one submitted camera frame renders Pass 1
 *   (`renderCameraBackground = true`) and composites Pass 2 with `View.BlendMode.TRANSLUCENT`
 *   and `clear = false` (`clearAlpha = 0.0`).
 * - ARCore startup before the session is active or before the first camera `HardwareBuffer`
 *   has been submitted keeps `View.BlendMode.OPAQUE` with `clear = true` (`clearAlpha = 1.0`)
 *   so the swapchain clears to opaque black instead of exposing uninitialized pixels.
 * - 3D orbit studio mode uses `View.BlendMode.OPAQUE` with `clear = false` (`clearAlpha = 1.0`)
 *   because the studio skybox covers the full viewport.
 */
internal fun resolveArInspectorFramePassPolicy(
    arModeRequested: Boolean,
    arCoreSessionActive: Boolean,
    hasSubmittedCameraFrame: Boolean,
): ArSpatialInspectorFramePassPolicy = when {
    arModeRequested && arCoreSessionActive && hasSubmittedCameraFrame -> ArSpatialInspectorFramePassPolicy(
        translucentMainView = true,
        clearSwapChain = false,
        clearAlpha = 0.0,
        discardBeforeClear = true,
        renderCameraBackground = true,
    )

    arModeRequested -> ArSpatialInspectorFramePassPolicy(
        translucentMainView = false,
        clearSwapChain = true,
        clearAlpha = 1.0,
        discardBeforeClear = true,
        renderCameraBackground = false,
    )

    else -> ArSpatialInspectorFramePassPolicy(
        translucentMainView = false,
        clearSwapChain = false,
        clearAlpha = 1.0,
        discardBeforeClear = true,
        renderCameraBackground = false,
    )
}

/** Tracks the one attached holder and fences deferred swapchain creation after a surface loss. */
internal class ArInspectorSurfaceLease<T : Any> {
    var holder: T? = null
        private set
    var ready: Boolean = false
        private set
    private var generation: Long = 0L

    fun attach(next: T) {
        if (holder === next) return
        holder = next
        ready = false
        generation++
    }

    fun created(candidate: T): Long? {
        if (holder !== candidate) return null
        if (!ready) {
            ready = true
            generation++
        }
        return generation
    }

    fun destroyed(candidate: T): Boolean {
        if (holder !== candidate || !ready) return false
        ready = false
        generation++
        return true
    }

    fun currentGeneration(candidate: T): Long? = generation.takeIf { holder === candidate && ready }

    fun isCurrentReady(candidate: T, token: Long): Boolean = holder === candidate && ready && generation == token

    fun clear() {
        holder = null
        ready = false
        generation++
    }
}

/** Only restore SurfaceViews this renderer itself concealed, including reattachment. */
internal class ArInspectorSurfaceVisibilityLease<T : Any> {
    private val concealed = java.util.WeakHashMap<T, Unit>()

    fun conceal(surface: T, wasVisible: Boolean): Boolean {
        if (!wasVisible) return false
        concealed[surface] = Unit
        return true
    }

    fun restore(surface: T, isInvisible: Boolean): Boolean = concealed.remove(surface) != null && isInvisible

    fun clear() = concealed.clear()
}

/** Probe the backend before native hide/destroy and propagate the actual stream flush result. */
internal inline fun tryRetireArInspectorCameraLayer(
    hideLayer: () -> Unit,
    backendDrained: () -> Boolean,
    destroyLayer: () -> Boolean,
): Boolean {
    if (!backendDrained()) return false
    hideLayer()
    return destroyLayer()
}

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
    private val context: Context,
    private val subject: ArSpatialInspectorSubject,
    deviceTier: DeviceTier,
    private val memoryBudgetProfile: MemoryBudgetProfile,
    private val assetCacheManager: AssetCacheManager? = null,
    private val gridKey: String = GridCacheKey.DEFAULT,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    private val onTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)? = null,
    private val onArSessionFailed: ((String) -> Unit)? = null,
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback,
    ArSpatialInspectorViewportRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var destroyed: Boolean = false

    @Volatile
    private var arModeRequested: Boolean = false

    @Volatile
    private var liveLightMatchRequested: Boolean = true

    @Volatile
    private var showBoundsOverlay: Boolean = true

    @Volatile
    private var activeLod: ArSpatialMeshLod = ArSpatialMeshLod.defaultForTier(deviceTier)

    @Volatile
    private var subjectScaleRequested: Float =
        ArCoreCoordinateBridge.computeTabletopAutoFitScale(subject.boundsSizeMeters)

    @Volatile
    private var subjectGeometryDirty: Boolean = true

    @Volatile
    private var lightingDirty: Boolean = true

    @Volatile
    private var arResetAnchorRequested: Boolean = false

    @Volatile
    private var pendingTapX: Float = Float.NaN

    @Volatile
    private var pendingTapY: Float = Float.NaN

    @Volatile
    private var cameraState: BuildStudioCameraState = defaultOrbitCameraFor(subject)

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
    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started && !paused && frameScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val pacingCoordinator = SharedFramePacingCoordinator(deviceTier = deviceTier)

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
            Log.w(TAG, "Filament Vulkan init failed in ArSpatialInspectorRenderer; falling back to OpenGL ES", t)
        },
    )
    private val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi

    private val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)
    private val litMaterialSupported: Boolean = postProcessingSupported
    private var renderProfile: ArSpatialInspectorRenderProfile = resolveArSpatialInspectorRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
    )
    private var appliedRenderProfile: ArSpatialInspectorRenderProfile? = null
    private var viewQualityDirty: Boolean = true
    private var vsyncDirty: Boolean = true
    private var appliedCoreLitMaterialGeneration: Int = -1

    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var cameraEntity: Int = 0
    private var camera: Camera? = null
    private var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    private var arHdrIndirectLight: IndirectLight? = null
    private var arLightingOverrideActive: Boolean = false

    private var arCoreEglBridge: ArCoreEglFrameBridge? = null
    private var arCoreSceneLayer: ArCoreFilamentSceneLayer? = null
    private var arCoreSessionActive: Boolean = false
    private var arCoreCameraFrameSubmitted: Boolean = false
    private var arCoreLayerRetirementPending: Boolean = false
    private var arCoreLayerRetirementFailed: Boolean = false
    private var appliedFramePassPolicy: ArSpatialInspectorFramePassPolicy? = null
    private var lastReportedTracking: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
    private var lastFrameNanos: Long = 0L

    private val gridEntities = ArrayList<Int>()
    private val gridFaces = ArrayList<GpuFace>()
    private var gridAttached: Boolean = false

    private val subjectEntities = ArrayList<Int>()
    private val subjectFaces = ArrayList<GpuFace>()
    private var boundsBoxEntity3d: Int = 0
    private var boundsBoxVb3d: VertexBuffer? = null
    private var boundsBoxIb3d: IndexBuffer? = null
    private var boundsBoxMi3d: MaterialInstance? = null
    private var boundsBoxAttached3d: Boolean = false

    private val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    private val stagingBufferPool = DressingRoomStagingBufferPool()
    private val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    private val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    private val textureLoadQueue = BuildStudioTextureLoadQueue()
    private val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
    private var textureLoadJob: Job? = null

    @Volatile
    private var attachedSurface: SurfaceView? = null
    private val surfaceLease = ArInspectorSurfaceLease<SurfaceHolder>()
    private val concealedCameraSurfaces = ArInspectorSurfaceVisibilityLease<SurfaceView>()
    private var width: Int = 1
    private var height: Int = 1

    @Volatile
    private var frameScheduled: Boolean = false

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

    init {
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
        )
        view?.apply {
            this.scene = this@ArSpatialInspectorRenderer.scene
            this.camera = this@ArSpatialInspectorRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            if (postProcessingSupported) {
                colorGrading = ColorGrading.Builder()
                    .toneMapper(ToneMapper.ACES())
                    .build(engine)
                this.colorGrading = this@ArSpatialInspectorRenderer.colorGrading
            }
        }
        val _ = syncViewQuality()
        applyStudioLighting()
        buildFloorGrid()
        build3dFallbackBoundsWireframe()
        enqueueSubjectTextures()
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
        this.paused = paused
        if (paused) {
            displayPowerMonitor.stop()
            cancelScheduledFrame()
            hideArSurfaceWhilePaused()
            deactivateArCoreSession()
            trimDispatcher.onStopped()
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

    private fun hideArSurfaceWhilePaused() {
        val surface = attachedSurface ?: return
        if (arModeRequested || arCoreSessionActive) concealCameraSurface(surface)
    }

    private fun concealCameraSurface(surface: SurfaceView) {
        if (concealedCameraSurfaces.conceal(surface, surface.visibility == AndroidView.VISIBLE)) {
            surface.visibility = AndroidView.INVISIBLE
        }
    }

    private fun restoreOwnedSurfaceVisibility(surface: SurfaceView) {
        if (concealedCameraSurfaces.restore(surface, surface.visibility == AndroidView.INVISIBLE)) {
            surface.visibility = AndroidView.VISIBLE
        }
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
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
        if (pendingGpuCacheFlush.isPending && !(started && !paused && frameScheduled)) {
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
        if (!frameScheduled) {
            val _ = mainHandler.post {
                if (!destroyed) {
                    drainPendingDeviceTier()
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
        cancelScheduledFrame()
        deactivateArCoreSession()
        val _ = swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
        if (pendingGpuCacheFlush.isPending && !(started && !paused && frameScheduled)) {
            scheduleStoppedGpuCacheFlushDrain()
        }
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
                if (framePassPolicy.renderCameraBackground) {
                    arCoreSceneLayer?.renderCameraBackground(activeRenderer, width, height)
                }
                activeRenderer.render(activeView)
                activeRenderer.endFrame()
                val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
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
            }
        }
        scheduleNextFrame()
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        displayPowerMonitor.stop()
        cancelScheduledFrame()
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        pendingGpuCacheFlushDrainScheduled.set(false)
        pendingGpuCacheFlush.clear()
        textureLoadQueue.clear()
        textureLoadJob?.cancel()
        textureLoadJob = null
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
                gridEntities.clear()
                gridFaces.clear()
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
                view?.let {
                    it.scene = null
                    it.camera = null
                    engine.destroyView(it)
                }
                view = null
                scene?.let { engine.destroyScene(it) }
                scene = null
                renderer?.let { engine.destroyRenderer(it) }
                renderer = null
                if (cameraEntity != 0) {
                    if (camera != null) {
                        engine.destroyCameraComponent(cameraEntity)
                        camera = null
                    }
                    EntityManager.get().destroy(cameraEntity)
                    cameraEntity = 0
                }
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                view = null
                scene = null
                renderer = null
                camera = null
                cameraEntity = 0
                Log.e(TAG, "Abandoned stalled Filament teardown in ArSpatialInspectorRenderer at $stage")
            },
        )
    }

    private fun scheduleNextFrame() {
        if (destroyed || !started || paused || !surfaceLease.ready || frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun cancelScheduledFrame() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(this)
            frameScheduled = false
        }
    }

    private fun recreateSwapChain(holder: SurfaceHolder, generation: Long) {
        val surface = holder.surface
        if (surface == null || !surface.isValid) return
        val _ = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed || !surfaceLease.isCurrentReady(holder, generation),
                isSurfaceValid = surface.isValid,
                create = { engine.createSwapChain(surface) },
                onFailure = { error -> Log.w(TAG, "AR inspector SwapChain creation failed", error) },
            )
        }
        updateViewportAndProjection()
    }

    private fun updateViewportAndProjection() {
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

    private fun applyFramePassPolicy(policy: ArSpatialInspectorFramePassPolicy) {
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

    private fun step3dOrbitStudioFrame() {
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

    private fun stepArCoreFrame(dt: Float) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            arModeRequested = false
            deactivateArCoreSession()
            onArSessionFailed?.invoke("Camera permission is not granted")
            return
        }
        if (arCoreLayerRetirementPending && !retireArCoreSceneLayer()) {
            arModeRequested = false
            onArSessionFailed?.invoke("Previous ARCore camera layer has not been released")
            return
        }
        val sc = scene ?: return

        setFloorGridVisible(false)
        set3dBoundsWireframeVisible(false)
        sc.skybox = null
        applyFramePassPolicy(
            resolveArInspectorFramePassPolicy(
                arModeRequested = true,
                arCoreSessionActive = arCoreSessionActive,
                hasSubmittedCameraFrame = arCoreCameraFrameSubmitted,
            ),
        )

        val bridge = arCoreEglBridge ?: ArCoreEglFrameBridge(
            context = context,
            minScale = ArCoreCoordinateBridge.MIN_SUBJECT_SCALE,
            maxScale = ArCoreCoordinateBridge.MAX_SUBJECT_SCALE,
            defaultAnchorDistanceMeters = ArCoreCoordinateBridge.DEFAULT_TABLETOP_ANCHOR_DISTANCE_METERS,
        ).also {
            it.setSubjectScale(subjectScaleRequested)
            arCoreEglBridge = it
        }
        if (!bridge.isReady) {
            val startResult = bridge.ensureStartedBounded(
                initialWidth = width,
                initialHeight = height,
                lightEstimationEnabled = liveLightMatchRequested,
            )
            if (startResult is ArCoreBridgeStepResult.Failed) {
                deactivateArCoreSession()
                arModeRequested = false
                onArSessionFailed?.invoke(startResult.message)
                return
            }
            if (!bridge.isReady) {
                return
            }
        }

        val layer = arCoreSceneLayer ?: ArCoreFilamentSceneLayer(
            context = context,
            engine = engine,
            scene = sc,
            flatMaterialProvider = { materials?.flat },
        ).also { arCoreSceneLayer = it }

        if (!layer.ensureInitialized(
                cameraTextureId = bridge.cameraTextureId,
                initialWidth = bridge.activeStreamWidth,
                initialHeight = bridge.activeStreamHeight,
            )
        ) {
            deactivateArCoreSession()
            arModeRequested = false
            onArSessionFailed?.invoke("ARCore Filament scene layer unavailable")
            return
        }

        if (!arCoreSessionActive) {
            layer.setVisible(true)
            syncKeyLightShadows()
            arCoreSessionActive = true
            vsyncDirty = true
        }

        val displayRotation = attachedSurface?.display?.rotation ?: Surface.ROTATION_0
        val resetRequested = arResetAnchorRequested
        if (resetRequested) {
            arResetAnchorRequested = false
        }
        val tapX = pendingTapX
        val tapY = pendingTapY
        if (tapX.isFinite() && tapY.isFinite()) {
            pendingTapX = Float.NaN
            pendingTapY = Float.NaN
        }

        val (nearPlane, farPlane) = ArCoreCoordinateBridge.computeSubjectNearFarPlanes(
            subjectScale = subjectScaleRequested,
            subjectRadiusMeters = subject.boundingRadiusMeters,
        )

        val stepResult = bridge.stepFrameBounded(
            displayRotation = displayRotation,
            viewportWidth = width,
            viewportHeight = height,
            near = nearPlane,
            far = farPlane,
            dtSeconds = dt,
            extractLightEstimate = liveLightMatchRequested,
            resetAnchor = resetRequested,
            tapX = tapX,
            tapY = tapY,
            resetScale = subjectScaleRequested,
        )

        val payload = ArCorePassthroughSession.handleBridgeStepResult(
            result = stepResult,
            onTeardownAndDisable = {
                deactivateArCoreSession()
                arModeRequested = false
            },
            onSessionError = { message ->
                onArSessionFailed?.invoke(message)
            },
        ) ?: return

        payload.acquiredBuffer?.let { acquired ->
            if (
                layer.submitCameraHardwareBuffer(
                    hardwareBuffer = acquired.hardwareBuffer,
                    width = acquired.width,
                    height = acquired.height,
                    releaseExecutor = bridge.bufferReleaseExecutor,
                    onReleased = Runnable { acquired.release() },
                )
            ) {
                arCoreCameraFrameSubmitted = true
            }
        }
        applyFramePassPolicy(
            resolveArInspectorFramePassPolicy(
                arModeRequested = arModeRequested,
                arCoreSessionActive = arCoreSessionActive,
                hasSubmittedCameraFrame = arCoreCameraFrameSubmitted,
            ),
        )

        val snapshot = payload.snapshot
        if (snapshot.trackingStatus != lastReportedTracking) {
            lastReportedTracking = snapshot.trackingStatus
            val statusToReport = snapshot.trackingStatus
            val _ = mainHandler.post { onTrackingStatusChanged?.invoke(statusToReport) }
        }

        layer.updateCameraBackgroundUvs(snapshot.transformedUvCoords)
        layer.updateSubjectAnchorVisuals(
            subjectBasePos = Vec3.ZERO,
            subjectFootprintRadiusMeters = subject.footprintRadiusMeters,
            subjectScale = snapshot.subjectScale,
            isAnchored = snapshot.isAnchored,
            hasDetectedPlane = snapshot.hasDetectedPlane,
        )
        layer.updateBoundingBoxOverlay(
            visible = showBoundsOverlay,
            subjectBasePos = Vec3.ZERO,
            boundsSizeMeters = subject.boundsSizeMeters,
        )

        val modelMatrix = ArCoreCoordinateBridge.computeSubjectCameraModelMatrix(
            cameraMatrixAr = snapshot.cameraPoseMatrixAr,
            anchorMatrixAr = snapshot.anchorMatrixAr,
            subjectBasePos = Vec3.ZERO,
            yawOffsetRad = snapshot.anchorYawOffsetRad,
            subjectScale = snapshot.subjectScale,
        )
        val projMatrix = ArCoreCoordinateBridge.floatMatrixToDouble(snapshot.projectionMatrixAr)
        camera?.setModelMatrix(modelMatrix)
        camera?.setCustomProjection(projMatrix, nearPlane.toDouble(), farPlane.toDouble())

        if (liveLightMatchRequested) {
            val estimate = snapshot.lightEstimate
            if (estimate != null) {
                applyArCoreHdrLightEstimate(estimate)
            }
        } else if (arLightingOverrideActive || lightingDirty) {
            lightingDirty = false
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            applyStudioLighting()
            sc.skybox = null
            syncKeyLightShadows()
        }
    }

    /** Never reuse a retired layer's submitted camera frame across AR sessions. */
    private fun retireArCoreSceneLayer(): Boolean {
        val layer = arCoreSceneLayer ?: return true
        if (arCoreLayerRetirementFailed) return false
        arCoreLayerRetirementPending = true
        return try {
            // Do not call native destruction on a backend that cannot drain. A later AR attempt
            // may retry retirement; the layer is never sampled in the meantime.
            val retired = tryRetireArInspectorCameraLayer(
                hideLayer = { layer.setVisible(false) },
                backendDrained = { engine.flushAndWait(SwapChainLifecycleCoordinator.DEFAULT_PROBE_FLUSH_TIMEOUT_NS) },
                destroyLayer = { layer.destroy() },
            )
            if (retired) {
                arCoreSceneLayer = null
                arCoreLayerRetirementPending = false
            }
            retired
        } catch (_: RuntimeException) {
            // A throwing native destroy may have partially released handles; never retry it.
            arCoreLayerRetirementFailed = true
            false
        }
    }

    private fun deactivateArCoreSession() {
        val wasActive = arCoreSessionActive
        arCoreCameraFrameSubmitted = false
        arCoreSessionActive = false
        if (wasActive) vsyncDirty = true
        teardownArCorePassthroughLifecycle(
            hasActiveSession = wasActive ||
                arCoreEglBridge != null ||
                lastReportedTracking != ArCoreTrackingStatus.INACTIVE,
            hasSceneLayer = arCoreSceneLayer != null,
            hasLightingOverride = arLightingOverrideActive,
            pauseAndCloseSession = {
                val bridge = arCoreEglBridge
                arCoreEglBridge = null
                bridge?.release()
            },
            destroySceneLayer = {
                val _ = retireArCoreSceneLayer()
            },
            resetTrackingStatus = {
                if (lastReportedTracking != ArCoreTrackingStatus.INACTIVE) {
                    lastReportedTracking = ArCoreTrackingStatus.INACTIVE
                    val _ = mainHandler.post { onTrackingStatusChanged?.invoke(ArCoreTrackingStatus.INACTIVE) }
                }
            },
            restoreLighting = {
                clearArHdrIndirectLight()
                arLightingOverrideActive = false
                lightingDirty = true
            },
        )
        if (!destroyed) {
            applyFramePassPolicy(
                resolveArInspectorFramePassPolicy(
                    arModeRequested = false,
                    arCoreSessionActive = false,
                    hasSubmittedCameraFrame = false,
                ),
            )
            scene?.skybox = lightingRig.skybox
        }
    }

    private fun applyStudioLighting() {
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = DressingRoomLightingPreset.SOFT_STUDIO,
            castKeyShadows = renderProfile.shadowsEnabled,
            shadowMapSize = renderProfile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
        )
    }

    private fun syncKeyLightShadows() {
        lightingRig.setKeyLightShadows(
            engine = engine,
            enabled = renderProfile.shadowsEnabled,
            shadowMapSize = renderProfile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
        )
    }

    private fun applyArCoreHdrLightEstimate(estimate: ArCoreHdrLightEstimate) {
        val sc = scene ?: return
        val keyEntity = lightingRig.keyLightEntity
        if (keyEntity != 0) {
            val lm = engine.lightManager
            val inst = lm.getInstance(keyEntity)
            if (inst != 0) {
                lm.setDirection(inst, estimate.directionX, estimate.directionY, estimate.directionZ)
                lm.setColor(inst, estimate.colorR, estimate.colorG, estimate.colorB)
                lm.setIntensity(inst, estimate.intensityLux)
            }
        }
        syncKeyLightShadows()
        val prev = arHdrIndirectLight
        val builder = IndirectLight.Builder()
            .irradiance(3, estimate.shCoefficients)
            .intensity(AR_INDIRECT_LIGHT_INTENSITY)
        lightingRig.reflectionsCubemap?.let { builder.reflections(it) }
        val next = builder.build(engine)
        sc.indirectLight = next
        arHdrIndirectLight = next
        if (prev != null) {
            engine.destroyIndirectLight(prev)
        }
        materials?.relight(
            Lighting(
                lightDir = floatArrayOf(-estimate.directionX, -estimate.directionY, -estimate.directionZ),
                lightColor = floatArrayOf(estimate.colorR, estimate.colorG, estimate.colorB),
                ambient = estimate.ambientRgb,
            ),
        )
        arLightingOverrideActive = true
    }

    private fun clearArHdrIndirectLight() {
        val prev = arHdrIndirectLight ?: return
        arHdrIndirectLight = null
        if (scene?.indirectLight === prev) {
            scene?.indirectLight = lightingRig.indirectLight
        }
        engine.destroyIndirectLight(prev)
    }

    private fun rebuildSubjectGeometry() {
        val sc = scene ?: return
        val mats = materials ?: return
        clearSubjectGeometry()
        val lighting = currentLighting()
        appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration

        when (subject) {
            is ArSpatialInspectorSubject.OfflineBuild ->
                uploadPrimList(sc, mats, subject.prims, lighting)

            is ArSpatialInspectorSubject.WorldObject ->
                uploadPrimList(sc, mats, subject.prims, lighting)

            is ArSpatialInspectorSubject.MeshUpload ->
                uploadMeshUploadLod(sc, mats, subject, activeLod, lighting)
        }
        reclaimUnusedRetiredMaterials()
    }

    private fun uploadPrimList(
        sc: Scene,
        mats: Materials,
        prims: List<ArSpatialRenderablePrim>,
        lighting: Lighting,
    ) {
        val profile = renderProfile
        for (prim in prims) {
            val transform = composeTrsMatrix(
                prim.localPosition,
                prim.localRotation,
                prim.scale.x,
                prim.scale.y,
                prim.scale.z,
            )
            val primMesh = PrimVolume.build(prim.params)
            if (primMesh.faces.isEmpty()) continue
            primMesh.faces.forEachIndexed { faceIdx, meshFace ->
                val faceApp = prim.textures?.face(faceIdx) ?: DEFAULT_FACE_APPEARANCE
                val texId = faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
                val meta = texId?.let { textureBudgetController.metadataFor(it) }
                val decision = resolveBuildStudioFaceDecision(
                    faceApp = faceApp,
                    textureHasAlpha = meta?.hasAlpha == true,
                    textureFullyTransparent = meta?.isFullyTransparent == true,
                    allowLit = litMaterialSupported,
                )
                if (decision.isHidden) return@forEachIndexed
                val effectiveShader = resolveArInspectorFaceShader(
                    shader = decision.shader,
                    allowScreenSpaceRefraction = profile.screenSpaceRefractionEnabled,
                    allowLitBlend = profile.allowLitBlend,
                )
                val gpuFace = Geometry.upload(engine, meshFace)
                val baseTex = texId?.let { textureBudgetController.colorTexture(it) }
                val baseNeedsSrgb = baseTex != null && textureBudgetController.colorRequiresShaderSrgbDecode
                val mi = buildMaterialInstance(mats, faceApp, decision, effectiveShader, baseTex, baseNeedsSrgb, lighting)
                val shadowFlags = resolveStudioFaceShadowFlags(effectiveShader)
                val entity = createSubjectEntity(
                    sc = sc,
                    gpuFace = gpuFace,
                    mi = mi,
                    transform = transform,
                    bounds = gpuFace.bounds,
                    castShadows = profile.shadowsEnabled && shadowFlags.castShadows,
                    receiveShadows = profile.shadowsEnabled && shadowFlags.receiveShadows,
                )
                val _ = subjectEntities.add(entity)
                val _ = subjectFaces.add(gpuFace)
            }
        }
    }

    private fun uploadMeshUploadLod(
        sc: Scene,
        mats: Materials,
        meshSubject: ArSpatialInspectorSubject.MeshUpload,
        lod: ArSpatialMeshLod,
        lighting: Lighting,
    ) {
        val normalized = ArSpatialSubjectAdapter.decodeAndNormalizeMeshLod(
            llMeshBytes = meshSubject.llMeshBytes,
            lod = lod,
        ) ?: return
        val transform = composeTrsMatrix(
            normalized.translationOffset,
            Quat.IDENTITY,
            1f,
            1f,
            1f,
        )
        val allowShadows = renderProfile.shadowsEnabled && litMaterialSupported
        for (face in normalized.faces) {
            if (face.vertexCount == 0 || face.indices.isEmpty()) continue
            val gpuFace = Geometry.upload(engine, face)
            val mi = if (litMaterialSupported) {
                mats.faceLit(
                    app = DEFAULT_MESH_APPEARANCE,
                    texture = null,
                    baseTextureRequiresShaderSrgbDecode = false,
                )
            } else {
                mats.face(
                    app = DEFAULT_MESH_APPEARANCE,
                    texture = null,
                    blend = false,
                    light = lighting,
                    doubleSided = true,
                    outputLinear = postProcessingSupported,
                )
            }
            val entity = createSubjectEntity(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = transform,
                bounds = gpuFace.bounds,
                castShadows = allowShadows,
                receiveShadows = allowShadows,
            )
            val _ = subjectEntities.add(entity)
            val _ = subjectFaces.add(gpuFace)
        }
    }

    private fun buildMaterialInstance(
        mats: Materials,
        faceApp: FaceAppearance,
        decision: BuildStudioFaceDecision,
        effectiveShader: WorldRenderOptimization.FilamentFaceShader,
        baseTex: Texture?,
        baseNeedsSrgbDecode: Boolean,
        lighting: Lighting,
    ): MaterialInstance = when (effectiveShader) {
        WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
            mats.faceLitMasked(
                app = faceApp,
                texture = baseTex,
                cutoff = decision.resolvedAlpha.alphaCutoff,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
            mats.faceLitBlend(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
            mats.faceLitRefract(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
            mats.faceLit(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
            mats.face(
                app = faceApp,
                texture = baseTex,
                blend = false,
                light = lighting,
                doubleSided = true,
                outputLinear = postProcessingSupported,
                masked = true,
                cutoff = decision.resolvedAlpha.alphaCutoff,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND ->
            mats.face(
                app = faceApp,
                texture = baseTex,
                blend = true,
                light = lighting,
                doubleSided = true,
                outputLinear = postProcessingSupported,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
        WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        -> mats.face(
            app = faceApp,
            texture = baseTex,
            blend = false,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )
    }

    private fun createSubjectEntity(
        sc: Scene,
        gpuFace: GpuFace,
        mi: MaterialInstance,
        transform: FloatArray,
        bounds: Box,
        castShadows: Boolean,
        receiveShadows: Boolean,
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(bounds)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, gpuFace.indexCount)
            .material(0, mi)
            .culling(false)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .build(engine, entity)
        val tm = engine.transformManager
        tm.create(entity)
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        return entity
    }

    private fun clearSubjectGeometry() {
        val sc = scene
        val em = EntityManager.get()
        for (entity in subjectEntities) {
            sc?.remove(entity)
            engine.destroyEntity(entity)
            em.destroy(entity)
        }
        subjectEntities.clear()
        for (face in subjectFaces) {
            face.destroy(engine)
        }
        subjectFaces.clear()
    }

    private fun buildFloorGrid() {
        val sc = scene ?: return
        val mats = materials ?: return
        clearFloorGrid()
        val gridMeshes = StudioFloorGridGeometry.build()
        val identity = composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f, 1f, 1f)
        val lighting = currentLighting()
        addGridMesh(sc, mats, gridMeshes.minorLines, GRID_MINOR_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.majorLines, GRID_MAJOR_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.xAxis, GRID_X_AXIS_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.yAxis, GRID_Y_AXIS_COLOR, lighting, identity)
        gridAttached = true
    }

    private fun addGridMesh(
        sc: Scene,
        mats: Materials,
        face: MeshFace,
        color: FloatArray,
        lighting: Lighting,
        transform: FloatArray,
    ) {
        if (face.vertexCount == 0 || face.indices.isEmpty()) return
        val gpuFace = Geometry.upload(engine, face)
        val mi = mats.face(
            app = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = color,
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                fullbright = true,
            ),
            texture = null,
            blend = color[3] < 0.99f,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
        )
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 16f, 16f, 0.25f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, gpuFace.indexCount)
            .material(0, mi)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        val tm = engine.transformManager
        tm.create(entity)
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        val _ = gridEntities.add(entity)
        val _ = gridFaces.add(gpuFace)
    }

    private fun setFloorGridVisible(visible: Boolean) {
        val sc = scene ?: return
        if (visible == gridAttached) return
        for (entity in gridEntities) {
            if (visible) sc.addEntity(entity) else sc.remove(entity)
        }
        gridAttached = visible
    }

    private fun clearFloorGrid() {
        val sc = scene
        val em = EntityManager.get()
        for (entity in gridEntities) {
            sc?.remove(entity)
            engine.destroyEntity(entity)
            em.destroy(entity)
        }
        gridEntities.clear()
        for (face in gridFaces) {
            face.destroy(engine)
        }
        gridFaces.clear()
        gridAttached = false
    }

    private fun build3dFallbackBoundsWireframe() {
        val mats = materials ?: return
        val flatMat = mats.flat
        val inst = flatMat.createInstance()
        inst.setParameter("uColor", 0.54f, 0.92f, 1.0f, 0.85f)

        val positions = floatArrayOf(
            -0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f,
            0.5f, 0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f,
            0.5f, 0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f,
        )
        val indices = shortArrayOf(
            0, 1, 1, 2, 2, 3, 3, 0,
            4, 5, 5, 6, 6, 7, 7, 4,
            0, 4, 1, 5, 2, 6, 3, 7,
        )
        val vb = VertexBuffer.Builder()
            .bufferCount(1)
            .vertexCount(8)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .build(engine)
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            val _ = put(positions)
            val _ = position(0)
        }
        vb.setBufferAt(engine, 0, posBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            val _ = put(indices)
            val _ = position(0)
        }
        ib.setBuffer(engine, idxBuf)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f))
            .geometry(0, RenderableManager.PrimitiveType.LINES, vb, ib, 0, indices.size)
            .material(0, inst)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        engine.transformManager.create(entity)
        boundsBoxVb3d = vb
        boundsBoxIb3d = ib
        boundsBoxMi3d = inst
        boundsBoxEntity3d = entity
        boundsBoxAttached3d = false
    }

    private fun update3dFallbackBoundsWireframe() {
        if (!showBoundsOverlay) {
            set3dBoundsWireframeVisible(false)
            return
        }
        set3dBoundsWireframeVisible(true)
        if (boundsBoxEntity3d == 0) return
        val sx = subject.boundsSizeMeters.x.coerceAtLeast(0.01f)
        val sy = subject.boundsSizeMeters.y.coerceAtLeast(0.01f)
        val sz = subject.boundsSizeMeters.z.coerceAtLeast(0.01f)
        val transform = composeTrsMatrix(Vec3(0f, 0f, sz * 0.5f), Quat.IDENTITY, sx, sy, sz)
        val ti = engine.transformManager.getInstance(boundsBoxEntity3d)
        if (ti != 0) {
            engine.transformManager.setTransform(ti, transform)
        }
    }

    private fun set3dBoundsWireframeVisible(visible: Boolean) {
        val sc = scene ?: return
        if (boundsBoxEntity3d == 0 || visible == boundsBoxAttached3d) return
        if (visible) sc.addEntity(boundsBoxEntity3d) else sc.remove(boundsBoxEntity3d)
        boundsBoxAttached3d = visible
    }

    private fun clear3dFallbackBoundsWireframe() {
        if (boundsBoxEntity3d != 0) {
            scene?.remove(boundsBoxEntity3d)
            engine.destroyEntity(boundsBoxEntity3d)
            EntityManager.get().destroy(boundsBoxEntity3d)
            boundsBoxEntity3d = 0
        }
        boundsBoxVb3d?.let { engine.destroyVertexBuffer(it) }
        boundsBoxVb3d = null
        boundsBoxIb3d?.let { engine.destroyIndexBuffer(it) }
        boundsBoxIb3d = null
        boundsBoxMi3d?.let { engine.destroyMaterialInstance(it) }
        boundsBoxMi3d = null
        boundsBoxAttached3d = false
    }

    private fun enqueueSubjectTextures() {
        val caches = assetCacheManager ?: return
        val prims = when (subject) {
            is ArSpatialInspectorSubject.OfflineBuild -> subject.prims
            is ArSpatialInspectorSubject.WorldObject -> subject.prims
            is ArSpatialInspectorSubject.MeshUpload -> return
        }
        val ids = LinkedHashSet<UUID>()
        for (prim in prims) {
            val te = prim.textures ?: continue
            val defaultId = te.default.textureId
            if (defaultId != FaceAppearance.NULL_ID) {
                val _ = ids.add(defaultId)
            }
            for (faceIdx in 0 until MAX_PRIM_FACES) {
                val faceId = te.face(faceIdx).textureId
                if (faceId != FaceAppearance.NULL_ID) {
                    val _ = ids.add(faceId)
                }
            }
        }
        if (ids.isEmpty()) return
        val missingIds = textureBudgetController.selectMissingIdsToLoad(
            activeTextureIds = ids,
            deviceTier = deviceTier,
        )
        if (missingIds.isNotEmpty()) {
            val _ = textureLoadQueue.enqueue(missingIds)
        }
        if (!textureLoadQueue.isBatchRunning) {
            launchTextureBatch(caches)
        }
    }

    private fun launchTextureBatch(caches: AssetCacheManager) {
        if (destroyed || textureLoadJob?.isActive == true) return
        val currentTier = deviceTier
        val remainingSlots = textureBudgetController.remainingTextureSlots(currentTier)
        val remainingBytes = textureBudgetController.remainingDecodedBytes(currentTier)
        if (remainingSlots <= 0 || remainingBytes <= 0L) {
            textureLoadQueue.clearPending()
            return
        }
        val batch = textureLoadQueue.startNextBatch() ?: return
        val budget = DressingRoomTextureBudget.forDeviceTier(currentTier)
        val effectiveGrid = OfflineDressingRoomAssetLoader.resolveGridCacheKey(
            snapshotGridKey = "",
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = GridCacheKey::sanitize,
        )
        textureLoadJob = loadScope.launch {
            var completed = false
            try {
                val decodedMap = LinkedHashMap<UUID, TextureData>()
                val missedIds = ArrayList<UUID>()
                val targetMax = budget.maxTextureDim.coerceAtLeast(64)
                var decodedBytes = 0L
                for (id in batch.ids) {
                    if (decodedMap.size >= remainingSlots || decodedBytes >= remainingBytes) break
                    val bytes = caches.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                    if (bytes == null) {
                        val _ = missedIds.add(id)
                        continue
                    }
                    val decoded = try {
                        val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                        val img = J2kDecoder.decode(
                            bytes = bytes,
                            discardLevels = discardLevels,
                            maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L),
                        )
                        val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
                        val topDown = TextureOps.toTopDownRgba(sized)
                        TextureData(
                            width = sized.width,
                            height = sized.height,
                            hasAlpha = topDown.hasAlpha,
                            levels = listOf(topDown.rgba),
                            isFullyTransparent = topDown.isFullyTransparent,
                            isTopDown = true,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (decoded == null) {
                        val _ = missedIds.add(id)
                        continue
                    }
                    val texBytes = decoded.levels.sumOf { it.size.toLong() }
                    if (decodedBytes + texBytes > remainingBytes) break
                    decodedMap[id] = decoded
                    decodedBytes += texBytes
                }
                withContext(Dispatchers.Main) {
                    if (destroyed || !textureLoadQueue.isActiveBatch(batch)) return@withContext
                    val completedIds = LinkedHashSet<UUID>()
                    for (id in missedIds) {
                        textureBudgetController.markAttempted(id)
                        val _ = completedIds.add(id)
                    }
                    var uploadedCount = 0
                    if (decodedMap.isNotEmpty()) {
                        uploadedCount = textureBudgetController.commitDecodedTextures(
                            decoded = decodedMap,
                            deviceTier = deviceTier,
                        ) { texData, internalFormat ->
                            val rgba = texData.levels.firstOrNull() ?: return@commitDecodedTextures null
                            runCatching {
                                val tex = Texture.Builder()
                                    .width(texData.width)
                                    .height(texData.height)
                                    .levels(1)
                                    .sampler(Texture.Sampler.SAMPLER_2D)
                                    .format(internalFormat)
                                    .build(engine)
                                val buf = stagingBufferPool.acquire(rgba.size)
                                var handedToFilament = false
                                try {
                                    val _ = buf.put(rgba)
                                    val _ = buf.flip()
                                    tex.uploadImage(
                                        engine = engine,
                                        level = 0,
                                        buffer = buf,
                                        format = Texture.Format.RGBA,
                                        type = Texture.Type.UBYTE,
                                        callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                                        callback = Runnable { stagingBufferPool.release(buf) },
                                    )
                                    handedToFilament = true
                                    tex
                                } catch (e: Throwable) {
                                    if (!handedToFilament) {
                                        stagingBufferPool.release(buf)
                                    }
                                    engine.destroyTexture(tex)
                                    throw e
                                }
                            }.getOrNull()
                        }
                        for (id in decodedMap.keys) {
                            if (textureBudgetController.colorTexture(id) != null) {
                                val _ = completedIds.add(id)
                            }
                        }
                    }
                    val _ = textureLoadQueue.completeBatch(batch, completedIds)
                    completed = true
                    textureLoadJob = null
                    if (uploadedCount > 0) {
                        trimCoordinator.onTexturesUploaded()
                        subjectGeometryDirty = true
                    }
                    if (!destroyed && textureLoadQueue.hasPending) {
                        launchTextureBatch(caches)
                    }
                }
            } finally {
                if (!completed) {
                    textureLoadQueue.releaseBatch(batch)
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
        syncVSyncAndDisplayInfo()
        val evictedTextures = textureBudgetController.enforceTierCap(
            deviceTier = nextTier,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament flushAndWait($waitedNanos ns) timed out during AR inspector tier-cap eviction ($nextTier)",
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
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        subjectGeometryDirty = true
        if (upgraded && swapChainCoordinator.windowSwapChain != null && started && !paused) {
            enqueueSubjectTextures()
        }
    }

    private fun syncViewQuality(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ): Boolean {
        val activeView = view ?: return false
        val powerState = telemetry.powerState
        val nextProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            batterySaverEnabled = powerState.effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            gameMode = powerState.gameMode,
        )
        val previousProfile = appliedRenderProfile
        renderProfile = nextProfile
        val profileChanged = previousProfile != nextProfile
        if (!viewQualityDirty && !profileChanged) return false
        viewQualityDirty = false
        appliedRenderProfile = nextProfile

        activeView.isScreenSpaceRefractionEnabled = nextProfile.screenSpaceRefractionEnabled
        activeView.antiAliasing = if (nextProfile.antiAliasingEnabled) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        activeView.dithering = if (postProcessingSupported && nextProfile.dithering == FilamentDithering.TEMPORAL) {
            View.Dithering.TEMPORAL
        } else {
            View.Dithering.NONE
        }
        val resProfile = nextProfile.resolutionProfile
        activeView.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = resProfile.enabled
            minScale = resProfile.minScale
            maxScale = resProfile.maxScale
            quality = if (resProfile.highQualityUpscaling) View.QualityLevel.MEDIUM else View.QualityLevel.LOW
        }
        applyStudioViewShadowAndSsao(
            view = activeView,
            shadowsEnabled = nextProfile.shadowsEnabled,
            ssaoEnabled = nextProfile.ssaoEnabled,
            ssaoResolution = nextProfile.ssaoResolution,
            ssaoQuality = nextProfile.ssaoQuality,
        )
        syncKeyLightShadows()
        val _ = materials?.setAnisotropy(nextProfile.anisotropyLevel)
        if (
            previousProfile != null &&
            (
                previousProfile.shadowsEnabled != nextProfile.shadowsEnabled ||
                    previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled ||
                    previousProfile.allowLitBlend != nextProfile.allowLitBlend
                )
        ) {
            subjectGeometryDirty = true
        }
        return profileChanged
    }

    private fun syncVSyncAndDisplayInfo(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ) {
        val activeRenderer = renderer ?: return
        val telemetryChanged = telemetry != pacingCoordinator.appliedDisplayTelemetry
        if (telemetryChanged || viewQualityDirty) {
            val _ = syncViewQuality(telemetry)
        }
        val effectiveFrameRateCap = resolveArInspectorFrameRateCap(
            arModeActive = arModeRequested && arCoreSessionActive,
            profile = renderProfile,
            powerState = telemetry.powerState,
        )
        val sync = pacingCoordinator.syncDisplayTelemetry(
            telemetry = telemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = effectiveFrameRateCap,
            batterySaverEnabled = telemetry.powerState.effectiveBatterySaver,
            forceSync = vsyncDirty,
        )
        vsyncDirty = false
        if (sync.displayInfoDirty) {
            activeRenderer.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
        }
        if (sync.vsyncDirty) {
            val decision = sync.decision
            activeRenderer.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
        }
    }

    private fun reclaimUnusedRetiredMaterials() {
        val mats = materials ?: return
        val rm = engine.renderableManager
        val activeNativeObjects = HashSet<Long>((subjectEntities.size + gridEntities.size + 1) * 2)
        collectActiveRenderableMaterialHandles(
            entities = subjectEntities,
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
        collectActiveRenderableMaterialHandles(
            entities = gridEntities,
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
        if (boundsBoxEntity3d != 0) {
            collectActiveRenderableMaterialHandles(
                entities = listOf(boundsBoxEntity3d),
                out = activeNativeObjects,
                instanceOf = rm::getInstance,
                primitiveCountOf = rm::getPrimitiveCount,
                materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
            )
        }
        val _ = mats.reclaimUnusedRetired(activeNativeObjects)
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        val _ = executeArSpatialInspectorTrim(
            tier = tier,
            fromStoppedHandler = fromStoppedHandler,
            hasVisibleActiveSurface = started && !paused && swapChainCoordinator.windowSwapChain != null,
            trimCoordinator = trimCoordinator,
            textureBudgetController = textureBudgetController,
            textureLoadQueue = textureLoadQueue,
            trimDispatcher = trimDispatcher,
            cancelTextureLoad = {
                textureLoadQueue.clearPendingAndInFlight()
                textureLoadJob?.cancel()
                textureLoadJob = null
            },
            clearSubjectGeometry = ::clearSubjectGeometry,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(TAG, "Filament flushAndWait($waitedNanos ns) timed out during AR inspector trim ($tier)")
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
                materials?.trimCaches(aggressive = aggressive)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
            releaseScratchBuffers = {
                Geometry.releaseScratchBuffers()
            },
            onAggressiveTrimCompleted = {
                if (arCoreSessionActive || arCoreEglBridge != null || arCoreSceneLayer != null) {
                    deactivateArCoreSession()
                }
                clearArHdrIndirectLight()
                arLightingOverrideActive = false
                lightingDirty = true
            },
            markSceneGeometryDirty = {
                subjectGeometryDirty = true
            },
            requestActiveFrame = ::scheduleNextFrame,
        )
    }

    private fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val request = pendingGpuCacheFlush.consume() ?: return
        val result = trimCoordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            cancelTextureLoad = {
                textureLoadQueue.clearPendingAndInFlight()
                textureLoadJob?.cancel()
                textureLoadJob = null
            },
            clearPrimScene = ::clearSubjectGeometry,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(TAG, "Filament flushAndWait($waitedNanos ns) timed out during AR inspector GPU cache flush; deferring teardown")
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
            clearStagingPool = {
                stagingBufferPool.clear()
            },
            clearSessionCaches = {},
            releaseScratchBuffers = {
                Geometry.releaseScratchBuffers()
            },
            markSceneGeometryDirty = {
                subjectGeometryDirty = true
            },
            requestActiveFrameIfVisible = {
                val hasVisibleSurface = started && !paused && swapChainCoordinator.windowSwapChain != null
                if (!fromStoppedHandler && hasVisibleSurface) {
                    scheduleNextFrame()
                }
            },
        )
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        if (!result.completed) {
            pendingGpuCacheFlush.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
    }

    private fun currentLighting(): Lighting {
        val preset = DressingRoomLightingPreset.SOFT_STUDIO
        return Lighting(
            lightDir = floatArrayOf(-preset.keyDirection[0], -preset.keyDirection[1], -preset.keyDirection[2]),
            lightColor = preset.keyColor,
            ambient = preset.ambientSh,
        )
    }

    companion object {
        private const val TAG = "ArSpatialInspector"
        private const val NEAR_PLANE_3D_METERS = 0.05f
        private const val FAR_PLANE_3D_METERS = 500.0f
        private const val AR_INDIRECT_LIGHT_INTENSITY = 28_000f
        private const val MAX_PRIM_FACES = 9

        private val DIRECT_CALLBACK_EXECUTOR = Executor { r -> r.run() }

        private val DEFAULT_FACE_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.82f, 0.84f, 0.88f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = false,
        )

        private val DEFAULT_MESH_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.84f, 0.80f, 0.74f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = false,
        )

        private val GRID_MINOR_COLOR = floatArrayOf(0.32f, 0.36f, 0.42f, 0.40f)
        private val GRID_MAJOR_COLOR = floatArrayOf(0.48f, 0.54f, 0.62f, 0.65f)
        private val GRID_X_AXIS_COLOR = floatArrayOf(0.88f, 0.34f, 0.34f, 0.85f)
        private val GRID_Y_AXIS_COLOR = floatArrayOf(0.34f, 0.82f, 0.48f, 0.85f)

        internal fun defaultOrbitCameraFor(subject: ArSpatialInspectorSubject): BuildStudioCameraState {
            val center = Vec3(0f, 0f, subject.boundsSizeMeters.z * 0.5f)
            val radius = max(0.35f, subject.boundingRadiusMeters)
            return BuildStudioCameraState.reset().focusOn(center, radius)
        }
    }
}

internal fun <T : Any> executeArSpatialInspectorTrim(
    tier: MemoryTrimTier,
    fromStoppedHandler: Boolean,
    hasVisibleActiveSurface: Boolean,
    trimCoordinator: BuildStudioTrimCoordinator<T>,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    trimDispatcher: RenderThreadTrimDispatcher,
    cancelTextureLoad: () -> Unit,
    clearSubjectGeometry: () -> Unit,
    flushAndWait: () -> Boolean,
    onBeforeDestroyTexture: (T) -> Unit,
    destroyTexture: (T) -> Unit,
    trimMaterials: (aggressive: Boolean) -> Unit,
    reclaimRetiredMaterials: () -> Unit,
    clearStagingPool: () -> Unit,
    releaseScratchBuffers: () -> Unit,
    onAggressiveTrimCompleted: () -> Unit,
    markSceneGeometryDirty: () -> Unit,
    requestActiveFrame: () -> Unit,
): BuildStudioTrimResult {
    val result = trimCoordinator.executeNormalTrim(
        cancelTextureLoad = cancelTextureLoad,
        clearPrimScene = clearSubjectGeometry,
        flushAndWait = flushAndWait,
        onBeforeDestroyTexture = onBeforeDestroyTexture,
        destroyTexture = destroyTexture,
        trimMaterials = { trimMaterials(tier.isAggressive) },
        reclaimRetiredMaterials = reclaimRetiredMaterials,
        clearStagingPool = clearStagingPool,
        clearSessionCaches = {},
        releaseScratchBuffers = releaseScratchBuffers,
        markSceneGeometryDirty = markSceneGeometryDirty,
        requestActiveFrameIfVisible = {
            if (!fromStoppedHandler && hasVisibleActiveSurface) {
                requestActiveFrame()
            }
        },
    )
    if (result.completed && tier.isAggressive) {
        onAggressiveTrimCompleted()
    }
    textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
    if (!result.completed) {
        val _ = trimDispatcher.scheduleRetry(tier)
    } else {
        trimDispatcher.resetRetries()
    }
    return result
}

/**
 * Pure-Kotlin coordinator for [ArSpatialInspectorRenderer.destroy], integrating ARCore stream
 * teardown with [destroyFilamentRendererBounded] so:
 * - On a healthy Filament backend, [destroyArCoreSceneLayer] destroys and flushes the Filament
 *   camera stream before [releaseArCoreBridge] tears down `ArCoreEglFrameBridge`.
 * - On a wedged Filament backend (initial flush timeout), [destroyArCoreSceneLayer] is skipped to
 *   avoid an unbounded or extra stall on native Filament calls; [abandonArCoreSceneLayerCpuOnly]
 *   clears Kotlin references and [releaseArCoreBridge] releases the bridge with deferred
 *   `ImageReader` closure.
 * - If [destroyArCoreSceneLayer] returns `false` (stream flush timed out), [releaseArCoreBridge]
 *   still runs and native engine teardown is abandoned safely.
 */
internal inline fun destroyArSpatialInspectorRendererBounded(
    timeoutNanos: Long = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
    flushAndWait: (Long) -> Boolean,
    hasAnySwapChain: () -> Boolean,
    onInitialFlushTimeout: (Long) -> Unit,
    onPostSwapChainFlushTimeout: (Long) -> Unit,
    destroyArCoreSceneLayer: () -> Boolean,
    releaseArCoreBridge: () -> Unit,
    abandonArCoreSceneLayerCpuOnly: () -> Unit,
    destroyRemainingSceneResources: () -> Boolean,
    abandonRemainingResourcesCpuOnly: () -> Unit,
    destroyAllSwapChains: () -> Unit,
    abandonAllSwapChains: () -> Unit,
    releaseScratchBuffers: () -> Unit = {},
    destroyEngineAndCoreHandles: () -> Unit,
    onAbandonStalledBackend: (stage: String) -> Unit,
): Boolean = destroyFilamentRendererBounded(
    timeoutNanos = timeoutNanos,
    flushAndWait = flushAndWait,
    hasAnySwapChain = hasAnySwapChain,
    onInitialFlushTimeout = onInitialFlushTimeout,
    onPostSwapChainFlushTimeout = onPostSwapChainFlushTimeout,
    destroySceneResources = {
        val streamFlushed = destroyArCoreSceneLayer()
        releaseArCoreBridge()
        if (!streamFlushed) {
            return@destroyFilamentRendererBounded false
        }
        destroyRemainingSceneResources()
    },
    abandonResourcesCpuOnly = {
        abandonArCoreSceneLayerCpuOnly()
        releaseArCoreBridge()
        abandonRemainingResourcesCpuOnly()
    },
    destroyAllSwapChains = destroyAllSwapChains,
    abandonAllSwapChains = abandonAllSwapChains,
    releaseScratchBuffers = releaseScratchBuffers,
    destroyEngineAndCoreHandles = destroyEngineAndCoreHandles,
    onAbandonStalledBackend = onAbandonStalledBackend,
)
