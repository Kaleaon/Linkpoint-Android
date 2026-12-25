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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [AndroidSoundBackend] spatial pose updates,
 * listener updates, and active looping binaural channel management.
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
        val decodeCount = AtomicInteger(0)
        val firstWriteLatch = CountDownLatch(1)
        val soundPayloads = HashMap<UUID, ByteArray>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val idStr = url.substringAfter("sound_id=").substringBefore('&')
                val bytes = soundPayloads[UUID.fromString(idStr)]
                return if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val sounds = SoundFetcher(
            http = http,
            scope = scope,
            capability = { "https://example.invalid/asset" },
        )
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
                if (writtenSamples.addAndGet(count.toLong()) > 0L) {
                    firstWriteLatch.countDown()
                }
                Thread.yield()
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
            pcmDecoder = AndroidSoundBackend.PcmDecoder { bytes, _ ->
                val _ = decodeCount.incrementAndGet()
                if (bytes != null && bytes.isNotEmpty()) tone else null
            },
            audioSinkFactory = { sink },
            headTrackerFactory = { headTracker },
            callbackScheduler = scheduler,
            ioExecutor = ioExecutor,
            shutdownIoExecutorOnRelease = true,
        )

        try {
            val channelCount = AndroidSoundBackend.MAX_STREAMS
            val listener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
            backend.setListenerPose(listener)

            val baseOgg = fakeOggVorbis()
            for (ch in 0 until channelCount) {
                val soundId = UUID(0xA000L, ch.toLong() + 1L)
                soundPayloads[soundId] = tagOggPayload(baseOgg, soundId)
                sounds.request(soundId)
                assertNotNull("Expected SoundFetcher to cache $soundId", sounds.peek(soundId))
                backend.play(channel = ch, soundId = soundId, loop = true, left = 0.8f, right = 0.8f)
            }

            val ioDrained = CountDownLatch(1)
            ioExecutor.execute { ioDrained.countDown() }
            assertTrue(
                "Expected initial PCM decodes to finish within timeout",
                ioDrained.await(5, TimeUnit.SECONDS),
            )
            assertTrue(
                "Expected binaural render thread to write initial samples within timeout",
                firstWriteLatch.await(5, TimeUnit.SECONDS),
            )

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
            assertTrue("Expected PcmDecoder to run for all active channels", decodeCount.get() >= channelCount)
            assertTrue("Expected StereoAudioSink to receive mixed audio samples", writtenSamples.get() > 0L)

            BenchmarkReporter.recordNanos(
                suite = "AndroidSoundBackendBenchmarkTest",
                metric = "spatial_pose_updates_16ch_1000_frames",
                samplesNanos = samplesNs,
            )
        } finally {
            backend.release()
            val _ = runCatching { ioExecutor.awaitTermination(5, TimeUnit.SECONDS) }
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    private fun tagOggPayload(oggBytes: ByteArray, soundId: UUID): ByteArray {
        val tagged = oggBytes.copyOf(oggBytes.size + 16)
        val bb = ByteBuffer.wrap(tagged, oggBytes.size, 16)
        bb.putLong(soundId.mostSignificantBits)
        bb.putLong(soundId.leastSignificantBits)
        return tagged
    }

    private fun fakeOggVorbis(
        sampleRate: Int = 44_100,
        channels: Int = 1,
        totalSamples: Long = 44_100L,
    ): ByteArray {
        val idHeader = ByteArray(30)
        val idBuf = ByteBuffer.wrap(idHeader).order(ByteOrder.LITTLE_ENDIAN)
        idBuf.put(1)
        idBuf.put("vorbis".toByteArray(Charsets.US_ASCII))
        idBuf.putInt(0)
        idBuf.put(channels.toByte())
        idBuf.putInt(sampleRate)
        idBuf.putInt(0)
        idBuf.putInt(96_000)
        idBuf.putInt(0)
        idBuf.put(((11 shl 4) or 8).toByte())
        idBuf.put(1)

        val page0 = ByteArray(28 + idHeader.size)
        val p0 = ByteBuffer.wrap(page0).order(ByteOrder.LITTLE_ENDIAN)
        p0.put("OggS".toByteArray(Charsets.US_ASCII))
        p0.put(0)
        p0.put(0x02)
        p0.putLong(0L)
        p0.putInt(1)
        p0.putInt(0)
        p0.putInt(0)
        p0.put(1)
        p0.put(idHeader.size.toByte())
        p0.put(idHeader)

        val page1 = ByteArray(28)
        val p1 = ByteBuffer.wrap(page1).order(ByteOrder.LITTLE_ENDIAN)
        p1.put("OggS".toByteArray(Charsets.US_ASCII))
        p1.put(0)
        p1.put(0x04)
        p1.putLong(totalSamples)
        p1.putInt(1)
        p1.putInt(1)
        p1.putInt(0)
        p1.put(0)

        return page0 + page1
    }
}
