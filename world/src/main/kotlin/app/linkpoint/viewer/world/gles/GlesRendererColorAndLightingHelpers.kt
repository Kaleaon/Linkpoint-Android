package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.StudioBackdropMode

const val SHADER_TIME_WRAP_SECONDS: Float = 3600f

/**
 * Wraps monotonic [elapsedSeconds] into `[0f, periodSeconds)` for GPU shader `uTime` uniforms so
 * trigonometric and texture-scroll phases stay within high-precision float range across multi-hour
 * sessions (and avoid FP16 overflow on `mediump`-only ES 2.0 GPUs).
 */
fun wrapGlesShaderTime(
    elapsedSeconds: Float,
    periodSeconds: Float = SHADER_TIME_WRAP_SECONDS,
): Float {
    if (!elapsedSeconds.isFinite() || !periodSeconds.isFinite() || periodSeconds <= 0f) return 0f
    val wrapped = elapsedSeconds % periodSeconds
    return if (wrapped < 0f) wrapped + periodSeconds else wrapped
}

/**
 * Pure-Kotlin helper deriving the effective [RenderDebugFilter] when [isolateSelfOnly] is enabled
 * and no explicit debug isolation (`isolatedLocalId`) is active.
 */
fun resolveEffectiveGlesRenderFilter(
    baseFilter: RenderDebugFilter,
    isolateSelfOnly: Boolean,
    ownLocalId: Long?,
): RenderDebugFilter = if (isolateSelfOnly && ownLocalId != null && baseFilter.isolatedLocalId == null) {
    baseFilter.copy(
        isolatedLocalId = ownLocalId,
        showSky = false,
        showWater = false,
        showTerrain = false,
    )
} else {
    baseFilter
}

/**
 * Resolved GLES post-process grading state combining the primary (active or bypassed) grade with
 * optional single-pass live split-wipe comparison state (left-side reference grade and clamped
 * vertical split seam ratio).
 */
data class GlesResolvedCinematicGrade(
    val activeGrade: ResolvedCinematicGrade,
    val referenceGrade: ResolvedCinematicGrade? = null,
    val splitWipeEnabled: Boolean = false,
    val splitRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
)

/**
 * Pure-Kotlin helper resolving the active GLES post-process [GlesResolvedCinematicGrade] while
 * honoring press-and-hold [CinematicLookComparisonState.bypassActive] and live single-pass
 * [CinematicLookComparisonState.splitWipeEnabled] against the pinned reference look (or neutral
 * [CinematicLookSettings.DEFAULT]).
 */
fun resolveEffectiveGlesCinematicGrade(
    look: CinematicLookSettings,
    comparison: CinematicLookComparisonState,
    liveSplitWipeAllowed: Boolean = true,
    sky: Sky? = null,
): GlesResolvedCinematicGrade {
    val resolveGrade: (CinematicLookSettings) -> ResolvedCinematicGrade = { settings ->
        if (sky != null) {
            CinematicLook.resolveForSky(settings, sky)
        } else {
            CinematicLook.resolve(settings)
        }
    }
    val safeComparison = comparison.sanitized()
    if (safeComparison.bypassActive) {
        val refLook = safeComparison.referenceLook ?: CinematicLookSettings.DEFAULT
        return GlesResolvedCinematicGrade(
            activeGrade = resolveGrade(refLook),
            referenceGrade = null,
            splitWipeEnabled = false,
            splitRatio = safeComparison.splitRatio,
        )
    }
    val activeGrade = resolveGrade(look)
    if (liveSplitWipeAllowed && safeComparison.splitWipeEnabled) {
        val refLook = safeComparison.referenceLook ?: CinematicLookSettings.DEFAULT
        return GlesResolvedCinematicGrade(
            activeGrade = activeGrade,
            referenceGrade = resolveGrade(refLook),
            splitWipeEnabled = true,
            splitRatio = safeComparison.splitRatio,
        )
    }
    return GlesResolvedCinematicGrade(
        activeGrade = activeGrade,
        referenceGrade = null,
        splitWipeEnabled = false,
        splitRatio = safeComparison.splitRatio,
    )
}

/**
 * Pure-Kotlin color-space policy for ES 3.0 offscreen reflection captures (`localProbeCapturePass`
 * and `planarMirrorPass`). Both `uLocalProbeMap` and `uMirrorMap` are sampled directly as linear
 * radiance in `litFragmentShader` before the main pass runs ACES tone mapping and sRGB encoding,
 * so offscreen probe and mirror targets must always render in linear radiance space across both
 * HDR post-composite and SDR fallback modes.
 */
internal data class GlesOffscreenReflectionCaptureColorSpace(
    val wantHdrColorTarget: Boolean,
    val directToneMap: Boolean,
    val linearOutput: Boolean,
    val toneMapEnabled: Float,
)

/**
 * Resolves offscreen capture color-space flags for local reflection probes and planar mirrors.
 * Always returns linear radiance capture (`wantHdrColorTarget = true`, `directToneMap = false`,
 * `linearOutput = true`, `toneMapEnabled = 0f`) even when [sceneLinearOutput] is false (SDR
 * fallback mode), preventing double ACES tone mapping and double sRGB encoding.
 */
internal fun resolveGlesOffscreenReflectionCaptureColorSpace(
    sceneLinearOutput: Boolean,
): GlesOffscreenReflectionCaptureColorSpace {
    val mode = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(
        mainSceneDirectToneMap = !sceneLinearOutput,
    )
    return GlesOffscreenReflectionCaptureColorSpace(
        wantHdrColorTarget = mode.wantHdrColorTarget,
        directToneMap = mode.directToneMap,
        linearOutput = mode.linearOutput,
        toneMapEnabled = mode.toneMapEnabled,
    )
}

/**
 * Pure-Kotlin helper resolving `glClearColor` RGB for the active [StudioBackdropMode].
 * When [linearOutput] is true (ES 3.0 linear HDR offscreen `sceneFbo`), decodes the sRGB clear
 * color to linear so `POST_BLOOM` encodes it to display sRGB once during final composite.
 */
fun resolveGlesClearColor(
    backdrop: StudioBackdropMode,
    skyRgb: FloatArray,
    linearOutput: Boolean = false,
): FloatArray {
    val srgb =
        if (backdrop.overridesWorldSky) {
            floatArrayOf(backdrop.clearR, backdrop.clearG, backdrop.clearB)
        } else {
            skyRgb
        }
    if (!linearOutput) return srgb
    return floatArrayOf(
        DynamicSH.srgbToLinear(srgb[0].toDouble().coerceAtLeast(0.0)).toFloat(),
        DynamicSH.srgbToLinear(srgb[1].toDouble().coerceAtLeast(0.0)).toFloat(),
        DynamicSH.srgbToLinear(srgb[2].toDouble().coerceAtLeast(0.0)).toFloat(),
    )
}

/** Pure-Kotlin helper brightening sun directional light during storm lightning flashes. */
fun modulateSunLightForLightning(
    baseLightRgb: FloatArray,
    lightningFlashIntensity: Float,
    outRgb: FloatArray = FloatArray(3),
): FloatArray {
    val scale = (1f + lightningFlashIntensity.coerceAtLeast(0f) * 2.4f).coerceAtMost(3.4f)
    outRgb[0] = (baseLightRgb[0] * scale).coerceAtMost(3.5f)
    outRgb[1] = (baseLightRgb[1] * scale).coerceAtMost(3.5f)
    outRgb[2] = (baseLightRgb[2] * scale).coerceAtMost(3.5f)
    return outRgb
}
