package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.localLightExposureContribution
import app.linkpoint.core.scene.localSceneLuminanceProxy
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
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
): Boolean = FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
    requestedEnabled = requestedEnabled,
    es3Supported = isEs3,
    batterySaverEnabled = batterySaverEnabled,
    thermalThrottling = thermalThrottling,
    capOptionalPostFx = RenderTierPolicy.forTier(deviceTier).capOptionalPostFx,
    allowOptionalPostFx = allowOptionalPostFx && !gpuOverloaded,
)

/**
 * Pure-Kotlin helper updating the shared [BounceLight] controller onto OpenGL ES [Lighting.ambient]
 * on the 500 ms environment sync cadence without altering [AdaptiveExposure].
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
 * Pure-Kotlin frame-cadence helper stepping [AdaptiveExposure] for OpenGL ES from optional local
 * probe band-0 SH, smoothed [localProbeAmbiance], nearby budgeted [activeLights], and the global
 * EEP sky proxy while preserving EEP v2 bounds, Phototools exposure overrides, and controller reset.
 */
internal fun syncGlesAdaptiveExposureFrame(
    lighting: Lighting,
    adaptiveExposure: AdaptiveExposure,
    adaptiveExposureEnabled: Boolean,
    dtSeconds: Float,
    sky: Sky? = null,
    look: CinematicLookSettings = CinematicLookSettings.DEFAULT,
    probeShIrradiance: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    activeLights: List<GlesLightUniform> = emptyList(),
    cameraX: Float = 0f,
    cameraY: Float = 0f,
    cameraZ: Float = 0f,
    cameraForwardX: Float = 1f,
    cameraForwardY: Float = 0f,
    cameraForwardZ: Float = 0f,
): Float {
    val bounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(sky, look)
    if (!adaptiveExposureEnabled) {
        adaptiveExposure.reset()
        return if (bounds.active) {
            bounds.offsetEv.coerceIn(bounds.minEv, bounds.maxEv)
        } else {
            0f
        }
    }
    var localLightsLuminance = 0f
    for (i in 0 until activeLights.size) {
        val light = activeLights[i]
        localLightsLuminance += localLightExposureContribution(
            cameraX = cameraX,
            cameraY = cameraY,
            cameraZ = cameraZ,
            cameraForwardX = cameraForwardX,
            cameraForwardY = cameraForwardY,
            cameraForwardZ = cameraForwardZ,
            lightX = light.x,
            lightY = light.y,
            lightZ = light.z,
            colorR = light.r,
            colorG = light.g,
            colorB = light.b,
            intensity = light.intensity,
            radius = light.radius,
            falloff = light.falloff,
        )
    }
    return adaptiveExposure.update(
        luminanceProxy = localSceneLuminanceProxy(
            ambient = lighting.ambient,
            lightColor = lighting.lightColor,
            probeShIrradiance = probeShIrradiance,
            localProbeAmbiance = localProbeAmbiance,
            localLightsLuminance = localLightsLuminance,
        ),
        dtSeconds = dtSeconds,
        minEv = bounds.minEv,
        maxEv = bounds.maxEv,
        evOffset = bounds.offsetEv,
    )
}

/**
 * Pure-Kotlin helper synchronizing the shared [BounceLight] and [AdaptiveExposure] controllers
 * onto OpenGL ES [Lighting.ambient] and returning the quantized EV offset for [GlesPostBloomPass].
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
    probeShIrradiance: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    activeLights: List<GlesLightUniform> = emptyList(),
    cameraX: Float = 0f,
    cameraY: Float = 0f,
    cameraZ: Float = 0f,
    cameraForwardX: Float = 1f,
    cameraForwardY: Float = 0f,
    cameraForwardZ: Float = 0f,
): Float {
    syncGlesBounceLight(
        lighting = lighting,
        bounceLight = bounceLight,
        bounceLightLevel = bounceLightLevel,
        dtSeconds = dtSeconds,
    )
    return syncGlesAdaptiveExposureFrame(
        lighting = lighting,
        adaptiveExposure = adaptiveExposure,
        adaptiveExposureEnabled = adaptiveExposureEnabled,
        dtSeconds = dtSeconds,
        sky = sky,
        look = look,
        probeShIrradiance = probeShIrradiance,
        localProbeAmbiance = localProbeAmbiance,
        activeLights = activeLights,
        cameraX = cameraX,
        cameraY = cameraY,
        cameraZ = cameraZ,
        cameraForwardX = cameraForwardX,
        cameraForwardY = cameraForwardY,
        cameraForwardZ = cameraForwardZ,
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
): GlesProgram? {
    val visionSphereDepthActive = visionSphereActive && postProcessingSupported && !depthTexUnsupported
    val depthPostActive = (ssaoActive || ssrEnabled) && !depthTexUnsupported
    val exposureActive =
        adaptiveExposureActive || (adaptiveExposureEv.isFinite() && abs(adaptiveExposureEv) > 1e-4f)
    val anyOptionalPostActive =
        allowOptionalPost && (bloomEnabled || gradeActive || toneMapperActive || exposureActive || depthPostActive)
    if (!isEs3 || fboBroken || !postProcessingSupported || !(anyOptionalPostActive || visionSphereDepthActive)) {
        return null
    }
    return lib[GlesShaderProgramId.POST_BLOOM]
}

/**
 * Pure-Kotlin gate deciding whether optional OpenGL ES passes (offscreen bloom, depth of field,
 * sky aurora, god rays, and weather precipitation) may execute on the active power mode,
 * [DeviceTier], governor budget, GPU load state, and thermal headroom state.
 */
internal fun isGlesOptionalPostAllowed(
    batterySaverEnabled: Boolean,
    deviceTier: DeviceTier,
    allowOptionalPostFx: Boolean = true,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean,
): Boolean = !batterySaverEnabled &&
    deviceTier != DeviceTier.CONSTRAINED &&
    allowOptionalPostFx &&
    !gpuOverloaded &&
    !thermalThrottling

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
 * Pure-Kotlin gate deciding whether OpenGL ES 3.0 water refraction (pre-water color and depth
 * snapshot in [GlesPostBloomPass]) may execute on the active context, [DeviceTier],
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
): Boolean = isEs3 &&
    !fboBroken &&
    allowOptionalPost &&
    RenderTierPolicy.forTier(deviceTier).allowWaterRefraction &&
    allowWaterRefractionBudget &&
    showWater &&
    isolatedLocalId == null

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
    ) &&
    isGlesOptionalPostAllowed(
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        allowOptionalPostFx = allowOptionalPostFx,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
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
 * Pure-Kotlin draw-submission helper that uploads Filament-parity default skin subsurface uniforms
 * (`Materials.DEFAULT_SKIN_SUBSURFACE_*`) for eligible opaque/masked skin faces when
 * [allowAvatarSkinSubsurface] is `true`, clamps them to zero otherwise, deduplicates uploads
 * through [drawShadowState], and skips GL uniform writes whenever a uniform location is `-1`.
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
    val active = allowAvatarSkinSubsurface && avatarSkinSubsurface && !isTransparent
    val effectiveThickness = if (active) Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS else 0f
    val effectivePower = if (active) Materials.DEFAULT_SKIN_SUBSURFACE_POWER else 0f
    if (subsurfaceParamsLoc >= 0 &&
        drawShadowState.shouldUploadSubsurfaceParams(
            subsurfaceParamsLoc,
            effectiveThickness,
            effectivePower,
        )
    ) {
        uploadSubsurfaceParams(subsurfaceParamsLoc, effectiveThickness, effectivePower)
    }
    val effectiveR = if (active) Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R else 0f
    val effectiveG = if (active) Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_G else 0f
    val effectiveB = if (active) Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_B else 0f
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
