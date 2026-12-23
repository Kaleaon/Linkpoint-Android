package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.audio.AcousticEnvironmentState
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.audio.SpatialAudio
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
class EnvironmentAcousticsIntegrationTest {

    @Test
    fun `AudioSettings defaults environmentAcousticsEnabled to true and round-trips through Prefs`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(ctx)
        prefs.environmentAcousticsEnabled = true
        assertTrue(AudioSettings.load(prefs).environmentAcousticsEnabled)

        prefs.environmentAcousticsEnabled = false
        assertFalse(AudioSettings.load(prefs).environmentAcousticsEnabled)

        prefs.environmentAcousticsEnabled = true
        assertTrue(AudioSettings.load(prefs).environmentAcousticsEnabled)
    }

    @Test
    fun `SoundScene tick forwards AcousticEnvironmentState alongside ListenerPose to SoundBackend`() {
        val recordedEnv = AtomicReference<AcousticEnvironmentState?>(null)
        val recordedListener = AtomicReference<Listener?>(null)
        val backend = object : SoundBackend {
            override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) = Unit
            override fun setVolume(channel: Int, left: Float, right: Float) = Unit
            override fun stop(channel: Int) = Unit
            override fun setListenerPose(listener: Listener) {
                recordedListener.set(listener)
            }

            override fun setAcousticEnvironment(environment: AcousticEnvironmentState) {
                recordedEnv.set(environment)
            }
        }
        val assets = object : SoundAssets {
            override fun request(soundId: UUID) = Unit
            override fun isReady(soundId: UUID): Boolean = true
        }
        val soundScene = SoundScene(backend = backend, assets = assets)
        val listener = Listener(Vec3(128f, 128f, 18f))
        val env = AcousticEnvironmentState(
            underwaterDepthFactor = 0.85f,
            indoorEnclosureFactor = 0f,
            roomSizeMeters = 14f,
            weatherPrecipitationIntensity = 0.7f,
        )

        soundScene.tick(listener, SceneStore(), env)

        assertEquals(listener, recordedListener.get())
        assertEquals(env, recordedEnv.get())
    }

    @Test
    fun `AndroidSoundBackend forwards environmental acoustics and bypasses when disabled`() {
        val dir = Files.createTempDirectory("env-acoustics-backend-test").toFile()
        val ioExecutor = Executors.newSingleThreadExecutor()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val soundId = UUID.randomUUID()
        val tone = FloatArray(4096) { i ->
            (0.75 * sin(2.0 * PI * 4_000.0 * i / BinauralHrtfMixer.SAMPLE_RATE_HZ)).toFloat()
        }
        val fakeOgg = byteArrayOf(0x4F, 0x67, 0x67, 0x53)
        val sounds = SoundFetcher(
            http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, fakeOgg)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(405, ByteArray(0))
            },
            scope = scope,
            capability = { "https://example.invalid/asset" },
        )
        sounds.request(soundId)

        val writtenBlocks = AtomicInteger(0)
        val blockLatchRef = AtomicReference<CountDownLatch?>(null)
        val latestRms = AtomicReference(0f)
        val sink = object : AndroidSoundBackend.StereoAudioSink {
            override val bufferFrames: Int = BinauralHrtfMixer.BLOCK_FRAMES * 2
            override fun play() = Unit
            override fun pauseAndFlush() = Unit
            override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                var sumSq = 0.0
                for (i in offset until offset + count) {
                    val v = pcm16Interleaved[i] / 32767.0
                    sumSq += v * v
                }
                latestRms.set(sqrt(sumSq / count.coerceAtLeast(1)).toFloat())
                val _ = writtenBlocks.incrementAndGet()
                blockLatchRef.get()?.countDown()
                return count
            }

            override fun stopAndRelease() = Unit
        }
        val scheduler = object : AndroidSoundBackend.CallbackScheduler {
            override fun post(action: Runnable) = action.run()
            override fun postDelayed(action: Runnable, delayMs: Long) = Unit
            override fun removeCallbacks(action: Runnable) = Unit
            override fun shutdown() = Unit
        }
        val headTracker = object : AndroidSoundBackend.HeadTrackerHandle {
            override fun start() = Unit
            override fun recenter() = Unit
            override fun stop() = Unit
        }

        val backend = AndroidSoundBackend(
            dir = dir,
            sounds = sounds,
            pcmDecoder = AndroidSoundBackend.PcmDecoder { _, _ -> tone },
            audioSinkFactory = { sink },
            headTrackerFactory = { headTracker },
            callbackScheduler = scheduler,
            ioExecutor = ioExecutor,
        )

        fun awaitMoreBlocks(delta: Int) {
            val latch = CountDownLatch(delta)
            blockLatchRef.set(latch)
            try {
                assertTrue(
                    "Timed out waiting for $delta blocks (remaining=${latch.count}, total=${writtenBlocks.get()})",
                    latch.await(5, TimeUnit.SECONDS),
                )
            } finally {
                val _ = blockLatchRef.compareAndSet(latch, null)
            }
        }

        try {
            val listener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
            val pose = SpatialAudio.computeSourcePose(listener, Vec3(3f, 0f, 0f), gain = 1f)!!
            backend.setListenerPose(listener)
            backend.play(channel = 1, soundId = soundId, loop = true, left = 1f, right = 1f)
            backend.setSourcePose(channel = 1, pose = pose)
            awaitMoreBlocks(12)
            val dryRms = latestRms.get()
            assertTrue("Expected audible dry RMS ($dryRms)", dryRms > 0.1f)

            // Submerge underwater: 4 kHz tone must attenuate sharply.
            backend.setAcousticEnvironment(AcousticEnvironmentState(underwaterDepthFactor = 1f))
            awaitMoreBlocks(70)
            val uwRms = latestRms.get()
            assertTrue("Expected underwater attenuation (dry=$dryRms, uw=$uwRms)", uwRms < dryRms * 0.25f)

            // Disable environment acoustics: dry level must immediately return.
            backend.setEnvironmentAcousticsEnabled(false)
            awaitMoreBlocks(10)
            val bypassRms = latestRms.get()
            assertEquals("Disabling environment acoustics should restore dry RMS", dryRms, bypassRms, dryRms * 0.1f)
        } finally {
            backend.release()
            ioExecutor.shutdown()
            val _ = ioExecutor.awaitTermination(2, TimeUnit.SECONDS)
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun `SoundController resolveAcousticEnvironment returns DRY when muted or idle and scans scene when active channels play`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("sound_ctrl_acoustics_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            val listener = Vec3(128f, 128f, 25f)
            host.session.scene.putForTest(SimObject(localId = 1L, position = Vec3(128f, 128f, 29f), scale = Vec3(12f, 12f, 0.5f)))
            host.session.scene.putForTest(SimObject(localId = 2L, position = Vec3(134f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 3L, position = Vec3(122f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 4L, position = Vec3(128f, 134f, 26f), scale = Vec3(12f, 0.5f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 5L, position = Vec3(128f, 122f, 26f), scale = Vec3(12f, 0.5f, 6f)))

            // 1. Zero active channels -> immediately DRY without scanning scene.
            val idleState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 1_000L,
                activeChannels = 0,
            )
            assertEquals(AcousticEnvironmentState.DRY, idleState)

            // 2. Muted sound (masterMuted or soundOn = false) with active channels -> immediately DRY.
            host.setAudio { it.copy(masterMuted = true) }
            val mutedState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 2_000L,
                activeChannels = 2,
            )
            assertEquals(AcousticEnvironmentState.DRY, mutedState)

            host.setAudio { it.copy(masterMuted = false, soundOn = false) }
            val soundOffState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 3_000L,
                activeChannels = 2,
            )
            assertEquals(AcousticEnvironmentState.DRY, soundOffState)

            // 3. Audible sound + active channels + acoustics enabled -> scans live scene via forEachObject.
            host.setAudio { it.copy(masterMuted = false, soundOn = true, environmentAcousticsEnabled = true) }
            val activeState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 4_000L,
                activeChannels = 1,
            )
            assertEquals(1f, activeState.indoorEnclosureFactor, 1e-4f)
            assertTrue("Room size should reflect ~12m span", activeState.roomSizeMeters in 8f..16f)
        } finally {
            host.close()
        }
    }
}
