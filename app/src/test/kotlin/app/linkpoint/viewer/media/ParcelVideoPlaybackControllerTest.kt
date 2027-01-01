package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.model.MediaPlayback
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.viewer.audio.AudioSettings
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ParcelVideoPlaybackControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val mediaIdA = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
    private val mediaIdB = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")

    private fun parcelMedia(
        url: String,
        mediaId: UUID? = mediaIdA,
        autoScale: Boolean = true,
        type: String = "video/mp4",
        description: String = "Cinema",
        width: Int = 1280,
        height: Int = 720,
        loop: Boolean = false,
    ) = ParcelMedia(
        url = url,
        mediaId = mediaId,
        autoScale = autoScale,
        type = type,
        description = description,
        width = width,
        height = height,
        loop = loop,
    )

    private class FakeBackend : ParcelVideoPlayerBackend {
        var preparedUrl: String? = null
        var prepareCalls = 0
        var currentPlayWhenReady = false
        var loop = false
        var currentVolume = 1f
        var seekCalls = mutableListOf<Long>()
        var resizedTo: Pair<Int, Int>? = null
        var clearIdleBuffersCalls = 0
        var releaseCaptureSurfaceCalls = 0
        var released = false
        val releaseThread = AtomicReference<Thread?>(null)
        var nextFrame: ObjectMediaPlayback.MediaFrame? = null
        var nextCaptureOutcome: ParcelVideoCaptureOutcome? = null
        var onCaptureFrameHook: (() -> ParcelVideoCaptureOutcome)? = null
        var onVideoSizeChanged: ((Int, Int) -> Unit)? = null
        var onPlaybackStateChanged: ((ParcelVideoBackendState) -> Unit)? = null
        var onError: ((String) -> Unit)? = null

        override fun prepare(
            url: String,
            loop: Boolean,
            volume: Float,
            playWhenReady: Boolean,
            targetWidth: Int,
            targetHeight: Int,
            onVideoSizeChanged: (Int, Int) -> Unit,
            onPlaybackStateChanged: (ParcelVideoBackendState) -> Unit,
            onError: (String) -> Unit,
        ) {
            prepareCalls++
            preparedUrl = url
            this.loop = loop
            this.currentVolume = volume
            this.currentPlayWhenReady = playWhenReady
            this.released = false
            this.onVideoSizeChanged = onVideoSizeChanged
            this.onPlaybackStateChanged = onPlaybackStateChanged
            this.onError = onError
        }

        override fun setPlayWhenReady(play: Boolean) {
            currentPlayWhenReady = play
        }

        override fun seekToMs(positionMs: Long) {
            seekCalls += positionMs
        }

        override fun setLooping(loop: Boolean) {
            this.loop = loop
        }

        override fun setVolume(volume: Float) {
            this.currentVolume = volume
        }

        override fun resizeSurface(width: Int, height: Int) {
            resizedTo = width to height
        }

        override fun captureFrame(): ParcelVideoCaptureOutcome = onCaptureFrameHook?.invoke()
            ?: nextCaptureOutcome
            ?: nextFrame?.let { ParcelVideoCaptureOutcome.Frame(it) }
            ?: ParcelVideoCaptureOutcome.NoFrame

        override fun clearIdleBuffers() {
            clearIdleBuffersCalls++
        }

        override fun releaseCaptureSurface() {
            releaseCaptureSurfaceCalls++
        }

        override fun release() {
            released = true
            releaseThread.set(Thread.currentThread())
        }
    }

    private fun testFrame(
        w: Int = 4,
        h: Int = 4,
        onRelease: ((ByteArray) -> Unit)? = null,
    ) = ObjectMediaPlayback.MediaFrame(
        textureWidth = w,
        textureHeight = h,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = w,
        dirtyHeight = h,
        rgba = ByteArray(w * h * 4) { 0x55 },
        onRelease = onRelease,
    )

    @Test
    fun `blocked media domain prevents backend preparation and reports BLOCKED status`() {
        val backend = FakeBackend()
        val bridge = ParcelVideoBridgeStore()
        val evaluated = mutableListOf<Pair<String, MediaFilterSource>>()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = {},
            evaluateMediaDomain = { url, source ->
                evaluated += url to source
                MediaDomainEvaluation.BLOCKED
            },
            backendFactory = { backend },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { true },
        )

        val media = parcelMedia(url = "http://blocked.example.com/movie.mp4")
        controller.onParcelMediaChanged(media)

        assertEquals(1, evaluated.size)
        assertEquals("http://blocked.example.com/movie.mp4", evaluated[0].first)
        assertEquals(MediaFilterSource.PARCEL_MEDIA, evaluated[0].second)
        assertEquals(0, backend.prepareCalls)
        assertEquals(ParcelVideoStatus.BLOCKED, bridge.state.value.status)
    }

    @Test
    fun `allowed http URL is passed verbatim without scheme rewriting and frames are throttled`() {
        val backend = FakeBackend()
        val bridge = ParcelVideoBridgeStore()
        val submitted = mutableListOf<Triple<UUID, ObjectMediaPlayback.MediaFrame, Boolean>>()
        var nowMs = 1_000L
        val controller = ParcelVideoPlaybackController(
            submitFrame = { id, frame, clearFirst ->
                submitted += Triple(id, frame, clearFirst)
                true
            },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { backend },
            bridgeStore = bridge,
            deviceTierProvider = { DeviceTier.STANDARD },
            maxMediaDimensionProvider = { 512 },
            autoPlayEnabledProvider = { true },
            clockMs = { nowMs },
        )

        val media = parcelMedia(
            url = "http://cinema.example.org:8080/live/screen.mp4",
            loop = true,
        )
        controller.onParcelMediaChanged(media)

        assertEquals(1, backend.prepareCalls)
        assertEquals("http://cinema.example.org:8080/live/screen.mp4", backend.preparedUrl)
        assertTrue(backend.loop)

        backend.onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)
        assertEquals(ParcelVideoStatus.PLAYING, bridge.state.value.status)

        backend.nextFrame = testFrame()
        assertTrue(controller.pollAndSubmitFrame())
        assertEquals(1, submitted.size)
        assertEquals(mediaIdA, submitted[0].first)
        assertTrue(submitted[0].third)

        // Within throttle window -> skipped
        nowMs += 10L
        assertFalse(controller.pollAndSubmitFrame())
        assertEquals(1, submitted.size)

        // Past throttle window -> submitted with clearFirst = false
        nowMs += controller.currentFrameIntervalMs()
        assertTrue(controller.pollAndSubmitFrame())
        assertEquals(2, submitted.size)
        assertFalse(submitted[1].third)
    }

    @Test
    fun `ParcelMediaCommand controls play pause seek loop stop and evicts texture on stop`() {
        val backend = FakeBackend()
        val bridge = ParcelVideoBridgeStore()
        val evictions = mutableListOf<UUID>()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = { evictions += it },
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { backend },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { false },
        )

        val media = parcelMedia(url = "https://cinema.example.org/movie.mp4")
        controller.onParcelMediaChanged(media)
        assertEquals(0, backend.prepareCalls)

        // PLAY command starts playback
        controller.onMediaPlaybackCommand(MediaPlayback(state = MediaState.PLAYING, loop = false, timeSeconds = 0f))
        assertEquals(1, backend.prepareCalls)
        assertTrue(backend.currentPlayWhenReady)

        // TIME seek + LOOP
        controller.onMediaPlaybackCommand(MediaPlayback(state = MediaState.PLAYING, loop = true, timeSeconds = 12.5f))
        assertTrue(backend.loop)
        assertEquals(listOf(12_500L), backend.seekCalls)

        // PAUSE
        controller.onMediaPlaybackCommand(MediaPlayback(state = MediaState.PAUSED, loop = true, timeSeconds = 12.5f))
        assertFalse(backend.currentPlayWhenReady)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)

        // STOP releases backend and evicts texture
        controller.onMediaPlaybackCommand(MediaPlayback(state = MediaState.STOPPED, loop = false, timeSeconds = 0f))
        assertTrue(backend.released)
        assertTrue(mediaIdA in evictions)
    }

    @Test
    fun `backgrounding pauses and releases decoder and parcel change evicts previous mediaId`() {
        val backends = mutableListOf<FakeBackend>()
        val bridge = ParcelVideoBridgeStore()
        val evictions = mutableListOf<UUID>()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = { evictions += it },
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { FakeBackend().also { backends += it } },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { true },
        )

        val mediaA = parcelMedia(url = "https://cinema.example.org/a.mp4", mediaId = mediaIdA)
        controller.onParcelMediaChanged(mediaA)
        assertEquals(1, backends.size)
        assertFalse(backends[0].released)

        // Background releases decoder
        controller.onLifecycleForegroundChanged(false)
        assertTrue(backends[0].released)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)

        // Foreground resumes playback
        controller.onLifecycleForegroundChanged(true)
        assertEquals(2, backends.size)
        assertTrue(backends[1].currentPlayWhenReady)

        // Switching parcel media evicts previous mediaIdA
        val mediaB = parcelMedia(url = "https://cinema.example.org/b.mp4", mediaId = mediaIdB)
        controller.onParcelMediaChanged(mediaB)
        assertTrue(mediaIdA in evictions)
        assertEquals(mediaIdB, bridge.state.value.mediaId)

        // Audio-only parcel media does not prepare video backend and evicts mediaIdB
        controller.onParcelMediaChanged(
            parcelMedia(
                url = "https://radio.example.org/stream.mp3",
                mediaId = mediaIdA,
                type = "audio/mpeg",
            ),
        )
        assertTrue(mediaIdB in evictions)
        assertFalse(bridge.state.value.hasVideoTarget)
    }

    @Test
    fun `mute toggle updates backend volume respecting audio settings`() {
        val backend = FakeBackend()
        val bridge = ParcelVideoBridgeStore()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { backend },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { true },
        )

        controller.onAudioSettingsChanged(AudioSettings(mediaOn = true, mediaVolume = 0.75f, masterVolume = 1f))
        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4"))
        assertEquals(0.75f, backend.currentVolume, 0.01f)

        controller.toggleMute()
        assertTrue(bridge.state.value.isMuted)
        assertEquals(0f, backend.currentVolume, 0.001f)

        controller.toggleMute()
        assertFalse(bridge.state.value.isMuted)
        assertEquals(0.75f, backend.currentVolume, 0.01f)
    }

    @Test
    fun `trimMemory handles MODERATE, NORMAL downscale and throttle, and AGGRESSIVE release with cooldown recovery`() {
        val backends = mutableListOf<FakeBackend>()
        val bridge = ParcelVideoBridgeStore()
        val evictions = mutableListOf<UUID>()
        var nowMs = 1_000L
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = { evictions += it },
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { FakeBackend().also { backends += it } },
            bridgeStore = bridge,
            deviceTierProvider = { DeviceTier.STANDARD },
            maxMediaDimensionProvider = { 1024 },
            autoPlayEnabledProvider = { true },
            clockMs = { nowMs },
            normalTrimThrottleMs = 5_000L,
            aggressiveTrimCooldownMs = 10_000L,
        )

        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4", width = 1280, height = 720))
        val first = backends[0]
        first.onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)
        assertEquals(1024, bridge.state.value.width)
        assertEquals(ParcelVideoStatus.PLAYING, bridge.state.value.status)

        // MODERATE clears idle buffers without releasing or resizing.
        controller.trimMemory(MemoryTrimTier.MODERATE, nowMs = nowMs)
        assertEquals(1, first.clearIdleBuffersCalls)
        assertFalse(first.released)
        assertEquals(1024, bridge.state.value.width)

        // NORMAL clears idle buffers, shrinks active surface to <= 256 px, and throttles capture cadence.
        controller.onTrimMemory(MemoryTrimTier.NORMAL, nowMs = nowMs)
        assertEquals(2, first.clearIdleBuffersCalls)
        assertEquals(256 to 144, first.resizedTo)
        assertEquals(256, bridge.state.value.width)
        assertTrue(controller.currentFrameIntervalMs(nowMs) >= ParcelVideoPlaybackController.NORMAL_TRIM_FRAME_INTERVAL_MS)

        // After NORMAL throttle window expires, interval returns to normal tier cadence.
        nowMs += 6_000L
        assertEquals(ParcelVideoPolicy.BALANCED_FRAME_INTERVAL_MS, controller.currentFrameIntervalMs(nowMs))

        // AGGRESSIVE releases backend, evicts texture, publishes PAUSED, and suppresses auto-start during cooldown.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE, nowMs = nowMs)
        assertTrue(first.released)
        assertTrue(mediaIdA in evictions)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)
        assertFalse(controller.pollAndSubmitFrame(nowMs))

        // Switching parcel during cooldown does not auto-start.
        nowMs += 2_000L
        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/second.mp4", mediaId = mediaIdB))
        assertEquals(1, backends.size)
        assertEquals(ParcelVideoStatus.IDLE, bridge.state.value.status)

        // After cooldown expires, new parcel auto-starts cleanly.
        nowMs += 10_000L
        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/third.mp4", mediaId = mediaIdA))
        assertEquals(2, backends.size)
    }

    @Test
    fun `IDLE after external stop, non-looping ENDED, and onError release backend and stop polling`() {
        val backends = mutableListOf<FakeBackend>()
        val bridge = ParcelVideoBridgeStore()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { FakeBackend().also { backends += it } },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { true },
        )

        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4", loop = false))
        backends[0].onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)
        assertEquals(ParcelVideoStatus.PLAYING, bridge.state.value.status)

        // External ExoPlayer.stop() transitions to IDLE -> must release backend and transition to PAUSED.
        backends[0].onPlaybackStateChanged?.invoke(ParcelVideoBackendState.IDLE)
        assertTrue(backends[0].released)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)
        assertFalse(controller.pollAndSubmitFrame())

        // Resume, then non-looping ENDED must release backend and transition to IDLE.
        assertTrue(controller.play())
        assertEquals(2, backends.size)
        backends[1].onPlaybackStateChanged?.invoke(ParcelVideoBackendState.ENDED)
        assertTrue(backends[1].released)
        assertEquals(ParcelVideoStatus.IDLE, bridge.state.value.status)

        // Resume, then onError must release backend and transition to ERROR.
        assertTrue(controller.play())
        assertEquals(3, backends.size)
        backends[2].onError?.invoke("ERROR_CODE_IO_UNSPECIFIED")
        assertTrue(backends[2].released)
        assertEquals(ParcelVideoStatus.ERROR, bridge.state.value.status)
        assertEquals("ERROR_CODE_IO_UNSPECIFIED", bridge.state.value.errorMessage)
    }

    @Test
    fun `deviceTier downgrade shrinks active capture surface to constrained cap and pause releases capture surface`() {
        val backend = FakeBackend()
        val bridge = ParcelVideoBridgeStore()
        var currentTier = DeviceTier.STANDARD
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { backend },
            bridgeStore = bridge,
            deviceTierProvider = { currentTier },
            autoPlayEnabledProvider = { true },
        )

        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4", width = 1280, height = 720))
        assertEquals(1024, bridge.state.value.width)

        currentTier = DeviceTier.CONSTRAINED
        controller.onDeviceTierChanged(DeviceTier.CONSTRAINED)
        assertEquals(256 to 144, backend.resizedTo)
        assertEquals(256, bridge.state.value.width)

        controller.pause()
        assertEquals(1, backend.releaseCaptureSurfaceCalls)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)
    }

    @Test
    fun `SharedMediaPowerMode THROTTLED suppresses autoplay while allowing manual play and PAUSED releases backend`() {
        val backends = mutableListOf<FakeBackend>()
        val bridge = ParcelVideoBridgeStore()
        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, _, _ -> true },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = { FakeBackend().also { backends += it } },
            bridgeStore = bridge,
            autoPlayEnabledProvider = { true },
        )

        controller.onPowerModeChanged(SharedMediaPowerMode.THROTTLED)
        controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4"))
        assertEquals(0, backends.size)
        assertEquals(ParcelVideoStatus.IDLE, bridge.state.value.status)

        // Manual play() is allowed under THROTTLED.
        assertTrue(controller.play())
        assertEquals(1, backends.size)
        backends[0].onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)
        assertEquals(ParcelVideoStatus.PLAYING, bridge.state.value.status)

        // Transitioning to PAUSED releases the active backend.
        controller.onPowerModeChanged(SharedMediaPowerMode.PAUSED)
        assertTrue(backends[0].released)
        assertEquals(ParcelVideoStatus.PAUSED, bridge.state.value.status)
        assertFalse(controller.play())
    }

    @Test
    fun `pollAndSubmitFrameOffMain dispatches capture off caller thread and releases frames on rejection or race`() {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ParcelVideoOffMainTestWorker").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val backend = FakeBackend()
            val bridge = ParcelVideoBridgeStore()
            var acceptFrames = true
            var nowMs = 1_000L
            val controller = ParcelVideoPlaybackController(
                submitFrame = { _, _, _ -> acceptFrames },
                requestEviction = {},
                evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
                backendFactory = { backend },
                bridgeStore = bridge,
                autoPlayEnabledProvider = { true },
                clockMs = { nowMs },
            )

            controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4"))
            backend.onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)

            val callerThreadName = Thread.currentThread().name
            val captureThreadName = AtomicReference<String?>(null)
            val releasedCount = AtomicInteger(0)
            backend.onCaptureFrameHook = {
                captureThreadName.set(Thread.currentThread().name)
                ParcelVideoCaptureOutcome.Frame(testFrame(onRelease = { releasedCount.incrementAndGet() }))
            }

            runBlocking {
                assertTrue(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }
            assertNotEquals(callerThreadName, captureThreadName.get())
            assertTrue(
                "Expected capture on ParcelVideoOffMainTestWorker, got ${captureThreadName.get()}",
                captureThreadName.get()?.startsWith("ParcelVideoOffMainTestWorker") == true,
            )
            assertEquals(0, releasedCount.get())

            // Rejected submission releases the pooled frame immediately.
            nowMs += 100L
            acceptFrames = false
            runBlocking {
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }
            assertEquals(1, releasedCount.get())

            // If stop/release races while captureFrame() is in flight, the captured frame is released and not submitted.
            nowMs += 100L
            acceptFrames = true
            backend.onCaptureFrameHook = {
                controller.stop()
                ParcelVideoCaptureOutcome.Frame(testFrame(onRelease = { releasedCount.incrementAndGet() }))
            }
            runBlocking {
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }
            assertEquals(2, releasedCount.get())
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun `pollAndSubmitFrameOffMain releases backend and publishes ERROR on caller thread and ignores stale capture errors`() {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ParcelVideoErrorWorker").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val backends = mutableListOf<FakeBackend>()
            val bridge = ParcelVideoBridgeStore()
            var nowMs = 1_000L
            val controller = ParcelVideoPlaybackController(
                submitFrame = { _, _, _ -> true },
                requestEviction = {},
                evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
                backendFactory = { FakeBackend().also { backends += it } },
                bridgeStore = bridge,
                autoPlayEnabledProvider = { true },
                clockMs = { nowMs },
            )

            controller.onParcelMediaChanged(parcelMedia(url = "https://cinema.example.org/movie.mp4"))
            val first = backends[0]
            first.onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)

            val callerThread = Thread.currentThread()
            val captureThreadName = AtomicReference<String?>(null)
            first.onCaptureFrameHook = {
                captureThreadName.set(Thread.currentThread().name)
                ParcelVideoCaptureOutcome.Error("VIDEO_FRAME_CAPTURE_FAILED:EGL_SWAP_BUFFERS_FAILED")
            }

            runBlocking {
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }

            assertNotEquals(callerThread.name, captureThreadName.get())
            assertTrue(
                "Expected capture on ParcelVideoErrorWorker, got ${captureThreadName.get()}",
                captureThreadName.get()?.startsWith("ParcelVideoErrorWorker") == true,
            )
            assertTrue(first.released)
            assertSame(callerThread, first.releaseThread.get())
            assertEquals(ParcelVideoStatus.ERROR, bridge.state.value.status)
            assertEquals("VIDEO_FRAME_CAPTURE_FAILED:EGL_SWAP_BUFFERS_FAILED", bridge.state.value.errorMessage)

            // If stop() races while captureFrame() is in flight and returns Error, the stale error is ignored.
            assertTrue(controller.play())
            val second = backends[1]
            second.onPlaybackStateChanged?.invoke(ParcelVideoBackendState.READY)
            nowMs += 100L
            second.onCaptureFrameHook = {
                controller.stop()
                ParcelVideoCaptureOutcome.Error("VIDEO_FRAME_CAPTURE_FAILED:STALE_ERROR")
            }

            runBlocking {
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }

            assertEquals(ParcelVideoStatus.IDLE, bridge.state.value.status)
            assertEquals(null, bridge.state.value.errorMessage)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }
}
