package app.linkpoint.core.scene

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Cheap interior bounce light + adaptive exposure (Afterlight study,
 * Joe Dec 12 2026): techniques borrowed, code our own. The reference
 * demo is one fixed authored scene with multi-bounce diffuse GI and
 * custom HDR; Linkpoint renders arbitrary SL content on mobile, so
 * this is the honest mobile analogue, not a port:
 *
 *  - Bounce: a dominant-colour tint derived from the environment
 *    sample (sky + sun/moon colour) lifts both the analytic ambient
 *    term (for unlit surfaces) and the L0 band of the Filament IBL
 *    spherical harmonics (for lit PBR surfaces, terrain, and avatars)
 *    on a slow refresh, so interiors and shadowed faces stop reading
 *    flat-black beside bright openings. No probes are rendered, no
 *    extra pass exists; the cost is a few flops on the ~1/s
 *    environment cadence plus the ambient uniform and SH L0 band the
 *    renderer already updates. It is NOT global illumination and must
 *    not be described as such.
 *  - Adaptive exposure: an eye-adaptation state machine driven by an
 *    environment luminance proxy (ambient + directional colour; no
 *    frame readback, no histogram pass), feeding the existing
 *    Filament ColorGrading exposure with a filmic curve when the
 *    user has not picked a tone mapper. Bright openings pull
 *    exposure down quickly; dark interiors let it recover slowly.
 *
 * Both ride the 7-step Quality & Speed ladder like shadow detail:
 * off on Low / Low-Mid / Mid (the recommended preset keeps its GPU
 * and battery budget and its current look), tint + adaptation from
 * Mid-High, stronger/faster bounce from High-Ultra. Everything here
 * is pure Kotlin so `core` stays backend-free and JVM-testable; the
 * renderer maps the results onto Lighting.ambient and ColorGrading.
 */
const val BOUNCE_LIGHT_OFF = 0
const val BOUNCE_LIGHT_TINT = 1
const val BOUNCE_LIGHT_STRONG = 2

/** The viewer's bounce-light default: off (Mid preset unchanged). */
const val BOUNCE_LIGHT_DEFAULT = BOUNCE_LIGHT_OFF

/** Adaptive exposure default: off (Mid preset unchanged). */
const val ADAPTIVE_EXPOSURE_DEFAULT = false

fun clampBounceLightLevel(level: Int): Int = level.coerceIn(BOUNCE_LIGHT_OFF, BOUNCE_LIGHT_STRONG)

/**
 * Pure resolution of a bounce level: how much dominant-colour tint
 * is added to ambient, and how slowly the tint tracks the sky.
 */
data class BounceLightSpec(
    val enabled: Boolean,
    /** Peak tint added at zero ambient luminance, before light scaling. */
    val strength: Float = 0f,
    /** Exponential smoothing time constant for the tint, seconds. */
    val refreshTauSeconds: Float = 4f,
)

fun resolveBounceLight(level: Int): BounceLightSpec = when (clampBounceLightLevel(level)) {
    BOUNCE_LIGHT_TINT -> BounceLightSpec(enabled = true, strength = 0.16f, refreshTauSeconds = 4f)
    BOUNCE_LIGHT_STRONG -> BounceLightSpec(enabled = true, strength = 0.26f, refreshTauSeconds = 2f)
    else -> BounceLightSpec(enabled = false)
}

/** Rec. 709 luminance of an RGB triple, inputs clamped to sane ranges. */
fun luminance709(r: Float, g: Float, b: Float): Float = 0.2126f * r.finiteClamped() + 0.7152f * g.finiteClamped() + 0.0722f * b.finiteClamped()

private fun Float.finiteClamped(): Float = if (isFinite()) coerceIn(0f, 4f) else 0f

/**
 * Stateful dominant-colour bounce tint. [update] is called on the
 * environment cadence (~1/s) with the sample's ambient, directional
 * light colour and sky colour; it returns the ambient the materials
 * should use. The tint is the sky/light dominant colour, scaled by
 * how much light exists to bounce (a dark night bounces ~nothing)
 * and by headroom (an already-bright ambient needs no lift), then
 * smoothed with the spec's time constant so day-cycle and teleport
 * transitions never pop. Level off returns [ambient] unchanged and
 * resets the smoother, so re-enabling starts from the live sky.
 */
class BounceLight {
    private val tint = FloatArray(3)
    private var primed = false

    /**
     * Returns a copy of the isolated display-space RGB bounce tint delta from the
     * most recent [update], or `[0, 0, 0]` when unprimed or disabled (`BOUNCE_LIGHT_OFF`).
     * Callers pass this delta to `DynamicSH.injectBounceTint` while keeping `ReflectionsManager`
     * keyed on raw `EnvSample.ambientColor`.
     */
    fun currentTint(): FloatArray = tint.copyOf(3)

    fun update(
        level: Int,
        ambient: FloatArray,
        lightColor: FloatArray,
        skyColor: FloatArray,
        dtSeconds: Float,
    ): FloatArray {
        val spec = resolveBounceLight(level)
        if (!spec.enabled) {
            primed = false
            tint.fill(0f)
            return ambient.copyOf(3)
        }
        val ambientLum = luminance709(ambient[0], ambient[1], ambient[2])
        val lightLum = luminance709(lightColor[0], lightColor[1], lightColor[2])
        // Light available to bounce saturates; headroom shrinks as
        // ambient approaches daylight so exteriors barely change.
        val bounceScale = spec.strength *
            (lightLum / (lightLum + 0.35f)) *
            (1f - (ambientLum / 0.9f).coerceIn(0f, 1f))
        val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, 10f) else 0f
        val alpha = if (!primed) {
            1f
        } else {
            1f - exp(-dt / spec.refreshTauSeconds)
        }
        val out = FloatArray(3)
        for (i in 0..2) {
            // Dominant colour: sky weighted over the directional
            // colour — bounce off walls/ground reads sky-tinted.
            val dominant = 0.65f * skyColor[i].finiteClamped() + 0.35f * lightColor[i].finiteClamped()
            val target = dominant * bounceScale
            tint[i] += (target - tint[i]) * alpha
            out[i] = (ambient[i].finiteClamped() + tint[i]).coerceIn(0f, 1.5f)
        }
        primed = true
        return out
    }
}

/**
 * Environment luminance proxy for exposure adaptation: ambient plus
 * half the directional colour. Deliberately not a frame histogram —
 * no readback, no extra pass; it tracks day cycle, EEP skies and
 * region changes, which is where blown openings come from.
 */
fun exposureLuminanceProxy(ambient: FloatArray, lightColor: FloatArray): Float = luminance709(ambient[0], ambient[1], ambient[2]) +
    0.5f * luminance709(lightColor[0], lightColor[1], lightColor[2])

/**
 * Calibration scale aligning linear band-0 DC spherical-harmonic irradiance (`sh[0..2]` from
 * `DynamicSH`) with [exposureLuminanceProxy] and [AdaptiveExposure.REFERENCE_LUMINANCE].
 * Matches `DynamicSH.IBL_INTENSITY_FACTOR` so outdoor noon SH (~0.26 linear luminance) maps
 * near `REFERENCE_LUMINANCE` (~0.55).
 */
const val PROBE_SH_LUMINANCE_SCALE = 2.0f

/** Analytic irradiance scale for nearby punctual local lights relative to sky proxy luminance. */
const val LOCAL_LIGHT_EXPOSURE_WEIGHT = 0.55f

/** Minimum directional weight for local lights behind the camera (still illuminate nearby surfaces). */
const val LOCAL_LIGHT_REAR_WEIGHT = 0.35f

/** Upper clamp for individual local-light intensity inputs in exposure metering. */
const val MAX_LOCAL_LIGHT_EXPOSURE_INTENSITY = 10f

/** Upper clamp for accumulated local-light irradiance proxy across all budgeted lights. */
const val MAX_LOCAL_LIGHT_LUMINANCE = 16f

/** Upper clamp for the combined local scene luminance proxy. */
const val MAX_EXPOSURE_LUMINANCE_PROXY = 32f

/**
 * Extracts diffuse irradiance luminance from the band-0 DC term (`sh[0..2]`) of a pre-scaled
 * 27-float 3-band SH irradiance array (`DynamicSH.SH_COEFFS`), scaled to match
 * [exposureLuminanceProxy]. Returns `null` when [shIrradiance] is absent, truncated, or contains
 * no finite RGB channels so callers fall back cleanly to sky luminance.
 */
fun probeLuminanceFromSh(shIrradiance: FloatArray?): Float? {
    if (shIrradiance == null || shIrradiance.size < 3) return null
    val r = shIrradiance[0]
    val g = shIrradiance[1]
    val b = shIrradiance[2]
    if (!r.isFinite() && !g.isFinite() && !b.isFinite()) return null
    return luminance709(r, g, b) * PROBE_SH_LUMINANCE_SCALE
}

/**
 * Zero-allocation analytic irradiance contribution at the camera position from a single nearby
 * local light, using SL deferred distance attenuation ([legacyDistanceAttenuation] over
 * `radius * DEFERRED_LIGHT_SIZE_SCALE`) and forward view weighting. Guards against `NaN`,
 * infinity, non-positive radius/intensity, and zero-distance lights.
 */
fun localLightExposureContribution(
    camX: Float,
    camY: Float,
    camZ: Float,
    fwdX: Float,
    fwdY: Float,
    fwdZ: Float,
    lightX: Float,
    lightY: Float,
    lightZ: Float,
    radius: Float,
    colorR: Float,
    colorG: Float,
    colorB: Float,
    intensity: Float,
    falloff: Float = 0f,
): Float {
    if (!radius.isFinite() || radius <= 1e-3f) return 0f
    if (!intensity.isFinite() || intensity <= 0f) return 0f
    if (!camX.isFinite() || !camY.isFinite() || !camZ.isFinite()) return 0f
    if (!lightX.isFinite() || !lightY.isFinite() || !lightZ.isFinite()) return 0f
    val colorLum = luminance709(colorR, colorG, colorB)
    if (colorLum <= 0f) return 0f
    val dx = lightX - camX
    val dy = lightY - camY
    val dz = lightZ - camZ
    val distSq = dx * dx + dy * dy + dz * dz
    if (!distSq.isFinite()) return 0f
    val size = radius * DEFERRED_LIGHT_SIZE_SCALE
    if (!size.isFinite() || size <= 1e-3f) return 0f
    val dist = sqrt(distSq)
    if (dist >= size) return 0f
    val normDist = (dist / size).coerceIn(0f, 1f)
    val safeFalloff = if (falloff.isFinite()) falloff.coerceIn(0f, 2f) else 0f
    val atten = legacyDistanceAttenuation(normDist, safeFalloff * DEFERRED_LIGHT_FALLOFF)
    if (!atten.isFinite() || atten <= 0f) return 0f
    val viewWeight = if (dist <= 1e-4f || !fwdX.isFinite() || !fwdY.isFinite() || !fwdZ.isFinite()) {
        1f
    } else {
        val fwdLenSq = fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ
        if (!fwdLenSq.isFinite() || fwdLenSq <= 1e-6f) {
            1f
        } else {
            val dot = ((dx * fwdX + dy * fwdY + dz * fwdZ) / (dist * sqrt(fwdLenSq))).coerceIn(-1f, 1f)
            LOCAL_LIGHT_REAR_WEIGHT + (1f - LOCAL_LIGHT_REAR_WEIGHT) * (dot * 0.5f + 0.5f)
        }
    }
    val safeIntensity = intensity.coerceIn(0f, MAX_LOCAL_LIGHT_EXPOSURE_INTENSITY)
    val contribution = colorLum * safeIntensity * atten * viewWeight * LOCAL_LIGHT_EXPOSURE_WEIGHT
    return if (contribution.isFinite() && contribution > 0f) contribution else 0f
}

/**
 * Zero-allocation accumulator for budgeted Filament local lights ([FilamentLightSpec]).
 */
fun localLightsExposureLuminance(
    lights: List<FilamentLightSpec>,
    camX: Float,
    camY: Float,
    camZ: Float,
    fwdX: Float,
    fwdY: Float,
    fwdZ: Float,
): Float {
    var total = 0f
    for (i in 0 until lights.size) {
        val spec = lights[i]
        total += localLightExposureContribution(
            camX = camX,
            camY = camY,
            camZ = camZ,
            fwdX = fwdX,
            fwdY = fwdY,
            fwdZ = fwdZ,
            lightX = spec.position.x,
            lightY = spec.position.y,
            lightZ = spec.position.z,
            radius = spec.radius,
            colorR = spec.colorR,
            colorG = spec.colorG,
            colorB = spec.colorB,
            intensity = spec.colorA,
            falloff = spec.lightFalloff / DEFERRED_LIGHT_FALLOFF,
        )
        if (total >= MAX_LOCAL_LIGHT_LUMINANCE) return MAX_LOCAL_LIGHT_LUMINANCE
    }
    return if (total.isFinite()) total.coerceIn(0f, MAX_LOCAL_LIGHT_LUMINANCE) else 0f
}

/**
 * Combined local scene luminance proxy for [AdaptiveExposure].
 *
 * Blends the global EEP sky baseline ([exposureLuminanceProxy]) with the camera-enclosing local
 * reflection probe's band-0 diffuse irradiance ([probeLuminanceFromSh]) weighted by
 * [localProbeAmbiance], and adds the analytic irradiance from nearby active local lights
 * ([localLightLuminance]).
 *
 * - Outdoors (`localProbeAmbiance == 1f`, `probeSh == null`, `localLightLuminance == 0f`):
 *   reduces identically to [exposureLuminanceProxy].
 * - Inside an enclosing probe with ready SH: blends smoothly from sky (`ambiance = 1f`) toward
 *   the probe's diffuse irradiance (`ambiance = 0f`) plus [localLightLuminance].
 * - Inside an enclosing probe without ready SH: scales the sky baseline by
 *   `localProbeAmbiance.coerceIn(0f, 1f)` plus [localLightLuminance].
 */
fun localExposureLuminanceProxy(
    ambient: FloatArray,
    lightColor: FloatArray,
    probeSh: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    localLightLuminance: Float = 0f,
): Float {
    val skyAmbientLum = if (ambient.size >= 3) luminance709(ambient[0], ambient[1], ambient[2]) else 0f
    val skyLightLum = if (lightColor.size >= 3) luminance709(lightColor[0], lightColor[1], lightColor[2]) else 0f
    val skyLum = skyAmbientLum + 0.5f * skyLightLum
    val safeAmbiance = if (localProbeAmbiance.isFinite()) {
        localProbeAmbiance.coerceIn(0f, 1f)
    } else {
        LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE
    }
    val probeLum = probeLuminanceFromSh(probeSh)
    val baseLum = if (probeLum != null) {
        skyLum * safeAmbiance + probeLum * (1f - safeAmbiance)
    } else {
        skyLum * safeAmbiance
    }
    val safeLocalLights = if (localLightLuminance.isFinite()) {
        localLightLuminance.coerceIn(0f, MAX_LOCAL_LIGHT_LUMINANCE)
    } else {
        0f
    }
    val combined = baseLum + safeLocalLights
    return if (combined.isFinite()) combined.coerceIn(0f, MAX_EXPOSURE_LUMINANCE_PROXY) else 0f
}

/**
 * Eye-adaptation state machine. Target EV is log2(reference / proxy)
 * clamped to [[MIN_EV], [MAX_EV]] with a deadband around the
 * reference so ordinary daylight sits at 0. Adaptation is asymmetric
 * like a real eye: exposure drops fast toward bright scenes
 * ([TAU_DOWN_SECONDS]) and recovers slowly into dark ones
 * ([TAU_UP_SECONDS]). The returned EV is quantized to
 * [QUANTUM_EV] steps so the renderer only rebuilds ColorGrading
 * when the quantized value actually moves.
 */
class AdaptiveExposure {
    /** Current smoothed (unquantized) exposure offset, EV. */
    var ev: Float = 0f
        private set

    fun reset() {
        ev = 0f
    }

    /** Advance by [dtSeconds] toward the proxy's target; returns quantized EV within `[minEv, maxEv]`. */
    fun update(
        luminanceProxy: Float,
        dtSeconds: Float,
        minEv: Float = MIN_EV,
        maxEv: Float = MAX_EV,
        evOffset: Float = 0f,
    ): Float {
        val safeMin = sanitizeBound(minEv, MIN_EV)
        val safeMax = max(safeMin, sanitizeBound(maxEv, MAX_EV))
        val safeOffset = if (evOffset.isFinite()) evOffset.coerceIn(ABSOLUTE_MIN_EV, ABSOLUTE_MAX_EV) else 0f
        val proxy = if (luminanceProxy.isFinite()) max(luminanceProxy, 1e-4f) else REFERENCE_LUMINANCE
        val rawTarget = ln(REFERENCE_LUMINANCE / proxy) / ln(2f)
        val baseTarget = if (rawTarget in -DEADBAND_EV..DEADBAND_EV) 0f else rawTarget
        val target = (baseTarget + safeOffset).coerceIn(safeMin, safeMax)
        val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, 10f) else 0f
        val tau = if (target < ev) TAU_DOWN_SECONDS else TAU_UP_SECONDS
        ev += (target - ev) * (1f - exp(-dt / tau))
        ev = ev.coerceIn(safeMin, safeMax)
        return quantizedEv(safeMin, safeMax)
    }

    fun quantizedEv(minEv: Float = MIN_EV, maxEv: Float = MAX_EV): Float {
        val safeMin = sanitizeBound(minEv, MIN_EV)
        val safeMax = max(safeMin, sanitizeBound(maxEv, MAX_EV))
        return (kotlin.math.round(ev / QUANTUM_EV) * QUANTUM_EV).coerceIn(safeMin, safeMax)
    }

    companion object {
        /** Proxy luminance that maps to 0 EV (ordinary daylight ambient+sun). */
        const val REFERENCE_LUMINANCE = 0.55f
        const val MIN_EV = -1.2f
        const val MAX_EV = 1.0f
        const val ABSOLUTE_MIN_EV = -6.0f
        const val ABSOLUTE_MAX_EV = 6.0f
        const val DEADBAND_EV = 0.12f
        const val TAU_DOWN_SECONDS = 0.6f
        const val TAU_UP_SECONDS = 2.5f
        const val QUANTUM_EV = 0.05f

        private fun sanitizeBound(value: Float, fallback: Float): Float = if (value.isFinite()) {
            value.coerceIn(ABSOLUTE_MIN_EV, ABSOLUTE_MAX_EV)
        } else {
            fallback
        }
    }
}
