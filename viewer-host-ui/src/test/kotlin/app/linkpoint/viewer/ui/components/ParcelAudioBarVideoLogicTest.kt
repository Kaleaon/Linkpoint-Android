package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.media.ParcelVideoPlaybackState
import app.linkpoint.viewer.media.ParcelVideoStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelAudioBarVideoLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val mediaId = UUID.fromString("99999999-1111-2222-3333-444444444444")

    @Test
    fun `shouldShowParcelAudioBar returns true when parcel video target exists even without parcel audio stream`() {
        val emptyAudio = ParcelAudioState()
        val videoState = ParcelVideoPlaybackState(
            mediaId = mediaId,
            url = "https://cinema.example.org/movie.mp4",
            status = ParcelVideoStatus.PLAYING,
        )

        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                audioState = emptyAudio,
                imeVisible = false,
                availableHeightDp = 800.dp,
                parcelVideoState = ParcelVideoPlaybackState(),
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                audioState = emptyAudio,
                imeVisible = false,
                availableHeightDp = 800.dp,
                parcelVideoState = videoState,
            ),
        )
    }

    @Test
    fun `shouldShowParcelAudioBar returns false when neither audio nor video target is configured`() {
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                audioState = ParcelAudioState(),
                imeVisible = false,
                availableHeightDp = 800.dp,
                parcelVideoState = ParcelVideoPlaybackState(
                    mediaId = null,
                    url = "https://cinema.example.org/movie.mp4",
                    status = ParcelVideoStatus.IDLE,
                ),
            ),
        )
    }
}
