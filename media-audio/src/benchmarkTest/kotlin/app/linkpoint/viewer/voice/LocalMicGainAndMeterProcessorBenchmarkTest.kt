package app.linkpoint.viewer.voice

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmarks for [LocalMicGainAndMeterProcessor.processPcm16Le]
 * on 20 ms 48 kHz mono PCM16 capture frames (960 samples / 1,920 bytes):
 * - Unity-gain metering without in-place scaling
 * - In-place 1.5x gain scaling with saturation clamping and live level/clipping metering
 */
class LocalMicGainAndMeterProcessorBenchmarkTest {

    private fun buildSpeechLikePcm16LeTemplate(sampleCount: Int): ByteArray {
        val bytes = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val t = i.toDouble() / 48_000.0
            val fundamental = sin(2.0 * PI * 220.0 * t)
            val harmonic = 0.45 * sin(2.0 * PI * 660.0 * t)
            val transient = if (i % 97 == 0) 0.55 else 0.0
            val sample = ((fundamental + harmonic + transient) * 12_000.0)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bytes[i * 2] = (sample and 0xFF).toByte()
            bytes[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    @Test
    fun benchmarkProcessPcm16LeUnityAndInPlaceGain() {
        val samplesPerFrame = 960 // 20 ms at 48 kHz mono
        val frameIntervalNs = 20_000_000L
        val templatePcm = buildSpeechLikePcm16LeTemplate(samplesPerFrame)
        val unityBuffer = templatePcm.copyOf()

        val framesPerSample = 100
        val gainWorkBuffers = Array(framesPerSample) { templatePcm.copyOf() }

        var unityNowNs = 1_000_000_000L
        val unityProcessor = LocalMicGainAndMeterProcessor(nanoClock = { unityNowNs })

        var gainNowNs = 1_000_000_000L
        val gainProcessor = LocalMicGainAndMeterProcessor(nanoClock = { gainNowNs })

        // Behavioral sanity check before timing.
        unityProcessor.processPcm16Le(
            pcmBytes = unityBuffer,
            byteLength = unityBuffer.size,
            micGain = 1.0f,
            applyGainInPlace = false,
            muted = false,
            tuningActive = false,
        )
        assertTrue("Expected positive meter level for unity-gain speech frame", unityProcessor.state.value.level > 0.1f)

        gainProcessor.processPcm16Le(
            pcmBytes = gainWorkBuffers[0],
            byteLength = gainWorkBuffers[0].size,
            micGain = 1.5f,
            applyGainInPlace = true,
            muted = false,
            tuningActive = true,
        )
        assertTrue("Expected positive meter level for 1.5x gain speech frame", gainProcessor.state.value.level > 0.1f)

        fun restoreGainBuffers() {
            for (i in 0 until framesPerSample) {
                System.arraycopy(templatePcm, 0, gainWorkBuffers[i], 0, templatePcm.size)
            }
        }

        fun runUnityBatch(frames: Int): Long {
            for (f in 0 until frames) {
                unityNowNs += frameIntervalNs
                unityProcessor.processPcm16Le(
                    pcmBytes = unityBuffer,
                    byteLength = unityBuffer.size,
                    micGain = 1.0f,
                    applyGainInPlace = false,
                    muted = false,
                    tuningActive = false,
                )
            }
            val state = unityProcessor.state.value
            return state.level.toRawBits().toLong() + if (state.clipping) 1L else 0L
        }

        fun runInPlaceGainBatch(frames: Int): Long {
            for (f in 0 until frames) {
                gainNowNs += frameIntervalNs
                val buf = gainWorkBuffers[f]
                gainProcessor.processPcm16Le(
                    pcmBytes = buf,
                    byteLength = buf.size,
                    micGain = 1.5f,
                    applyGainInPlace = true,
                    muted = false,
                    tuningActive = true,
                )
            }
            val lastBuf = gainWorkBuffers[frames - 1]
            val state = gainProcessor.state.value
            return state.level.toRawBits().toLong() +
                (lastBuf[0].toLong() and 0xFFL) +
                (lastBuf[lastBuf.lastIndex].toLong() and 0xFFL)
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(30) {
            blackhole.consume(runUnityBatch(frames = 40))
            restoreGainBuffers()
            blackhole.consume(runInPlaceGainBatch(frames = 40))
        }

        val sampleCount = 40
        val unitySamplesNs = LongArray(sampleCount)
        val gainSamplesNs = LongArray(sampleCount)

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            val unityAcc = runUnityBatch(frames = framesPerSample)
            unitySamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(unityAcc)

            // Restore immutable PCM16 template outside the timed window so repeated samples
            // never saturate to Short.MAX_VALUE and zero allocations happen inside the timed loop.
            restoreGainBuffers()
            val t1 = System.nanoTime()
            val gainAcc = runInPlaceGainBatch(frames = framesPerSample)
            gainSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(gainAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= sampleCount * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "LocalMicGainAndMeterProcessorBenchmarkTest",
            metric = "process_pcm16_unity_gain_meter_20ms_48khz",
            samplesNanos = unitySamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0 * framesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "LocalMicGainAndMeterProcessorBenchmarkTest",
            metric = "process_pcm16_in_place_gain_1p5x_20ms_48khz",
            samplesNanos = gainSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0 * framesPerSample,
        )
    }
}
