package app.linkpoint.viewer.world

import android.os.Build
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.*
import kotlin.math.abs
import kotlin.math.sqrt

internal fun shouldRebuildLightEntity(previousIsSpot: Boolean?, currentIsSpot: Boolean): Boolean = previousIsSpot == null || previousIsSpot != currentIsSpot

internal fun buildSunShadowOptions(
    requestedMapSize: Int,
    maxMapSize: Int,
    cascades: Int,
    splitFractions: FloatArray,
    cascadeSplitPositions: FloatArray? = null,
    shadowFar: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val clampedCascades = cascades.coerceIn(1, 4)
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = quantizeSunShadowMapSize(requestedMapSize, maxMapSize)
    shadowOptions.shadowCascades = clampedCascades
    if (clampedCascades > 1) {
        shadowOptions.setCascadeSplitPositions(
            cascadeSplitPositions
                ?: FilamentRenderPolicy.selectCascadeSplitPositions(splitFractions, clampedCascades),
        )
    }
    shadowOptions.stable = true
    shadowOptions.shadowFar = shadowFar
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = FilamentRenderPolicy.resolveSunShadowBulbRadius()
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

internal fun shouldApplySunShadowOptions(
    enabled: Boolean,
    applied: SunShadowOptions?,
    quantizedMapSize: Int,
    appliedCascades: Int,
    cascades: Int,
    appliedContactShadows: Boolean?,
    contactShadows: Boolean,
    appliedShadowFar: Float,
    shadowFar: Float,
    splitFractions: FloatArray,
): Boolean = enabled && (
    applied == null ||
        applied.mapSize != quantizedMapSize ||
        appliedCascades != cascades ||
        appliedContactShadows != contactShadows ||
        shouldUpdateSunShadowFar(appliedShadowFar, shadowFar) ||
        applied.splitFractions.size != splitFractions.size ||
        applied.splitFractions.indices.any {
            abs(applied.splitFractions[it] - splitFractions[it]) > SUN_SPLIT_APPLY_EPSILON
        }
    )

internal fun buildSpotShadowOptions(
    mapSize: Int,
    falloffMeters: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = mapSize
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = SPOT_SHADOW_BULB_RADIUS_METERS
    shadowOptions.shadowFar = if (falloffMeters.isFinite()) falloffMeters.coerceAtLeast(1f) else 1f
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

internal fun buildPointShadowOptions(
    mapSize: Int,
    falloffMeters: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = if (mapSize >= POINT_SHADOW_MAP_SIZE_MAX) {
        POINT_SHADOW_MAP_SIZE_MAX
    } else {
        POINT_SHADOW_MAP_SIZE_MIN
    }
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = POINT_SHADOW_BULB_RADIUS_METERS
    shadowOptions.shadowFar = if (falloffMeters.isFinite()) falloffMeters.coerceAtLeast(1f) else 1f
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

/**
 * Resolved Filament `View` anti-aliasing configuration derived solely from
 * [WorldRenderOptimization.QualityPostOptionsProfile] (keeping FXAA, TAA, and MSAA mutually
 * exclusive) with power/thermal/tier throttling guards.
 */
internal data class ResolvedWorldViewAntiAliasing(
    val fxaaEnabled: Boolean,
    val taaEnabled: Boolean,
    val taaUpscalingFactor: Float,
    val taaMotionVectorsEnabled: Boolean = false,
    val taaFeedback: Float = WorldRenderOptimization.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS,
    val msaaEnabled: Boolean,
    val msaaSampleCount: Int,
    val msaaCustomResolve: Boolean = false,
    val taaPlan: FilamentTaaQualityPlan = FilamentTaaQualityPlan.DISABLED,
) {
    val taaPreventFlickering: Boolean
        get() = taaPlan.preventFlickering

    val taaBoxType: FilamentTaaBoxType
        get() = taaPlan.boxType

    val taaVarianceGamma: Float
        get() = taaPlan.varianceGamma

    val taaDepthDisocclusion: Boolean
        get() = taaPlan.depthDisocclusion

    val taaSharpness: Float
        get() = taaPlan.sharpness
}

/**
 * Resolve Filament `View` anti-aliasing options (`FXAA`, `TAA`, `MSAA`) for [WorldRenderer]
 * using [WorldRenderOptimization.resolveQualityPostOptions] as the single anti-aliasing owner.
 */
internal fun resolveWorldViewAntiAliasing(
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    postProcessingSupported: Boolean = true,
): ResolvedWorldViewAntiAliasing {
    val throttled = !powerPolicy.allowHighViewQuality ||
        !RenderTierPolicy.forTier(deviceTier).allowHeavyPostAndAa
    val taaEnabled = !throttled && profile.taaEnabled
    val taaMotionVectorsEnabled = taaEnabled && profile.taaMotionVectorsEnabled
    val taaPlan = if (taaEnabled) {
        val basePlan = if (profile.taaPlan.enabled) {
            profile.taaPlan
        } else {
            FilamentTaaQualityPlan(
                enabled = true,
                feedback = profile.taaFeedback,
                upscaling = profile.taaUpscalingFactor,
                preventFlickering = true,
                boxType = FilamentTaaBoxType.AABB_VARIANCE,
                varianceGamma = FilamentRenderPolicy.HIGH_TAA_VARIANCE_GAMMA,
                depthDisocclusion = false,
                sharpness = if (profile.taaUpscalingFactor > WorldRenderOptimization.DISABLED_TAA_UPSCALING_FACTOR) {
                    FilamentRenderPolicy.TAA_UPSCALING_SHARPNESS
                } else {
                    FilamentRenderPolicy.TAA_NATIVE_SHARPNESS
                },
            )
        }
        val effectiveFeedback = if (taaMotionVectorsEnabled) {
            basePlan.feedback
        } else {
            WorldRenderOptimization.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS
        }
        basePlan.copy(
            enabled = true,
            feedback = effectiveFeedback,
            upscaling = profile.taaUpscalingFactor,
        )
    } else {
        FilamentTaaQualityPlan.DISABLED
    }
    val msaaSampleCount = if (throttled) 1 else profile.msaaSampleCount.coerceAtLeast(1)
    val msaaCustomResolve = msaaSampleCount > 1 &&
        deviceTier == DeviceTier.HIGH_END &&
        !throttled &&
        postProcessingSupported
    return ResolvedWorldViewAntiAliasing(
        fxaaEnabled = profile.fxaaEnabled,
        taaEnabled = taaPlan.enabled,
        taaUpscalingFactor = taaPlan.upscaling,
        taaMotionVectorsEnabled = taaMotionVectorsEnabled,
        taaFeedback = taaPlan.feedback,
        msaaEnabled = msaaSampleCount > 1,
        msaaSampleCount = msaaSampleCount,
        msaaCustomResolve = msaaCustomResolve,
        taaPlan = taaPlan,
    )
}

internal fun FilamentTaaBoxType.toFilamentBoxType(): View.TemporalAntiAliasingOptions.BoxType = when (this) {
    FilamentTaaBoxType.AABB -> View.TemporalAntiAliasingOptions.BoxType.AABB
    FilamentTaaBoxType.AABB_VARIANCE -> View.TemporalAntiAliasingOptions.BoxType.AABB_VARIANCE
}

internal fun FilamentQualityLevel.toFilamentViewQualityLevel(): View.QualityLevel = when (this) {
    FilamentQualityLevel.LOW -> View.QualityLevel.LOW
    FilamentQualityLevel.MEDIUM -> View.QualityLevel.MEDIUM
    FilamentQualityLevel.HIGH -> View.QualityLevel.HIGH
    FilamentQualityLevel.ULTRA -> View.QualityLevel.ULTRA
}

internal fun FilamentDithering.toFilamentViewDithering(): View.Dithering = when (this) {
    FilamentDithering.NONE -> View.Dithering.NONE
    FilamentDithering.TEMPORAL -> View.Dithering.TEMPORAL
}

/**
 * Apply resolved HDR color buffer precision (`View.RenderQuality.hdrColorBuffer`) and
 * `View.Dithering` to any Filament [View] across the main world renderer and secondary 3D views.
 */
internal fun applyFilamentViewBufferAndDithering(
    view: View,
    hdrColorBufferQuality: FilamentQualityLevel,
    dithering: FilamentDithering,
) {
    val renderQuality = View.RenderQuality()
    renderQuality.hdrColorBuffer = hdrColorBufferQuality.toFilamentViewQualityLevel()
    view.renderQuality = renderQuality
    view.dithering = dithering.toFilamentViewDithering()
}

/**
 * Resolve Filament `View.RenderQuality.hdrColorBuffer` precision for [WorldRenderer] with
 * tier, software-GL, and power/thermal throttling guards (`LOW` when post-processing is
 * unsupported, `MEDIUM` = 32-bit `R11F_G11F_B10F`, `HIGH` = 64-bit `RGBA16F`), while honoring
 * lower quality requests from [viewQuality] and [profile].
 */
internal fun resolveWorldViewHdrColorBufferQuality(
    viewQuality: FilamentViewQualityPlan,
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    postProcessingSupported: Boolean = true,
): FilamentQualityLevel {
    val baseline = FilamentRenderPolicy.resolveViewBufferAndDithering(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        reducedQuality = !powerPolicy.allowHighViewQuality,
    ).hdrColorBufferQuality
    if (baseline != FilamentQualityLevel.HIGH) {
        return baseline
    }
    return if (profile.hdrColorBufferQuality >= FilamentQualityLevel.HIGH) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.MEDIUM
    }
}

/**
 * Resolved Filament 1.81.1 `View.AmbientOcclusionOptions` configuration for [WorldRenderer],
 * including bilateral upsampling, bent normals, and conservative mobile SSCT contact-shadow defaults.
 */
internal data class ResolvedWorldViewSsaoOptions(
    val enabled: Boolean,
    val resolution: Float,
    val radius: Float,
    val intensity: Float,
    val bilateralThreshold: Float,
    val quality: FilamentQualityLevel,
    val upsampling: FilamentQualityLevel,
    val bentNormals: Boolean,
    val ssctEnabled: Boolean,
    val ssctLightConeRad: Float = DEFAULT_SSCT_LIGHT_CONE_RAD,
    val ssctShadowDistance: Float = DEFAULT_SSCT_SHADOW_DISTANCE,
    val ssctContactDistanceMax: Float = DEFAULT_SSCT_CONTACT_DISTANCE_MAX,
    val ssctIntensity: Float = DEFAULT_SSCT_INTENSITY,
    val ssctDepthBias: Float = DEFAULT_SSCT_DEPTH_BIAS,
    val ssctDepthSlopeBias: Float = DEFAULT_SSCT_DEPTH_SLOPE_BIAS,
    val ssctSampleCount: Int = DEFAULT_SSCT_SAMPLE_COUNT,
    val ssctRayCount: Int = DEFAULT_SSCT_RAY_COUNT,
) {
    companion object {
        const val DEFAULT_SSCT_LIGHT_CONE_RAD: Float = 0.5f
        const val DEFAULT_SSCT_SHADOW_DISTANCE: Float = 0.25f
        const val DEFAULT_SSCT_CONTACT_DISTANCE_MAX: Float = 0.75f
        const val DEFAULT_SSCT_INTENSITY: Float = 0.65f
        const val DEFAULT_SSCT_DEPTH_BIAS: Float = 0.015f
        const val DEFAULT_SSCT_DEPTH_SLOPE_BIAS: Float = 0.015f
        const val DEFAULT_SSCT_SAMPLE_COUNT: Int = 4
        const val DEFAULT_SSCT_RAY_COUNT: Int = 1
    }
}

fun isHdrSnapshotRenderStateEligible(
    deviceTier: DeviceTier,
    batterySaverActive: Boolean,
    started: Boolean,
    destroyed: Boolean,
    viewportWidth: Int,
    viewportHeight: Int,
    stereoPreviewEnabled: Boolean,
    cubemapCaptureActive: Boolean,
    externalDisplayOnlyMode: Boolean,
    externalViewportWidth: Int = viewportWidth,
    externalViewportHeight: Int = viewportHeight,
    sdkInt: Int = Build.VERSION.SDK_INT,
    thermalProtectionActive: Boolean = false,
): Boolean {
    if (
        !SnapshotCapture.isUltraHdrSupported(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverActive,
            sdkInt = sdkInt,
            thermalProtectionActive = thermalProtectionActive,
        )
    ) {
        return false
    }
    val activeWidth = if (externalDisplayOnlyMode) externalViewportWidth else viewportWidth
    val activeHeight = if (externalDisplayOnlyMode) externalViewportHeight else viewportHeight
    if (!started || destroyed || activeWidth <= 0 || activeHeight <= 0) return false
    if (stereoPreviewEnabled || cubemapCaptureActive) return false
    return true
}

/**
 * Resolve the GPU upload [TextureColorSpace] for any prim/mesh/HUD face's base-color texture.
 *
 * All visible color faces — lit, fullbright, HUD, and unlit opaque/mask/blend — upload in
 * [TextureColorSpace.SRGB] so hardware mipmaps filter in linear light, shaders skip redundant
 * per-fragment `pow(2.4)` decoding, and shared color textures occupy a single GPU cache entry.
 */
internal fun resolveBaseColorSpaceForFace(
    hud: Boolean,
    fullbright: Boolean,
    glow: Float,
    allowLitBlend: Boolean,
    faceAlpha: Float,
    isBom: Boolean,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
): TextureColorSpace {
    if (hud || fullbright || pbr?.unlit == true) return TextureColorSpace.SRGB
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = false,
        faceAlpha = faceAlpha,
        isBom = isBom,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = pbr?.alphaMode,
        pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
    )
    return when (
        WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = resolvedAlpha,
            fullbright = false,
            glow = glow,
            hud = false,
            allowLitBlend = allowLitBlend,
            isUnlit = pbr?.unlit == true,
        )
    ) {
        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
        WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
        WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        -> TextureColorSpace.SRGB
    }
}

/**
 * Resolve Filament `View.AmbientOcclusionOptions` for [WorldRenderer] with bilateral upsampling
 * on half-resolution presets, bent normals on unthrottled High+ presets, and conservative SSCT
 * contact shadows on unthrottled High-Ultra/Ultra presets on non-constrained tiers.
 */
internal fun resolveWorldViewSsaoOptions(
    viewQuality: FilamentViewQualityPlan,
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    directionalContactShadowsActive: Boolean = false,
): ResolvedWorldViewSsaoOptions {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = !powerPolicy.allowHighViewQuality || !tierPolicy.allowHeavyPostAndAa
    val enabled = !throttled && profile.ssaoEnabled
    if (!enabled) {
        return ResolvedWorldViewSsaoOptions(
            enabled = false,
            resolution = 0.5f,
            radius = profile.ssaoRadius,
            intensity = 0f,
            bilateralThreshold = profile.ssaoBilateralThreshold,
            quality = FilamentQualityLevel.LOW,
            upsampling = FilamentQualityLevel.LOW,
            bentNormals = false,
            ssctEnabled = false,
        )
    }
    val quality = when {
        profile.ssaoQuality == SsaoQuality.HIGH && deviceTier == DeviceTier.HIGH_END -> FilamentQualityLevel.ULTRA
        profile.ssaoQuality == SsaoQuality.HIGH -> FilamentQualityLevel.HIGH
        profile.ssaoQuality == SsaoQuality.MEDIUM -> FilamentQualityLevel.MEDIUM
        else -> FilamentQualityLevel.LOW
    }
    val upsampling = if (profile.ssaoResolution < 1.0f) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.LOW
    }
    val bentNormals = profile.ssaoBentNormals
    val ssctEnabled = profile.ssaoSsctEnabled &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !directionalContactShadowsActive
    return ResolvedWorldViewSsaoOptions(
        enabled = true,
        resolution = profile.ssaoResolution,
        radius = profile.ssaoRadius,
        intensity = profile.ssaoIntensity,
        bilateralThreshold = profile.ssaoBilateralThreshold,
        quality = quality,
        upsampling = upsampling,
        bentNormals = bentNormals,
        ssctEnabled = ssctEnabled,
    )
}

/**
 * Resolve Filament's world-space `AmbientOcclusionOptions.ssctLightDirection` light-travel vector
 * from `Lighting.lightDir` (which points towards the active sun or moon).
 *
 * Filament 1.81.1 transforms `ssct.lightDirection` into view space and negates it for cone tracing,
 * so it expects the normalized light-travel vector `-lightDir`, matching `LightManager.setDirection`.
 * Falls back to downward Z `(0f, 0f, -1f)` if [lightDir] is short, non-finite, or near zero.
 */
internal fun resolveSsctLightDirection(lightDir: FloatArray): FloatArray {
    if (lightDir.size < 3) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val dx = -lightDir[0].toDouble()
    val dy = -lightDir[1].toDouble()
    val dz = -lightDir[2].toDouble()
    if (!dx.isFinite() || !dy.isFinite() || !dz.isFinite()) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val len = sqrt(dx * dx + dy * dy + dz * dz)
    if (!len.isFinite() || len <= 1e-6) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val nx = (dx / len).toFloat()
    val ny = (dy / len).toFloat()
    val nz = (dz / len).toFloat()
    return floatArrayOf(
        if (nx == 0f) 0f else nx,
        if (ny == 0f) 0f else ny,
        if (nz == 0f) 0f else nz,
    )
}

/**
 * Hysteresis check for SSCT light direction updates so tiny sun/moon drift does not churn
 * `View.ambientOcclusionOptions` while significant movement updates contact shadows promptly.
 */
internal fun shouldUpdateSsctLightDirection(
    applied: FloatArray?,
    candidate: FloatArray,
    dotThreshold: Float = 0.999f,
): Boolean {
    if (applied == null || applied.size < 3 || candidate.size < 3) {
        return true
    }
    val dot = applied[0] * candidate[0] + applied[1] * candidate[1] + applied[2] * candidate[2]
    if (!dot.isFinite()) {
        return true
    }
    return dot < dotThreshold
}
