package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SpatialAudio
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [AndroidSoundBackend] spatial pose updates,
 * listener updates, and active-channel management using injectable no-op audio sinks.
 */
class AndroidSoundBackendBenchmarkTest {
    @Test
    fun benchmarkSpatialPoseAndChannelUpdates() {
        val tempDir = Files.createTempDirectory("linkpoint-sound-backend-bench").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "SoundBackendBenchIO").apply { isDaemon = true }
        }
        val writtenSamples = AtomicLong(0L)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val sounds = SoundFetcher(http = http, scope = scope, capability = { null })
        val tone = FloatArray(1024) { i -> sin(2.0 * PI * 440.0 * i / 44100.0).toFloat() }
        val scheduler = object : AndroidSoundBackend.CallbackScheduler {
            override fun post(action: Runnable) = action.run()
            override fun postDelayed(action: Runnable, delayMs: Long) = Unit
            override fun removeCallbacks(action: Runnable) = Unit
            override fun shutdown() = Unit
        }
        val sink = object : AndroidSoundBackend.StereoAudioSink {
            override val bufferFrames: Int = 512
            override fun play() = Unit
            override fun pauseAndFlush() = Unit
            override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                val _ = writtenSamples.addAndGet(count.toLong())
                return count
            }

            override fun stopAndRelease() = Unit
        }
        val headTracker = object : AndroidSoundBackend.HeadTrackerHandle {
            override fun start() = Unit
            override fun recenter() = Unit
            override fun stop() = Unit
        }

        val backend = AndroidSoundBackend(
            dir = tempDir,
            sounds = sounds,
            pcmDecoder = AndroidSoundBackend.PcmDecoder { _, _ -> tone },
            audioSinkFactory = { sink },
            headTrackerFactory = { headTracker },
            callbackScheduler = scheduler,
            ioExecutor = ioExecutor,
            shutdownIoExecutorOnRelease = true,
        )

        try {
            val channelCount = 16
            val listener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
            backend.setListenerPose(listener)

            val poses = Array(channelCount) { ch ->
                val angle = (2.0 * PI * ch / channelCount)
                val pos = Vec3((cos(angle) * 6.0).toFloat(), (sin(angle) * 6.0).toFloat(), 0.5f)
                SpatialAudio.computeSourcePose(listener, pos, gain = 0.8f)!!
            }
            for (ch in 0 until channelCount) {
                backend.setSourcePose(channel = ch, pose = poses[ch])
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runPoseUpdateBatch(frames: Int): Int {
                var updates = 0
                for (f in 0 until frames) {
                    val rot = (f % 360) * (PI / 180.0)
                    val fwd = Vec3(cos(rot).toFloat(), sin(rot).toFloat(), 0f)
                    backend.setListenerPose(Listener(Vec3.ZERO, fwd, Vec3(0f, 0f, 1f)))
                    for (ch in 0 until channelCount) {
                        backend.setSourcePose(channel = ch, pose = poses[(ch + f) % channelCount])
                        updates++
                    }
                }
                return updates
            }

            // Warmup JIT
            repeat(20) {
                blackhole.consume(runPoseUpdateBatch(frames = 100))
            }

            val samples = 30
            val samplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val count = runPoseUpdateBatch(frames = 1_000)
                samplesNs[s] = System.nanoTime() - t0
                blackhole.consume(count)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "AndroidSoundBackendBenchmarkTest",
                metric = "spatial_pose_updates_16ch_1000_frames",
                samplesNanos = samplesNs,
            )
        } finally {
            backend.release()
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }
}
