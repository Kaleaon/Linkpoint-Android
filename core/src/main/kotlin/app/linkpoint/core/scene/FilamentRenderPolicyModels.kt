package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier

/**
 * Unified Filament runtime power-and-load guard state combining Battery Saver, GPU load step-down,
 * hard thermal throttling, proactive thermal pre-throttle step-down, and adaptive frame-governor
 * `CONSERVE` mode.
 *
 * Pure Kotlin model in `:core` so post-processing (Bloom, Depth of Field, view quality), offscreen
 * water refraction, and dynamic sky IBL rebuilds share one source of truth independently of
 * Android JNI bindings.
 */
data class FilamentPowerLoadPolicy(
    val batterySaverEnabled: Boolean = false,
    val gpuOverloaded: Boolean = false,
    val thermalThrottling: Boolean = false,
    val conserveMode: Boolean = false,
    val thermalPreThrottle: Boolean = false,
) {
    /** True whenever any hard power, thermal, GPU overload, or budget conservation guard is active. */
    val isConstrained: Boolean
        get() = batterySaverEnabled || gpuOverloaded || thermalThrottling || conserveMode

    /** True whenever either a hard constraint or proactive thermal pre-throttle step-down is active. */
    val isSoftConstrained: Boolean
        get() = isConstrained || thermalPreThrottle

    /** Optional post-processing passes (Bloom, Depth of Field) run only under normal headroom. */
    val allowOptionalPostFx: Boolean
        get() = !isSoftConstrained

    /** Offscreen water refraction requires normal power, thermal, GPU, and budget headroom. */
    val allowWaterRefraction: Boolean
        get() = !isSoftConstrained

    /** Background `DynamicCubemap` rebuilds and 7-mip uploads pause under any soft or hard constraint. */
    val allowDynamicIblRebuilds: Boolean
        get() = !isSoftConstrained

    /** Amortized local reflection probe cubemap captures pause under any soft or hard thermal/power constraint. */
    val allowLocalProbeCapture: Boolean
        get() = !isSoftConstrained

    /** Ongoing dynamic reflection probe recaptures pause under any soft or hard thermal/power constraint. */
    val allowDynamicProbeRecapture: Boolean
        get() = !isSoftConstrained

    /** Dedicated offscreen planar mirror passes pause under any soft or hard thermal/power constraint. */
    val allowPlanarMirrors: Boolean
        get() = !isSoftConstrained

    /** Dedicated offscreen planar water reflection passes pause under any soft or hard thermal/power constraint. */
    val allowWaterPlanarReflection: Boolean
        get() = !isSoftConstrained

    /** View-level quality upgrades (MSAA, SSAO, SSR, PCSS shadows) step down only under hard constraints. */
    val allowHighViewQuality: Boolean
        get() = !isConstrained

    /** Directional shadow reception on water (`water_lit.mat`) stays active during soft pre-throttle and sheds under hard constraints. */
    val allowLitWaterShadows: Boolean
        get() = !isConstrained

    /** Directional PCF shadow reception inside local reflection probe captures requires normal power, thermal, GPU, and budget headroom. */
    val allowLocalProbeShadows: Boolean
        get() = !isSoftConstrained

    /** Directional PCF shadow reception inside planar mirror passes requires normal power, thermal, GPU, and budget headroom. */
    val allowPlanarMirrorShadows: Boolean
        get() = !isSoftConstrained

    /** Directional PCF shadow reception inside water planar reflection passes requires normal power, thermal, GPU, and budget headroom. */
    val allowWaterPlanarReflectionShadows: Boolean
        get() = !isSoftConstrained

    /** Local point-light 6-face shadow maps stay active during soft pre-throttle and shed under hard constraints. */
    val allowPointLightShadows: Boolean
        get() = !isConstrained
}

/**
 * Resolved Filament 1.81 post-processing & bloom configuration.
 *
 * Pure Kotlin model in `:core` so unit tests can pin Filament's bloom/highlight/post-process
 * guards independently of Android JNI bindings.
 */
data class FilamentPostProcessPlan(
    val postProcessingEnabled: Boolean,
    val bloomEnabled: Boolean,
    val bloomStrength: Float,
    val bloomResolution: Int,
    val bloomLevels: Int,
    val bloomThreshold: Boolean,
    val bloomHighlightClamp: Float,
    val bloomAnamorphism: Float,
    val bloomLensFlare: Boolean,
    val bloomAdditive: Boolean,
    val toneMappingLabel: String,
)

/** Filament `View.AntiAliasing` policy mirror in pure Kotlin. */
enum class FilamentAntiAliasing {
    NONE,
    FXAA,
}

/** Filament `View.Dithering` policy mirror in pure Kotlin. */
enum class FilamentDithering {
    NONE,
    TEMPORAL,
}

/** Filament `View.QualityLevel` policy mirror in pure Kotlin. */
enum class FilamentQualityLevel {
    LOW,
    MEDIUM,
    HIGH,
    ULTRA,
}

/**
 * Shared pure-Kotlin policy for Filament `View.RenderQuality.hdrColorBuffer` precision and
 * `View.Dithering` across the main world renderer and all secondary 3D views.
 *
 * Keeps HDR framebuffer precision and temporal dithering consistent across device tiers,
 * power/thermal throttling states, and software OpenGL ES renderers without Android or
 * Filament JNI dependencies.
 */
data class FilamentViewBufferDitheringPlan(
    val hdrColorBufferQuality: FilamentQualityLevel,
    val dithering: FilamentDithering,
)

/** Filament `View.ShadowType` policy mirror in pure Kotlin. */
enum class FilamentShadowType {
    PCF,
    PCSS,
}

/**
 * Resolved Filament 1.81 `View.SoftShadowOptions` tuning applied whenever `View.ShadowType.PCSS`
 * is active.
 *
 * Caps [maxPenumbraRatio] and [maxSearchRadius] to prevent wide-penumbra ghosting artifacts on
 * alpha-masked foliage and thin prim edges while preserving physically plausible contact hardening.
 */
data class FilamentSoftShadowPlan(
    val penumbraScale: Float,
    val penumbraRatioScale: Float,
    val maxPenumbraRatio: Float,
    val maxSearchRadius: Float,
)

/** Filament `View.TemporalAntiAliasingOptions.BoxType` policy mirror in pure Kotlin. */
enum class FilamentTaaBoxType {
    AABB,
    AABB_VARIANCE,
}

/**
 * Resolved Filament 1.81.1 `View.TemporalAntiAliasingOptions` quality configuration.
 *
 * Pure Kotlin model in `:core` so unit tests can pin TAA flicker suppression, variance clipping,
 * depth disocclusion, and FSR-coordinated sharpening independently of Android JNI bindings.
 */
data class FilamentTaaQualityPlan(
    val enabled: Boolean = false,
    val feedback: Float = FilamentRenderPolicy.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS,
    val upscaling: Float = FilamentRenderPolicy.DISABLED_TAA_UPSCALING_FACTOR,
    val preventFlickering: Boolean = false,
    val boxType: FilamentTaaBoxType = FilamentTaaBoxType.AABB,
    val varianceGamma: Float = FilamentRenderPolicy.DEFAULT_TAA_VARIANCE_GAMMA,
    val depthDisocclusion: Boolean = false,
    val sharpness: Float = 0.0f,
) {
    companion object {
        /** Disabled Filament TAA defaults (no flicker/variance/disocclusion/sharpening overhead). */
        val DISABLED: FilamentTaaQualityPlan = FilamentTaaQualityPlan()
    }
}

/**
 * Resolved Filament `View.ScreenSpaceReflectionsOptions` ray-march quality configuration.
 *
 * Pure Kotlin model in `:core` so unit tests can pin preset- and device-tier-scaled SSR ray
 * parameters (`thickness`, `bias`, `maxDistance`, `stride`) independently of Android JNI bindings.
 */
data class FilamentSsrQualityPlan(
    val enabled: Boolean = false,
    val thickness: Float = FilamentRenderPolicy.DEFAULT_SSR_THICKNESS,
    val bias: Float = FilamentRenderPolicy.DEFAULT_SSR_BIAS,
    val maxDistance: Float = FilamentRenderPolicy.DEFAULT_SSR_MAX_DISTANCE,
    val stride: Float = FilamentRenderPolicy.DEFAULT_SSR_STRIDE,
) {
    companion object {
        /** Disabled Filament SSR defaults (safe fallback constants when SSR is off or throttled). */
        val DISABLED: FilamentSsrQualityPlan = FilamentSsrQualityPlan()
    }
}

/**
 * Resolved Filament 1.81 view-level quality configuration (AA, dithering, MSAA, SSAO, SSR,
 * shadow filtering, and TAA quality) mapped from the active graphics preset tier and runtime
 * throttle state.
 */
data class FilamentViewQualityPlan(
    val antiAliasing: FilamentAntiAliasing,
    val dithering: FilamentDithering,
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.MEDIUM,
    val msaaEnabled: Boolean,
    val msaaSampleCount: Int,
    val ssaoEnabled: Boolean,
    val ssaoQuality: FilamentQualityLevel,
    val ssaoResolution: Float,
    val ssaoRadius: Float,
    val ssaoIntensity: Float,
    val ssaoBilateralThreshold: Float,
    val ssaoUpsampling: FilamentQualityLevel = FilamentQualityLevel.LOW,
    val ssaoBentNormals: Boolean = false,
    val ssaoSsctEnabled: Boolean = false,
    val ssrEnabled: Boolean,
    val ssrThickness: Float,
    val ssrBias: Float,
    val ssrMaxDistance: Float,
    val ssrStride: Float,
    val shadowType: FilamentShadowType,
    val softShadowOptions: FilamentSoftShadowPlan? = null,
    val taaOptions: FilamentTaaQualityPlan = FilamentTaaQualityPlan.DISABLED,
)

/**
 * Resolved Filament `View.FogOptions` configuration.
 *
 * Linkpoint world space is Z-up, whereas Filament's built-in `View.FogOptions` assumes Y-up
 * (`worldPosition.y - fog.height`) and applies across unlit/device-domain layers. Built-in
 * `View.FogOptions` is therefore permanently disabled in favor of Z-up shader aerial perspective
 * ([FilamentAerialFogPlan]) above water and `pbr_water_fog.glsl` below water.
 */
data class FilamentViewFogPlan(
    val enabled: Boolean,
    val distance: Float,
    val cutOffDistance: Float,
    val maximumOpacity: Float,
    val density: Float,
    val height: Float,
    val heightFalloff: Float,
    val inScatteringStart: Float,
    val inScatteringSize: Float,
    val fogColorFromIbl: Boolean,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
)

/**
 * Resolved Z-up above-water aerial perspective parameters forwarded into Filament lit world
 * shaders (`pbr_aerial_fog.glsl`). Replaces Filament's Y-up `View.FogOptions` above water so
 * high-altitude skyboxes attenuate ground haze via Z-up exponential height falloff and distant
 * geometry blends smoothly into the EEP horizon with directional sun/moon in-scattering.
 */
data class FilamentAerialFogPlan(
    val enabled: Boolean,
    val density: Float,
    val heightFalloff: Float,
    val startDistance: Float,
    val maxOpacity: Float,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val inscatterR: Float,
    val inscatterG: Float,
    val inscatterB: Float,
    val inscatterPower: Float,
)

/**
 * Lightweight world-space axis-aligned bounding box (Z-up meters) used for water visibility
 * frustum culling without allocating Filament Box instances or JNI state.
 */
data class WaterAabb(
    val minX: Float,
    val minY: Float,
    val minZ: Float,
    val maxX: Float,
    val maxY: Float,
    val maxZ: Float,
)

/**
 * Resolved Filament `Camera.setExposure(aperture, shutterSpeed, sensitivity)` parameters for
 * dynamic adaptive exposure.
 *
 * Calibrated around Filament's normalized `exposure = 1.0f` baseline (`f/1.0`, `1.2s`, `100 ISO`)
 * so Linkpoint's non-physical light intensities (`SUN_INTENSITY = 3.0f`, noon IBL `~1.5`) preserve
 * their baseline brightness when `adaptiveExposureEv = 0f`.
 *
 * Keeps [aperture] decoupled from [adaptiveExposureEv] (fixed to the active DoF f-stop or default
 * `1.0f`) and varies only [sensitivity] so Depth of Field Circle of Confusion stays invariant while
 * adaptive exposure ramps.
 */
data class FilamentCameraExposurePlan(
    val aperture: Float,
    val shutterSpeed: Float,
    val sensitivity: Float,
    val exposureMultiplier: Float,
    val adaptiveExposureEv: Float,
)

/**
 * Resolved Filament `Camera.setExposure(aperture, shutterSpeed, sensitivity)` parameters.
 *
 * Pure Kotlin model in `:core` so unit tests can verify EV100-preserving aperture/shutter pairings
 * independently of Android JNI bindings.
 */
data class FilamentCameraExposure(
    val aperture: Float,
    val shutterSpeed: Float,
    val sensitivity: Float,
)

/** Filament `View.DepthOfFieldOptions.Filter` policy mirror in pure Kotlin. */
enum class FilamentDofFilter {
    NONE,
    MEDIAN,
}

/**
 * Resolved Filament 1.81 `View.DepthOfFieldOptions` plan adapted to [DeviceTier], thermal
 * headroom, and optional post-FX capping.
 *
 * Pure Kotlin model in `:core` so unit tests can verify tier-aware bokeh ring counts, CoC caps,
 * and median-filter pass elimination independently of Android JNI bindings.
 */
data class FilamentDepthOfFieldPlan(
    val enabled: Boolean,
    val cocScale: Float,
    val filter: FilamentDofFilter,
    val nativeResolution: Boolean,
    val foregroundRingCount: Int,
    val backgroundRingCount: Int,
    val fastGatherRingCount: Int,
    val maxForegroundCoc: Int,
    val maxBackgroundCoc: Int,
)

/**
 * Resolved Filament 1.81 `View.VignetteOptions` plan applied inside the existing color grading
 * pass with zero extra render passes.
 */
data class FilamentVignettePlan(
    val enabled: Boolean,
    val midPoint: Float,
    val roundness: Float,
    val feather: Float,
    val colorR: Float = 0f,
    val colorG: Float = 0f,
    val colorB: Float = 0f,
    val colorA: Float = 1f,
)
