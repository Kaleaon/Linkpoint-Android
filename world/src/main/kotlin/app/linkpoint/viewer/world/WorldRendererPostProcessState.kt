package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.ToneMapper

/**
 * Post-processing, color grading, interior lighting, DOF, vignette, exposure, and view quality
 * state owned by [WorldRenderer] (render thread only).
 */
internal class WorldRendererPostProcessState(
    engine: Engine,
    usesLowTierLitMaterials: Boolean,
) {
    val neutralFallbackColorGrading: ColorGrading = ColorGrading.Builder()
        .toneMapper(ToneMapper.Generic())
        .build(engine)
    var appliedColorGrading: ColorGrading? = null
    var appliedColorGradingKey: WorldRenderOptimization.ColorGradingBuildKey? = null
    var lastColorGradingInputChangeNanos: Long? = null
    val lookCompareDelegate = WorldLookCompareDelegate(neutralFallbackColorGrading)
    var appliedCinematicGrade: ResolvedCinematicGrade? = null
    var appliedColorGradingProfile: WorldRenderOptimization.ColorGradingOutputProfile? = null

    // Afterlight-study interior light state (render thread only):
    // dominant-colour bounce tint smoother + eye-adaptation machine,
    // advanced on the ~1/s environment cadence in syncEnvironment.
    val bounceLight = BounceLight()
    val localProbeAmbiance = LocalReflectionProbeAmbiance()
    val adaptiveExposure = AdaptiveExposure()
    var adaptiveExposureEv: Float = 0f
    var appliedDofFocusDistanceMeters: Float = Float.NaN
    var appliedDofInitialized: Boolean = false
    var appliedVignettePlan: FilamentVignettePlan? = null
    var appliedCameraExposurePlan: FilamentCameraExposurePlan? = null
    var lastInteriorSyncNanos: Long = 0L
    var lastWeatherShelterCheckNs: Long = 0L
    var cachedWeatherSheltered: Boolean = false
    var appliedLightningBoost: Float = 0f
    var appliedSunIntensity: Float = WorldRenderer.SUN_INTENSITY

    var appliedViewQualityPlan: FilamentViewQualityPlan? = null
    var appliedSsctLightDirection: FloatArray? = null
    var appliedViewDithering: FilamentDithering? = null
    var appliedUsesLowTierLitMaterials: Boolean = usesLowTierLitMaterials
    var appliedQualityPostRequiresPost: Boolean = false
    var appliedDynamicResolutionEnabled: Boolean = false
    var appliedDynamicResolutionFsrActive: Boolean = false
    var appliedDynamicResolutionMinScale: Float = 1.0f
    var appliedViewFogPlan: FilamentViewFogPlan? = null
}

internal val WorldRenderer.neutralFallbackColorGrading: ColorGrading
    get() = postProcessState.neutralFallbackColorGrading
internal var WorldRenderer.appliedColorGrading: ColorGrading?
    get() = postProcessState.appliedColorGrading
    set(value) {
        postProcessState.appliedColorGrading = value
    }
internal var WorldRenderer.appliedColorGradingKey: WorldRenderOptimization.ColorGradingBuildKey?
    get() = postProcessState.appliedColorGradingKey
    set(value) {
        postProcessState.appliedColorGradingKey = value
    }
internal var WorldRenderer.lastColorGradingInputChangeNanos: Long?
    get() = postProcessState.lastColorGradingInputChangeNanos
    set(value) {
        postProcessState.lastColorGradingInputChangeNanos = value
    }
internal val WorldRenderer.lookCompareDelegate: WorldLookCompareDelegate
    get() = postProcessState.lookCompareDelegate
internal var WorldRenderer.appliedCinematicGrade: ResolvedCinematicGrade?
    get() = postProcessState.appliedCinematicGrade
    set(value) {
        postProcessState.appliedCinematicGrade = value
    }
internal var WorldRenderer.appliedColorGradingProfile: WorldRenderOptimization.ColorGradingOutputProfile?
    get() = postProcessState.appliedColorGradingProfile
    set(value) {
        postProcessState.appliedColorGradingProfile = value
    }
internal val WorldRenderer.bounceLight: BounceLight get() = postProcessState.bounceLight
internal val WorldRenderer.localProbeAmbiance: LocalReflectionProbeAmbiance get() = postProcessState.localProbeAmbiance
internal val WorldRenderer.adaptiveExposure: AdaptiveExposure get() = postProcessState.adaptiveExposure
internal var WorldRenderer.adaptiveExposureEv: Float
    get() = postProcessState.adaptiveExposureEv
    set(value) {
        postProcessState.adaptiveExposureEv = value
    }
internal var WorldRenderer.appliedDofFocusDistanceMeters: Float
    get() = postProcessState.appliedDofFocusDistanceMeters
    set(value) {
        postProcessState.appliedDofFocusDistanceMeters = value
    }
internal var WorldRenderer.appliedDofInitialized: Boolean
    get() = postProcessState.appliedDofInitialized
    set(value) {
        postProcessState.appliedDofInitialized = value
    }
internal var WorldRenderer.appliedVignettePlan: FilamentVignettePlan?
    get() = postProcessState.appliedVignettePlan
    set(value) {
        postProcessState.appliedVignettePlan = value
    }
internal var WorldRenderer.appliedCameraExposurePlan: FilamentCameraExposurePlan?
    get() = postProcessState.appliedCameraExposurePlan
    set(value) {
        postProcessState.appliedCameraExposurePlan = value
    }
internal var WorldRenderer.lastInteriorSyncNanos: Long
    get() = postProcessState.lastInteriorSyncNanos
    set(value) {
        postProcessState.lastInteriorSyncNanos = value
    }
internal var WorldRenderer.lastWeatherShelterCheckNs: Long
    get() = postProcessState.lastWeatherShelterCheckNs
    set(value) {
        postProcessState.lastWeatherShelterCheckNs = value
    }
internal var WorldRenderer.cachedWeatherSheltered: Boolean
    get() = postProcessState.cachedWeatherSheltered
    set(value) {
        postProcessState.cachedWeatherSheltered = value
    }
internal var WorldRenderer.appliedLightningBoost: Float
    get() = postProcessState.appliedLightningBoost
    set(value) {
        postProcessState.appliedLightningBoost = value
    }
internal var WorldRenderer.appliedSunIntensity: Float
    get() = postProcessState.appliedSunIntensity
    set(value) {
        postProcessState.appliedSunIntensity = value
    }
internal var WorldRenderer.appliedViewQualityPlan: FilamentViewQualityPlan?
    get() = postProcessState.appliedViewQualityPlan
    set(value) {
        postProcessState.appliedViewQualityPlan = value
    }
internal var WorldRenderer.appliedSsctLightDirection: FloatArray?
    get() = postProcessState.appliedSsctLightDirection
    set(value) {
        postProcessState.appliedSsctLightDirection = value
    }
internal var WorldRenderer.appliedViewDithering: FilamentDithering?
    get() = postProcessState.appliedViewDithering
    set(value) {
        postProcessState.appliedViewDithering = value
    }
internal var WorldRenderer.appliedUsesLowTierLitMaterials: Boolean
    get() = postProcessState.appliedUsesLowTierLitMaterials
    set(value) {
        postProcessState.appliedUsesLowTierLitMaterials = value
    }
internal var WorldRenderer.appliedQualityPostRequiresPost: Boolean
    get() = postProcessState.appliedQualityPostRequiresPost
    set(value) {
        postProcessState.appliedQualityPostRequiresPost = value
    }
internal var WorldRenderer.appliedDynamicResolutionEnabled: Boolean
    get() = (postProcessState as WorldRendererPostProcessState?)?.appliedDynamicResolutionEnabled ?: false
    set(value) {
        postProcessState.appliedDynamicResolutionEnabled = value
    }
internal var WorldRenderer.appliedDynamicResolutionFsrActive: Boolean
    get() = postProcessState.appliedDynamicResolutionFsrActive
    set(value) {
        postProcessState.appliedDynamicResolutionFsrActive = value
    }
internal var WorldRenderer.appliedDynamicResolutionMinScale: Float
    get() = postProcessState.appliedDynamicResolutionMinScale
    set(value) {
        postProcessState.appliedDynamicResolutionMinScale = value
    }
internal var WorldRenderer.appliedViewFogPlan: FilamentViewFogPlan?
    get() = postProcessState.appliedViewFogPlan
    set(value) {
        postProcessState.appliedViewFogPlan = value
    }
