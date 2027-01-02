package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.Sky
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

internal fun resolveDofCameraExposureImpl(apertureFStop: Float): FilamentCameraExposure {
    val safeFStop = if (apertureFStop.isFinite()) {
        apertureFStop.coerceIn(1.4f, FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE)
    } else {
        FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE
    }
    val ratio = safeFStop / FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE
    val shutterSpeed = ratio * ratio / 125f
    return FilamentCameraExposure(
        aperture = safeFStop,
        shutterSpeed = shutterSpeed,
        sensitivity = FilamentRenderPolicy.DEFAULT_CAMERA_SENSITIVITY,
    )
}

internal fun resolvePowerLoadPolicyImpl(
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean,
    thermalThrottling: Boolean,
    conserveMode: Boolean,
    thermalPreThrottle: Boolean = false,
): FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
    batterySaverEnabled = batterySaverEnabled,
    gpuOverloaded = gpuOverloaded,
    thermalThrottling = thermalThrottling,
    conserveMode = conserveMode,
    thermalPreThrottle = thermalPreThrottle,
)

internal fun resolveViewBufferAndDitheringImpl(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    reducedQuality: Boolean,
): FilamentViewBufferDitheringPlan {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val hdrColorBufferQuality = when {
        !postProcessingSupported -> FilamentQualityLevel.LOW

        reducedQuality ||
            deviceTier == DeviceTier.CONSTRAINED ||
            !tierPolicy.allowHeavyPostAndAa ||
            tierPolicy.hdrColorBufferQuality < FilamentQualityLevel.HIGH -> FilamentQualityLevel.MEDIUM

        else -> FilamentQualityLevel.HIGH
    }
    val dithering = if (!postProcessingSupported || reducedQuality) {
        FilamentDithering.NONE
    } else {
        tierPolicy.dithering
    }
    return FilamentViewBufferDitheringPlan(
        hdrColorBufferQuality = hdrColorBufferQuality,
        dithering = dithering,
    )
}

internal fun toneMappingLabelImpl(toneMapper: ToneMapperCurve): String = when (toneMapper) {
    ToneMapperCurve.NEUTRAL -> "GENERIC"
    ToneMapperCurve.ACES -> "ACES"
    ToneMapperCurve.FILMIC -> "FILMIC"
    ToneMapperCurve.AGX -> "AGX"
    ToneMapperCurve.AGX_PUNCHY -> "AGX_PUNCHY"
    ToneMapperCurve.AGX_GOLDEN -> "AGX_GOLDEN"
    ToneMapperCurve.PBR_NEUTRAL -> "PBR_NEUTRAL"
    ToneMapperCurve.LINEAR -> "LINEAR"
}

internal fun resolveSunLightIntensityImpl(
    sky: Sky,
    baseSunIntensity: Float,
    lightningBoost: Float,
    maxIntensity: Float,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
): Float {
    val safeBase = if (baseSunIntensity.isFinite() && baseSunIntensity > 0f) baseSunIntensity else 0f
    val scale = if (sky.skyVersion >= 2 && sky.sunBrightness.isFinite()) {
        (sky.sunBrightness / FilamentRenderPolicy.DEFAULT_SUN_BRIGHTNESS_LUX)
            .toFloat()
            .coerceIn(
                FilamentRenderPolicy.MIN_SUN_BRIGHTNESS_SCALE,
                FilamentRenderPolicy.MAX_SUN_BRIGHTNESS_SCALE,
            )
    } else {
        1.0f
    }
    val rawBoost = if (lightningBoost.isFinite() && lightningBoost > 0f) lightningBoost else 0f
    val safeBoost = rawBoost * visualComfort.lightningBoostMultiplier
    val requestedMax = if (maxIntensity.isFinite() && maxIntensity > 0f) maxIntensity else 240_000f
    val comfortMax = visualComfort.maxSunIntensityLux
    val safeMax = if (comfortMax.isFinite() && comfortMax > 0f) minOf(requestedMax, comfortMax) else requestedMax
    return (safeBase * scale * (1f + safeBoost)).coerceIn(0f, safeMax)
}

internal fun resolveEepCameraExposureBoundsImpl(
    sky: Sky?,
    phototoolsExposureOverrideActive: Boolean,
): FilamentRenderPolicy.EepCameraExposureBounds {
    if (sky == null || sky.skyVersion < 2 || phototoolsExposureOverrideActive) {
        return FilamentRenderPolicy.EepCameraExposureBounds(active = false)
    }
    val minEv = if (sky.hdrMin.isFinite()) {
        sky.hdrMin.toFloat().coerceIn(AdaptiveExposure.ABSOLUTE_MIN_EV, AdaptiveExposure.ABSOLUTE_MAX_EV)
    } else {
        AdaptiveExposure.MIN_EV
    }
    val rawMaxEv = if (sky.hdrMax.isFinite()) {
        sky.hdrMax.toFloat().coerceIn(AdaptiveExposure.ABSOLUTE_MIN_EV, AdaptiveExposure.ABSOLUTE_MAX_EV)
    } else {
        AdaptiveExposure.MAX_EV
    }
    val maxEv = maxOf(minEv, rawMaxEv)
    val offsetEv = if (sky.hdrOffset.isFinite()) {
        sky.hdrOffset.toFloat().coerceIn(AdaptiveExposure.ABSOLUTE_MIN_EV, AdaptiveExposure.ABSOLUTE_MAX_EV)
    } else {
        0f
    }
    return FilamentRenderPolicy.EepCameraExposureBounds(
        active = true,
        minEv = minEv,
        maxEv = maxEv,
        offsetEv = offsetEv,
    )
}

internal fun resolveAdaptiveExposureEnabledImpl(
    requestedEnabled: Boolean,
    es3Supported: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    capOptionalPostFx: Boolean,
    allowOptionalPostFx: Boolean,
): Boolean = requestedEnabled &&
    es3Supported &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    !capOptionalPostFx &&
    allowOptionalPostFx

internal fun resolveCameraExposureImpl(
    adaptiveExposureEnabled: Boolean,
    adaptiveExposureEv: Float,
    dofEnabled: Boolean,
    dofApertureFStop: Float,
    eepExposureBounds: FilamentRenderPolicy.EepCameraExposureBounds?,
): FilamentCameraExposurePlan {
    val aperture = if (dofEnabled && dofApertureFStop.isFinite()) {
        dofApertureFStop.coerceIn(1.4f, 16.0f)
    } else {
        FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP
    }.coerceIn(
        FilamentRenderPolicy.MIN_CAMERA_APERTURE_FSTOP,
        FilamentRenderPolicy.MAX_CAMERA_APERTURE_FSTOP,
    )
    val eepActive = eepExposureBounds?.active == true
    val minEv = if (eepActive) eepExposureBounds.minEv else AdaptiveExposure.MIN_EV
    val maxEv = if (eepActive) maxOf(minEv, eepExposureBounds.maxEv) else AdaptiveExposure.MAX_EV
    val clampedEv = when {
        adaptiveExposureEnabled && adaptiveExposureEv.isFinite() -> adaptiveExposureEv.coerceIn(minEv, maxEv)
        eepActive && eepExposureBounds.offsetEv.isFinite() -> eepExposureBounds.offsetEv.coerceIn(minEv, maxEv)
        else -> 0f
    }
    val exposureMultiplier = 2.0.pow(clampedEv.toDouble()).toFloat()
    val baselineSensitivity = FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO * aperture * aperture
    val sensitivity = (baselineSensitivity * exposureMultiplier).coerceIn(
        FilamentRenderPolicy.MIN_CAMERA_SENSITIVITY_ISO,
        FilamentRenderPolicy.MAX_CAMERA_SENSITIVITY_ISO,
    )
    return FilamentCameraExposurePlan(
        aperture = aperture,
        shutterSpeed = FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS,
        sensitivity = sensitivity,
        exposureMultiplier = exposureMultiplier,
        adaptiveExposureEv = clampedEv,
    )
}

internal fun shouldUpdateCameraExposureImpl(
    previous: FilamentCameraExposurePlan?,
    next: FilamentCameraExposurePlan,
): Boolean {
    if (previous == null) return true
    return abs(previous.aperture - next.aperture) >= FilamentRenderPolicy.CAMERA_EXPOSURE_APERTURE_EPSILON ||
        abs(previous.shutterSpeed - next.shutterSpeed) >= FilamentRenderPolicy.CAMERA_EXPOSURE_APERTURE_EPSILON ||
        abs(previous.sensitivity - next.sensitivity) >= FilamentRenderPolicy.CAMERA_EXPOSURE_SENSITIVITY_EPSILON
}

internal fun applyAdaptiveExposureImpl(
    baseGrade: ResolvedCinematicGrade,
    adaptiveExposureEnabled: Boolean,
    adaptiveExposureEv: Float,
): ResolvedCinematicGrade {
    val _ = adaptiveExposureEnabled
    val _ = adaptiveExposureEv
    return baseGrade
}

internal fun resolveBloomResolutionImpl(
    baseResolution: Int,
    viewportWidth: Int = 0,
    viewportHeight: Int = 0,
    dynamicResolutionActive: Boolean = false,
    dynamicResolutionMinScale: Float = 1.0f,
): Int {
    val maxCap = baseResolution.coerceIn(1, FilamentRenderPolicy.MAX_FILAMENT_BLOOM_RESOLUTION)
    val minViewportAxis = minOf(viewportWidth, viewportHeight)
    if (minViewportAxis <= 0) {
        return maxCap
    }
    val effectiveScale = if (dynamicResolutionActive && dynamicResolutionMinScale.isFinite()) {
        dynamicResolutionMinScale.coerceIn(0.25f, 1.0f)
    } else {
        1.0f
    }
    val scaledMinorAxis = floor(minViewportAxis * effectiveScale).toInt()
    val viewportCeiling = (scaledMinorAxis - 1).coerceAtLeast(1)
    return minOf(maxCap, viewportCeiling)
}

internal fun resolvePostProcessImpl(
    glowOn: Boolean,
    auroraSettings: AuroraRenderSettings,
    auroraFrame: AuroraAtmosphereFrame?,
    filter: RenderDebugFilter,
    powerPolicy: FilamentPowerLoadPolicy,
    toneMapper: ToneMapperCurve,
    bloomAnamorphism: Float,
    bloomLensFlare: Boolean,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
    viewportWidth: Int = 0,
    viewportHeight: Int = 0,
    dynamicResolutionActive: Boolean = false,
    dynamicResolutionMinScale: Float = 1.0f,
): FilamentPostProcessPlan {
    val toneMappingLabel = FilamentRenderPolicy.toneMappingLabel(toneMapper)
    val requestedStrength = auroraFrame?.bloomStrength ?: auroraSettings.bloomStrength
    val bloomActive = glowOn &&
        !visualComfort.forceDisableBloom &&
        powerPolicy.allowOptionalPostFx &&
        filter.showFilamentBloom &&
        auroraSettings.bloomStrength > 0.01f &&
        requestedStrength > 0.01f
    if (!bloomActive) {
        return FilamentPostProcessPlan(
            postProcessingEnabled = true,
            bloomEnabled = false,
            bloomStrength = 0f,
            bloomResolution = glowBufferResolution(GLOW_RESOLUTION_POW_DEFAULT),
            bloomLevels = FilamentRenderPolicy.SAFE_FILAMENT_BLOOM_LEVELS,
            bloomThreshold = true,
            bloomHighlightClamp = FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP,
            bloomAnamorphism = FilamentRenderPolicy.DEFAULT_BLOOM_ANAMORPHISM,
            bloomLensFlare = false,
            bloomAdditive = !visualComfort.forceInterpolateBloom,
            toneMappingLabel = toneMappingLabel,
        )
    }
    val safeStrength = (requestedStrength * 0.35f).coerceIn(0.02f, FilamentRenderPolicy.MAX_FILAMENT_BLOOM_STRENGTH)
    val safeAnamorphism = if (bloomAnamorphism.isFinite()) {
        bloomAnamorphism.coerceIn(
            FilamentRenderPolicy.MIN_BLOOM_ANAMORPHISM,
            FilamentRenderPolicy.MAX_BLOOM_ANAMORPHISM,
        )
    } else {
        FilamentRenderPolicy.DEFAULT_BLOOM_ANAMORPHISM
    }
    val base = resolveGlowBloom(enabled = true, settings = GlowSettings(strength = safeStrength))
    val maxStrength = if (visualComfort.maxBloomStrength.isFinite()) {
        minOf(FilamentRenderPolicy.MAX_FILAMENT_BLOOM_STRENGTH, visualComfort.maxBloomStrength)
    } else {
        FilamentRenderPolicy.MAX_FILAMENT_BLOOM_STRENGTH
    }
    return FilamentPostProcessPlan(
        postProcessingEnabled = true,
        bloomEnabled = true,
        bloomStrength = base.strength.coerceAtMost(maxStrength),
        bloomResolution = resolveBloomResolutionImpl(
            baseResolution = base.resolution,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            dynamicResolutionActive = dynamicResolutionActive,
            dynamicResolutionMinScale = dynamicResolutionMinScale,
        ),
        bloomLevels = FilamentRenderPolicy.SAFE_FILAMENT_BLOOM_LEVELS,
        bloomThreshold = true,
        bloomHighlightClamp = FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP,
        bloomAnamorphism = safeAnamorphism,
        bloomLensFlare = bloomLensFlare && !visualComfort.glareBloomCeilingEnabled,
        bloomAdditive = if (visualComfort.forceInterpolateBloom) false else base.blendAdditive,
        toneMappingLabel = toneMappingLabel,
    )
}

internal fun resolveDepthOfFieldImpl(
    requestedEnabled: Boolean,
    deviceTier: DeviceTier,
    thermalThrottling: Boolean,
    capOptionalPostFx: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
    cocScale: Float,
): FilamentDepthOfFieldPlan {
    val safeCocScale = if (cocScale.isFinite() && cocScale > 0f) {
        cocScale.coerceIn(0.1f, 4.0f)
    } else {
        1.0f
    }
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val disabled = !requestedEnabled ||
        deviceTier == DeviceTier.CONSTRAINED ||
        capOptionalPostFx ||
        tierPolicy.capOptionalPostFx ||
        !powerPolicy.allowOptionalPostFx
    if (disabled) {
        return FilamentDepthOfFieldPlan(
            enabled = false,
            cocScale = safeCocScale,
            filter = FilamentDofFilter.NONE,
            nativeResolution = false,
            foregroundRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            backgroundRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            fastGatherRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            maxForegroundCoc = FilamentRenderPolicy.DOF_STANDARD_MAX_COC_PIXELS,
            maxBackgroundCoc = FilamentRenderPolicy.DOF_STANDARD_MAX_COC_PIXELS,
        )
    }
    val useHighQuality = deviceTier == DeviceTier.HIGH_END &&
        !thermalThrottling &&
        !powerPolicy.thermalThrottling
    return if (useHighQuality) {
        FilamentDepthOfFieldPlan(
            enabled = true,
            cocScale = safeCocScale,
            filter = FilamentDofFilter.MEDIAN,
            nativeResolution = false,
            foregroundRingCount = FilamentRenderPolicy.DOF_HIGH_END_RING_COUNT,
            backgroundRingCount = FilamentRenderPolicy.DOF_HIGH_END_RING_COUNT,
            fastGatherRingCount = FilamentRenderPolicy.DOF_HIGH_END_RING_COUNT,
            maxForegroundCoc = FilamentRenderPolicy.DOF_HIGH_END_MAX_COC_PIXELS,
            maxBackgroundCoc = FilamentRenderPolicy.DOF_HIGH_END_MAX_COC_PIXELS,
        )
    } else {
        FilamentDepthOfFieldPlan(
            enabled = true,
            cocScale = safeCocScale,
            filter = FilamentDofFilter.NONE,
            nativeResolution = false,
            foregroundRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            backgroundRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            fastGatherRingCount = FilamentRenderPolicy.DOF_STANDARD_RING_COUNT,
            maxForegroundCoc = FilamentRenderPolicy.DOF_STANDARD_MAX_COC_PIXELS,
            maxBackgroundCoc = FilamentRenderPolicy.DOF_STANDARD_MAX_COC_PIXELS,
        )
    }
}

internal fun resolveVignetteImpl(
    enabled: Boolean,
    midPoint: Float,
    roundness: Float,
    feather: Float,
    deviceTier: DeviceTier,
    capOptionalPostFx: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
): FilamentVignettePlan {
    val safeMidPoint = if (midPoint.isFinite()) {
        midPoint.coerceIn(FilamentRenderPolicy.MIN_VIGNETTE_MID_POINT, FilamentRenderPolicy.MAX_VIGNETTE_MID_POINT)
    } else {
        FilamentRenderPolicy.DEFAULT_VIGNETTE_MID_POINT
    }
    val safeRoundness = if (roundness.isFinite()) {
        roundness.coerceIn(FilamentRenderPolicy.MIN_VIGNETTE_ROUNDNESS, FilamentRenderPolicy.MAX_VIGNETTE_ROUNDNESS)
    } else {
        FilamentRenderPolicy.DEFAULT_VIGNETTE_ROUNDNESS
    }
    val safeFeather = if (feather.isFinite()) {
        feather.coerceIn(FilamentRenderPolicy.MIN_VIGNETTE_FEATHER, FilamentRenderPolicy.MAX_VIGNETTE_FEATHER)
    } else {
        FilamentRenderPolicy.DEFAULT_VIGNETTE_FEATHER
    }
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val disabled = !enabled ||
        deviceTier == DeviceTier.CONSTRAINED ||
        capOptionalPostFx ||
        tierPolicy.capOptionalPostFx ||
        !powerPolicy.allowOptionalPostFx
    return FilamentVignettePlan(
        enabled = !disabled,
        midPoint = safeMidPoint,
        roundness = safeRoundness,
        feather = safeFeather,
        colorR = 0f,
        colorG = 0f,
        colorB = 0f,
        colorA = 1f,
    )
}

internal fun resolveSsrQualityImpl(
    ssrRequested: Boolean,
    dynamicSkyIbl: Boolean,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    thermalThrottling: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
): FilamentSsrQualityPlan {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = !powerPolicy.allowHighViewQuality ||
        batterySaver ||
        gpuOverloaded ||
        thermalThrottling ||
        !tierPolicy.allowHeavyPostAndAa
    if (throttled || !ssrRequested || !dynamicSkyIbl) {
        return FilamentSsrQualityPlan.DISABLED
    }
    return when (deviceTier) {
        DeviceTier.HIGH_END -> FilamentSsrQualityPlan(
            enabled = true,
            thickness = FilamentRenderPolicy.ULTRA_SSR_THICKNESS,
            bias = FilamentRenderPolicy.ULTRA_SSR_BIAS,
            maxDistance = FilamentRenderPolicy.ULTRA_HIGH_END_SSR_MAX_DISTANCE,
            stride = FilamentRenderPolicy.ULTRA_HIGH_END_SSR_STRIDE,
        )

        DeviceTier.STANDARD -> FilamentSsrQualityPlan(
            enabled = true,
            thickness = FilamentRenderPolicy.ULTRA_SSR_THICKNESS,
            bias = FilamentRenderPolicy.ULTRA_SSR_BIAS,
            maxDistance = FilamentRenderPolicy.ULTRA_STANDARD_SSR_MAX_DISTANCE,
            stride = FilamentRenderPolicy.ULTRA_STANDARD_SSR_STRIDE,
        )

        DeviceTier.CONSTRAINED -> FilamentSsrQualityPlan.DISABLED
    }
}

internal fun resolveTaaQualityImpl(
    taaRequested: Boolean,
    postProcessingActive: Boolean,
    dynamicResolutionActive: Boolean,
    fsrUpscalingActive: Boolean,
    motionVectorsEnabled: Boolean,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    thermalThrottling: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
): FilamentTaaQualityPlan {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = !powerPolicy.allowHighViewQuality ||
        batterySaver ||
        gpuOverloaded ||
        thermalThrottling ||
        !tierPolicy.allowHeavyPostAndAa
    if (throttled || !taaRequested || !postProcessingActive) {
        return FilamentTaaQualityPlan.DISABLED
    }
    val taaUpscalingEnabled = dynamicResolutionActive && !fsrUpscalingActive
    val upscaling = if (taaUpscalingEnabled) {
        FilamentRenderPolicy.DEFAULT_TAA_UPSCALING_FACTOR
    } else {
        FilamentRenderPolicy.DISABLED_TAA_UPSCALING_FACTOR
    }
    val feedback = if (motionVectorsEnabled) {
        FilamentRenderPolicy.DEFAULT_TAA_FEEDBACK_WITH_MOTION_VECTORS
    } else {
        FilamentRenderPolicy.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS
    }
    val depthDisocclusion = deviceTier != DeviceTier.CONSTRAINED
    val varianceGamma = when {
        !motionVectorsEnabled -> FilamentRenderPolicy.NO_MOTION_VECTORS_TAA_VARIANCE_GAMMA
        deviceTier == DeviceTier.HIGH_END -> FilamentRenderPolicy.ULTRA_TAA_VARIANCE_GAMMA
        else -> FilamentRenderPolicy.HIGH_ULTRA_TAA_VARIANCE_GAMMA
    }.coerceIn(FilamentRenderPolicy.MIN_TAA_VARIANCE_GAMMA, FilamentRenderPolicy.MAX_TAA_VARIANCE_GAMMA)
    val sharpness = when {
        fsrUpscalingActive -> 0.0f
        taaUpscalingEnabled -> FilamentRenderPolicy.TAA_UPSCALING_SHARPNESS
        else -> FilamentRenderPolicy.TAA_NATIVE_SHARPNESS
    }
    return FilamentTaaQualityPlan(
        enabled = true,
        feedback = feedback,
        upscaling = upscaling,
        preventFlickering = true,
        boxType = FilamentTaaBoxType.AABB_VARIANCE,
        varianceGamma = varianceGamma,
        depthDisocclusion = depthDisocclusion,
        sharpness = sharpness,
    )
}

internal fun resolveSunContactShadowsEnabledImpl(
    shadowDetail: Int,
    sunShadowsActive: Boolean,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    deviceTier: DeviceTier,
): Boolean = sunShadowsActive &&
    shadowDetail >= 2 &&
    !gpuOverloaded &&
    !batterySaver &&
    deviceTier != DeviceTier.CONSTRAINED

internal fun resolveSoftShadowOptionsImpl(
    shadowType: FilamentShadowType,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): FilamentSoftShadowPlan? {
    if (shadowType != FilamentShadowType.PCSS) return null
    return when (deviceTier) {
        DeviceTier.HIGH_END -> FilamentSoftShadowPlan(
            penumbraScale = 0.85f,
            penumbraRatioScale = 0.85f,
            maxPenumbraRatio = 0.45f,
            maxSearchRadius = 0.035f,
        )

        DeviceTier.STANDARD,
        DeviceTier.CONSTRAINED,
        -> FilamentSoftShadowPlan(
            penumbraScale = 0.70f,
            penumbraRatioScale = 0.75f,
            maxPenumbraRatio = 0.35f,
            maxSearchRadius = 0.025f,
        )
    }
}

internal fun resolveViewQualityImpl(
    presetLevel: Int,
    dynamicSkyIbl: Boolean,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    thermalThrottling: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    dynamicResolutionActive: Boolean,
    fsrUpscalingActive: Boolean,
    motionVectorsSupported: Boolean,
    directionalContactShadowsActive: Boolean,
    softShadowPcssRequested: Boolean = presetLevel.coerceIn(0, 6) >= 5,
): FilamentViewQualityPlan {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = !powerPolicy.allowHighViewQuality ||
        batterySaver ||
        gpuOverloaded ||
        thermalThrottling ||
        !tierPolicy.allowHeavyPostAndAa
    val tier = presetLevel.coerceIn(0, 6)
    if (throttled) {
        return FilamentViewQualityPlan(
            antiAliasing = if (fsrUpscalingActive) FilamentAntiAliasing.NONE else FilamentAntiAliasing.FXAA,
            dithering = if (fsrUpscalingActive) FilamentDithering.NONE else tierPolicy.dithering,
            hdrColorBufferQuality = FilamentQualityLevel.MEDIUM,
            msaaEnabled = false,
            msaaSampleCount = 1,
            ssaoEnabled = false,
            ssaoQuality = FilamentQualityLevel.LOW,
            ssaoResolution = 0.5f,
            ssaoRadius = 0.30f,
            ssaoIntensity = 0f,
            ssaoBilateralThreshold = 0.08f,
            ssaoUpsampling = FilamentQualityLevel.LOW,
            ssaoBentNormals = false,
            ssaoSsctEnabled = false,
            ssrEnabled = FilamentSsrQualityPlan.DISABLED.enabled,
            ssrThickness = FilamentSsrQualityPlan.DISABLED.thickness,
            ssrBias = FilamentSsrQualityPlan.DISABLED.bias,
            ssrMaxDistance = FilamentSsrQualityPlan.DISABLED.maxDistance,
            ssrStride = FilamentSsrQualityPlan.DISABLED.stride,
            shadowType = FilamentShadowType.PCF,
            softShadowOptions = null,
            taaOptions = FilamentTaaQualityPlan.DISABLED,
        )
    }
    val hdrColorBufferQuality = if (
        tier >= 4 &&
        tierPolicy.hdrColorBufferQuality >= FilamentQualityLevel.HIGH
    ) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.MEDIUM
    }
    val msaaSamples = when (tier) {
        0, 1, 2 -> 1
        3, 4 -> 2
        else -> 4
    }
    val ssaoEnabled = tier >= 1
    val ssaoQuality = when (tier) {
        0, 1 -> FilamentQualityLevel.LOW
        2, 3 -> FilamentQualityLevel.MEDIUM
        4, 5 -> FilamentQualityLevel.HIGH
        else -> FilamentQualityLevel.ULTRA
    }
    val ssaoResolution = if (tier >= 4) 1.0f else 0.5f
    val ssaoUpsampling = if (ssaoEnabled && ssaoResolution < 1.0f) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.LOW
    }
    val ssaoBentNormals = ssaoEnabled && tier >= 4
    val ssaoSsctEnabled = ssaoEnabled &&
        tier >= 5 &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !directionalContactShadowsActive
    val ssaoRadius = when (tier) {
        0, 1 -> 0.30f
        2, 3 -> 0.35f
        4, 5 -> 0.40f
        else -> 0.45f
    }
    val ssaoIntensity = when (tier) {
        0 -> 0f
        1 -> 0.85f
        2, 3 -> 1.0f
        4, 5 -> 1.15f
        else -> 1.20f
    }
    val ssaoBilateralThreshold = when (tier) {
        0, 1 -> 0.08f
        2, 3 -> 0.05f
        else -> 0.04f
    }
    val ssrOptions = FilamentRenderPolicy.resolveSsrQuality(
        presetLevel = tier,
        ssrRequested = tier >= 4,
        dynamicSkyIbl = dynamicSkyIbl,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
    )
    val shadowType = if (softShadowPcssRequested && tierPolicy.maxShadowType == FilamentShadowType.PCSS) {
        FilamentShadowType.PCSS
    } else {
        FilamentShadowType.PCF
    }
    val softShadowOptions = FilamentRenderPolicy.resolveSoftShadowOptions(
        presetLevel = tier,
        shadowType = shadowType,
        deviceTier = deviceTier,
    )
    val taaOptions = FilamentRenderPolicy.resolveTaaQuality(
        presetLevel = tier,
        taaRequested = tier >= 4,
        postProcessingActive = true,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = fsrUpscalingActive,
        motionVectorsEnabled = motionVectorsSupported,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
    )
    return FilamentViewQualityPlan(
        antiAliasing = if (fsrUpscalingActive) FilamentAntiAliasing.NONE else FilamentAntiAliasing.FXAA,
        dithering = if (fsrUpscalingActive) FilamentDithering.NONE else FilamentDithering.TEMPORAL,
        hdrColorBufferQuality = hdrColorBufferQuality,
        msaaEnabled = msaaSamples > 1,
        msaaSampleCount = msaaSamples,
        ssaoEnabled = ssaoEnabled,
        ssaoQuality = ssaoQuality,
        ssaoResolution = ssaoResolution,
        ssaoRadius = ssaoRadius,
        ssaoIntensity = ssaoIntensity,
        ssaoBilateralThreshold = ssaoBilateralThreshold,
        ssaoUpsampling = ssaoUpsampling,
        ssaoBentNormals = ssaoBentNormals,
        ssaoSsctEnabled = ssaoSsctEnabled,
        ssrEnabled = ssrOptions.enabled,
        ssrThickness = ssrOptions.thickness,
        ssrBias = ssrOptions.bias,
        ssrMaxDistance = ssrOptions.maxDistance,
        ssrStride = ssrOptions.stride,
        shadowType = shadowType,
        softShadowOptions = softShadowOptions,
        taaOptions = taaOptions,
    )
}

internal fun resolveScreenSpaceRefractionEnabledImpl(
    postProcessingSupported: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    conserveMode: Boolean,
    hasRefractiveMaterials: Boolean,
): Boolean = postProcessingSupported &&
    hasRefractiveMaterials &&
    RenderTierPolicy.forTier(deviceTier).allowScreenSpaceRefraction &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    !conserveMode

internal fun resolveViewFogImpl(
    auroraFrame: AuroraAtmosphereFrame,
    drawDistanceMeters: Float,
    cameraFar: Float,
    filter: RenderDebugFilter,
): FilamentViewFogPlan {
    val _ = auroraFrame
    val _ = drawDistanceMeters
    val _ = cameraFar
    val _ = filter
    return FilamentViewFogPlan(
        enabled = false,
        distance = 0f,
        cutOffDistance = Float.POSITIVE_INFINITY,
        maximumOpacity = 0f,
        density = 0f,
        height = 0f,
        heightFalloff = 0f,
        inScatteringStart = 0f,
        inScatteringSize = -1f,
        fogColorFromIbl = false,
        colorR = 0f,
        colorG = 0f,
        colorB = 0f,
    )
}

internal fun resolveAerialFogImpl(
    auroraFrame: AuroraAtmosphereFrame,
    drawDistanceMeters: Float,
    filter: RenderDebugFilter,
): FilamentAerialFogPlan {
    val enabled = filter.showFilamentViewFog && !auroraFrame.underwater && auroraFrame.fogDensity > 0.0005f
    if (!enabled) {
        return FilamentAerialFogPlan(
            enabled = false,
            density = 0f,
            heightFalloff = 0f,
            startDistance = 36f,
            maxOpacity = 0f,
            colorR = 0f,
            colorG = 0f,
            colorB = 0f,
            inscatterR = 0f,
            inscatterG = 0f,
            inscatterB = 0f,
            inscatterPower = 6.5f,
        )
    }
    return FilamentAerialFogPlan(
        enabled = true,
        density = auroraFrame.fogDensity.coerceIn(0.0005f, 0.035f),
        heightFalloff = auroraFrame.fogHeightFalloff.coerceIn(0f, 0.05f),
        startDistance = (drawDistanceMeters * 0.25f).coerceIn(16f, 36f),
        maxOpacity = 0.88f,
        colorR = auroraFrame.fogHorizonColor.getOrElse(0) { 0.6f }.coerceIn(0f, 1f),
        colorG = auroraFrame.fogHorizonColor.getOrElse(1) { 0.7f }.coerceIn(0f, 1f),
        colorB = auroraFrame.fogHorizonColor.getOrElse(2) { 0.85f }.coerceIn(0f, 1f),
        inscatterR = auroraFrame.fogInscatterColor.getOrElse(0) { 1.0f }.coerceIn(0f, 1.15f),
        inscatterG = auroraFrame.fogInscatterColor.getOrElse(1) { 0.92f }.coerceIn(0f, 1.15f),
        inscatterB = auroraFrame.fogInscatterColor.getOrElse(2) { 0.78f }.coerceIn(0f, 1.15f),
        inscatterPower = auroraFrame.fogInscatterPower.coerceIn(1f, 16f),
    )
}

internal fun resolveDynamicResolutionEnabledImpl(
    userEnabled: Boolean,
    filter: RenderDebugFilter,
): Boolean = userEnabled && filter.enableDynamicResolution

internal fun resolveGodRaysStrengthImpl(
    rawStrength: Float,
    showSky: Boolean,
    filter: RenderDebugFilter,
    capOptionalPostFx: Boolean,
): Float {
    if (capOptionalPostFx || !showSky || !filter.showSky || !filter.showGodRays || filter.isolatedLocalId != null) return 0f
    if (!rawStrength.isFinite() || rawStrength <= 0.005f) return 0f
    return (rawStrength * 0.65f).coerceIn(0f, FilamentRenderPolicy.MAX_FILAMENT_GOD_RAYS_STRENGTH)
}

internal fun resolveGodRaysSampleCountImpl(
    deviceTier: DeviceTier,
    thermalPreThrottle: Boolean = false,
    thermalThrottled: Boolean = false,
    budgetTier: OffscreenPassBudgetTier = OffscreenPassBudgetTier.FULL,
): Int {
    val raw = when {
        thermalThrottled ||
            budgetTier == OffscreenPassBudgetTier.CONSERVE ||
            deviceTier == DeviceTier.CONSTRAINED -> FilamentRenderPolicy.GOD_RAYS_SAMPLES_LOW

        thermalPreThrottle ||
            deviceTier == DeviceTier.STANDARD ||
            budgetTier == OffscreenPassBudgetTier.BALANCED -> FilamentRenderPolicy.GOD_RAYS_SAMPLES_MEDIUM

        else -> FilamentRenderPolicy.GOD_RAYS_SAMPLES_HIGH
    }
    return raw.coerceIn(
        FilamentRenderPolicy.MIN_GOD_RAYS_SAMPLE_COUNT,
        FilamentRenderPolicy.MAX_GOD_RAYS_SAMPLE_COUNT,
    )
}

internal fun resolveSkyAuroraStrengthImpl(
    rawStrength: Float,
    showSky: Boolean,
    filter: RenderDebugFilter,
    capOptionalPostFx: Boolean,
): Float {
    if (capOptionalPostFx || !showSky || !filter.showSky || !filter.showSkyAurora || filter.isolatedLocalId != null) return 0f
    if (!rawStrength.isFinite() || rawStrength <= 0.005f) return 0f
    return rawStrength.coerceIn(0f, 1f)
}
