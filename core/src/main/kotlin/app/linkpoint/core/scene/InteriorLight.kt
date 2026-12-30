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

/** Upper clamp for HDR local probe SH and analytic local-light luminance inputs. */
const val MAX_EXPOSURE_LUMINANCE = 64f
private const val MAX_LOCAL_LIGHT_RADIUS = 100f
private const val MIN_LOCAL_LIGHT_RADIUS = 1e-3f
private const val MAX_LOCAL_LIGHT_INTENSITY = 10f
private const val MIN_LOCAL_LIGHT_INTENSITY = 1e-4f
private const val MAX_LOCAL_LIGHT_FALLOFF = 2f
private const val LOCAL_LIGHT_BACK_VIEW_WEIGHT = 0.35f
private const val LOCAL_LIGHT_LUMINANCE_SCALE = 0.85f

private fun Float.sanitizeExposureRadiance(): Float = if (isFinite()) coerceIn(0f, MAX_EXPOSURE_LUMINANCE) else 0f

/**
 * Extracts Rec. 709 diffuse luminance from the pre-scaled band-0 DC term (`shIrradiance[0..2]`)
 * of a 27-float 3-band SH array (`DynamicSH.SH_COEFFS`). Returns [Float.NaN] when [shIrradiance]
 * is null, shorter than 3 floats, or has no finite RGB channels so callers can fall back to the
 * sky baseline without boxing a nullable [Float].
 */
fun probeShBand0LuminanceOrNaN(shIrradiance: FloatArray?): Float {
    if (shIrradiance == null || shIrradiance.size < 3) return Float.NaN
    val rRaw = shIrradiance[0]
    val gRaw = shIrradiance[1]
    val bRaw = shIrradiance[2]
    if (!rRaw.isFinite() && !gRaw.isFinite() && !bRaw.isFinite()) return Float.NaN
    val r = rRaw.sanitizeExposureRadiance()
    val g = gRaw.sanitizeExposureRadiance()
    val b = bRaw.sanitizeExposureRadiance()
    return (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, MAX_EXPOSURE_LUMINANCE)
}

/**
 * Analytic luminance contribution at the camera position from one active local light using
 * Second Life's deferred distance attenuation (`radius * 1.5`), intensity, colour luminance,
 * and forward view weighting. Pure Kotlin, allocation-free, and safe for NaN, infinity,
 * negative radiance, and zero-distance lights.
 */
fun localLightExposureContribution(
    cameraX: Float,
    cameraY: Float,
    cameraZ: Float,
    cameraForwardX: Float,
    cameraForwardY: Float,
    cameraForwardZ: Float,
    lightX: Float,
    lightY: Float,
    lightZ: Float,
    colorR: Float,
    colorG: Float,
    colorB: Float,
    intensity: Float,
    radius: Float,
    falloff: Float = 0f,
): Float {
    if (!intensity.isFinite() || !radius.isFinite()) return 0f
    val safeRadius = radius.coerceIn(0f, MAX_LOCAL_LIGHT_RADIUS)
    val safeIntensity = intensity.coerceIn(0f, MAX_LOCAL_LIGHT_INTENSITY)
    if (safeRadius <= MIN_LOCAL_LIGHT_RADIUS || safeIntensity <= MIN_LOCAL_LIGHT_INTENSITY) return 0f
    val colorLum = luminance709(colorR, colorG, colorB)
    if (colorLum <= MIN_LOCAL_LIGHT_INTENSITY) return 0f
    val safeFalloff = if (falloff.isFinite()) falloff.coerceIn(0f, MAX_LOCAL_LIGHT_FALLOFF) else 0f
    return localLightExposureContributionFromLumIntensity(
        cameraX = cameraX,
        cameraY = cameraY,
        cameraZ = cameraZ,
        cameraForwardX = cameraForwardX,
        cameraForwardY = cameraForwardY,
        cameraForwardZ = cameraForwardZ,
        lightX = lightX,
        lightY = lightY,
        lightZ = lightZ,
        luminanceTimesIntensity = colorLum * safeIntensity,
        radius = safeRadius,
        falloff = safeFalloff,
    )
}

private fun localLightExposureContributionFromLumIntensity(
    cameraX: Float,
    cameraY: Float,
    cameraZ: Float,
    cameraForwardX: Float,
    cameraForwardY: Float,
    cameraForwardZ: Float,
    lightX: Float,
    lightY: Float,
    lightZ: Float,
    luminanceTimesIntensity: Float,
    radius: Float,
    falloff: Float,
): Float {
    if (!cameraX.isFinite() || !cameraY.isFinite() || !cameraZ.isFinite() ||
        !lightX.isFinite() || !lightY.isFinite() || !lightZ.isFinite()
    ) {
        return 0f
    }
    val dx = lightX - cameraX
    val dy = lightY - cameraY
    val dz = lightZ - cameraZ
    val distSq = dx * dx + dy * dy + dz * dz
    if (!distSq.isFinite()) return 0f
    val effectiveRange = radius * DEFERRED_LIGHT_SIZE_SCALE
    if (effectiveRange <= MIN_LOCAL_LIGHT_RADIUS) return 0f
    val dist = sqrt(distSq)
    if (dist >= effectiveRange) return 0f
    val normDist = (dist / effectiveRange).coerceIn(0f, 1f)
    val attenuation = legacyDistanceAttenuation(normDist, falloff * DEFERRED_LIGHT_FALLOFF)
    val viewWeight = if (dist > 1e-4f &&
        cameraForwardX.isFinite() &&
        cameraForwardY.isFinite() &&
        cameraForwardZ.isFinite()
    ) {
        val fwdLenSq = cameraForwardX * cameraForwardX +
            cameraForwardY * cameraForwardY +
            cameraForwardZ * cameraForwardZ
        if (fwdLenSq.isFinite() && fwdLenSq > 1e-8f) {
            val cosTheta = (
                (dx * cameraForwardX + dy * cameraForwardY + dz * cameraForwardZ) /
                    (dist * sqrt(fwdLenSq))
                ).coerceIn(-1f, 1f)
            LOCAL_LIGHT_BACK_VIEW_WEIGHT + (1f - LOCAL_LIGHT_BACK_VIEW_WEIGHT) * (0.5f * (cosTheta + 1f))
        } else {
            1f
        }
    } else {
        1f
    }
    val contribution = luminanceTimesIntensity * attenuation * viewWeight * LOCAL_LIGHT_LUMINANCE_SCALE
    return if (contribution.isFinite()) contribution.coerceIn(0f, MAX_EXPOSURE_LUMINANCE) else 0f
}

/**
 * Combined local scene luminance proxy for [AdaptiveExposure]:
 * 1. Global EEP sky proxy ([exposureLuminanceProxy]), weighted by [localProbeAmbiance].
 * 2. Camera-enclosing local reflection probe band-0 SH irradiance ([probeShIrradiance]),
 *    blended by `1 - localProbeAmbiance` when valid SH is available.
 * 3. Analytic camera-local irradiance from nearby budgeted local lights ([localLightsLuminance]).
 *
 * Outdoors (`localProbeAmbiance == 1f`, no local lights) this reduces identically to
 * [exposureLuminanceProxy]. Inside a probe without SH readback (e.g. GLES or prior to async
 * readback completion), it falls back cleanly to `localProbeAmbiance`-scaled sky luminance
 * plus [localLightsLuminance].
 */
fun localSceneLuminanceProxy(
    ambient: FloatArray,
    lightColor: FloatArray,
    probeShIrradiance: FloatArray? = null,
    localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    localLightsLuminance: Float = 0f,
): Float {
    val skyLuminance = exposureLuminanceProxy(ambient, lightColor)
    val outdoorWeight = if (localProbeAmbiance.isFinite()) {
        localProbeAmbiance.coerceIn(0f, 1f)
    } else {
        LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE
    }
    val probeLuminance = probeShBand0LuminanceOrNaN(probeShIrradiance)
    val environmentLuminance = if (probeLuminance.isFinite()) {
        skyLuminance * outdoorWeight + probeLuminance * (1f - outdoorWeight)
    } else {
        skyLuminance * outdoorWeight
    }
    val safeLocalLights = if (localLightsLuminance.isFinite()) {
        localLightsLuminance.coerceIn(0f, MAX_EXPOSURE_LUMINANCE)
    } else {
        0f
    }
    return (environmentLuminance + safeLocalLights).coerceIn(0f, MAX_EXPOSURE_LUMINANCE)
}

/**
 * Allocation-free reusable buffer storing the latest budgeted local lights so frame-cadence
 * adaptive exposure can meter nearby lights even on frames where the light sync gate skips.
 */
class ExposureLightSnapshot(
    val capacity: Int = DEFAULT_CAPACITY,
) {
    private val posX = FloatArray(capacity)
    private val posY = FloatArray(capacity)
    private val posZ = FloatArray(capacity)
    private val colorLumIntensity = FloatArray(capacity)
    private val radius = FloatArray(capacity)
    private val falloff = FloatArray(capacity)

    var size: Int = 0
        private set

    fun clear() {
        size = 0
    }

    fun add(
        x: Float,
        y: Float,
        z: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        intensity: Float,
        radius: Float,
        falloff: Float = 0f,
    ) {
        if (size >= capacity) return
        if (!x.isFinite() || !y.isFinite() || !z.isFinite() || !intensity.isFinite() || !radius.isFinite()) return
        val safeRadius = radius.coerceIn(0f, MAX_LOCAL_LIGHT_RADIUS)
        val safeIntensity = intensity.coerceIn(0f, MAX_LOCAL_LIGHT_INTENSITY)
        if (safeRadius <= MIN_LOCAL_LIGHT_RADIUS || safeIntensity <= MIN_LOCAL_LIGHT_INTENSITY) return
        val colorLum = luminance709(colorR, colorG, colorB)
        if (colorLum <= MIN_LOCAL_LIGHT_INTENSITY) return
        val idx = size++
        posX[idx] = x
        posY[idx] = y
        posZ[idx] = z
        colorLumIntensity[idx] = colorLum * safeIntensity
        this.radius[idx] = safeRadius
        this.falloff[idx] = if (falloff.isFinite()) falloff.coerceIn(0f, MAX_LOCAL_LIGHT_FALLOFF) else 0f
    }

    fun estimateLuminance(
        cameraX: Float,
        cameraY: Float,
        cameraZ: Float,
        cameraForwardX: Float,
        cameraForwardY: Float,
        cameraForwardZ: Float,
    ): Float {
        if (size == 0) return 0f
        var sum = 0f
        for (i in 0 until size) {
            sum += localLightExposureContributionFromLumIntensity(
                cameraX = cameraX,
                cameraY = cameraY,
                cameraZ = cameraZ,
                cameraForwardX = cameraForwardX,
                cameraForwardY = cameraForwardY,
                cameraForwardZ = cameraForwardZ,
                lightX = posX[i],
                lightY = posY[i],
                lightZ = posZ[i],
                luminanceTimesIntensity = colorLumIntensity[i],
                radius = radius[i],
                falloff = falloff[i],
            )
        }
        return if (sum.isFinite()) sum.coerceIn(0f, MAX_EXPOSURE_LUMINANCE) else 0f
    }

    companion object {
        const val DEFAULT_CAPACITY = 32
    }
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
