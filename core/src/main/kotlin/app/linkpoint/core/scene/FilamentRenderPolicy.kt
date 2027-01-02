package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky

/**
 * Pure policy resolvers for Filament-specific post-processing, atmospheric view fog,
 * and reversed-Z sky-dome clipping invariants.
 */
object FilamentRenderPolicy {
    /** Filament baseline aperture (f-stop) when DoF is inactive, matching `Camera.setExposure(1.0f)`. */
    const val DEFAULT_CAMERA_APERTURE_FSTOP: Float = 1.0f

    /** Filament baseline shutter speed (seconds) matching `Camera.setExposure(1.0f)`. */
    const val BASELINE_CAMERA_SHUTTER_SPEED_SECONDS: Float = 1.2f

    /** Filament baseline sensitivity (ISO) at `f/1.0` and `1.2s` giving `exposure = 1.0f`. */
    const val BASELINE_CAMERA_SENSITIVITY_ISO: Float = 100.0f

    /** Filament `Camera.setExposure` valid aperture range (f-stops). */
    const val MIN_CAMERA_APERTURE_FSTOP: Float = 0.5f
    const val MAX_CAMERA_APERTURE_FSTOP: Float = 64.0f

    /** Filament `Camera.setExposure` valid sensitivity range (ISO). */
    const val MIN_CAMERA_SENSITIVITY_ISO: Float = 10.0f
    const val MAX_CAMERA_SENSITIVITY_ISO: Float = 204_800.0f

    /** Minimum sensitivity delta (ISO) before re-issuing `Camera.setExposure`. */
    const val CAMERA_EXPOSURE_SENSITIVITY_EPSILON: Float = 0.05f

    /** Minimum aperture or shutter speed delta before re-issuing `Camera.setExposure`. */
    const val CAMERA_EXPOSURE_APERTURE_EPSILON: Float = 0.001f

    /** Maximum highlight radiance fed into Filament's bloom mip chain to prevent white-oval blowouts. */
    const val MAX_BLOOM_HIGHLIGHT_CLAMP: Float = 4.0f

    /** Upper bound on Filament additive bloom strength so bright skies/faces never veil the viewport. */
    const val MAX_FILAMENT_BLOOM_STRENGTH: Float = 0.28f

    /** Tighter 3-level Gaussian pyramid keeps glow localized on emissive prims instead of filling the screen. */
    const val SAFE_FILAMENT_BLOOM_LEVELS: Int = GLOW_FILAMENT_LEVELS_MIN

    /** Safe clamp bounds for Filament `View.BloomOptions.anamorphism`. */
    const val MIN_BLOOM_ANAMORPHISM: Float = CinematicLook.MIN_BLOOM_ANAMORPHISM
    const val MAX_BLOOM_ANAMORPHISM: Float = CinematicLook.MAX_BLOOM_ANAMORPHISM
    const val DEFAULT_BLOOM_ANAMORPHISM: Float = CinematicLook.DEFAULT_BLOOM_ANAMORPHISM

    /** Conservative cap on additive crepuscular god-ray intensity in Filament so it cannot wash out the screen. */
    const val MAX_FILAMENT_GOD_RAYS_STRENGTH: Float = 0.45f
    const val MIN_GOD_RAYS_SAMPLE_COUNT: Int = 4
    const val MAX_GOD_RAYS_SAMPLE_COUNT: Int = 16
    const val GOD_RAYS_SAMPLES_HIGH: Int = 12
    const val GOD_RAYS_SAMPLES_MEDIUM: Int = 8
    const val GOD_RAYS_SAMPLES_LOW: Int = 6

    /** Standard / thermally-throttled DoF gather ring count (3 rings = 5x5 mobile kernel). */
    const val DOF_STANDARD_RING_COUNT: Int = 3

    /** High-end unthrottled DoF gather ring count (4 rings for smoother bokeh discs). */
    const val DOF_HIGH_END_RING_COUNT: Int = 4

    /** Standard / thermally-throttled DoF maximum Circle of Confusion radius in pixels. */
    const val DOF_STANDARD_MAX_COC_PIXELS: Int = 24

    /** High-end unthrottled DoF maximum Circle of Confusion radius in pixels. */
    const val DOF_HIGH_END_MAX_COC_PIXELS: Int = 32

    /** Safe clamp bounds for Filament `View.VignetteOptions` parameters. */
    const val MIN_VIGNETTE_MID_POINT: Float = 0.0f
    const val MAX_VIGNETTE_MID_POINT: Float = 1.0f
    const val MIN_VIGNETTE_ROUNDNESS: Float = 0.0f
    const val MAX_VIGNETTE_ROUNDNESS: Float = 1.0f
    const val MIN_VIGNETTE_FEATHER: Float = 0.05f
    const val MAX_VIGNETTE_FEATHER: Float = 1.0f
    const val DEFAULT_VIGNETTE_MID_POINT: Float = 0.5f
    const val DEFAULT_VIGNETTE_ROUNDNESS: Float = 0.5f
    const val DEFAULT_VIGNETTE_FEATHER: Float = 0.5f

    /** Filament `Camera` default aperture (f/16). */
    const val DEFAULT_CAMERA_APERTURE: Float = 16f

    /** Filament `Camera` default shutter speed (1/125 s). */
    const val DEFAULT_CAMERA_SHUTTER_SPEED: Float = 1f / 125f

    /** Filament `Camera` default sensor sensitivity (ISO 100). */
    const val DEFAULT_CAMERA_SENSITIVITY: Float = 100f

    /** Filament `Camera` default EV100 exposure settings (`f/16`, `1/125s`, `ISO 100`). */
    val DEFAULT_CAMERA_EXPOSURE: FilamentCameraExposure = FilamentCameraExposure(
        aperture = DEFAULT_CAMERA_APERTURE,
        shutterSpeed = DEFAULT_CAMERA_SHUTTER_SPEED,
        sensitivity = DEFAULT_CAMERA_SENSITIVITY,
    )

    /**
     * Resolve Filament `Camera.setExposure` parameters for a requested Depth of Field [apertureFStop]
     * while preserving Filament's default EV100 (`f/16`, `1/125s`, `ISO 100`).
     *
     * Non-finite inputs fall back to [DEFAULT_CAMERA_APERTURE] (`f/16`), and finite values are
     * clamped to `1.4f..16f` so the compensating shutter speed stays finite and safely inside
     * Filament's supported range.
     */
    fun resolveDofCameraExposure(apertureFStop: Float): FilamentCameraExposure = resolveDofCameraExposureImpl(apertureFStop)

    /**
     * Resolve the unified Filament runtime power-and-load guard policy from Battery Saver,
     * GPU load step-down, thermal throttling / non-normal thermal headroom, and `CONSERVE` budget
     * tier.
     */
    fun resolvePowerLoadPolicy(
        batterySaverEnabled: Boolean = false,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        thermalPreThrottle: Boolean = false,
    ): FilamentPowerLoadPolicy = resolvePowerLoadPolicyImpl(
        batterySaverEnabled = batterySaverEnabled,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
        thermalPreThrottle = thermalPreThrottle,
    )

    /**
     * Resolve the baseline Filament `View.RenderQuality.hdrColorBuffer` precision and
     * `View.Dithering` mode from [deviceTier], [postProcessingSupported], and [reducedQuality]
     * (active Battery Saver, `AndroidGameMode.BATTERY`, thermal throttling, GPU overload, or
     * budget conservation).
     *
     * - When [postProcessingSupported] is `false` (software OpenGL ES), returns
     *   [FilamentQualityLevel.LOW] HDR buffer precision and [FilamentDithering.NONE].
     * - When [deviceTier] is [DeviceTier.CONSTRAINED] or [reducedQuality] is `true`, returns
     *   [FilamentQualityLevel.MEDIUM] (32-bit `R11F_G11F_B10F`) and [FilamentDithering.NONE].
     * - Otherwise returns [FilamentQualityLevel.HIGH] (64-bit `RGBA16F`) and
     *   `RenderTierPolicy.forTier(deviceTier).dithering` ([FilamentDithering.TEMPORAL] on
     *   `STANDARD` and `HIGH_END`).
     */
    fun resolveViewBufferAndDithering(
        deviceTier: DeviceTier,
        postProcessingSupported: Boolean = true,
        reducedQuality: Boolean = false,
    ): FilamentViewBufferDitheringPlan = resolveViewBufferAndDitheringImpl(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        reducedQuality = reducedQuality,
    )

    /**
     * Map a [ToneMapperCurve] to its canonical telemetry label for [RenderPipelineTelemetry].
     *
     * [ToneMapperCurve.NEUTRAL] binds Filament's `ToneMapper.Generic()` HDR curve (`"GENERIC"`),
     * while explicit Phototools selections report `"ACES"`, `"FILMIC"`, `"AGX"`, `"AGX_PUNCHY"`,
     * `"AGX_GOLDEN"`, `"PBR_NEUTRAL"`, or `"LINEAR"`.
     */
    fun toneMappingLabel(toneMapper: ToneMapperCurve): String = toneMappingLabelImpl(toneMapper)

    /** Default SLVP v2 sun illuminance reference in lux (`LLSettingsSky::DEFAULT_SUN_BRIGHTNESS`). */
    const val DEFAULT_SUN_BRIGHTNESS_LUX = Env.DEFAULT_SUN_BRIGHTNESS

    /** Safe photometric multiplier bounds for EEP v2 directional sun scaling relative to base intensity. */
    const val MIN_SUN_BRIGHTNESS_SCALE = 0.0f
    const val MAX_SUN_BRIGHTNESS_SCALE = 8.0f

    /**
     * Resolved continuous EEP v2 camera exposure bounds and EV offset applied via `Camera.setExposure`
     * without triggering 3D `ColorGrading` LUT rebuilds.
     */
    data class EepCameraExposureBounds(
        val active: Boolean,
        val minEv: Float = AdaptiveExposure.MIN_EV,
        val maxEv: Float = AdaptiveExposure.MAX_EV,
        val offsetEv: Float = 0f,
    )

    /**
     * Resolve Filament directional sun light intensity from an EEP [sky], normalized against
     * [DEFAULT_SUN_BRIGHTNESS_LUX] (`130000.0` lux) and [baseSunIntensity], optionally boosted by
     * [lightningBoost]. Preserves [baseSunIntensity] unchanged for EEP v1 skies (`skyVersion < 2`).
     */
    fun resolveSunLightIntensity(
        sky: Sky,
        baseSunIntensity: Float,
        lightningBoost: Float = 0f,
        maxIntensity: Float = 240_000f,
        visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
    ): Float = resolveSunLightIntensityImpl(
        sky = sky,
        baseSunIntensity = baseSunIntensity,
        lightningBoost = lightningBoost,
        maxIntensity = maxIntensity,
        visualComfort = visualComfort,
    )

    /**
     * Resolve sanitized EEP v2 camera exposure bounds (`hdr_min`, `hdr_max`, `hdr_offset`).
     * Returns an inactive default when [sky] is null, v1 (`skyVersion < 2`), or when a user
     * Phototools exposure override is active.
     */
    fun resolveEepCameraExposureBounds(
        sky: Sky?,
        phototoolsExposureOverrideActive: Boolean = false,
    ): EepCameraExposureBounds = resolveEepCameraExposureBoundsImpl(
        sky = sky,
        phototoolsExposureOverrideActive = phototoolsExposureOverrideActive,
    )

    /** Convenience overload deriving Phototools exposure override state from [look]. */
    fun resolveEepCameraExposureBounds(
        sky: Sky?,
        look: CinematicLookSettings,
    ): EepCameraExposureBounds = resolveEepCameraExposureBounds(sky, CinematicLook.hasPhototoolsExposureOverride(look))

    /**
     * Resolve whether dynamic Adaptive Exposure is permitted for the active user preference,
     * backend ES 3.0+ capability, power/thermal guards, [RenderTierPolicy.capOptionalPostFx]
     * ceiling, and adaptive frame governor optional post-FX allowance.
     *
     * Shared across `GraphicsControlCapabilities`, Filament (`WorldRendererEnvironmentDelegate`),
     * and OpenGL ES (`GlesWorldRendererSceneSync`, `GlesWorldRendererFramePass`) so UI controls
     * and both render backends never drift under Battery Saver, thermal throttling, constrained
     * device tiers, ES 2.0-only contexts, or governor pressure.
     */
    fun resolveAdaptiveExposureEnabled(
        requestedEnabled: Boolean = true,
        es3Supported: Boolean = true,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        capOptionalPostFx: Boolean = false,
        allowOptionalPostFx: Boolean = true,
    ): Boolean = resolveAdaptiveExposureEnabledImpl(
        requestedEnabled = requestedEnabled,
        es3Supported = es3Supported,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        capOptionalPostFx = capOptionalPostFx,
        allowOptionalPostFx = allowOptionalPostFx,
    )

    /**
     * Resolve Filament `Camera.setExposure(aperture, shutterSpeed, sensitivity)` parameters for
     * dynamic adaptive exposure and optional EEP v2 exposure bounds without mutating
     * [ResolvedCinematicGrade].
     */
    fun resolveCameraExposure(
        adaptiveExposureEnabled: Boolean,
        adaptiveExposureEv: Float,
        dofEnabled: Boolean = false,
        dofApertureFStop: Float = DEFAULT_CAMERA_APERTURE_FSTOP,
        eepExposureBounds: EepCameraExposureBounds? = null,
    ): FilamentCameraExposurePlan = resolveCameraExposureImpl(
        adaptiveExposureEnabled = adaptiveExposureEnabled,
        adaptiveExposureEv = adaptiveExposureEv,
        dofEnabled = dofEnabled,
        dofApertureFStop = dofApertureFStop,
        eepExposureBounds = eepExposureBounds,
    )

    /**
     * Return `true` when [next] differs from [previous] beyond the camera exposure update epsilon,
     * skipping redundant `Camera.setExposure` JNI calls when adaptive exposure is steady.
     */
    fun shouldUpdateCameraExposure(
        previous: FilamentCameraExposurePlan?,
        next: FilamentCameraExposurePlan,
    ): Boolean = shouldUpdateCameraExposureImpl(previous, next)

    /**
     * Preserve [baseGrade] unchanged for static `ColorGrading` LUT construction.
     */
    fun applyAdaptiveExposure(
        baseGrade: ResolvedCinematicGrade,
        adaptiveExposureEnabled: Boolean,
        adaptiveExposureEv: Float,
    ): ResolvedCinematicGrade = applyAdaptiveExposureImpl(
        baseGrade = baseGrade,
        adaptiveExposureEnabled = adaptiveExposureEnabled,
        adaptiveExposureEv = adaptiveExposureEv,
    )

    /** Maximum Filament `View.BloomOptions.resolution` cap when viewport is large or unspecified. */
    const val MAX_FILAMENT_BLOOM_RESOLUTION: Int = 384

    /**
     * Clamp Filament `View.BloomOptions.resolution` to at most [MAX_FILAMENT_BLOOM_RESOLUTION]
     * (`384`) and strictly below `floor(min(viewportWidth, viewportHeight) * effectiveMinScale)`
     * whenever viewport dimensions are known so bloom never exceeds the post-dynamic-resolution
     * minor viewport axis.
     */
    fun resolveBloomResolution(
        baseResolution: Int,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
        dynamicResolutionActive: Boolean = false,
        dynamicResolutionMinScale: Float = 1.0f,
    ): Int = resolveBloomResolutionImpl(
        baseResolution = baseResolution,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        dynamicResolutionActive = dynamicResolutionActive,
        dynamicResolutionMinScale = dynamicResolutionMinScale,
    )

    /**
     * Resolve safe Filament post-processing and bloom options from viewer glow settings,
     * Aurora frame parameters, live 3D diagnostic overrides, the shared power-and-load policy,
     * and the active tone mapper curve.
     */
    fun resolvePostProcess(
        glowOn: Boolean,
        auroraSettings: AuroraRenderSettings,
        auroraFrame: AuroraAtmosphereFrame?,
        filter: RenderDebugFilter = RenderDebugFilter(),
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        toneMapper: ToneMapperCurve = ToneMapperCurve.NEUTRAL,
        bloomAnamorphism: Float = DEFAULT_BLOOM_ANAMORPHISM,
        bloomLensFlare: Boolean = false,
        visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
        dynamicResolutionActive: Boolean = false,
        dynamicResolutionMinScale: Float = 1.0f,
    ): FilamentPostProcessPlan = resolvePostProcessImpl(
        glowOn = glowOn,
        auroraSettings = auroraSettings,
        auroraFrame = auroraFrame,
        filter = filter,
        powerPolicy = powerPolicy,
        toneMapper = toneMapper,
        bloomAnamorphism = bloomAnamorphism,
        bloomLensFlare = bloomLensFlare,
        visualComfort = visualComfort,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        dynamicResolutionActive = dynamicResolutionActive,
        dynamicResolutionMinScale = dynamicResolutionMinScale,
    )

    /**
     * Resolve Filament 1.81 `View.DepthOfFieldOptions` adapted to [deviceTier], [thermalThrottling],
     * [capOptionalPostFx], and [powerPolicy].
     */
    fun resolveDepthOfField(
        requestedEnabled: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        thermalThrottling: Boolean = false,
        capOptionalPostFx: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        cocScale: Float = 1.0f,
    ): FilamentDepthOfFieldPlan = resolveDepthOfFieldImpl(
        requestedEnabled = requestedEnabled,
        deviceTier = deviceTier,
        thermalThrottling = thermalThrottling,
        capOptionalPostFx = capOptionalPostFx,
        powerPolicy = powerPolicy,
        cocScale = cocScale,
    )

    /**
     * Resolve Filament 1.81 `View.VignetteOptions` with finite clamped [midPoint], [roundness],
     * and [feather] (`>= 0.05f` to prevent hard-edge artifacts) and opaque black border color,
     * gated by [deviceTier], [capOptionalPostFx], and [powerPolicy].
     */
    fun resolveVignette(
        enabled: Boolean,
        midPoint: Float = DEFAULT_VIGNETTE_MID_POINT,
        roundness: Float = DEFAULT_VIGNETTE_ROUNDNESS,
        feather: Float = DEFAULT_VIGNETTE_FEATHER,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        capOptionalPostFx: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    ): FilamentVignettePlan = resolveVignetteImpl(
        enabled = enabled,
        midPoint = midPoint,
        roundness = roundness,
        feather = feather,
        deviceTier = deviceTier,
        capOptionalPostFx = capOptionalPostFx,
        powerPolicy = powerPolicy,
    )

    /**
     * Explicit directional sun angular bulb radius (radians) for Filament PCSS soft shadows.
     */
    const val SUN_SHADOW_BULB_RADIUS_RADIANS: Float = 0.02f
    const val MIN_SAFE_SUN_SHADOW_BULB_RADIUS_RADIANS: Float = 0.004f
    const val MAX_SAFE_SUN_SHADOW_BULB_RADIUS_RADIANS: Float = 0.08f

    /** Safe upper bound on Filament `View.SoftShadowOptions.maxPenumbraRatio` to prevent foliage ghosting. */
    const val MAX_SAFE_PCSS_PENUMBRA_RATIO: Float = 0.5f

    /** Safe upper bound on Filament `View.SoftShadowOptions.maxSearchRadius` for mobile PCSS taps. */
    const val MAX_SAFE_PCSS_SEARCH_RADIUS: Float = 0.05f

    /** Filament `TemporalAntiAliasingOptions.feedback` when rigid-object motion vectors are active. */
    const val DEFAULT_TAA_FEEDBACK_WITH_MOTION_VECTORS: Float = 0.08f

    /** Filament default `TemporalAntiAliasingOptions.feedback` when motion vectors are unavailable. */
    const val DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS: Float = 0.12f

    /** Default Filament `TemporalAntiAliasingOptions.upscaling` factor when TAA upscales dynamic res. */
    const val DEFAULT_TAA_UPSCALING_FACTOR: Float = 1.25f

    /** Neutral `TemporalAntiAliasingOptions.upscaling` factor (TAA upscaling disabled). */
    const val DISABLED_TAA_UPSCALING_FACTOR: Float = 1.0f

    /** Filament 1.81.1 supported `TemporalAntiAliasingOptions.varianceGamma` range (`[0.6, 1.25]`). */
    const val MIN_TAA_VARIANCE_GAMMA: Float = 0.6f
    const val MAX_TAA_VARIANCE_GAMMA: Float = 1.25f

    /** Filament 1.81.1 default `TemporalAntiAliasingOptions.varianceGamma`. */
    const val DEFAULT_TAA_VARIANCE_GAMMA: Float = 0.7f

    /** Calibrated `varianceGamma` when motion vectors are unavailable (tighter to reject ghosting). */
    const val NO_MOTION_VECTORS_TAA_VARIANCE_GAMMA: Float = 0.80f

    /** Calibrated `varianceGamma` for unthrottled `HIGH` (tier 4, no depth disocclusion). */
    const val HIGH_TAA_VARIANCE_GAMMA: Float = 0.90f

    /** Calibrated `varianceGamma` for unthrottled `HIGH_ULTRA` (tier 5, with depth disocclusion). */
    const val HIGH_ULTRA_TAA_VARIANCE_GAMMA: Float = 1.00f

    /** Calibrated `varianceGamma` for unthrottled `ULTRA` (tier 6, with depth disocclusion). */
    const val ULTRA_TAA_VARIANCE_GAMMA: Float = 1.05f

    /** Post-TAA sharpening when TAA runs at native resolution without FSR 1.0 RCAS. */
    const val TAA_NATIVE_SHARPNESS: Float = 0.15f

    /** Post-TAA sharpening when TAA runs with `1.25f` upscaling without FSR 1.0 RCAS. */
    const val TAA_UPSCALING_SHARPNESS: Float = 0.25f

    /** Disabled/fallback Filament `ScreenSpaceReflectionsOptions` ray parameters. */
    const val DEFAULT_SSR_THICKNESS: Float = 0.10f
    const val DEFAULT_SSR_BIAS: Float = 0.01f
    const val DEFAULT_SSR_MAX_DISTANCE: Float = 3.0f
    const val DEFAULT_SSR_STRIDE: Float = 2.0f

    /** Active SSR ray parameters for `ULTRA` (tier `6`). */
    const val ULTRA_SSR_THICKNESS: Float = 0.25f
    const val ULTRA_SSR_BIAS: Float = 0.02f
    const val ULTRA_STANDARD_SSR_MAX_DISTANCE: Float = 24.0f
    const val ULTRA_HIGH_END_SSR_MAX_DISTANCE: Float = 48.0f
    const val ULTRA_STANDARD_SSR_STRIDE: Float = 1.5f
    const val ULTRA_HIGH_END_SSR_STRIDE: Float = 1.0f

    /**
     * Resolve Filament `View.ScreenSpaceReflectionsOptions` ray parameters from the 7-step
     * graphics tier (`0` = Low through `6` = Ultra), [DeviceTier], dynamic sky IBL availability,
     * and active battery/thermal/GPU load throttles.
     */
    fun resolveSsrQuality(
        presetLevel: Int = 0,
        ssrRequested: Boolean = presetLevel >= 4,
        dynamicSkyIbl: Boolean = true,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
        ),
    ): FilamentSsrQualityPlan = resolveSsrQualityImpl(
        ssrRequested = ssrRequested,
        dynamicSkyIbl = dynamicSkyIbl,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
    )

    /**
     * Resolve Filament 1.81.1 `View.TemporalAntiAliasingOptions` quality parameters from
     * explicit TAA enablement, dynamic-resolution / FSR state, motion-vector availability,
     * device tier, and power/thermal throttling guards.
     */
    fun resolveTaaQuality(
        presetLevel: Int = 0,
        taaRequested: Boolean = presetLevel >= 4,
        postProcessingActive: Boolean = true,
        dynamicResolutionActive: Boolean = false,
        fsrUpscalingActive: Boolean = false,
        motionVectorsEnabled: Boolean = true,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
        ),
    ): FilamentTaaQualityPlan = resolveTaaQualityImpl(
        taaRequested = taaRequested,
        postProcessingActive = postProcessingActive,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = fsrUpscalingActive,
        motionVectorsEnabled = motionVectorsEnabled,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
    )

    /**
     * Return `true` only when [next] differs from [previous], preventing redundant
     * `view.temporalAntiAliasingOptions` assignments (and Filament TAA shader recompilations)
     * during unrelated SSAO, SSR, bloom, or color-grading updates.
     */
    fun shouldUpdateTaaOptions(
        previous: FilamentTaaQualityPlan?,
        next: FilamentTaaQualityPlan,
    ): Boolean = previous != next

    /** Resolve the directional sun angular `shadowBulbRadius` (radians). */
    fun resolveSunShadowBulbRadius(): Float = SUN_SHADOW_BULB_RADIUS_RADIANS

    /**
     * Whether Filament's directional sun light should enable `LightManager.ShadowOptions.screenSpaceContactShadows`.
     */
    fun resolveSunContactShadowsEnabled(
        shadowDetail: Int,
        sunShadowsActive: Boolean = sunShadowsEnabled(shadowDetail),
        gpuOverloaded: Boolean = false,
        batterySaver: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Boolean = resolveSunContactShadowsEnabledImpl(
        shadowDetail = shadowDetail,
        sunShadowsActive = sunShadowsActive,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        deviceTier = deviceTier,
    )

    /**
     * Resolve Filament `View.SoftShadowOptions` when `PCSS` is active, or `null` when `PCF` is
     * selected.
     */
    fun resolveSoftShadowOptions(
        presetLevel: Int = 0,
        shadowType: FilamentShadowType,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): FilamentSoftShadowPlan? = resolveSoftShadowOptionsImpl(
        shadowType = shadowType,
        deviceTier = deviceTier,
    )

    /**
     * Resolve Filament 1.81 view-level quality options from explicit feature flags, [deviceTier],
     * and active battery/thermal/GPU load throttles.
     */
    fun resolveViewQuality(
        presetLevel: Int = 0,
        dynamicSkyIbl: Boolean = true,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
        ),
        dynamicResolutionActive: Boolean = false,
        fsrUpscalingActive: Boolean = false,
        motionVectorsSupported: Boolean = true,
        directionalContactShadowsActive: Boolean = presetLevel.coerceIn(0, 6) >= 4,
        softShadowPcssRequested: Boolean = presetLevel.coerceIn(0, 6) >= 5,
    ): FilamentViewQualityPlan = resolveViewQualityImpl(
        presetLevel = presetLevel,
        dynamicSkyIbl = dynamicSkyIbl,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = fsrUpscalingActive,
        motionVectorsSupported = motionVectorsSupported,
        directionalContactShadowsActive = directionalContactShadowsActive,
        softShadowPcssRequested = softShadowPcssRequested,
    )

    /**
     * Resolve whether Filament `View.isScreenSpaceRefractionEnabled` should be enabled for an
     * interactive view under the active post-processing, device-tier, power, thermal, frame-budget,
     * and material-capability envelope.
     */
    fun resolveScreenSpaceRefractionEnabled(
        postProcessingSupported: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        hasRefractiveMaterials: Boolean = true,
    ): Boolean = resolveScreenSpaceRefractionEnabledImpl(
        postProcessingSupported = postProcessingSupported,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
        hasRefractiveMaterials = hasRefractiveMaterials,
    )

    /**
     * Resolve Filament `View.FogOptions`.
     *
     * Always disabled so Filament's built-in Y-up `View.FogOptions` never double-fogs world
     * geometry or washes out high-altitude skyboxes. Above-water Z-up aerial perspective is
     * resolved by [resolveAerialFog] and evaluated in `postLightingColor` (`pbr_aerial_fog.glsl`).
     */
    fun resolveViewFog(
        auroraFrame: AuroraAtmosphereFrame,
        drawDistanceMeters: Float,
        cameraFar: Float,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): FilamentViewFogPlan = resolveViewFogImpl(
        auroraFrame = auroraFrame,
        drawDistanceMeters = drawDistanceMeters,
        cameraFar = cameraFar,
        filter = filter,
    )

    /**
     * Resolve Z-up above-water aerial perspective parameters for Filament lit world materials.
     */
    fun resolveAerialFog(
        auroraFrame: AuroraAtmosphereFrame,
        drawDistanceMeters: Float,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): FilamentAerialFogPlan = resolveAerialFogImpl(
        auroraFrame = auroraFrame,
        drawDistanceMeters = drawDistanceMeters,
        filter = filter,
    )

    /** Effective dynamic resolution enablement combining user graphics setting and diagnostic filter. */
    fun resolveDynamicResolutionEnabled(
        userEnabled: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): Boolean = resolveDynamicResolutionEnabledImpl(userEnabled, filter)

    /** Bounded Filament god-ray strength that respects diagnostic isolation and avoids white-oval washout. */
    fun resolveGodRaysStrength(
        rawStrength: Float,
        showSky: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
        capOptionalPostFx: Boolean = false,
    ): Float = resolveGodRaysStrengthImpl(
        rawStrength = rawStrength,
        showSky = showSky,
        filter = filter,
        capOptionalPostFx = capOptionalPostFx,
    )

    /**
     * Adaptive depth-raymarch tap count for crepuscular god rays scaled by [DeviceTier], thermal
     * pressure (`PRE_THROTTLE` / `THROTTLED`), and [OffscreenPassBudgetTier]:
     * - `12` taps on `HIGH_END` under normal thermal headroom and `FULL` budget;
     * - `8` taps on `STANDARD`, `PRE_THROTTLE`, or `BALANCED` budget;
     * - `6` taps under `THROTTLED`, `CONSERVE`, or `CONSTRAINED`.
     */
    fun resolveGodRaysSampleCount(
        deviceTier: DeviceTier,
        thermalPreThrottle: Boolean = false,
        thermalThrottled: Boolean = false,
        budgetTier: OffscreenPassBudgetTier = OffscreenPassBudgetTier.FULL,
    ): Int = resolveGodRaysSampleCountImpl(
        deviceTier = deviceTier,
        thermalPreThrottle = thermalPreThrottle,
        thermalThrottled = thermalThrottled,
        budgetTier = budgetTier,
    )

    /** Bounded Filament sky-aurora strength respecting live diagnostic toggles. */
    fun resolveSkyAuroraStrength(
        rawStrength: Float,
        showSky: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
        capOptionalPostFx: Boolean = false,
    ): Float = resolveSkyAuroraStrengthImpl(
        rawStrength = rawStrength,
        showSky = showSky,
        filter = filter,
        capOptionalPostFx = capOptionalPostFx,
    )

    // --- Render Priority & Dome Depth Shell Hierarchy (Filament priority 0..7) ---

    /** Opaque sky dome draws last in opaque pass after [PRIORITY_OPAQUE_WORLD] for early-Z rejection (depthWrite off, depthCulling on). */
    const val PRIORITY_SKY: Int = 7

    /** Additive stars & sky aurora curtains draw first in transparent pass, behind clouds. */
    const val PRIORITY_STARS_AND_AURORA: Int = 1

    /** Overhead Z-up cloud layer draws over stars/aurora and behind water/prims. */
    const val PRIORITY_CLOUDS: Int = 2

    /** Default opaque terrain, prims, and avatars. */
    const val PRIORITY_OPAQUE_WORLD: Int = 4

    /** Region water surface, underwater surface, and custom water prims/walls. */
    const val PRIORITY_WATER: Int = 5

    /** Alpha-blended prims and camera-facing particles draw cleanly over water. */
    const val PRIORITY_TRANSPARENT_AND_PARTICLES: Int = 6

    /** Crepuscular god-ray shafts draw last in transparent pass while depth-occluded by world geometry. */
    const val PRIORITY_GOD_RAYS: Int = 7

    /** World-domain sky dome radii (all strictly inside CAMERA_FAR = 1100m and beyond MAX_DRAW_DISTANCE = 512m). */
    const val SKY_DOME_RADIUS_METERS: Float = 1060f
    const val STARS_AURORA_DOME_RADIUS_METERS: Float = 1050f
    const val CLOUDS_DOME_RADIUS_METERS: Float = 1040f
    const val GOD_RAYS_DOME_RADIUS_METERS: Float = 1030f

    // --- Offscreen Refraction Pass Gating ---

    /** Maximum altitude above region water before refraction pass skips when looking level/up with no water prims. */
    const val REFRACTION_LOOK_UP_ALTITUDE_METERS: Float = 64f

    /** Absolute altitude above region water where ocean refraction detail is negligible (skyboxes/platforms). */
    const val REFRACTION_MAX_ALTITUDE_METERS: Float = 180f

    /**
     * Decide whether Filament should execute the expensive offscreen behind-water [RefractionPass]
     * on the current frame.
     */
    fun shouldRunRefractionPass(
        showWater: Boolean,
        isolatedObject: Boolean,
        isUnderwater: Boolean,
        hasWaterPrims: Boolean,
        cameraZ: Float,
        regionWaterHeight: Float,
        cameraForwardZ: Float,
        shadowDetail: Int,
        batterySaver: Boolean,
        gpuOverloaded: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded,
        ),
    ): Boolean = shouldRunRefractionPassImpl(
        showWater = showWater,
        isolatedObject = isolatedObject,
        isUnderwater = isUnderwater,
        hasWaterPrims = hasWaterPrims,
        cameraZ = cameraZ,
        regionWaterHeight = regionWaterHeight,
        cameraForwardZ = cameraForwardZ,
        shadowDetail = shadowDetail,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
    )

    /**
     * Decide whether inactive offscreen [RefractionPass] targets should be released to reclaim VRAM.
     */
    fun shouldReleaseRefractionTarget(
        shadowDetail: Int,
        powerPolicy: FilamentPowerLoadPolicy,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Boolean = shouldReleaseRefractionTargetImpl(
        shadowDetail = shadowDetail,
        powerPolicy = powerPolicy,
        deviceTier = deviceTier,
    )

    // --- Stereoscopic Preview Gating ---

    /**
     * Decide whether dual-eye stereoscopic preview is permitted on the current frame.
     */
    fun shouldAllowStereoPreview(
        stereoPreviewEnabled: Boolean,
        viewportWidth: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
    ): Boolean = shouldAllowStereoPreviewImpl(
        stereoPreviewEnabled = stereoPreviewEnabled,
        viewportWidth = viewportWidth,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        thermalThrottling = thermalThrottling,
        conserveMode = conserveMode,
    )

    // --- Offscreen Refraction Pass Adaptive Cadence & Camera-Delta Throttling ---

    /** Minimum eye translation (meters) before a stationary camera triggers a refraction redraw. */
    const val REFRACTION_CAMERA_POS_EPSILON_METERS: Float = 0.08f

    /** Minimum forward-direction delta (`1 - dot`) before a stationary camera triggers a refraction redraw. */
    const val REFRACTION_CAMERA_DIR_EPSILON: Float = 0.0004f

    /** Large camera jump (meters) that bypasses cadence throttling to avoid visible refraction lag. */
    const val REFRACTION_CAMERA_SNAP_METERS: Float = 2.0f

    /** Large camera rotation (`1 - dot`, ~18 deg) that bypasses cadence throttling. */
    const val REFRACTION_CAMERA_SNAP_DIR_DELTA: Float = 0.05f

    /** Offscreen refraction redraw cadence during steady camera motion (every 2nd frame = 50% draw reduction). */
    const val REFRACTION_STEADY_CADENCE_FRAMES: Int = 2

    /** Reduced offscreen refraction redraw cadence under moderate load (every 3rd frame). */
    const val REFRACTION_MODERATE_LOAD_CADENCE_FRAMES: Int = 3

    /** Maximum frames to hold a cached refraction target before refreshing animated behind-water content. */
    const val REFRACTION_MAX_STALE_FRAMES: Int = 12

    /**
     * Decide whether to re-render the offscreen [RefractionPass] on the current frame when
     * refraction is enabled and water is visible.
     */
    fun shouldRedrawRefractionPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousPose: CameraPose?,
        currentPose: CameraPose,
        moderateLoad: Boolean,
        waterVisibilityChanged: Boolean = false,
    ): Boolean = shouldRedrawRefractionPassImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousPose = previousPose,
        currentPose = currentPose,
        moderateLoad = moderateLoad,
        waterVisibilityChanged = waterVisibilityChanged,
    )

    // --- Offscreen Scene Depth Pass Adaptive Cadence & Camera-Delta Throttling ---

    /** Minimum eye translation (meters) before a stationary camera triggers a scene-depth redraw. */
    const val SCENE_DEPTH_CAMERA_POS_EPSILON_METERS: Float = REFRACTION_CAMERA_POS_EPSILON_METERS

    /** Minimum forward-direction delta (`1 - dot`) before a stationary camera triggers a scene-depth redraw. */
    const val SCENE_DEPTH_CAMERA_DIR_EPSILON: Float = REFRACTION_CAMERA_DIR_EPSILON

    /** Large camera jump (meters) that bypasses cadence throttling to avoid visible soft-particle depth lag. */
    const val SCENE_DEPTH_CAMERA_SNAP_METERS: Float = REFRACTION_CAMERA_SNAP_METERS

    /** Large camera rotation (`1 - dot`, ~18 deg) that bypasses cadence throttling. */
    const val SCENE_DEPTH_CAMERA_SNAP_DIR_DELTA: Float = REFRACTION_CAMERA_SNAP_DIR_DELTA

    /** Offscreen scene-depth redraw cadence during steady camera motion (every 2nd frame = 50% draw reduction). */
    const val SCENE_DEPTH_STEADY_CADENCE_FRAMES: Int = 2

    /** Reduced offscreen scene-depth redraw cadence under moderate load (every 3rd frame). */
    const val SCENE_DEPTH_MODERATE_LOAD_CADENCE_FRAMES: Int = 3

    /** Maximum frames to hold a cached scene-depth target before refreshing moving opaque geometry. */
    const val SCENE_DEPTH_MAX_STALE_FRAMES: Int = 12

    /**
     * Decide whether to re-render the offscreen `SceneDepthPass` on the current frame.
     */
    fun shouldRedrawSceneDepthPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousPose: CameraPose?,
        currentPose: CameraPose,
        moderateLoad: Boolean,
    ): Boolean = shouldRedrawSceneDepthPassImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousPose = previousPose,
        currentPose = currentPose,
        moderateLoad = moderateLoad,
    )

    /**
     * A cached depth sample cannot be used after a camera snap, changed FOV, or meaningful
     * roll even if the optional pass is deferred by the offscreen budget.
     */
    fun isParticleDepthPoseCompatible(previousPose: CameraPose?, currentPose: CameraPose): Boolean = isParticleDepthPoseCompatibleImpl(previousPose, currentPose)

    /** Minimum projector origin translation (meters) before triggering a projector shadow redraw. */
    const val PROJECTOR_SHADOW_POS_EPSILON_METERS: Float = 0.01f

    /** Minimum projector axis/up direction delta (`1 - dot`) before triggering a projector shadow redraw. */
    const val PROJECTOR_SHADOW_DIR_EPSILON: Float = 0.0001f

    /** Minimum projector frustum scalar delta (`tanHalfFov`, `aspect`, `near`, `far`) before triggering a shadow redraw. */
    const val PROJECTOR_SHADOW_FRUSTUM_EPSILON: Float = 1e-4f

    /** Offscreen projector shadow redraw cadence during in-cone motion (every 3 frames). */
    const val PROJECTOR_SHADOW_MOTION_CADENCE_FRAMES: Int = 3

    /** Reduced offscreen projector shadow redraw cadence under moderate load (every 6 frames). */
    const val PROJECTOR_SHADOW_MODERATE_LOAD_CADENCE_FRAMES: Int = 6

    /** Maximum frames to hold a cached projector shadow map before refreshing for subtle dynamic content. */
    const val PROJECTOR_SHADOW_MAX_STALE_FRAMES: Int = 30

    /**
     * Test whether [current] differs from [previous] in any field that alters the projector's
     * light-space depth frustum.
     */
    fun hasProjectorShadowPoseChanged(previous: SpotProjector, current: SpotProjector): Boolean = hasProjectorShadowPoseChangedImpl(previous, current)

    /**
     * Decide whether to re-render the offscreen `ProjectorShadowPass` on the current frame.
     */
    fun shouldRedrawProjectorShadowPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousProjector: SpotProjector?,
        currentProjector: SpotProjector,
        structuralVersionChanged: Boolean,
        hasSceneMotion: Boolean,
        avatarMoved: Boolean,
        moderateLoad: Boolean = false,
        maxStaleFrames: Int = PROJECTOR_SHADOW_MAX_STALE_FRAMES,
    ): Boolean = shouldRedrawProjectorShadowPassSingleImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousProjector = previousProjector,
        currentProjector = currentProjector,
        structuralVersionChanged = structuralVersionChanged,
        hasSceneMotion = hasSceneMotion,
        avatarMoved = avatarMoved,
        moderateLoad = moderateLoad,
        maxStaleFrames = maxStaleFrames,
    )

    /**
     * Multi-projector variant of [shouldRedrawProjectorShadowPass] supporting up to
     * [MAX_SPOT_SHADOWS] simultaneous bound projectors in a shared shadow atlas.
     */
    fun shouldRedrawProjectorShadowPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousProjectors: List<SpotProjector>,
        currentProjectors: List<SpotProjector>,
        structuralVersionChanged: Boolean,
        hasSceneMotion: Boolean,
        avatarMoved: Boolean,
        moderateLoad: Boolean = false,
        maxStaleFrames: Int = PROJECTOR_SHADOW_MAX_STALE_FRAMES,
    ): Boolean = shouldRedrawProjectorShadowPassMultiImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousProjectors = previousProjectors,
        currentProjectors = currentProjectors,
        structuralVersionChanged = structuralVersionChanged,
        hasSceneMotion = hasSceneMotion,
        avatarMoved = avatarMoved,
        moderateLoad = moderateLoad,
        maxStaleFrames = maxStaleFrames,
    )

    // --- Amortized Local Reflection Probe Cubemap Capture & Planar Mirror Pass Gating ---

    /** Dynamic local reflection probe face recapture cadence under normal load (1 face every 2 frames). */
    const val LOCAL_PROBE_DYNAMIC_FACE_CADENCE_NORMAL_FRAMES: Int = 2

    /** Dynamic local reflection probe face recapture cadence under moderate load (1 face every 4 frames). */
    const val LOCAL_PROBE_DYNAMIC_FACE_CADENCE_MODERATE_FRAMES: Int = 4

    /** Minimum eye translation (meters) before a stationary camera triggers a planar mirror redraw. */
    const val PLANAR_MIRROR_CAMERA_POS_EPSILON_METERS: Float = 0.04f

    /** Minimum forward-direction delta (`1 - dot`) before a stationary camera triggers a mirror redraw. */
    const val PLANAR_MIRROR_CAMERA_DIR_EPSILON: Float = 0.0002f

    /** Large camera jump (meters) that bypasses mirror cadence throttling. */
    const val PLANAR_MIRROR_CAMERA_SNAP_METERS: Float = 1.5f

    /** Large camera rotation (`1 - dot`) that bypasses mirror cadence throttling. */
    const val PLANAR_MIRROR_CAMERA_SNAP_DIR_DELTA: Float = 0.04f

    /** Planar mirror redraw cadence during steady camera motion (every frame under FULL budget). */
    const val PLANAR_MIRROR_STEADY_CADENCE_FRAMES: Int = 1

    /** Reduced planar mirror redraw cadence under moderate load (every 2nd frame). */
    const val PLANAR_MIRROR_MODERATE_LOAD_CADENCE_FRAMES: Int = 2

    /** Maximum frames to hold a cached planar mirror target while stationary before refreshing animated content. */
    const val PLANAR_MIRROR_MAX_STALE_FRAMES: Int = 15

    /** Minimum camera elevation above `waterHeight` (meters) required to run the planar water reflection pass. */
    const val WATER_PLANAR_REFLECTION_MIN_CAMERA_CLEARANCE_METERS: Float = 0.05f

    /** Minimum water-height change (meters) that triggers an immediate planar water reflection redraw. */
    const val WATER_PLANAR_REFLECTION_WATER_HEIGHT_EPSILON_METERS: Float = 0.01f

    /** Minimum eye translation (meters) before a stationary camera triggers a planar water reflection redraw. */
    const val WATER_PLANAR_REFLECTION_CAMERA_POS_EPSILON_METERS: Float = 0.04f

    /** Minimum forward-direction delta (`1 - dot`) before a stationary camera triggers a water reflection redraw. */
    const val WATER_PLANAR_REFLECTION_CAMERA_DIR_EPSILON: Float = 0.0002f

    /** Large camera jump (meters) that bypasses water planar reflection cadence throttling. */
    const val WATER_PLANAR_REFLECTION_CAMERA_SNAP_METERS: Float = 1.5f

    /** Large camera rotation (`1 - dot`) that bypasses water planar reflection cadence throttling. */
    const val WATER_PLANAR_REFLECTION_CAMERA_SNAP_DIR_DELTA: Float = 0.04f

    /** Water planar reflection redraw cadence during steady camera motion (every frame under FULL budget). */
    const val WATER_PLANAR_REFLECTION_STEADY_CADENCE_FRAMES: Int = 1

    /** Reduced water planar reflection redraw cadence under moderate load (every 2nd frame). */
    const val WATER_PLANAR_REFLECTION_MODERATE_LOAD_CADENCE_FRAMES: Int = 2

    /** Maximum frames to hold a cached water planar reflection target while stationary before refreshing animated content. */
    const val WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES: Int = 15

    /**
     * Face-capture cadence (frames between consecutive faces) for ongoing refreshes of a
     * dynamic (`probe.isDynamic == true`) local reflection probe.
     */
    fun localProbeDynamicFaceCadenceFrames(moderateLoad: Boolean): Int = localProbeDynamicFaceCadenceFramesImpl(moderateLoad)

    /** Resolved local reflection probe cubemap resolution, mip count, and 2x2 SH readback mip level. */
    data class LocalProbeResolutionSpec(
        val size: Int,
        val mipLevels: Int,
    ) {
        /** Mip level whose face dimensions are 2x2 texels (`mipLevels - 2`: 64->5, 128->6, 256->7). */
        val shReadbackMipLevel: Int
            get() = (mipLevels - 2).coerceAtLeast(0)
    }

    const val LOCAL_PROBE_SIZE_LOW: Int = 64
    const val LOCAL_PROBE_LEVELS_LOW: Int = 7
    const val LOCAL_PROBE_SIZE_STANDARD: Int = 128
    const val LOCAL_PROBE_LEVELS_STANDARD: Int = 8
    const val LOCAL_PROBE_SIZE_HIGH: Int = 256
    const val LOCAL_PROBE_LEVELS_HIGH: Int = 9

    /**
     * Resolve the target local reflection probe cubemap resolution and mip count from [deviceTier],
     * [effectsBudgetTier], [powerPolicy], and [moderateLoad].
     */
    fun resolveLocalProbeResolution(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        presetLevel: Int = 2,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        moderateLoad: Boolean = false,
        effectsBudgetTier: EffectsQualityTier = EffectsQualityTier.DEFAULT,
    ): LocalProbeResolutionSpec = resolveLocalProbeResolutionImpl(
        deviceTier = deviceTier,
        effectsBudgetTier = effectsBudgetTier,
        powerPolicy = powerPolicy,
        moderateLoad = moderateLoad,
    )

    /**
     * Decide whether amortized local reflection probe cubemap capture should run on the current frame.
     */
    fun shouldRunLocalProbeCapture(
        dynamicSkyIbl: Boolean,
        isolatedObject: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowLocalProbeCapture: Boolean = true,
    ): Boolean = shouldRunLocalProbeCaptureImpl(
        dynamicSkyIbl = dynamicSkyIbl,
        isolatedObject = isolatedObject,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowLocalProbeCapture = allowLocalProbeCapture,
    )

    /**
     * Decide whether inactive local reflection probe offscreen cubemap targets should be released
     * to reclaim VRAM.
     */
    fun shouldReleaseLocalProbeTargets(
        dynamicSkyIbl: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowLocalProbeCapture: Boolean = true,
    ): Boolean = shouldReleaseLocalProbeTargetsImpl(
        dynamicSkyIbl = dynamicSkyIbl,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowLocalProbeCapture = allowLocalProbeCapture,
    )

    /**
     * Decide whether the dedicated offscreen `PlanarMirrorPass` should run on the current frame.
     */
    fun shouldRunPlanarMirrorPass(
        isolatedObject: Boolean = false,
        shadowDetail: Int = 2,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowPlanarMirrors: Boolean = true,
    ): Boolean = shouldRunPlanarMirrorPassImpl(
        isolatedObject = isolatedObject,
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowPlanarMirrors = allowPlanarMirrors,
    )

    /**
     * Decide whether inactive offscreen `PlanarMirrorPass` targets should be released to reclaim VRAM.
     */
    fun shouldReleasePlanarMirrorTarget(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowPlanarMirrors: Boolean = true,
    ): Boolean = shouldReleasePlanarMirrorTargetImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowPlanarMirrors = allowPlanarMirrors,
    )

    /**
     * Decide whether to re-render the offscreen `PlanarMirrorPass` on the current frame or reuse
     * the previously rendered reflection texture.
     */
    fun shouldRedrawPlanarMirrorPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousMirrorLocalId: Long?,
        currentMirrorLocalId: Long,
        previousPose: CameraPose?,
        currentPose: CameraPose,
        structuralVersionChanged: Boolean = false,
        moderateLoad: Boolean = false,
    ): Boolean = shouldRedrawPlanarMirrorPassImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousMirrorLocalId = previousMirrorLocalId,
        currentMirrorLocalId = currentMirrorLocalId,
        previousPose = previousPose,
        currentPose = currentPose,
        structuralVersionChanged = structuralVersionChanged,
        moderateLoad = moderateLoad,
    )

    /**
     * Decide whether the dedicated offscreen `WaterPlanarReflectionPass` should run on the current
     * frame for region water (`z = waterHeight`).
     */
    fun shouldRunWaterPlanarReflectionPass(
        showWater: Boolean = true,
        isolatedObject: Boolean = false,
        pictureInPictureMode: Boolean = false,
        cameraZ: Float,
        waterHeight: Float,
        shadowDetail: Int = 2,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowWaterPlanarReflection: Boolean = true,
        minClearanceMeters: Float = WATER_PLANAR_REFLECTION_MIN_CAMERA_CLEARANCE_METERS,
    ): Boolean = shouldRunWaterPlanarReflectionPassImpl(
        showWater = showWater,
        isolatedObject = isolatedObject,
        pictureInPictureMode = pictureInPictureMode,
        cameraZ = cameraZ,
        waterHeight = waterHeight,
        shadowDetail = shadowDetail,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowWaterPlanarReflection = allowWaterPlanarReflection,
        minClearanceMeters = minClearanceMeters,
    )

    /**
     * Decide whether inactive offscreen `WaterPlanarReflectionPass` targets should be released to
     * reclaim VRAM.
     */
    fun shouldReleaseWaterPlanarReflectionTarget(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        allowWaterPlanarReflection: Boolean = true,
        pictureInPictureMode: Boolean = false,
    ): Boolean = shouldReleaseWaterPlanarReflectionTargetImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        powerPolicy = powerPolicy,
        allowWaterPlanarReflection = allowWaterPlanarReflection,
        pictureInPictureMode = pictureInPictureMode,
    )

    /**
     * Decide whether to re-render the offscreen `WaterPlanarReflectionPass` on the current frame or
     * reuse the previously rendered reflection texture.
     */
    fun shouldRedrawWaterPlanarReflectionPass(
        hasValidTarget: Boolean,
        wasActivePreviousFrame: Boolean,
        framesSinceLastRedraw: Int,
        previousWaterHeight: Float,
        currentWaterHeight: Float,
        previousPose: CameraPose?,
        currentPose: CameraPose,
        structuralVersionChanged: Boolean = false,
        moderateLoad: Boolean = false,
    ): Boolean = shouldRedrawWaterPlanarReflectionPassImpl(
        hasValidTarget = hasValidTarget,
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw,
        previousWaterHeight = previousWaterHeight,
        currentWaterHeight = currentWaterHeight,
        previousPose = previousPose,
        currentPose = currentPose,
        structuralVersionChanged = structuralVersionChanged,
        moderateLoad = moderateLoad,
    )

    /** Half-thickness (meters) of the region-water slab tested against the camera frustum. */
    const val REGION_WATER_SLAB_HALF_Z_METERS: Float = 0.5f

    /** Margin above [waterHeight] within which water is always treated as visible to avoid underwater/surface flicker. */
    const val WATER_SURFACE_GUARD_METERS: Float = 1.0f

    /**
     * Test whether the camera-centered region-water slab at [waterHeight] or any active custom
     * water prim AABB in [waterPrimBounds] intersects the perspective view frustum clamped to
     * [drawDistanceMeters].
     */
    fun isWaterVisibleInFrustum(
        pose: CameraPose,
        aspect: Float,
        fovDegrees: Float,
        drawDistanceMeters: Float,
        waterHeight: Float,
        waterPrimBounds: List<WaterAabb> = emptyList(),
        eyeInsideWaterPrim: Boolean = false,
        near: Float = 0.1f,
    ): Boolean = isWaterVisibleInFrustumImpl(
        pose = pose,
        aspect = aspect,
        fovDegrees = fovDegrees,
        drawDistanceMeters = drawDistanceMeters,
        waterHeight = waterHeight,
        waterPrimBounds = waterPrimBounds,
        eyeInsideWaterPrim = eyeInsideWaterPrim,
        near = near,
    )

    // --- Tiered CSM Shadow Cascades & Adaptive Load Shedding ---

    /**
     * Resolve Filament directional sun shadow cascade count from graphics preset detail and live load.
     */
    fun resolveSunCascadeCount(
        shadowDetail: Int,
        gpuOverloaded: Boolean = false,
        batterySaver: Boolean = false,
        cascadeReduction: Int = 0,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int = resolveSunCascadeCountImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    )

    /**
     * Maximum square shadow-map resolution under current quality and load conditions.
     */
    fun resolveShadowMapMaxSize(
        shadowDetail: Int,
        gpuOverloaded: Boolean = false,
        batterySaver: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int = resolveShadowMapMaxSizeImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        deviceTier = deviceTier,
    )

    /**
     * Returns whether water surfaces (region water and Killer Frost water prims) should switch to
     * the directional shadow-receiving `water_lit.mat` material and enable `receiveShadows(true)`.
     */
    fun shouldUseLitWaterShadows(
        sunShadowsActive: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
        ),
    ): Boolean = shouldUseLitWaterShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = powerPolicy,
    )

    /**
     * Convenience overload resolving directional sun shadow activity from [shadowDetail] and live
     * load guards before applying [shouldUseLitWaterShadows].
     */
    fun shouldUseLitWaterShadows(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        cascadeReduction: Int = 0,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded || cascadeReduction > 0,
        ),
    ): Boolean = shouldUseLitWaterShadowsFromDetailImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        cascadeReduction = cascadeReduction,
        powerPolicy = powerPolicy,
    )

    /**
     * Returns whether offscreen `LocalProbeCapturePass` cubemap captures should enable PCF
     * directional sun shadows.
     */
    fun shouldUseLocalProbeShadows(
        sunShadowsActive: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
        ),
    ): Boolean = shouldUseLocalProbeShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = powerPolicy,
    )

    /**
     * Convenience overload resolving directional sun shadow activity from [shadowDetail] and live
     * load guards before applying [shouldUseLocalProbeShadows].
     */
    fun shouldUseLocalProbeShadows(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        cascadeReduction: Int = 0,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded || cascadeReduction > 0,
        ),
    ): Boolean = shouldUseLocalProbeShadowsFromDetailImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        cascadeReduction = cascadeReduction,
        powerPolicy = powerPolicy,
    )

    /**
     * Returns whether offscreen `PlanarMirrorPass` reflections should enable PCF directional sun
     * shadows so indoor mirrors (`materials/prim_mirror.mat`) match the shadowed main view.
     */
    fun shouldUsePlanarMirrorShadows(
        sunShadowsActive: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
        ),
    ): Boolean = shouldUsePlanarMirrorShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = powerPolicy,
    )

    /**
     * Convenience overload resolving directional sun shadow activity from [shadowDetail] and live
     * load guards before applying [shouldUsePlanarMirrorShadows].
     */
    fun shouldUsePlanarMirrorShadows(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        cascadeReduction: Int = 0,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded || cascadeReduction > 0,
        ),
    ): Boolean = shouldUsePlanarMirrorShadowsFromDetailImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        cascadeReduction = cascadeReduction,
        powerPolicy = powerPolicy,
    )

    /**
     * Returns whether offscreen `WaterPlanarReflectionPass` reflections should enable PCF
     * directional sun shadows so region water reflections match shadowed world geometry.
     */
    fun shouldUseWaterPlanarReflectionShadows(
        sunShadowsActive: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
        ),
    ): Boolean = shouldUseWaterPlanarReflectionShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = powerPolicy,
    )

    /**
     * Convenience overload resolving directional sun shadow activity from [shadowDetail] and live
     * load guards before applying [shouldUseWaterPlanarReflectionShadows].
     */
    fun shouldUseWaterPlanarReflectionShadows(
        shadowDetail: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        cascadeReduction: Int = 0,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(
            batterySaverEnabled = batterySaver,
            gpuOverloaded = gpuOverloaded || cascadeReduction > 0,
        ),
    ): Boolean = shouldUseWaterPlanarReflectionShadowsFromDetailImpl(
        shadowDetail = shadowDetail,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        gpuOverloaded = gpuOverloaded,
        cascadeReduction = cascadeReduction,
        powerPolicy = powerPolicy,
    )

    /** Filament's `LightManager.ShadowOptions.setCascadeSplitPositions` always reads 3 floats (`float[3]`). */
    const val FILAMENT_CASCADE_SPLIT_ARRAY_LENGTH: Int = 3

    /**
     * Build the fixed 3-element `cascadeSplitPositions` array required by Filament 1.81's
     * `LightManager.ShadowOptions.setCascadeSplitPositions(float[3])`.
     */
    fun selectCascadeSplitPositions(fullFourCascadeSplits: FloatArray, cascades: Int): FloatArray = selectCascadeSplitPositionsImpl(fullFourCascadeSplits, cascades)

    // --- Scene Sync Burst Throttling ---

    const val MIN_SCENE_SYNC_INTERVAL_MS: Long = 80L
    const val OVERLOADED_SCENE_SYNC_INTERVAL_MS: Long = 180L
    const val PERIODIC_SCENE_SYNC_INTERVAL_MS: Long = 250L

    /**
     * Gate heavy full-scene synchronization (`syncObjects`) during continuous server object bursts.
     */
    fun shouldRunSceneSync(
        nowMs: Long,
        lastSyncMs: Long,
        sceneVersionChanged: Boolean,
        forceSync: Boolean,
        gpuOverloaded: Boolean,
        batterySaver: Boolean,
    ): Boolean = shouldRunSceneSyncImpl(
        nowMs = nowMs,
        lastSyncMs = lastSyncMs,
        sceneVersionChanged = sceneVersionChanged,
        forceSync = forceSync,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
    )

    // --- Particle Texture Readiness, Scale Clamping & Near-Camera Soft Fade ---

    const val MIN_PARTICLE_SIZE_METERS: Float = 0.01f
    const val MAX_PARTICLE_SIZE_METERS: Float = 4.0f
    const val PARTICLE_NEAR_FADE_START_METERS: Float = 0.35f
    const val PARTICLE_NEAR_FADE_END_METERS: Float = 1.15f

    /**
     * Suppress rendering of textured particle batches while their texture is still downloading.
     */
    fun shouldRenderParticleBatch(hasRequestedTexture: Boolean, textureResident: Boolean): Boolean = shouldRenderParticleBatchImpl(hasRequestedTexture, textureResident)

    /** Clamp particle sprite dimensions to Second Life's valid `[0.01m, 4.0m]` range. */
    fun sanitizeParticleScale(rawSize: Float): Float = sanitizeParticleScaleImpl(rawSize)

    /**
     * Smoothly attenuate particles that clip right into the camera lens (`0.35m`..`1.15m`).
     */
    fun particleNearCameraAlphaFactor(distanceMeters: Float): Float = particleNearCameraAlphaFactorImpl(distanceMeters)

    // --- Centralized Per-Frame Offscreen Pass Budget Arbiter ---

    /** Cost weight (units) for a single-view offscreen pass (refraction, planar mirror, water reflection, 1-face probe capture). */
    const val OFFSCREEN_PASS_SINGLE_VIEW_COST: Int = 1

    /** Cost weight (units) for a multi-view offscreen pass (2-slot projector shadow atlas, 6-face sky/probe GGX prefilter). */
    const val OFFSCREEN_PASS_MULTI_VIEW_COST: Int = 2

    /** Per-frame offscreen pass cost cap under `BudgetTier.FULL` on standard/high devices under normal load. */
    const val OFFSCREEN_PASS_BUDGET_FULL_UNITS: Int = 2

    /** Per-frame offscreen pass cost cap under `BudgetTier.BALANCED`, moderate load, or `DeviceTier.CONSTRAINED`. */
    const val OFFSCREEN_PASS_BUDGET_BALANCED_UNITS: Int = 1

    /** Per-frame optional offscreen pass cost cap under `BudgetTier.CONSERVE`, constrained power policy, or active GPU backoff. */
    const val OFFSCREEN_PASS_BUDGET_CONSERVE_UNITS: Int = 0

    /** Default consecutive-deferral ceiling before camera-coupled passes are promoted to top priority. */
    const val OFFSCREEN_CAMERA_PASS_STARVATION_CEILING_FRAMES: Int = 2

    /** Default consecutive-deferral ceiling before `ProjectorShadowPass` is promoted to top priority. */
    const val OFFSCREEN_PROJECTOR_SHADOW_STARVATION_CEILING_FRAMES: Int = 4

    /** Default consecutive-deferral ceiling before amortized background passes (`LocalProbeCapturePass`, sky GGX prefilter) are promoted. */
    const val OFFSCREEN_BACKGROUND_PASS_STARVATION_CEILING_FRAMES: Int = 6

    /**
     * Resolve the per-frame offscreen pass cost cap (in cost units).
     */
    fun resolveOffscreenPassBudgetCap(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: OffscreenPassBudgetTier = OffscreenPassBudgetTier.FULL,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        moderateLoad: Boolean = false,
        gpuBackpressure: Boolean = false,
    ): Int = resolveOffscreenPassBudgetCapImpl(
        deviceTier = deviceTier,
        budgetTier = budgetTier,
        powerPolicy = powerPolicy,
        moderateLoad = moderateLoad,
        gpuBackpressure = gpuBackpressure,
    )

    /**
     * Resolve the offscreen cost weight for directional sun shadow maps (1 unit for single-cascade,
     * 2 units for dual-cascade).
     */
    fun resolveSunShadowPassCost(cascadeCount: Int): Int = resolveSunShadowPassCostImpl(cascadeCount)

    /**
     * Resolve the offscreen cost weight for `ProjectorShadowPass`.
     */
    fun resolveProjectorShadowPassCost(activeSlotCount: Int): Int = resolveProjectorShadowPassCostImpl(activeSlotCount)

    /**
     * Resolve the offscreen cost weight for `LocalProbeCapturePass`.
     */
    fun resolveLocalProbePassCost(isPrefiltering: Boolean): Int = resolveLocalProbePassCostImpl(isPrefiltering)

    /** Default starvation ceiling (consecutive deferred frames) for [pass]. */
    fun defaultOffscreenPassStarvationCeiling(pass: OffscreenPassKind): Int = defaultOffscreenPassStarvationCeilingImpl(pass)
}
