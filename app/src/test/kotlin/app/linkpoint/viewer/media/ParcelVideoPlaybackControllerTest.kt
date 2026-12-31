package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.model.MediaPlayback
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.viewer.audio.AudioSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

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
        var released = false
        var nextFrame: ObjectMediaPlayback.MediaFrame? = null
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

        override fun captureFrame(): ObjectMediaPlayback.MediaFrame? = nextFrame

        override fun release() {
            released = true
        }
    }

    private fun testFrame(w: Int = 4, h: Int = 4) = ObjectMediaPlayback.MediaFrame(
        textureWidth = w,
        textureHeight = h,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = w,
        dirtyHeight = h,
        rgba = ByteArray(w * h * 4) { 0x55 },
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
}
