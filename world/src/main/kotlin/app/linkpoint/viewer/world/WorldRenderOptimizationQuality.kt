package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.WorldRenderOptimization.AvatarSkinDistances
import app.linkpoint.viewer.world.WorldRenderOptimization.QualityPostOptionsProfile
import app.linkpoint.viewer.world.WorldRenderOptimization.RenderResolutionProfile
import app.linkpoint.viewer.world.WorldRenderOptimization.ShadowCasterThresholds
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import kotlin.math.roundToInt

internal fun WorldRenderOptimization.resolveAnisotropyLevelImpl(
    requestedAnisotropyLevel: Float,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    conserveMode: Boolean = false,
    gpuOverloaded: Boolean = false,
): Float {
    val hardThermalThrottling = thermalTier == ThermalHeadroomTier.THROTTLED ||
        (thermalThrottling && thermalTier != ThermalHeadroomTier.PRE_THROTTLE)
    if (
        batterySaverEnabled ||
        hardThermalThrottling ||
        deviceTier == DeviceTier.CONSTRAINED ||
        conserveMode ||
        gpuOverloaded
    ) {
        return MIN_ANISOTROPY_LEVEL
    }
    val base = clampAnisotropyLevel(requestedAnisotropyLevel)
    return when (thermalTier) {
        ThermalHeadroomTier.PRE_THROTTLE -> minOf(base, THERMAL_PRE_THROTTLE_MAX_ANISOTROPY_LEVEL)
        else -> base
    }
}

private val SHADOW_CASTER_THRESHOLDS_CONSERVE = ShadowCasterThresholds(
    maxDistanceMeters = WorldRenderOptimization.SHADOW_CONSERVE_CASTER_DISTANCE,
    tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_RADIUS,
    tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_MAX_DISTANCE,
)

private val SHADOW_CASTER_THRESHOLDS_CONSTRAINED = ShadowCasterThresholds(
    maxDistanceMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_CASTER_DISTANCE,
    tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_RADIUS,
    tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_MAX_DISTANCE,
)

private val SHADOW_CASTER_THRESHOLDS_BALANCED = ShadowCasterThresholds(
    maxDistanceMeters = WorldRenderOptimization.SHADOW_BALANCED_CASTER_DISTANCE,
    tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_RADIUS,
    tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_MAX_DISTANCE,
)

private val SHADOW_CASTER_THRESHOLDS_FULL = ShadowCasterThresholds(
    maxDistanceMeters = WorldRenderOptimization.SHADOW_MAX_CASTER_DISTANCE,
    tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_RADIUS,
    tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_MAX_DISTANCE,
)

internal fun WorldRenderOptimization.resolveShadowCasterThresholdsImpl(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    batterySaverEnabled: Boolean = false,
): ShadowCasterThresholds = when {
    batterySaverEnabled || budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> SHADOW_CASTER_THRESHOLDS_CONSERVE
    deviceTier == DeviceTier.CONSTRAINED -> SHADOW_CASTER_THRESHOLDS_CONSTRAINED
    budgetTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> SHADOW_CASTER_THRESHOLDS_BALANCED
    else -> SHADOW_CASTER_THRESHOLDS_FULL
}

internal fun WorldRenderOptimization.resolveQualityPostOptionsImpl(
    antiAliasingMode: AntiAliasingMode,
    ssaoQuality: SsaoQuality,
    ssrEnabled: Boolean,
    dynamicSkyIbl: Boolean,
    postProcessingActive: Boolean = true,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
    dynamicResolutionActive: Boolean = false,
    fsrUpscalingActive: Boolean = false,
    spatialUpscalingActive: Boolean = false,
    bloomEnabled: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    gpuOverloaded: Boolean = false,
    presetLevel: Int = when (ssaoQuality) {
        SsaoQuality.OFF -> GraphicsPreset.LOW.level
        SsaoQuality.LOW -> GraphicsPreset.LOW_MID.level
        SsaoQuality.MEDIUM -> GraphicsPreset.MID.level
        SsaoQuality.HIGH -> GraphicsPreset.HIGH.level
    },
    motionVectorsSupported: Boolean = true,
    stereoActive: Boolean = false,
    fxaaSupported: Boolean = true,
    postProcessingSupported: Boolean = true,
    directionalContactShadowsActive: Boolean = presetLevel.coerceIn(0, GraphicsPreset.ULTRA.level) >= GraphicsPreset.HIGH.level,
    conserveMode: Boolean = false,
    hasRefractiveMaterials: Boolean = true,
    cubemapCaptureActive: Boolean = false,
    terrainTriplanarRequested: Boolean = GraphicsPreset.byLevel(presetLevel.coerceIn(0, GraphicsPreset.ULTRA.level)).terrainTriplanarEnabled,
    volumetricCloudsRequested: Boolean = GraphicsPreset.byLevel(presetLevel.coerceIn(0, GraphicsPreset.ULTRA.level)).volumetricCloudsEnabled,
): QualityPostOptionsProfile {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    // Publish #646: on software OpenGL ES renderers Filament's post-processing
    // programs (FXAA, blitLow) abort the process at compile time, so treat the
    // whole quality-post stage as throttled off there: SSAO/SSR/TAA/MSAA and
    // the guard band all resolve off, which also closes every final-blit path
    // (MSAA resolve, guard-band viewport mismatch, SSR/refraction history).
    val throttled = batterySaverEnabled ||
        gpuOverloaded ||
        thermalThrottling ||
        !tierPolicy.allowHeavyPostAndAa ||
        !postProcessingSupported
    val effectiveSsao = if (throttled || cubemapCaptureActive) SsaoQuality.OFF else ssaoQuality
    val ssrPlan = FilamentRenderPolicy.resolveSsrQuality(
        ssrRequested = ssrEnabled && postProcessingSupported && !cubemapCaptureActive,
        dynamicSkyIbl = dynamicSkyIbl,
        batterySaver = batterySaverEnabled,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
    )
    val effectiveSsr = ssrPlan.enabled

    val wantTaa = !throttled && !cubemapCaptureActive && antiAliasingMode == AntiAliasingMode.TAA
    val hdrDependentFeatureActive = effectiveSsr ||
        bloomEnabled ||
        wantTaa ||
        effectiveSsao == SsaoQuality.HIGH
    val hdrColorBufferQuality = if (
        !throttled &&
        hdrDependentFeatureActive &&
        tierPolicy.hdrColorBufferQuality >= FilamentQualityLevel.HIGH
    ) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.MEDIUM
    }

    val requiresPost = wantTaa || effectiveSsr

    val effectiveSpatialUpscalingActive = fsrUpscalingActive || spatialUpscalingActive
    val taaMotionVectorsEnabled = wantTaa && postProcessingActive && motionVectorsSupported && !stereoActive
    val taaPlan = FilamentRenderPolicy.resolveTaaQuality(
        taaRequested = wantTaa,
        postProcessingActive = postProcessingActive,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = effectiveSpatialUpscalingActive,
        motionVectorsEnabled = taaMotionVectorsEnabled,
        batterySaver = batterySaverEnabled,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
    )
    val taaEnabled = taaPlan.enabled
    val taaUpscalingEnabled = taaEnabled && taaPlan.upscaling > DISABLED_TAA_UPSCALING_FACTOR
    val taaUpscalingFactor = taaPlan.upscaling
    val taaFeedback = taaPlan.feedback
    // FXAA is the lightweight AA kept under throttling, but it must never be
    // enabled where Filament's FXAA program cannot compile: on software OpenGL ES
    // renderers (SwiftShader/emulator) compilation aborts the whole process
    // (Publish #645), so callers pass fxaaSupported = false there and the view
    // falls back to AntiAliasing.NONE instead of crashing. Filament Options.h also
    // warns against pairing FXAA with SGSR/FSR1 spatial upscaling (edge ringing),
    // so suppress FXAA whenever spatial upscaling is active and keep single-sample
    // rendering (msaaSampleCount = 1) to avoid silent 2x MSAA bandwidth overhead.
    val fxaaEnabled = fxaaSupported &&
        postProcessingSupported &&
        !effectiveSpatialUpscalingActive &&
        antiAliasingMode == AntiAliasingMode.FXAA
    val msaaSampleCount = when {
        throttled -> 1
        antiAliasingMode == AntiAliasingMode.MSAA_4X -> 4
        wantTaa && !postProcessingActive -> 4
        else -> 1
    }

    val ssaoEnabled = effectiveSsao != SsaoQuality.OFF
    val guardBandEnabled = !throttled && !cubemapCaptureActive && postProcessingActive && (bloomEnabled || ssaoEnabled || effectiveSsr)
    val ssaoResolution = when (effectiveSsao) {
        SsaoQuality.HIGH -> 1.0f
        SsaoQuality.OFF, SsaoQuality.LOW, SsaoQuality.MEDIUM -> 0.5f
    }
    val ssaoUpsampling = if (ssaoEnabled && ssaoResolution < 1.0f) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.LOW
    }
    val ssaoBentNormals = !throttled &&
        effectiveSsao == SsaoQuality.HIGH
    val ssaoSsctEnabled = !throttled &&
        effectiveSsao == SsaoQuality.HIGH &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !directionalContactShadowsActive
    val terrainTriplanarEnabled = !throttled && terrainTriplanarRequested
    val (terrainTriplanarFadeStartMeters, terrainTriplanarFadeEndMeters) =
        resolveTerrainTriplanarFadeBounds(
            enabled = terrainTriplanarEnabled,
            deviceTier = deviceTier,
        )
    val cloudShadingTier = resolveCloudShadingTier(
        presetLevel = presetLevel,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        gpuOverloaded = gpuOverloaded,
        postProcessingSupported = postProcessingSupported,
        volumetricCloudsRequested = volumetricCloudsRequested,
    )
    val ssaoRadius = when (effectiveSsao) {
        SsaoQuality.OFF, SsaoQuality.LOW -> 0.30f
        SsaoQuality.MEDIUM -> 0.35f
        SsaoQuality.HIGH -> 0.40f
    }
    val ssaoIntensity = when (effectiveSsao) {
        SsaoQuality.OFF -> 0f
        SsaoQuality.LOW -> 0.85f
        SsaoQuality.MEDIUM -> 1.0f
        SsaoQuality.HIGH -> 1.15f
    }
    val ssaoBilateralThreshold = when (effectiveSsao) {
        SsaoQuality.OFF, SsaoQuality.MEDIUM -> 0.05f
        SsaoQuality.LOW -> 0.08f
        SsaoQuality.HIGH -> 0.04f
    }

    val screenSpaceRefractionEnabled = FilamentRenderPolicy.resolveScreenSpaceRefractionEnabled(
        postProcessingSupported = postProcessingSupported,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
        hasRefractiveMaterials = hasRefractiveMaterials,
    )

    return QualityPostOptionsProfile(
        fxaaEnabled = fxaaEnabled,
        taaEnabled = taaEnabled,
        msaaSampleCount = msaaSampleCount,
        ssaoQuality = effectiveSsao,
        ssaoEnabled = ssaoEnabled,
        ssaoResolution = ssaoResolution,
        ssaoRadius = ssaoRadius,
        ssaoIntensity = ssaoIntensity,
        ssaoBilateralThreshold = ssaoBilateralThreshold,
        ssrEnabled = ssrPlan.enabled,
        ssrThickness = ssrPlan.thickness,
        ssrBias = ssrPlan.bias,
        ssrMaxDistance = ssrPlan.maxDistance,
        ssrStride = ssrPlan.stride,
        requiresPostProcessing = requiresPost,
        taaUpscalingEnabled = taaUpscalingEnabled,
        taaUpscalingFactor = taaUpscalingFactor,
        taaMotionVectorsEnabled = taaMotionVectorsEnabled,
        taaFeedback = taaFeedback,
        guardBandEnabled = guardBandEnabled,
        hdrColorBufferQuality = hdrColorBufferQuality,
        ssaoUpsampling = ssaoUpsampling,
        ssaoBentNormals = ssaoBentNormals,
        ssaoSsctEnabled = ssaoSsctEnabled,
        terrainTriplanarEnabled = terrainTriplanarEnabled,
        terrainTriplanarFadeStartMeters = terrainTriplanarFadeStartMeters,
        terrainTriplanarFadeEndMeters = terrainTriplanarFadeEndMeters,
        cloudShadingTier = cloudShadingTier,
        taaPlan = taaPlan,
        screenSpaceRefractionEnabled = screenSpaceRefractionEnabled,
    )
}

internal fun WorldRenderOptimization.resolveCloudShadingTierImpl(
    presetLevel: Int,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
    gpuOverloaded: Boolean = false,
    postProcessingSupported: Boolean = true,
    volumetricCloudsRequested: Boolean = GraphicsPreset.byLevel(presetLevel.coerceIn(0, GraphicsPreset.ULTRA.level)).volumetricCloudsEnabled,
): CloudShadingTier {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = batterySaverEnabled ||
        gpuOverloaded ||
        thermalThrottling ||
        deviceTier == DeviceTier.CONSTRAINED ||
        !tierPolicy.allowHeavyPostAndAa ||
        !postProcessingSupported
    return if (!throttled && volumetricCloudsRequested) {
        CloudShadingTier.VOLUMETRIC_CIRRUS
    } else {
        CloudShadingTier.LEGACY_SINGLE_TAP
    }
}

internal fun WorldRenderOptimization.resolveEffectiveViewSsrEnabledImpl(
    profileSsrEnabled: Boolean,
    usesLowTierLitMaterials: Boolean,
): Boolean = profileSsrEnabled && !usesLowTierLitMaterials

internal fun WorldRenderOptimization.resolveEffectiveViewShadowTypeImpl(
    planShadowType: FilamentShadowType,
    shadowsSupported: Boolean,
    usesLowTierLitMaterials: Boolean,
): FilamentShadowType = when {
    !shadowsSupported || usesLowTierLitMaterials -> FilamentShadowType.PCF
    planShadowType == FilamentShadowType.PCSS -> FilamentShadowType.PCSS
    else -> FilamentShadowType.PCF
}

internal fun WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabledImpl(
    taaMotionVectorsEnabled: Boolean,
    usesLowTierLitMaterials: Boolean,
    temporalSuspended: Boolean = false,
): Boolean = taaMotionVectorsEnabled && !temporalSuspended && !usesLowTierLitMaterials

internal fun WorldRenderOptimization.resolveViewDitheringImpl(
    viewQualityDithering: FilamentDithering,
    colorGradingTemporalDitheringEnabled: Boolean,
    cubemapCaptureActive: Boolean = false,
    sharedViewDithering: FilamentDithering = FilamentDithering.TEMPORAL,
    spatialUpscalingActive: Boolean = false,
): FilamentDithering = if (
    !cubemapCaptureActive &&
    !spatialUpscalingActive &&
    sharedViewDithering == FilamentDithering.TEMPORAL &&
    viewQualityDithering == FilamentDithering.TEMPORAL &&
    colorGradingTemporalDitheringEnabled
) {
    FilamentDithering.TEMPORAL
} else {
    FilamentDithering.NONE
}

internal fun WorldRenderOptimization.shouldMarkQualityPostDirtyOnCubemapTransitionImpl(
    previousPose: CameraPose?,
    nextPose: CameraPose?,
): Boolean = (previousPose == null) != (nextPose == null)

internal fun WorldRenderOptimization.resolveMainViewPostProcessingEnabledImpl(
    bloomEnabled: Boolean,
    colorGradingActive: Boolean,
    dofEnabled: Boolean,
    taaOrSsrRequired: Boolean,
    filamentViewRequiresPostProcessing: Boolean,
    linearOutputRequiresSrgbEncode: Boolean = true,
    postProcessingSupported: Boolean = true,
    vignetteEnabled: Boolean = false,
): Boolean = postProcessingSupported && (
    bloomEnabled ||
        colorGradingActive ||
        dofEnabled ||
        vignetteEnabled ||
        taaOrSsrRequired ||
        filamentViewRequiresPostProcessing ||
        linearOutputRequiresSrgbEncode
    )

internal fun WorldRenderOptimization.resolveEffectiveDrawDistanceMetersImpl(
    userDrawDistanceMeters: Float,
    drawDistanceScale: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Float {
    val clampedUser = clampDrawDistance(userDrawDistanceMeters)
    val tierCapped = if (deviceTier == DeviceTier.CONSTRAINED) {
        minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.drawDistanceMeters)
    } else {
        clampedUser
    }
    val safeScale = drawDistanceScale.coerceIn(0.1f, 1.0f)
    if (safeScale >= 0.999f) return tierCapped
    val floor = minOf(tierCapped, MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS)
    return (tierCapped * safeScale).coerceAtLeast(floor)
}

internal fun WorldRenderOptimization.resolveFrustumFarDistanceMetersImpl(
    effectiveWorldDrawDistanceMeters: Float,
    effectiveAvatarDrawDistanceMeters: Float?,
    marginMeters: Float = 0f,
): Float {
    val baseFar = if (effectiveAvatarDrawDistanceMeters != null && effectiveAvatarDrawDistanceMeters.isFinite() && effectiveAvatarDrawDistanceMeters >= 0f) {
        maxOf(effectiveWorldDrawDistanceMeters, effectiveAvatarDrawDistanceMeters)
    } else {
        effectiveWorldDrawDistanceMeters
    }
    return baseFar + marginMeters
}

internal fun WorldRenderOptimization.resolveEffectiveMaxDrawnObjectsImpl(
    userMaxDrawnObjects: Int,
    drawnObjectsScale: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int {
    val clampedUser = clampMaxObjects(userMaxDrawnObjects)
    val tierCapped = if (deviceTier == DeviceTier.CONSTRAINED) {
        minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.maxDrawnObjects)
    } else {
        clampedUser
    }
    val safeScale = if (drawnObjectsScale.isNaN()) 1.0f else drawnObjectsScale.coerceIn(0.1f, 1.0f)
    if (safeScale >= 0.999f) return tierCapped
    val floor = minOf(tierCapped, MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR)
    return (tierCapped * safeScale).roundToInt().coerceAtLeast(floor)
}

internal fun WorldRenderOptimization.resolveEffectiveMaxAvatarComplexityImpl(
    userMaxAvatarComplexity: Int,
    avatarComplexityScale: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int {
    if (userMaxAvatarComplexity <= 0 && deviceTier != DeviceTier.CONSTRAINED) return 0
    val tierCapped = if (userMaxAvatarComplexity <= 0) {
        DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity
    } else {
        val clampedUser = userMaxAvatarComplexity.coerceIn(
            AvatarComplexity.MIN_COMPLEXITY_LIMIT,
            AvatarComplexity.MAX_COMPLEXITY_LIMIT,
        )
        if (deviceTier == DeviceTier.CONSTRAINED) {
            minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity)
        } else {
            clampedUser
        }
    }
    val safeScale = if (avatarComplexityScale.isNaN()) {
        1.0f
    } else {
        avatarComplexityScale.coerceIn(0.1f, 1.0f)
    }
    if (safeScale >= 0.999f) return tierCapped
    return (tierCapped * safeScale)
        .roundToInt()
        .coerceAtLeast(AvatarComplexity.MIN_COMPLEXITY_LIMIT)
}

internal fun WorldRenderOptimization.resolveEffectiveLodFactorImpl(
    userLodFactor: Float,
    lodScaleMultiplier: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Float {
    val clampedUser = clampLodFactor(userLodFactor)
    val tierCapped = if (deviceTier == DeviceTier.CONSTRAINED) {
        minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.lodFactor)
    } else {
        clampedUser
    }
    val safeScale = if (lodScaleMultiplier.isNaN()) 1.0f else lodScaleMultiplier.coerceIn(0.1f, 1.0f)
    if (safeScale >= 0.999f) return tierCapped
    return (tierCapped * safeScale).coerceAtLeast(0.25f)
}

internal fun WorldRenderOptimization.shouldCastShadowsImpl(
    obj: SimObject,
    hud: Boolean,
    distanceMeters: Float,
    boundingRadiusMeters: Float,
    drawDistanceMeters: Float,
    pbrAlphaModeForFace: ((Int) -> AlphaMode?)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    batterySaverEnabled: Boolean = false,
    pbrShadowInfoForFace: ((Int) -> WorldRenderOptimization.PbrFaceShadowInfo?)? = null,
    transparentShadowsEnabled: Boolean = false,
): Boolean {
    if (hud) return false
    if (!drawDistanceMeters.isFinite() || drawDistanceMeters <= 0f || !distanceMeters.isFinite()) {
        return false
    }
    val thresholds = resolveShadowCasterThresholds(
        deviceTier = deviceTier,
        budgetTier = budgetTier,
        batterySaverEnabled = batterySaverEnabled,
    )
    val maxShadowDist = minOf(drawDistanceMeters * SHADOW_DRAW_DISTANCE_FACTOR, thresholds.maxDistanceMeters)
    if (obj.isAvatar) return distanceMeters <= maxShadowDist
    if (distanceMeters > maxShadowDist) return false
    if (boundingRadiusMeters >= 0f &&
        boundingRadiusMeters < thresholds.tinyObjectRadiusMeters &&
        distanceMeters > thresholds.tinyObjectMaxDistanceMeters
    ) {
        return false
    }
    val te = obj.textures
    val hasPbrLookup = pbrShadowInfoForFace != null || pbrAlphaModeForFace != null
    if (obj.pcode == PCode.PRIM && (te != null || hasPbrLookup)) {
        val defaultAlpha = te?.default?.color?.getOrElse(3) { 1f } ?: 1f
        val explicit = te?.explicitFaces.orEmpty()
        val materialCount = obj.materialIds.size
        val minLegacyAlpha = if (transparentShadowsEnabled) {
            SHADOW_MIN_TRANSPARENT_ALPHA
        } else {
            SHADOW_MIN_OPAQUE_ALPHA
        }

        fun legacyFaceShadowing(faceIndex: Int): Boolean {
            val alpha = te?.face(faceIndex)?.color?.getOrElse(3) { 1f } ?: 1f
            return alpha >= minLegacyAlpha
        }

        fun faceShadowing(faceIndex: Int): Boolean {
            val pbrInfo = pbrShadowInfoForFace?.invoke(faceIndex)
                ?: pbrAlphaModeForFace?.invoke(faceIndex)?.let {
                    WorldRenderOptimization.PbrFaceShadowInfo(alphaMode = it)
                }
            if (pbrInfo == null) {
                return legacyFaceShadowing(faceIndex)
            }
            val transmission = if (pbrInfo.transmissionFactor.isFinite()) {
                pbrInfo.transmissionFactor.coerceIn(0f, 1f)
            } else {
                0f
            }
            val baseAlpha = if (pbrInfo.baseColorAlpha.isFinite()) {
                pbrInfo.baseColorAlpha.coerceIn(0f, 1f)
            } else {
                1f
            }
            return when (pbrInfo.alphaMode) {
                AlphaMode.OPAQUE, AlphaMode.MASK -> {
                    if (!pbrInfo.hasTransmissionMap && transmission >= SHADOW_CLEAR_TRANSMISSION_THRESHOLD) {
                        false
                    } else {
                        true
                    }
                }

                AlphaMode.BLEND -> {
                    if (!transparentShadowsEnabled) {
                        false
                    } else {
                        val transmissionOpacity = if (pbrInfo.hasTransmissionMap) 1f else (1f - transmission)
                        baseAlpha * transmissionOpacity >= SHADOW_MIN_TRANSPARENT_ALPHA
                    }
                }
            }
        }

        val hasShadowingFace = when {
            materialCount > 0 -> {
                var found = false
                for (idx in 0 until materialCount) {
                    if (faceShadowing(idx)) {
                        found = true
                        break
                    }
                }
                if (!found && explicit.isNotEmpty()) {
                    found = explicit.any { idx -> idx >= materialCount && faceShadowing(idx) }
                }
                found
            }

            !hasPbrLookup -> {
                if (explicit.isEmpty()) {
                    defaultAlpha >= minLegacyAlpha
                } else {
                    defaultAlpha >= minLegacyAlpha || explicit.any { idx -> legacyFaceShadowing(idx) }
                }
            }

            explicit.isEmpty() -> faceShadowing(0)

            else -> {
                if (explicit.any { idx -> faceShadowing(idx) }) {
                    true
                } else {
                    val defaultProbeFace = (0..explicit.size).first { it !in explicit }
                    faceShadowing(defaultProbeFace)
                }
            }
        }
        if (!hasShadowingFace) return false
    }
    return true
}

internal fun WorldRenderOptimization.resolveScreenSizeCullMinPxImpl(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    batterySaverEnabled: Boolean = false,
): Float {
    if (batterySaverEnabled || thermalTier == ThermalHeadroomTier.THROTTLED) {
        return SCREEN_SIZE_CULL_MIN_PX_THROTTLED
    }
    val tierBase = when (deviceTier) {
        DeviceTier.HIGH_END -> SCREEN_SIZE_CULL_MIN_PX_HIGH_END
        DeviceTier.STANDARD -> SCREEN_SIZE_CULL_MIN_PX_STANDARD
        DeviceTier.CONSTRAINED -> SCREEN_SIZE_CULL_MIN_PX_CONSTRAINED
    }
    return when (thermalTier) {
        ThermalHeadroomTier.PRE_THROTTLE -> maxOf(tierBase, SCREEN_SIZE_CULL_MIN_PX_PRE_THROTTLE)
        else -> tierBase
    }
}

internal fun WorldRenderOptimization.resolveAvatarSkinDistancesImpl(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    batterySaverEnabled: Boolean = false,
    drawDistanceMeters: Float = DEFAULT_DRAW_DISTANCE_METERS,
    baseCpuDistanceMeters: Float = AVATAR_SKIN_BASE_CPU_DISTANCE_METERS,
    baseGpuDistanceMeters: Float = AVATAR_SKIN_BASE_GPU_DISTANCE_METERS,
    degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
): AvatarSkinDistances {
    val safeBaseCpu = if (baseCpuDistanceMeters.isFinite()) {
        baseCpuDistanceMeters.coerceAtLeast(0f)
    } else {
        AVATAR_SKIN_BASE_CPU_DISTANCE_METERS
    }
    val safeBaseGpu = if (baseGpuDistanceMeters.isFinite()) {
        baseGpuDistanceMeters.coerceAtLeast(safeBaseCpu)
    } else {
        maxOf(AVATAR_SKIN_BASE_GPU_DISTANCE_METERS, safeBaseCpu)
    }
    val safeDrawDistance = if (drawDistanceMeters.isFinite()) {
        drawDistanceMeters.coerceAtLeast(0f)
    } else {
        safeBaseGpu
    }
    var scale = 1.0f
    if (deviceTier == DeviceTier.CONSTRAINED) {
        scale *= AVATAR_SKIN_CONSTRAINED_SCALE
    }
    if (budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE) {
        scale *= when (degradationPriority) {
            GovernorDegradationPriority.PROTECT_AVATARS -> AVATAR_SKIN_CONSERVE_PROTECT_AVATARS_SCALE

            GovernorDegradationPriority.BALANCED,
            GovernorDegradationPriority.PROTECT_WORLD,
            -> AVATAR_SKIN_CONSERVE_SCALE
        }
    }
    if (batterySaverEnabled) {
        scale *= AVATAR_SKIN_BATTERY_SAVER_SCALE
    }
    val cpuFloor = minOf(AVATAR_SKIN_MIN_CPU_DISTANCE_METERS, safeBaseCpu, safeDrawDistance)
    val gpuFloor = minOf(AVATAR_SKIN_MIN_GPU_DISTANCE_METERS, safeBaseGpu, safeDrawDistance)
    val cpu = (safeBaseCpu * scale).coerceAtLeast(cpuFloor).coerceAtMost(safeDrawDistance)
    val gpu = (safeBaseGpu * scale).coerceAtLeast(gpuFloor).coerceAtMost(safeDrawDistance)
    return AvatarSkinDistances(
        cpuDistanceMeters = cpu,
        gpuDistanceMeters = maxOf(gpu, cpu),
    )
}

internal fun WorldRenderOptimization.dynamicResolutionMinScaleImpl(drawDistanceMeters: Float, maxDrawnObjects: Int): Float = when {
    drawDistanceMeters <= 104f || maxDrawnObjects <= 750 -> 0.60f
    drawDistanceMeters >= 220f && maxDrawnObjects >= 1600 -> 0.80f
    else -> DEFAULT_DYNAMIC_RES_MIN_SCALE
}

internal fun WorldRenderOptimization.resolveRenderResolutionProfileImpl(
    dynamicResolutionEnabled: Boolean,
    drawDistanceMeters: Float,
    maxDrawnObjects: Int,
    batterySaverEnabled: Boolean,
    pictureInPictureMode: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    governorMaxScale: Float = 1.0f,
    governorMinScale: Float? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
    dynamicResolutionSupported: Boolean = true,
): RenderResolutionProfile {
    // Publish #646: dynamic-resolution upscaling schedules Filament's
    // blitLow/SGSR/FSR post-processing programs, which abort on software
    // OpenGL ES renderers; render at native scale there instead. This gate
    // wins over PiP, thermal, battery, tier-forced, and governor scaling.
    if (!dynamicResolutionSupported) {
        return RenderResolutionProfile(
            enabled = false,
            minScale = 1.0f,
            maxScale = 1.0f,
            highQualityUpscaling = false,
            capOptionalPostFx = true,
        )
    }
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val tierConstrained = tierPolicy.forceDynamicResolution
    val clampedGovMax = governorMaxScale.coerceIn(0.50f, 1.0f)
    val baseMin = dynamicResolutionMinScale(drawDistanceMeters, maxDrawnObjects)
    val isHighTierPreset = drawDistanceMeters >= 220f && maxDrawnObjects >= 1600
    val tierBaseMin = if (tierConstrained) minOf(baseMin, tierPolicy.dynamicResMinScale) else baseMin
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    return when {
        pictureInPictureMode -> RenderResolutionProfile(
            enabled = true,
            minScale = PIP_MIN_RES_SCALE,
            maxScale = minOf(PIP_MAX_RES_SCALE, tierPolicy.dynamicResMaxScale),
            highQualityUpscaling = false,
            capOptionalPostFx = true,
            upscalingQuality = FilamentQualityLevel.LOW,
        )

        effectiveBatteryEco || thermalTier == ThermalHeadroomTier.THROTTLED -> {
            val effectiveMax = minOf(THERMAL_PROTECT_MAX_RES_SCALE, clampedGovMax, tierPolicy.dynamicResMaxScale)
            val effectiveMin = minOf(
                THERMAL_PROTECT_MIN_RES_SCALE,
                governorMinScale?.coerceIn(0.50f, effectiveMax) ?: THERMAL_PROTECT_MIN_RES_SCALE,
            ).coerceAtMost(effectiveMax)
            RenderResolutionProfile(
                enabled = true,
                minScale = effectiveMin,
                maxScale = effectiveMax,
                highQualityUpscaling = false,
                capOptionalPostFx = true,
                upscalingQuality = FilamentQualityLevel.LOW,
            )
        }

        thermalTier == ThermalHeadroomTier.PRE_THROTTLE -> {
            val effectiveMax = minOf(THERMAL_PRE_THROTTLE_MAX_RES_SCALE, clampedGovMax, tierPolicy.dynamicResMaxScale)
            val effectiveMin = minOf(
                tierBaseMin,
                governorMinScale?.coerceIn(0.50f, effectiveMax) ?: tierBaseMin,
            ).coerceAtMost(effectiveMax)
            val highQuality = tierPolicy.allowHighQualityUpscaling &&
                effectiveMax > THERMAL_PROTECT_MAX_RES_SCALE
            RenderResolutionProfile(
                enabled = true,
                minScale = effectiveMin,
                maxScale = effectiveMax,
                highQualityUpscaling = highQuality,
                capOptionalPostFx = true,
                upscalingQuality = RenderResolutionProfile.selectSpatialUpscalingQuality(
                    highQualityUpscaling = highQuality,
                    deviceTier = deviceTier,
                    highTierPreset = isHighTierPreset,
                ),
            )
        }

        tierConstrained -> {
            val effectiveMax = minOf(clampedGovMax, tierPolicy.dynamicResMaxScale)
            val effectiveMin = minOf(
                tierBaseMin,
                governorMinScale?.coerceIn(0.50f, effectiveMax) ?: tierBaseMin,
            ).coerceAtMost(effectiveMax)
            val highQuality = tierPolicy.allowHighQualityUpscaling
            RenderResolutionProfile(
                enabled = true,
                minScale = effectiveMin,
                maxScale = effectiveMax,
                highQualityUpscaling = highQuality,
                capOptionalPostFx = tierPolicy.capOptionalPostFx,
                upscalingQuality = RenderResolutionProfile.selectSpatialUpscalingQuality(
                    highQualityUpscaling = highQuality,
                    deviceTier = deviceTier,
                    highTierPreset = isHighTierPreset,
                ),
            )
        }

        else -> {
            val governorScalingActive = clampedGovMax < 0.999f
            val effectiveMin = if (governorScalingActive && governorMinScale != null) {
                minOf(baseMin, governorMinScale.coerceIn(0.50f, clampedGovMax))
            } else {
                baseMin.coerceAtMost(clampedGovMax)
            }
            val highQuality = clampedGovMax > THERMAL_PROTECT_MAX_RES_SCALE
            RenderResolutionProfile(
                enabled = dynamicResolutionEnabled || governorScalingActive,
                minScale = effectiveMin,
                maxScale = clampedGovMax,
                highQualityUpscaling = highQuality,
                capOptionalPostFx = governorScalingActive,
                upscalingQuality = RenderResolutionProfile.selectSpatialUpscalingQuality(
                    highQualityUpscaling = highQuality,
                    deviceTier = deviceTier,
                    highTierPreset = isHighTierPreset,
                ),
            )
        }
    }
}

internal fun WorldRenderOptimization.shouldRenderFrameImpl(
    frameTimeNanos: Long,
    lastRenderedFrameNanos: Long,
    batterySaverEnabled: Boolean,
    capturingCubemap: Boolean = false,
): Boolean {
    if (!batterySaverEnabled || capturingCubemap || lastRenderedFrameNanos == 0L) return true
    val elapsedNs = frameTimeNanos - lastRenderedFrameNanos
    if (elapsedNs < 0L) return true
    return elapsedNs >= (BATTERY_SAVER_FRAME_INTERVAL_NS - BATTERY_SAVER_FRAME_TOLERANCE_NS)
}

internal fun WorldRenderOptimization.avatarStreamingPriorityTierImpl(
    isAvatar: Boolean,
    isSelfAvatar: Boolean,
    isBodyAttachment: Boolean,
    isSelfAttachment: Boolean,
    distSq: Float,
): Int {
    if (isSelfAvatar || isSelfAttachment) return 0
    if ((isAvatar || isBodyAttachment) && distSq <= PRIORITY_AVATAR_RANGE_METERS * PRIORITY_AVATAR_RANGE_METERS) {
        return 1
    }
    return 2
}
