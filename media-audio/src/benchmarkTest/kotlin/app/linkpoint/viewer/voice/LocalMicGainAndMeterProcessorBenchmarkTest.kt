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
 * on 20 ms 48 kHz mono PCM16 little-endian audio frames (960 samples = 1,920 bytes):
 * - Unity-gain RMS/peak metering (`micGain = 1.0f`, `applyGainInPlace = false`)
 * - In-place gain scaling with saturation clamping (`micGain = 1.35f`, `applyGainInPlace = true`)
 */
class LocalMicGainAndMeterProcessorBenchmarkTest {

    private fun buildSyntheticPcm16LeFrame(sampleCount: Int): ByteArray {
        val bytes = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            // Conversational speech-like dual-tone waveform (~-10 dBFS peak) so 1.35x gain
            // scales linearly without saturating all samples while exercising clamping checks.
            val wave = 0.65 * sin(2.0 * PI * 320.0 * t) + 0.35 * sin(2.0 * PI * 1_120.0 * t)
            val sample = (wave * 14_000.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bytes[i * 2] = (sample and 0xFF).toByte()
            bytes[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    @Test
    fun benchmarkUnityGainMeteringAndInPlaceGainScaling() {
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        val samplesPerFrame = 960 // 20 ms @ 48 kHz mono
        val frameBytes = samplesPerFrame * 2
        val framesPerSample = 100
        val warmupIterations = 30
        val sampleCount = 40

        val templatePcm = buildSyntheticPcm16LeFrame(samplesPerFrame)
        val inPlaceWorkBuffers = Array(framesPerSample) { ByteArray(frameBytes) }

        fun resetInPlaceWorkBuffers() {
            for (f in 0 until framesPerSample) {
                System.arraycopy(templatePcm, 0, inPlaceWorkBuffers[f], 0, frameBytes)
            }
        }

        var unityClockNs = 1_000_000_000L
        val unityProcessor = LocalMicGainAndMeterProcessor(nanoClock = { unityClockNs })

        var gainClockNs = 1_000_000_000L
        val gainProcessor = LocalMicGainAndMeterProcessor(nanoClock = { gainClockNs })

        fun runUnityGainBatch(): Float {
            for (f in 0 until framesPerSample) {
                unityClockNs += FRAME_DURATION_NS
                unityProcessor.processPcm16Le(
                    pcmBytes = templatePcm,
                    byteLength = frameBytes,
                    micGain = 1.0f,
                    applyGainInPlace = false,
                    muted = false,
                    tuningActive = false,
                )
            }
            return unityProcessor.state.value.level
        }

        fun runInPlaceGainBatch(): Float {
            for (f in 0 until framesPerSample) {
                gainClockNs += FRAME_DURATION_NS
                gainProcessor.processPcm16Le(
                    pcmBytes = inPlaceWorkBuffers[f],
                    byteLength = frameBytes,
                    micGain = 1.35f,
                    applyGainInPlace = true,
                    muted = false,
                    tuningActive = true,
                )
            }
            return gainProcessor.state.value.level
        }

        // Warm up both branches first so C2 compiles processPcm16Le with both paths profiled.
        repeat(warmupIterations) {
            blackhole.consume(runUnityGainBatch())
            resetInPlaceWorkBuffers()
            blackhole.consume(runInPlaceGainBatch())
        }

        // Phase 1: Unity-gain metering
        repeat(10) {
            blackhole.consume(runUnityGainBatch())
        }
        val unitySamplesNs = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            val unityLevel = runUnityGainBatch()
            unitySamplesNs[s] = System.nanoTime() - t0
            assertTrue("Expected positive unity-gain meter level", unityLevel > 0.1f)
            blackhole.consume(unityLevel)
        }

        // Phase 2: In-place gain scaling (refill buffers from immutable template outside timed window)
        repeat(10) {
            resetInPlaceWorkBuffers()
            blackhole.consume(runInPlaceGainBatch())
        }
        val gainSamplesNs = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            resetInPlaceWorkBuffers()
            val t1 = System.nanoTime()
            val scaledLevel = runInPlaceGainBatch()
            gainSamplesNs[s] = System.nanoTime() - t1
            assertTrue("Expected positive scaled meter level", scaledLevel > 0.1f)
            blackhole.consume(scaledLevel)
            blackhole.consume(inPlaceWorkBuffers[framesPerSample - 1][0].toInt())
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= sampleCount * 3L)
        assertNotEquals("Blackhole state should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "LocalMicGainAndMeterProcessorBenchmarkTest",
            metric = "unity_gain_metering_20ms_48khz_100_frames",
            samplesNanos = unitySamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "LocalMicGainAndMeterProcessorBenchmarkTest",
            metric = "inplace_gain_scaling_20ms_48khz_100_frames",
            samplesNanos = gainSamplesNs,
            unit = "ms",
        )
    }

    private companion object {
        const val SAMPLE_RATE_HZ = 48_000.0
        const val FRAME_DURATION_NS = 20_000_000L
    }
}
