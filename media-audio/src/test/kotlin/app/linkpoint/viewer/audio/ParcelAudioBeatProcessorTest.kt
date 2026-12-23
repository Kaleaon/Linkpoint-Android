package app.linkpoint.viewer.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(UnstableApi::class)
class ParcelAudioBeatProcessorTest {

    private fun synthesizeKickTrackPcm16(
        sampleRateHz: Int = 44_100,
        channels: Int = 2,
        durationSeconds: Float = 2.0f,
        bpm: Float = 120f,
        kickFreqHz: Float = 75f,
    ): ShortArray {
        val totalFrames = (sampleRateHz * durationSeconds).roundToInt()
        val samples = ShortArray(totalFrames * channels)
        val beatIntervalSamples = (sampleRateHz * 60f / bpm).roundToInt()
        val kickLengthSamples = (sampleRateHz * 0.08f).roundToInt()

        for (frame in 0 until totalFrames) {
            // Leave an initial 100 ms quiet lead-in so adaptive baseline settles before first kick.
            val sampleVal = if (frame >= sampleRateHz / 10) {
                val posInBeat = (frame - sampleRateHz / 10) % beatIntervalSamples
                if (posInBeat < kickLengthSamples) {
                    val t = posInBeat.toDouble() / sampleRateHz.toDouble()
                    val envelope = exp(-t * 32.0)
                    val tone = sin(2.0 * PI * kickFreqHz * t)
                    (tone * envelope * 0.85 * Short.MAX_VALUE).roundToInt().coerceIn(
                        Short.MIN_VALUE.toInt(),
                        Short.MAX_VALUE.toInt(),
                    ).toShort()
                } else {
                    0
                }
            } else {
                0
            }
            for (ch in 0 until channels) {
                samples[frame * channels + ch] = sampleVal
            }
        }
        return samples
    }

    private fun toLittleEndianBuffer(samples: ShortArray): ByteBuffer {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val _ = buf.putShort(s)
        }
        val _ = buf.flip()
        return buf
    }

    @Test
    fun detectsKickDrumBassOnsetsOnSyntheticPcm16Track() {
        val detectedStrengths = mutableListOf<Float>()
        val detector = BassBeatOnsetDetector(onBeatDetected = { detectedStrengths += it })
        detector.configure(sampleRateHz = 44_100, channelCount = 2)

        val pcm = synthesizeKickTrackPcm16(durationSeconds = 2.2f, bpm = 120f)
        detector.processPcm16Array(pcm)

        assertTrue(
            "Expected at least 3 kick-drum beats on a 2.2s 120 BPM track, got ${detectedStrengths.size}",
            detectedStrengths.size >= 3,
        )
        assertTrue(
            "Every detected beat strength must be in [0.15f, 1.0f]",
            detectedStrengths.all { it in 0.15f..1.0f },
        )
    }

    @Test
    fun silentStreamProducesZeroBeats() {
        val detectedStrengths = mutableListOf<Float>()
        val detector = BassBeatOnsetDetector(onBeatDetected = { detectedStrengths += it })
        detector.configure(sampleRateHz = 48_000, channelCount = 2)

        val silence = ShortArray(48_000 * 2 * 2) // 2 seconds of stereo silence
        detector.processPcm16Array(silence)

        assertTrue("Silent PCM stream must never trigger beats", detectedStrengths.isEmpty())
    }

    @Test
    fun highFrequencyToneOutsideBassBandIsRejected() {
        val detectedStrengths = mutableListOf<Float>()
        val detector = BassBeatOnsetDetector(onBeatDetected = { detectedStrengths += it })
        detector.configure(sampleRateHz = 44_100, channelCount = 1)

        // 4 kHz pulsed tone well above the 40-150 Hz bass band.
        val hiHatTrack = synthesizeKickTrackPcm16(
            sampleRateHz = 44_100,
            channels = 1,
            durationSeconds = 2.0f,
            bpm = 120f,
            kickFreqHz = 4_000f,
        )
        detector.processPcm16Array(hiHatTrack)

        assertTrue(
            "High-frequency 4 kHz bursts must be attenuated by the 40-150 Hz bass filter, got $detectedStrengths",
            detectedStrengths.isEmpty(),
        )
    }

    @Test
    fun processorPassesThroughPcmUnmodifiedAndBypassesAnalysisWhenDisabled() {
        var analysisEnabled = false
        val detectedStrengths = mutableListOf<Float>()
        val processor = ParcelAudioBeatProcessor(
            isAnalysisEnabled = { analysisEnabled },
            onBeatDetected = { detectedStrengths += it },
        )
        val format = AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        val configured = processor.configure(format)
        assertEquals(format, configured)
        processor.flush()

        val pcm = synthesizeKickTrackPcm16(durationSeconds = 1.6f, bpm = 120f)
        val disabledInput = toLittleEndianBuffer(pcm)
        val expectedBytes = ByteArray(disabledInput.remaining())
        disabledInput.mark()
        val _ = disabledInput.get(expectedBytes)
        disabledInput.reset()

        processor.queueInput(disabledInput)
        val disabledOutput = processor.output
        val actualBytes = ByteArray(disabledOutput.remaining())
        val _ = disabledOutput.get(actualBytes)
        assertTrue("Pass-through output must match input PCM byte-for-byte", expectedBytes.contentEquals(actualBytes))
        assertTrue("Disabled processor must bypass PCM analysis completely", detectedStrengths.isEmpty())

        // Now enable analysis and feed the same track: beats should be detected.
        analysisEnabled = true
        val enabledInput = toLittleEndianBuffer(pcm)
        processor.queueInput(enabledInput)
        assertTrue(
            "Enabled processor must detect beats on kick track, got ${detectedStrengths.size}",
            detectedStrengths.size >= 2,
        )
    }

    @Test
    fun processorSupportsPcmFloatBuffersAndResetsCleanlyOnFlush() {
        val detectedStrengths = mutableListOf<Float>()
        val processor = ParcelAudioBeatProcessor(
            isAnalysisEnabled = { true },
            onBeatDetected = { detectedStrengths += it },
        )
        val format = AudioFormat(48_000, 1, C.ENCODING_PCM_FLOAT)
        assertEquals(format, processor.configure(format))
        processor.flush()

        val pcm16 = synthesizeKickTrackPcm16(sampleRateHz = 48_000, channels = 1, durationSeconds = 1.6f, bpm = 120f)
        val floatBuf = ByteBuffer.allocate(pcm16.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm16) {
            val _ = floatBuf.putFloat(s / 32768f)
        }
        val _ = floatBuf.flip()

        processor.queueInput(floatBuf)
        assertTrue(
            "PCM float stream must detect bass beats, got ${detectedStrengths.size}",
            detectedStrengths.size >= 2,
        )

        processor.flush()
        processor.reset()
    }
}
