package app.linkpoint.viewer.world

import android.content.Context
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.ToneMapper
import com.google.android.filament.View

/**
 * User-configurable power and frame-pacing settings forwarded from [app.linkpoint.viewer.ViewerHost]
 * to standalone studio renderers ([OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer]).
 */
data class StudioRenderSettings(
    val batterySaverEnabled: Boolean = false,
    val frameRateCap: FrameRateCap = FrameRateCap.AUTO,
    val vsyncMode: VSyncMode = VSyncMode.ADAPTIVE,
)

/** Shared pre-flight decision for standalone Filament studio renderers. */
data class StudioPreFlightDecision(
    val activeBackend: RenderEngineBackend,
    val activeFilamentApi: FilamentBackendApi,
    val fallbackReason: RenderFallbackReason?,
) {
    val isFilamentSupported: Boolean get() = activeBackend == RenderEngineBackend.FILAMENT
}

fun evaluateStudioPreFlight(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): StudioPreFlightDecision {
    val status = RenderBackendProbe.evaluatePreFlight(
        requested = requestedBackend,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        filamentApiPreference = filamentApiPreference,
        vulkanCapability = vulkanCapability,
        filamentInitError = filamentInitError,
        vulkanRuntimeFallbackActive = vulkanRuntimeFallbackActive,
        vulkanRuntimeFallbackLatch = vulkanRuntimeFallbackLatch,
    )
    return StudioPreFlightDecision(status.activeBackend, status.activeFilamentApi, status.fallbackReason)
}

fun evaluateStudioPreFlight(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
): StudioPreFlightDecision {
    val (glesMajor, glesMinor) = RenderBackendProbe.detectDeviceGlEsVersion(context)
    val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(context, allowEglProbe = false)
    val activeLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(context)
    return evaluateStudioPreFlight(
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

/** Compact holder for the five core Filament handles shared by standalone studio renderers. */
internal class FilamentCoreHandles<R : Any, S : Any, V : Any, C : Any> {
    var renderer: R? = null
    var scene: S? = null
    var view: V? = null
    var cameraEntity: Int = 0
    var camera: C? = null

    fun destroyAll(
        destroyView: (V) -> Unit,
        destroyScene: (S) -> Unit,
        destroyRenderer: (R) -> Unit,
        destroyCameraComponent: (Int) -> Unit,
        destroyCameraEntity: (Int) -> Unit,
    ) {
        view?.let(destroyView)
        view = null
        scene?.let(destroyScene)
        scene = null
        renderer?.let(destroyRenderer)
        renderer = null
        if (cameraEntity != 0) {
            if (camera != null) {
                destroyCameraComponent(cameraEntity)
                camera = null
            }
            destroyCameraEntity(cameraEntity)
            cameraEntity = 0
        }
    }

    fun clearReferences() {
        view = null
        scene = null
        renderer = null
        camera = null
        cameraEntity = 0
    }
}

internal fun FilamentCoreHandles<Renderer, Scene, View, Camera>.createAll(engine: Engine) {
    renderer = engine.createRenderer()
    scene = engine.createScene()
    view = engine.createView()
    cameraEntity = EntityManager.get().create()
    camera = engine.createCamera(cameraEntity)
}

internal fun FilamentCoreHandles<Renderer, Scene, View, Camera>.destroyAll(engine: Engine) = destroyAll(
    destroyView = { v ->
        v.scene = null
        v.camera = null
        engine.destroyView(v)
    },
    destroyScene = engine::destroyScene,
    destroyRenderer = engine::destroyRenderer,
    destroyCameraComponent = engine::destroyCameraComponent,
    destroyCameraEntity = { EntityManager.get().destroy(it) },
)

/** Pure-Kotlin base render quality and pacing profile shared across studio renderers. */
internal data class StudioBaseRenderProfile(
    val reducedQuality: Boolean,
    val anisotropyLevel: Float,
    val shadowsEnabled: Boolean,
    val shadowMapSize: Int,
    val ssaoEnabled: Boolean,
    val ssaoResolution: Float,
    val ssaoQuality: FilamentQualityLevel,
    val screenSpaceRefractionEnabled: Boolean,
    val capTo30Fps: Boolean,
    val antiAliasingEnabled: Boolean,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val hdrColorBufferQuality: FilamentQualityLevel,
    val dithering: FilamentDithering,
)

internal fun resolveStudioBaseRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    dynamicResolutionEnabled: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): StudioBaseRenderProfile {
    val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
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
    val thermalThrottled = thermalTier == ThermalHeadroomTier.THROTTLED
    val reducedQuality = isConstrained || effectiveBatteryEco || thermalThrottled
    val highEndNormalThermal = deviceTier == DeviceTier.HIGH_END && thermalTier != ThermalHeadroomTier.PRE_THROTTLE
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
    val shadowMapSize = when {
        !shadowsEnabled -> 0
        highEndNormalThermal -> HIGH_END_STUDIO_SHADOW_MAP_SIZE
        else -> DEFAULT_STUDIO_SHADOW_MAP_SIZE
    }
    val ssaoEnabled = postProcessingSupported && !reducedQuality
    val ssaoResolution = if (ssaoEnabled && highEndNormalThermal) 1.0f else 0.5f
    val ssaoQuality = when {
        !ssaoEnabled -> FilamentQualityLevel.LOW
        highEndNormalThermal -> FilamentQualityLevel.HIGH
        else -> FilamentQualityLevel.MEDIUM
    }
    val screenSpaceRefractionEnabled = FilamentRenderPolicy.resolveScreenSpaceRefractionEnabled(
        postProcessingSupported = postProcessingSupported,
        deviceTier = deviceTier,
        batterySaverEnabled = effectiveBatteryEco,
        thermalThrottling = thermalThrottled,
        conserveMode = false,
        hasRefractiveMaterials = true,
    )
    val spatialUpscalingActive = resolutionProfile.spatialUpscalingActive
    val bufferAndDithering = FilamentRenderPolicy.resolveViewBufferAndDithering(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        reducedQuality = reducedQuality,
    )
    val effectiveDithering = if (spatialUpscalingActive) {
        FilamentDithering.NONE
    } else {
        bufferAndDithering.dithering
    }
    return StudioBaseRenderProfile(
        reducedQuality = reducedQuality,
        anisotropyLevel = anisotropyLevel,
        shadowsEnabled = shadowsEnabled,
        shadowMapSize = shadowMapSize,
        ssaoEnabled = ssaoEnabled,
        ssaoResolution = ssaoResolution,
        ssaoQuality = ssaoQuality,
        screenSpaceRefractionEnabled = screenSpaceRefractionEnabled,
        capTo30Fps = reducedQuality,
        antiAliasingEnabled = postProcessingSupported && !reducedQuality && !spatialUpscalingActive,
        resolutionProfile = resolutionProfile,
        hdrColorBufferQuality = bufferAndDithering.hdrColorBufferQuality,
        dithering = effectiveDithering,
    )
}

/** Pure-Kotlin descriptor for standalone studio [ColorGrading] configuration. */
internal data class StudioColorGradingSpec(
    val gamutMapping: Boolean = true,
)

/** Resolve the shared ACES color-grading specification used by all standalone studio renderers. */
internal fun resolveStudioColorGradingSpec(): StudioColorGradingSpec = StudioColorGradingSpec(
    gamutMapping = true,
)

/**
 * Build the shared ACES [ColorGrading] pipeline with gamut mapping enabled for standalone studio
 * renderers ([OfflineBuildStudioRenderer], [OfflineDressingRoomRenderer], and
 * [ArSpatialInspectorRenderer]) to match the main world renderer's ACES output.
 */
internal fun buildStudioColorGrading(engine: Engine): ColorGrading {
    val spec = resolveStudioColorGradingSpec()
    return ColorGrading.Builder()
        .toneMapper(ToneMapper.ACES())
        .gamutMapping(spec.gamutMapping)
        .build(engine)
}
