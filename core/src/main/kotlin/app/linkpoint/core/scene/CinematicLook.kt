package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Sky
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

/** One-click Aurora/Black-Dragon-inspired photography look filters. */
enum class PhotoLookFilter(
    val label: String,
    val exposureOffsetEv: Float,
    val contrastMult: Float,
    val saturationMult: Float,
    val temperatureOffset: Float,
) {
    NEUTRAL("Neutral", 0f, 1.0f, 1.0f, 0f),
    GOLDEN_FILM("Golden Film", 0.12f, 1.08f, 1.14f, 0.26f),
    NOIR("Noir B&W", 0.05f, 1.32f, 0.04f, -0.05f),
    CYBER_NEON("Cyber Neon", 0.08f, 1.20f, 1.38f, -0.18f),
    PASTEL_DREAM("Pastel Dream", 0.22f, 0.90f, 0.86f, 0.10f),
    ARCTIC_FROST("Arctic Frost", 0.06f, 1.06f, 0.88f, -0.34f),
}

/** Filament ColorGrading tone-mapping curve selector. */
enum class ToneMapperCurve(val label: String) {
    NEUTRAL("Neutral"),
    ACES("ACES"),
    FILMIC("Filmic"),
    AGX("AgX"),
    AGX_PUNCHY("AgX Punchy"),
    AGX_GOLDEN("AgX Golden"),
    PBR_NEUTRAL("PBR Neutral"),
    LINEAR("Linear"),
}

/** Aurora-inspired studio portrait backdrop colors for clean subject isolation photography. */
enum class StudioBackdropMode(
    val label: String,
    val overridesWorldSky: Boolean,
    val clearR: Float,
    val clearG: Float,
    val clearB: Float,
) {
    WORLD("World Sky", false, 0f, 0f, 0f),
    STUDIO_BLACK("Studio Black", true, 0.02f, 0.02f, 0.03f),
    STUDIO_WHITE("Studio White", true, 0.96f, 0.96f, 0.98f),
    CHROMA_GREEN("Chroma Green", true, 0.02f, 0.78f, 0.14f),
    SOFT_SLATE("Soft Slate", true, 0.14f, 0.17f, 0.22f),
    CAMERA_PASSTHROUGH("Camera Passthrough", true, 0f, 0f, 0f),
    ;

    /** True when this backdrop renders a transparent 3D viewport over a live CameraX feed. */
    val isTransparentPassthrough: Boolean
        get() = this == CAMERA_PASSTHROUGH
}

/** Focus mode for Depth of Field (Bokeh) camera-target tracking, subject tracking, and manual override. */
enum class DofFocusMode(val label: String) {
    AUTO("Auto"),
    LOCKED("Locked"),
    MANUAL("Manual"),
    TRACK_SUBJECT("Track Subject"),
}

/** Direction of an A-to-B or B-to-A cinematic rack-focus pull. */
enum class RackFocusDirection {
    A_TO_B,
    B_TO_A,
}

/**
 * Tap-picked 3D Depth of Field focus target with optional live entity tracking and normalized
 * viewport reticle coordinates (`0f..1f`).
 */
data class DofTapFocusTarget(
    val distanceMeters: Float,
    val localId: Long? = null,
    val fullId: UUID? = null,
    val worldPoint: Vec3? = null,
    val screenNormX: Float? = null,
    val screenNormY: Float? = null,
    val trackSubject: Boolean = false,
    val label: String? = null,
) {
    val isTrackableEntity: Boolean
        get() = localId != null || fullId != null

    fun sanitized(): DofTapFocusTarget = copy(
        distanceMeters = CinematicLook.clampTapFocusDistance(distanceMeters),
        screenNormX = screenNormX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        screenNormY = screenNormY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        trackSubject = trackSubject && isTrackableEntity,
        label = label?.trim()?.take(64)?.ifEmpty { null },
    )
}

/**
 * Active time-interpolated A-to-B or B-to-A rack-focus pull evaluated per frame from monotonic
 * timestamps without mutating [CinematicLookSettings] or rebuilding Filament's `ColorGrading` LUT.
 */
data class ActiveRackFocusPull(
    val fromMeters: Float,
    val toMeters: Float,
    val durationSeconds: Float,
    val easing: CameraRailEasing = CameraRailEasing.EASE_IN_OUT,
    val startTimeNanos: Long,
    val direction: RackFocusDirection = RackFocusDirection.A_TO_B,
) {
    fun sanitized(): ActiveRackFocusPull = copy(
        fromMeters = CinematicLook.clampTapFocusDistance(fromMeters),
        toMeters = CinematicLook.clampTapFocusDistance(toMeters),
        durationSeconds = CinematicLook.clampRackFocusDuration(durationSeconds),
    )

    fun progress(nowNanos: Long): Float {
        val safeDuration = CinematicLook.clampRackFocusDuration(durationSeconds)
        val elapsedSeconds = ((nowNanos - startTimeNanos).coerceAtLeast(0L)).toDouble() / 1_000_000_000.0
        return (elapsedSeconds / safeDuration.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun isComplete(nowNanos: Long): Boolean = progress(nowNanos) >= 1f

    fun sampleDistanceMeters(nowNanos: Long): Float {
        val safeFrom = CinematicLook.clampTapFocusDistance(fromMeters)
        val safeTo = CinematicLook.clampTapFocusDistance(toMeters)
        val eased = easing.apply(progress(nowNanos))
        return CinematicLook.clampTapFocusDistance(safeFrom + (safeTo - safeFrom) * eased)
    }
}

/**
 * A-to-B rack-focus pull endpoints, timing configuration, and optional active pull transition.
 */
data class RackFocusPullState(
    val pointADistanceMeters: Float? = null,
    val pointBDistanceMeters: Float? = null,
    val pointAScreenNormX: Float? = null,
    val pointAScreenNormY: Float? = null,
    val pointBScreenNormX: Float? = null,
    val pointBScreenNormY: Float? = null,
    val durationSeconds: Float = CinematicLook.DEFAULT_RACK_FOCUS_DURATION_SECONDS,
    val easing: CameraRailEasing = CameraRailEasing.EASE_IN_OUT,
    val activePull: ActiveRackFocusPull? = null,
    val lastDirection: RackFocusDirection = RackFocusDirection.B_TO_A,
) {
    val canPull: Boolean
        get() = pointADistanceMeters != null && pointBDistanceMeters != null

    val nextDirection: RackFocusDirection
        get() = if (lastDirection == RackFocusDirection.A_TO_B) {
            RackFocusDirection.B_TO_A
        } else {
            RackFocusDirection.A_TO_B
        }

    fun sanitized(): RackFocusPullState = copy(
        pointADistanceMeters = pointADistanceMeters?.let(CinematicLook::clampTapFocusDistance),
        pointBDistanceMeters = pointBDistanceMeters?.let(CinematicLook::clampTapFocusDistance),
        pointAScreenNormX = pointAScreenNormX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        pointAScreenNormY = pointAScreenNormY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        pointBScreenNormX = pointBScreenNormX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        pointBScreenNormY = pointBScreenNormY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        durationSeconds = CinematicLook.clampRackFocusDuration(durationSeconds),
        activePull = activePull?.sanitized(),
    )

    companion object {
        val DEFAULT = RackFocusPullState()
    }
}

/** Live Filament post-processing, Depth of Field, 3-way color grading, and studio isolation settings. */
data class CinematicLookSettings(
    val lookFilter: PhotoLookFilter = PhotoLookFilter.NEUTRAL,
    val toneMapper: ToneMapperCurve = ToneMapperCurve.NEUTRAL,
    val exposureEv: Float = 0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val shadowsBalance: Float = 0f,
    val midtonesBalance: Float = 0f,
    val highlightsBalance: Float = 0f,
    val dofEnabled: Boolean = false,
    val dofFocusMode: DofFocusMode = DofFocusMode.AUTO,
    val dofFocusDistanceMeters: Float = CinematicLook.DEFAULT_DOF_FOCUS_DISTANCE_METERS,
    val dofApertureFStop: Float = 2.8f,
    val dofTapFocusTarget: DofTapFocusTarget? = null,
    val dofRackFocus: RackFocusPullState = RackFocusPullState.DEFAULT,
    val vignetteEnabled: Boolean = false,
    val vignetteMidPoint: Float = 0.5f,
    val vignetteRoundness: Float = 0.5f,
    val vignetteFeather: Float = 0.5f,
    val isolateSelfOnly: Boolean = false,
    val studioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD,
    val studioLight: StudioLightState = StudioLightState.DEFAULT,
    val bloomAnamorphism: Float = CinematicLook.DEFAULT_BLOOM_ANAMORPHISM,
    val bloomLensFlare: Boolean = false,
) {
    /** Return a copy with all numeric parameters finite and clamped to safe ranges. */
    fun sanitized(): CinematicLookSettings = CinematicLookSettings(
        lookFilter = lookFilter,
        toneMapper = toneMapper,
        exposureEv = exposureEv.finiteOr(0f).coerceIn(-2.0f, 2.0f),
        contrast = contrast.finiteOr(1.0f).coerceIn(0.4f, 2.0f),
        saturation = saturation.finiteOr(1.0f).coerceIn(0f, 2.0f),
        temperature = temperature.finiteOr(0f).coerceIn(-1f, 1f),
        tint = tint.finiteOr(0f).coerceIn(-1f, 1f),
        shadowsBalance = shadowsBalance.finiteOr(0f).coerceIn(-1f, 1f),
        midtonesBalance = midtonesBalance.finiteOr(0f).coerceIn(-1f, 1f),
        highlightsBalance = highlightsBalance.finiteOr(0f).coerceIn(-1f, 1f),
        dofEnabled = dofEnabled,
        dofFocusMode = dofFocusMode,
        dofFocusDistanceMeters = dofFocusDistanceMeters
            .finiteOr(CinematicLook.DEFAULT_DOF_FOCUS_DISTANCE_METERS)
            .coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS),
        dofApertureFStop = dofApertureFStop.finiteOr(2.8f).coerceIn(1.4f, 16f),
        dofTapFocusTarget = dofTapFocusTarget?.sanitized(),
        dofRackFocus = dofRackFocus.sanitized(),
        vignetteEnabled = vignetteEnabled,
        vignetteMidPoint = vignetteMidPoint.finiteOr(0.5f).coerceIn(0.0f, 1.0f),
        vignetteRoundness = vignetteRoundness.finiteOr(0.5f).coerceIn(0.0f, 1.0f),
        vignetteFeather = vignetteFeather.finiteOr(0.5f).coerceIn(0.05f, 1.0f),
        isolateSelfOnly = isolateSelfOnly,
        studioBackdrop = studioBackdrop,
        studioLight = studioLight.sanitized(),
        bloomAnamorphism = bloomAnamorphism
            .finiteOr(CinematicLook.DEFAULT_BLOOM_ANAMORPHISM)
            .coerceIn(CinematicLook.MIN_BLOOM_ANAMORPHISM, CinematicLook.MAX_BLOOM_ANAMORPHISM),
        bloomLensFlare = bloomLensFlare,
    )

    companion object {
        val DEFAULT = CinematicLookSettings()

        private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
    }
}

/**
 * Ephemeral A/B comparison state for live press-and-hold bypass, dual-viewport split-wipe,
 * and optional pinned reference look preset. Intentionally excluded from [SavedLookPreset]
 * JSON and persistent preferences so comparison toggles never corrupt saved looks.
 */
data class CinematicLookComparisonState(
    val bypassActive: Boolean = false,
    val splitWipeEnabled: Boolean = false,
    val splitRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
    val referenceLook: CinematicLookSettings? = null,
    val referenceLabel: String? = null,
) {
    /** Return a sanitized copy with finite clamped [splitRatio] and sanitized [referenceLook]. */
    fun sanitized(): CinematicLookComparisonState {
        val cleanLabel = referenceLabel?.trim()?.take(SavedLookPreset.MAX_NAME_LENGTH)?.ifEmpty { null }
        val cleanReference = referenceLook?.sanitized()
        return CinematicLookComparisonState(
            bypassActive = bypassActive,
            splitWipeEnabled = splitWipeEnabled,
            splitRatio = CinematicLook.clampSplitRatio(splitRatio),
            referenceLook = cleanReference,
            referenceLabel = if (cleanReference != null) cleanLabel else null,
        )
    }

    companion object {
        val DEFAULT = CinematicLookComparisonState()
    }
}

/** Asymmetric perspective frustum bounds for Filament `Camera.setProjection(Projection.PERSPECTIVE, ...)`. */
data class AsymmetricPerspectiveFrustum(
    val left: Double,
    val right: Double,
    val bottom: Double,
    val top: Double,
    val near: Double,
    val far: Double,
)

/** Paired left/right asymmetric perspective frustums that divide a full-screen perspective camera at a vertical seam. */
data class SplitWipeFrustums(
    val left: AsymmetricPerspectiveFrustum,
    val right: AsymmetricPerspectiveFrustum,
    val clampedSplitRatio: Float,
)

/** Reason live dual-viewport split-wipe automatically falls back to single-pass press-and-hold bypass. */
enum class LiveSplitWipeFallbackReason {
    PANORAMA_CAPTURE,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    STEREO_PREVIEW,
    GLES_BACKEND,
    POST_PROCESSING_UNSUPPORTED,
    CONSTRAINED_DEVICE,
    GPU_OVERLOADED,
}

/** Availability decision for live dual-viewport split-wipe in the 3D viewport. */
data class LiveSplitWipeAvailability(
    val available: Boolean,
    val fallbackReason: LiveSplitWipeFallbackReason? = null,
)

/** User-saved named look preset persisted across app restarts. */
data class SavedLookPreset(
    val id: String,
    val name: String,
    val settings: CinematicLookSettings,
) {
    fun sanitized(): SavedLookPreset {
        val safeName = name.trim().take(MAX_NAME_LENGTH).ifEmpty { "Custom Look" }
        val safeId = id.trim().take(64).ifEmpty { safeName }
        return SavedLookPreset(
            id = safeId,
            name = safeName,
            settings = settings.sanitized(),
        )
    }

    companion object {
        const val MAX_NAME_LENGTH = 48
        const val MAX_SAVED_LOOK_PRESETS = 24
    }
}

/** Resolved clamped parameters ready for Filament `ColorGrading`, `View.DepthOfFieldOptions`, and `View.VignetteOptions`. */
data class ResolvedCinematicGrade(
    val active: Boolean,
    val toneMapper: ToneMapperCurve,
    val exposureEv: Float,
    val contrast: Float,
    val saturation: Float,
    val temperature: Float,
    val tint: Float,
    val shadowsBalance: Float,
    val midtonesBalance: Float,
    val highlightsBalance: Float,
    val dofEnabled: Boolean,
    val dofFocusDistanceMeters: Float,
    val dofCocScale: Float,
    val dofApertureFStop: Float = 2.8f,
    val colorGradingActive: Boolean = active,
    val dofFocusMode: DofFocusMode = DofFocusMode.AUTO,
    val vignetteEnabled: Boolean = false,
    val vignetteMidPoint: Float = 0.5f,
    val vignetteRoundness: Float = 0.5f,
    val vignetteFeather: Float = 0.5f,
    val bloomAnamorphism: Float = CinematicLook.DEFAULT_BLOOM_ANAMORPHISM,
    val bloomLensFlare: Boolean = false,
)

/** Filament `ColorGrading.Builder.shadowsMidtonesHighlights` 4-float parameters. */
data class ThreeWayColorGradeArrays(
    val shadows: FloatArray,
    val midtones: FloatArray,
    val highlights: FloatArray,
    val ranges: FloatArray,
)

/** Pure-Kotlin resolver combining filter presets with manual exposure/contrast/saturation/3-way/DoF sliders. */
object CinematicLook {
    const val MIN_DOF_FOCUS_DISTANCE_METERS: Float = 0.5f
    const val MAX_DOF_FOCUS_DISTANCE_METERS: Float = 120f
    const val TAP_FOCUS_MIN_DISTANCE_METERS: Float = 0.8f
    const val TAP_FOCUS_MAX_DISTANCE_METERS: Float = 40f
    const val DEFAULT_DOF_FOCUS_DISTANCE_METERS: Float = 4.0f
    const val MIN_RACK_FOCUS_DURATION_SECONDS: Float = 0.5f
    const val MAX_RACK_FOCUS_DURATION_SECONDS: Float = 10.0f
    const val DEFAULT_RACK_FOCUS_DURATION_SECONDS: Float = 2.5f
    const val DOF_FOCUS_UPDATE_THRESHOLD_METERS: Float = 0.01f

    /** Clamp a tap-to-focus or rack-focus distance to [TAP_FOCUS_MIN_DISTANCE_METERS]..[TAP_FOCUS_MAX_DISTANCE_METERS]. */
    fun clampTapFocusDistance(distanceMeters: Float): Float = if (distanceMeters.isFinite()) {
        distanceMeters.coerceIn(TAP_FOCUS_MIN_DISTANCE_METERS, TAP_FOCUS_MAX_DISTANCE_METERS)
    } else {
        DEFAULT_DOF_FOCUS_DISTANCE_METERS
    }

    /** Clamp a rack-focus pull duration to [MIN_RACK_FOCUS_DURATION_SECONDS]..[MAX_RACK_FOCUS_DURATION_SECONDS]. */
    fun clampRackFocusDuration(durationSeconds: Float): Float = if (durationSeconds.isFinite()) {
        durationSeconds.coerceIn(MIN_RACK_FOCUS_DURATION_SECONDS, MAX_RACK_FOCUS_DURATION_SECONDS)
    } else {
        DEFAULT_RACK_FOCUS_DURATION_SECONDS
    }
    const val MIN_BLOOM_ANAMORPHISM: Float = 0.25f
    const val MAX_BLOOM_ANAMORPHISM: Float = 4.0f
    const val DEFAULT_BLOOM_ANAMORPHISM: Float = 1.0f
    const val MIN_SPLIT_WIPE_RATIO: Float = 0.05f
    const val MAX_SPLIT_WIPE_RATIO: Float = 0.95f
    const val DEFAULT_SPLIT_WIPE_RATIO: Float = 0.5f
    const val EEP_TONEMAPPER_AMOUNT_THRESHOLD: Double = 0.5

    /** Clamp a split-wipe divider ratio to [MIN_SPLIT_WIPE_RATIO]..[MAX_SPLIT_WIPE_RATIO], replacing non-finite values with [DEFAULT_SPLIT_WIPE_RATIO]. */
    fun clampSplitRatio(ratio: Float): Float = if (ratio.isFinite()) {
        ratio.coerceIn(MIN_SPLIT_WIPE_RATIO, MAX_SPLIT_WIPE_RATIO)
    } else {
        DEFAULT_SPLIT_WIPE_RATIO
    }

    /**
     * Compute left and right asymmetric perspective frustums for a vertical split-wipe seam at
     * [splitRatio] so 3D geometry aligns seamlessly across the two sub-viewports (`0..splitX` and
     * `splitX..viewportWidth`) within a single Filament frame.
     */
    fun computeSplitWipeFrustums(
        fovYDegrees: Double,
        aspect: Double,
        near: Double,
        far: Double,
        splitRatio: Float,
    ): SplitWipeFrustums {
        val clampedRatio = clampSplitRatio(splitRatio)
        val safeFovDeg = if (fovYDegrees.isFinite()) fovYDegrees.coerceIn(1.0, 175.0) else 60.0
        val safeAspect = if (aspect.isFinite() && aspect > 0.0) aspect else 1.0
        val safeNear = if (near.isFinite() && near > 0.0) near else 0.1
        val safeFar = if (far.isFinite() && far > safeNear) far else safeNear + 100.0

        val top = safeNear * tan((safeFovDeg * PI / 180.0) * 0.5)
        val bottom = -top
        val fullRight = top * safeAspect
        val fullLeft = -fullRight
        val splitPlane = fullLeft + (fullRight - fullLeft) * clampedRatio.toDouble()

        return SplitWipeFrustums(
            left = AsymmetricPerspectiveFrustum(
                left = fullLeft,
                right = splitPlane,
                bottom = bottom,
                top = top,
                near = safeNear,
                far = safeFar,
            ),
            right = AsymmetricPerspectiveFrustum(
                left = splitPlane,
                right = fullRight,
                bottom = bottom,
                top = top,
                near = safeNear,
                far = safeFar,
            ),
            clampedSplitRatio = clampedRatio,
        )
    }

    /**
     * Determine whether live split-wipe comparison is permitted, or must automatically fall back
     * to single-pass press-and-hold bypass under battery saver, thermal throttling, stereo
     * preview, OpenGL ES 2.0 direct fallback, unsupported post-processing, constrained hardware
     * tier, GPU overload/conserve budget, or 360-degree panorama capture.
     */
    fun resolveLiveSplitWipeAvailability(
        batterySaverEnabled: Boolean,
        thermalThrottling: Boolean,
        stereoPreviewEnabled: Boolean,
        isFilamentBackend: Boolean,
        capturingPanorama: Boolean = false,
        isGles3PostProcessSupported: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        gpuOverloadedOrConserve: Boolean = false,
        postProcessingSupported: Boolean = true,
    ): LiveSplitWipeAvailability = when {
        capturingPanorama -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.PANORAMA_CAPTURE,
        )

        batterySaverEnabled -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.BATTERY_SAVER,
        )

        thermalThrottling -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.THERMAL_THROTTLING,
        )

        stereoPreviewEnabled -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.STEREO_PREVIEW,
        )

        !isFilamentBackend && !isGles3PostProcessSupported -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.GLES_BACKEND,
        )

        !postProcessingSupported -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED,
        )

        deviceTier == DeviceTier.CONSTRAINED -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.CONSTRAINED_DEVICE,
        )

        gpuOverloadedOrConserve -> LiveSplitWipeAvailability(
            available = false,
            fallbackReason = LiveSplitWipeFallbackReason.GPU_OVERLOADED,
        )

        else -> LiveSplitWipeAvailability(available = true, fallbackReason = null)
    }

    /**
     * Returns `true` when the user has activated a non-neutral Phototools exposure control
     * (manual exposure slider or non-neutral look filter preset) that must override EEP v2 defaults.
     */
    fun hasPhototoolsExposureOverride(settings: CinematicLookSettings): Boolean {
        val safe = settings.sanitized()
        return safe.lookFilter != PhotoLookFilter.NEUTRAL || abs(safe.exposureEv) > 0.02f
    }

    /**
     * Map discrete SLVP EEP v2 `hdr_tonemapper` + `hdr_tonemapper_amount` to a Filament
     * [ToneMapperCurve]. Preserves [ToneMapperCurve.NEUTRAL] for v1 skies (`skyVersion < 2`)
     * or when `hdrTonemapperAmount` is below [EEP_TONEMAPPER_AMOUNT_THRESHOLD].
     */
    fun resolveEepToneMapper(
        skyVersion: Int,
        hdrTonemapper: Int,
        hdrTonemapperAmount: Double,
    ): ToneMapperCurve {
        if (skyVersion < 2) return ToneMapperCurve.NEUTRAL
        if (!hdrTonemapperAmount.isFinite() || hdrTonemapperAmount < EEP_TONEMAPPER_AMOUNT_THRESHOLD) {
            return ToneMapperCurve.NEUTRAL
        }
        return when (hdrTonemapper) {
            1 -> ToneMapperCurve.ACES
            2 -> ToneMapperCurve.PBR_NEUTRAL
            3 -> ToneMapperCurve.AGX
            4 -> ToneMapperCurve.FILMIC
            else -> ToneMapperCurve.NEUTRAL
        }
    }

    /** Resolve [settings] using the discrete EEP v2 tone mapper from [sky] when Phototools is neutral. */
    fun resolveForSky(settings: CinematicLookSettings, sky: Sky): ResolvedCinematicGrade = resolve(settings, resolveEepToneMapper(sky.skyVersion, sky.hdrTonemapper, sky.hdrTonemapperAmount))

    fun resolve(
        settings: CinematicLookSettings,
        eepToneMapper: ToneMapperCurve = ToneMapperCurve.NEUTRAL,
    ): ResolvedCinematicGrade {
        val safe = settings.sanitized()
        val flt = safe.lookFilter
        val effectiveToneMapper = if (safe.toneMapper != ToneMapperCurve.NEUTRAL) {
            safe.toneMapper
        } else {
            eepToneMapper
        }
        val exposure = (safe.exposureEv + flt.exposureOffsetEv).coerceIn(-2.5f, 2.5f)
        val contrast = (safe.contrast * flt.contrastMult).coerceIn(0.4f, 2.0f)
        val saturation = (safe.saturation * flt.saturationMult).coerceIn(0f, 2.0f)
        val temperature = (safe.temperature + flt.temperatureOffset).coerceIn(-1f, 1f)
        val tint = safe.tint.coerceIn(-1f, 1f)
        val shadows = safe.shadowsBalance.coerceIn(-1f, 1f)
        val midtones = safe.midtonesBalance.coerceIn(-1f, 1f)
        val highlights = safe.highlightsBalance.coerceIn(-1f, 1f)
        val focusDist = safe.dofFocusDistanceMeters.coerceIn(
            MIN_DOF_FOCUS_DISTANCE_METERS,
            MAX_DOF_FOCUS_DISTANCE_METERS,
        )
        val fStop = safe.dofApertureFStop.coerceIn(1.4f, 16f)
        // Smaller f-stop -> stronger Circle-of-Confusion bokeh scale for Filament's mobile DoF pass.
        val cocScale = (2.8f / fStop).coerceIn(0.18f, 2.2f)

        val colorGradingActive =
            safe.lookFilter != PhotoLookFilter.NEUTRAL ||
                safe.toneMapper != ToneMapperCurve.NEUTRAL ||
                safe.vignetteEnabled ||
                abs(exposure) > 0.02f ||
                abs(contrast - 1f) > 0.02f ||
                abs(saturation - 1f) > 0.02f ||
                abs(temperature) > 0.02f ||
                abs(tint) > 0.02f ||
                abs(shadows) > 0.02f ||
                abs(midtones) > 0.02f ||
                abs(highlights) > 0.02f
        val needsPost = safe.dofEnabled || colorGradingActive

        return ResolvedCinematicGrade(
            active = needsPost,
            toneMapper = effectiveToneMapper,
            exposureEv = exposure,
            contrast = contrast,
            saturation = saturation,
            temperature = temperature,
            tint = tint,
            shadowsBalance = shadows,
            midtonesBalance = midtones,
            highlightsBalance = highlights,
            dofEnabled = safe.dofEnabled,
            dofFocusDistanceMeters = focusDist,
            dofCocScale = cocScale,
            dofApertureFStop = fStop,
            colorGradingActive = colorGradingActive,
            dofFocusMode = safe.dofFocusMode,
            vignetteEnabled = safe.vignetteEnabled,
            vignetteMidPoint = safe.vignetteMidPoint,
            vignetteRoundness = safe.vignetteRoundness,
            vignetteFeather = safe.vignetteFeather,
            bloomAnamorphism = safe.bloomAnamorphism,
            bloomLensFlare = safe.bloomLensFlare,
        )
    }

    /**
     * Compute the live camera-to-target focus distance in meters from the active [CameraPose]
     * (tracking entity targets in Free Orbit mode and the orbit pivot in Follow or Camera Pan
     * modes), clamped to `[MIN_DOF_FOCUS_DISTANCE_METERS, MAX_DOF_FOCUS_DISTANCE_METERS]`.
     */
    fun computeAutoFocusDistanceMeters(
        pose: CameraPose,
        fallbackMeters: Float = DEFAULT_DOF_FOCUS_DISTANCE_METERS,
    ): Float {
        val safeFallback = if (fallbackMeters.isFinite()) {
            fallbackMeters.coerceIn(MIN_DOF_FOCUS_DISTANCE_METERS, MAX_DOF_FOCUS_DISTANCE_METERS)
        } else {
            DEFAULT_DOF_FOCUS_DISTANCE_METERS
        }
        val rawDist = (pose.center - pose.eye).length()
        if (!rawDist.isFinite() || rawDist < 1e-4f) {
            return safeFallback
        }
        return rawDist.coerceIn(MIN_DOF_FOCUS_DISTANCE_METERS, MAX_DOF_FOCUS_DISTANCE_METERS)
    }

    /**
     * Resolve the active Depth of Field focal plane distance in meters for the current frame.
     *
     * Priority order:
     * 1. Active rack-focus pull ([rackFocusDistanceMeters]), clamped to `0.8f..40f`.
     * 2. Active `CameraRail` DoF keyframe ([railDofFocusDistanceMeters]).
     * 3. Live tracked-subject distance ([trackedSubjectDistanceMeters]) when [DofFocusMode.TRACK_SUBJECT]
     *    is active; falls back to [tappedDistanceMeters] / [grade.dofFocusDistanceMeters] if the
     *    tracked entity is derendered or leaves the region.
     * 4. Tapped distance ([tappedDistanceMeters]) when in [DofFocusMode.LOCKED] or [DofFocusMode.TRACK_SUBJECT].
     * 5. Auto orbit target distance ([cameraTargetDistanceMeters]) when in [DofFocusMode.AUTO].
     * 6. Manual/locked fallback ([grade.dofFocusDistanceMeters]).
     */
    fun resolveLiveDofFocusDistanceMeters(
        grade: ResolvedCinematicGrade,
        cameraTargetDistanceMeters: Float?,
        rackFocusDistanceMeters: Float? = null,
        railDofFocusDistanceMeters: Float? = null,
        trackedSubjectDistanceMeters: Float? = null,
        tappedDistanceMeters: Float? = null,
    ): Float {
        val raw = when {
            rackFocusDistanceMeters != null && rackFocusDistanceMeters.isFinite() ->
                clampTapFocusDistance(rackFocusDistanceMeters)

            railDofFocusDistanceMeters != null && railDofFocusDistanceMeters.isFinite() ->
                railDofFocusDistanceMeters

            grade.dofFocusMode == DofFocusMode.TRACK_SUBJECT &&
                trackedSubjectDistanceMeters != null &&
                trackedSubjectDistanceMeters.isFinite() ->
                clampTapFocusDistance(trackedSubjectDistanceMeters)

            (grade.dofFocusMode == DofFocusMode.LOCKED || grade.dofFocusMode == DofFocusMode.TRACK_SUBJECT) &&
                tappedDistanceMeters != null &&
                tappedDistanceMeters.isFinite() ->
                clampTapFocusDistance(tappedDistanceMeters)

            grade.dofFocusMode == DofFocusMode.AUTO &&
                cameraTargetDistanceMeters != null &&
                cameraTargetDistanceMeters.isFinite() ->
                cameraTargetDistanceMeters

            else -> grade.dofFocusDistanceMeters
        }
        return if (raw.isFinite()) {
            raw.coerceIn(MIN_DOF_FOCUS_DISTANCE_METERS, MAX_DOF_FOCUS_DISTANCE_METERS)
        } else {
            DEFAULT_DOF_FOCUS_DISTANCE_METERS
        }
    }

    /**
     * Return true when the live focus distance should be pushed to the renderer (first update or
     * change exceeds [thresholdMeters]).
     */
    fun shouldUpdateLiveDofFocusDistance(
        appliedMeters: Float,
        targetMeters: Float,
        thresholdMeters: Float = DOF_FOCUS_UPDATE_THRESHOLD_METERS,
    ): Boolean {
        if (!targetMeters.isFinite()) return false
        if (!appliedMeters.isFinite()) return true
        return abs(appliedMeters - targetMeters) >= thresholdMeters
    }

    /**
     * Map scalar `-1..+1` 3-way balance controls to Filament's `shadowsMidtonesHighlights` float4 arrays:
     * RGB channel multipliers centered at `1.0` plus luminance weight `w` centered at `0.0`.
     * Negative values shift toward cool/deep teal; positive values shift toward warm/lifted amber.
     */
    fun threeWayWeights(grade: ResolvedCinematicGrade): ThreeWayColorGradeArrays = ThreeWayColorGradeArrays(
        shadows = balanceToFloat4(grade.shadowsBalance),
        midtones = balanceToFloat4(grade.midtonesBalance),
        highlights = balanceToFloat4(grade.highlightsBalance),
        ranges = floatArrayOf(0f, 0.333f, 0.550f, 1f),
    )

    private fun balanceToFloat4(balance: Float): FloatArray {
        val b = if (balance.isFinite()) balance.coerceIn(-1f, 1f) else 0f
        if (abs(b) < 1e-4f) return floatArrayOf(1f, 1f, 1f, 0f)
        return floatArrayOf(
            (1f + b * 0.18f).coerceIn(0.5f, 1.5f),
            (1f + b * 0.04f).coerceIn(0.5f, 1.5f),
            (1f - b * 0.18f).coerceIn(0.5f, 1.5f),
            (b * 0.35f).coerceIn(-0.5f, 0.5f),
        )
    }
}

/** Validated JSON codec for persisting active [CinematicLookSettings] and named [SavedLookPreset] lists. */
object CinematicLookCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeSettings(settings: CinematicLookSettings): String = settingsToJsonObject(settings.sanitized()).toString()

    fun decodeSettings(raw: String?): CinematicLookSettings {
        if (raw.isNullOrBlank()) return CinematicLookSettings.DEFAULT
        val obj = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
            ?: return CinematicLookSettings.DEFAULT
        return jsonObjectToSettings(obj)
    }

    fun encodePresets(presets: List<SavedLookPreset>): String {
        val safeList = presets
            .asSequence()
            .map { it.sanitized() }
            .take(SavedLookPreset.MAX_SAVED_LOOK_PRESETS)
            .toList()
        val arr = buildJsonArray {
            for (preset in safeList) {
                addJsonObject {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("settings", settingsToJsonObject(preset.settings))
                }
            }
        }
        return arr.toString()
    }

    fun decodePresets(raw: String?): List<SavedLookPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return emptyList()
        val out = ArrayList<SavedLookPreset>(minOf(root.size, SavedLookPreset.MAX_SAVED_LOOK_PRESETS))
        val seenNames = HashSet<String>()
        for (elem in root) {
            if (out.size >= SavedLookPreset.MAX_SAVED_LOOK_PRESETS) break
            val obj = elem as? JsonObject ?: continue
            val name = obj.stringOrNull("name")?.trim()?.take(SavedLookPreset.MAX_NAME_LENGTH)
            if (name.isNullOrEmpty() || !seenNames.add(name.lowercase())) continue
            val id = obj.stringOrNull("id")?.trim()?.take(64).orEmpty().ifEmpty { name }
            val settingsObj = obj["settings"] as? JsonObject ?: continue
            out += SavedLookPreset(
                id = id,
                name = name,
                settings = jsonObjectToSettings(settingsObj),
            ).sanitized()
        }
        return out
    }

    private fun settingsToJsonObject(s: CinematicLookSettings): JsonObject = buildJsonObject {
        put("lookFilter", s.lookFilter.name)
        put("toneMapper", s.toneMapper.name)
        put("exposureEv", s.exposureEv)
        put("contrast", s.contrast)
        put("saturation", s.saturation)
        put("temperature", s.temperature)
        put("tint", s.tint)
        put("shadowsBalance", s.shadowsBalance)
        put("midtonesBalance", s.midtonesBalance)
        put("highlightsBalance", s.highlightsBalance)
        put("dofEnabled", s.dofEnabled)
        put("dofFocusMode", s.dofFocusMode.name)
        put("dofFocusDistanceMeters", s.dofFocusDistanceMeters)
        put("dofApertureFStop", s.dofApertureFStop)
        put("vignetteEnabled", s.vignetteEnabled)
        put("vignetteMidPoint", s.vignetteMidPoint)
        put("vignetteRoundness", s.vignetteRoundness)
        put("vignetteFeather", s.vignetteFeather)
        put("isolateSelfOnly", s.isolateSelfOnly)
        put("studioBackdrop", s.studioBackdrop.name)
        put("bloomAnamorphism", s.bloomAnamorphism)
        put("bloomLensFlare", s.bloomLensFlare)
        putJsonObject("studioLight") {
            put("schemaVersion", STUDIO_LIGHT_SCHEMA_VERSION)
            put("enabled", s.studioLight.enabled)
            s.studioLight.activePresetId?.let { put("activePresetId", it) }
            put("key", studioLightSlotToJsonObject(s.studioLight.key))
            put("fill", studioLightSlotToJsonObject(s.studioLight.fill))
            put("rim", studioLightSlotToJsonObject(s.studioLight.rim))
        }
    }

    private fun studioLightSlotToJsonObject(slot: StudioLightSlotState): JsonObject = buildJsonObject {
        put("enabled", slot.enabled)
        put("azimuthDegrees", slot.azimuthDegrees)
        put("elevationDegrees", slot.elevationDegrees)
        put("distanceMeters", slot.distanceMeters)
        put("intensityCandela", slot.intensityCandela)
        put("colorTemperatureKelvin", slot.colorTemperatureKelvin)
        put("gelR", slot.gelR)
        put("gelG", slot.gelG)
        put("gelB", slot.gelB)
        put("gelBlend", slot.gelBlend)
    }

    private fun jsonObjectToSettings(obj: JsonObject): CinematicLookSettings {
        val filterName = obj.stringOrNull("lookFilter")
        val toneName = obj.stringOrNull("toneMapper")
        val backdropName = obj.stringOrNull("studioBackdrop")
        val focusModeName = obj.stringOrNull("dofFocusMode")
        return CinematicLookSettings(
            lookFilter = PhotoLookFilter.entries.firstOrNull { it.name == filterName } ?: PhotoLookFilter.NEUTRAL,
            toneMapper = ToneMapperCurve.entries.firstOrNull { it.name == toneName } ?: ToneMapperCurve.NEUTRAL,
            exposureEv = obj.floatOrNull("exposureEv") ?: 0f,
            contrast = obj.floatOrNull("contrast") ?: 1.0f,
            saturation = obj.floatOrNull("saturation") ?: 1.0f,
            temperature = obj.floatOrNull("temperature") ?: 0f,
            tint = obj.floatOrNull("tint") ?: 0f,
            shadowsBalance = obj.floatOrNull("shadowsBalance") ?: 0f,
            midtonesBalance = obj.floatOrNull("midtonesBalance") ?: 0f,
            highlightsBalance = obj.floatOrNull("highlightsBalance") ?: 0f,
            dofEnabled = obj.booleanOrNull("dofEnabled") ?: false,
            dofFocusMode = DofFocusMode.entries.firstOrNull { it.name == focusModeName } ?: DofFocusMode.AUTO,
            dofFocusDistanceMeters = obj.floatOrNull("dofFocusDistanceMeters")
                ?: CinematicLook.DEFAULT_DOF_FOCUS_DISTANCE_METERS,
            dofApertureFStop = obj.floatOrNull("dofApertureFStop") ?: 2.8f,
            vignetteEnabled = obj.booleanOrNull("vignetteEnabled") ?: false,
            vignetteMidPoint = obj.floatOrNull("vignetteMidPoint") ?: 0.5f,
            vignetteRoundness = obj.floatOrNull("vignetteRoundness") ?: 0.5f,
            vignetteFeather = obj.floatOrNull("vignetteFeather") ?: 0.5f,
            isolateSelfOnly = obj.booleanOrNull("isolateSelfOnly") ?: false,
            studioBackdrop = StudioBackdropMode.entries.firstOrNull { it.name == backdropName } ?: StudioBackdropMode.WORLD,
            studioLight = jsonObjectToStudioLight(obj["studioLight"] as? JsonObject),
            bloomAnamorphism = obj.floatOrNull("bloomAnamorphism") ?: CinematicLook.DEFAULT_BLOOM_ANAMORPHISM,
            bloomLensFlare = obj.booleanOrNull("bloomLensFlare") ?: false,
        ).sanitized()
    }

    private fun jsonObjectToStudioLight(obj: JsonObject?): StudioLightState {
        if (obj == null) return StudioLightState.DEFAULT
        val keyObj = obj["key"] as? JsonObject
        val fillObj = obj["fill"] as? JsonObject
        val rimObj = obj["rim"] as? JsonObject
        if (keyObj != null || fillObj != null || rimObj != null) {
            return StudioLightState(
                enabled = obj.booleanOrNull("enabled") ?: false,
                activePresetId = obj.stringOrNull("activePresetId"),
                key = jsonObjectToStudioLightSlot(keyObj, StudioLightState.DEFAULT_KEY),
                fill = jsonObjectToStudioLightSlot(fillObj, StudioLightState.DEFAULT_FILL),
                rim = jsonObjectToStudioLightSlot(rimObj, StudioLightState.DEFAULT_RIM),
            ).sanitized()
        }
        val placementName = obj.stringOrNull("placement")
        val hasLegacyFields = placementName != null ||
            obj.floatOrNull("intensityCandela") != null ||
            obj.floatOrNull("colorTemperatureKelvin") != null
        if (hasLegacyFields) {
            return StudioLightState.fromLegacyPlacement(
                enabled = obj.booleanOrNull("enabled") ?: false,
                placement = StudioLightPlacement.entries.firstOrNull { it.name == placementName }
                    ?: StudioLightPlacement.KEY,
                intensityCandela = obj.floatOrNull("intensityCandela")
                    ?: StudioLightState.DEFAULT_INTENSITY_CANDELA,
                colorTemperatureKelvin = obj.floatOrNull("colorTemperatureKelvin")
                    ?: StudioLightState.DEFAULT_COLOR_TEMPERATURE_KELVIN,
            )
        }
        return StudioLightState(
            enabled = obj.booleanOrNull("enabled") ?: false,
            activePresetId = obj.stringOrNull("activePresetId"),
        ).sanitized()
    }

    private fun jsonObjectToStudioLightSlot(
        obj: JsonObject?,
        fallback: StudioLightSlotState,
    ): StudioLightSlotState {
        if (obj == null) return fallback
        return StudioLightSlotState(
            enabled = obj.booleanOrNull("enabled") ?: fallback.enabled,
            azimuthDegrees = obj.floatOrNull("azimuthDegrees") ?: fallback.azimuthDegrees,
            elevationDegrees = obj.floatOrNull("elevationDegrees") ?: fallback.elevationDegrees,
            distanceMeters = obj.floatOrNull("distanceMeters") ?: fallback.distanceMeters,
            intensityCandela = obj.floatOrNull("intensityCandela") ?: fallback.intensityCandela,
            colorTemperatureKelvin = obj.floatOrNull("colorTemperatureKelvin") ?: fallback.colorTemperatureKelvin,
            gelR = obj.floatOrNull("gelR") ?: fallback.gelR,
            gelG = obj.floatOrNull("gelG") ?: fallback.gelG,
            gelB = obj.floatOrNull("gelB") ?: fallback.gelB,
            gelBlend = obj.floatOrNull("gelBlend") ?: fallback.gelBlend,
        ).sanitized()
    }

    private const val STUDIO_LIGHT_SCHEMA_VERSION = 2

    private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.floatOrNull(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.booleanOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
