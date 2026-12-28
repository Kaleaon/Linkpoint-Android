package app.linkpoint.viewer.audio

import android.media.AudioFormat
import android.media.MediaCodec
import app.linkpoint.core.audio.BinauralHrtfMixer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OggVorbisPcmDecoderEncodingTest {

    @Test
    fun `decodePcmBufferToMono decodes ENCODING_PCM_FLOAT mono samples with clamping and non-finite guard`() {
        val input = floatArrayOf(-1.5f, -1.0f, -0.5f, 0.0f, 0.5f, 1.0f, 1.75f, Float.NaN, Float.POSITIVE_INFINITY)
        val buffer = ByteBuffer.allocate(input.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in input) {
            val _ = buffer.putFloat(sample)
        }
        val _ = buffer.flip()

        val decoded =
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = buffer,
                channelCount = 1,
                pcmEncoding = AudioFormat.ENCODING_PCM_FLOAT,
            )

        assertNotNull(decoded)
        assertArrayEquals(
            floatArrayOf(-1.0f, -1.0f, -0.5f, 0.0f, 0.5f, 1.0f, 1.0f, 0.0f, 0.0f),
            decoded!!,
            1e-6f,
        )
    }

    @Test
    fun `decodePcmBufferToMono decodes ENCODING_PCM_16BIT mono samples accurately`() {
        val input = shortArrayOf(Short.MIN_VALUE, -16_384, 0, 16_384, Short.MAX_VALUE)
        val buffer = ByteBuffer.allocate(input.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in input) {
            val _ = buffer.putShort(sample)
        }
        val _ = buffer.flip()

        val decoded =
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = buffer,
                channelCount = 1,
                pcmEncoding = AudioFormat.ENCODING_PCM_16BIT,
            )

        assertNotNull(decoded)
        assertArrayEquals(
            floatArrayOf(-1.0f, -0.5f, 0.0f, 0.5f, 32767f / 32768f),
            decoded!!,
            1e-5f,
        )
    }

    @Test
    fun `decodePcmBufferToMono downmixes multichannel float and 16-bit buffers to mono`() {
        // Stereo float: frame 0 = (1.0, -0.5) -> 0.25; frame 1 = (-1.0, -1.0) -> -1.0
        val stereoFloat = floatArrayOf(1.0f, -0.5f, -1.0f, -1.0f)
        val floatBuf = ByteBuffer.allocate(stereoFloat.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (s in stereoFloat) {
            val _ = floatBuf.putFloat(s)
        }
        val _ = floatBuf.flip()

        val downmixedFloat =
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = floatBuf,
                channelCount = 2,
                pcmEncoding = AudioFormat.ENCODING_PCM_FLOAT,
            )
        assertNotNull(downmixedFloat)
        assertArrayEquals(floatArrayOf(0.25f, -1.0f), downmixedFloat!!, 1e-6f)

        // 4-channel 16-bit PCM: frame 0 = (16384, 16384, 0, 0) -> average 8192 -> 0.25
        val quadShort = shortArrayOf(16_384, 16_384, 0, 0, -32_768, 0, 0, 0)
        val shortBuf = ByteBuffer.allocate(quadShort.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in quadShort) {
            val _ = shortBuf.putShort(s)
        }
        val _ = shortBuf.flip()

        val downmixedShort =
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = shortBuf,
                channelCount = 4,
                pcmEncoding = AudioFormat.ENCODING_PCM_16BIT,
            )
        assertNotNull(downmixedShort)
        assertArrayEquals(floatArrayOf(0.25f, -0.25f), downmixedShort!!, 1e-5f)
    }

    @Test
    fun `decodePcmBufferToMono rejects unsupported PCM encodings and invalid channel counts`() {
        val bytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        val unsupportedEncodings =
            intArrayOf(
                AudioFormat.ENCODING_PCM_8BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_INVALID,
                999,
            )

        for (encoding in unsupportedEncodings) {
            assertFalse(
                "Encoding $encoding must not be marked supported",
                OggVorbisPcmDecoder.isSupportedPcmEncoding(encoding),
            )
            assertNull(
                "Encoding $encoding must be rejected with null",
                OggVorbisPcmDecoder.decodePcmBufferToMono(bytes, channelCount = 1, pcmEncoding = encoding),
            )
        }

        assertTrue(OggVorbisPcmDecoder.isSupportedPcmEncoding(AudioFormat.ENCODING_PCM_16BIT))
        assertTrue(OggVorbisPcmDecoder.isSupportedPcmEncoding(AudioFormat.ENCODING_PCM_FLOAT))
        assertNull(
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = bytes,
                channelCount = 0,
                pcmEncoding = AudioFormat.ENCODING_PCM_FLOAT,
            ),
        )
    }

    @Test
    fun `floatMonoToPcm16 clamps out-of-range and non-finite values to 16-bit PCM bounds`() {
        val input =
            floatArrayOf(
                -2.0f,
                -1.0f,
                -0.5f,
                0.0f,
                0.5f,
                1.0f,
                2.5f,
                Float.NaN,
                Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
            )

        val pcm16 = AndroidSpatialAudioEngine.floatMonoToPcm16(input)

        assertArrayEquals(
            shortArrayOf(-32768, -32768, -16384, 0, 16384, 32767, 32767, 0, 0, 0),
            pcm16,
        )
    }

    @Test
    fun `ENCODING_PCM_16BIT round-trips accurately through decodePcmBufferToMono and floatMonoToPcm16`() {
        val original = shortArrayOf(Short.MIN_VALUE, -16_384, -1, 0, 1, 16_384, Short.MAX_VALUE)
        val buffer = ByteBuffer.allocate(original.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in original) {
            val _ = buffer.putShort(sample)
        }
        val _ = buffer.flip()

        val monoFloat =
            OggVorbisPcmDecoder.decodePcmBufferToMono(
                buffer = buffer,
                channelCount = 1,
                pcmEncoding = AudioFormat.ENCODING_PCM_16BIT,
            )
        assertNotNull(monoFloat)
        assertArrayEquals(original, AndroidSpatialAudioEngine.floatMonoToPcm16(monoFloat!!))
    }

    @Test
    fun `35-second decoded sample ceiling scales to targetSampleRateHz and resamples to 48 kHz`() {
        assertEquals(
            BinauralHrtfMixer.SAMPLE_RATE_HZ * OggVorbisPcmDecoder.MAX_DECODED_SECONDS,
            OggVorbisPcmDecoder.maxDecodedSamplesForRate(BinauralHrtfMixer.SAMPLE_RATE_HZ),
        )
        assertEquals(
            SpatialAudioFormats.SAMPLE_RATE_HZ * OggVorbisPcmDecoder.MAX_DECODED_SECONDS,
            OggVorbisPcmDecoder.maxDecodedSamplesForRate(SpatialAudioFormats.SAMPLE_RATE_HZ),
        )

        val input24k = FloatArray(100) { i -> i / 100f }
        val resampled48k =
            OggVorbisPcmDecoder.resampleLinear(
                input = input24k,
                srcRateHz = 24_000,
                dstRateHz = SpatialAudioFormats.SAMPLE_RATE_HZ,
            )
        assertEquals(200, resampled48k.size)
        assertEquals(0f, resampled48k[0], 1e-4f)
        assertEquals(0.005f, resampled48k[1], 1e-4f)
        assertEquals(0.5f, resampled48k[100], 1e-3f)
    }

    @Test
    fun `decodeLoop completes normally on EOS and resets idle poll counter on progress`() {
        val input = FakeSampleInput(packets = listOf(byteArrayOf(1, 2, 3, 4)))
        val pcmChunk = shortArrayOf(16_384, 16_384, -32_768, 0)
        val outBuf = ByteBuffer.allocate(pcmChunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in pcmChunk) {
            val _ = outBuf.putShort(sample)
        }
        val _ = outBuf.flip()

        val codec = FakeDecoderCodec(
            inputDequeueResults = ArrayDeque(
                listOf(
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    0, // queue packet 0 (resets idle counter)
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    0, // queue EOS (resets idle counter)
                ),
            ),
            outputSteps = ArrayDeque(
                listOf(
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.FormatChanged(
                        OggVorbisPcmDecoder.OutputAudioFormat(
                            sampleRate = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                            channelCount = 2,
                            pcmEncoding = AudioFormat.ENCODING_PCM_16BIT,
                        ),
                    ),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Status(MediaCodec.INFO_TRY_AGAIN_LATER),
                    OutputStep.Buffer(
                        index = 0,
                        buffer = outBuf,
                        offset = 0,
                        size = pcmChunk.size * 2,
                        flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    ),
                ),
            ),
        )

        var nowNs = 1_000_000L
        val decoded =
            OggVorbisPcmDecoder.decodeLoop(
                input = input,
                codec = codec,
                initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                initialChannelCount = 1,
                targetSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                nanoTime = { nowNs },
                deadlineNanos = 5_000_000_000L,
                maxConsecutiveIdlePolls = 3,
            )

        assertNotNull(decoded)
        // Stereo 16-bit PCM downmixed to mono: (16384, 16384) -> 0.5f, (-32768, 0) -> -0.5f
        assertArrayEquals(floatArrayOf(0.5f, -0.5f), decoded!!, 1e-5f)
        assertTrue("Expected EOS flag to be queued on input", codec.inputEosQueued)
        assertEquals(listOf(0), codec.releasedOutputIndices)
    }

    @Test
    fun `decodeLoop aborts with null when monotonic wall-clock deadline expires`() {
        val input = FakeSampleInput(packets = emptyList())
        val codec = FakeDecoderCodec()
        var nowNs = 10_000_000L

        val decoded =
            OggVorbisPcmDecoder.decodeLoop(
                input = input,
                codec = codec,
                initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                initialChannelCount = 1,
                nanoTime = {
                    val current = nowNs
                    nowNs += 2_000_000_000L
                    current
                },
                deadlineNanos = 5_000_000_000L,
                maxConsecutiveIdlePolls = 100,
            )

        assertNull(decoded)
        assertTrue(
            "Expected wall-clock deadline to stop loop well before idle poll cap",
            codec.outputDequeueCalls <= 3,
        )
    }

    @Test
    fun `decodeLoop aborts with null after consecutive INFO_TRY_AGAIN_LATER stalls`() {
        val input = FakeSampleInput(packets = emptyList())
        val codec = FakeDecoderCodec()

        val decoded =
            OggVorbisPcmDecoder.decodeLoop(
                input = input,
                codec = codec,
                initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                initialChannelCount = 1,
                nanoTime = { 0L },
                deadlineNanos = 5_000_000_000L,
                maxConsecutiveIdlePolls = 5,
            )

        assertNull(decoded)
        assertEquals(5, codec.outputDequeueCalls)
    }

    @Test
    fun `decodeLoop aborts with null when getInputBuffer returns null`() {
        val input = FakeSampleInput(packets = listOf(byteArrayOf(1, 2, 3)))
        val codec = FakeDecoderCodec(
            inputDequeueResults = ArrayDeque(listOf(0)),
            returnNullInputBuffer = true,
        )

        val decoded =
            OggVorbisPcmDecoder.decodeLoop(
                input = input,
                codec = codec,
                initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                initialChannelCount = 1,
                nanoTime = { 0L },
                deadlineNanos = 5_000_000_000L,
                maxConsecutiveIdlePolls = 10,
            )

        assertNull(decoded)
        assertEquals(1, codec.inputDequeueCalls)
        assertEquals(0, codec.outputDequeueCalls)
    }

    @Test
    fun `decodeLoop aborts with null on cooperative cancellation and thread interruption`() {
        val input = FakeSampleInput(packets = emptyList())
        val codec = FakeDecoderCodec()
        var cancelled = false
        var cancelChecks = 0

        val cancelledResult =
            OggVorbisPcmDecoder.decodeLoop(
                input = input,
                codec = codec,
                initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                initialChannelCount = 1,
                nanoTime = { 0L },
                isCancelled = {
                    cancelChecks++
                    if (cancelChecks >= 2) cancelled = true
                    cancelled
                },
                deadlineNanos = 5_000_000_000L,
                maxConsecutiveIdlePolls = 100,
            )

        assertNull(cancelledResult)
        assertEquals(1, codec.outputDequeueCalls)

        val interruptedCodec = FakeDecoderCodec()
        Thread.currentThread().interrupt()
        try {
            val interruptedResult =
                OggVorbisPcmDecoder.decodeLoop(
                    input = input,
                    codec = interruptedCodec,
                    initialSampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
                    initialChannelCount = 1,
                    nanoTime = { 0L },
                    isCancelled = { false },
                    deadlineNanos = 5_000_000_000L,
                    maxConsecutiveIdlePolls = 100,
                )
            assertNull(interruptedResult)
            assertEquals(0, interruptedCodec.outputDequeueCalls)
        } finally {
            val _ = Thread.interrupted()
        }
    }

    private sealed interface OutputStep {
        data class Status(val code: Int) : OutputStep

        data class FormatChanged(val format: OggVorbisPcmDecoder.OutputAudioFormat) : OutputStep

        data class Buffer(
            val index: Int,
            val buffer: ByteBuffer?,
            val offset: Int,
            val size: Int,
            val flags: Int,
        ) : OutputStep
    }

    private class FakeSampleInput(
        private val packets: List<ByteArray>,
    ) : OggVorbisPcmDecoder.SampleInputAdapter {
        private var cursor = 0

        override fun readSampleData(buffer: ByteBuffer, offset: Int): Int {
            if (cursor >= packets.size) return -1
            val packet = packets[cursor]
            val _ = buffer.position(offset)
            val _ = buffer.put(packet)
            return packet.size
        }

        override fun sampleTimeUs(): Long = cursor * 20_000L

        override fun advance(): Boolean {
            if (cursor >= packets.size) return false
            cursor++
            return cursor < packets.size
        }
    }

    private class FakeDecoderCodec(
        private val inputDequeueResults: ArrayDeque<Int> = ArrayDeque(),
        private val outputSteps: ArrayDeque<OutputStep> = ArrayDeque(),
        private val returnNullInputBuffer: Boolean = false,
    ) : OggVorbisPcmDecoder.DecoderCodecAdapter {
        private val inputBuffers = mutableMapOf<Int, ByteBuffer>()
        private val outputBuffers = mutableMapOf<Int, ByteBuffer?>()
        private var currentFormat = OggVorbisPcmDecoder.OutputAudioFormat()

        var inputDequeueCalls = 0
        var outputDequeueCalls = 0
        var inputEosQueued = false
        val releasedOutputIndices = mutableListOf<Int>()

        override fun dequeueInputBuffer(timeoutUs: Long): Int {
            inputDequeueCalls++
            return if (inputDequeueResults.isEmpty()) {
                MediaCodec.INFO_TRY_AGAIN_LATER
            } else {
                inputDequeueResults.removeFirst()
            }
        }

        override fun getInputBuffer(index: Int): ByteBuffer? {
            if (returnNullInputBuffer) return null
            return inputBuffers.getOrPut(index) { ByteBuffer.allocate(1_024) }.also {
                val _ = it.clear()
            }
        }

        override fun queueInputBuffer(
            index: Int,
            offset: Int,
            size: Int,
            presentationTimeUs: Long,
            flags: Int,
        ) {
            if ((flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                inputEosQueued = true
            }
        }

        override fun dequeueOutputBuffer(
            info: OggVorbisPcmDecoder.OutputBufferInfo,
            timeoutUs: Long,
        ): Int {
            outputDequeueCalls++
            if (outputSteps.isEmpty()) return MediaCodec.INFO_TRY_AGAIN_LATER
            return when (val step = outputSteps.removeFirst()) {
                is OutputStep.Status -> step.code

                is OutputStep.FormatChanged -> {
                    currentFormat = step.format
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
                }

                is OutputStep.Buffer -> {
                    outputBuffers[step.index] = step.buffer
                    info.offset = step.offset
                    info.size = step.size
                    info.flags = step.flags
                    step.index
                }
            }
        }

        override fun getOutputFormat(): OggVorbisPcmDecoder.OutputAudioFormat = currentFormat

        override fun getOutputBuffer(index: Int): ByteBuffer? = outputBuffers[index]

        override fun releaseOutputBuffer(index: Int, render: Boolean) {
            val _ = releasedOutputIndices.add(index)
        }
    }
}
