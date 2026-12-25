package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.ChannelSpatialState
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [Spatial51Panning.computeGains] and
 * [AndroidSpatialAudioEngine] voice lifecycle and spatial updates (with render thread disabled).
 */
class SpatialAudioSpatializerBenchmarkTest {
    private fun buildSpatialStates(stateCount: Int): Array<ChannelSpatialState> = Array(stateCount) { i ->
        val theta = (2.0 * PI * i) / stateCount
        val dist = 0.3f + (i % 8) * 1.5f
        val right = (sin(theta) * dist).toFloat()
        val forward = (cos(theta) * dist).toFloat()
        val up = ((i % 5) - 2) * 0.4f
        ChannelSpatialState(
            worldPosition = Vec3(right, forward, up),
            distanceMeters = dist,
            relativeRight = right,
            relativeForward = forward,
            relativeUp = up,
            attenuation = (0.25f + (i % 4) * 0.2f).coerceIn(0f, 1f),
        )
    }

    @Test
    fun benchmarkSpatial51PanningAndEngineUpdates() {
        val stateCount = 64
        val states = buildSpatialStates(stateCount)
        val outGains = FloatArray(Spatial51Panning.CHANNEL_COUNT)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runPanningBatch(iterations: Int): Float {
            var sum = 0f
            for (iter in 0 until iterations) {
                for (i in 0 until stateCount) {
                    Spatial51Panning.computeGains(states[i], outGains)
                    sum += outGains[0] + outGains[1] + outGains[2] + outGains[4] + outGains[5]
                }
            }
            return sum
        }

        val syntheticPcm = ShortArray(4800) { i -> (sin(2.0 * PI * 440.0 * i / 48000.0) * 16000.0).toInt().toShort() }
        val dummyFile = File("bench-voice.ogg")
        val engine = AndroidSpatialAudioEngine(
            maxVoices = 16,
            decodeOgg = { syntheticPcm },
            enableRenderThread = false,
        )
        try {
            val soundIds = Array(16) { idx -> UUID(0x2000L, idx.toLong()) }
            for (ch in 0 until 16) {
                val started = engine.startVoice(
                    channel = ch,
                    soundId = soundIds[ch],
                    oggFile = dummyFile,
                    loop = true,
                    initialSpatial = states[ch],
                )
                assertTrue("Expected voice $ch to start", started)
            }

            fun runEngineUpdateBatch(frames: Int): Int {
                var updates = 0
                for (f in 0 until frames) {
                    for (ch in 0 until 16) {
                        engine.updateSpatial(ch, states[(ch + f) % stateCount])
                        updates++
                    }
                }
                return updates
            }

            // Warmup JIT
            repeat(20) {
                blackhole.consume(runPanningBatch(iterations = 100))
                blackhole.consume(runEngineUpdateBatch(frames = 50))
            }

            val samples = 30
            val panningSamplesNs = LongArray(samples)
            val engineSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val panSum = runPanningBatch(iterations = 400)
                panningSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(panSum)

                val t1 = System.nanoTime()
                val engUpdates = runEngineUpdateBatch(frames = 1_000)
                engineSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(engUpdates)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "SpatialAudioSpatializerBenchmarkTest",
                metric = "vbap_5point1_panning_25600_evals",
                samplesNanos = panningSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "SpatialAudioSpatializerBenchmarkTest",
                metric = "spatial_engine_16ch_1000_frames",
                samplesNanos = engineSamplesNs,
            )
        } finally {
            engine.release()
        }
    }

    @Test
    fun benchmarkConcurrentMixAndSpatialUpdates() {
        val stateCount = 64
        val voiceCount = 8
        val states = buildSpatialStates(stateCount)
        val syntheticPcm = ShortArray(4800) { i -> (sin(2.0 * PI * 440.0 * i / 48000.0) * 16000.0).toInt().toShort() }
        val dummyFile = File("bench-concurrent-voice.ogg")
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val engine = AndroidSpatialAudioEngine(
            maxVoices = voiceCount,
            decodeOgg = { syntheticPcm },
            enableRenderThread = false,
        )
        val stopMixer = AtomicBoolean(false)
        val mixerStarted = CountDownLatch(1)
        val mixedBlocks = AtomicLong(0L)
        val mixerError = AtomicReference<Throwable?>(null)
        val mixerThread =
            Thread(
                {
                    try {
                        val mixFloat = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                        while (!stopMixer.get()) {
                            val result = engine.mixBlock(mixFloat)
                            if (result == AndroidSpatialAudioEngine.MixBlockResult.RELEASED) {
                                break
                            }
                            if (mixedBlocks.incrementAndGet() == 1L) {
                                mixerStarted.countDown()
                            }
                        }
                    } catch (t: Throwable) {
                        mixerError.set(t)
                        mixerStarted.countDown()
                    }
                },
                "Spatial51BenchMixer",
            ).apply {
                isDaemon = true
            }

        try {
            for (ch in 0 until voiceCount) {
                val started = engine.startVoice(
                    channel = ch,
                    soundId = UUID(0x3000L, ch.toLong()),
                    oggFile = dummyFile,
                    loop = true,
                    initialSpatial = states[ch],
                )
                assertTrue("Expected voice $ch to start", started)
            }

            mixerThread.start()
            assertTrue("Expected background mixer thread to begin mixing", mixerStarted.await(5, TimeUnit.SECONDS))

            fun runConcurrentUpdateBatch(frames: Int): Int {
                var updates = 0
                for (f in 0 until frames) {
                    for (ch in 0 until voiceCount) {
                        engine.updateSpatial(ch, states[(ch + f) % stateCount])
                        updates++
                    }
                }
                return updates
            }

            // Warmup JIT under active 8-voice mixing
            repeat(15) {
                blackhole.consume(runConcurrentUpdateBatch(frames = 200))
            }

            val samples = 30
            val concurrentSamplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val updates = runConcurrentUpdateBatch(frames = 500)
                concurrentSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(updates)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)
            assertTrue("Expected background mixer to complete blocks during measurement", mixedBlocks.get() > 0L)

            BenchmarkReporter.recordNanos(
                suite = "SpatialAudioSpatializerBenchmarkTest",
                metric = "concurrent_mix_8ch_update_spatial_4000_calls",
                samplesNanos = concurrentSamplesNs,
            )
        } finally {
            stopMixer.set(true)
            mixerThread.join(5_000L)
            engine.release()
        }
        mixerError.get()?.let { throw AssertionError("Background mixer failed during benchmark", it) }
    }
}
