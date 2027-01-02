package app.linkpoint.core

import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SpatialAudio
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class BinauralHrtfMixerBenchmarkTest {

    private val eastListener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))

    private fun sineWave(freqHz: Float, frames: Int, amplitude: Float = 0.8f): FloatArray = FloatArray(frames) { i ->
        (amplitude * sin(2.0 * PI * freqHz * i / BinauralHrtfMixer.SAMPLE_RATE_HZ)).toFloat()
    }

    @Test
    fun benchmarkSixteenSimultaneousLooping3dSourcesUnder50MsLatencyBudget() {
        val mixer = BinauralHrtfMixer()
        mixer.setListenerPose(eastListener)

        // Seed 16 simultaneous looping 3D sources arranged around a 3D sphere around the listener.
        for (i in 0 until BinauralHrtfMixer.MAX_SOURCES) {
            val angle = (2.0 * PI * i / BinauralHrtfMixer.MAX_SOURCES).toFloat()
            val elevationZ = ((i % 5) - 2) * 1.5f
            val dist = 2f + (i % 4) * 2.5f
            val pos = Vec3(cos(angle) * dist, sin(angle) * dist, elevationZ)
            val pose = SpatialAudio.computeSourcePose(eastListener, pos, gain = 0.9f)!!
            val clip = sineWave(freqHz = 220f + i * 110f, frames = 4410, amplitude = 0.7f)
            assertTrue(mixer.startSource(i + 1, clip, loop = true, fallbackLeft = 0.5f, fallbackRight = 0.5f, pose = pose))
        }
        assertEquals(16, mixer.activeSourceCount)

        val outBuf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)

        // Warm up JIT across ~3 full passes for steady-state CPU measurement without early-pass spikes.
        repeat(500) {
            val _ = mixer.renderBlock(outBuf)
        }

        // Benchmark 30 passes of 1 full second of audio (~172 blocks of 256 frames @ 44.1 kHz, 5.805 ms/block).
        val passes = 30
        val benchmarkBlocks = 172
        val blockDurationsNs = LongArray(passes * benchmarkBlocks)
        val cpuOverheadSamples = DoubleArray(passes)
        val simulatedAudioMs = benchmarkBlocks * (BinauralHrtfMixer.BLOCK_FRAMES * 1000.0 / BinauralHrtfMixer.SAMPLE_RATE_HZ)
        var peakSample = 0
        var totalAllPassesMs = 0.0
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        for (pass in 0 until passes) {
            val startNs = System.nanoTime()
            for (blockIdx in 0 until benchmarkBlocks) {
                val t0 = System.nanoTime()
                val mixed = mixer.renderBlock(outBuf)
                blackhole.consume(mixed)
                blackhole.consume(outBuf[0].toInt())
                val dt = System.nanoTime() - t0
                blockDurationsNs[pass * benchmarkBlocks + blockIdx] = dt
                assertEquals(16, mixed)
                for (s in outBuf) {
                    val a = abs(s.toInt())
                    if (a > peakSample) peakSample = a
                }
            }
            val passMs = (System.nanoTime() - startNs) / 1_000_000.0
            totalAllPassesMs += passMs
            cpuOverheadSamples[pass] = (passMs / simulatedAudioMs) * 100.0
        }
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume mixed audio blocks", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
        val avgBlockMs = totalAllPassesMs / (passes * benchmarkBlocks)
        val cpuPercent = cpuOverheadSamples.sorted()[passes / 2]

        // Target buffer latency: 4 blocks of 256 frames = 1024 frames = 23.22 ms (< 50 ms budget).
        val targetBufferLatencyMs = (4 * BinauralHrtfMixer.BLOCK_FRAMES * 1000.0) / BinauralHrtfMixer.SAMPLE_RATE_HZ
        BenchmarkReporter.recordAllocations(
            suite = "BinauralHrtfMixerBenchmarkTest",
            metric = "render_block_16_sources_alloc_bytes",
            sampleCount = passes,
            warmupPasses = 6,
            maxAllowedBytes = 0L,
        ) {
            val mixed = mixer.renderBlock(outBuf)
            blackhole.consume(mixed)
            blackhole.consume(outBuf[0].toInt())
        }
        BenchmarkReporter.recordNanos(
            suite = "BinauralHrtfMixerBenchmarkTest",
            metric = "render_block_latency",
            samplesNanos = blockDurationsNs,
            unit = "ms",
        )
        BenchmarkReporter.recordSamples(
            suite = "BinauralHrtfMixerBenchmarkTest",
            metric = "cpu_overhead_percent",
            unit = "percent",
            samples = cpuOverheadSamples,
        )

        assertTrue("Expected non-silent mixed output", peakSample > 1_000)
        assertTrue("Expected soft limiter to keep output within PCM16 bounds", peakSample <= 32767)
        assertTrue("Expected buffer latency < 50 ms (got $targetBufferLatencyMs ms)", targetBufferLatencyMs < 50.0)
        // Calibrated bounds well below the 5.8 ms real-time deadline (~0.085 ms steady-state baseline median).
        assertTrue(
            "Expected average 256-frame block render < 0.75 ms to avoid underruns (got $avgBlockMs ms)",
            avgBlockMs < 0.75,
        )
        assertTrue(
            "Expected median CPU overhead < 15% of real-time for 16 looping 3D sources (got $cpuPercent%)",
            cpuPercent < 15.0,
        )
    }

    @Test
    fun headTrackingMutationLatencyStaysLowAtSixteenActiveSources() {
        val mixer = BinauralHrtfMixer(maxSources = BinauralHrtfMixer.MAX_SOURCES)
        mixer.setListenerPose(eastListener)

        val tone = sineWave(freqHz = 1_500f, frames = 4096, amplitude = 0.4f)
        for (ch in 1..BinauralHrtfMixer.MAX_SOURCES) {
            val angle = (ch * 2.0 * PI / BinauralHrtfMixer.MAX_SOURCES).toFloat()
            val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(cos(angle) * 4f, sin(angle) * 4f, 0.5f), gain = 0.5f)!!
            assertTrue(mixer.startSource(ch, tone, loop = true, fallbackLeft = 0.5f, fallbackRight = 0.5f, pose = pose))
        }

        // Warm up JIT for both renderBlock and setHeadTrackingRotation.
        val warmupBuf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        repeat(60) { i ->
            val a = i * 0.02f
            mixer.setHeadTrackingRotation(0f, 0f, sin(a), cos(a))
            val _ = mixer.renderBlock(warmupBuf)
        }

        val startedLatch = CountDownLatch(1)
        val stopRender = AtomicBoolean(false)
        val renderFailure = AtomicReference<Throwable?>(null)
        val renderThread = Thread {
            try {
                val out = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
                startedLatch.countDown()
                while (!stopRender.get()) {
                    val _ = mixer.renderBlock(out)
                }
            } catch (t: Throwable) {
                renderFailure.compareAndSet(null, t)
            }
        }
        renderThread.start()
        assertTrue(startedLatch.await(5, TimeUnit.SECONDS))

        val mutationBatchSize = 16
        val samples = LongArray(200)
        for (i in samples.indices) {
            val baseAngle = i * 0.01f
            val t0 = System.nanoTime()
            for (b in 0 until mutationBatchSize) {
                val a = baseAngle + b * 0.001f
                mixer.setHeadTrackingRotation(0f, 0f, sin(a), cos(a))
            }
            samples[i] = System.nanoTime() - t0
            Thread.yield()
        }

        stopRender.set(true)
        renderThread.join(10_000L)
        renderFailure.get()?.let { throw AssertionError("Render thread failed during latency test", it) }

        BenchmarkReporter.recordNanos(
            suite = "BinauralHrtfMixerBenchmarkTest",
            metric = "head_tracking_mutation_latency",
            samplesNanos = samples,
            unit = "us",
            scaleDivisor = 1_000.0,
        )

        samples.sort()
        val medianMicros = samples[samples.size / 2] / (1_000.0 * mutationBatchSize)
        // With HRTF DSP running lock-free outside mixer lock, median setHeadTrackingRotation latency
        // stays far below the 5.8 ms (5800 us) audio block budget even with 16 active spatial sources.
        assertTrue(
            "Expected median setHeadTrackingRotation latency < 1000 us under 16-source render load (got $medianMicros us)",
            medianMicros < 1_000.0,
        )
    }
}
