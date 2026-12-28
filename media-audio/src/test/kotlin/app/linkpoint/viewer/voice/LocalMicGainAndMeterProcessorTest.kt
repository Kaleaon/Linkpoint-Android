package app.linkpoint.viewer.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMicGainAndMeterProcessorTest {

    private fun pcm16LeOf(vararg samples: Short): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun decodePcm16Le(bytes: ByteArray): ShortArray {
        val out = ShortArray(bytes.size / 2)
        for (i in out.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    @Test
    fun scalesPcm16InPlaceWithSaturationClamping() {
        var nowNs = 1_000_000_000L
        val processor = LocalMicGainAndMeterProcessor(nanoClock = { nowNs })

        // 150% gain scales mid-level samples accurately and saturates hot samples safely.
        val buffer = pcm16LeOf(10_000, -10_000, 25_000, -25_000)
        processor.processPcm16Le(
            pcmBytes = buffer,
            micGain = 1.5f,
            applyGainInPlace = true,
            muted = false,
            tuningActive = true,
        )
        val scaled = decodePcm16Le(buffer)
        assertEquals(15_000.toShort(), scaled[0])
        assertEquals((-15_000).toShort(), scaled[1])
        assertEquals(Short.MAX_VALUE, scaled[2])
        assertEquals(Short.MIN_VALUE, scaled[3])
        assertTrue(processor.state.value.clipping)
        assertTrue(processor.state.value.tuningActive)
        assertTrue(processor.state.value.capturing)
    }

    @Test
    fun zeroGainSilencesBufferAndReportsZeroLevel() {
        var nowNs = 1_000_000_000L
        val processor = LocalMicGainAndMeterProcessor(nanoClock = { nowNs })
        val buffer = pcm16LeOf(12_000, -12_000, 8_000, -8_000)

        processor.processPcm16Le(
            pcmBytes = buffer,
            micGain = 0.0f,
            applyGainInPlace = true,
            muted = false,
            tuningActive = true,
        )
        val scaled = decodePcm16Le(buffer)
        for (sample in scaled) {
            assertEquals(0.toShort(), sample)
        }
        assertEquals(0f, processor.state.value.level, 0.001f)
        assertFalse(processor.state.value.clipping)
    }

    @Test
    fun throttlesMeterUpdatesTo20HzAndResetsWhenMuted() {
        var nowNs = 100_000_000L
        val processor = LocalMicGainAndMeterProcessor(
            publishIntervalNs = 50_000_000L,
            nanoClock = { nowNs },
        )

        val quiet = pcm16LeOf(3_000, -3_000, 3_000, -3_000)
        processor.processPcm16Le(
            pcmBytes = quiet,
            micGain = 1.0f,
            applyGainInPlace = false,
            muted = false,
            tuningActive = false,
        )
        val firstPublished = processor.state.value.level
        assertTrue("Expected positive level for speech frame", firstPublished > 0.05f)

        // Advance only 10 ms (< 50 ms publish interval): state should remain throttled.
        nowNs += 10_000_000L
        val loud = pcm16LeOf(20_000, -20_000, 20_000, -20_000)
        processor.processPcm16Le(
            pcmBytes = loud,
            micGain = 1.0f,
            applyGainInPlace = false,
            muted = false,
            tuningActive = false,
        )
        assertEquals(firstPublished, processor.state.value.level, 0.001f)

        // Advance past 50 ms interval: loud level publishes.
        nowNs += 50_000_000L
        processor.processPcm16Le(
            pcmBytes = loud,
            micGain = 1.0f,
            applyGainInPlace = false,
            muted = false,
            tuningActive = false,
        )
        assertTrue(processor.state.value.level > firstPublished)

        // Muting when not in Mic Check immediately zeroes the meter.
        nowNs += 10_000_000L
        processor.processPcm16Le(
            pcmBytes = loud,
            micGain = 1.0f,
            applyGainInPlace = false,
            muted = true,
            tuningActive = false,
        )
        assertEquals(0f, processor.state.value.level, 0.001f)
        assertFalse(processor.state.value.capturing)
        assertFalse(processor.state.value.clipping)
    }
}
