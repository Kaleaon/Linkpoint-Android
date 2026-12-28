package app.linkpoint.viewer.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import app.linkpoint.core.audio.BinauralHrtfMixer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Decodes cached Second Life Ogg Vorbis (`.ogg`) sound assets into mono floating-point PCM buffers
 * (`[-1f, 1f]`) at a configurable sample rate (defaulting to [BinauralHrtfMixer.SAMPLE_RATE_HZ])
 * using Android's platform [MediaExtractor] and [MediaCodec] decoders.
 *
 * Accepts either in-memory bytes (via [MediaDataSource], avoiding disk reads on cache hit) or a
 * staged `.ogg` [File] on disk (after `SoundFetcher.trimMemory()`).
 */
internal object OggVorbisPcmDecoder {

    private const val TAG = "OggVorbisPcmDecoder"
    private const val TIMEOUT_US = 10_000L

    /** Monotonic wall-clock cap for decoding a single sound clip (covers slow 35 s software decodes). */
    internal const val DECODE_DEADLINE_NANOS = 5_000_000_000L

    /** Maximum consecutive poll iterations with no input queued, output dequeued, or format change. */
    internal const val MAX_CONSECUTIVE_IDLE_POLLS = 100

    /** Second Life caps sounds at 30 s; allow a 35 s safety ceiling to guard against corrupt files. */
    internal const val MAX_DECODED_SECONDS = 35

    internal class OutputBufferInfo(
        var offset: Int = 0,
        var size: Int = 0,
        var flags: Int = 0,
    )

    internal data class OutputAudioFormat(
        val sampleRate: Int? = null,
        val channelCount: Int? = null,
        val pcmEncoding: Int? = null,
    )

    internal interface SampleInputAdapter {
        fun readSampleData(buffer: ByteBuffer, offset: Int): Int

        fun sampleTimeUs(): Long

        fun advance(): Boolean
    }

    internal interface DecoderCodecAdapter {
        fun dequeueInputBuffer(timeoutUs: Long): Int

        fun getInputBuffer(index: Int): ByteBuffer?

        fun queueInputBuffer(
            index: Int,
            offset: Int,
            size: Int,
            presentationTimeUs: Long,
            flags: Int,
        )

        fun dequeueOutputBuffer(info: OutputBufferInfo, timeoutUs: Long): Int

        fun getOutputFormat(): OutputAudioFormat

        fun getOutputBuffer(index: Int): ByteBuffer?

        fun releaseOutputBuffer(index: Int, render: Boolean)
    }

    internal fun maxDecodedSamplesForRate(sampleRateHz: Int): Int {
        require(sampleRateHz > 0) { "sampleRateHz must be positive, was $sampleRateHz" }
        return (sampleRateHz.toLong() * MAX_DECODED_SECONDS)
            .coerceIn(1L, Int.MAX_VALUE.toLong())
            .toInt()
    }

    internal fun isSupportedPcmEncoding(pcmEncoding: Int): Boolean = pcmEncoding == AudioFormat.ENCODING_PCM_16BIT || pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT

    fun decode(
        bytes: ByteArray?,
        stagedFile: File?,
        targetSampleRateHz: Int = BinauralHrtfMixer.SAMPLE_RATE_HZ,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ): FloatArray? {
        if (targetSampleRateHz <= 0) {
            Log.w(TAG, "Invalid target sample rate for Ogg decode: $targetSampleRateHz")
            return null
        }
        if (bytes == null && (stagedFile == null || !stagedFile.isFile || stagedFile.length() <= 0L)) {
            return null
        }
        if (isCancelled() || Thread.currentThread().isInterrupted) {
            Log.w(TAG, "Ogg decode cancelled before starting")
            return null
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (bytes != null && bytes.isNotEmpty()) {
                extractor.setDataSource(ByteArrayMediaDataSource(bytes))
            } else if (stagedFile != null && stagedFile.isFile) {
                extractor.setDataSource(stagedFile.absolutePath)
            } else {
                return null
            }

            val trackIndex = findAudioTrack(extractor)
            if (trackIndex < 0) return null
            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                BinauralHrtfMixer.SAMPLE_RATE_HZ
            }
            val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            return decodeLoop(
                input = MediaExtractorInputAdapter(extractor),
                codec = MediaCodecDecoderAdapter(decoder),
                initialSampleRateHz = sampleRate,
                initialChannelCount = channelCount,
                initialPcmEncoding = AudioFormat.ENCODING_PCM_16BIT,
                targetSampleRateHz = targetSampleRateHz,
                isCancelled = isCancelled,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode Ogg sound to PCM: ${e.message}")
            return null
        } finally {
            codec?.let {
                val _ = runCatching { it.stop() }
                val _ = runCatching { it.release() }
            }
            val _ = runCatching { extractor.release() }
        }
    }

    internal fun decodeLoop(
        input: SampleInputAdapter,
        codec: DecoderCodecAdapter,
        initialSampleRateHz: Int,
        initialChannelCount: Int,
        initialPcmEncoding: Int = AudioFormat.ENCODING_PCM_16BIT,
        targetSampleRateHz: Int = BinauralHrtfMixer.SAMPLE_RATE_HZ,
        nanoTime: () -> Long = System::nanoTime,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
        deadlineNanos: Long = DECODE_DEADLINE_NANOS,
        maxConsecutiveIdlePolls: Int = MAX_CONSECUTIVE_IDLE_POLLS,
    ): FloatArray? {
        require(deadlineNanos > 0L) { "deadlineNanos must be positive, was $deadlineNanos" }
        require(maxConsecutiveIdlePolls > 0) {
            "maxConsecutiveIdlePolls must be positive, was $maxConsecutiveIdlePolls"
        }
        if (targetSampleRateHz <= 0) {
            Log.w(TAG, "Invalid target sample rate for Ogg decode: $targetSampleRateHz")
            return null
        }

        var sampleRate = initialSampleRateHz
        var channelCount = initialChannelCount.coerceAtLeast(1)
        var pcmEncoding = initialPcmEncoding
        val info = OutputBufferInfo()
        var inputDone = false
        var outputDone = false
        val maxDecodedSamples = maxDecodedSamplesForRate(targetSampleRateHz)
        val monoAccumulator = FloatAccumulator(initialCapacity = 16_384, maxCapacity = maxDecodedSamples)
        val startNs = nanoTime()
        var consecutiveIdlePolls = 0

        while (!outputDone) {
            if (isCancelled() || Thread.currentThread().isInterrupted) {
                Log.w(TAG, "Ogg decode cancelled")
                return null
            }
            if (nanoTime() - startNs >= deadlineNanos) {
                Log.w(TAG, "Ogg decode timed out after ${deadlineNanos / 1_000_000L} ms")
                return null
            }

            var madeProgress = false

            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf == null) {
                        Log.w(TAG, "MediaCodec returned null input buffer at index $inIdx")
                        return null
                    }
                    val sampleSize = input.readSampleData(inBuf, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(
                            inIdx,
                            0,
                            0,
                            0L,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputDone = true
                    } else {
                        val ptsUs = input.sampleTimeUs().coerceAtLeast(0L)
                        codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                        val _ = input.advance()
                    }
                    madeProgress = true
                }
            }

            val outIdx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFmt = codec.getOutputFormat()
                    outFmt.sampleRate?.let { sampleRate = it.coerceAtLeast(8_000) }
                    outFmt.channelCount?.let { channelCount = it.coerceAtLeast(1) }
                    outFmt.pcmEncoding?.let {
                        pcmEncoding = it
                        if (!isSupportedPcmEncoding(pcmEncoding)) {
                            Log.w(TAG, "Unsupported MediaCodec PCM encoding: $pcmEncoding")
                            return null
                        }
                    }
                    madeProgress = true
                }

                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && !monoAccumulator.isFull) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val slice = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                        if (!appendDownmixedMono(slice, channelCount, pcmEncoding, monoAccumulator)) {
                            Log.w(TAG, "Unsupported MediaCodec PCM encoding: $pcmEncoding")
                            codec.releaseOutputBuffer(outIdx, false)
                            return null
                        }
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outIdx, false)
                    madeProgress = true
                    if (eos || monoAccumulator.isFull) {
                        outputDone = true
                    }
                }
            }

            if (!outputDone) {
                if (madeProgress) {
                    consecutiveIdlePolls = 0
                } else {
                    consecutiveIdlePolls++
                    if (consecutiveIdlePolls >= maxConsecutiveIdlePolls) {
                        Log.w(TAG, "Ogg decode stalled after $consecutiveIdlePolls consecutive idle polls")
                        return null
                    }
                }
            }
        }

        val rawMono = monoAccumulator.toFloatArray()
        if (rawMono.isEmpty()) return null
        return if (sampleRate == targetSampleRateHz) {
            rawMono
        } else {
            resampleLinear(rawMono, sampleRate, targetSampleRateHz)
        }
    }

    private class MediaExtractorInputAdapter(
        private val extractor: MediaExtractor,
    ) : SampleInputAdapter {
        override fun readSampleData(buffer: ByteBuffer, offset: Int): Int = extractor.readSampleData(buffer, offset)

        override fun sampleTimeUs(): Long = extractor.sampleTime

        override fun advance(): Boolean = extractor.advance()
    }

    private class MediaCodecDecoderAdapter(
        private val decoder: MediaCodec,
    ) : DecoderCodecAdapter {
        private val bufferInfo = MediaCodec.BufferInfo()

        override fun dequeueInputBuffer(timeoutUs: Long): Int = decoder.dequeueInputBuffer(timeoutUs)

        override fun getInputBuffer(index: Int): ByteBuffer? = decoder.getInputBuffer(index)

        override fun queueInputBuffer(
            index: Int,
            offset: Int,
            size: Int,
            presentationTimeUs: Long,
            flags: Int,
        ) = decoder.queueInputBuffer(index, offset, size, presentationTimeUs, flags)

        override fun dequeueOutputBuffer(info: OutputBufferInfo, timeoutUs: Long): Int {
            val index = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
            if (index >= 0) {
                info.offset = bufferInfo.offset
                info.size = bufferInfo.size
                info.flags = bufferInfo.flags
            }
            return index
        }

        override fun getOutputFormat(): OutputAudioFormat {
            val outFmt = decoder.outputFormat
            return OutputAudioFormat(
                sampleRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    null
                },
                channelCount = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    null
                },
                pcmEncoding = if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else {
                    null
                },
            )
        }

        override fun getOutputBuffer(index: Int): ByteBuffer? = decoder.getOutputBuffer(index)

        override fun releaseOutputBuffer(index: Int, render: Boolean) = decoder.releaseOutputBuffer(index, render)
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    internal fun decodePcmBufferToMono(
        buffer: ByteBuffer,
        channelCount: Int,
        pcmEncoding: Int,
        maxSamples: Int = maxDecodedSamplesForRate(BinauralHrtfMixer.SAMPLE_RATE_HZ),
    ): FloatArray? {
        if (channelCount <= 0 || maxSamples <= 0 || !isSupportedPcmEncoding(pcmEncoding)) {
            return null
        }
        val accumulator = FloatAccumulator(initialCapacity = 1_024, maxCapacity = maxSamples)
        val slice = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        if (!appendDownmixedMono(slice, channelCount, pcmEncoding, accumulator)) {
            return null
        }
        return accumulator.toFloatArray()
    }

    internal fun appendDownmixedMono(
        buffer: ByteBuffer,
        channelCount: Int,
        pcmEncoding: Int,
        out: FloatAccumulator,
    ): Boolean {
        if (channelCount <= 0) return false
        val invChannels = 1f / channelCount.toFloat()
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floatBuf = buffer.asFloatBuffer()
                val frameCount = floatBuf.remaining() / channelCount
                for (f in 0 until frameCount) {
                    var sum = 0f
                    for (c in 0 until channelCount) {
                        val sample = floatBuf.get()
                        sum += if (sample.isFinite()) sample else 0f
                    }
                    if (!out.add((sum * invChannels).coerceIn(-1f, 1f))) return true
                }
                true
            }

            AudioFormat.ENCODING_PCM_16BIT -> {
                val shortBuf = buffer.asShortBuffer()
                val frameCount = shortBuf.remaining() / channelCount
                val scale = invChannels / 32768f
                for (f in 0 until frameCount) {
                    var sum = 0f
                    for (c in 0 until channelCount) {
                        sum += shortBuf.get().toFloat()
                    }
                    if (!out.add((sum * scale).coerceIn(-1f, 1f))) return true
                }
                true
            }

            else -> false
        }
    }

    internal fun resampleLinear(input: FloatArray, srcRateHz: Int, dstRateHz: Int): FloatArray {
        if (input.isEmpty() || srcRateHz <= 0 || dstRateHz <= 0 || srcRateHz == dstRateHz) return input
        val maxSamples = maxDecodedSamplesForRate(dstRateHz)
        val outLen = ((input.size.toLong() * dstRateHz) / srcRateHz)
            .coerceIn(1L, maxSamples.toLong())
            .toInt()
        val out = FloatArray(outLen)
        val ratio = srcRateHz.toDouble() / dstRateHz.toDouble()
        val lastIdx = input.size - 1
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = min(idx0 + 1, lastIdx)
            val frac = (srcPos - idx0).toFloat()
            out[i] = input[idx0] + (input[idx1] - input[idx0]) * frac
        }
        return out
    }

    internal class FloatAccumulator(initialCapacity: Int, private val maxCapacity: Int) {
        private var data = FloatArray(initialCapacity.coerceAtMost(maxCapacity))
        private var size = 0

        val isFull: Boolean get() = size >= maxCapacity

        fun add(value: Float): Boolean {
            if (size >= maxCapacity) return false
            if (size == data.size) {
                val nextSize = (data.size * 2).coerceAtMost(maxCapacity)
                data = data.copyOf(nextSize)
            }
            data[size++] = value
            return true
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }

    private class ByteArrayMediaDataSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val start = position.toInt()
            val available = (bytes.size - start).coerceAtMost(size)
            bytes.copyInto(buffer, destinationOffset = offset, startIndex = start, endIndex = start + available)
            return available
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() = Unit
    }
}
