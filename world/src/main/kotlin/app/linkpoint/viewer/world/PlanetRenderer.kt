package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentCameraExposurePlan
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentTaaQualityPlan
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.PlanetMesh
import app.linkpoint.core.worlds.Quatd
import app.linkpoint.core.worlds.Vec3d
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.PresentationPacingPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.ToneMapper
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure-Kotlin helper that evaluates the pre-flight backend status for Linkpoint Worlds using the
 * same capability probe, driver denylist, and user backend/API preferences as [WorldRenderer].
 */
internal fun resolvePlanetBackendStatus(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): RenderBackendStatus = RenderBackendProbe.evaluatePreFlight(
    requested = requestedBackend,
    glesMajor = glesMajor,
    glesMinor = glesMinor,
    filamentApiPreference = filamentApiPreference,
    vulkanCapability = vulkanCapability,
    filamentInitError = filamentInitError,
    vulkanRuntimeFallbackActive = vulkanRuntimeFallbackActive,
    vulkanRuntimeFallbackLatch = vulkanRuntimeFallbackLatch,
)

/**
 * Pure-Kotlin pre-flight decision for [PlanetRenderer] that preserves [RenderBackendStatus.activeBackend],
 * [RenderBackendStatus.activeFilamentApi], and [RenderBackendStatus.fallbackReason] from
 * [RenderBackendProbe.evaluatePreFlight] so OpenGL ES 2.0 devices bypass native Filament init.
 */
data class PlanetPreFlightDecision(
    val activeBackend: RenderEngineBackend,
    val activeFilamentApi: FilamentBackendApi,
    val fallbackReason: RenderFallbackReason?,
) {
    val isFilamentSupported: Boolean
        get() = activeBackend == RenderEngineBackend.FILAMENT
}

fun evaluatePlanetPreFlight(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): PlanetPreFlightDecision {
    val status = resolvePlanetBackendStatus(
        vulkanCapability = vulkanCapability,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        requestedBackend = requestedBackend,
        filamentApiPreference = filamentApiPreference,
        filamentInitError = filamentInitError,
        vulkanRuntimeFallbackActive = vulkanRuntimeFallbackActive,
        vulkanRuntimeFallbackLatch = vulkanRuntimeFallbackLatch,
    )
    return PlanetPreFlightDecision(
        activeBackend = status.activeBackend,
        activeFilamentApi = status.activeFilamentApi,
        fallbackReason = status.fallbackReason,
    )
}

fun evaluatePlanetPreFlight(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
): PlanetPreFlightDecision {
    val (glesMajor, glesMinor) = RenderBackendProbe.detectDeviceGlEsVersion(context)
    val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(context, allowEglProbe = false)
    val activeLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(context)
    return evaluatePlanetPreFlight(
        vulkanCapability = vulkanCapability,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        requestedBackend = requestedBackend,
        filamentApiPreference = filamentApiPreference,
        filamentInitError = filamentInitError,
        vulkanRuntimeFallbackActive = activeLatch != null,
        vulkanRuntimeFallbackLatch = activeLatch,
    )
}

/**
 * Pure-Kotlin helper that selects the requested Filament graphics API for [PlanetRenderer]
 * using the same Vulkan capability probe, driver denylist, and user preferences as [WorldRenderer].
 */
internal fun resolvePlanetFilamentApi(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): FilamentBackendApi = resolvePlanetBackendStatus(
    vulkanCapability = vulkanCapability,
    glesMajor = glesMajor,
    glesMinor = glesMinor,
    requestedBackend = requestedBackend,
    filamentApiPreference = filamentApiPreference,
    filamentInitError = filamentInitError,
    vulkanRuntimeFallbackActive = vulkanRuntimeFallbackActive,
    vulkanRuntimeFallbackLatch = vulkanRuntimeFallbackLatch,
).activeFilamentApi

internal fun resolvePlanetFilamentApi(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
): FilamentBackendApi = evaluatePlanetPreFlight(
    context = context,
    requestedBackend = requestedBackend,
    filamentApiPreference = filamentApiPreference,
).activeFilamentApi

/**
 * Pure-Kotlin render budget profile for [PlanetRenderer] resolved from [DeviceTier],
 * Battery Saver state, and live [ThermalHeadroomTier] telemetry.
 */
data class PlanetRenderProfile(
    val deviceTier: DeviceTier,
    val terrainResolution: Int,
    val seaResolution: Int,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val postProcessingEnabled: Boolean,
    val antiAliasingEnabled: Boolean,
    val temporalDitheringEnabled: Boolean,
    val capTo30Fps: Boolean,
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.HIGH,
)

/**
 * Shared lighting, mesh density, and View quality policy helpers for [PlanetRenderer] and
 * [app.linkpoint.viewer.world.gles.GlesPlanetRenderer], kept consistent with [WorldRenderer]
 * and unit-testable on the JVM without native Filament handles.
 */
object PlanetRendererConfig {
    /** Normalized vector pointing toward the directional sun. */
    val SUN_DIRECTION: FloatArray = normalize3(0.4f, 0.8f, 0.45f)

    /** Warm sunlight RGB color matching the planet's sky palette. */
    val SUN_COLOR: FloatArray = floatArrayOf(0.85f, 0.82f, 0.75f)

    /** 1-band ambient spherical harmonic irradiance so the shaded hemisphere stays legible. */
    val AMBIENT_SH: FloatArray = floatArrayOf(0.35f, 0.38f, 0.42f)

    /** Normalized sun intensity consistent with `WorldRenderer.SUN_INTENSITY` (design §6). */
    const val SUN_INTENSITY: Float = 3.0f

    /**
     * Resolve the normalized Filament camera exposure (`exposure = 1.0f`, `f/1.0`, `1.2s`, `100 ISO`)
     * consistent with [WorldRenderer] so [SUN_INTENSITY] and [AMBIENT_SH] render at intended brightness.
     */
    fun resolveCameraExposure(): FilamentCameraExposurePlan = FilamentRenderPolicy.resolveCameraExposure(
        adaptiveExposureEnabled = false,
        adaptiveExposureEv = 0f,
    )

    const val LOW_TERRAIN_RESOLUTION: Int = 24
    const val LOW_SEA_RESOLUTION: Int = 16
    const val LOW_MID_TERRAIN_RESOLUTION: Int = 36
    const val LOW_MID_SEA_RESOLUTION: Int = 24
    const val FULL_TERRAIN_RESOLUTION: Int = PlanetMeshLoader.TERRAIN_RESOLUTION
    const val FULL_SEA_RESOLUTION: Int = PlanetMeshLoader.SEA_RESOLUTION

    /** Resolve the complete [PlanetRenderProfile] from hardware tier, power saver, and thermal state. */
    fun resolveRenderProfile(
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean = false,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        pictureInPictureMode: Boolean = false,
        postProcessingSupported: Boolean = true,
        gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
    ): PlanetRenderProfile {
        val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
        val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
        val resolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
            dynamicResolutionEnabled = true,
            drawDistanceMeters = tierDefaults.drawDistanceMeters,
            maxDrawnObjects = tierDefaults.maxDrawnObjects,
            batterySaverEnabled = batterySaverEnabled,
            pictureInPictureMode = pictureInPictureMode,
            thermalTier = thermalTier,
            deviceTier = deviceTier,
            gameMode = gameMode,
            dynamicResolutionSupported = postProcessingSupported,
        )
        val reducedQuality = deviceTier == DeviceTier.CONSTRAINED || thermalTier == ThermalHeadroomTier.THROTTLED
        val bufferAndDithering = FilamentRenderPolicy.resolveViewBufferAndDithering(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            reducedQuality = effectiveBatteryEco || thermalTier == ThermalHeadroomTier.THROTTLED,
        )
        val capTo30Fps = deviceTier == DeviceTier.CONSTRAINED ||
            effectiveBatteryEco ||
            thermalTier == ThermalHeadroomTier.THROTTLED ||
            pictureInPictureMode
        return PlanetRenderProfile(
            deviceTier = deviceTier,
            terrainResolution = PlanetMeshLoader.terrainResolutionFor(deviceTier),
            seaResolution = PlanetMeshLoader.seaResolutionFor(deviceTier),
            resolutionProfile = resolutionProfile,
            // Publish #646: Filament post-processing programs abort on software
            // OpenGL ES renderers, so the planet view renders without them there.
            postProcessingEnabled = postProcessingSupported,
            antiAliasingEnabled = !reducedQuality && postProcessingSupported,
            temporalDitheringEnabled = bufferAndDithering.dithering == FilamentDithering.TEMPORAL &&
                !resolutionProfile.spatialUpscalingActive,
            capTo30Fps = capTo30Fps,
            hdrColorBufferQuality = bufferAndDithering.hdrColorBufferQuality,
        )
    }

    /**
     * Resolve the effective [FrameRateCap] from the user-selected [userFrameRateCap] and
     * whether the active render profile mandates a 30 FPS cap ([capTo30Fps]).
     */
    fun resolveEffectiveFrameRateCap(
        userFrameRateCap: FrameRateCap,
        capTo30Fps: Boolean,
    ): FrameRateCap {
        if (!capTo30Fps) return userFrameRateCap
        val userFps = userFrameRateCap.targetFps
        val cap30Fps = FrameRateCap.FPS_30.targetFps ?: 30
        return if (userFps != null && userFps < cap30Fps) {
            userFrameRateCap
        } else {
            FrameRateCap.FPS_30
        }
    }

    /** Resolve the nearest SL [GraphicsPreset] tier from [PlanetRenderSettings]. */
    fun resolveQualityTier(settings: PlanetRenderSettings): GraphicsPreset {
        var best = GraphicsPreset.MID
        var bestScore = Float.MAX_VALUE
        for (preset in GraphicsPreset.entries) {
            val score =
                abs(preset.drawDistanceMeters - settings.drawDistanceMeters) / 64f +
                    abs(preset.maxDrawnObjects - settings.maxDrawnObjects) / 400f +
                    abs(preset.lodFactor - settings.lodFactor) * 1.2f
            if (score < bestScore) {
                bestScore = score
                best = preset
            }
        }
        return best
    }

    /**
     * Scale `PlanetMesh.generate` terrain and sea resolutions from the active quality tier,
     * device tier, and power state: 24/16 on Constrained, Low, or Battery Saver, 36/24 on Low-Mid,
     * and 48/32 on Mid through Ultra.
     */
    fun resolveMeshResolution(
        settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
        powerConstrained: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): PlanetMeshResolution {
        val tier = resolveQualityTier(settings)
        return when {
            deviceTier == DeviceTier.CONSTRAINED || settings.batterySaverEnabled || powerConstrained || tier == GraphicsPreset.LOW ->
                PlanetMeshResolution(terrain = LOW_TERRAIN_RESOLUTION, sea = LOW_SEA_RESOLUTION)

            tier == GraphicsPreset.LOW_MID ->
                PlanetMeshResolution(terrain = LOW_MID_TERRAIN_RESOLUTION, sea = LOW_MID_SEA_RESOLUTION)

            else ->
                PlanetMeshResolution(terrain = FULL_TERRAIN_RESOLUTION, sea = FULL_SEA_RESOLUTION)
        }
    }

    /** Resolve Dynamic Resolution scaling consistent with [WorldRenderer]. */
    fun resolveDynamicResolutionProfile(
        settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        osPowerSaveMode: Boolean = false,
        pictureInPictureMode: Boolean = false,
        dynamicResolutionSupported: Boolean = true,
        effectiveBatterySaver: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): WorldRenderOptimization.RenderResolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
        dynamicResolutionEnabled = settings.dynamicResolutionEnabled,
        drawDistanceMeters = settings.drawDistanceMeters,
        maxDrawnObjects = settings.maxDrawnObjects,
        batterySaverEnabled = settings.batterySaverEnabled || osPowerSaveMode || effectiveBatterySaver,
        pictureInPictureMode = pictureInPictureMode,
        thermalTier = thermalTier,
        deviceTier = deviceTier,
        dynamicResolutionSupported = dynamicResolutionSupported,
    )

    /**
     * Resolve whether [powerState] should thermally throttle Filament quality/post-FX options,
     * treating any non-[ThermalHeadroomTier.NORMAL] tier (including [ThermalHeadroomTier.PRE_THROTTLE])
     * as thermally throttled to match `WorldRendererHudDelegate.currentPowerLoadPolicy`.
     */
    fun isThermalThrottlingActive(powerState: DevicePowerState): Boolean = powerState.thermalThrottling || powerState.thermalTier != ThermalHeadroomTier.NORMAL

    /** Resolve Filament AA / post-FX options consistent with [WorldRenderer]. */
    fun resolveQualityPostOptions(
        settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
        thermalThrottling: Boolean = false,
        osPowerSaveMode: Boolean = false,
        postProcessingActive: Boolean = true,
        motionVectorsSupported: Boolean = true,
        dynamicResolutionActive: Boolean = false,
        fsrUpscalingActive: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        fxaaSupported: Boolean = true,
        postProcessingSupported: Boolean = true,
        effectiveBatterySaver: Boolean = false,
    ): WorldRenderOptimization.QualityPostOptionsProfile = WorldRenderOptimization.resolveQualityPostOptions(
        antiAliasingMode = settings.antiAliasingMode,
        ssaoQuality = SsaoQuality.OFF,
        ssrEnabled = false,
        dynamicSkyIbl = false,
        postProcessingActive = postProcessingActive,
        batterySaverEnabled = settings.batterySaverEnabled || osPowerSaveMode || effectiveBatterySaver,
        thermalThrottling = thermalThrottling,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = fsrUpscalingActive,
        deviceTier = deviceTier,
        presetLevel = resolveQualityTier(settings).level,
        motionVectorsSupported = motionVectorsSupported,
        stereoActive = false,
        fxaaSupported = fxaaSupported,
        postProcessingSupported = postProcessingSupported,
        hasRefractiveMaterials = false,
    )

    /**
     * Resolve the effective [FilamentTaaQualityPlan] applied by [PlanetRenderer.syncViewQuality],
     * clamping to [FilamentTaaQualityPlan.DISABLED] whenever profile-level AA is disabled.
     */
    fun resolveViewTaaPlan(
        qualityPost: WorldRenderOptimization.QualityPostOptionsProfile,
        antiAliasingEnabled: Boolean,
    ): FilamentTaaQualityPlan = if (antiAliasingEnabled && qualityPost.taaEnabled) {
        qualityPost.taaPlan
    } else {
        FilamentTaaQualityPlan.DISABLED
    }

    /**
     * Resolve Filament `View.MultiSampleAntiAliasingOptions.customResolve` for [PlanetRenderer],
     * enabling tone-mapped HDR MSAA custom resolve only on unthrottled [DeviceTier.HIGH_END]
     * devices when MSAA and HDR post-processing are active.
     */
    fun resolveMsaaCustomResolve(
        msaaSampleCount: Int,
        deviceTier: DeviceTier,
        postProcessingEnabled: Boolean,
        throttled: Boolean = false,
    ): Boolean = msaaSampleCount > 1 &&
        deviceTier == DeviceTier.HIGH_END &&
        postProcessingEnabled &&
        !throttled

    /** Resolve color grading output and temporal dithering profile consistent with [WorldRenderer]. */
    fun resolveColorGradingOutputProfile(
        settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
        displayWideColorGamut: Boolean = false,
        osPowerSaveMode: Boolean = false,
        thermalThrottling: Boolean = false,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        effectiveBatterySaver: Boolean = false,
    ): WorldRenderOptimization.ColorGradingOutputProfile = WorldRenderOptimization.resolveColorGradingOutputProfile(
        phototoolsGradingActive = false,
        displayWideColorGamut = displayWideColorGamut,
        batterySaverEnabled = settings.batterySaverEnabled || effectiveBatterySaver,
        osPowerSaveMode = osPowerSaveMode,
        thermalThrottling = thermalThrottling,
        thermalTier = thermalTier,
    )

    private fun normalize3(x: Float, y: Float, z: Float): FloatArray {
        val len = sqrt(x * x + y * y + z * z)
        return if (len > 1e-6f) floatArrayOf(x / len, y / len, z / len) else floatArrayOf(0f, 1f, 0f)
    }
}

/** Pre-generated cubesphere terrain and sea meshes built off the UI thread. */
data class PlanetMeshes(
    val terrain: PlanetMesh,
    val sea: PlanetMesh,
)

/**
 * B0 planet renderer: Filament surface + seeded cubesphere terrain + sea
 * sphere + avatar marker, driven by a [WorldSession].
 *
 * Deliberately separate from WorldRenderer (which is Linden-session-shaped).
 * Shared with the Linden path: Vulkan-with-GLES-fallback engine creation,
 * guarded Filament surface lifecycle, View AA/ColorGrading/DynamicResolution,
 * AdaptiveVSyncController / DevicePowerDisplayMonitor pacing,
 * [Materials] (`prim_lit` / `flat`), and tangent-quat vertex packing in [Geometry].
 *
 * Precision: session state is f64 world space; conversion to f32 happens
 * here at upload, relative to the planet centre / camera.
 */
class PlanetRenderer(
    context: Context,
    private val session: WorldSession,
    settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
    meshes: PlanetMeshes? = null,
    requestedFilamentApi: FilamentBackendApi = resolvePlanetFilamentApi(
        context = context,
        requestedBackend = settings.renderEngineBackend,
        filamentApiPreference = settings.filamentGraphicsApi,
    ),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    private val memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    /** Current control intent, read each frame; pads write, renderer consumes. */
    val input: () -> MoveInput,
) : PlanetRenderSurface,
    Choreographer.FrameCallback {

    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingTrim = PendingTrimSignal()
    private val pendingDeviceTier = PendingDeviceTierSignal()

    @Volatile
    private var started = false

    @Volatile
    private var destroyed = false

    @Volatile
    internal var teardownAbandoned: Boolean = false

    @Volatile
    var pictureInPictureMode: Boolean = false

    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.PLANET,
                isSoftwareOpenGlEs = api == FilamentBackendApi.OPENGL_ES &&
                    !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false),
            )
        },
        onVulkanInitFailed = { t ->
            RenderBackendProbe.recordVulkanInitFailureAutoFallback(
                context = context,
                filamentApiPreference = settings.filamentGraphicsApi,
                error = t,
            )
            Log.w(TAG, "Filament Vulkan init failed in PlanetRenderer; falling back to OpenGL ES", t)
        },
        isAsynchronousModeEnabled = { engine -> engine.isAsynchronousModeEnabled() },
    )
    private val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason
    val isAsynchronousModeEnabled: Boolean = engineInitResult.asynchronousModeEnabled

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament's post-processing programs fail to compile and
     * abort the process (FXAA in Publish #645, `blitLow` in Publish #646).
     * Vulkan and real GPUs keep post-processing.
     */
    private val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var cameraEntity = 0
    private var camera: Camera? = null
    private var sunEntity = 0
    private var materials: PlanetMaterials? = null
    private var colorGrading: ColorGrading? = null
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val vsyncController = AdaptiveVSyncController()
    private val presentationPacing = PresentationPacingPolicy()
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val performanceHintController = RenderPerformanceHintController.create(context)
    internal val skipFrameStats = FilamentSkipFrameStatsTracker()
    private var indirectLight: IndirectLight? = null

    @Volatile
    private var attachedSurface: SurfaceView? = null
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
            mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )
    private var attachedHolder: SurfaceHolder? = null
    private var width = 1
    private var height = 1
    private var lastFrameNs = 0L
    private var lastRenderedFrameNanos = 0L

    @Volatile
    private var currentSettings: PlanetRenderSettings = settings

    @Volatile
    private var viewQualityDirty = true

    @Volatile
    private var vsyncDirty = true

    private var appliedDisplayTelemetry: DisplayPowerTelemetry? = null
    private var appliedRenderProfile: PlanetRenderProfile? = null
    private var appliedResolutionProfile: WorldRenderOptimization.RenderResolutionProfile? = null
    private var appliedQualityPostOptions: WorldRenderOptimization.QualityPostOptionsProfile? = null
    private var appliedResolvedTaaOptions: FilamentTaaQualityPlan? = null
    private var appliedColorGradingProfile: WorldRenderOptimization.ColorGradingOutputProfile? = null
    private var activeProfile: PlanetRenderProfile = PlanetRendererConfig.resolveRenderProfile(
        deviceTier = deviceTier,
        batterySaverEnabled = settings.batterySaverEnabled,
    )
    private var currentVSyncDecision: VSyncDecision = vsyncController.resolve(
        mode = settings.vsyncMode,
        displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
        power = DevicePowerState(appBatterySaver = settings.batterySaverEnabled),
        userFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = settings.frameRateCap,
            capTo30Fps = activeProfile.capTo30Fps,
        ),
    )

    private data class PlanetMeshHandle(
        val entity: Int,
        val vertexBuffer: VertexBuffer,
        val indexBuffer: IndexBuffer,
        val ownedMaterialInstance: MaterialInstance? = null,
    )

    private val entities = mutableListOf<Int>()
    private val vertexBuffers = mutableListOf<VertexBuffer>()
    private val indexBuffers = mutableListOf<IndexBuffer>()
    private val instances = mutableListOf<MaterialInstance>()
    private val avatarTransform = FloatArray(16)
    private val dynResOptions = View.DynamicResolutionOptions()
    private val taaOptions = View.TemporalAntiAliasingOptions()
    private val motionVectorsOptions = View.MotionVectorsOptions()
    private val msaaOptions = View.MultiSampleAntiAliasingOptions()
    private val meshScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val meshReloadCoordinator = PlanetMeshReloadCoordinator<PlanetMeshHandle>()
    private var meshesInitialized = false
    private var avatarEntity = 0
    private var skybox: Skybox? = null

    init {
        try {
            renderer = engine.createRenderer()
            val sc = engine.createScene().also { scene = it }
            val v = engine.createView().also { view = it }
            val camEnt = EntityManager.get().create().also { cameraEntity = it }
            val cam = engine.createCamera(camEnt).also { camera = it }
            val exposurePlan = PlanetRendererConfig.resolveCameraExposure()
            cam.setExposure(exposurePlan.aperture, exposurePlan.shutterSpeed, exposurePlan.sensitivity)
            val sunEnt = EntityManager.get().create().also { sunEntity = it }
            materials = PlanetMaterials(
                engine = engine,
                context = context,
                deviceTier = deviceTier,
            )
            val cg = ColorGrading.Builder()
                .toneMapper(ToneMapper.Linear())
                .build(engine)
                .also { colorGrading = it }

            displayPowerMonitor.updateAppBatterySaver(settings.batterySaverEnabled)
            displayPowerMonitor.start()

            v.scene = sc
            v.camera = cam
            v.colorGrading = cg
            v.isPostProcessingEnabled = postProcessingSupported
            v.isScreenSpaceRefractionEnabled = false
            syncViewQuality()
            syncVSyncAndDisplayInfo()

            skybox = Skybox.Builder().color(0.35f, 0.55f, 0.85f, 1f).build(engine).also { sc.skybox = it }
            LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(PlanetRendererConfig.SUN_COLOR[0], PlanetRendererConfig.SUN_COLOR[1], PlanetRendererConfig.SUN_COLOR[2])
                .intensity(PlanetRendererConfig.SUN_INTENSITY)
                .direction(
                    -PlanetRendererConfig.SUN_DIRECTION[0],
                    -PlanetRendererConfig.SUN_DIRECTION[1],
                    -PlanetRendererConfig.SUN_DIRECTION[2],
                )
                .castShadows(false)
                .build(engine, sunEnt)
            sc.addEntity(sunEnt)
            indirectLight = IndirectLight.Builder()
                .irradiance(1, PlanetRendererConfig.AMBIENT_SH)
                .intensity(1.0f)
                .build(engine)
                .also { sc.indirectLight = it }

            avatarEntity = buildAvatarMarker()
            val initialTelemetry = displayPowerMonitor.telemetry.value
            val initialResolution = PlanetRendererConfig.resolveMeshResolution(
                settings = currentSettings,
                powerConstrained = initialTelemetry.powerState.isPowerConstrained,
                deviceTier = deviceTier,
            )
            if (meshes != null) {
                meshReloadCoordinator.setInitialHandles(
                    resolution = initialResolution,
                    terrain = uploadTerrain(meshes.terrain),
                    sea = uploadSea(meshes.sea),
                )
            } else {
                val _ = reloadMeshesIfNeeded(telemetry = initialTelemetry, force = true)
            }
            meshesInitialized = true
        } catch (t: Throwable) {
            destroy()
            throw t
        }
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    override fun applyDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        pendingDeviceTier.request(tier)
    }

    private fun drainPendingDeviceTier() {
        val nextTier = pendingDeviceTier.consume() ?: return
        if (nextTier == deviceTier) return
        deviceTier = nextTier
        materials?.updateDeviceTier(nextTier)
        viewQualityDirty = true
        vsyncController.resetLoadState()
        vsyncDirty = true
        val _ = reloadMeshesIfNeeded()
    }

    override fun updatePictureInPictureMode(inPip: Boolean) {
        if (destroyed || pictureInPictureMode == inPip) return
        pictureInPictureMode = inPip
        displayPowerMonitor.updatePictureInPictureMode(inPip)
        viewQualityDirty = true
        vsyncDirty = true
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        materials?.trimCaches(tier.isAggressive)
        val activeRenderer = renderer
        val _ = reclaimFilamentMemoryOnTrimIfNeeded(
            destroyed = destroyed,
            hasRenderer = activeRenderer != null,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            onSkipFrame = { vsync, hint ->
                skipFrameStats.record(hint)
                activeRenderer?.skipFrame(vsync, hint)
            },
        )
        if (fromStoppedHandler || !started) {
            val _ = engine.flushAndWait(SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS)
        }
    }

    override fun updateSettings(settings: PlanetRenderSettings) {
        if (destroyed || settings == currentSettings) return
        val vsyncChanged = settings.vsyncMode != currentSettings.vsyncMode ||
            settings.batterySaverEnabled != currentSettings.batterySaverEnabled ||
            settings.frameRateCap != currentSettings.frameRateCap
        currentSettings = settings
        displayPowerMonitor.updateAppBatterySaver(settings.batterySaverEnabled)
        viewQualityDirty = true
        if (vsyncChanged) {
            vsyncController.resetLoadState()
            vsyncDirty = true
        }
        val _ = reloadMeshesIfNeeded()
    }

    private fun reloadMeshesIfNeeded(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
        force: Boolean = false,
    ): Boolean {
        if (destroyed || (!force && !meshesInitialized)) return false
        val nextResolution = PlanetRendererConfig.resolveMeshResolution(
            settings = currentSettings,
            powerConstrained = telemetry.powerState.isPowerConstrained,
            deviceTier = deviceTier,
        )
        return meshReloadCoordinator.requestReloadIfNeeded(
            nextResolution = nextResolution,
            force = force,
        ) { generation, resolution ->
            PlanetMeshLoader.launchLoad(
                scope = meshScope,
                session = session,
                terrainResolution = resolution.terrain,
                seaResolution = resolution.sea,
                isDestroyed = { destroyed || !meshReloadCoordinator.isGenerationCurrent(generation) },
                onReady = { generated ->
                    val _ = meshReloadCoordinator.replaceHandlesIfCurrent(
                        expectedGeneration = generation,
                        destroyed = destroyed,
                        destroyHandle = ::destroyMeshHandle,
                        uploadTerrain = { uploadTerrain(generated.terrain) },
                        uploadSea = { uploadSea(generated.sea) },
                    )
                },
            )
        }
    }

    private fun syncViewQuality() {
        val view = this.view ?: return
        val telemetry = displayPowerMonitor.telemetry.value
        val powerState = telemetry.powerState
        val settings = currentSettings
        val inPip = pictureInPictureMode
        val effectiveBatterySaver = powerState.isEffectiveBatterySaver(settings.batterySaverEnabled)
        val nextProfile = PlanetRendererConfig.resolveRenderProfile(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            pictureInPictureMode = inPip,
            postProcessingSupported = postProcessingSupported,
            gameMode = powerState.gameMode,
        )
        activeProfile = nextProfile
        val resProfile = if (deviceTier == DeviceTier.CONSTRAINED) {
            nextProfile.resolutionProfile
        } else {
            PlanetRendererConfig.resolveDynamicResolutionProfile(
                settings = settings,
                thermalTier = powerState.thermalTier,
                osPowerSaveMode = powerState.osPowerSaveMode,
                pictureInPictureMode = inPip,
                dynamicResolutionSupported = postProcessingSupported,
                effectiveBatterySaver = effectiveBatterySaver,
                deviceTier = deviceTier,
            )
        }
        val spatialUpscalingActive = resProfile.spatialUpscalingActive
        val motionVectorsSupported = engine.activeFeatureLevel >= Engine.FeatureLevel.FEATURE_LEVEL_1
        val thermalThrottling = PlanetRendererConfig.isThermalThrottlingActive(powerState)
        val qualityPost = PlanetRendererConfig.resolveQualityPostOptions(
            settings = settings,
            thermalThrottling = thermalThrottling,
            osPowerSaveMode = powerState.osPowerSaveMode,
            postProcessingActive = nextProfile.postProcessingEnabled,
            motionVectorsSupported = motionVectorsSupported,
            dynamicResolutionActive = resProfile.enabled,
            fsrUpscalingActive = spatialUpscalingActive,
            deviceTier = deviceTier,
            fxaaSupported = postProcessingSupported,
            postProcessingSupported = postProcessingSupported,
            effectiveBatterySaver = effectiveBatterySaver,
        )
        val colorGradingProfile = PlanetRendererConfig.resolveColorGradingOutputProfile(
            settings = settings,
            displayWideColorGamut = telemetry.isWideColorGamut,
            osPowerSaveMode = powerState.osPowerSaveMode,
            thermalThrottling = powerState.thermalThrottling,
            thermalTier = powerState.thermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
        )
        if (!viewQualityDirty &&
            appliedRenderProfile == nextProfile &&
            appliedResolutionProfile == resProfile &&
            appliedQualityPostOptions == qualityPost &&
            appliedColorGradingProfile == colorGradingProfile
        ) {
            return
        }
        viewQualityDirty = false
        appliedRenderProfile = nextProfile
        appliedResolutionProfile = resProfile
        appliedQualityPostOptions = qualityPost
        appliedColorGradingProfile = colorGradingProfile

        view.isPostProcessingEnabled = nextProfile.postProcessingEnabled
        val effectiveDithering = WorldRenderOptimization.resolveViewDithering(
            viewQualityDithering = if (nextProfile.temporalDitheringEnabled) {
                FilamentDithering.TEMPORAL
            } else {
                FilamentDithering.NONE
            },
            colorGradingTemporalDitheringEnabled = colorGradingProfile.temporalDitheringEnabled,
            spatialUpscalingActive = spatialUpscalingActive,
        )
        applyFilamentViewBufferAndDithering(
            view = view,
            hdrColorBufferQuality = nextProfile.hdrColorBufferQuality,
            dithering = effectiveDithering,
        )
        view.antiAliasing = if (qualityPost.fxaaEnabled && nextProfile.antiAliasingEnabled && !spatialUpscalingActive) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        val resolvedTaa = PlanetRendererConfig.resolveViewTaaPlan(
            qualityPost = qualityPost,
            antiAliasingEnabled = nextProfile.antiAliasingEnabled,
        )
        if (FilamentRenderPolicy.shouldUpdateTaaOptions(appliedResolvedTaaOptions, resolvedTaa)) {
            appliedResolvedTaaOptions = resolvedTaa
            applyTemporalAntiAliasingOptions(view, resolvedTaa)
        }
        motionVectorsOptions.enabled =
            resolvedTaa.enabled &&
            nextProfile.postProcessingEnabled &&
            motionVectorsSupported &&
            qualityPost.taaMotionVectorsEnabled
        view.motionVectorsOptions = motionVectorsOptions
        val effectiveMsaa = if (nextProfile.antiAliasingEnabled) qualityPost.msaaSampleCount else 1
        msaaOptions.enabled = effectiveMsaa > 1
        msaaOptions.sampleCount = effectiveMsaa
        msaaOptions.customResolve = PlanetRendererConfig.resolveMsaaCustomResolve(
            msaaSampleCount = effectiveMsaa,
            deviceTier = deviceTier,
            postProcessingEnabled = nextProfile.postProcessingEnabled,
            throttled = thermalThrottling ||
                powerState.osPowerSaveMode ||
                effectiveBatterySaver,
        )
        view.multiSampleAntiAliasingOptions = msaaOptions

        dynResOptions.enabled = resProfile.enabled
        dynResOptions.minScale = resProfile.minScale
        dynResOptions.maxScale = resProfile.maxScale
        dynResOptions.homogeneousScaling = resProfile.homogeneousScaling
        dynResOptions.quality = resProfile.upscalingQuality.toFilamentViewQualityLevel()
        dynResOptions.sharpness = resProfile.upscalingSharpness
        view.dynamicResolutionOptions = dynResOptions
    }

    private fun applyTemporalAntiAliasingOptions(
        view: View,
        plan: FilamentTaaQualityPlan,
    ) {
        taaOptions.enabled = plan.enabled
        taaOptions.feedback = plan.feedback
        taaOptions.upscaling = plan.upscaling
        taaOptions.preventFlickering = plan.preventFlickering
        taaOptions.boxType = plan.boxType.toFilamentBoxType()
        taaOptions.varianceGamma = plan.varianceGamma
        taaOptions.depthDisocclusion = plan.depthDisocclusion
        taaOptions.sharpness = plan.sharpness
        view.temporalAntiAliasingOptions = taaOptions
    }

    private fun syncVSyncAndDisplayInfo() {
        val renderer = this.renderer ?: return
        val telemetry = displayPowerMonitor.telemetry.value
        val telemetryChanged = telemetry != appliedDisplayTelemetry
        if (telemetryChanged || viewQualityDirty) {
            syncViewQuality()
        }
        if (!telemetryChanged && !vsyncDirty) return

        if (telemetryChanged) {
            renderer.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
            appliedDisplayTelemetry = telemetry
            val _ = reloadMeshesIfNeeded(telemetry)
        }

        val effectiveFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = currentSettings.frameRateCap,
            capTo30Fps = activeProfile.capTo30Fps,
        )
        val decision = vsyncController.resolve(
            mode = currentSettings.vsyncMode,
            displayRefreshHz = telemetry.refreshRateHz,
            power = telemetry.powerState,
            userFrameRateCap = effectiveFrameRateCap,
        )
        val decisionChanged = decision != currentVSyncDecision || vsyncDirty
        vsyncDirty = false
        if (decisionChanged) {
            currentVSyncDecision = decision
            presentationPacing.onVSyncDecisionChanged(decision)
            renderer.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
            surfaceFrameRateApplier.apply(attachedHolder?.surface, decision)
            performanceHintController.updateTargetFps(decision.targetFps)
        }
        val powerState = telemetry.powerState
        val preferPowerEfficiency = SharedFramePacingCoordinator.resolvePreferPowerEfficiency(
            effectiveBatterySaver = powerState.isEffectiveBatterySaver(currentSettings.batterySaverEnabled),
            powerState = powerState,
            pictureInPictureMode = pictureInPictureMode,
        )
        performanceHintController.setPreferPowerEfficiency(preferPowerEfficiency)
    }

    /** Lit opaque PBR instance owned by [materials] (backface culling enabled via `doubleSided = false`). */
    private fun litInstance(r: Float, g: Float, b: Float, a: Float = 1f): MaterialInstance {
        val mats = checkNotNull(materials) { "PlanetRenderer materials not initialized" }
        return mats.faceLit(
            app = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(r, g, b, a), 1f, 1f, 0f),
            pbr = LitMaterial.LEGACY_PRIM_PBR,
        )
    }

    /** Upload interleaved position + tangent-quat + uv (the prim/prim_lit material layout). */
    private fun uploadMeshHandle(
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        indices: IntArray,
        mi: MaterialInstance,
        bounds: Float,
        culling: Boolean = true,
        ownedMaterialInstance: MaterialInstance? = null,
    ): PlanetMeshHandle {
        val sc = checkNotNull(scene) { "PlanetRenderer scene not initialized" }
        val vertexCount = positions.size / 3
        val data = ByteBuffer.allocateDirect(vertexCount * Geometry.STRIDE).order(ByteOrder.nativeOrder())
        for (v in 0 until vertexCount) {
            data.putFloat(positions[v * 3])
            data.putFloat(positions[v * 3 + 1])
            data.putFloat(positions[v * 3 + 2])
            Geometry.packNormalToTangentQuatShort4(normals[v * 3], normals[v * 3 + 1], normals[v * 3 + 2], data)
            Geometry.putUvFloat2(data, uvs[v * 2], uvs[v * 2 + 1])
        }
        data.flip()
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, Geometry.STRIDE)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, Geometry.STRIDE)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, Geometry.STRIDE)
            .build(engine)
        vb.setBufferAt(engine, 0, data)
        val ibData = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder())
        indices.forEach { ibData.putInt(it) }
        ibData.flip()
        val ib = IndexBuffer.Builder().indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        ib.setBuffer(engine, ibData)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, bounds, bounds, bounds))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
            .material(0, mi)
            .culling(culling).castShadows(false).receiveShadows(false)
            .build(engine, entity)
        sc.addEntity(entity)
        return PlanetMeshHandle(
            entity = entity,
            vertexBuffer = vb,
            indexBuffer = ib,
            ownedMaterialInstance = ownedMaterialInstance,
        )
    }

    private fun destroyMeshHandle(handle: PlanetMeshHandle) {
        scene?.remove(handle.entity)
        engine.destroyEntity(handle.entity)
        EntityManager.get().destroy(handle.entity)
        engine.destroyVertexBuffer(handle.vertexBuffer)
        engine.destroyIndexBuffer(handle.indexBuffer)
        handle.ownedMaterialInstance?.let { engine.destroyMaterialInstance(it) }
    }

    private fun uploadTerrain(mesh: PlanetMesh): PlanetMeshHandle = uploadMeshHandle(
        positions = mesh.positions,
        normals = mesh.normals,
        uvs = mesh.uvs,
        indices = mesh.indices,
        mi = litInstance(0.32f, 0.62f, 0.30f),
        bounds = (session.params.radius + 8.0).toFloat(),
    )

    private fun uploadSea(mesh: PlanetMesh): PlanetMeshHandle {
        val mats = checkNotNull(materials) { "PlanetRenderer materials not initialized" }
        val mi = mats.flat.createInstance().also {
            it.setParameter("uColor", 0.10f, 0.35f, 0.75f, 0.72f)
        }
        // flat material needs only POSITION; reuse upload layout harmlessly
        // (extra attributes are ignored by Filament if undeclared).
        return uploadMeshHandle(
            positions = mesh.positions,
            normals = mesh.normals,
            uvs = mesh.uvs,
            indices = mesh.indices,
            mi = mi,
            bounds = (session.params.radius + 1.0).toFloat(),
            ownedMaterialInstance = mi,
        )
    }

    private fun buildAvatarMarker(): Int {
        // Octahedron marker, 0.5 m wide, 1.7 m tall, origin at feet.
        val pos = floatArrayOf(
            0f, 1.7f, 0f, 0f, 0f, 0f,
            0.25f, 0.85f, 0f, -0.25f, 0.85f, 0f, 0f, 0.85f, 0.25f, 0f, 0.85f, -0.25f,
        )
        val nrm = FloatArray(pos.size) { if (it % 3 == 1) 1f else 0f }
        val uv = FloatArray(12)
        val idx = intArrayOf(
            0, 4, 2, 0, 3, 4, 0, 5, 3, 0, 2, 5,
            1, 2, 4, 1, 4, 3, 1, 3, 5, 1, 5, 2,
        )
        val handle = uploadMeshHandle(pos, nrm, uv, idx, litInstance(0.95f, 0.55f, 0.15f), 2f)
        entities += handle.entity
        vertexBuffers += handle.vertexBuffer
        indexBuffers += handle.indexBuffer
        return handle.entity
    }

    override fun attachSurface(surfaceView: SurfaceView) {
        if (destroyed) return
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedSurface,
            newSurface = surfaceView,
            holderOf = { it.holder },
            removeCallback = { it.removeCallback(this) },
            addCallback = { it.addCallback(this) },
            onReplaceSurface = {
                started = false
                displayPowerMonitor.stop()
                Choreographer.getInstance().removeFrameCallback(this)
                surfaceFrameRateApplier.reset()
                presentationPacing.reset()
                attachedHolder = null
                swapChainCoordinator.onSurfaceDestroyed()
                trimDispatcher.onStopped()
            },
            onAttachSurface = { nextSurfaceView ->
                attachedSurface = nextSurfaceView
                displayPowerMonitor.updateDisplay(nextSurfaceView.display)
                vsyncDirty = true
            },
        )
    }

    override fun updateDisplay(display: Display?) {
        if (destroyed) return
        displayPowerMonitor.updateDisplay(display)
        if (display != null) {
            vsyncDirty = true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        if (!holder.surface.isValid) return
        attachedHolder = holder
        started = true
        displayPowerMonitor.start(attachedSurface?.display)
        val _ = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed || attachedSurface?.holder !== holder,
                isSurfaceValid = holder.surface.isValid,
                create = { engine.createSwapChain(holder.surface) },
                onFailure = { t ->
                    Log.w(TAG, "Failed to create Filament SwapChain in PlanetRenderer", t)
                },
            )
        }
        surfaceFrameRateApplier.reset()
        presentationPacing.reset()
        vsyncDirty = true
        syncVSyncAndDisplayInfo()
        Choreographer.getInstance().removeFrameCallback(this)
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        val view = this.view ?: return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        view.viewport = Viewport(0, 0, this.width, this.height)
        camera?.setProjection(60.0, this.width.toDouble() / this.height.toDouble(), 0.1, 2000.0, Camera.Fov.VERTICAL)
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
        syncVSyncAndDisplayInfo()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        started = false
        displayPowerMonitor.stop()
        Choreographer.getInstance().removeFrameCallback(this)
        surfaceFrameRateApplier.reset()
        presentationPacing.reset()
        attachedHolder = null
        swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
    }

    override fun doFrame(frameTimeNs: Long) {
        if (destroyed) return
        val renderer = this.renderer ?: return
        val view = this.view ?: return
        val camera = this.camera ?: return
        Choreographer.getInstance().postFrameCallback(this)
        if (swapChainCoordinator.hasPendingDestroy) {
            swapChainCoordinator.drainPending()
        }
        if (pendingTrim.isPending) {
            drainPendingTrim(fromStoppedHandler = false)
        }
        drainPendingDeviceTier()
        syncVSyncAndDisplayInfo()
        val shouldRender = AdaptiveVSyncController.shouldRenderFrame(
            frameTimeNanos = frameTimeNs,
            lastRenderedFrameNanos = lastRenderedFrameNanos,
            decision = currentVSyncDecision,
        ) && WorldRenderOptimization.shouldRenderFrame(
            frameTimeNanos = frameTimeNs,
            lastRenderedFrameNanos = lastRenderedFrameNanos,
            batterySaverEnabled = activeProfile.capTo30Fps,
        )
        if (!shouldRenderOrSkipFilamentFrame(
                destroyed = destroyed,
                hasRenderer = true,
                shouldRender = shouldRender,
                frameTimeNanos = frameTimeNs,
                skipReason = FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                onSkipFrame = { vsync, hint ->
                    skipFrameStats.record(hint)
                    renderer.skipFrame(vsync, hint)
                },
            )
        ) {
            return
        }
        val workStartNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.0 else (frameTimeNs - lastFrameNs) / 1e9
        lastFrameNs = frameTimeNs
        val _ = session.tick(input(), dt)

        // Avatar marker transform from f64 state, converted at upload.
        val st = session.state
        val tm = engine.transformManager
        val inst = tm.getInstance(avatarEntity)
        if (inst != 0) {
            writeAvatarTransform(st.position, st.orientation, avatarTransform)
            tm.setTransform(inst, avatarTransform)
        }

        val (camPos, _) = session.cameraPose()
        val look = st.position + st.up * 1.6
        camera.lookAt(camPos.x, camPos.y, camPos.z, look.x, look.y, look.z, st.up.x, st.up.y, st.up.z)

        val sc = swapChainCoordinator.windowSwapChain ?: run {
            presentationPacing.reset()
            return
        }
        if (attachedHolder?.surface?.isValid != true || width <= 0 || height <= 0) {
            presentationPacing.reset()
            return
        }
        if (renderer.beginFrame(sc, frameTimeNs)) {
            val telemetry = appliedDisplayTelemetry ?: displayPowerMonitor.telemetry.value
            presentationPacing.computePresentationTimeNanos(
                frameTimeNanos = frameTimeNs,
                decision = currentVSyncDecision,
                telemetry = telemetry,
            )?.let(renderer::setPresentationTime)
            lastRenderedFrameNanos = frameTimeNs
            renderer.render(view)
            renderer.endFrame()
            val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
            performanceHintController.reportActualWorkDuration(
                totalDurationNanos = workNanos,
                cpuDurationNanos = workNanos,
                gpuDurationNanos = 0L,
                workPeriodStartTimestampNanos = workStartNs,
                targetFps = currentVSyncDecision.targetFps,
            )
        }
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        trimDispatcher.cancel()
        meshReloadCoordinator.cancelLoads()
        meshScope.cancel()
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        presentationPacing.reset()
        Choreographer.getInstance().removeFrameCallback(this)
        attachedHolder?.removeCallback(this)
        attachedHolder = null
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null
        val _ = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during planet renderer destroy")
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during planet renderer swapchain destroy")
            },
            destroySceneResources = {
                val sc = scene
                meshReloadCoordinator.destroyHandles(::destroyMeshHandle)
                entities.forEach { e ->
                    sc?.remove(e)
                    engine.destroyEntity(e)
                    EntityManager.get().destroy(e)
                }
                entities.clear()
                vertexBuffers.forEach { engine.destroyVertexBuffer(it) }
                vertexBuffers.clear()
                indexBuffers.forEach { engine.destroyIndexBuffer(it) }
                indexBuffers.clear()
                instances.forEach { engine.destroyMaterialInstance(it) }
                instances.clear()
                sc?.skybox = null
                skybox?.let { engine.destroySkybox(it) }
                skybox = null
                sc?.indirectLight = null
                indirectLight?.let { engine.destroyIndirectLight(it) }
                indirectLight = null
                if (sunEntity != 0) {
                    sc?.remove(sunEntity)
                    engine.destroyEntity(sunEntity)
                    EntityManager.get().destroy(sunEntity)
                    sunEntity = 0
                }
                avatarEntity = 0
                view?.colorGrading = null
                colorGrading?.let { engine.destroyColorGrading(it) }
                colorGrading = null
                val materials = this.materials
                if (materials != null) {
                    materials.destroy()
                    this.materials = null
                }
                true
            },
            abandonResourcesCpuOnly = {
                abandonPlanetResourcesCpuOnly()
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
                teardownAbandoned = true
                clearCoreHandleReferences()
                Log.e(
                    TAG,
                    "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
                )
            },
        )
    }

    private fun abandonPlanetResourcesCpuOnly() {
        meshReloadCoordinator.abandonHandlesCpuOnly()
        entities.clear()
        vertexBuffers.clear()
        indexBuffers.clear()
        instances.clear()
        skybox = null
        indirectLight = null
        sunEntity = 0
        avatarEntity = 0
        colorGrading = null
        materials = null
        clearCoreHandleReferences()
    }

    private fun clearCoreHandleReferences() {
        view = null
        scene = null
        renderer = null
        camera = null
        cameraEntity = 0
    }
    companion object {
        private const val TAG = "PlanetRenderer"
        const val TERRAIN_RESOLUTION = PlanetMeshLoader.TERRAIN_RESOLUTION
        const val SEA_RESOLUTION = PlanetMeshLoader.SEA_RESOLUTION

        /** Build terrain and sea meshes off the UI thread before constructing [PlanetRenderer]. */
        fun generateMeshes(session: WorldSession): PlanetMeshes {
            val terrain = PlanetMesh.generate(session, resolution = TERRAIN_RESOLUTION)
            // Sea-level sphere: terrain below radius reads as ocean floor.
            val sea = object : WorldSession by session {
                override fun heightAt(direction: Vec3d): Double = 0.0
            }
            val seaMesh = PlanetMesh.generate(sea, resolution = SEA_RESOLUTION)
            return PlanetMeshes(terrain = terrain, sea = seaMesh)
        }
    }
}

/**
 * Writes the column-major `T * R` avatar transform matrix from f64 world state
 * into a pre-allocated [FloatArray] without per-frame heap allocations.
 */
internal fun writeAvatarTransform(position: Vec3d, orientation: Quatd, out: FloatArray) {
    require(out.size >= 16) { "Avatar transform buffer requires at least 16 floats (got ${out.size})" }
    val x = orientation.x
    val y = orientation.y
    val z = orientation.z
    val w = orientation.w
    // Column-major T * R.
    out[0] = (1.0 - 2.0 * (y * y + z * z)).toFloat()
    out[1] = (2.0 * (x * y + z * w)).toFloat()
    out[2] = (2.0 * (x * z - y * w)).toFloat()
    out[3] = 0f
    out[4] = (2.0 * (x * y - z * w)).toFloat()
    out[5] = (1.0 - 2.0 * (x * x + z * z)).toFloat()
    out[6] = (2.0 * (y * z + x * w)).toFloat()
    out[7] = 0f
    out[8] = (2.0 * (x * z + y * w)).toFloat()
    out[9] = (2.0 * (y * z - x * w)).toFloat()
    out[10] = (1.0 - 2.0 * (x * x + y * y)).toFloat()
    out[11] = 0f
    out[12] = position.x.toFloat()
    out[13] = position.y.toFloat()
    out[14] = position.z.toFloat()
    out[15] = 1f
}

internal data class GeneratedPlanetMeshes(
    val terrain: PlanetMesh,
    val sea: PlanetMesh,
)

/**
 * Pure-Kotlin coordinator managing monotonic mesh-load generations, cancellation of superseded
 * loads, and replaceable terrain/sea GPU handle swaps without touching static scene handles.
 */
internal class PlanetMeshReloadCoordinator<Handle>(
    initialResolution: PlanetMeshResolution? = null,
) {
    private val generation = AtomicLong(0L)

    var requestedResolution: PlanetMeshResolution? = initialResolution
        private set
    var terrainHandle: Handle? = null
        private set
    var seaHandle: Handle? = null
        private set
    var meshLoadJob: Job? = null
        private set

    fun setInitialHandles(
        resolution: PlanetMeshResolution,
        terrain: Handle,
        sea: Handle,
    ) {
        requestedResolution = resolution
        terrainHandle = terrain
        seaHandle = sea
    }

    fun requestReloadIfNeeded(
        nextResolution: PlanetMeshResolution,
        force: Boolean = false,
        launch: (generation: Long, resolution: PlanetMeshResolution) -> Job?,
    ): Boolean {
        if (!force && nextResolution == requestedResolution) return false
        requestedResolution = nextResolution
        meshLoadJob?.cancel()
        val nextGeneration = generation.incrementAndGet()
        meshLoadJob = launch(nextGeneration, nextResolution)
        return true
    }

    fun isGenerationCurrent(expectedGeneration: Long): Boolean = generation.get() == expectedGeneration

    fun replaceHandlesIfCurrent(
        expectedGeneration: Long,
        destroyed: Boolean,
        destroyHandle: (Handle) -> Unit,
        uploadTerrain: () -> Handle,
        uploadSea: () -> Handle,
    ): Boolean {
        if (destroyed || !isGenerationCurrent(expectedGeneration)) return false
        terrainHandle?.let(destroyHandle)
        terrainHandle = null
        seaHandle?.let(destroyHandle)
        seaHandle = null
        terrainHandle = uploadTerrain()
        seaHandle = uploadSea()
        return true
    }

    fun cancelLoads() {
        val _ = generation.incrementAndGet()
        meshLoadJob?.cancel()
        meshLoadJob = null
    }

    fun destroyHandles(destroyHandle: (Handle) -> Unit) {
        terrainHandle?.let(destroyHandle)
        terrainHandle = null
        seaHandle?.let(destroyHandle)
        seaHandle = null
    }

    fun abandonHandlesCpuOnly() {
        terrainHandle = null
        seaHandle = null
    }
}

internal object PlanetMeshLoader {
    const val TERRAIN_RESOLUTION = 48
    const val SEA_RESOLUTION = 32
    const val CONSTRAINED_TERRAIN_RESOLUTION = 24
    const val CONSTRAINED_SEA_RESOLUTION = 16

    fun terrainResolutionFor(deviceTier: DeviceTier): Int = when (deviceTier) {
        DeviceTier.CONSTRAINED -> CONSTRAINED_TERRAIN_RESOLUTION
        DeviceTier.STANDARD, DeviceTier.HIGH_END -> TERRAIN_RESOLUTION
    }

    fun seaResolutionFor(deviceTier: DeviceTier): Int = when (deviceTier) {
        DeviceTier.CONSTRAINED -> CONSTRAINED_SEA_RESOLUTION
        DeviceTier.STANDARD, DeviceTier.HIGH_END -> SEA_RESOLUTION
    }

    suspend fun generateMeshes(
        session: WorldSession,
        deviceTier: DeviceTier,
    ): GeneratedPlanetMeshes = generateMeshes(
        session = session,
        terrainResolution = terrainResolutionFor(deviceTier),
        seaResolution = seaResolutionFor(deviceTier),
    )

    suspend fun generateMeshes(
        session: WorldSession,
        terrainResolution: Int = TERRAIN_RESOLUTION,
        seaResolution: Int = SEA_RESOLUTION,
    ): GeneratedPlanetMeshes {
        currentCoroutineContext().ensureActive()
        val terrain = PlanetMesh.generate(session, resolution = terrainResolution)
        currentCoroutineContext().ensureActive()
        // Sea-level sphere: terrain below radius reads as ocean floor.
        val seaSession = object : WorldSession by session {
            override fun heightAt(direction: Vec3d): Double = 0.0
        }
        val sea = PlanetMesh.generate(seaSession, resolution = seaResolution)
        return GeneratedPlanetMeshes(terrain = terrain, sea = sea)
    }

    fun launchLoad(
        scope: CoroutineScope,
        session: WorldSession,
        computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
        uploadDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        terrainResolution: Int = TERRAIN_RESOLUTION,
        seaResolution: Int = SEA_RESOLUTION,
        isDestroyed: () -> Boolean,
        onReady: (GeneratedPlanetMeshes) -> Unit,
    ): Job = scope.launch(computeDispatcher) {
        if (isDestroyed()) return@launch
        val meshes = generateMeshes(
            session = session,
            terrainResolution = terrainResolution,
            seaResolution = seaResolution,
        )
        withContext(uploadDispatcher) {
            if (!isDestroyed()) {
                onReady(meshes)
            }
        }
    }
}

/**
 * Minimal 2-shader material loader for [PlanetRenderer] that loads only `prim_lit` and `flat`
 * and bounds its lit [MaterialInstance] cache using [Materials.cacheCapsFor] for [deviceTier].
 */
internal class PlanetMaterials(
    private val engine: Engine,
    private val context: Context,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
) {
    private var activeDeviceTier: DeviceTier = deviceTier
    private var destroyed: Boolean = false

    private fun load(name: String): Material {
        val startNs = System.nanoTime()
        val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
        return MobileMaterialCompiler.buildMaterialFromBytes(engine, bytes).also {
            MobileMaterialCompiler.recordAssetLoad(name, bytes.size, (System.nanoTime() - startNs) / 1_000_000L)
        }
    }

    val primLit: Material = load(MATERIAL_PRIM_LIT)
    val flat: Material = load(MATERIAL_FLAT)

    private val white: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.RGBA8).build(engine).also {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            it.uploadImage(engine, 0, px, Texture.Format.RGBA, Texture.Type.UBYTE)
        }

    private val whiteCubemap: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_CUBEMAP)
        .format(Texture.InternalFormat.RGBA8).build(engine).also { tex ->
            for (face in 0 until 6) {
                val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
                tex.uploadImage(engine, 0, 0, 0, face, 1, 1, 1, px, Texture.Format.RGBA, Texture.Type.UBYTE)
            }
        }

    private val sampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.REPEAT,
    )

    private val shadowMapSampler = TextureSampler(
        TextureSampler.MinFilter.NEAREST,
        TextureSampler.MagFilter.NEAREST,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    private val cubemapClampSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    private val shadowParamCaps: ProjectorShadowBindingLogic.ShadowParamCaps by lazy {
        ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name -> primLit.hasParameter(name) }
    }

    private val localBoxProbeParamCaps: LocalBoxProbeBindingLogic.BoxProbeParamCaps by lazy {
        LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { name -> primLit.hasParameter(name) }
    }

    private val retiredInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())

    private val litInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(
        maxEntries = litCacheCapFor(activeDeviceTier),
    ) { _, mi ->
        val _ = retiredInstances.add(mi)
    }

    fun faceLit(
        app: FaceAppearance,
        pbr: ResolvedPbr = LitMaterial.LEGACY_PRIM_PBR,
    ): MaterialInstance {
        val identityKhr = TextureTransform()
        val key = LitMaterialKey.ofOpaque(
            app = app,
            textureNative = 0L,
            resolved = pbr,
            khrBase = identityKhr,
            normalNative = 0L,
            khrNormal = identityKhr,
            mrNative = 0L,
            khrMr = identityKhr,
            emissiveNative = 0L,
            khrEmissive = identityKhr,
            emissiveMask = false,
            legacyNormalUv = false,
            normalMapIsRg8 = false,
            baseTextureRequiresShaderSrgbDecode = false,
            emissiveTextureRequiresShaderSrgbDecode = false,
            isolationKey = 0L,
            occlusionNative = 0L,
            khrOcclusion = identityKhr,
        )
        return litInstances.getOrPut(key) {
            primLit.createInstance().also { mi ->
                applyFaceLitParameters(
                    app = app,
                    pbr = pbr,
                    identityKhr = identityKhr,
                    fallbackTexture2d = white,
                    fallbackCubemap = whiteCubemap,
                    shadowParamCaps = shadowParamCaps,
                    localBoxProbeParamCaps = localBoxProbeParamCaps,
                    setFloat = { name, value -> mi.setParameter(name, value) },
                    setFloat2 = { name, x, y -> mi.setParameter(name, x, y) },
                    setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
                    setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
                    setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
                    setTexture2d = { name, tex -> mi.setParameter(name, tex, sampler) },
                    setShadowTexture2d = { name, tex -> mi.setParameter(name, tex, shadowMapSampler) },
                    setCubemap = { name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
                    setDoubleSided = { doubleSided -> mi.setDoubleSided(doubleSided) },
                )
            }
        }
    }

    fun updateDeviceTier(tier: DeviceTier) {
        if (destroyed || tier == activeDeviceTier) return
        activeDeviceTier = tier
        litInstances.resize(litCacheCapFor(tier))
    }

    fun trimCaches(aggressive: Boolean) {
        if (destroyed) return
        if (aggressive) {
            litInstances.evictAll()
        } else {
            litInstances.evictOldestTo(litInstances.maxEntries / 2)
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        destroyResources(
            activeInstances = litInstances.values,
            retiredInstances = retiredInstances,
            clearCaches = {
                litInstances.clear()
                retiredInstances.clear()
            },
            isInstanceAlive = { it.nativeObject != 0L },
            destroyInstance = { engine.destroyMaterialInstance(it) },
            destroyWhiteTexture = { engine.destroyTexture(white) },
            destroyWhiteCubemap = { engine.destroyTexture(whiteCubemap) },
            destroyPrimLit = { engine.destroyMaterial(primLit) },
            destroyFlat = { engine.destroyMaterial(flat) },
        )
    }

    companion object {
        const val MATERIAL_PRIM_LIT: String = "prim_lit"
        const val MATERIAL_FLAT: String = "flat"

        /** Exact 2 shaders loaded by [PlanetMaterials] (instead of all 18 world materials). */
        val REQUIRED_MATERIAL_NAMES: List<String> = listOf(
            MATERIAL_PRIM_LIT,
            MATERIAL_FLAT,
        )

        /** Tier-bounded lit [MaterialInstance] cache ceiling for [PlanetMaterials]. */
        fun litCacheCapFor(deviceTier: DeviceTier): Int = Materials.cacheCapsFor(deviceTier).maxLit

        internal inline fun <T2D : Any, TCube : Any> applyFaceLitParameters(
            app: FaceAppearance,
            pbr: ResolvedPbr,
            identityKhr: TextureTransform,
            fallbackTexture2d: T2D,
            fallbackCubemap: TCube,
            shadowParamCaps: ProjectorShadowBindingLogic.ShadowParamCaps,
            localBoxProbeParamCaps: LocalBoxProbeBindingLogic.BoxProbeParamCaps,
            setFloat: (String, Float) -> Unit,
            setFloat2: (String, Float, Float) -> Unit,
            setFloat3: (String, Float, Float, Float) -> Unit,
            setFloat4: (String, Float, Float, Float, Float) -> Unit,
            setMat4: (String, FloatArray) -> Unit,
            setTexture2d: (String, T2D) -> Unit,
            setShadowTexture2d: (String, T2D) -> Unit,
            setCubemap: (String, TCube) -> Unit,
            setDoubleSided: (Boolean) -> Unit,
        ) {
            val uColor = LitMaterial.resolveLitColor(app, pbr)
            val uEmissive = LitMaterial.resolveLitEmissive(pbr)
            setFloat4("uColor", uColor[0], uColor[1], uColor[2], uColor[3])
            setFloat("uRoughness", pbr.roughness)
            setFloat("uMetallic", pbr.metallic)
            setFloat3("uEmissive", uEmissive[0], uEmissive[1], uEmissive[2])
            setFloat("uEmissiveMask", 0f)
            setFloat("uUseTexture", 0f)
            setFloat4("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
            bindUvRotation("uRotation", app.rotation, setFloat2)
            setFloat4("uKhrXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uTexture", fallbackTexture2d)
            setFloat("uUseNormalMap", 0f)
            setFloat("uNormalScale", pbr.normalScale)
            setFloat("uLegacyNormalUv", 0f)
            setFloat4("uKhrNormalXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrNormalRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uNormalMap", fallbackTexture2d)
            setFloat("uUseMetallicRoughnessMap", 0f)
            setFloat("uUseOcclusionMap", 0f)
            setFloat("uOcclusionStrength", pbr.occlusionStrength)
            setFloat("uLegacySpecularMode", 0f)
            setFloat3("uSpecColor", 1f, 1f, 1f)
            setFloat("uSpecExp", 0f)
            setFloat("uEnvIntensity", 0f)
            setFloat4("uKhrMrXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrMrRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uMetallicRoughnessMap", fallbackTexture2d)
            setFloat4("uKhrOcclusionXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrOcclusionRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uOcclusionMap", fallbackTexture2d)
            setFloat("uUseEmissiveMap", 0f)
            setFloat4("uKhrEmissiveXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrEmissiveRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uEmissiveMap", fallbackTexture2d)
            setFloat("uIor", pbr.ior)
            setFloat("uSpecularFactor", pbr.specularFactor)
            setFloat3(
                "uSpecularColorFactor",
                pbr.specularColorFactor.getOrElse(0) { 1f },
                pbr.specularColorFactor.getOrElse(1) { 1f },
                pbr.specularColorFactor.getOrElse(2) { 1f },
            )
            setFloat("uUseSpecularMap", 0f)
            setFloat4("uKhrSpecularXform", identityKhr.offsetU, identityKhr.offsetV, identityKhr.scaleU, identityKhr.scaleV)
            bindUvRotation("uKhrSpecularRotation", identityKhr.rotation, setFloat2)
            setTexture2d("uSpecularMap", fallbackTexture2d)
            setFloat("uClearCoat", pbr.clearcoatFactor)
            setFloat("uClearCoatRoughness", pbr.clearcoatRoughnessFactor)
            setFloat3(
                "uSheenColor",
                pbr.sheenColorFactor.getOrElse(0) { 0f },
                pbr.sheenColorFactor.getOrElse(1) { 0f },
                pbr.sheenColorFactor.getOrElse(2) { 0f },
            )
            setFloat("uSheenRoughness", pbr.sheenRoughnessFactor)
            setFloat("uAnisotropy", pbr.anisotropyStrength)
            setFloat3(
                "uAnisotropyDirection",
                kotlin.math.cos(pbr.anisotropyRotation),
                kotlin.math.sin(pbr.anisotropyRotation),
                0f,
            )
            setFloat("uUseProjector", 0f)
            setFloat("uUseProjector1", 0f)
            ProjectorShadowBindingLogic.applyShadowParams(
                shadowTexture = null,
                fallbackTexture = fallbackTexture2d,
                lightSpaceMatrix = null,
                caps = shadowParamCaps,
                delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.INITIALIZE,
                setFloat = setFloat,
                setFloat4 = setFloat4,
                setMat4 = setMat4,
                setTexture = setShadowTexture2d,
            )
            setTexture2d("uProjMap", fallbackTexture2d)
            LocalBoxProbeBindingLogic.applyBoxProbeParams(
                probeTexture = null,
                fallbackCubemap = fallbackCubemap,
                uniforms = null,
                caps = localBoxProbeParamCaps,
                setFloat = setFloat,
                setFloat3 = setFloat3,
                setFloat4 = setFloat4,
                setCubemap = setCubemap,
            )
            setDoubleSided(pbr.doubleSided)
            setFloat("uGlow", app.glow)
        }

        internal inline fun <MI> destroyResources(
            activeInstances: Iterable<MI>,
            retiredInstances: Iterable<MI>,
            clearCaches: () -> Unit,
            isInstanceAlive: (MI) -> Boolean,
            destroyInstance: (MI) -> Unit,
            destroyWhiteTexture: () -> Unit,
            destroyWhiteCubemap: () -> Unit,
            destroyPrimLit: () -> Unit,
            destroyFlat: () -> Unit,
        ) {
            val allInstances = Collections.newSetFromMap(IdentityHashMap<MI, Boolean>())
            allInstances.addAll(activeInstances)
            allInstances.addAll(retiredInstances)
            for (mi in allInstances) {
                if (isInstanceAlive(mi)) {
                    destroyInstance(mi)
                }
            }
            clearCaches()
            destroyWhiteTexture()
            destroyWhiteCubemap()
            destroyPrimLit()
            destroyFlat()
        }
    }
}
