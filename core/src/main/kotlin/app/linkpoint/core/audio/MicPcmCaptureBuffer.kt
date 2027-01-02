package app.linkpoint.core.audio

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-JVM 44.1 kHz mono 16-bit PCM capture buffer for on-device microphone recording.
 *
 * Defaults to Second Life's 30-second single-clip limit ([DEFAULT_MAX_SAMPLES] = 1,323,000 samples)
 * and supports configurable extended studio capture up to [EXTENDED_MAX_DURATION_SEC] (300 seconds,
 * 10 Second Life chunks, ~26.5 MB of 16-bit mono PCM). Serializes recorded audio into a standard
 * RIFF WAVE (`.wav`) payload that feeds directly into [WavPcmParser] and
 * `AndroidVorbisAudioTranscoder`.
 */
class MicPcmCaptureBuffer(
    val sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
    val maxDurationSec: Float = WavPcmParser.SL_MAX_SOUND_DURATION_SEC,
) {
    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
        require(maxDurationSec > 0f && maxDurationSec.isFinite()) { "maxDurationSec must be positive ($maxDurationSec)" }
        require(maxDurationSec <= EXTENDED_MAX_DURATION_SEC) {
            "maxDurationSec ($maxDurationSec) exceeds hard studio ceiling ($EXTENDED_MAX_DURATION_SEC s)"
        }
    }

    /** Hard upper bound on mono PCM samples stored in this buffer. */
    val maxSamples: Int = (sampleRateHz.toDouble() * maxDurationSec.toDouble()).toInt().coerceAtLeast(1)

    private var samples = ShortArray(min(maxSamples, sampleRateHz * 4))
    private var count = 0

    /** Number of mono 16-bit PCM samples currently buffered. */
    val sampleCount: Int get() = count

    /** Current backing array capacity in samples (for memory diagnostics and tests). */
    val backingCapacitySamples: Int get() = samples.size

    /** Recorded duration in seconds. */
    val durationSec: Float get() = count.toFloat() / sampleRateHz.toFloat()

    /** Remaining recordable time in seconds (clamped to `>= 0f`). */
    val remainingSec: Float get() = ((maxSamples - count).coerceAtLeast(0)).toFloat() / sampleRateHz.toFloat()

    /** True once the buffer has reached the configured duration cap. */
    val isFull: Boolean get() = count >= maxSamples

    /**
     * Append up to [length] mono 16-bit PCM samples from [chunk], clamping at [maxSamples].
     * Returns the number of samples actually accepted (`0` when already full).
     */
    fun append(chunk: ShortArray, length: Int = chunk.size): Int {
        val safeLen = length.coerceIn(0, chunk.size)
        if (safeLen == 0 || count >= maxSamples) return 0
        val toCopy = min(safeLen, maxSamples - count)
        ensureCapacity(count + toCopy)
        chunk.copyInto(samples, destinationOffset = count, startIndex = 0, endIndex = toCopy)
        count += toCopy
        return toCopy
    }

    /** Reset the buffer to empty without reallocating backing storage. */
    fun reset() {
        count = 0
    }

    /**
     * Clear buffered samples and release backing storage to honor OS memory trim signals.
     * The buffer remains reusable for subsequent captures (re-allocating lazily on [append]).
     */
    fun releaseBackingStorage() {
        count = 0
        if (samples.isNotEmpty()) {
            samples = ShortArray(0)
        }
    }

    /** Copy out the exact recorded mono 16-bit PCM samples. */
    fun toPcm16Array(): ShortArray = samples.copyOf(count)

    /**
     * Serialize the buffered mono 16-bit PCM samples into a valid RIFF WAVE (`.wav`) byte array
     * (PCM format 1, 1 channel, [sampleRateHz], 16 bits/sample).
     */
    fun toWavBytes(): ByteArray = encodePcm16MonoToWav(toPcm16Array(), sampleRateHz)

    private fun ensureCapacity(needed: Int) {
        if (needed <= samples.size) return
        val baseSize = if (samples.isEmpty()) min(maxSamples, sampleRateHz * 4) else samples.size * 2
        val grown = min(maxSamples, maxOf(needed, baseSize))
        samples = samples.copyOf(grown)
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ: Int = WavPcmParser.SL_SAMPLE_RATE_HZ
        const val DEFAULT_MAX_DURATION_SEC: Float = WavPcmParser.SL_MAX_SOUND_DURATION_SEC
        const val DEFAULT_MAX_SAMPLES: Int = DEFAULT_SAMPLE_RATE_HZ * 30
        const val EXTENDED_MAX_DURATION_SEC: Float = 300.0f
        const val EXTENDED_MAX_SAMPLES: Int = DEFAULT_SAMPLE_RATE_HZ * 300

        /**
         * Compute normalized RMS audio level in `[0f, 1f]` for a live microphone level meter.
         */
        fun computeNormalizedLevel(chunk: ShortArray, length: Int = chunk.size): Float {
            val safeLen = length.coerceIn(0, chunk.size)
            if (safeLen == 0) return 0f
            var sumSq = 0.0
            for (i in 0 until safeLen) {
                val normalized = chunk[i].toDouble() / 32768.0
                sumSq += normalized * normalized
            }
            val rms = sqrt(sumSq / safeLen.toDouble()).toFloat()
            // Boost slightly for human-readable mic meter response while clamping to [0, 1].
            return (rms * 2.5f).coerceIn(0f, 1f)
        }

        /**
         * Encode mono 16-bit PCM samples into a standard 44-byte-header RIFF WAVE (`.wav`) container.
         */
        fun encodePcm16MonoToWav(
            pcm16Mono: ShortArray,
            sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        ): ByteArray {
            val channels = 1
            val bitsPerSample = 16
            val bytesPerSample = bitsPerSample / 8
            val byteRate = sampleRateHz * channels * bytesPerSample
            val blockAlign = channels * bytesPerSample
            val dataSize = pcm16Mono.size * bytesPerSample
            val riffChunkSize = 36 + dataSize
            val out = ByteArray(44 + dataSize)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            // RIFF header
            val _ = bb.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
            val _ = bb.putInt(riffChunkSize)
            val _ = bb.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
            // fmt chunk
            val _ = bb.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
            val _ = bb.putInt(16) // PCM fmt chunk size
            val _ = bb.putShort(1) // AudioFormat = 1 (PCM)
            val _ = bb.putShort(channels.toShort())
            val _ = bb.putInt(sampleRateHz)
            val _ = bb.putInt(byteRate)
            val _ = bb.putShort(blockAlign.toShort())
            val _ = bb.putShort(bitsPerSample.toShort())
            // data chunk
            val _ = bb.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
            val _ = bb.putInt(dataSize)
            for (sample in pcm16Mono) {
                val _ = bb.putShort(sample)
            }
            return out
        }

        /**
         * Stream mono 16-bit PCM samples in `[startIndex, endIndex)` into [output] as a standard
         * 44-byte-header RIFF WAVE (`.wav`) container without materializing the full WAV payload
         * in memory. Byte-for-byte compatible with [encodePcm16MonoToWav] and [WavPcmParser].
         */
        fun writePcm16MonoToWav(
            pcm16Mono: ShortArray,
            output: OutputStream,
            sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
            startIndex: Int = 0,
            endIndex: Int = pcm16Mono.size,
        ) {
            require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
            val safeStart = startIndex.coerceIn(0, pcm16Mono.size)
            val safeEnd = endIndex.coerceIn(safeStart, pcm16Mono.size)
            val sampleCount = safeEnd - safeStart
            val channels = 1
            val bitsPerSample = 16
            val bytesPerSample = bitsPerSample / 8
            val byteRate = sampleRateHz * channels * bytesPerSample
            val blockAlign = channels * bytesPerSample
            val dataSize = sampleCount * bytesPerSample
            val riffChunkSize = 36 + dataSize

            val header = ByteArray(44)
            val hbb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            // RIFF header
            val _ = hbb.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
            val _ = hbb.putInt(riffChunkSize)
            val _ = hbb.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
            // fmt chunk
            val _ = hbb.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
            val _ = hbb.putInt(16) // PCM fmt chunk size
            val _ = hbb.putShort(1) // AudioFormat = 1 (PCM)
            val _ = hbb.putShort(channels.toShort())
            val _ = hbb.putInt(sampleRateHz)
            val _ = hbb.putInt(byteRate)
            val _ = hbb.putShort(blockAlign.toShort())
            val _ = hbb.putShort(bitsPerSample.toShort())
            // data chunk
            val _ = hbb.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
            val _ = hbb.putInt(dataSize)
            output.write(header)

            // Stream PCM payload in bounded 16 KB (8,192-sample) little-endian chunks.
            val chunkSamples = 8192
            val buf = ByteArray(chunkSamples * bytesPerSample)
            var offset = safeStart
            while (offset < safeEnd) {
                val count = min(chunkSamples, safeEnd - offset)
                var outIdx = 0
                for (i in 0 until count) {
                    val sample = pcm16Mono[offset + i].toInt()
                    buf[outIdx++] = (sample and 0xFF).toByte()
                    buf[outIdx++] = ((sample ushr 8) and 0xFF).toByte()
                }
                output.write(buf, 0, outIdx)
                offset += count
            }
        }
    }
}
