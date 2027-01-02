package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.MAX_LOCAL_LIGHT_LUMINANCE
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.localExposureLuminanceProxy
import app.linkpoint.core.scene.localLightExposureContribution
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.toOffscreenPassBudgetTier
import kotlin.math.abs

internal data class GlesSunShadowPrograms(
    val depth: GlesProgram? = null,
    val riggedDepth: GlesProgram? = null,
    val maskedDepth: GlesProgram? = null,
    val maskedRiggedDepth: GlesProgram? = null,
    val depthInstanced: GlesProgram? = null,
    val maskedDepthInstanced: GlesProgram? = null,
)

/**
 * Resolved OpenGL ES runtime capabilities that are gated off on software rasterizers
 * (SwiftShader/llvmpipe/Android emulators) to prevent synchronous main-thread wedges in
 * ES 3.0 uber-shader JIT compilation (`terrainEs3FragmentShader`, `litFragmentShader`),
 * synchronous `compileCore()` during `surfaceCreated`, `glGenerateMipmap(GL_TEXTURE_2D_ARRAY)`,
 * offscreen HDR/bloom/shadow passes, and eager deferred shader compilation while leaving real
 * hardware GPUs completely unchanged.
 */
internal data class GlesSoftwareRendererCapabilities(
    val allowGpuMipmapGeneration: Boolean,
    val allowShadowMaps: Boolean,
    val allowOffscreenPostProcessing: Boolean,
    val allowShaderWarmup: Boolean,
    val maxTerrainArrayDimension: Int,
    val maxShaderCompilesPerFrame: Int = GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET,
    val maxTerrainChunksPerFrame: Int = Int.MAX_VALUE,
    val allowTerrainPbrArrays: Boolean = true,
    val allowEs3ShaderPipeline: Boolean = true,
    val allowEagerCoreShaderCompile: Boolean = true,
    val isSoftwareRenderer: Boolean = false,
) {
    companion object {
        val HARDWARE_DEFAULT: GlesSoftwareRendererCapabilities =
            GlesSoftwareRendererCapabilities(
                allowGpuMipmapGeneration = true,
                allowShadowMaps = true,
                allowOffscreenPostProcessing = true,
                allowShaderWarmup = true,
                maxTerrainArrayDimension = Int.MAX_VALUE,
                maxShaderCompilesPerFrame = GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET,
                maxTerrainChunksPerFrame = Int.MAX_VALUE,
                allowTerrainPbrArrays = true,
                allowEs3ShaderPipeline = true,
                allowEagerCoreShaderCompile = true,
                isSoftwareRenderer = false,
            )
    }
}

internal fun resolveGlesSoftwareRendererCapabilities(
    isSoftwareRenderer: Boolean,
    maxTextureSize: Int,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): GlesSoftwareRendererCapabilities {
    val safeMaxTex = maxTextureSize.coerceAtLeast(1)
    if (!isSoftwareRenderer) {
        val allowTerrainPbrArrays = deviceTier != DeviceTier.CONSTRAINED
        val maxShaderCompilesPerFrame = if (deviceTier == DeviceTier.CONSTRAINED) {
            1
        } else {
            GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET
        }
        return GlesSoftwareRendererCapabilities(
            allowGpuMipmapGeneration = true,
            allowShadowMaps = true,
            allowOffscreenPostProcessing = true,
            allowShaderWarmup = true,
            maxTerrainArrayDimension = safeMaxTex,
            maxShaderCompilesPerFrame = maxShaderCompilesPerFrame,
            maxTerrainChunksPerFrame = Int.MAX_VALUE,
            allowTerrainPbrArrays = allowTerrainPbrArrays,
            allowEs3ShaderPipeline = true,
            allowEagerCoreShaderCompile = true,
            isSoftwareRenderer = false,
        )
    }
    return GlesSoftwareRendererCapabilities(
        allowGpuMipmapGeneration = false,
        allowShadowMaps = false,
        allowOffscreenPostProcessing = false,
        allowShaderWarmup = false,
        maxTerrainArrayDimension = minOf(safeMaxTex, TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED),
        maxShaderCompilesPerFrame = 1,
        maxTerrainChunksPerFrame = GlesTerrainChunkUpdater.CONSTRAINED_MAX_CHUNKS_PER_FRAME,
        allowTerrainPbrArrays = false,
        allowEs3ShaderPipeline = false,
        allowEagerCoreShaderCompile = false,
        isSoftwareRenderer = true,
    )
}

/**
 * Pure-Kotlin gate deciding whether speculative end-of-frame OpenGL ES shader warmup
 * (`warmUpNext` / `warmUpInstancedNext`) may execute on the current frame.
 *
 * Mirrors Filament's idle-frame warmup gating by deferring speculative compilation whenever the
 * renderer disallows warmup (software rasterizers) or any active pointer gesture, cubemap capture,
 * GPU overload, thermal throttling, Battery Saver, or [AdaptiveFrameGovernor.BudgetTier.CONSERVE]
 * guard is active. On-demand compilation via `lib[id]` and `lib.getInstanced(id)` still executes
 * within the frame's compile budget so visible geometry continues to render normally.
 */
internal fun shouldRunGlesShaderWarmup(
    allowShaderWarmup: Boolean,
    pointerGestureActive: Boolean = false,
    capturingCubemap: Boolean = false,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    batterySaverEnabled: Boolean = false,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
): Boolean = allowShaderWarmup &&
    !pointerGestureActive &&
    !capturingCubemap &&
    !gpuOverloaded &&
    !thermalThrottling &&
    !batterySaverEnabled &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE

/**
 * Pure-Kotlin helper deferring sun shadow shader lookups until [shouldRenderGlesSunShadowMap]
 * returns `true` so disabled shadow passes never consume per-frame compile budget.
 */
internal fun resolveGlesSunShadowPrograms(
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): GlesSunShadowPrograms {
    if (!shouldRenderGlesSunShadowMap(
            isEs3 = isEs3,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
            deviceTier = deviceTier,
        )
    ) {
        return GlesSunShadowPrograms()
    }
    return GlesSunShadowPrograms(
        depth = lib[GlesShaderProgramId.SHADOW_DEPTH],
        riggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED],
        maskedDepth = lib[GlesShaderProgramId.SHADOW_DEPTH_MASKED],
        maskedRiggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED_MASKED],
        depthInstanced = lib.getInstanced(GlesShaderProgramId.SHADOW_DEPTH),
        maskedDepthInstanced = lib.getInstanced(GlesShaderProgramId.SHADOW_DEPTH_MASKED),
    )
}

/**
 * Pure-Kotlin helper resolving effective OpenGL ES Adaptive Exposure state from the shared
 * [FilamentRenderPolicy.resolveAdaptiveExposureEnabled] policy, combining ES 3.0+ pipeline
 * availability, Battery Saver, thermal throttling, [RenderTierPolicy.capOptionalPostFx],
 * GPU overload, and adaptive governor optional post-FX allowance.
 */
internal fun resolveGlesAdaptiveExposureEnabled(
    requestedEnabled: Boolean,
    isEs3: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    deviceTier: DeviceTier,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalPreThrottle: Boolean = false,
): Boolean = FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
    requestedEnabled = requestedEnabled,
    es3Supported = isEs3,
    batterySaverEnabled = batterySaverEnabled,
    thermalThrottling = thermalThrottling,
    capOptionalPostFx = RenderTierPolicy.forTier(deviceTier).capOptionalPostFx,
    allowOptionalPostFx = allowOptionalPostFx && !gpuOverloaded && !thermalPreThrottle,
)

/**
 * Zero-allocation accumulator computing the analytic exposure luminance contribution at the
 * camera position from the active budgeted OpenGL ES local lights ([GlesLightUniform]).
 */
internal fun glesLocalLightsExposureLuminance(
    lights: List<GlesLightUniform>,
    camX: Float,
    camY: Float,
    camZ: Float,
    fwdX: Float,
    fwdY: Float,
    fwdZ: Float,
): Float {
    var total = 0f
    for (i in 0 until lights.size) {
        val light = lights[i]
        total += localLightExposureContribution(
            camX = camX,
            camY = camY,
            camZ = camZ,
            fwdX = fwdX,
            fwdY = fwdY,
            fwdZ = fwdZ,
            lightX = light.x,
            lightY = light.y,
            lightZ = light.z,
            radius = light.radius,
            colorR = light.r,
            colorG = light.g,
            colorB = light.b,
            intensity = light.intensity,
            falloff = light.falloff,
        )
        if (total >= MAX_LOCAL_LIGHT_LUMINANCE) return MAX_LOCAL_LIGHT_LUMINANCE
    }
    return if (total.isFinite()) total.coerceIn(0f, MAX_LOCAL_LIGHT_LUMINANCE) else 0f
}

/**
 * Pure-Kotlin helper updating [BounceLight] on OpenGL ES [Lighting.ambient] on the environment
 * sync cadence without touching [AdaptiveExposure].
 */
internal fun syncGlesBounceLight(
    lighting: Lighting,
    bounceLight: BounceLight,
    bounceLightLevel: Int,
    dtSeconds: Float,
) {
    val tintedAmbient = bounceLight.update(
        level = bounceLightLevel,
        ambient = lighting.ambient,
        lightColor = lighting.lightColor,
        skyColor = lighting.sky,
        dtSeconds = dtSeconds,
    )
    lighting.ambient = tintedAmbient
}

/**
 * Pure-Kotlin per-frame OpenGL ES adaptive exposure helper returning the quantized EV offset for
 * [GlesPostBloomPass]. Uses [localExposureLuminanceProxy] with optional local probe SH irradiance,
 * `localProbeAmbiance`-scaled sky fallback, and budgeted `activeLights` irradiance while preserving
 * EEP v2 bounds, static offsets, Phototools exposure overrides, and power/thermal shedding gates.
 */
internal fun updateGlesAdaptiveExposure(
    lighting: Lighting,
    adaptiveExposure: AdaptiveExposure,
    adaptiveExposureEnabled: Boolean,
    dtSeconds: Float,
    sky: Sky? = null,
    look: CinematicLookSettings = CinematicLookSettings.DEFAULT,
    probeSh: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    localLightLuminance: Float = 0f,
): Float {
    val bounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(sky, look)
    return if (adaptiveExposureEnabled) {
        val luminanceProxy = localExposureLuminanceProxy(
            ambient = lighting.ambient,
            lightColor = lighting.lightColor,
            probeSh = probeSh,
            localProbeAmbiance = localProbeAmbiance,
            localLightLuminance = localLightLuminance,
        )
        adaptiveExposure.update(
            luminanceProxy = luminanceProxy,
            dtSeconds = dtSeconds,
            minEv = bounds.minEv,
            maxEv = bounds.maxEv,
            evOffset = bounds.offsetEv,
        )
    } else {
        adaptiveExposure.reset()
        if (bounds.active) {
            bounds.offsetEv.coerceIn(bounds.minEv, bounds.maxEv)
        } else {
            0f
        }
    }
}

/**
 * Pure-Kotlin helper synchronizing the shared [BounceLight] and [AdaptiveExposure] controllers
 * onto OpenGL ES [Lighting.ambient] and returning the quantized EV offset for [GlesPostBloomPass].
 * Mirrors Filament's interior lighting controllers so both backends respond identically to
 * `bounceLightLevel`, `adaptiveExposureEnabled`, local probe/light luminance, and EEP v2 camera
 * exposure bounds/offsets.
 */
internal fun syncGlesInteriorLighting(
    lighting: Lighting,
    bounceLight: BounceLight,
    adaptiveExposure: AdaptiveExposure,
    bounceLightLevel: Int,
    adaptiveExposureEnabled: Boolean,
    dtSeconds: Float,
    sky: Sky? = null,
    look: CinematicLookSettings = CinematicLookSettings.DEFAULT,
    probeSh: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    localLightLuminance: Float = 0f,
): Float {
    syncGlesBounceLight(
        lighting = lighting,
        bounceLight = bounceLight,
        bounceLightLevel = bounceLightLevel,
        dtSeconds = dtSeconds,
    )
    return updateGlesAdaptiveExposure(
        lighting = lighting,
        adaptiveExposure = adaptiveExposure,
        adaptiveExposureEnabled = adaptiveExposureEnabled,
        dtSeconds = dtSeconds,
        sky = sky,
        look = look,
        probeSh = probeSh,
        localProbeAmbiance = localProbeAmbiance,
        localLightLuminance = localLightLuminance,
    )
}

/**
 * Pure-Kotlin helper gating `POST_BLOOM` shader lookup behind ES 3.0 availability, FBO health,
 * and active optional post-processing (bloom, cinematic grade, EEP v2 tone mapper, SSAO, SSR,
 * or adaptive/static EEP v2 exposure) so ES 2.0 and constrained devices never compile it.
 */
internal fun resolveGlesOffscreenPostProgram(
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    fboBroken: Boolean = false,
    bloomEnabled: Boolean,
    gradeActive: Boolean,
    allowOptionalPost: Boolean,
    ssaoActive: Boolean = false,
    ssrEnabled: Boolean = false,
    adaptiveExposureActive: Boolean = false,
    depthTexUnsupported: Boolean = false,
    toneMapperActive: Boolean = false,
    adaptiveExposureEv: Float = 0f,
    visionSphereActive: Boolean = false,
    postProcessingSupported: Boolean = true,
    fxaaActive: Boolean = false,
    allowCoreAntiAliasing: Boolean = allowOptionalPost,
): GlesProgram? {
    val visionSphereDepthActive = visionSphereActive && postProcessingSupported && !depthTexUnsupported
    val depthPostActive = (ssaoActive || ssrEnabled) && !depthTexUnsupported
    val exposureActive =
        adaptiveExposureActive || (adaptiveExposureEv.isFinite() && abs(adaptiveExposureEv) > 1e-4f)
    val anyOptionalPostActive =
        (allowOptionalPost && (bloomEnabled || gradeActive || toneMapperActive || exposureActive || depthPostActive)) ||
            (allowCoreAntiAliasing && fxaaActive)
    if (!isEs3 || fboBroken || !postProcessingSupported || !(anyOptionalPostActive || visionSphereDepthActive)) {
        return null
    }
    return lib[GlesShaderProgramId.POST_BLOOM]
}

/**
 * Pure-Kotlin gate deciding whether optional OpenGL ES passes (offscreen bloom, depth of field,
 * sky aurora, and god rays) may execute on the active power mode, [DeviceTier], governor budget,
 * GPU load state, and thermal headroom state. Dynamic weather precipitation is gated separately
 * by [isGlesWeatherPassAllowed] so constrained devices can still render capped forward weather.
 */
internal fun isGlesOptionalPostAllowed(
    batterySaverEnabled: Boolean,
    deviceTier: DeviceTier,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean,
    thermalPreThrottle: Boolean = false,
): Boolean = !batterySaverEnabled &&
    deviceTier != DeviceTier.CONSTRAINED &&
    allowOptionalPostFx &&
    !gpuOverloaded &&
    !thermalThrottling &&
    !thermalPreThrottle

/**
 * Pure-Kotlin gate deciding whether OpenGL ES dynamic weather precipitation, shelter queries,
 * and lightning modulation may execute on the active shared weather budget, power mode, thermal
 * state, GPU load state, and software-renderer offscreen policy.
 *
 * Unlike [isGlesOptionalPostAllowed], this gate does not exclude [DeviceTier.CONSTRAINED] so
 * constrained hardware GPUs honor the shared [ResolvedEffectsBudget.maxWeatherDrops] cap (256
 * drops) while still shedding weather under battery saver, thermal throttling, GPU overload,
 * software rasterizers, or disabled [ResolvedEffectsBudget.allowWeather].
 */
internal fun isGlesWeatherPassAllowed(
    allowWeatherBudget: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    gpuOverloaded: Boolean = false,
    allowOffscreenPostProcessing: Boolean = true,
): Boolean = allowWeatherBudget &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    !gpuOverloaded &&
    allowOffscreenPostProcessing

internal fun GlesWorldRenderer.isGlesWeatherPassAllowed(
    effectsBudget: ResolvedEffectsBudget,
): Boolean = isGlesWeatherPassAllowed(
    allowWeatherBudget = effectsBudget.allowWeather,
    batterySaverEnabled = effectiveBatterySaver,
    thermalThrottling = effectiveThermalThrottling,
    gpuOverloaded = framePacing.isGpuOverloaded,
    allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
)

/**
 * Resolved OpenGL ES SSAO and SSR toggles after applying the shared
 * [WorldRenderOptimization.resolveQualityPostOptions] power, thermal, tier, and IBL policy.
 */
internal data class GlesQualityPostResolution(
    val ssaoQuality: SsaoQuality,
    val ssrEnabled: Boolean,
)

/**
 * Pure-Kotlin helper routing OpenGL ES SSAO and SSR through
 * [WorldRenderOptimization.resolveQualityPostOptions] so OpenGL ES sheds both passes under
 * thermal pre-throttling, battery saver, constrained device tiers, governor pressure, GPU
 * overload, disabled [dynamicSkyIbl], or unsupported offscreen post-processing identically to
 * Filament.
 */
internal fun resolveGlesQualityPostOptions(
    ssaoQuality: SsaoQuality,
    ssrEnabled: Boolean,
    dynamicSkyIbl: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    allowOptionalPostFx: Boolean = true,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    gpuOverloaded: Boolean = false,
    postProcessingSupported: Boolean = true,
): GlesQualityPostResolution {
    val profile = WorldRenderOptimization.resolveQualityPostOptions(
        antiAliasingMode = AntiAliasingMode.NONE,
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        dynamicSkyIbl = dynamicSkyIbl,
        postProcessingActive = postProcessingSupported,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling || !allowOptionalPostFx,
        deviceTier = deviceTier,
        gpuOverloaded = gpuOverloaded,
        postProcessingSupported = postProcessingSupported,
    )
    return GlesQualityPostResolution(
        ssaoQuality = profile.ssaoQuality,
        ssrEnabled = profile.ssrEnabled,
    )
}

/**
 * Pure-Kotlin helper routing OpenGL ES sky cloud shading through
 * [WorldRenderOptimization.resolveCloudShadingTier] so constrained ES 3.0 GPUs, ES 2.0 contexts,
 * picture-in-picture viewports, offscreen reflection passes, disabled volumetric clouds, or
 * throttled/overloaded frames fall back to [CloudShadingTier.LEGACY_SINGLE_TAP].
 */
internal fun resolveGlesCloudShadingTier(
    presetLevel: Int,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
    gpuOverloaded: Boolean = false,
    allowOptionalPostFx: Boolean = true,
    postProcessingSupported: Boolean = true,
    volumetricCloudsEnabled: Boolean = false,
    es3Pipeline: Boolean = true,
    pictureInPictureMode: Boolean = false,
    isOffscreenReflectionPass: Boolean = false,
): CloudShadingTier {
    if (!es3Pipeline || pictureInPictureMode || !allowOptionalPostFx || isOffscreenReflectionPass) {
        return CloudShadingTier.LEGACY_SINGLE_TAP
    }
    return WorldRenderOptimization.resolveCloudShadingTier(
        presetLevel = presetLevel,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        gpuOverloaded = gpuOverloaded,
        postProcessingSupported = postProcessingSupported,
        volumetricCloudsRequested = volumetricCloudsEnabled,
    )
}

/**
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 refraction FBO (pre-water / pre-transmissive
 * color and depth snapshot in [GlesPostBloomPass]) may execute on the active context, [DeviceTier],
 * [AdaptiveFrameGovernor] budget, power mode, and scene debug filter.
 */
internal fun shouldUseGlesWaterRefraction(
    isEs3: Boolean,
    fboBroken: Boolean,
    allowOptionalPost: Boolean,
    deviceTier: DeviceTier,
    allowWaterRefractionBudget: Boolean,
    showWater: Boolean,
    isolatedLocalId: Long?,
    hasTransmissiveItems: Boolean = false,
): Boolean = isEs3 &&
    !fboBroken &&
    allowOptionalPost &&
    RenderTierPolicy.forTier(deviceTier).allowWaterRefraction &&
    allowWaterRefractionBudget &&
    ((showWater && isolatedLocalId == null) || hasTransmissiveItems)

/**
 * GL blend and depth-write state for the transmissive PBR bucket pass.
 *
 * When a screen-space refraction snapshot (`refractTexId != 0`) is available, transmissive faces
 * composite the refracted scene inside the fragment shader and write opaque depth. When no
 * refraction snapshot is available (`refractTexId == 0`), the fallback pass uses premultiplied
 * alpha blending (`GL_ONE, GL_ONE_MINUS_SRC_ALPHA`) so unscaled Fresnel specular and clearcoat
 * reflections retain full intensity while only diffuse and IBL-transmitted terms scale by alpha.
 */
internal data class GlesTransmissivePassState(
    val blendEnabled: Boolean,
    val blendSrcFactor: Int,
    val blendDstFactor: Int,
    val depthWriteEnabled: Boolean,
)

internal fun resolveGlesTransmissivePassState(refractTexId: Int): GlesTransmissivePassState = if (refractTexId != 0) {
    GlesTransmissivePassState(
        blendEnabled = false,
        blendSrcFactor = android.opengl.GLES20.GL_ONE,
        blendDstFactor = android.opengl.GLES20.GL_ZERO,
        depthWriteEnabled = true,
    )
} else {
    GlesTransmissivePassState(
        blendEnabled = true,
        blendSrcFactor = android.opengl.GLES20.GL_ONE,
        blendDstFactor = android.opengl.GLES20.GL_ONE_MINUS_SRC_ALPHA,
        depthWriteEnabled = false,
    )
}

/**
 * Source selected for ES 3.0 GLES soft-particle scene depth sampling on a viewport pass.
 */
internal enum class GlesParticleDepthSource {
    /** Soft-particle depth fade is disabled or no feedback-free depth snapshot is available. */
    NONE,

    /** Reuse `refractDepthTex` already captured by water refraction on this pass. */
    REUSE_WATER_REFRACTION,

    /** Perform a depth-only `glBlitFramebuffer` from `sceneFbo` into `refractFbo`. */
    CAPTURE_DEPTH_ONLY,
}

/**
 * Per-pass decision returned by [resolveGlesParticleDepthPlan].
 */
internal data class GlesParticleDepthPlan(
    val source: GlesParticleDepthSource,
    val shouldBlitDepthOnly: Boolean,
) {
    val enabled: Boolean get() = source != GlesParticleDepthSource.NONE
}

/**
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 soft-particle scene depth fade may execute on
 * the active context, [DeviceTier], power/thermal mode, and adaptive governor budget.
 *
 * Mirrors Filament's [app.linkpoint.viewer.world.shouldEnableParticleSoftDepthFade] tier/power
 * cutoffs together with [isGlesOptionalPostAllowed].
 */
internal fun shouldUseGlesParticleSoftDepthFade(
    isEs3: Boolean,
    fboBroken: Boolean,
    depthTexUnsupported: Boolean,
    allowOffscreenPostProcessing: Boolean,
    pictureInPictureMode: Boolean,
    hasActiveParticles: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    conserveBudget: Boolean,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    thermalPreThrottle: Boolean = false,
): Boolean = isEs3 &&
    !fboBroken &&
    !depthTexUnsupported &&
    allowOffscreenPostProcessing &&
    !pictureInPictureMode &&
    hasActiveParticles &&
    app.linkpoint.viewer.world.shouldEnableParticleSoftDepthFade(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        conserveBudget = conserveBudget,
        hasSceneDepthTexture = true,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        allowOptionalPostFx = allowOptionalPostFx && !thermalPreThrottle,
    ) &&
    isGlesOptionalPostAllowed(
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        allowOptionalPostFx = allowOptionalPostFx,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        thermalPreThrottle = thermalPreThrottle,
    )

/**
 * Pure-Kotlin plan deciding whether to reuse the water refraction depth snapshot or run a
 * depth-only `glBlitFramebuffer` into `refractFbo` for ES 3.0 soft particles.
 */
internal fun resolveGlesParticleDepthPlan(
    isEs3: Boolean,
    allowSoftDepthFade: Boolean,
    hasActiveParticles: Boolean,
    waterDepthCapturedThisFrame: Boolean,
    refractDepthTexReady: Boolean,
): GlesParticleDepthPlan {
    if (!isEs3 || !allowSoftDepthFade || !hasActiveParticles || !refractDepthTexReady) {
        return GlesParticleDepthPlan(
            source = GlesParticleDepthSource.NONE,
            shouldBlitDepthOnly = false,
        )
    }
    if (waterDepthCapturedThisFrame) {
        return GlesParticleDepthPlan(
            source = GlesParticleDepthSource.REUSE_WATER_REFRACTION,
            shouldBlitDepthOnly = false,
        )
    }
    return GlesParticleDepthPlan(
        source = GlesParticleDepthSource.CAPTURE_DEPTH_ONLY,
        shouldBlitDepthOnly = true,
    )
}

const val GLES_GOD_RAYS_MIN_STRENGTH: Float = 0.004f

/**
 * Pure-Kotlin gate deciding whether OpenGL ES screen-space crepuscular god rays may execute
 * for the active viewport pass. Screen-space overlays must be disabled in 360-degree cubemap
 * capture and side-by-side stereo preview passes so mono-projected sun coordinates do not
 * create phantom bursts or binocular mismatch.
 */
fun shouldDrawGlesGodRays(
    allowScreenSpaceOverlays: Boolean,
    showSky: Boolean,
    studioOverride: Boolean,
    showGodRays: Boolean,
    isolatedLocalId: Long?,
    godRaysStrength: Float,
    batterySaverEnabled: Boolean,
    deviceTier: DeviceTier,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    thermalPreThrottle: Boolean = false,
): Boolean = allowScreenSpaceOverlays &&
    showSky &&
    !studioOverride &&
    showGodRays &&
    isolatedLocalId == null &&
    isGlesOptionalPostAllowed(
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        allowOptionalPostFx = allowOptionalPostFx,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        thermalPreThrottle = thermalPreThrottle,
    ) &&
    godRaysStrength > GLES_GOD_RAYS_MIN_STRENGTH

/**
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 depth-occluded god rays may allocate/sample
 * the half-resolution depth snapshot (`refractDepthTex`) for the active frame.
 */
internal fun shouldUseGlesGodRaysDepthOcclusion(
    isEs3: Boolean,
    fboBroken: Boolean,
    depthTexUnsupported: Boolean,
    allowOffscreenPostProcessing: Boolean,
    pictureInPictureMode: Boolean,
    drawGodRays: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    conserveBudget: Boolean,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    thermalPreThrottle: Boolean = false,
): Boolean = shouldUseGlesParticleSoftDepthFade(
    isEs3 = isEs3,
    fboBroken = fboBroken,
    depthTexUnsupported = depthTexUnsupported,
    allowOffscreenPostProcessing = allowOffscreenPostProcessing,
    pictureInPictureMode = pictureInPictureMode,
    hasActiveParticles = drawGodRays,
    deviceTier = deviceTier,
    batterySaverEnabled = batterySaverEnabled,
    conserveBudget = conserveBudget,
    allowOptionalPostFx = allowOptionalPostFx,
    gpuOverloaded = gpuOverloaded,
    thermalThrottling = thermalThrottling,
    thermalPreThrottle = thermalPreThrottle,
)

/**
 * Pure-Kotlin plan deciding whether ES 3.0 god rays should reuse an already-captured depth
 * snapshot (`refractDepthTex` from water refraction or soft particles), blit depth-only once, or
 * fall back to `uUseSceneDepth = 0`.
 */
internal fun resolveGlesGodRaysDepthPlan(
    isEs3: Boolean,
    allowDepthOcclusion: Boolean,
    drawGodRays: Boolean,
    depthSnapshotCapturedThisFrame: Boolean,
    refractDepthTexReady: Boolean,
): GlesParticleDepthPlan = resolveGlesParticleDepthPlan(
    isEs3 = isEs3,
    allowSoftDepthFade = allowDepthOcclusion,
    hasActiveParticles = drawGodRays,
    waterDepthCapturedThisFrame = depthSnapshotCapturedThisFrame,
    refractDepthTexReady = refractDepthTexReady,
)

/**
 * Pure-Kotlin adaptive depth-raymarch tap count for OpenGL ES 3.0 crepuscular god rays,
 * mirroring [FilamentRenderPolicy.resolveGodRaysSampleCount].
 */
internal fun resolveGlesGodRaysSampleCount(
    deviceTier: DeviceTier,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
): Int = FilamentRenderPolicy.resolveGodRaysSampleCount(
    deviceTier = deviceTier,
    thermalPreThrottle = thermalTier == ThermalHeadroomTier.PRE_THROTTLE,
    thermalThrottled = thermalTier == ThermalHeadroomTier.THROTTLED,
    budgetTier = budgetTier.toOffscreenPassBudgetTier(),
)

/**
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 god rays should render into a lazy
 * half-resolution offscreen FBO and composite additively onto `sceneFbo`.
 *
 * Returns `false` on OpenGL ES 2.0, `DeviceTier.CONSTRAINED`, broken/unsupported FBOs,
 * non-offscreen passes, or inactive strength (`<= 0.005f`) so constrained and ES 2.0 devices
 * never allocate extra offscreen targets.
 */
internal fun shouldUseGlesHalfResGodRays(
    isEs3: Boolean,
    activeOffscreen: Boolean,
    fboBroken: Boolean,
    godRaysFboUnsupported: Boolean,
    deviceTier: DeviceTier,
    godRaysStrength: Float,
): Boolean = isEs3 &&
    activeOffscreen &&
    !fboBroken &&
    !godRaysFboUnsupported &&
    deviceTier != DeviceTier.CONSTRAINED &&
    godRaysStrength.isFinite() &&
    godRaysStrength > 0.005f

/**
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 4-array PBR terrain shading (`terrainEs3FragmentShader`)
 * may be used. Disabled on ES 2.0, software renderers, and [DeviceTier.CONSTRAINED] hardware GPUs so
 * constrained devices use the lightweight diffuse non-MRT terrain path matching Filament's `terrain_low`.
 */
internal fun shouldUseGlesEs3TerrainShader(
    isEs3: Boolean,
    allowTerrainPbrArrays: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean = isEs3 && allowTerrainPbrArrays && deviceTier != DeviceTier.CONSTRAINED

/**
 * Pure-Kotlin policy gate deciding whether layered PBR extensions (`KHR_materials_clearcoat` and
 * `KHR_materials_sheen`) are permitted for the active [DeviceTier], power mode,
 * [AdaptiveFrameGovernor.BudgetTier], and thermal state.
 *
 * On [DeviceTier.CONSTRAINED], clearcoat and sheen are stripped from `gles30_low` shaders at
 * compile time and clamped to zero at material resolution and draw submission. On `STANDARD` and
 * `HIGH_END`, clamping clearcoat and sheen uniforms to zero under battery saver,
 * [AdaptiveFrameGovernor.BudgetTier.CONSERVE], or thermal throttling lets full ES 3.0 shaders skip
 * layered PBR branches immediately without recompiling shaders.
 */
internal fun isGlesClearcoatSheenAllowed(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    batterySaverEnabled: Boolean = false,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    thermalThrottling: Boolean = false,
): Boolean = deviceTier != DeviceTier.CONSTRAINED &&
    !batterySaverEnabled &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE &&
    !thermalThrottling

/**
 * Pure-Kotlin draw-submission helper that clamps `uClearCoatParams` and `uSheenParams` to zero
 * whenever [allowClearcoatSheen] is `false`, deduplicates uploads through [drawShadowState], and
 * skips GL uniform writes whenever a uniform location is `-1` (such as on `gles30_low` or ES 2.0).
 */
internal inline fun uploadGlesClearcoatSheenUniforms(
    drawShadowState: GlesDrawShadowState,
    clearCoatLoc: Int,
    sheenLoc: Int,
    clearcoatFactor: Float,
    clearcoatRoughnessFactor: Float,
    sheenColorR: Float,
    sheenColorG: Float,
    sheenColorB: Float,
    sheenRoughnessFactor: Float,
    allowClearcoatSheen: Boolean,
    uploadClearCoat: (loc: Int, factor: Float, roughness: Float) -> Unit,
    uploadSheen: (loc: Int, r: Float, g: Float, b: Float, roughness: Float) -> Unit,
) {
    val effectiveClearcoatFactor = if (allowClearcoatSheen) clearcoatFactor else 0f
    val effectiveClearcoatRoughness = if (allowClearcoatSheen) clearcoatRoughnessFactor else 0f
    if (clearCoatLoc >= 0 &&
        drawShadowState.shouldUploadClearCoatParams(
            clearCoatLoc,
            effectiveClearcoatFactor,
            effectiveClearcoatRoughness,
        )
    ) {
        uploadClearCoat(clearCoatLoc, effectiveClearcoatFactor, effectiveClearcoatRoughness)
    }
    val effectiveSheenR = if (allowClearcoatSheen) sheenColorR else 0f
    val effectiveSheenG = if (allowClearcoatSheen) sheenColorG else 0f
    val effectiveSheenB = if (allowClearcoatSheen) sheenColorB else 0f
    val effectiveSheenRoughness = if (allowClearcoatSheen) sheenRoughnessFactor else 0f
    if (sheenLoc >= 0 &&
        drawShadowState.shouldUploadSheenParams(
            sheenLoc,
            effectiveSheenR,
            effectiveSheenG,
            effectiveSheenB,
            effectiveSheenRoughness,
        )
    ) {
        uploadSheen(sheenLoc, effectiveSheenR, effectiveSheenG, effectiveSheenB, effectiveSheenRoughness)
    }
}

/**
 * Pure-Kotlin policy gate deciding whether ES 3.0 avatar skin subsurface scattering
 * (`uSubsurfaceParams` / `uSubsurfaceColor`) is permitted for the active [DeviceTier], power mode,
 * [AdaptiveFrameGovernor.BudgetTier], and thermal state.
 *
 * Uses [RenderTierPolicy.allowAvatarSkinSubsurface] so [DeviceTier.CONSTRAINED] stays disabled at
 * both compile time (`gles30_low`) and draw submission, while `STANDARD` and `HIGH_END` clamp
 * subsurface uniforms to zero under battery saver, [AdaptiveFrameGovernor.BudgetTier.CONSERVE], or
 * thermal throttling without recompiling shaders.
 */
internal fun isGlesAvatarSkinSubsurfaceAllowed(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    batterySaverEnabled: Boolean = false,
    budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    thermalThrottling: Boolean = false,
): Boolean = RenderTierPolicy.forTier(deviceTier).allowAvatarSkinSubsurface &&
    !batterySaverEnabled &&
    budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE &&
    !thermalThrottling

/**
 * Pure-Kotlin draw-submission helper that uploads per-item subsurface uniforms for both classic/BoM
 * avatar skin (`Materials.DEFAULT_SKIN_SUBSURFACE_*`) and explicit glTF 2.0 PBR
 * `KHR_materials_diffuse_transmission` faces when [allowSubsurface] is `true`, clamps them to zero
 * otherwise (including constrained/throttled policy gates and transparent faces), deduplicates
 * uploads through [drawShadowState], and skips GL uniform writes whenever a uniform location is `-1`.
 */
internal inline fun uploadGlesSubsurfaceUniforms(
    drawShadowState: GlesDrawShadowState,
    subsurfaceParamsLoc: Int,
    subsurfaceColorLoc: Int,
    avatarSkinSubsurface: Boolean,
    pbrDiffuseTransmissionSubsurface: Boolean = false,
    subsurfaceThickness: Float = 0f,
    subsurfacePower: Float = 0f,
    subsurfaceColorR: Float = 0f,
    subsurfaceColorG: Float = 0f,
    subsurfaceColorB: Float = 0f,
    isTransparent: Boolean = false,
    allowSubsurface: Boolean,
    uploadSubsurfaceParams: (loc: Int, thickness: Float, power: Float) -> Unit,
    uploadSubsurfaceColor: (loc: Int, r: Float, g: Float, b: Float) -> Unit,
) {
    val activePbr = allowSubsurface && pbrDiffuseTransmissionSubsurface && !isTransparent
    val activeSkin = allowSubsurface && !activePbr && avatarSkinSubsurface && !isTransparent
    val effectiveThickness =
        when {
            activePbr -> subsurfaceThickness.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            activeSkin -> Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS
            else -> 0f
        }
    val effectivePower =
        when {
            activePbr -> subsurfacePower.takeIf { it.isFinite() }?.coerceAtLeast(0.001f) ?: 0f
            activeSkin -> Materials.DEFAULT_SKIN_SUBSURFACE_POWER
            else -> 0f
        }
    if (subsurfaceParamsLoc >= 0 &&
        drawShadowState.shouldUploadSubsurfaceParams(
            subsurfaceParamsLoc,
            effectiveThickness,
            effectivePower,
        )
    ) {
        uploadSubsurfaceParams(subsurfaceParamsLoc, effectiveThickness, effectivePower)
    }
    val effectiveR =
        when {
            activePbr -> subsurfaceColorR.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            activeSkin -> Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R
            else -> 0f
        }
    val effectiveG =
        when {
            activePbr -> subsurfaceColorG.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            activeSkin -> Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_G
            else -> 0f
        }
    val effectiveB =
        when {
            activePbr -> subsurfaceColorB.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            activeSkin -> Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_B
            else -> 0f
        }
    if (subsurfaceColorLoc >= 0 &&
        drawShadowState.shouldUploadSubsurfaceColor(
            subsurfaceColorLoc,
            effectiveR,
            effectiveG,
            effectiveB,
        )
    ) {
        uploadSubsurfaceColor(subsurfaceColorLoc, effectiveR, effectiveG, effectiveB)
    }
}

/**
 * Backward-compatible avatar-skin-only entry point delegating to [uploadGlesSubsurfaceUniforms].
 */
internal inline fun uploadGlesAvatarSkinSubsurfaceUniforms(
    drawShadowState: GlesDrawShadowState,
    subsurfaceParamsLoc: Int,
    subsurfaceColorLoc: Int,
    avatarSkinSubsurface: Boolean,
    isTransparent: Boolean = false,
    allowAvatarSkinSubsurface: Boolean,
    uploadSubsurfaceParams: (loc: Int, thickness: Float, power: Float) -> Unit,
    uploadSubsurfaceColor: (loc: Int, r: Float, g: Float, b: Float) -> Unit,
) {
    uploadGlesSubsurfaceUniforms(
        drawShadowState = drawShadowState,
        subsurfaceParamsLoc = subsurfaceParamsLoc,
        subsurfaceColorLoc = subsurfaceColorLoc,
        avatarSkinSubsurface = avatarSkinSubsurface,
        pbrDiffuseTransmissionSubsurface = false,
        isTransparent = isTransparent,
        allowSubsurface = allowAvatarSkinSubsurface,
        uploadSubsurfaceParams = uploadSubsurfaceParams,
        uploadSubsurfaceColor = uploadSubsurfaceColor,
    )
}

/**
 * Returns `true` when [item] is an opaque explicit glTF 2.0 PBR face authoring
 * `KHR_materials_transmission` (`transmissionFactor > 0`) that must be separated from the opaque
 * pass so it draws after the half-resolution screen-space refraction snapshot.
 */
internal fun <T> isGlesTransmissiveDrawItem(item: GlesDrawItem<T>): Boolean = !item.isTransparent &&
    !item.isSilhouette &&
    !item.fullbright &&
    item.isPbr &&
    !item.legacySpecularMode &&
    item.transmissionFactor.isFinite() &&
    item.transmissionFactor > 0f

/**
 * Pure-Kotlin frame-pass coordinator for the shared half-resolution pre-water / pre-transmissive
 * refraction snapshot (`GlesPostBloomPass.capturePreWaterSnapshot`).
 *
 * Guarantees at most one `glBlitFramebuffer` snapshot per frame when both water and transmissive
 * PBR faces are present, captures on demand when water is disabled or skipped but transmissive PBR
 * faces are queued, and never captures when [refractionReady] is `false` or during offscreen
 * reflection passes.
 */
internal inline fun ensureGlesRefractionSnapshot(
    alreadyCapturedThisFrame: Boolean,
    refractionReady: Boolean,
    offscreenReflectionPassActive: Boolean = false,
    captureSnapshot: () -> Boolean,
): Boolean {
    if (alreadyCapturedThisFrame) return true
    if (offscreenReflectionPassActive || !refractionReady) return false
    return captureSnapshot()
}

/**
 * Pure-Kotlin helper determining whether a shared pre-water / pre-transmissive refraction snapshot
 * (`GlesPostBloomPass.capturePreWaterSnapshot`) also populated `refractDepthTex` with scene depth.
 *
 * `capturePreWaterSnapshot` blits `GL_DEPTH_BUFFER_BIT` into `refractFbo` only when MSAA is
 * inactive (`!isMsaaActive`) and a refraction depth texture is attached
 * (`waterRefractionDepthTexId != 0`). Offscreen reflection passes and failed captures never
 * populate the main-pass scene depth snapshot.
 */
internal fun isGlesRefractionDepthCaptured(
    refractionCaptured: Boolean,
    waterRefractionDepthTexId: Int,
    isMsaaActive: Boolean,
    offscreenReflectionPassActive: Boolean = false,
): Boolean = refractionCaptured &&
    !offscreenReflectionPassActive &&
    !isMsaaActive &&
    waterRefractionDepthTexId != 0

/**
 * Pure-Kotlin gate for GLES glTF transmission and thickness texture resolution, linear texture
 * fetches, and split transmission-thickness packing.
 */
internal fun isGlesRefractionMapsAllowed(
    pbr: ResolvedPbr?,
    deviceTier: DeviceTier,
    optionalPostAllowed: Boolean,
    waterRefractionReady: Boolean,
): Boolean = pbr != null &&
    !pbr.unlit &&
    pbr.transmissionFactor.isFinite() &&
    pbr.transmissionFactor > 0f &&
    deviceTier != DeviceTier.CONSTRAINED &&
    optionalPostAllowed &&
    waterRefractionReady

internal fun GlesWorldRenderer.isGlesRefractionMapsAllowedForFace(
    pbr: ResolvedPbr?,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
): Boolean {
    val optionalPostAllowed =
        softwareRendererCaps.allowOffscreenPostProcessing &&
            isGlesOptionalPostAllowed(
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = budget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = effectiveThermalThrottling,
            ) &&
            !pictureInPictureMode
    return isGlesRefractionMapsAllowed(
        pbr = pbr,
        deviceTier = deviceTier,
        optionalPostAllowed = optionalPostAllowed,
        waterRefractionReady = postBloomPass?.isWaterRefractionReady == true,
    )
}
