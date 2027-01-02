package app.linkpoint.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

class MicPcmCaptureBufferTest {

    private fun sineChunk(sampleCount: Int, freqHz: Double = 440.0, sampleRateHz: Int = 44_100): ShortArray = ShortArray(sampleCount) { i ->
        val t = i.toDouble() / sampleRateHz.toDouble()
        (sin(2.0 * PI * freqHz * t) * 16_000.0).toInt().toShort()
    }

    @Test
    fun `enforces strict 30 second cap at 44_1 kHz mono`() {
        val buffer = MicPcmCaptureBuffer()
        assertEquals(44_100 * 30, buffer.maxSamples)
        assertFalse(buffer.isFull)
        assertEquals(30f, buffer.remainingSec, 0.001f)

        // Feed 35 seconds of audio in 1-second chunks; buffer must clamp at exactly 30.0s.
        val oneSecChunk = sineChunk(44_100)
        var totalAccepted = 0
        repeat(35) {
            totalAccepted += buffer.append(oneSecChunk)
        }
        assertEquals(44_100 * 30, totalAccepted)
        assertEquals(44_100 * 30, buffer.sampleCount)
        assertEquals(30.0f, buffer.durationSec, 0.001f)
        assertEquals(0.0f, buffer.remainingSec, 0.001f)
        assertTrue(buffer.isFull)
        assertEquals(0, buffer.append(oneSecChunk))
    }

    @Test
    fun `toWavBytes produces valid 44_1 kHz mono RIFF WAVE accepted by WavPcmParser`() {
        val buffer = MicPcmCaptureBuffer()
        val chunk = sineChunk(44_100) // 1.0 second
        assertEquals(44_100, buffer.append(chunk))

        val wavBytes = buffer.toWavBytes()
        assertEquals(44 + 44_100 * 2, wavBytes.size)
        val parsed = WavPcmParser.parseAndNormalizeForSecondLife(wavBytes)
        assertEquals(1, parsed.sourceChannels)
        assertEquals(44_100, parsed.sourceSampleRateHz)
        assertEquals(16, parsed.sourceBitsPerSample)
        assertEquals(1.0f, parsed.durationSec, 0.01f)
        assertEquals(44_100, parsed.pcm16Mono44100.size)
    }

    @Test
    fun `computeNormalizedLevel distinguishes silence from loud tone`() {
        val silence = ShortArray(1024)
        val loud = sineChunk(1024)
        assertEquals(0f, MicPcmCaptureBuffer.computeNormalizedLevel(silence), 0.0001f)
        val loudLevel = MicPcmCaptureBuffer.computeNormalizedLevel(loud)
        assertTrue("Expected loud tone level > 0.3, got $loudLevel", loudLevel > 0.3f)
        assertTrue("Expected loud tone level <= 1.0, got $loudLevel", loudLevel <= 1.0f)
    }

    @Test
    fun `supports extended capture up to 300 seconds and rejects values above ceiling`() {
        val buffer = MicPcmCaptureBuffer(maxDurationSec = MicPcmCaptureBuffer.EXTENDED_MAX_DURATION_SEC)
        assertEquals(44_100 * 300, buffer.maxSamples)
        assertEquals(300.0f, buffer.remainingSec, 0.001f)

        val oneSecChunk = sineChunk(44_100)
        repeat(45) {
            assertEquals(44_100, buffer.append(oneSecChunk))
        }
        assertEquals(45.0f, buffer.durationSec, 0.01f)
        assertEquals(255.0f, buffer.remainingSec, 0.01f)
        assertFalse(buffer.isFull)

        // parseAndNormalizeForStudio accepts >30s WAV while parseAndNormalizeForSecondLife still rejects it
        val wav45s = buffer.toWavBytes()
        val studioParsed = WavPcmParser.parseAndNormalizeForStudio(wav45s)
        assertEquals(45.0f, studioParsed.durationSec, 0.01f)
        assertEquals(44_100 * 45, studioParsed.pcm16Mono44100.size)

        var rejectedBySl = false
        try {
            val _ = WavPcmParser.parseAndNormalizeForSecondLife(wav45s)
        } catch (_: IllegalArgumentException) {
            rejectedBySl = true
        }
        assertTrue("Expected parseAndNormalizeForSecondLife to reject 45s WAV", rejectedBySl)

        // Exceeding hard 300s ceiling is rejected
        var rejectedCeiling = false
        try {
            val _ = MicPcmCaptureBuffer(maxDurationSec = 301.0f)
        } catch (_: IllegalArgumentException) {
            rejectedCeiling = true
        }
        assertTrue("Expected MicPcmCaptureBuffer to reject maxDurationSec > 300s", rejectedCeiling)
    }

    @Test
    fun `releaseBackingStorage frees buffer memory and stays reusable`() {
        val buffer = MicPcmCaptureBuffer(maxDurationSec = MicPcmCaptureBuffer.EXTENDED_MAX_DURATION_SEC)
        val chunk = sineChunk(44_100)
        assertEquals(44_100, buffer.append(chunk))
        assertTrue(buffer.backingCapacitySamples >= 44_100)

        buffer.releaseBackingStorage()
        assertEquals(0, buffer.sampleCount)
        assertEquals(0, buffer.backingCapacitySamples)

        // Reusable after trim
        assertEquals(44_100, buffer.append(chunk))
        assertEquals(44_100, buffer.sampleCount)
    }

    @Test
    fun `writePcm16MonoToWav streams byte-for-byte identical WAV accepted by WavPcmParser`() {
        val pcm = sineChunk(44_100 * 2 + 321) // spans multiple 8192-sample streaming chunks
        val expected = MicPcmCaptureBuffer.encodePcm16MonoToWav(pcm, 44_100)
        val out = ByteArrayOutputStream()
        MicPcmCaptureBuffer.writePcm16MonoToWav(pcm, out, 44_100)
        val streamed = out.toByteArray()

        assertArrayEquals(expected, streamed)
        val parsed = WavPcmParser.parseAndNormalizeForSecondLife(streamed)
        val parsedExpected = WavPcmParser.parseAndNormalizeForSecondLife(expected)
        assertEquals(pcm.size, parsed.pcm16Mono44100.size)
        assertArrayEquals(parsedExpected.pcm16Mono44100, parsed.pcm16Mono44100)

        // Slice overload matches copyOfRange encoding
        val sliceOut = ByteArrayOutputStream()
        MicPcmCaptureBuffer.writePcm16MonoToWav(pcm, sliceOut, 44_100, startIndex = 1000, endIndex = 20_000)
        val expectedSlice = MicPcmCaptureBuffer.encodePcm16MonoToWav(pcm.copyOfRange(1000, 20_000), 44_100)
        assertArrayEquals(expectedSlice, sliceOut.toByteArray())
    }
}
