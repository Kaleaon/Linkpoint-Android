package app.linkpoint.viewer.voice

import app.linkpoint.core.voice.LocalMicMeterState
import app.linkpoint.core.voice.VoiceProcessingSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lock-free, allocation-free 16-bit PCM capture gain scaler and live level/clipping meter
 * processor designed to run directly on WebRTC or Android `AudioRecord` capture threads.
 *
 * - Scales PCM16 little-endian samples in place with saturation clamping (`-32768..32767`) when
 *   [applyGainInPlace] is enabled (fallback path when native WebRTC APM pre-gain is unavailable).
 * - Computes smoothed normalized RMS/peak level (`0f..1f`) and overdriven clipping state matching
 *   Firestorm's five-segment mic tuning meter (`bar0..bar4`, overdriven on segments 4–5).
 * - Throttles [state] updates to ~20 Hz (50 ms) without acquiring locks or allocating per audio
 *   frame.
 */
class LocalMicGainAndMeterProcessor(
    private val publishIntervalNs: Long = DEFAULT_PUBLISH_INTERVAL_NS,
    private val clipHoldNs: Long = DEFAULT_CLIP_HOLD_NS,
    private val nanoClock: () -> Long = System::nanoTime,
) {
    private val _state = MutableStateFlow(LocalMicMeterState.IDLE)
    val state: StateFlow<LocalMicMeterState> = _state.asStateFlow()

    @Volatile private var smoothedLevel: Float = 0f

    @Volatile private var lastPublishNs: Long = Long.MIN_VALUE

    @Volatile private var clipHoldUntilNs: Long = Long.MIN_VALUE

    /**
     * Processes a 16-bit little-endian PCM capture buffer on the audio thread.
     *
     * @param pcmBytes Capture buffer containing 16-bit signed little-endian samples.
     * @param byteLength Number of valid bytes in [pcmBytes].
     * @param micGain Manual microphone gain multiplier in `0.0f..2.0f`.
     * @param applyGainInPlace When `true`, scales samples in [pcmBytes] in place with clamping.
     * @param muted When `true` and [tuningActive] is `false`, zeroes meter output cleanly.
     * @param tuningActive Whether Mic Check tuning mode is active.
     */
    fun processPcm16Le(
        pcmBytes: ByteArray,
        byteLength: Int = pcmBytes.size,
        micGain: Float = VoiceProcessingSettings.DEFAULT_MIC_GAIN,
        applyGainInPlace: Boolean = true,
        muted: Boolean = false,
        tuningActive: Boolean = false,
    ) {
        val nowNs = nanoClock()
        if (muted && !tuningActive) {
            smoothedLevel = 0f
            clipHoldUntilNs = Long.MIN_VALUE
            publishIfDue(
                nowNs = nowNs,
                level = 0f,
                clipping = false,
                tuningActive = false,
                capturing = false,
                force = _state.value.capturing || _state.value.level > 0f || _state.value.clipping,
            )
            return
        }

        val clampedGain = micGain.takeIf { it.isFinite() }
            ?.coerceIn(VoiceProcessingSettings.MIN_MIC_GAIN, VoiceProcessingSettings.MAX_MIC_GAIN)
            ?: VoiceProcessingSettings.DEFAULT_MIC_GAIN
        val sampleCount = (byteLength.coerceIn(0, pcmBytes.size)) / 2
        if (sampleCount <= 0) {
            return
        }

        val shouldScaleBuffer = applyGainInPlace && abs(clampedGain - 1.0f) > UNITY_GAIN_EPSILON
        var sumSquares = 0.0
        var peakAbs = 0.0
        var offset = 0
        for (i in 0 until sampleCount) {
            val lo = pcmBytes[offset].toInt() and 0xFF
            val hi = pcmBytes[offset + 1].toInt()
            val rawSample = (hi shl 8) or lo
            val scaledFloat = rawSample * clampedGain
            val clampedSample = when {
                scaledFloat >= Short.MAX_VALUE.toFloat() -> Short.MAX_VALUE.toInt()
                scaledFloat <= Short.MIN_VALUE.toFloat() -> Short.MIN_VALUE.toInt()
                else -> scaledFloat.roundToInt()
            }
            if (shouldScaleBuffer) {
                pcmBytes[offset] = (clampedSample and 0xFF).toByte()
                pcmBytes[offset + 1] = ((clampedSample ushr 8) and 0xFF).toByte()
            }
            val norm = abs(clampedSample) / FULL_SCALE_DOUBLE
            sumSquares += norm * norm
            if (norm > peakAbs) {
                peakAbs = norm
            }
            offset += 2
        }

        val rms = sqrt(sumSquares / sampleCount).toFloat()
        // Blend RMS (speech loudness) with peak (transients) and gently boost conversational speech
        // so normal voice lights segments 2–3 while hot signals reach segments 4–5.
        val instantaneous = ((rms * 1.85f) + (peakAbs.toFloat() * 0.25f)).coerceIn(0f, 1f)
        val prev = smoothedLevel
        val alpha = if (instantaneous > prev) ATTACK_ALPHA else RELEASE_ALPHA
        val nextLevel = (prev + alpha * (instantaneous - prev)).coerceIn(0f, 1f)
        smoothedLevel = if (nextLevel < NOISE_FLOOR_SNAP) 0f else nextLevel

        val instantClipping = peakAbs >= CLIPPING_PEAK_THRESHOLD || nextLevel >= CLIPPING_LEVEL_THRESHOLD
        if (instantClipping) {
            clipHoldUntilNs = nowNs + clipHoldNs
        }
        val clipping = instantClipping || (clipHoldUntilNs != Long.MIN_VALUE && nowNs <= clipHoldUntilNs)

        publishIfDue(
            nowNs = nowNs,
            level = smoothedLevel,
            clipping = clipping,
            tuningActive = tuningActive,
            capturing = true,
            force = _state.value.tuningActive != tuningActive || !_state.value.capturing,
        )
    }

    /** Immediately updates tuning/capturing flags (e.g. when starting or stopping Mic Check). */
    fun setMode(tuningActive: Boolean, capturing: Boolean) {
        val nowNs = nanoClock()
        if (!capturing) {
            smoothedLevel = 0f
            clipHoldUntilNs = Long.MIN_VALUE
        }
        lastPublishNs = nowNs
        _state.value = LocalMicMeterState(
            level = if (capturing) smoothedLevel else 0f,
            clipping = if (capturing) _state.value.clipping else false,
            tuningActive = tuningActive,
            capturing = capturing,
        )
    }

    /** Resets smoothed state and publishes [LocalMicMeterState.IDLE]. */
    fun reset() {
        smoothedLevel = 0f
        clipHoldUntilNs = Long.MIN_VALUE
        lastPublishNs = Long.MIN_VALUE
        _state.value = LocalMicMeterState.IDLE
    }

    private fun publishIfDue(
        nowNs: Long,
        level: Float,
        clipping: Boolean,
        tuningActive: Boolean,
        capturing: Boolean,
        force: Boolean,
    ) {
        val last = lastPublishNs
        if (!force && last != Long.MIN_VALUE && (nowNs - last) < publishIntervalNs) {
            return
        }
        lastPublishNs = nowNs
        val current = _state.value
        val quantized = (level * 100f).roundToInt() / 100f
        if (current.level == quantized &&
            current.clipping == clipping &&
            current.tuningActive == tuningActive &&
            current.capturing == capturing
        ) {
            return
        }
        _state.value = LocalMicMeterState(
            level = quantized,
            clipping = clipping,
            tuningActive = tuningActive,
            capturing = capturing,
        )
    }

    companion object {
        /** ~20 Hz meter update cadence (50 ms). */
        const val DEFAULT_PUBLISH_INTERVAL_NS: Long = 50_000_000L

        /** Hold clipping indicator briefly (300 ms) so transient peaks stay readable. */
        const val DEFAULT_CLIP_HOLD_NS: Long = 300_000_000L

        /** Peak amplitude threshold (`~-1.1 dBFS`) marking overdriven/clipped capture. */
        const val CLIPPING_PEAK_THRESHOLD: Double = 0.88

        /** Normalized level threshold corresponding to segments 4–5 overdriven zone. */
        const val CLIPPING_LEVEL_THRESHOLD: Float = 0.78f

        private const val FULL_SCALE_DOUBLE: Double = 32768.0
        private const val UNITY_GAIN_EPSILON: Float = 0.001f
        private const val ATTACK_ALPHA: Float = 0.55f
        private const val RELEASE_ALPHA: Float = 0.22f
        private const val NOISE_FLOOR_SNAP: Float = 0.01f
    }
}
