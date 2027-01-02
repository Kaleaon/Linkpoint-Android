package app.linkpoint.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Ramp shape used for fade-in and fade-out envelopes. */
enum class FadeCurve {
    LINEAR,
    EQUAL_POWER,
}

/** Loudness normalization strategy applied after trimming and fading. */
enum class NormalizationMode {
    NONE,
    PEAK,
    TARGET_RMS,
}

/** Non-destructive edit parameters evaluated by [SoundStudioDsp.process]. */
data class SoundStudioEditSpec(
    val startSample: Int = 0,
    val endSample: Int = Int.MAX_VALUE,
    val fadeInSec: Float = 0f,
    val fadeOutSec: Float = 0f,
    val fadeCurve: FadeCurve = FadeCurve.EQUAL_POWER,
    val normalizationMode: NormalizationMode = NormalizationMode.NONE,
    val targetPeakDbfs: Float = SoundStudioDsp.DEFAULT_TARGET_PEAK_DBFS,
    val targetRmsDbfs: Float = SoundStudioDsp.DEFAULT_TARGET_RMS_DBFS,
)

/**
 * Pure-Kotlin 16-bit mono PCM DSP utilities for the on-device Sound Studio:
 * non-destructive sample-range trimming, linear or equal-power fade-in/fade-out ramps,
 * target RMS or peak loudness normalization with clipping protection, and waveform peak
 * downsampling for UI rendering.
 */
object SoundStudioDsp {

    const val DEFAULT_FADE_SEC: Float = 0.25f
    const val DEFAULT_TARGET_PEAK_DBFS: Float = -1.0f
    const val DEFAULT_TARGET_RMS_DBFS: Float = -14.0f
    private const val MAX_NORMALIZATION_GAIN: Double = 16.0 // +24 dB safety cap
    private const val SILENCE_THRESHOLD: Double = 1e-6

    /**
     * Extract a non-destructive copy of `[startSample, endSample)` from [pcm], clamping bounds
     * safely to `[0, pcm.size]`. Returns an empty array if [pcm] is empty or the range is empty.
     */
    fun trim(
        pcm: ShortArray,
        startSample: Int,
        endSample: Int,
    ): ShortArray {
        if (pcm.isEmpty()) return ShortArray(0)
        val clampedStart = startSample.coerceIn(0, pcm.size)
        val clampedEnd = endSample.coerceIn(clampedStart, pcm.size)
        if (clampedEnd <= clampedStart) return ShortArray(0)
        return pcm.copyOfRange(clampedStart, clampedEnd)
    }

    /**
     * Apply non-destructive fade-in and fade-out ramps to [pcm].
     * If `fadeInSamples + fadeOutSamples > pcm.size`, both fade lengths are proportionally scaled
     * so they meet cleanly without overlapping.
     */
    fun applyFades(
        pcm: ShortArray,
        sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
        fadeInSec: Float = 0f,
        fadeOutSec: Float = 0f,
        curve: FadeCurve = FadeCurve.EQUAL_POWER,
    ): ShortArray {
        require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
        if (pcm.isEmpty()) return ShortArray(0)
        val (inSamples, outSamples) = resolveFadeSampleCounts(
            sampleCount = pcm.size,
            sampleRateHz = sampleRateHz,
            fadeInSec = fadeInSec,
            fadeOutSec = fadeOutSec,
        )
        val out = pcm.copyOf()
        if (inSamples > 0 || outSamples > 0) {
            applyFadesInPlace(out, inSamples, outSamples, curve)
        }
        return out
    }

    private fun resolveFadeSampleCounts(
        sampleCount: Int,
        sampleRateHz: Int,
        fadeInSec: Float,
        fadeOutSec: Float,
    ): Pair<Int, Int> {
        require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
        if (sampleCount <= 0) return 0 to 0
        var inSamples = if (fadeInSec > 0f && fadeInSec.isFinite()) {
            (fadeInSec.toDouble() * sampleRateHz.toDouble()).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        var outSamples = if (fadeOutSec > 0f && fadeOutSec.isFinite()) {
            (fadeOutSec.toDouble() * sampleRateHz.toDouble()).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        val totalRequested = inSamples.toLong() + outSamples.toLong()
        if (totalRequested > sampleCount.toLong()) {
            val scale = sampleCount.toDouble() / totalRequested.toDouble()
            inSamples = (inSamples * scale).toInt().coerceIn(0, sampleCount)
            outSamples = (sampleCount - inSamples).coerceIn(0, sampleCount)
        }
        return inSamples to outSamples
    }

    internal fun applyFadesInPlace(
        pcm: ShortArray,
        fadeInSamples: Int,
        fadeOutSamples: Int,
        curve: FadeCurve = FadeCurve.EQUAL_POWER,
    ) {
        if (pcm.isEmpty()) return
        val safeIn = fadeInSamples.coerceIn(0, pcm.size)
        val safeOut = fadeOutSamples.coerceIn(0, pcm.size - safeIn)
        if (safeIn > 0) {
            val denom = max(1, safeIn - 1).toDouble()
            for (i in 0 until safeIn) {
                val t = if (safeIn == 1) 0.0 else i.toDouble() / denom
                val gain = when (curve) {
                    FadeCurve.LINEAR -> t
                    FadeCurve.EQUAL_POWER -> sin(t * (PI / 2.0))
                }
                pcm[i] = (pcm[i].toDouble() * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
        if (safeOut > 0) {
            val startIdx = pcm.size - safeOut
            val denom = max(1, safeOut - 1).toDouble()
            for (i in 0 until safeOut) {
                val t = if (safeOut == 1) 1.0 else i.toDouble() / denom
                val gain = when (curve) {
                    FadeCurve.LINEAR -> 1.0 - t
                    FadeCurve.EQUAL_POWER -> cos(t * (PI / 2.0))
                }
                val idx = startIdx + i
                pcm[idx] = (pcm[idx].toDouble() * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }

    /**
     * Normalize [pcm] loudness by peak or target RMS with soft-knee clipping protection so
     * output samples never wrap or hard-clip beyond `[-32768, 32767]`.
     */
    fun normalize(
        pcm: ShortArray,
        mode: NormalizationMode,
        targetPeakDbfs: Float = DEFAULT_TARGET_PEAK_DBFS,
        targetRmsDbfs: Float = DEFAULT_TARGET_RMS_DBFS,
    ): ShortArray {
        val out = pcm.copyOf()
        normalizeInPlace(
            pcm = out,
            mode = mode,
            targetPeakDbfs = targetPeakDbfs,
            targetRmsDbfs = targetRmsDbfs,
        )
        return out
    }

    internal fun normalizeInPlace(
        pcm: ShortArray,
        mode: NormalizationMode,
        targetPeakDbfs: Float = DEFAULT_TARGET_PEAK_DBFS,
        targetRmsDbfs: Float = DEFAULT_TARGET_RMS_DBFS,
    ) {
        if (pcm.isEmpty() || mode == NormalizationMode.NONE) return
        var peakAbs = 0.0
        var sumSq = 0.0
        for (sample in pcm) {
            val v = sample.toDouble() / 32768.0
            val a = abs(v)
            if (a > peakAbs) peakAbs = a
            sumSq += v * v
        }
        if (peakAbs < SILENCE_THRESHOLD) {
            return
        }
        val peakCeiling = dbfsToLinear(targetPeakDbfs.coerceAtMost(-0.1f))
        val gain = when (mode) {
            NormalizationMode.NONE -> 1.0

            NormalizationMode.PEAK -> min(peakCeiling / peakAbs, MAX_NORMALIZATION_GAIN)

            NormalizationMode.TARGET_RMS -> {
                val rms = sqrt(sumSq / pcm.size.toDouble())
                if (rms < SILENCE_THRESHOLD) {
                    1.0
                } else {
                    val targetRms = dbfsToLinear(targetRmsDbfs.coerceIn(-40f, -3f))
                    min(targetRms / rms, MAX_NORMALIZATION_GAIN)
                }
            }
        }
        val softKneeStart = peakCeiling * 0.85
        val softKneeHeadroom = (peakCeiling - softKneeStart).coerceAtLeast(1e-4)
        for (i in pcm.indices) {
            val scaled = (pcm[i].toDouble() / 32768.0) * gain
            val limited = if (mode == NormalizationMode.TARGET_RMS && abs(scaled) > softKneeStart) {
                val sign = if (scaled >= 0.0) 1.0 else -1.0
                val excess = abs(scaled) - softKneeStart
                sign * (softKneeStart + softKneeHeadroom * tanh(excess / softKneeHeadroom))
            } else {
                scaled.coerceIn(-peakCeiling, peakCeiling)
            }
            pcm[i] = (limited * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /**
     * Run the full non-destructive Sound Studio DSP chain: trim -> fade-in/fade-out -> normalize.
     * Allocates at most one trimmed [ShortArray] and applies fade and normalization passes in place.
     */
    fun process(
        pcm: ShortArray,
        spec: SoundStudioEditSpec,
        sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
    ): ShortArray {
        require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
        val working = trim(pcm, spec.startSample, spec.endSample)
        if (working.isEmpty()) return working
        val (fadeInSamples, fadeOutSamples) = resolveFadeSampleCounts(
            sampleCount = working.size,
            sampleRateHz = sampleRateHz,
            fadeInSec = spec.fadeInSec,
            fadeOutSec = spec.fadeOutSec,
        )
        if (fadeInSamples > 0 || fadeOutSamples > 0) {
            applyFadesInPlace(
                pcm = working,
                fadeInSamples = fadeInSamples,
                fadeOutSamples = fadeOutSamples,
                curve = spec.fadeCurve,
            )
        }
        if (spec.normalizationMode != NormalizationMode.NONE) {
            normalizeInPlace(
                pcm = working,
                mode = spec.normalizationMode,
                targetPeakDbfs = spec.targetPeakDbfs,
                targetRmsDbfs = spec.targetRmsDbfs,
            )
        }
        return working
    }

    /**
     * Downsample [pcm] into [bucketCount] normalized peak amplitudes in `[0f, 1f]` for fast
     * waveform rendering without retaining full PCM arrays in the UI layer.
     */
    fun downsampleWaveformPeaks(
        pcm: ShortArray,
        bucketCount: Int = 64,
    ): FloatArray {
        require(bucketCount > 0) { "bucketCount must be positive ($bucketCount)" }
        val peaks = FloatArray(bucketCount)
        if (pcm.isEmpty()) return peaks
        val total = pcm.size
        for (bucket in 0 until bucketCount) {
            val start = ((bucket.toLong() * total) / bucketCount).toInt().coerceIn(0, total - 1)
            val end = (((bucket + 1).toLong() * total) / bucketCount).toInt().coerceIn(start + 1, total)
            var maxAbs = 0
            for (i in start until end) {
                val sampleInt = abs(pcm[i].toInt())
                if (sampleInt > maxAbs) maxAbs = sampleInt
            }
            peaks[bucket] = (maxAbs.toFloat() / 32768f).coerceIn(0f, 1f)
        }
        return peaks
    }

    private fun dbfsToLinear(dbfs: Float): Double = 10.0.pow(dbfs.toDouble() / 20.0)
}
