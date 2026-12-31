package app.linkpoint.core.env

import kotlin.math.abs

/**
 * Built-in sky endpoints for Phototools Sky Hyperlapse sweeps.
 */
enum class SkyHyperlapsePreset(
    val key: String,
    val azimuthDeg: Float,
    val elevationDeg: Float,
) {
    DAWN(key = "dawn", azimuthDeg = 95f, elevationDeg = 4f),
    MIDDAY(key = "midday", azimuthDeg = 20f, elevationDeg = 76f),
    GOLDEN_HOUR(key = "golden_hour", azimuthDeg = 245f, elevationDeg = 18f),
    SUNSET(key = "sunset", azimuthDeg = 265f, elevationDeg = 6f),
    MIDNIGHT(key = "midnight", azimuthDeg = 180f, elevationDeg = -28f),
    CUSTOM(key = "custom", azimuthDeg = 245f, elevationDeg = 18f),
}

/**
 * Start and end sun angles (in degrees) for a sky hyperlapse arc.
 */
data class SkyArcEndpoints(
    val startAzimuthDeg: Float,
    val startElevationDeg: Float,
    val endAzimuthDeg: Float,
    val endElevationDeg: Float,
) {
    companion object {
        fun fromPresets(
            startPreset: SkyHyperlapsePreset,
            endPreset: SkyHyperlapsePreset,
            customStartAzimuthDeg: Float = startPreset.azimuthDeg,
            customStartElevationDeg: Float = startPreset.elevationDeg,
            customEndAzimuthDeg: Float = endPreset.azimuthDeg,
            customEndElevationDeg: Float = endPreset.elevationDeg,
        ): SkyArcEndpoints = SkyArcEndpoints(
            startAzimuthDeg = if (startPreset == SkyHyperlapsePreset.CUSTOM) customStartAzimuthDeg else startPreset.azimuthDeg,
            startElevationDeg = if (startPreset == SkyHyperlapsePreset.CUSTOM) customStartElevationDeg else startPreset.elevationDeg,
            endAzimuthDeg = if (endPreset == SkyHyperlapsePreset.CUSTOM) customEndAzimuthDeg else endPreset.azimuthDeg,
            endElevationDeg = if (endPreset == SkyHyperlapsePreset.CUSTOM) customEndElevationDeg else endPreset.elevationDeg,
        )
    }
}

/**
 * A single interpolated sun position along a [SkyArcEndpoints] sweep.
 */
data class SkyArcSample(
    val stepIndex: Int,
    val totalSteps: Int,
    val progress: Float,
    val azimuthDeg: Float,
    val elevationDeg: Float,
)

/**
 * Pure-Kotlin sun-arc interpolator for Phototools Sky Hyperlapse capture.
 *
 * Advances one deterministic step per captured frame using shortest-arc circular azimuth
 * interpolation (`[0, 360)`) and clamped elevation interpolation (`[-35, 88]`), and builds
 * a corresponding EEP [Sky] via [PhototoolsSkyPresets.buildPhototoolsSky].
 */
object SkyArcInterpolator {
    const val MIN_ELEVATION_DEG: Float = -35f
    const val MAX_ELEVATION_DEG: Float = 88f

    /** Normalize an azimuth angle in degrees into `[0f, 360f)`. */
    fun normalizeAzimuthDeg(azimuthDeg: Float): Float {
        val mod = azimuthDeg % 360f
        val normalized = if (mod < 0f) mod + 360f else mod
        return if (normalized >= 360f) 0f else normalized
    }

    /**
     * Shortest signed angular delta in `(-180f, 180f]` from [startDeg] to [endDeg].
     */
    fun shortestAzimuthDeltaDeg(
        startDeg: Float,
        endDeg: Float,
    ): Float {
        val s = normalizeAzimuthDeg(startDeg)
        val e = normalizeAzimuthDeg(endDeg)
        var delta = e - s
        if (delta > 180f) {
            delta -= 360f
        } else if (delta <= -180f) {
            delta += 360f
        }
        return delta
    }

    /**
     * Compute the interpolated sun orientation at 0-based [stepIndex] across [totalSteps] frames.
     *
     * When `totalSteps <= 1`, returns progress `0f` at the start angles. Otherwise maps
     * `stepIndex.coerceIn(0, totalSteps - 1)` linearly across `[0f, 1f]`.
     */
    fun sampleAt(
        endpoints: SkyArcEndpoints,
        stepIndex: Int,
        totalSteps: Int,
    ): SkyArcSample {
        val safeTotal = totalSteps.coerceAtLeast(1)
        val clampedStep = stepIndex.coerceIn(0, safeTotal - 1)
        val progress = if (safeTotal <= 1) {
            0f
        } else {
            clampedStep.toFloat() / (safeTotal - 1).toFloat()
        }
        val startAz = normalizeAzimuthDeg(endpoints.startAzimuthDeg)
        val deltaAz = shortestAzimuthDeltaDeg(startAz, endpoints.endAzimuthDeg)
        val azimuth = normalizeAzimuthDeg(startAz + deltaAz * progress)

        val startEl = endpoints.startElevationDeg.coerceIn(MIN_ELEVATION_DEG, MAX_ELEVATION_DEG)
        val endEl = endpoints.endElevationDeg.coerceIn(MIN_ELEVATION_DEG, MAX_ELEVATION_DEG)
        val elevation = (startEl + (endEl - startEl) * progress).coerceIn(MIN_ELEVATION_DEG, MAX_ELEVATION_DEG)

        return SkyArcSample(
            stepIndex = clampedStep,
            totalSteps = safeTotal,
            progress = progress,
            azimuthDeg = azimuth,
            elevationDeg = elevation,
        )
    }

    /**
     * Build a [Sky] for [sample] using [PhototoolsSkyPresets.buildPhototoolsSky] with smooth
     * elevation-driven atmosphere blending (midnight → sunset → golden hour → midday).
     */
    fun buildSkyForSample(
        sample: SkyArcSample,
        base: Sky = Env.DEFAULT_SKY,
    ): Sky {
        val midday = PhototoolsSkyPresets.middaySky()
        val golden = PhototoolsSkyPresets.goldenHourSky()
        val sunset = PhototoolsSkyPresets.sunsetSky()
        val midnight = PhototoolsSkyPresets.midnightSky()

        val el = sample.elevationDeg.toDouble()
        val (fromSky, toSky, t) = when {
            el <= -20.0 -> Triple(midnight, midnight, 0.0)
            el <= 6.0 -> Triple(midnight, sunset, ((el + 20.0) / 26.0).coerceIn(0.0, 1.0))
            el <= 18.0 -> Triple(sunset, golden, ((el - 6.0) / 12.0).coerceIn(0.0, 1.0))
            el <= 55.0 -> Triple(golden, midday, ((el - 18.0) / 37.0).coerceIn(0.0, 1.0))
            else -> Triple(midday, midday, 1.0)
        }

        return PhototoolsSkyPresets.buildPhototoolsSky(
            base = base,
            azimuthDeg = sample.azimuthDeg.toDouble(),
            elevationDeg = el,
            sunlight = lerpRgb(fromSky.sunlightColor, toSky.sunlightColor, t),
            ambient = lerpRgb(fromSky.ambient, toSky.ambient, t),
            blueHorizon = lerpRgb(fromSky.blueHorizon, toSky.blueHorizon, t),
            blueDensity = lerpRgb(fromSky.blueDensity, toSky.blueDensity, t),
            hazeHorizon = lerpScalar(fromSky.hazeHorizon, toSky.hazeHorizon, t),
            starBrightness = lerpScalar(fromSky.starBrightness, toSky.starBrightness, t),
        )
    }

    private fun lerpScalar(
        a: Double,
        b: Double,
        t: Double,
    ): Double = if (abs(t) < 1e-6) a else a + (b - a) * t

    private fun lerpRgb(
        a: DoubleArray,
        b: DoubleArray,
        t: Double,
    ): DoubleArray {
        val len = minOf(a.size, b.size)
        return DoubleArray(len) { i -> lerpScalar(a[i], b[i], t) }
    }
}
