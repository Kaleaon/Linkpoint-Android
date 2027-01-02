package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.core.scene.FilamentTaaBoxType
import app.linkpoint.core.scene.FilamentTaaQualityPlan
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.SUN_SHADOW_FAR_MAX
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.core.scene.resolveSunShadowFar
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

/**
 * Pure, JVM-testable heuristics for mobile Filament 3D rendering optimization:
 * shadow-caster filtering, SL-standard bounds clamping, preset matching, and dynamic resolution scale.
 */
object WorldRenderOptimization {

    /**
     * Resolved Filament `ColorGrading` LUT quality, display output color space, and temporal
     * dithering policy for [WorldRenderer] and [app.linkpoint.viewer.MainActivity].
     */
    data class ColorGradingOutputProfile(
        val lutQuality: ColorGradingLutQuality,
        val outputColorSpace: DisplayOutputColorSpace,
        val wideColorGamutEnabled: Boolean,
        val temporalDitheringEnabled: Boolean,
    )

    /**
     * Exact immutable key of fields consumed by Filament's `ColorGrading.Builder`.
     *
     * Excludes bloom, Depth of Field, and view-level post flags so non-grading edits never trigger
     * a synchronous 3D LUT rebuild on the render thread.
     */
    data class ColorGradingBuildKey(
        val toneMapper: ToneMapperCurve,
        val exposureEv: Float,
        val contrast: Float,
        val saturation: Float,
        val temperature: Float,
        val tint: Float,
        val shadowsBalance: Float,
        val midtonesBalance: Float,
        val highlightsBalance: Float,
        val lutQuality: ColorGradingLutQuality,
        val wideColorGamutEnabled: Boolean,
    ) {
        /**
         * Returns `true` when all color-grading look parameters match [other], ignoring LUT
         * precision and display gamut mapping.
         */
        fun hasSameGradingInputs(other: ColorGradingBuildKey): Boolean = toneMapper == other.toneMapper &&
            exposureEv == other.exposureEv &&
            contrast == other.contrast &&
            saturation == other.saturation &&
            temperature == other.temperature &&
            tint == other.tint &&
            shadowsBalance == other.shadowsBalance &&
            midtonesBalance == other.midtonesBalance &&
            highlightsBalance == other.highlightsBalance
    }

    /** Settle delay before promoting an interactive `HIGH` 32³ LUT edit to `ULTRA` 64³. */
    const val COLOR_GRADING_ULTRA_SETTLE_WINDOW_NANOS: Long = 200_000_000L

    fun buildColorGradingKey(
        grade: ResolvedCinematicGrade,
        lutQuality: ColorGradingLutQuality,
        wideColorGamutEnabled: Boolean,
    ): ColorGradingBuildKey = buildColorGradingKeyImpl(grade = grade, lutQuality = lutQuality, wideColorGamutEnabled = wideColorGamutEnabled)

    /**
     * Cap interactive color-grading drags to [ColorGradingLutQuality.HIGH] (32³) while inputs are
     * changing frame-to-frame, promoting to [ColorGradingLutQuality.ULTRA] (64³) once inputs remain
     * stable past [settleWindowNanos].
     *
     * - First-frame initialization (`!hasAppliedColorGrading`) builds immediately at
     *   [requestedLutQuality] without waiting for the settle window.
     * - Never promotes [ColorGradingLutQuality.MEDIUM] or [ColorGradingLutQuality.HIGH].
     */
    fun resolveInteractiveColorGradingLutQuality(
        requestedLutQuality: ColorGradingLutQuality,
        hasAppliedColorGrading: Boolean,
        nowNanos: Long,
        lastGradingInputChangeNanos: Long?,
        settleWindowNanos: Long = COLOR_GRADING_ULTRA_SETTLE_WINDOW_NANOS,
    ): ColorGradingLutQuality = resolveInteractiveColorGradingLutQualityImpl(requestedLutQuality = requestedLutQuality, hasAppliedColorGrading = hasAppliedColorGrading, nowNanos = nowNanos, lastGradingInputChangeNanos = lastGradingInputChangeNanos, settleWindowNanos = settleWindowNanos)

    /**
     * Resolve Filament `ColorGrading.Builder` LUT precision, output color space, and temporal
     * dithering policy.
     *
     * - Falls back to [ColorGradingLutQuality.MEDIUM] and disables temporal dithering whenever
     *   in-app Battery Saver, OS Power Save mode, constrained hardware tier, or thermal throttling /
     *   headroom pressure is active.
     * - Otherwise upgrades LUT precision to [ColorGradingLutQuality.ULTRA] when Phototools grading
     *   is active or [ColorGradingLutQuality.HIGH] for normal EEP/world rendering, with temporal
     *   dithering enabled.
     * - Always resolves [DisplayOutputColorSpace.SRGB] and `wideColorGamutEnabled = false` on
     *   Filament 1.82.0 because Filament's `ColorGrading` always outputs `Rec709-sRGB-D65` and does
     *   not expose native Display P3 output in its Android bindings. Keeping [displayWideColorGamut]
     *   and [DisplayOutputColorSpace.DISPLAY_P3] lets future Filament versions re-enable P3 cleanly.
     */
    @Suppress("UNUSED_PARAMETER")
    fun resolveColorGradingOutputProfile(
        phototoolsGradingActive: Boolean,
        displayWideColorGamut: Boolean,
        batterySaverEnabled: Boolean = false,
        osPowerSaveMode: Boolean = false,
        thermalThrottling: Boolean = false,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): ColorGradingOutputProfile = resolveColorGradingOutputProfileImpl(phototoolsGradingActive = phototoolsGradingActive, displayWideColorGamut = displayWideColorGamut, batterySaverEnabled = batterySaverEnabled, osPowerSaveMode = osPowerSaveMode, thermalThrottling = thermalThrottling, thermalTier = thermalTier, deviceTier = deviceTier)

    /**
     * Decide whether `WorldRenderer.syncGlow` must set `qualityPostDirty = true` so
     * `syncQualityPostOptions` re-applies anti-aliasing, dithering, shadow, SSAO, and SSR options.
     *
     * Returns `true` only when [nextColorGradingProfile], [nextBloomEnabled], [nextViewDithering],
     * or [nextQualityRequiresPost] changed from the previously applied values.
     */
    fun shouldMarkQualityPostDirtyAfterGlowSync(
        previousColorGradingProfile: ColorGradingOutputProfile?,
        nextColorGradingProfile: ColorGradingOutputProfile,
        previousBloomEnabled: Boolean,
        nextBloomEnabled: Boolean,
        previousViewDithering: FilamentDithering?,
        nextViewDithering: FilamentDithering,
        previousQualityRequiresPost: Boolean,
        nextQualityRequiresPost: Boolean,
    ): Boolean = shouldMarkQualityPostDirtyAfterGlowSyncImpl(previousColorGradingProfile = previousColorGradingProfile, nextColorGradingProfile = nextColorGradingProfile, previousBloomEnabled = previousBloomEnabled, nextBloomEnabled = nextBloomEnabled, previousViewDithering = previousViewDithering, nextViewDithering = nextViewDithering, previousQualityRequiresPost = previousQualityRequiresPost, nextQualityRequiresPost = nextQualityRequiresPost)

    const val MIN_DRAW_DISTANCE_METERS = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS
    const val MAX_DRAW_DISTANCE_METERS = RenderSettingBounds.MAX_DRAW_DISTANCE_METERS
    const val DEFAULT_DRAW_DISTANCE_METERS = RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS
    const val MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS = RenderSettingBounds.MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS

    const val MIN_DRAWN_OBJECTS = RenderSettingBounds.MIN_DRAWN_OBJECTS
    const val MAX_DRAWN_OBJECTS = RenderSettingBounds.MAX_DRAWN_OBJECTS
    const val DEFAULT_DRAWN_OBJECTS = RenderSettingBounds.DEFAULT_DRAWN_OBJECTS
    const val MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR = RenderSettingBounds.MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR

    const val MIN_LOD_FACTOR = RenderSettingBounds.MIN_LOD_FACTOR
    const val MAX_LOD_FACTOR = RenderSettingBounds.MAX_LOD_FACTOR
    const val DEFAULT_LOD_FACTOR = RenderSettingBounds.DEFAULT_LOD_FACTOR

    const val MIN_ANISOTROPY_LEVEL = 0f
    const val MAX_ANISOTROPY_LEVEL = 8f
    const val THERMAL_PRE_THROTTLE_MAX_ANISOTROPY_LEVEL = 4f

    fun clampAnisotropyLevel(level: Float): Float = RenderSettingBounds.clampAnisotropyLevel(level)

    /**
     * Resolve the effective hardware anisotropic filtering level (`0f..8f`) from the active
     * [preset], Battery Saver toggle, thermal headroom/throttling state, [deviceTier],
     * [conserveMode], and [gpuOverloaded] load policy:
     * - Battery Saver, thermal throttling, [DeviceTier.CONSTRAINED], [conserveMode], or
     *   [gpuOverloaded] drops anisotropy to `0f`.
     * - [ThermalHeadroomTier.PRE_THROTTLE] caps anisotropy at `4f`.
     * - Otherwise returns [GraphicsPreset.anisotropyLevel] clamped to `0f..8f`.
     */
    fun resolveAnisotropyLevel(
        requestedAnisotropyLevel: Float,
        batterySaverEnabled: Boolean = false,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): Float = resolveAnisotropyLevelImpl(requestedAnisotropyLevel = requestedAnisotropyLevel, batterySaverEnabled = batterySaverEnabled, thermalTier = thermalTier, thermalThrottling = thermalThrottling, deviceTier = deviceTier, conserveMode = conserveMode, gpuOverloaded = gpuOverloaded)

    fun resolveAnisotropyLevel(
        preset: GraphicsPreset,
        batterySaverEnabled: Boolean = false,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): Float = resolveAnisotropyLevel(
        requestedAnisotropyLevel = preset.anisotropyLevel,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        conserveMode = conserveMode,
        gpuOverloaded = gpuOverloaded,
    )

    val TEXTURE_RESOLUTION_TIERS: List<Int> = RenderSettingBounds.TEXTURE_RESOLUTION_TIERS
    const val DEFAULT_MAX_TEXTURE_DIMENSION = RenderSettingBounds.DEFAULT_MAX_TEXTURE_DIMENSION

    fun clampMaxTextureDimension(dimension: Int): Int = RenderSettingBounds.clampMaxTextureDimension(dimension)

    const val DEFAULT_DYNAMIC_RES_MIN_SCALE = 0.70f
    const val BATTERY_SAVER_TARGET_FPS = 30
    const val BATTERY_SAVER_FRAME_INTERVAL_NS = 1_000_000_000L / BATTERY_SAVER_TARGET_FPS
    const val BATTERY_SAVER_FRAME_TOLERANCE_NS = 2_000_000L
    const val BATTERY_SAVER_MIN_RES_SCALE = 0.50f
    const val BATTERY_SAVER_MAX_RES_SCALE = 0.72f
    const val PIP_TARGET_FPS = 30
    const val PIP_MIN_RES_SCALE = 0.50f
    const val PIP_MAX_RES_SCALE = 0.65f
    const val THERMAL_PRE_THROTTLE_MAX_RES_SCALE = 0.90f
    const val THERMAL_PROTECT_MIN_RES_SCALE = BATTERY_SAVER_MIN_RES_SCALE
    const val THERMAL_PROTECT_MAX_RES_SCALE = BATTERY_SAVER_MAX_RES_SCALE
    const val SHADOW_MAX_CASTER_DISTANCE = 96f
    const val SHADOW_BALANCED_CASTER_DISTANCE = 64f
    const val SHADOW_CONSTRAINED_CASTER_DISTANCE = 48f
    const val SHADOW_CONSERVE_CASTER_DISTANCE = 32f
    const val SHADOW_DRAW_DISTANCE_FACTOR = 0.65f
    const val SHADOW_TINY_OBJECT_RADIUS = 0.28f
    const val SHADOW_TINY_OBJECT_MAX_DISTANCE = 28f
    const val SHADOW_BALANCED_TINY_OBJECT_RADIUS = 0.35f
    const val SHADOW_BALANCED_TINY_OBJECT_MAX_DISTANCE = 20f
    const val SHADOW_CONSTRAINED_TINY_OBJECT_RADIUS = 0.45f
    const val SHADOW_CONSTRAINED_TINY_OBJECT_MAX_DISTANCE = 16f
    const val SHADOW_CONSERVE_TINY_OBJECT_RADIUS = 0.60f
    const val SHADOW_CONSERVE_TINY_OBJECT_MAX_DISTANCE = 12f
    const val SHADOW_MIN_OPAQUE_ALPHA = 0.35f
    const val SHADOW_MIN_TRANSPARENT_ALPHA = 0.20f
    const val SHADOW_CLEAR_TRANSMISSION_THRESHOLD = 0.95f

    /**
     * Lightweight no-fetch PBR shadow properties for a single prim face, used by
     * [shouldCastShadows] to skip clear refractive glass (`transmissionFactor >= 0.95f`)
     * and admit translucent blended or partially transmissive faces when Filament
     * `transparentShadow` casting is active.
     */
    data class PbrFaceShadowInfo(
        val alphaMode: AlphaMode,
        val baseColorAlpha: Float = 1f,
        val transmissionFactor: Float = 0f,
        val hasTransmissionMap: Boolean = false,
    )

    /**
     * Whether blended / translucent prim entities (companion blend entities and all-PBR-blend
     * primary entities) may cast Filament `transparentShadow` shadows under the active hardware
     * tier, frame budget, and Battery Saver policy.
     *
     * Gated off on [DeviceTier.CONSTRAINED], [AdaptiveFrameGovernor.BudgetTier.CONSERVE], and
     * Battery Saver to limit shadow-pass fragment shader cost and visible `PCF` dithering noise.
     */
    fun isTransparentShadowCastingEnabled(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
    ): Boolean = !batterySaverEnabled &&
        deviceTier != DeviceTier.CONSTRAINED &&
        budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE

    /**
     * Resolved Filament shadow-caster distance horizon and tiny-prop cutoff thresholds for a
     * given [DeviceTier], [AdaptiveFrameGovernor.BudgetTier], and Battery Saver state.
     */
    data class ShadowCasterThresholds(
        val maxDistanceMeters: Float,
        val tinyObjectRadiusMeters: Float,
        val tinyObjectMaxDistanceMeters: Float,
    )

    /**
     * Resolve shadow-caster distance and tiny-object limits from [deviceTier], [budgetTier], and
     * [batterySaverEnabled], matching [TerrainLodPolicy.resolveShadowRadiusMeters] horizons
     * (`96m` default, `64m` BALANCED, `48m` CONSTRAINED, `32m` CONSERVE or Battery Saver).
     */
    fun resolveShadowCasterThresholds(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
    ): ShadowCasterThresholds = resolveShadowCasterThresholdsImpl(deviceTier = deviceTier, budgetTier = budgetTier, batterySaverEnabled = batterySaverEnabled)

    /**
     * Resolve the effective Filament directional sun `shadowFar` distance from
     * [drawDistanceMeters], the active tier caster ceiling from [resolveShadowCasterThresholds],
     * and [cameraFar].
     *
     * Keeps Filament's shadow frustum and secondary-pass off-frustum avatar visibility aligned
     * with the active shadow-caster horizon (`96m` default, `64m` BALANCED, `48m` CONSTRAINED,
     * `32m` CONSERVE or Battery Saver).
     */
    fun resolveFilamentSunShadowFar(
        drawDistanceMeters: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
        cameraFar: Float = SUN_SHADOW_FAR_MAX,
    ): Float = resolveSunShadowFar(
        drawDistanceMeters = drawDistanceMeters,
        casterCeilingMeters = resolveShadowCasterThresholds(
            deviceTier = deviceTier,
            budgetTier = budgetTier,
            batterySaverEnabled = batterySaverEnabled,
        ).maxDistanceMeters,
        cameraFar = cameraFar,
    )
    const val SCREEN_SIZE_CULL_MIN_PX_HIGH_END = 1.5f
    const val SCREEN_SIZE_CULL_MIN_PX_STANDARD = 2.0f
    const val SCREEN_SIZE_CULL_MIN_PX_CONSTRAINED = 3.0f
    const val SCREEN_SIZE_CULL_MIN_PX_PRE_THROTTLE = 3.0f
    const val SCREEN_SIZE_CULL_MIN_PX_THROTTLED = 4.0f
    const val AVATAR_SKIN_BASE_CPU_DISTANCE_METERS = 48f
    const val AVATAR_SKIN_BASE_GPU_DISTANCE_METERS = 96f
    const val AVATAR_SKIN_MIN_CPU_DISTANCE_METERS = 16f
    const val AVATAR_SKIN_MIN_GPU_DISTANCE_METERS = 24f
    const val AVATAR_SKIN_CONSTRAINED_SCALE = 0.75f
    const val AVATAR_SKIN_CONSERVE_SCALE = 0.75f
    const val AVATAR_SKIN_CONSERVE_PROTECT_AVATARS_SCALE = 0.85f
    const val AVATAR_SKIN_BATTERY_SAVER_SCALE = 0.65f
    const val STREAMING_SYNC_INTERVAL_NS = 120_000_000L
    const val IDLE_SYNC_INTERVAL_NS = 500_000_000L
    const val PRIORITY_AVATAR_RANGE_METERS = 32f

    /** Default Filament FSR 1.0 RCAS sharpening strength (`[0, 1]`, 0 = off, 1 = sharpest). */
    const val DEFAULT_FSR_SHARPNESS = 0.2f

    /**
     * Default Filament 1.81.1 `TemporalAntiAliasingOptions.upscaling` factor when TAA and
     * dynamic resolution run together (`1.0f` = off, `> 1.0f` = active TAA upscaling; 1.25x = 80% scale).
     */
    const val DEFAULT_TAA_UPSCALING_FACTOR = 1.25f

    /** Neutral `TemporalAntiAliasingOptions.upscaling` factor (TAA upscaling disabled). */
    const val DISABLED_TAA_UPSCALING_FACTOR = 1.0f

    /**
     * Filament `TemporalAntiAliasingOptions.feedback` when rigid-object motion vectors are active
     * (92% history retention — sharper than 0.12f while avoiding excessive ghosting on skinned avatars).
     */
    const val DEFAULT_TAA_FEEDBACK_WITH_MOTION_VECTORS = 0.08f

    /**
     * Filament's default `TemporalAntiAliasingOptions.feedback` used whenever motion vectors are
     * unavailable (feature level < 1, stereo active, or TAA disabled) so moving objects do not smear.
     */
    const val DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS = 0.12f

    /** Resolved Filament dynamic-resolution scaling profile for the active graphics + power mode. */
    data class RenderResolutionProfile(
        val enabled: Boolean,
        val minScale: Float,
        val maxScale: Float,
        val highQualityUpscaling: Boolean,
        val capOptionalPostFx: Boolean = false,
        val upscalingQuality: FilamentQualityLevel = selectSpatialUpscalingQuality(
            highQualityUpscaling = highQualityUpscaling,
            deviceTier = DeviceTier.STANDARD,
        ),
        val upscalingSharpness: Float = if (highQualityUpscaling) DEFAULT_FSR_SHARPNESS else 0f,
        val homogeneousScaling: Boolean = true,
    ) {
        /**
         * Whether Filament spatial upscaling (`MEDIUM` SGSR 1.0, `HIGH` mobile FSR 1.0, or
         * `ULTRA` desktop FSR 1.0) is active on this profile (`LOW` bilinear is excluded).
         */
        val spatialUpscalingActive: Boolean
            get() = enabled && isSpatialUpscalingQuality(upscalingQuality)

        companion object {
            /**
             * Shared mobile spatial-upscaling tier selector:
             * - [FilamentQualityLevel.LOW] (bilinear) when [highQualityUpscaling] is `false` or
             *   on [DeviceTier.CONSTRAINED].
             * - [FilamentQualityLevel.HIGH] (mobile FSR 1.0) on [DeviceTier.HIGH_END] for
             *   high-tier presets.
             * - [FilamentQualityLevel.MEDIUM] (Qualcomm SGSR 1.0) on [DeviceTier.STANDARD] and
             *   mid-tier presets.
             * - Never defaults to desktop-cost [FilamentQualityLevel.ULTRA].
             */
            fun selectSpatialUpscalingQuality(
                highQualityUpscaling: Boolean,
                deviceTier: DeviceTier = DeviceTier.STANDARD,
                highTierPreset: Boolean = true,
            ): FilamentQualityLevel = when {
                !highQualityUpscaling || deviceTier == DeviceTier.CONSTRAINED -> FilamentQualityLevel.LOW
                deviceTier == DeviceTier.HIGH_END && highTierPreset -> FilamentQualityLevel.HIGH
                else -> FilamentQualityLevel.MEDIUM
            }

            /** Whether [quality] uses a Filament spatial upscaler (`MEDIUM`, `HIGH`, or `ULTRA`). */
            fun isSpatialUpscalingQuality(quality: FilamentQualityLevel): Boolean = quality == FilamentQualityLevel.MEDIUM ||
                quality == FilamentQualityLevel.HIGH ||
                quality == FilamentQualityLevel.ULTRA
        }
    }

    /**
     * Resolved Filament 1.81.1 anti-aliasing, TAA upscaling, SSAO, Screen-Space Reflections, and
     * screen-space guard-band profile for [WorldRenderer.syncQualityPostOptions], gated by
     * Battery Saver, thermal throttling, dynamic sky IBL, and post-processing state.
     */
    data class QualityPostOptionsProfile(
        val fxaaEnabled: Boolean,
        val taaEnabled: Boolean,
        val msaaSampleCount: Int,
        val ssaoQuality: SsaoQuality,
        val ssaoEnabled: Boolean,
        val ssaoResolution: Float,
        val ssaoRadius: Float,
        val ssaoIntensity: Float,
        val ssaoBilateralThreshold: Float,
        val ssrEnabled: Boolean,
        val ssrThickness: Float,
        val ssrBias: Float,
        val ssrMaxDistance: Float,
        val ssrStride: Float,
        val requiresPostProcessing: Boolean,
        val taaUpscalingEnabled: Boolean = false,
        val taaUpscalingFactor: Float = DISABLED_TAA_UPSCALING_FACTOR,
        val taaMotionVectorsEnabled: Boolean = false,
        val taaFeedback: Float = DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS,
        val guardBandEnabled: Boolean = false,
        val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.MEDIUM,
        val ssaoUpsampling: FilamentQualityLevel = FilamentQualityLevel.LOW,
        val ssaoBentNormals: Boolean = false,
        val ssaoSsctEnabled: Boolean = false,
        val terrainTriplanarEnabled: Boolean = false,
        val terrainTriplanarFadeStartMeters: Float = 0f,
        val terrainTriplanarFadeEndMeters: Float = 0f,
        val cloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
        val taaPlan: FilamentTaaQualityPlan = FilamentTaaQualityPlan.DISABLED,
        val screenSpaceRefractionEnabled: Boolean = false,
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
     * Resolve safe Filament 1.81.1 AA, TAA upscaling, HDR color buffer precision, SSAO, SSR, and
     * guard-band options for the active graphics settings and power/thermal envelope.
     *
     * - Automatically disables SSAO, TAA, TAA upscaling, MSAA, SSR, and the screen-space guard
     *   band, and steps HDR color buffer precision down to `MEDIUM` (`R11F_G11F_B10F`), when
     *   [batterySaverEnabled], [gpuOverloaded], or [thermalThrottling] is active or on
     *   `DeviceTier.CONSTRAINED` to protect mobile frame pacing and memory bandwidth.
     * - Enables SSR only when [dynamicSkyIbl] is also active so reflection rays have an IBL fallback.
     * - Enables TAA upscaling ([DEFAULT_TAA_UPSCALING_FACTOR]) when both TAA and
     *   [dynamicResolutionActive] are active and [fsrUpscalingActive] is `false`. When FSR 1.0
     *   `ULTRA` dynamic-resolution upscaling is already active, TAA stays at
     *   [DISABLED_TAA_UPSCALING_FACTOR] (`1.0f`) anti-aliasing only so spatial and temporal
     *   upscaling passes never stack on the same Filament `View`.
     * - Enables bilateral SSAO upsampling (`HIGH`) whenever SSAO runs at `0.5f` resolution, enables
     *   bent normals on unthrottled `SsaoQuality.HIGH` presets (`4..6`), and enables SSCT contact
     *   shadows on unthrottled `HIGH_ULTRA` and `ULTRA` presets (`5..6`) on non-constrained tiers.
     * - Enables the screen-space guard band whenever Bloom, SSAO, or SSR is active (and not
     *   throttled) to prevent dark SSAO edge halos, clipped SSR reflections, and bloom edge falloff.
     * - Sets [QualityPostOptionsProfile.requiresPostProcessing] whenever TAA or SSR is enabled so
     *   `WorldRenderer.syncGlow()` keeps `view.isPostProcessingEnabled = true` with a neutral
     *   `ToneMapper.Linear()`.
     * - When [postProcessingActive] is `false` and TAA was requested (without throttling), falls back
     *   to 4x MSAA so Filament never runs TAA without an active post-processing pass.
     */
    fun resolveQualityPostOptions(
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
    ): QualityPostOptionsProfile = resolveQualityPostOptionsImpl(
        antiAliasingMode = antiAliasingMode,
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        dynamicSkyIbl = dynamicSkyIbl,
        postProcessingActive = postProcessingActive,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        dynamicResolutionActive = dynamicResolutionActive,
        fsrUpscalingActive = fsrUpscalingActive,
        spatialUpscalingActive = spatialUpscalingActive,
        bloomEnabled = bloomEnabled,
        deviceTier = deviceTier,
        gpuOverloaded = gpuOverloaded,
        presetLevel = presetLevel,
        motionVectorsSupported = motionVectorsSupported,
        stereoActive = stereoActive,
        fxaaSupported = fxaaSupported,
        postProcessingSupported = postProcessingSupported,
        directionalContactShadowsActive = directionalContactShadowsActive,
        conserveMode = conserveMode,
        hasRefractiveMaterials = hasRefractiveMaterials,
        cubemapCaptureActive = cubemapCaptureActive,
        terrainTriplanarRequested = terrainTriplanarRequested,
        volumetricCloudsRequested = volumetricCloudsRequested,
    )

    /**
     * Resolve deterministic terrain triplanar fade distances `(fadeStartMeters, fadeEndMeters)`
     * from [enabled] and [deviceTier] without consulting `basePresetLevel`.
     */
    fun resolveTerrainTriplanarFadeBounds(
        enabled: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Pair<Float, Float> {
        if (!enabled) return 0f to 0f
        return when (deviceTier) {
            DeviceTier.HIGH_END ->
                GraphicsPreset.ULTRA.terrainTriplanarFadeStartMeters to GraphicsPreset.ULTRA.terrainTriplanarFadeEndMeters

            DeviceTier.STANDARD ->
                GraphicsPreset.HIGH.terrainTriplanarFadeStartMeters to GraphicsPreset.HIGH.terrainTriplanarFadeEndMeters

            DeviceTier.CONSTRAINED -> 0f to 0f
        }
    }

    /**
     * Resolve the cloud shading tier (`uCloudQuality` in `materials/clouds.mat`) from the active
     * [presetLevel], [deviceTier], [batterySaverEnabled], [thermalThrottling], [gpuOverloaded],
     * and [postProcessingSupported] flags.
     *
     * Returns [CloudShadingTier.VOLUMETRIC_CIRRUS] only for unconstrained `HIGH`, `HIGH_ULTRA`,
     * and `ULTRA` presets; returns [CloudShadingTier.LEGACY_SINGLE_TAP] for `LOW` through
     * `MID_HIGH`, [DeviceTier.CONSTRAINED], Battery Saver, thermal throttling, GPU overload, or
     * software-renderer fallback.
     */
    fun resolveCloudShadingTier(
        presetLevel: Int,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        gpuOverloaded: Boolean = false,
        postProcessingSupported: Boolean = true,
        volumetricCloudsRequested: Boolean = GraphicsPreset.byLevel(presetLevel.coerceIn(0, GraphicsPreset.ULTRA.level)).volumetricCloudsEnabled,
    ): CloudShadingTier = resolveCloudShadingTierImpl(presetLevel = presetLevel, deviceTier = deviceTier, batterySaverEnabled = batterySaverEnabled, thermalThrottling = thermalThrottling, gpuOverloaded = gpuOverloaded, postProcessingSupported = postProcessingSupported, volumetricCloudsRequested = volumetricCloudsRequested)

    /**
     * Enforce that Filament `View.screenSpaceReflectionsOptions.enabled` stays `false` whenever
     * low-tier lit material bundles (`prim_lit_low`, `prim_lit_mask_low`, `terrain_low`) are
     * active on [DeviceTier.CONSTRAINED].
     */
    fun resolveEffectiveViewSsrEnabled(
        profileSsrEnabled: Boolean,
        usesLowTierLitMaterials: Boolean,
    ): Boolean = resolveEffectiveViewSsrEnabledImpl(profileSsrEnabled = profileSsrEnabled, usesLowTierLitMaterials = usesLowTierLitMaterials)

    /**
     * Enforce that Filament `View.shadowType` stays [FilamentShadowType.PCF] whenever shadows are
     * unsupported or low-tier lit material bundles (`prim_lit_low`, `prim_lit_low_instanced`,
     * `prim_lit_mask_low`, `prim_lit_mask_low_instanced`, `terrain_low`) are active on
     * [DeviceTier.CONSTRAINED], since those bundles filter out `vsm` variants.
     */
    fun resolveEffectiveViewShadowType(
        planShadowType: FilamentShadowType,
        shadowsSupported: Boolean,
        usesLowTierLitMaterials: Boolean,
    ): FilamentShadowType = resolveEffectiveViewShadowTypeImpl(
        planShadowType = planShadowType,
        shadowsSupported = shadowsSupported,
        usesLowTierLitMaterials = usesLowTierLitMaterials,
    )

    /**
     * Enforce that Filament `View.motionVectorsOptions.enabled` stays `false` whenever temporal
     * effects are suspended or low-tier lit material bundles are active on
     * [DeviceTier.CONSTRAINED], since those bundles filter out `motionVectors` variants.
     */
    fun resolveEffectiveViewMotionVectorsEnabled(
        taaMotionVectorsEnabled: Boolean,
        usesLowTierLitMaterials: Boolean,
        temporalSuspended: Boolean = false,
    ): Boolean = resolveEffectiveViewMotionVectorsEnabledImpl(
        taaMotionVectorsEnabled = taaMotionVectorsEnabled,
        usesLowTierLitMaterials = usesLowTierLitMaterials,
        temporalSuspended = temporalSuspended,
    )

    /**
     * Resolve a single consistent Filament view dithering mode shared between `syncGlow()` and
     * `syncQualityPostOptions()` so a constrained or throttled `NONE` setting is never overwritten
     * back to `TEMPORAL`. The current shared view policy is a hard cap, not a fallback for a missing grading profile.
     */
    fun resolveViewDithering(
        viewQualityDithering: FilamentDithering,
        colorGradingTemporalDitheringEnabled: Boolean,
        cubemapCaptureActive: Boolean = false,
        sharedViewDithering: FilamentDithering = FilamentDithering.TEMPORAL,
        spatialUpscalingActive: Boolean = false,
    ): FilamentDithering = resolveViewDitheringImpl(
        viewQualityDithering = viewQualityDithering,
        colorGradingTemporalDitheringEnabled = colorGradingTemporalDitheringEnabled,
        cubemapCaptureActive = cubemapCaptureActive,
        sharedViewDithering = sharedViewDithering,
        spatialUpscalingActive = spatialUpscalingActive,
    )

    /**
     * Return `true` when [cubemapPoseOverride] transitions across the null/non-null boundary
     * (entering or leaving 360-degree cubemap panorama capture) so quality post-processing options
     * are immediately re-evaluated on the main Filament `View`.
     */
    fun shouldMarkQualityPostDirtyOnCubemapTransition(
        previousPose: CameraPose?,
        nextPose: CameraPose?,
    ): Boolean = shouldMarkQualityPostDirtyOnCubemapTransitionImpl(previousPose = previousPose, nextPose = nextPose)

    /**
     * Resolve whether Filament's main View post-processing stage should be enabled for the active
     * pass and view configuration (bloom, color grading, depth of field, TAA/SSR, view-level
     * features such as dynamic resolution, FXAA, or temporal dithering, or linear world shader
     * output that requires Filament's post-processing `ColorGrading` stage for linear-to-sRGB
     * encoding even when all optional passes are off).
     */
    fun resolveMainViewPostProcessingEnabled(
        bloomEnabled: Boolean,
        colorGradingActive: Boolean,
        dofEnabled: Boolean,
        taaOrSsrRequired: Boolean,
        filamentViewRequiresPostProcessing: Boolean,
        linearOutputRequiresSrgbEncode: Boolean = true,
        postProcessingSupported: Boolean = true,
        vignetteEnabled: Boolean = false,
    ): Boolean = resolveMainViewPostProcessingEnabledImpl(
        bloomEnabled = bloomEnabled,
        colorGradingActive = colorGradingActive,
        dofEnabled = dofEnabled,
        taaOrSsrRequired = taaOrSsrRequired,
        filamentViewRequiresPostProcessing = filamentViewRequiresPostProcessing,
        linearOutputRequiresSrgbEncode = linearOutputRequiresSrgbEncode,
        postProcessingSupported = postProcessingSupported,
        vignetteEnabled = vignetteEnabled,
    )

    fun clampDrawDistance(meters: Float): Float = meters.coerceIn(MIN_DRAW_DISTANCE_METERS, MAX_DRAW_DISTANCE_METERS)

    /**
     * Apply a governor [drawDistanceScale] to the user's configured [userDrawDistanceMeters]
     * without mutating the saved preference, clamping above [MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS]
     * (64 m) whenever the user's draw distance is at least 64 m so nearby avatars and terrain
     * never disappear.
     */
    fun resolveEffectiveDrawDistanceMeters(
        userDrawDistanceMeters: Float,
        drawDistanceScale: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Float = resolveEffectiveDrawDistanceMetersImpl(
        userDrawDistanceMeters = userDrawDistanceMeters,
        drawDistanceScale = drawDistanceScale,
        deviceTier = deviceTier,
    )

    /**
     * Resolve the far plane for frustum culling, avatar skinning ceilings, and projected world
     * labels so remote avatars beyond a governor-reduced world draw distance are not clipped.
     */
    fun resolveFrustumFarDistanceMeters(
        effectiveWorldDrawDistanceMeters: Float,
        effectiveAvatarDrawDistanceMeters: Float?,
        marginMeters: Float = 0f,
    ): Float = resolveFrustumFarDistanceMetersImpl(
        effectiveWorldDrawDistanceMeters = effectiveWorldDrawDistanceMeters,
        effectiveAvatarDrawDistanceMeters = effectiveAvatarDrawDistanceMeters,
        marginMeters = marginMeters,
    )

    fun clampMaxObjects(count: Int): Int = count.coerceIn(MIN_DRAWN_OBJECTS, MAX_DRAWN_OBJECTS)

    /**
     * Apply a governor [drawnObjectsScale] to the user's configured [userMaxDrawnObjects]
     * without mutating the saved preference, clamping above [MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR]
     * (150) so nearby avatars and foreground geometry remain visible under load.
     */
    fun resolveEffectiveMaxDrawnObjects(
        userMaxDrawnObjects: Int,
        drawnObjectsScale: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int = resolveEffectiveMaxDrawnObjectsImpl(
        userMaxDrawnObjects = userMaxDrawnObjects,
        drawnObjectsScale = drawnObjectsScale,
        deviceTier = deviceTier,
    )

    /**
     * Resolve the active runtime Avatar Rendering Cost (ARC) ceiling from the user's configured
     * [userMaxAvatarComplexity], the governor's [avatarComplexityScale], and active [deviceTier],
     * without mutating persisted preferences.
     *
     * - On [DeviceTier.STANDARD] and [DeviceTier.HIGH_END], values `<= 0` represent unlimited (`0`)
     *   and are preserved unchanged.
     * - Under [DeviceTier.CONSTRAINED], values `<= 0` and values above
     *   [DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity] (`35,000`) are clamped to `35,000`
     *   before governor scaling so constrained devices cannot disable the base ARC cap.
     * - Any positive scaled ceiling is floored at [AvatarComplexity.MIN_COMPLEXITY_LIMIT] (`15,000`).
     */
    fun resolveEffectiveMaxAvatarComplexity(
        userMaxAvatarComplexity: Int,
        avatarComplexityScale: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int = resolveEffectiveMaxAvatarComplexityImpl(userMaxAvatarComplexity = userMaxAvatarComplexity, avatarComplexityScale = avatarComplexityScale, deviceTier = deviceTier)

    /**
     * Recompute the effective ARC ceiling and invoke [onChanged] when it differs from
     * [previousEffectiveCeiling] (ignoring an uninitialized sentinel of [Int.MIN_VALUE]).
     */
    inline fun reconcileEffectiveMaxAvatarComplexity(
        previousEffectiveCeiling: Int,
        userMaxAvatarComplexity: Int,
        avatarComplexityScale: Float,
        deviceTier: DeviceTier,
        onChanged: (Int) -> Unit,
    ): Int {
        val next = resolveEffectiveMaxAvatarComplexity(
            userMaxAvatarComplexity = userMaxAvatarComplexity,
            avatarComplexityScale = avatarComplexityScale,
            deviceTier = deviceTier,
        )
        if (previousEffectiveCeiling != Int.MIN_VALUE && next != previousEffectiveCeiling) {
            onChanged(next)
        }
        return next
    }

    fun clampLodFactor(factor: Float): Float = factor.coerceIn(MIN_LOD_FACTOR, MAX_LOD_FACTOR)

    /**
     * Apply a governor [lodScaleMultiplier] to the user's configured [userLodFactor] without
     * mutating saved preferences, clamping to the same `0.25f` runtime floor used by renderers.
     */
    fun resolveEffectiveLodFactor(
        userLodFactor: Float,
        lodScaleMultiplier: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Float = resolveEffectiveLodFactorImpl(
        userLodFactor = userLodFactor,
        lodScaleMultiplier = lodScaleMultiplier,
        deviceTier = deviceTier,
    )

    /**
     * Decide whether an object should cast shadows into the sun/projector shadow maps.
     *
     * Skips shadow casting for:
     * - HUD prims (no lights in the HUD scene)
     * - Distant objects and avatars beyond the tier/budget-scaled shadow horizon or
     *   `drawDistanceMeters * 0.65f`
     * - Tiny props beyond the tier/budget-scaled tiny-object distance that contribute sub-texel shadow noise
     * - Fully transparent / glass prims where all known faces use PBR [AlphaMode.BLEND] or
     *   legacy alpha < 0.35 (when PBR alpha mode is unknown/uncached, falls back to legacy alpha)
     */
    fun shouldCastShadows(
        obj: SimObject,
        hud: Boolean,
        distanceMeters: Float,
        boundingRadiusMeters: Float,
        drawDistanceMeters: Float,
        pbrAlphaModeForFace: ((Int) -> AlphaMode?)? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
        pbrShadowInfoForFace: ((Int) -> PbrFaceShadowInfo?)? = null,
        transparentShadowsEnabled: Boolean = false,
    ): Boolean = shouldCastShadowsImpl(
        obj = obj,
        hud = hud,
        distanceMeters = distanceMeters,
        boundingRadiusMeters = boundingRadiusMeters,
        drawDistanceMeters = drawDistanceMeters,
        pbrAlphaModeForFace = pbrAlphaModeForFace,
        deviceTier = deviceTier,
        budgetTier = budgetTier,
        batterySaverEnabled = batterySaverEnabled,
        pbrShadowInfoForFace = pbrShadowInfoForFace,
        transparentShadowsEnabled = transparentShadowsEnabled,
    )

    /**
     * Resolve the minimum projected screen-space diameter (in pixels) below which distant world
     * objects and non-self avatar attachments are culled by [app.linkpoint.viewer.world.shared.SharedSceneCuller].
     *
     * Scales monotonically with hardware capability and power/thermal pressure:
     * - `HIGH_END` normal: `1.5 px`
     * - `STANDARD` normal: `2.0 px`
     * - `CONSTRAINED` or `ThermalHeadroomTier.PRE_THROTTLE`: `3.0 px`
     * - `ThermalHeadroomTier.THROTTLED` or Battery Saver: `4.0 px`
     */
    fun resolveScreenSizeCullMinPx(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        batterySaverEnabled: Boolean = false,
    ): Float = resolveScreenSizeCullMinPxImpl(deviceTier = deviceTier, thermalTier = thermalTier, batterySaverEnabled = batterySaverEnabled)

    /** Resolved CPU and GPU avatar skinning cutoff distances for the active device, budget, and power state. */
    data class AvatarSkinDistances(
        val cpuDistanceMeters: Float,
        val gpuDistanceMeters: Float,
    ) {
        val cpuDistanceSq: Float
            get() = cpuDistanceMeters * cpuDistanceMeters

        val gpuDistanceSq: Float
            get() = gpuDistanceMeters * gpuDistanceMeters

        fun activeDistanceMeters(gpuSkinningEnabled: Boolean): Float = if (gpuSkinningEnabled) gpuDistanceMeters else cpuDistanceMeters

        /**
         * Returns a copy whose CPU and GPU cutoff distances are clamped to [maxDistanceMeters]
         * when it is a finite non-negative limit (e.g. `effectiveAvatarDrawDistanceMeters`).
         */
        fun clampedToMaxDistance(maxDistanceMeters: Float?): AvatarSkinDistances {
            val limit = maxDistanceMeters?.takeIf { it.isFinite() && it >= 0f } ?: return this
            return AvatarSkinDistances(
                cpuDistanceMeters = minOf(cpuDistanceMeters, limit),
                gpuDistanceMeters = minOf(gpuDistanceMeters, limit),
            )
        }
    }

    /**
     * Resolve effective CPU and GPU avatar skinning distance limits from hardware tier, adaptive
     * frame governor budget tier, Battery Saver state, and active draw distance.
     *
     * - Normal `STANDARD` and `HIGH_END` sessions without `BudgetTier.CONSERVE` or Battery Saver
     *   retain the full 48 m CPU and 96 m GPU limits when draw distance permits.
     * - `DeviceTier.CONSTRAINED`, `BudgetTier.CONSERVE`, and `batterySaverEnabled` scale both
     *   limits down while preserving minimum floors (16 m CPU / 24 m GPU, bounded by
     *   [drawDistanceMeters]) so nearby avatars stay animated.
     * - Both resolved distances are clamped to [drawDistanceMeters].
     */
    fun resolveAvatarSkinDistances(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
        drawDistanceMeters: Float = DEFAULT_DRAW_DISTANCE_METERS,
        baseCpuDistanceMeters: Float = AVATAR_SKIN_BASE_CPU_DISTANCE_METERS,
        baseGpuDistanceMeters: Float = AVATAR_SKIN_BASE_GPU_DISTANCE_METERS,
        degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
    ): AvatarSkinDistances = resolveAvatarSkinDistancesImpl(
        deviceTier = deviceTier,
        budgetTier = budgetTier,
        batterySaverEnabled = batterySaverEnabled,
        drawDistanceMeters = drawDistanceMeters,
        baseCpuDistanceMeters = baseCpuDistanceMeters,
        baseGpuDistanceMeters = baseGpuDistanceMeters,
        degradationPriority = degradationPriority,
    )

    /**
     * Resolve the minimum dynamic-resolution scale factor for Filament's `DynamicResolutionOptions`.
     * Lower draw/object budgets scale slightly more aggressively under GPU load.
     */
    fun dynamicResolutionMinScale(drawDistanceMeters: Float, maxDrawnObjects: Int): Float = dynamicResolutionMinScaleImpl(drawDistanceMeters = drawDistanceMeters, maxDrawnObjects = maxDrawnObjects)

    /**
     * Resolve the active 3D render resolution profile for Filament.
     *
     * - When [pictureInPictureMode] is active: caps 3D render resolution at [PIP_MAX_RES_SCALE]
     *   (65% linear) with a floor of [PIP_MIN_RES_SCALE] (50%), lightweight upscaling, and optional
     *   post-FX capped to minimize battery and thermal draw while multitasking.
     * - [ThermalHeadroomTier.NORMAL]: full quality and target refresh rate (respecting user dynamic-res toggle).
     * - [ThermalHeadroomTier.PRE_THROTTLE] (`0.75f..0.90f`): steps down dynamic resolution ceiling by 10%
     *   ([THERMAL_PRE_THROTTLE_MAX_RES_SCALE]) and caps optional post-FX before OS throttling triggers.
     * - [ThermalHeadroomTier.THROTTLED] (`>= 0.90f` or `THERMAL_STATUS_MODERATE`) or [batterySaverEnabled]:
     *   engages full thermal/eco protection capped at [THERMAL_PROTECT_MAX_RES_SCALE] (72% linear / ~52%
     *   fragment fill-rate) with a floor of [THERMAL_PROTECT_MIN_RES_SCALE] (50%), lightweight upscaling,
     *   and optional post-FX capped.
     */
    fun resolveRenderResolutionProfile(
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
    ): RenderResolutionProfile = resolveRenderResolutionProfileImpl(dynamicResolutionEnabled = dynamicResolutionEnabled, drawDistanceMeters = drawDistanceMeters, maxDrawnObjects = maxDrawnObjects, batterySaverEnabled = batterySaverEnabled, pictureInPictureMode = pictureInPictureMode, thermalTier = thermalTier, governorMaxScale = governorMaxScale, governorMinScale = governorMinScale, deviceTier = deviceTier, gameMode = gameMode, dynamicResolutionSupported = dynamicResolutionSupported)

    /**
     * Pure frame-pacing gate for [android.view.Choreographer.FrameCallback].
     *
     * When [batterySaverEnabled] is `true`, skips intermediate display vsyncs so 3D scene
     * updates and Filament rendering stay capped at [BATTERY_SAVER_TARGET_FPS] (30 FPS) across
     * 60 Hz, 90 Hz, and 120 Hz mobile displays. Uses a 2 ms tolerance so normal vsync jitter
     * does not drop steady 60 Hz pacing to 20 FPS.
     */
    fun shouldRenderFrame(
        frameTimeNanos: Long,
        lastRenderedFrameNanos: Long,
        batterySaverEnabled: Boolean,
        capturingCubemap: Boolean = false,
    ): Boolean = shouldRenderFrameImpl(frameTimeNanos = frameTimeNanos, lastRenderedFrameNanos = lastRenderedFrameNanos, batterySaverEnabled = batterySaverEnabled, capturingCubemap = capturingCubemap)

    /**
     * Detect which SL [GraphicsPreset] matches the current settings for [scope], or `null` if
     * customized. Under [GraphicsPresetApplyScope.ALL], all 24 [GraphicsQualitySnapshot] fields
     * are evaluated; under [GraphicsPresetApplyScope.WORLD_ONLY], only the 20 world fields are
     * compared; under [GraphicsPresetApplyScope.AVATAR_ONLY], only the 4 avatar fields are compared.
     */
    fun matchingPreset(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): GraphicsPreset? = GraphicsPresetMatching.matchingPreset(
        snapshot,
        scope = scope,
        excludeAntiAliasing = excludeAntiAliasing,
        maxAllowedTextureDimension = maxAllowedTextureDimension,
    )

    /**
     * Detect which SL [GraphicsPreset] matches the world-graphics fields of [snapshot], ignoring
     * decoupled avatar fidelity settings and excluding anti-aliasing when [activeBackend] is
     * [RenderEngineBackend.OPENGL_ES].
     */
    fun matchingWorldPreset(
        snapshot: GraphicsQualitySnapshot,
        activeBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
        maxAllowedTextureDimension: Int? = null,
    ): GraphicsPreset? = matchingPreset(
        snapshot,
        scope = GraphicsPresetApplyScope.WORLD_ONLY,
        excludeAntiAliasing = activeBackend == RenderEngineBackend.OPENGL_ES,
        maxAllowedTextureDimension = maxAllowedTextureDimension,
    )

    /**
     * Estimate the nearest SL quality slider step (0..6) for display when settings are customized.
     */
    fun nearestPresetLevel(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): Int = GraphicsPresetMatching.nearestPresetLevel(
        snapshot,
        scope = scope,
        excludeAntiAliasing = excludeAntiAliasing,
        maxAllowedTextureDimension = maxAllowedTextureDimension,
    )

    /**
     * Streaming priority tier for 3D scene candidate ordering:
     * - `0`: Own avatar and own body attachments (always stream/build first)
     * - `1`: Nearby other avatars and their body attachments (within [PRIORITY_AVATAR_RANGE_METERS])
     * - `2`: World prims/meshes and distant avatars
     */
    fun avatarStreamingPriorityTier(
        isAvatar: Boolean,
        isSelfAvatar: Boolean,
        isBodyAttachment: Boolean,
        isSelfAttachment: Boolean,
        distSq: Float,
    ): Int = avatarStreamingPriorityTierImpl(isAvatar = isAvatar, isSelfAvatar = isSelfAvatar, isBodyAttachment = isBodyAttachment, isSelfAttachment = isSelfAttachment, distSq = distSq)

    /** Scene-sync polling interval: faster while meshes or textures are still streaming in. */
    fun syncIntervalNanos(hasPendingStreams: Boolean): Long = if (hasPendingStreams) STREAMING_SYNC_INTERVAL_NS else IDLE_SYNC_INTERVAL_NS

    /**
     * Filament material shader path selected for a single non-avatar face from [ResolvedFaceAlpha],
     * shared identically by [WorldRenderer] and [faceRequiresCpuSkinning] so GPU skinning
     * eligibility and material-instance dispatch can never diverge.
     */
    enum class FilamentFaceShader {
        HIDDEN,
        OPAQUE_LIT,
        MASKED_LIT,
        BLEND_LIT,
        REFRACTIVE_LIT,
        REFRACTIVE_THIN_LIT,
        UNLIT_OPAQUE,
        UNLIT_MASK,
        UNLIT_BLEND,
    }

    /**
     * Map [resolvedAlpha] plus [fullbright], [glow], [hud], and [allowLitBlend] to the exact
     * Filament shader path.
     *
     * Static and GPU-skinned faces share the same canonical core materials (`prim_lit`,
     * `prim_lit_mask`, `prim_lit_blend`, `prim`, `prim_mask`, `prim_blend`) because Filament
     * compiles GPU skinning variants into every `vertexDomain : object` material automatically.
     *
     * - HUD faces always use the unlit HUD path (`prim`, `prim_mask`, or `prim_blend`).
     * - `HIDDEN` faces use masked discard (`prim_lit_mask`).
     * - `OPAQUE` faces use `prim_lit` unless `fullbright` forces unlit opaque (`prim`).
     * - `MASK` faces use `prim_lit_mask` (including glowing masks via `uGlow` emissive additive)
     *   unless `fullbright` routes them to the unlit masked shader (`prim_mask`).
     * - `BLEND` faces route to `prim_lit_blend` when not `fullbright` and [allowLitBlend] is true,
     *   falling back to `prim_blend` otherwise (e.g. fullbright faces or Battery Saver / Low-tier
     *   overdraw budget override).
     */
    fun selectFilamentFaceShader(
        resolvedAlpha: ResolvedFaceAlpha,
        fullbright: Boolean,
        glow: Float = 0f,
        hud: Boolean = false,
        allowLitBlend: Boolean = true,
        allowLit: Boolean = true,
        isUnlit: Boolean = false,
        transmissionFactor: Float = 0f,
        allowLitRefraction: Boolean = false,
        thicknessFactor: Float = 0f,
    ): FilamentFaceShader = selectFilamentFaceShaderImpl(resolvedAlpha = resolvedAlpha, fullbright = fullbright, glow = glow, hud = hud, allowLitBlend = allowLitBlend, allowLit = allowLit, isUnlit = isUnlit, transmissionFactor = transmissionFactor, allowLitRefraction = allowLitRefraction, thicknessFactor = thicknessFactor)

    /**
     * Whether a single rigged mesh face requires CPU skinning.
     *
     * Uses the shared [AlphaResolver] and [selectFilamentFaceShader] policy so GPU skinning
     * eligibility agrees with [WorldRenderer] for every combination of `isBom`, glTF PBR
     * [AlphaMode], and legacy [LegacyAlphaMode]. A face only falls back to CPU skinning when
     * the specific skinned shader variant it needs failed to compile or is unavailable.
     */
    fun faceRequiresCpuSkinning(
        fullbright: Boolean,
        alpha: Float,
        isInvisible: Boolean,
        isBom: Boolean,
        textureHasAlpha: Boolean,
        textureFullyTransparent: Boolean,
        alphaMode: AlphaMode? = null,
        glow: Float = 0f,
        hasMaskedSkinnedShader: Boolean = true,
        hasUnlitSkinnedShader: Boolean = true,
        legacyAlphaMode: LegacyAlphaMode? = null,
        legacyAlphaCutoff: Float = 0f,
        pbrAlphaCutoff: Float = 0.5f,
        hasBlendSkinnedShader: Boolean = true,
        allowLitBlend: Boolean = true,
        isUnlit: Boolean = false,
    ): Boolean = faceRequiresCpuSkinningImpl(fullbright = fullbright, alpha = alpha, isInvisible = isInvisible, isBom = isBom, textureHasAlpha = textureHasAlpha, textureFullyTransparent = textureFullyTransparent, alphaMode = alphaMode, glow = glow, hasMaskedSkinnedShader = hasMaskedSkinnedShader, hasUnlitSkinnedShader = hasUnlitSkinnedShader, legacyAlphaMode = legacyAlphaMode, legacyAlphaCutoff = legacyAlphaCutoff, pbrAlphaCutoff = pbrAlphaCutoff, hasBlendSkinnedShader = hasBlendSkinnedShader, allowLitBlend = allowLitBlend, isUnlit = isUnlit)

    /**
     * Resolved Filament entity render priority and water-reflection caster layer mask derived
     * from an entity's per-face shader paths.
     */
    data class EntityBlendRenderState(
        val hasBlend: Boolean,
        val allBlend: Boolean,
        val priority: Int,
        /** Water reflection layer-mask values, or `null` when mirror layer ownership must be preserved. */
        val waterLayerMaskValues: Int?,
    )

    const val SHADER_PATH_PRIM_BLEND = "prim_blend"
    const val SHADER_PATH_PRIM_LIT_BLEND = "prim_lit_blend"
    const val SHADER_PATH_PRIM_BLEND_2PASS = "prim_blend_2pass"
    const val SHADER_PATH_PRIM_LIT_BLEND_2PASS = "prim_lit_blend_2pass"
    const val SHADER_PATH_PRIM_BLEND_HIGHLIGHT = "prim_blend_highlight"
    const val SHADER_PATH_PRIM_LIT_EXT = "prim_lit_ext"
    const val SHADER_PATH_PRIM_LIT_EXT_MASK = "prim_lit_ext_mask"
    const val SHADER_PATH_PRIM_LIT_EXT_BLEND = "prim_lit_ext_blend"
    const val SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS
    const val SHADER_PATH_PRIM_LIT_EXT_PROBE = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE
    const val SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK
    const val SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND
    const val SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS
    const val SHADER_PATH_PRIM_LIT_EXT_PROJ = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ
    const val SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK
    const val SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND
    const val SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS
    const val SHADER_PATH_PRIM_LIT_EXT_FL2 = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2
    const val SHADER_PATH_PRIM_LIT_EXT_FL2_MASK = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK
    const val SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND
    const val SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS
    const val SHADER_PATH_PRIM_LIT_EXT_FL3 = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3
    const val SHADER_PATH_PRIM_LIT_EXT_FL3_MASK = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK
    const val SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND
    const val SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS = RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS

    /**
     * Whether lit translucent blending (`prim_lit_blend` / `prim_lit_blend_2pass`) is permitted
     * under the current power, frame-budget, device-tier, and material-readiness state. Falls
     * back to unlit `prim_blend` when Battery Saver, [AdaptiveFrameGovernor.BudgetTier.CONSERVE],
     * a constrained [RenderTierPolicy] (`!tierPolicy.allowLitBlend`), or an unloaded
     * `prim_lit_blend` material (`!primLitBlendReady`) is active.
     */
    fun isLitBlendAllowed(
        batterySaverActive: Boolean,
        budgetTier: AdaptiveFrameGovernor.BudgetTier,
        tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
        primLitBlendReady: Boolean = true,
    ): Boolean = isLitBlendAllowedImpl(batterySaverActive = batterySaverActive, budgetTier = budgetTier, tierPolicy = tierPolicy, primLitBlendReady = primLitBlendReady)

    /**
     * Whether two-pass double-sided blending (`prim_lit_blend_2pass` / `prim_blend_2pass`) is
     * permitted under the current power, frame-budget, device-tier, thermal-pressure, and
     * material-readiness state. Falls back to single-pass blend materials when Battery Saver,
     * [AdaptiveFrameGovernor.BudgetTier.CONSERVE], `!tierPolicy.allowTwoPassBlend`, elevated or
     * throttling [thermalPressure], or a required unloaded two-pass blend material
     * (`!primBlend2PassReady`, or `litBlendAllowed && !primLitBlend2PassReady`) is active.
     */
    fun isTwoPassBlendAllowed(
        batterySaverActive: Boolean,
        budgetTier: AdaptiveFrameGovernor.BudgetTier,
        tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        primBlend2PassReady: Boolean = true,
        primLitBlend2PassReady: Boolean = true,
        litBlendAllowed: Boolean = true,
    ): Boolean = isTwoPassBlendAllowedImpl(batterySaverActive = batterySaverActive, budgetTier = budgetTier, tierPolicy = tierPolicy, thermalPressure = thermalPressure, primBlend2PassReady = primBlend2PassReady, primLitBlend2PassReady = primLitBlend2PassReady, litBlendAllowed = litBlendAllowed)

    /**
     * Whether lit screen-space refraction (`prim_lit_refract`) is permitted under the current
     * post-processing, power, thermal, frame-budget, device-tier, and material-readiness state.
     */
    fun isLitRefractionAllowed(
        postProcessingSupported: Boolean,
        batterySaverActive: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
        primLitRefractReady: Boolean = true,
        thermalThrottling: Boolean = false,
        primLitRefractThinReady: Boolean = primLitRefractReady,
    ): Boolean = isLitRefractionAllowedImpl(postProcessingSupported = postProcessingSupported, batterySaverActive = batterySaverActive, budgetTier = budgetTier, tierPolicy = tierPolicy, primLitRefractReady = primLitRefractReady, thermalThrottling = thermalThrottling, primLitRefractThinReady = primLitRefractThinReady)

    /**
     * Whether dedicated Filament subsurface avatar skin rendering (`avatar_skin_sss` /
     * `avatar_skin_sss_mask`) is permitted under the active [tierPolicy], power mode,
     * [AdaptiveFrameGovernor.BudgetTier], thermal state, and material readiness.
     */
    fun isAvatarSkinSubsurfaceAllowed(
        tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
        materialReady: Boolean = true,
        batterySaverActive: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        thermalThrottling: Boolean = false,
    ): Boolean = isAvatarSkinSubsurfaceAllowedImpl(tierPolicy = tierPolicy, materialReady = materialReady, batterySaverActive = batterySaverActive, budgetTier = budgetTier, thermalThrottling = thermalThrottling)

    /**
     * Whether attaching the optional or tier-deferred material [materialName] via
     * `WorldRenderer.attachOptionalMaterial` must trigger `forceSync = true` so existing
     * scene faces re-evaluate their shader binding on the next sync pass.
     */
    fun shouldForceSyncOnOptionalMaterialAttach(materialName: String): Boolean = shouldForceSyncOnOptionalMaterialAttachImpl(materialName)

    /** Resolve the effective lit shader label across extended PBR FL3/FL2/projector/probe/anisotropy variants. */
    fun selectLitExtShaderPath(
        baseShaderPath: String,
        hasExtendedTexture: Boolean,
        extMaterialReady: Boolean,
        hasAnisotropyTexture: Boolean = false,
        extProbeMaterialReady: Boolean = false,
        hasActiveProjector: Boolean = false,
        extProjMaterialReady: Boolean = false,
        extTwoPassMaterialReady: Boolean = extMaterialReady,
        extProbeTwoPassMaterialReady: Boolean = extProbeMaterialReady,
        extProjTwoPassMaterialReady: Boolean = extProjMaterialReady,
        supportsFeatureLevel2: Boolean = false,
        hasLocalProbe: Boolean = false,
        extFl2MaterialReady: Boolean = false,
        extFl2TwoPassMaterialReady: Boolean = extFl2MaterialReady,
        supportsFeatureLevel3: Boolean = false,
        hasProjectorShadows: Boolean = false,
        extFl3MaterialReady: Boolean = false,
        extFl3TwoPassMaterialReady: Boolean = extFl3MaterialReady,
    ): String = selectLitExtShaderPathImpl(
        baseShaderPath = baseShaderPath,
        hasExtendedTexture = hasExtendedTexture,
        extMaterialReady = extMaterialReady,
        hasAnisotropyTexture = hasAnisotropyTexture,
        extProbeMaterialReady = extProbeMaterialReady,
        hasActiveProjector = hasActiveProjector,
        extProjMaterialReady = extProjMaterialReady,
        extTwoPassMaterialReady = extTwoPassMaterialReady,
        extProbeTwoPassMaterialReady = extProbeTwoPassMaterialReady,
        extProjTwoPassMaterialReady = extProjTwoPassMaterialReady,
        supportsFeatureLevel2 = supportsFeatureLevel2,
        hasLocalProbe = hasLocalProbe,
        extFl2MaterialReady = extFl2MaterialReady,
        extFl2TwoPassMaterialReady = extFl2TwoPassMaterialReady,
        supportsFeatureLevel3 = supportsFeatureLevel3,
        hasProjectorShadows = hasProjectorShadows,
        extFl3MaterialReady = extFl3MaterialReady,
        extFl3TwoPassMaterialReady = extFl3TwoPassMaterialReady,
    )

    /**
     * Whether [path] is a Filament alpha-blended shader path, including two-pass double-sided
     * variants (`prim_blend_2pass`, `prim_lit_blend_2pass`), extended lit blend (`prim_lit_ext_blend*`,
     * `prim_lit_ext_probe_blend*`, `prim_lit_ext_proj_blend*`, `prim_lit_ext_fl2_blend*`), and the
     * unlit Highlight Transparent diagnostic shader (`prim_blend_highlight`).
     */
    fun isBlendShaderPath(path: String): Boolean = isBlendShaderPathImpl(path)

    /**
     * Partitioning plan for a multi-face Filament renderable.
     *
     * - All-opaque/masked objects keep a single primary entity at [FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD]
     *   with [WaterRenderLayers.CASTER_LAYER_VALUES].
     * - All-blend objects keep a single primary entity at [FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES]
     *   with [WaterRenderLayers.NON_CASTER_LAYER_VALUES].
     * - Mixed-face world objects split into an opaque/masked primary entity at
     *   [FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD] (`CASTER_LAYER_VALUES`) and a companion
     *   blended entity at [FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES]
     *   (`NON_CASTER_LAYER_VALUES`).
     * - HUD prims are never split and keep `waterLayerMaskValues == null`.
     */
    data class SplitRenderablePlan(
        val primaryFaceIndices: IntArray,
        val blendFaceIndices: IntArray,
        val isMixed: Boolean,
        val primaryPriority: Int,
        val primaryWaterLayerMaskValues: Int?,
        val blendPriority: Int?,
        val blendWaterLayerMaskValues: Int?,
    ) {
        fun matchesPartition(primary: IntArray, blend: IntArray): Boolean = primaryFaceIndices.contentEquals(primary) &&
            blendFaceIndices.contentEquals(blend)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SplitRenderablePlan) return false
            return primaryFaceIndices.contentEquals(other.primaryFaceIndices) &&
                blendFaceIndices.contentEquals(other.blendFaceIndices) &&
                isMixed == other.isMixed &&
                primaryPriority == other.primaryPriority &&
                primaryWaterLayerMaskValues == other.primaryWaterLayerMaskValues &&
                blendPriority == other.blendPriority &&
                blendWaterLayerMaskValues == other.blendWaterLayerMaskValues
        }

        override fun hashCode(): Int {
            var result = primaryFaceIndices.contentHashCode()
            result = 31 * result + blendFaceIndices.contentHashCode()
            result = 31 * result + isMixed.hashCode()
            result = 31 * result + primaryPriority
            result = 31 * result + (primaryWaterLayerMaskValues ?: 0)
            result = 31 * result + (blendPriority ?: 0)
            result = 31 * result + (blendWaterLayerMaskValues ?: 0)
            return result
        }
    }

    /**
     * Partitioning plan for a classic system avatar body splitting head/eyes faces
     * (`HEAD_BAKED`, `EYES_BAKED`) into a companion Filament renderable entity (`headEntity`)
     * so `HIDE_HEAD_ONLY` mouselook can move the head onto [WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER]
     * without hiding it from mirrors, water reflections, or local reflection probes.
     */
    data class ClassicAvatarHeadSplitPlan(
        val bodyFaceIndices: IntArray,
        val headFaceIndices: IntArray,
    ) {
        val isSplit: Boolean
            get() = bodyFaceIndices.isNotEmpty() && headFaceIndices.isNotEmpty()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ClassicAvatarHeadSplitPlan) return false
            return bodyFaceIndices.contentEquals(other.bodyFaceIndices) &&
                headFaceIndices.contentEquals(other.headFaceIndices)
        }

        override fun hashCode(): Int {
            var result = bodyFaceIndices.contentHashCode()
            result = 31 * result + headFaceIndices.contentHashCode()
            return result
        }
    }

    /** Returns `true` when [bakedSlot] is a classic avatar head or eyes slot (`HEAD_BAKED` / `EYES_BAKED`). */
    fun isClassicAvatarHeadFace(bakedSlot: Int): Boolean = bakedSlot == app.linkpoint.core.scene.AvatarTextureSlots.HEAD_BAKED ||
        bakedSlot == app.linkpoint.core.scene.AvatarTextureSlots.EYES_BAKED

    /**
     * Partition classic avatar face indices into body faces and head/eyes faces (`HEAD_BAKED`,
     * `EYES_BAKED`). When no head faces or no body faces exist, [ClassicAvatarHeadSplitPlan.isSplit]
     * is `false` and all faces stay on the primary entity.
     */
    fun resolveClassicAvatarHeadSplitPlan(bakedSlots: IntArray): ClassicAvatarHeadSplitPlan = resolveClassicAvatarHeadSplitPlanImpl(bakedSlots)

    /**
     * Resolve how an entity's faces should be partitioned across its primary renderable and
     * optional companion blended renderable.
     */
    fun resolveSplitRenderablePlan(
        shaderPaths: Array<String>,
        isMirror: Boolean = false,
        hud: Boolean = false,
    ): SplitRenderablePlan = resolveSplitRenderablePlanImpl(shaderPaths = shaderPaths, isMirror = isMirror, hud = hud)

    /**
     * Pure-Kotlin lifecycle synchronizer shared by `WorldRenderer`, `AvatarRenderer`, and JVM
     * lifecycle tests so primary, companion blended, and companion classic-head entities stay in
     * lockstep across repartitioning, transforms, visibility, GPU skinning, shadow flags, AABBs,
     * and teardown.
     */
    object SplitRenderableLifecycle {
        data class SyncResult(
            val blendEntity: Int,
            val primaryFaceIndices: IntArray,
            val blendFaceIndices: IntArray,
            val rebuilt: Boolean,
        )

        /**
         * Synchronize primary and companion blended entities for a dynamic `Drawn` object against
         * [plan]. Rebuilds renderable components only when the face partition changes; otherwise
         * updates priority and water-reflection layer masks in place.
         */
        fun syncDrawnSplit(
            primaryEntity: Int,
            currentBlendEntity: Int,
            currentPrimaryFaceIndices: IntArray,
            currentBlendFaceIndices: IntArray,
            plan: SplitRenderablePlan,
            hiddenInScene: Boolean,
            createCompanionEntity: () -> Int,
            destroyCompanionEntity: (Int) -> Unit,
            rebuildRenderable: (entity: Int, faceIndices: IntArray, priority: Int, waterLayerMaskValues: Int?, addToScene: Boolean) -> Unit,
            updatePriorityAndLayer: (entity: Int, priority: Int, waterLayerMaskValues: Int?) -> Unit,
            applyCompanionTransform: (Int) -> Unit,
            syncSkinningBones: (Int) -> Unit,
        ): SyncResult = syncDrawnSplitImpl(
            primaryEntity = primaryEntity,
            currentBlendEntity = currentBlendEntity,
            currentPrimaryFaceIndices = currentPrimaryFaceIndices,
            currentBlendFaceIndices = currentBlendFaceIndices,
            plan = plan,
            hiddenInScene = hiddenInScene,
            createCompanionEntity = createCompanionEntity,
            destroyCompanionEntity = destroyCompanionEntity,
            rebuildRenderable = rebuildRenderable,
            updatePriorityAndLayer = updatePriorityAndLayer,
            applyCompanionTransform = applyCompanionTransform,
            syncSkinningBones = syncSkinningBones,
        )

        /**
         * Resolve whether a split renderable entity should cast shadows.
         *
         * When [transparentShadowsEnabled] is true, companion blended entities
         * (`isCompanionBlendEntity = true`) and all-PBR-blend primary entities inherit
         * [objectCastShadows] so Filament `transparentShadow : true` shaders cast alpha-modulated
         * shadows. When [transparentShadowsEnabled] is false (such as under
         * [AdaptiveFrameGovernor.BudgetTier.CONSERVE], Battery Saver, or
         * [DeviceTier.CONSTRAINED]), companion blend entities and all-PBR-blend primary entities
         * disable shadow casting.
         */
        fun resolveEntityCastShadows(
            isCompanionBlendEntity: Boolean,
            objectCastShadows: Boolean,
            allFacesPbrBlend: Boolean = false,
            transparentShadowsEnabled: Boolean = false,
        ): Boolean {
            if (!objectCastShadows) return false
            if (isCompanionBlendEntity || allFacesPbrBlend) return transparentShadowsEnabled
            return true
        }

        fun forEachEntity(
            primaryEntity: Int,
            blendEntity: Int,
            headEntity: Int = 0,
            action: (Int) -> Unit,
        ) {
            if (primaryEntity != 0) action(primaryEntity)
            if (blendEntity != 0) action(blendEntity)
            if (headEntity != 0) action(headEntity)
        }

        fun destroyEntities(
            primaryEntity: Int,
            blendEntity: Int,
            headEntity: Int = 0,
            destroyEntity: (Int) -> Unit,
        ) {
            if (headEntity != 0) destroyEntity(headEntity)
            if (blendEntity != 0) destroyEntity(blendEntity)
            if (primaryEntity != 0) destroyEntity(primaryEntity)
        }

        /**
         * Destroys [headEntity], [blendEntity], and [primaryEntity] (removing from scene and
         * destroying their renderable components) strictly BEFORE invoking [destroySkinningBuffer]
         * so Filament never observes a live renderable referencing a freed `SkinningBuffer`.
         */
        fun destroyEntitiesAndSkinningBuffer(
            primaryEntity: Int,
            blendEntity: Int,
            headEntity: Int = 0,
            destroyEntity: (Int) -> Unit,
            destroySkinningBuffer: () -> Unit,
        ) {
            destroyEntities(primaryEntity, blendEntity, headEntity, destroyEntity)
            destroySkinningBuffer()
        }
    }

    /** Dynamic per-primitive `blendOrder` solver for multi-face transparent Filament renderables. */
    val DynamicBlendOrder: app.linkpoint.viewer.world.DynamicBlendOrder
        get() = app.linkpoint.viewer.world.DynamicBlendOrder

    /**
     * Whether a Battery Saver / budget-tier / device-tier / thermal-pressure `allowLitBlend` or
     * `allowTwoPassBlend` transition should trigger a material rebind for a face currently bound
     * with [appliedShaderPath]. Faces already using the unlit `"prim_blend_highlight"` path do not
     * depend on `allowLitBlend` or `allowTwoPassBlend`.
     */
    fun shouldRebindForBlendTierChange(
        appliedLitBlendAllowed: Boolean,
        allowLitBlend: Boolean,
        appliedShaderPath: String,
        appliedTwoPassBlendAllowed: Boolean = true,
        allowTwoPassBlend: Boolean = appliedTwoPassBlendAllowed,
    ): Boolean = shouldRebindForBlendTierChangeImpl(appliedLitBlendAllowed = appliedLitBlendAllowed, allowLitBlend = allowLitBlend, appliedShaderPath = appliedShaderPath, appliedTwoPassBlendAllowed = appliedTwoPassBlendAllowed, allowTwoPassBlend = allowTwoPassBlend)

    /**
     * Returns whether [shaderPath] binds an opaque or alpha-masked core/extended lit instance
     * that must rebind when `coreLitMaterialGeneration` advances or tier downgrades retire
     * extended-PBR variants.
     */
    fun isCoreLitShaderPath(shaderPath: String): Boolean = shaderPath == "prim_lit" ||
        shaderPath == "prim_lit_mask" ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_MASK ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_PROBE ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_PROJ ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_FL2 ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_FL2_MASK ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_FL3 ||
        shaderPath == SHADER_PATH_PRIM_LIT_EXT_FL3_MASK ||
        shaderPath == "prim_lit_jelly" ||
        shaderPath == "prim_lit_fallback" ||
        shaderPath == "uninitialized"

    /**
     * Whether a face currently bound with [appliedShaderPath] at [appliedCoreLitGeneration] must
     * bypass cached face-refresh skip checks and rebind against [currentCoreLitGeneration].
     */
    fun shouldRebindForCoreLitMaterialGenerationChange(
        appliedCoreLitGeneration: Int,
        currentCoreLitGeneration: Int,
        appliedShaderPath: String,
    ): Boolean = shouldRebindForCoreLitMaterialGenerationChangeImpl(appliedCoreLitGeneration = appliedCoreLitGeneration, currentCoreLitGeneration = currentCoreLitGeneration, appliedShaderPath = appliedShaderPath)

    /**
     * Whether an offline renderer's drawn scene should be marked dirty to rebuild renderables
     * against newly swapped core lit material bundles.
     */
    fun shouldMarkOfflineSceneDirtyForCoreLitSwap(
        appliedCoreLitGeneration: Int,
        currentCoreLitGeneration: Int,
    ): Boolean = shouldMarkOfflineSceneDirtyForCoreLitSwapImpl(appliedCoreLitGeneration = appliedCoreLitGeneration, currentCoreLitGeneration = currentCoreLitGeneration)

    /**
     * Compute Filament entity render priority and water reflection caster layer-mask values from
     * the entity's applied per-face shader paths. Mirror reflection probes keep their dedicated
     * mirror layer ownership (`waterLayerMaskValues == null`).
     */
    fun resolveEntityBlendRenderState(
        shaderPaths: Array<String>,
        isMirror: Boolean = false,
    ): EntityBlendRenderState = resolveEntityBlendRenderStateImpl(shaderPaths = shaderPaths, isMirror = isMirror)

    /**
     * Unified pure-Kotlin highlight predicate for Filament's Highlight Transparent debug pass.
     *
     * Used by both the cache check and bind step in [WorldRenderer.refreshTextures] so both sides
     * resolve blend and hidden eligibility identically through [AlphaResolver.resolve] and
     * [selectFilamentFaceShader] without per-frame material churn.
     */
    fun shouldHighlightTransparentFace(
        highlightTransparent: Boolean,
        hud: Boolean = false,
        isMirror: Boolean = false,
        isInvisibleTexture: Boolean = false,
        faceAlpha: Float = 1f,
        isBom: Boolean = false,
        textureHasAlpha: Boolean = false,
        textureFullyTransparent: Boolean = false,
        pbrAlphaMode: AlphaMode? = null,
        pbrAlphaCutoff: Float = 0.5f,
        legacyAlphaMode: LegacyAlphaMode? = null,
        legacyAlphaCutoff: Float = 0f,
        fullbright: Boolean = false,
        glow: Float = 0f,
        allowLitBlend: Boolean = true,
    ): Boolean = shouldHighlightTransparentFaceImpl(highlightTransparent = highlightTransparent, hud = hud, isMirror = isMirror, isInvisibleTexture = isInvisibleTexture, faceAlpha = faceAlpha, isBom = isBom, textureHasAlpha = textureHasAlpha, textureFullyTransparent = textureFullyTransparent, pbrAlphaMode = pbrAlphaMode, pbrAlphaCutoff = pbrAlphaCutoff, legacyAlphaMode = legacyAlphaMode, legacyAlphaCutoff = legacyAlphaCutoff, fullbright = fullbright, glow = glow, allowLitBlend = allowLitBlend)

    /**
     * Whether a non-HUD prim or attachment face should be completely hidden (discarded via
     * masked `INVISIBLE_APPEARANCE`) rather than drawn opaque or alpha-blended. Delegates to
     * [AlphaResolver.shouldHideTransparentFace].
     */
    fun shouldHideTransparentFace(
        hud: Boolean,
        isInvisibleTexture: Boolean,
        alpha: Float,
        isBom: Boolean,
        pbrAlphaMode: AlphaMode?,
        textureFullyTransparent: Boolean = false,
        legacyAlphaMode: LegacyAlphaMode? = null,
    ): Boolean = shouldHideTransparentFaceImpl(hud = hud, isInvisibleTexture = isInvisibleTexture, alpha = alpha, isBom = isBom, pbrAlphaMode = pbrAlphaMode, textureFullyTransparent = textureFullyTransparent, legacyAlphaMode = legacyAlphaMode)

    /**
     * Pre-texture-lookup highlight and blend-tier evaluation for a face in
     * `WorldRenderer.refreshTextures`.
     */
    data class EarlyRefreshFaceGuard(
        val wantEarlyHighlight: Boolean,
        val blendTierChanged: Boolean,
    )

    /**
     * Evaluate transparent-highlight eligibility and lit-blend tier changes before texture lookup
     * in `WorldRenderer.refreshTextures`.
     *
     * - [EarlyRefreshFaceGuard.wantEarlyHighlight] is `true` when [highlightTransparent] is enabled
     *   and the face is statically hidden, semi-transparent (`faceAlpha < 0.99f`), currently using
     *   a blend shader path (including `"prim_blend_highlight"`), or already highlighted.
     * - [EarlyRefreshFaceGuard.blendTierChanged] delegates to [shouldRebindForBlendTierChange] so
     *   `"prim_blend"` and `"prim_lit_blend"` rebind on `allowLitBlend` transitions while
     *   `"prim_blend_highlight"` and non-blend paths do not.
     */
    fun evaluateEarlyRefreshFaceGuard(
        highlightTransparent: Boolean,
        staticHidden: Boolean,
        faceAlpha: Float,
        appliedShaderPath: String,
        appliedHighlightTransparent: Boolean,
        appliedLitBlendAllowed: Boolean,
        allowLitBlend: Boolean,
        appliedTwoPassBlendAllowed: Boolean = true,
        allowTwoPassBlend: Boolean = appliedTwoPassBlendAllowed,
    ): EarlyRefreshFaceGuard = evaluateEarlyRefreshFaceGuardImpl(highlightTransparent = highlightTransparent, staticHidden = staticHidden, faceAlpha = faceAlpha, appliedShaderPath = appliedShaderPath, appliedHighlightTransparent = appliedHighlightTransparent, appliedLitBlendAllowed = appliedLitBlendAllowed, allowLitBlend = allowLitBlend, appliedTwoPassBlendAllowed = appliedTwoPassBlendAllowed, allowTwoPassBlend = allowTwoPassBlend)

    /**
     * Effective shadow detail after the software-OpenGL-ES shadow gate
     * (Publish #649): shadow mapping (CSM cascades, spot shadow maps, and
     * screen-space contact shadows) is hard-off where [shadowsSupported] is
     * false, whatever detail the user picked; supported renderers keep the
     * picked detail verbatim.
     */
    fun resolveEffectiveShadowDetail(
        shadowDetail: Int,
        shadowsSupported: Boolean,
    ): Int = resolveEffectiveShadowDetailImpl(shadowDetail = shadowDetail, shadowsSupported = shadowsSupported)

    /**
     * Whether a rigged mesh is safe to draw with the opaque GPU-skinned shader.
     * [gpuSkinningSupported] is false on software OpenGL ES renderers, where
     * Filament's skinning variant exceeds the vertex uniform budget and aborts
     * the process (Publish #648); those meshes take the CPU skinning path.
     */
    fun canUseOpaqueGpuSkinning(
        gpuSkinningEnabled: Boolean,
        materialReady: Boolean,
        cpuSkinRequired: Boolean,
        boneCount: Int,
        allFacesRigged: Boolean,
        anyFaceRequiresCpu: Boolean,
        gpuSkinningSupported: Boolean = true,
    ): Boolean = canUseOpaqueGpuSkinningImpl(gpuSkinningEnabled = gpuSkinningEnabled, materialReady = materialReady, cpuSkinRequired = cpuSkinRequired, boneCount = boneCount, allFacesRigged = allFacesRigged, anyFaceRequiresCpu = anyFaceRequiresCpu, gpuSkinningSupported = gpuSkinningSupported)

    /**
     * Gate per-emitter particle stepping and rendering against live [RenderDebugFilter]
     * toggles, Mouselook self-attachment hide, JellyDoll suppression, and 3D distance bounds.
     */
    fun shouldEmitParticles(
        localId: Long,
        filter: RenderDebugFilter,
        isAttachment: Boolean,
        isSelfAttachment: Boolean,
        isMesh: Boolean,
        isSculpt: Boolean,
        isPrim: Boolean,
        isMouselook: Boolean,
        ownerJellyDolled: Boolean,
        distSq: Float,
        maxDistanceMeters: Float,
        attachmentPoint: Int = 0,
        isRiggedHeadAttachment: Boolean = false,
    ): Boolean = shouldEmitParticlesImpl(localId = localId, filter = filter, isAttachment = isAttachment, isSelfAttachment = isSelfAttachment, isMesh = isMesh, isSculpt = isSculpt, isPrim = isPrim, isMouselook = isMouselook, ownerJellyDolled = ownerJellyDolled, distSq = distSq, maxDistanceMeters = maxDistanceMeters, attachmentPoint = attachmentPoint, isRiggedHeadAttachment = isRiggedHeadAttachment)
}
