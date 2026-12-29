package app.linkpoint.viewer.world

import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Viewport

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

    fun updateSettings(settings: StudioRenderSettings) {}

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
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.HIGH,
)

internal fun resolveArSpatialInspectorRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): ArSpatialInspectorRenderProfile {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    val dynamicResolutionEnabled = tierPolicy.forceDynamicResolution ||
        isConstrained ||
        effectiveBatteryEco ||
        thermalTier != ThermalHeadroomTier.NORMAL
    val base = resolveStudioBaseRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        gameMode = gameMode,
    )
    val shadowMapSize = if (base.shadowsEnabled) {
        minOf(base.shadowMapSize, tierPolicy.maxShadowMapSize.coerceAtLeast(DEFAULT_STUDIO_SHADOW_MAP_SIZE))
    } else {
        0
    }
    return ArSpatialInspectorRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = base.capTo30Fps,
        antiAliasingEnabled = base.antiAliasingEnabled,
        dithering = base.dithering,
        screenSpaceRefractionEnabled = base.screenSpaceRefractionEnabled,
        allowLitBlend = tierPolicy.allowLitBlend,
        resolutionProfile = base.resolutionProfile,
        anisotropyLevel = base.anisotropyLevel,
        shadowsEnabled = base.shadowsEnabled,
        shadowMapSize = shadowMapSize,
        ssaoEnabled = base.ssaoEnabled,
        ssaoResolution = base.ssaoResolution,
        ssaoQuality = base.ssaoQuality,
        hdrColorBufferQuality = base.hdrColorBufferQuality,
    )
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
    userFrameRateCap: FrameRateCap = FrameRateCap.AUTO,
): FrameRateCap {
    val forceAr30FpsCap = powerState.effectiveBatterySaver ||
        powerState.thermalTier == ThermalHeadroomTier.THROTTLED ||
        powerState.gameMode == AndroidGameMode.BATTERY
    val capTo30Fps = if (arModeActive) forceAr30FpsCap else profile.capTo30Fps
    return PlanetRendererConfig.resolveEffectiveFrameRateCap(
        userFrameRateCap = userFrameRateCap,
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
