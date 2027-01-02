package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import com.google.android.filament.*

internal fun WorldRendererEnvironmentDelegate.resolveEffectiveAdaptiveExposure(
    powerPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
): Boolean = resolveFilamentAdaptiveExposureEnabled(
    requestedEnabled = host.adaptiveExposureEnabled,
    deviceTier = host.deviceTier,
    powerPolicy = powerPolicy,
)

/**
 * Advance [AdaptiveExposure] every frame from camera-enclosing local reflection probe SH
 * irradiance, budgeted nearby local lights, and the global EEP sky baseline, then push
 * `Camera.setExposure` only when the quantized exposure plan moves.
 */
internal fun WorldRendererEnvironmentDelegate.syncAdaptiveExposure(
    dt: Float,
    pose: CameraPose,
    powerPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
    applyCameraExposure: Boolean = true,
) {
    with(host) {
        val effectiveAdaptiveExposure = resolveEffectiveAdaptiveExposure(powerPolicy)
        val luminanceProxy = if (effectiveAdaptiveExposure) {
            val eye = pose.eye
            val center = pose.center
            val localLightLum = localLightsExposureLuminance(
                lights = lastSyncedLightSpecs,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                fwdX = center.x - eye.x,
                fwdY = center.y - eye.y,
                fwdZ = center.z - eye.z,
            )
            localExposureLuminanceProxy(
                ambient = lighting.ambient,
                lightColor = lighting.lightColor,
                probeSh = activeLocalProbeSh,
                localProbeAmbiance = localProbeAmbiance.currentAmbiance,
                localLightLuminance = localLightLum,
            )
        } else {
            null
        }
        adaptiveExposureEv = updateAdaptiveExposureForSky(
            adaptiveExposure = adaptiveExposure,
            enabled = effectiveAdaptiveExposure,
            lighting = lighting,
            dtSeconds = dt,
            sky = latestEnvSample.sky,
            look = cinematicLook,
            luminanceProxyOverride = luminanceProxy,
        )
        if (applyCameraExposure) {
            syncCameraExposure(powerPolicy)
        }
    }
}

/**
 * Push live Depth of Field focal distance updates directly to Filament's [Camera] when the
 * distance changes beyond [CinematicLook.DOF_FOCUS_UPDATE_THRESHOLD_METERS], decoupled from
 * [ColorGrading] LUT rebuild checks so continuous zoom/orbit stays interactive.
 */
internal fun WorldRendererEnvironmentDelegate.syncLiveDofFocusDistance(targetFocusDistanceMeters: Float) {
    with(host) {
        if (!appliedDofEnabled) return
        if (!CinematicLook.shouldUpdateLiveDofFocusDistance(appliedDofFocusDistanceMeters, targetFocusDistanceMeters)) {
            return
        }
        appliedDofFocusDistanceMeters = targetFocusDistanceMeters
        _liveDofFocusDistanceMeters.value = targetFocusDistanceMeters
        camera.setFocusDistance(targetFocusDistanceMeters)
    }
}

/**
 * Synchronize Filament texture-sampler hardware anisotropic filtering (`0f..8f`) from the
 * active [GraphicsPreset], [deviceTier], Battery Saver toggle, conserve/GPU-overload load
 * policy, and thermal headroom tier, rebinding terrain detail slots and water normal maps
 * whenever the anisotropy level changes.
 */
internal fun WorldRendererEnvironmentDelegate.syncAnisotropy() {
    with(host) {
        val powerPolicy = currentPowerLoadPolicy()
        val targetAnisotropy = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = anisotropyLevel,
            batterySaverEnabled = powerPolicy.batterySaverEnabled,
            thermalTier = appliedThermalTier,
            thermalThrottling = powerPolicy.thermalThrottling,
            deviceTier = deviceTier,
            conserveMode = powerPolicy.conserveMode,
            gpuOverloaded = powerPolicy.gpuOverloaded,
        )
        // Publish #651: anisotropic sampling is per-fragment software work
        // on SwiftShader/llvmpipe; the preset's 4-8x taps over terrain/water
        // at grazing angles are a frame-time multiplier there. Off where
        // post-processing cannot run; real GPUs keep the preset level.
        val effectiveAnisotropy = if (postProcessingSupported) {
            targetAnisotropy
        } else {
            WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
        }
        if (materials.setAnisotropy(effectiveAnisotropy)) {
            terrainCoordinator.rebindDetailSamplers()
            environmentRenderer.rebindWaterSamplers()
            waterPrimRenderer.rebindWaterSamplers()
        }
    }
}

internal fun WorldRendererEnvironmentDelegate.applyTemporalAntiAliasingOptions(plan: FilamentTaaQualityPlan) {
    with(host) {
        val taa = View.TemporalAntiAliasingOptions()
        taa.enabled = plan.enabled
        taa.feedback = plan.feedback
        // Filament 1.81.1 exposes TemporalAntiAliasingOptions.upscaling as a float factor
        // (1.0f = off, > 1.0f = active TAA upscaling).
        taa.upscaling = plan.upscaling
        taa.preventFlickering = plan.preventFlickering
        taa.boxType = plan.boxType.toFilamentBoxType()
        taa.varianceGamma = plan.varianceGamma
        taa.depthDisocclusion = plan.depthDisocclusion
        taa.sharpness = plan.sharpness
        view.temporalAntiAliasingOptions = taa
    }
}

internal fun WorldRendererEnvironmentDelegate.applyAmbientOcclusionOptions(
    resolvedSsao: ResolvedWorldViewSsaoOptions,
    ssctLightDirection: FloatArray? = null,
) {
    with(host) {
        val ao = View.AmbientOcclusionOptions()
        ao.enabled = resolvedSsao.enabled
        if (resolvedSsao.enabled) {
            ao.resolution = resolvedSsao.resolution
            ao.radius = resolvedSsao.radius
            ao.intensity = resolvedSsao.intensity
            ao.bilateralThreshold = resolvedSsao.bilateralThreshold
            ao.quality = resolvedSsao.quality.toFilamentViewQualityLevel()
            ao.upsampling = resolvedSsao.upsampling.toFilamentViewQualityLevel()
            ao.bentNormals = resolvedSsao.bentNormals
            ao.ssctEnabled = resolvedSsao.ssctEnabled
            if (resolvedSsao.ssctEnabled) {
                val resolvedDirection = ssctLightDirection ?: resolveSsctLightDirection(lighting.lightDir)
                ao.ssctLightConeRad = resolvedSsao.ssctLightConeRad
                ao.ssctShadowDistance = resolvedSsao.ssctShadowDistance
                ao.ssctContactDistanceMax = resolvedSsao.ssctContactDistanceMax
                ao.ssctIntensity = resolvedSsao.ssctIntensity
                ao.ssctDepthBias = resolvedSsao.ssctDepthBias
                ao.ssctDepthSlopeBias = resolvedSsao.ssctDepthSlopeBias
                ao.ssctSampleCount = resolvedSsao.ssctSampleCount
                ao.ssctRayCount = resolvedSsao.ssctRayCount
                ao.ssctLightDirection = resolvedDirection
                appliedSsctLightDirection = resolvedDirection
            } else {
                appliedSsctLightDirection = null
            }
        } else {
            ao.upsampling = View.QualityLevel.LOW
            ao.bentNormals = false
            ao.ssctEnabled = false
            appliedSsctLightDirection = null
        }
        view.ambientOcclusionOptions = ao
    }
}

internal fun WorldRendererEnvironmentDelegate.syncActiveSecondaryViews() {
    with(host) {
        secondaryViews.forEachActive { role, secondaryView ->
            syncSecondaryViewFromPrimary(role, secondaryView)
        }
    }
}

internal fun WorldRendererEnvironmentDelegate.syncSecondaryViewFromPrimary(
    role: SecondaryViewRole,
    target: View,
) {
    with(host) {
        target.scene = scene
        target.camera = camera
        target.setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
        target.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
        target.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
        target.setLayerEnabled(
            WaterRenderLayers.SCREEN_OVERLAY_LAYER,
            role != SecondaryViewRole.STEREO_RIGHT_EYE && screenOverlayLayerEnabled,
        )
        target.setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
        target.isPostProcessingEnabled = view.isPostProcessingEnabled
        target.isShadowingEnabled = view.isShadowingEnabled
        target.shadowType = view.shadowType
        target.softShadowOptions = view.softShadowOptions
        target.fogOptions = view.fogOptions
        target.bloomOptions = view.bloomOptions
        target.depthOfFieldOptions = view.depthOfFieldOptions
        target.vignetteOptions = view.vignetteOptions
        target.colorGrading = if (role == SecondaryViewRole.SPLIT_WIPE_LEFT) {
            lookCompareDelegate.beforeColorGradingForSync(cinematicLookComparison)
        } else {
            view.colorGrading
        }
        target.dithering = view.dithering
        target.blendMode = view.blendMode
        target.renderQuality = view.renderQuality
        target.isScreenSpaceRefractionEnabled = view.isScreenSpaceRefractionEnabled
        target.antiAliasing = view.antiAliasing
        target.temporalAntiAliasingOptions = view.temporalAntiAliasingOptions
        target.motionVectorsOptions = view.motionVectorsOptions
        target.multiSampleAntiAliasingOptions = view.multiSampleAntiAliasingOptions
        target.ambientOcclusionOptions = view.ambientOcclusionOptions
        target.screenSpaceReflectionsOptions = view.screenSpaceReflectionsOptions
        target.guardBandOptions = view.guardBandOptions
        target.dynamicResolutionOptions = view.dynamicResolutionOptions
    }
}
