package app.linkpoint.core.audio

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SoundStudioDspTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun constantTone(sampleCount: Int, amplitude: Short = 16_000): ShortArray = ShortArray(sampleCount) { amplitude }

    private fun sineWave(sampleCount: Int, amplitude: Double = 8_000.0, freqHz: Double = 440.0, sampleRateHz: Int = 44_100): ShortArray = ShortArray(sampleCount) { i ->
        val t = i.toDouble() / sampleRateHz.toDouble()
        (sin(2.0 * PI * freqHz * t) * amplitude).toInt().toShort()
    }

    @Test
    fun `trim extracts exact sample range non-destructively with safe clamping`() {
        val source = ShortArray(100) { it.toShort() }
        val trimmed = SoundStudioDsp.trim(source, startSample = 20, endSample = 60)
        assertEquals(40, trimmed.size)
        assertEquals(20.toShort(), trimmed.first())
        assertEquals(59.toShort(), trimmed.last())
        // Source unmodified
        assertEquals(0.toShort(), source[0])
        assertEquals(99.toShort(), source[99])

        // Out-of-bounds clamping
        val clamped = SoundStudioDsp.trim(source, startSample = -10, endSample = 500)
        assertEquals(100, clamped.size)
        val inverted = SoundStudioDsp.trim(source, startSample = 80, endSample = 40)
        assertEquals(0, inverted.size)
    }

    @Test
    fun `applyFades ramps start and end smoothly for both linear and equal-power curves`() {
        val pcm = constantTone(44_100, amplitude = 20_000)

        val linear = SoundStudioDsp.applyFades(
            pcm = pcm,
            sampleRateHz = 44_100,
            fadeInSec = 0.25f,
            fadeOutSec = 0.25f,
            curve = FadeCurve.LINEAR,
        )
        assertEquals(0.toShort(), linear.first())
        assertEquals(0.toShort(), linear.last())
        assertEquals(20_000.toShort(), linear[linear.size / 2])
        // Midpoint of linear fade-in should be ~50%
        val midFadeInIdx = (44_100 * 0.25 / 2.0).toInt()
        assertEquals(10_000.0, linear[midFadeInIdx].toDouble(), 50.0)

        val equalPower = SoundStudioDsp.applyFades(
            pcm = pcm,
            sampleRateHz = 44_100,
            fadeInSec = 0.25f,
            fadeOutSec = 0.25f,
            curve = FadeCurve.EQUAL_POWER,
        )
        assertEquals(0.toShort(), equalPower.first())
        assertEquals(0.toShort(), equalPower.last())
        // Midpoint of equal-power fade-in is sin(pi/4) ~= 0.7071 -> ~14142
        assertEquals(14_142.0, equalPower[midFadeInIdx].toDouble(), 80.0)
    }

    @Test
    fun `applyFades scales proportionally when requested fades exceed clip length`() {
        val shortClip = constantTone(100, amplitude = 10_000)
        val faded = SoundStudioDsp.applyFades(
            pcm = shortClip,
            sampleRateHz = 100,
            fadeInSec = 1.0f,
            fadeOutSec = 1.0f,
            curve = FadeCurve.LINEAR,
        )
        assertEquals(100, faded.size)
        assertEquals(0.toShort(), faded.first())
        assertEquals(0.toShort(), faded.last())
        assertTrue("Center sample should be positive", faded[49] > 8_000)
    }

    @Test
    fun `normalize peak and target RMS boost quiet audio without clipping`() {
        val quietSine = sineWave(sampleCount = 44_100, amplitude = 2_000.0)

        val peakNormalized = SoundStudioDsp.normalize(
            pcm = quietSine,
            mode = NormalizationMode.PEAK,
            targetPeakDbfs = -1.0f,
        )
        val maxPeak = peakNormalized.maxOf { abs(it.toInt()) }
        // -1 dBFS ~= 0.891 * 32767 ~= 29200
        assertTrue("Expected peak near 29200, got $maxPeak", maxPeak in 28_500..29_800)

        val rmsNormalized = SoundStudioDsp.normalize(
            pcm = quietSine,
            mode = NormalizationMode.TARGET_RMS,
            targetPeakDbfs = -1.0f,
            targetRmsDbfs = -14.0f,
        )
        var sumSq = 0.0
        for (s in rmsNormalized) {
            val v = s.toDouble() / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / rmsNormalized.size)
        // -14 dBFS ~= 0.1995
        assertEquals(0.1995, rms, 0.03)
        val rmsPeak = rmsNormalized.maxOf { abs(it.toInt()) }
        assertTrue("Expected clipping protection below full scale, got $rmsPeak", rmsPeak <= 30_000)
    }

    @Test
    fun `normalize preserves silence without NaN or overflow`() {
        val silence = ShortArray(2048)
        val out = SoundStudioDsp.normalize(silence, NormalizationMode.TARGET_RMS)
        assertTrue(out.all { it == 0.toShort() })
    }

    @Test
    fun `downsampleWaveformPeaks reflects quiet and loud regions accurately`() {
        val pcm = ShortArray(400) { i -> if (i < 200) 0 else 16_384 }
        val peaks = SoundStudioDsp.downsampleWaveformPeaks(pcm, bucketCount = 4)
        assertEquals(4, peaks.size)
        assertEquals(0f, peaks[0], 0.001f)
        assertEquals(0f, peaks[1], 0.001f)
        assertEquals(0.5f, peaks[2], 0.01f)
        assertEquals(0.5f, peaks[3], 0.01f)
    }

    @Test
    fun `process combines trim, fade, and normalize non-destructively`() {
        val raw = sineWave(sampleCount = 44_100 * 2, amplitude = 3_000.0)
        val spec = SoundStudioEditSpec(
            startSample = 22_050,
            endSample = 66_150,
            fadeInSec = 0.1f,
            fadeOutSec = 0.1f,
            fadeCurve = FadeCurve.EQUAL_POWER,
            normalizationMode = NormalizationMode.TARGET_RMS,
        )
        val processed = SoundStudioDsp.process(raw, spec)
        assertEquals(44_100, processed.size)
        assertEquals(0.toShort(), processed.first())
        assertEquals(0.toShort(), processed.last())
        val peak = processed.maxOf { abs(it.toInt()) }
        assertTrue("Expected boosted peak > 6000, got $peak", peak > 6_000)
    }

    @Test
    fun `process matches sequential trim applyFades normalize across all curves and normalization modes`() {
        val raw = sineWave(sampleCount = 44_100 * 2, amplitude = 3_500.0)
        val rawSnapshot = raw.copyOf()
        val configs = listOf(
            SoundStudioEditSpec(startSample = 5_000, endSample = 70_000, fadeInSec = 0f, fadeOutSec = 0f, normalizationMode = NormalizationMode.NONE),
            SoundStudioEditSpec(startSample = 10_000, endSample = 60_000, fadeInSec = 0.25f, fadeOutSec = 0.25f, fadeCurve = FadeCurve.LINEAR, normalizationMode = NormalizationMode.NONE),
            SoundStudioEditSpec(startSample = 10_000, endSample = 60_000, fadeInSec = 0.25f, fadeOutSec = 0.25f, fadeCurve = FadeCurve.EQUAL_POWER, normalizationMode = NormalizationMode.PEAK),
            SoundStudioEditSpec(startSample = 12_345, endSample = 78_901, fadeInSec = 0.15f, fadeOutSec = 0.30f, fadeCurve = FadeCurve.LINEAR, normalizationMode = NormalizationMode.TARGET_RMS),
            SoundStudioEditSpec(startSample = 0, endSample = raw.size, fadeInSec = 0.5f, fadeOutSec = 0.5f, fadeCurve = FadeCurve.EQUAL_POWER, normalizationMode = NormalizationMode.TARGET_RMS),
        )
        for (spec in configs) {
            val expected = SoundStudioDsp.normalize(
                pcm = SoundStudioDsp.applyFades(
                    pcm = SoundStudioDsp.trim(raw, spec.startSample, spec.endSample),
                    sampleRateHz = 44_100,
                    fadeInSec = spec.fadeInSec,
                    fadeOutSec = spec.fadeOutSec,
                    curve = spec.fadeCurve,
                ),
                mode = spec.normalizationMode,
                targetPeakDbfs = spec.targetPeakDbfs,
                targetRmsDbfs = spec.targetRmsDbfs,
            )
            val actual = SoundStudioDsp.process(raw, spec, sampleRateHz = 44_100)
            assertArrayEquals("Mismatch for spec=$spec", expected, actual)
            assertArrayEquals("Source PCM must remain unmodified", rawSnapshot, raw)
        }
    }

    @Test
    fun `public applyFades and normalize remain non-destructive`() {
        val source = sineWave(sampleCount = 4_096, amplitude = 4_000.0)
        val snapshot = source.copyOf()

        val faded = SoundStudioDsp.applyFades(source, sampleRateHz = 44_100, fadeInSec = 0.02f, fadeOutSec = 0.02f)
        assertArrayEquals(snapshot, source)
        assertTrue(faded !== source)

        val normalized = SoundStudioDsp.normalize(source, mode = NormalizationMode.PEAK)
        assertArrayEquals(snapshot, source)
        assertTrue(normalized !== source)
    }
}
