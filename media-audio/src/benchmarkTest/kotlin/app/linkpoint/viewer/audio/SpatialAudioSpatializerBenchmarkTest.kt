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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [Spatial51Panning.computeGains] and
 * [AndroidSpatialAudioEngine] voice lifecycle and spatial updates (with render thread disabled).
 */
class SpatialAudioSpatializerBenchmarkTest {
    @Test
    fun benchmarkSpatial51PanningAndEngineUpdates() {
        val stateCount = 64
        val states = Array(stateCount) { i ->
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
}
