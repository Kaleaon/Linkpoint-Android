package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelVideoStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val mediaId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")

    private fun parcelMedia(
        url: String = "https://cinema.example.org/stream/movie.mp4",
        mediaId: UUID? = this.mediaId,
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

    @Test
    fun `isEligibleInWorldParcelVideo accepts video with mediaId and rejects audio-only or missing mediaId`() {
        val validVideo = parcelMedia()
        assertTrue(ParcelVideoPolicy.isEligibleInWorldParcelVideo(validVideo))

        val missingMediaId = validVideo.copy(mediaId = null)
        assertFalse(ParcelVideoPolicy.isEligibleInWorldParcelVideo(missingMediaId))

        val audioOnlyMime = validVideo.copy(
            url = "https://radio.example.org/live",
            type = "audio/mpeg",
        )
        assertFalse(ParcelVideoPolicy.isEligibleInWorldParcelVideo(audioOnlyMime))

        val audioOnlyExtension = validVideo.copy(
            url = "https://radio.example.org/stream.mp3",
            type = "",
        )
        assertFalse(ParcelVideoPolicy.isEligibleInWorldParcelVideo(audioOnlyExtension))

        val blankUrl = validVideo.copy(url = "   ")
        assertFalse(ParcelVideoPolicy.isEligibleInWorldParcelVideo(blankUrl))
    }

    @Test
    fun `resolveCaptureDimensions respects autoScale, explicit dimensions, and maxMediaDimension cap`() {
        val autoScaled = parcelMedia(
            url = "https://example.com/movie.mp4",
            autoScale = true,
            width = 1920,
            height = 1080,
        )
        val (w1, h1) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = autoScaled,
            naturalWidth = 1920,
            naturalHeight = 1080,
            maxMediaDimension = 512,
        )
        assertEquals(512, w1)
        assertEquals(288, h1)
        assertEquals(0, w1 % 2)
        assertEquals(0, h1 % 2)

        val fixedSize = autoScaled.copy(
            autoScale = false,
            width = 640,
            height = 360,
        )
        val (w2, h2) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = fixedSize,
            naturalWidth = 1920,
            naturalHeight = 1080,
            maxMediaDimension = 1024,
        )
        assertEquals(640, w2)
        assertEquals(360, h2)
    }

    @Test
    fun `resolveFrameIntervalMs stays within 15 to 30 fps across device tiers`() {
        val highMs = ParcelVideoPolicy.resolveFrameIntervalMs(DeviceTier.HIGH_END)
        val standardMs = ParcelVideoPolicy.resolveFrameIntervalMs(DeviceTier.STANDARD)
        val constrainedMs = ParcelVideoPolicy.resolveFrameIntervalMs(DeviceTier.CONSTRAINED)

        assertTrue(highMs in 33L..66L)
        assertTrue(standardMs in 33L..66L)
        assertTrue(constrainedMs in 33L..66L)
        assertTrue(highMs <= standardMs)
        assertTrue(standardMs <= constrainedMs)
    }

    @Test
    fun `resolveDisplayTitle prefers description then URL host then fallback`() {
        val withTitle = ParcelVideoPlaybackState(
            mediaId = mediaId,
            url = "https://cinema.example.org/movie.mp4",
            title = "Midnight Screening",
        )
        assertEquals("Midnight Screening", ParcelVideoPolicy.resolveDisplayTitle(withTitle, "Parcel Video"))

        val withUrlOnly = withTitle.copy(title = "")
        assertEquals("cinema.example.org", ParcelVideoPolicy.resolveDisplayTitle(withUrlOnly, "Parcel Video"))

        val empty = ParcelVideoPlaybackState()
        assertEquals("Parcel Video", ParcelVideoPolicy.resolveDisplayTitle(empty, "Parcel Video"))
    }

    @Test
    fun `ParcelVideoBridgeStore dispatches actions and tracks pop-out URL`() {
        val store = ParcelVideoBridgeStore()
        var toggledPlayPause = 0
        var toggledMute = 0
        var stopped = 0
        val controller = object : ParcelVideoControlActions {
            override fun togglePlayPause(): Boolean {
                toggledPlayPause++
                return true
            }

            override fun play(): Boolean = true
            override fun pause() = Unit
            override fun stop() {
                stopped++
            }

            override fun setMuted(muted: Boolean) = Unit
            override fun toggleMute() {
                toggledMute++
            }
        }

        store.attachController(controller)
        store.updateState(
            ParcelVideoPlaybackState(
                mediaId = mediaId,
                url = "https://cinema.example.org/movie.mp4",
                status = ParcelVideoStatus.PLAYING,
            ),
        )

        assertTrue(store.togglePlayPause())
        store.toggleMute()
        assertTrue(store.requestPopOut("https://cinema.example.org/movie.mp4"))
        assertEquals("https://cinema.example.org/movie.mp4", store.popOutVideoUrl.value)

        store.dismissPopOut()
        assertNull(store.popOutVideoUrl.value)

        store.stop()
        assertEquals(1, toggledPlayPause)
        assertEquals(1, toggledMute)
        assertEquals(1, stopped)

        store.detachController(controller)
        assertFalse(store.togglePlayPause())
    }
}
