package app.linkpoint.viewer.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Pure-JVM, allocation-free bass onset detector operating on decoded PCM audio samples.
 *
 * Isolates low-frequency bass energy (40–150 Hz) via cascaded first-order high-pass and
 * low-pass IIR filters, computes RMS energy across fixed ~20 ms analysis frames, and
 * emits normalized onset strengths in `[0.15f, 1.0f]` when bass energy rises sharply above
 * an adaptive exponential moving average.
 *
 * All state lives in primitive fields so the Media3 audio rendering thread incurs zero
 * per-buffer heap allocations and zero locks.
 */
internal class BassBeatOnsetDetector(
    private val onBeatDetected: (strength: Float) -> Unit,
    private val frameDurationMs: Int = DEFAULT_FRAME_DURATION_MS,
    private val minRefractoryMs: Int = DEFAULT_REFRACTORY_MS,
) {
    private var sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ
    private var channelCount: Int = 2
    private var frameSizeSamples: Int = computeFrameSize(DEFAULT_SAMPLE_RATE_HZ, frameDurationMs)
    private var refractorySamples: Int = computeFrameSize(DEFAULT_SAMPLE_RATE_HZ, minRefractoryMs)

    // Filter coefficients for 40 Hz high-pass and 150 Hz low-pass.
    private var hpAlpha: Float = computeHighPassAlpha(DEFAULT_SAMPLE_RATE_HZ, HIGH_PASS_CUTOFF_HZ)
    private var lpAlpha: Float = computeLowPassAlpha(DEFAULT_SAMPLE_RATE_HZ, LOW_PASS_CUTOFF_HZ)

    // IIR filter state.
    private var prevInput: Float = 0f
    private var hpState: Float = 0f
    private var lpState: Float = 0f

    // Frame energy accumulator & adaptive onset tracker.
    private var frameSumSq: Float = 0f
    private var frameSampleCount: Int = 0
    private var baselineEnergy: Float = 0f
    private var previousFrameEnergy: Float = 0f
    private var samplesSinceLastBeat: Int = refractorySamples
    private var hasWarmBaseline: Boolean = false

    fun configure(sampleRateHz: Int, channelCount: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8_000)
        this.channelCount = channelCount.coerceAtLeast(1)
        this.frameSizeSamples = computeFrameSize(this.sampleRateHz, frameDurationMs)
        this.refractorySamples = computeFrameSize(this.sampleRateHz, minRefractoryMs)
        this.hpAlpha = computeHighPassAlpha(this.sampleRateHz, HIGH_PASS_CUTOFF_HZ)
        this.lpAlpha = computeLowPassAlpha(this.sampleRateHz, LOW_PASS_CUTOFF_HZ)
        reset()
    }

    fun reset() {
        prevInput = 0f
        hpState = 0f
        lpState = 0f
        frameSumSq = 0f
        frameSampleCount = 0
        baselineEnergy = 0f
        previousFrameEnergy = 0f
        samplesSinceLastBeat = refractorySamples
        hasWarmBaseline = false
    }

    /**
     * Processes little-endian 16-bit signed PCM directly from [buffer] between
     * `buffer.position()` and `buffer.limit()` without mutating buffer cursors or allocating.
     */
    fun processPcm16(buffer: ByteBuffer) {
        val channels = channelCount
        val bytesPerFrame = channels * 2
        if (bytesPerFrame <= 0) return
        val start = buffer.position()
        val end = buffer.limit()
        var offset = start
        val invScale = 1f / (32768f * channels)
        while (offset + bytesPerFrame <= end) {
            var sum = 0f
            var ch = 0
            while (ch < channels) {
                sum += buffer.getShort(offset + ch * 2).toFloat()
                ch++
            }
            processMonoSample(sum * invScale)
            offset += bytesPerFrame
        }
    }

    /**
     * Processes little-endian 32-bit float PCM directly from [buffer] between
     * `buffer.position()` and `buffer.limit()` without mutating buffer cursors or allocating.
     */
    fun processPcmFloat(buffer: ByteBuffer) {
        val channels = channelCount
        val bytesPerFrame = channels * 4
        if (bytesPerFrame <= 0) return
        val start = buffer.position()
        val end = buffer.limit()
        var offset = start
        val invChannels = 1f / channels
        while (offset + bytesPerFrame <= end) {
            var sum = 0f
            var ch = 0
            while (ch < channels) {
                val sample = buffer.getFloat(offset + ch * 4)
                if (sample.isFinite()) {
                    sum += sample
                }
                ch++
            }
            processMonoSample(sum * invChannels)
            offset += bytesPerFrame
        }
    }

    /**
     * Convenience entry point for pure-JVM tests feeding interleaved 16-bit PCM frames.
     */
    fun processPcm16Array(samples: ShortArray, length: Int = samples.size) {
        val channels = channelCount
        if (channels <= 0) return
        val safeLength = length.coerceIn(0, samples.size)
        val invScale = 1f / (32768f * channels)
        var i = 0
        while (i + channels <= safeLength) {
            var sum = 0f
            var ch = 0
            while (ch < channels) {
                sum += samples[i + ch].toFloat()
                ch++
            }
            processMonoSample(sum * invScale)
            i += channels
        }
    }

    private fun processMonoSample(sample: Float) {
        // 1st-order high-pass at 40 Hz to strip DC offset and sub-audible rumble.
        val hp = hpAlpha * (hpState + sample - prevInput)
        prevInput = sample
        hpState = hp

        // 1st-order low-pass at 150 Hz to isolate kick/bass energy.
        val lp = lpState + lpAlpha * (hp - lpState)
        lpState = lp

        frameSumSq += lp * lp
        frameSampleCount++
        if (samplesSinceLastBeat < refractorySamples) {
            samplesSinceLastBeat++
        }

        if (frameSampleCount >= frameSizeSamples) {
            evaluateFrame()
        }
    }

    private fun evaluateFrame() {
        val rms = sqrt(frameSumSq / frameSampleCount.toFloat())
        frameSumSq = 0f
        frameSampleCount = 0

        if (!hasWarmBaseline) {
            baselineEnergy = rms
            previousFrameEnergy = rms
            hasWarmBaseline = true
            return
        }

        val adaptiveThreshold = maxOf(MIN_BASS_ENERGY_RMS, baselineEnergy * ONSET_THRESHOLD_RATIO)
        val isRising = rms > previousFrameEnergy * RISING_FLUX_RATIO
        if (rms >= adaptiveThreshold && isRising && samplesSinceLastBeat >= refractorySamples) {
            val excessRatio = (rms - adaptiveThreshold) / (adaptiveThreshold * 1.4f)
            val strength = (0.35f + excessRatio * 0.65f).coerceIn(MIN_BEAT_STRENGTH, 1f)
            samplesSinceLastBeat = 0
            onBeatDetected(strength)
        }

        // Update exponential moving average (faster attack on sustained loudness, slower decay).
        val alpha = if (rms > baselineEnergy) BASELINE_ATTACK_ALPHA else BASELINE_DECAY_ALPHA
        baselineEnergy += alpha * (rms - baselineEnergy)
        previousFrameEnergy = rms
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ: Int = 44_100
        const val DEFAULT_FRAME_DURATION_MS: Int = 20
        const val DEFAULT_REFRACTORY_MS: Int = 180
        const val HIGH_PASS_CUTOFF_HZ: Float = 40f
        const val LOW_PASS_CUTOFF_HZ: Float = 150f
        const val MIN_BASS_ENERGY_RMS: Float = 0.035f
        const val ONSET_THRESHOLD_RATIO: Float = 1.55f
        const val RISING_FLUX_RATIO: Float = 1.15f
        const val BASELINE_ATTACK_ALPHA: Float = 0.14f
        const val BASELINE_DECAY_ALPHA: Float = 0.05f
        const val MIN_BEAT_STRENGTH: Float = 0.15f

        internal fun computeFrameSize(sampleRateHz: Int, durationMs: Int): Int = ((sampleRateHz.toLong() * durationMs.toLong()) / 1_000L).toInt().coerceAtLeast(1)

        internal fun computeHighPassAlpha(sampleRateHz: Int, cutoffHz: Float): Float {
            val rc = 1.0 / (2.0 * PI * cutoffHz.toDouble())
            val dt = 1.0 / sampleRateHz.toDouble()
            return (rc / (rc + dt)).toFloat()
        }

        internal fun computeLowPassAlpha(sampleRateHz: Int, cutoffHz: Float): Float {
            val rc = 1.0 / (2.0 * PI * cutoffHz.toDouble())
            val dt = 1.0 / sampleRateHz.toDouble()
            return (dt / (rc + dt)).toFloat()
        }
    }
}

/**
 * Lock-free pass-through Media3 [BaseAudioProcessor] that taps decoded PCM from the primary
 * parcel music stream to drive beat-reactive haptics without microphone capture.
 *
 * When [isAnalysisEnabled] returns `false`, PCM analysis is bypassed completely so idle CPU
 * overhead stays near zero.
 */
@OptIn(UnstableApi::class)
class ParcelAudioBeatProcessor(
    private val isAnalysisEnabled: () -> Boolean,
    onBeatDetected: (strength: Float) -> Unit,
) : BaseAudioProcessor() {
    private val detector = BassBeatOnsetDetector(onBeatDetected = onBeatDetected)
    private var analysisWasEnabled: Boolean = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supported) {
            return AudioFormat.NOT_SET
        }
        detector.configure(
            sampleRateHz = inputAudioFormat.sampleRate,
            channelCount = inputAudioFormat.channelCount,
        )
        analysisWasEnabled = false
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val enabled = isAnalysisEnabled()
        if (enabled) {
            if (!analysisWasEnabled) {
                detector.reset()
                analysisWasEnabled = true
            }
            when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT -> detector.processPcm16(inputBuffer)
                C.ENCODING_PCM_FLOAT -> detector.processPcmFloat(inputBuffer)
                else -> Unit
            }
        } else if (analysisWasEnabled) {
            detector.reset()
            analysisWasEnabled = false
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        val _ = outputBuffer.put(inputBuffer)
        val _ = outputBuffer.flip()
    }

    override fun onFlush() {
        detector.reset()
        analysisWasEnabled = false
    }

    override fun onReset() {
        detector.reset()
        analysisWasEnabled = false
    }
}
