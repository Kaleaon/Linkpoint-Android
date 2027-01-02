package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.media.ParcelVideoPlaybackState
import app.linkpoint.viewer.media.ParcelVideoStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ShellParcelAudioBarIsolationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val playingAudio = ParcelAudioState(music = StreamStatus.PLAYING)
    private val activeVideo = ParcelVideoPlaybackState(
        mediaId = UUID.randomUUID(),
        url = "https://video.example.test/stream.mp4",
        status = ParcelVideoStatus.PLAYING,
    )

    @Test
    fun worldDestinationSuppressesAudioAndVideoBarAcrossEveryIsolationMode() {
        val isolationCases = listOf(
            "timelapseDimScreenActive" to ViewportOverlayIsolationState(timelapseDimScreenActive = true),
            "hud2dEditLayoutMode" to ViewportOverlayIsolationState(hud2dEditLayoutMode = true),
            "hudEditLayoutMode" to ViewportOverlayIsolationState(hudEditLayoutMode = true),
            "capturingPhoto" to ViewportOverlayIsolationState(capturingPhoto = true),
            "capturing360" to ViewportOverlayIsolationState(capturing360 = true),
            "isHidingCaptureOverlaysForSnapshot" to ViewportOverlayIsolationState(isHidingCaptureOverlaysForSnapshot = true),
            "showSnapshotPreview" to ViewportOverlayIsolationState(showSnapshotPreview = true),
            "showContactSheetStudio" to ViewportOverlayIsolationState(showContactSheetStudio = true),
            "cameraPassthroughActive" to ViewportOverlayIsolationState(cameraPassthroughActive = true),
            "zenMode" to ViewportOverlayIsolationState(zenMode = true),
            "isInPip" to ViewportOverlayIsolationState(isInPip = true),
        )

        assertTrue(
            "Baseline WORLD with no isolation active must allow floating parcel audio bar",
            shouldShowShellParcelAudioBar(
                destination = NavDestination.WORLD,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingAudio,
                voiceState = VoiceSessionState.IDLE,
                voicePttActive = false,
                suppressWorldFloatingOverlays = !ViewportOverlayIsolationState().allows(
                    ViewportOverlayTier.SHELL_FLOATING_MEDIA_BAR,
                ),
            ),
        )

        for ((name, isolationState) in isolationCases) {
            val suppress = !isolationState.allows(ViewportOverlayTier.SHELL_FLOATING_MEDIA_BAR)
            assertTrue("Expected $name to suppress SHELL_FLOATING_MEDIA_BAR", suppress)
            assertFalse(
                "WORLD parcel audio bar must be hidden during $name",
                shouldShowShellParcelAudioBar(
                    destination = NavDestination.WORLD,
                    imeVisible = false,
                    availableHeightDp = 900.dp,
                    audioState = playingAudio,
                    voiceState = VoiceSessionState.IDLE,
                    voicePttActive = false,
                    suppressWorldFloatingOverlays = suppress,
                ),
            )
            assertFalse(
                "WORLD parcel video bar must be hidden during $name",
                shouldShowShellParcelAudioBar(
                    destination = NavDestination.WORLD,
                    imeVisible = false,
                    availableHeightDp = 900.dp,
                    audioState = ParcelAudioState(),
                    voiceState = VoiceSessionState.IDLE,
                    voicePttActive = false,
                    parcelVideoState = activeVideo,
                    suppressWorldFloatingOverlays = suppress,
                ),
            )
        }
    }

    @Test
    fun nonWorldDestinationsIgnoreWorldFloatingSuppressionAndPreserveChatVoiceArbitration() {
        val nonWorldDestinations = listOf(
            NavDestination.CHAT,
            NavDestination.MAP,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )
        for (destination in nonWorldDestinations) {
            assertTrue(
                "Non-World destination $destination must still show parcel audio bar even when world suppression flag is true",
                shouldShowShellParcelAudioBar(
                    destination = destination,
                    imeVisible = false,
                    availableHeightDp = 900.dp,
                    audioState = playingAudio,
                    voiceState = VoiceSessionState.IDLE,
                    voicePttActive = false,
                    suppressWorldFloatingOverlays = true,
                ),
            )
        }

        assertFalse(
            "Chat voice-bar arbitration must still suppress parcel audio bar when voice is connected",
            shouldShowShellParcelAudioBar(
                destination = NavDestination.CHAT,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingAudio,
                voiceState = VoiceSessionState.CONNECTED,
                voicePttActive = false,
                suppressWorldFloatingOverlays = false,
            ),
        )
        assertTrue(
            "Non-Chat non-World destinations must remain visible when voice is connected",
            shouldShowShellParcelAudioBar(
                destination = NavDestination.MAP,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingAudio,
                voiceState = VoiceSessionState.CONNECTED,
                voicePttActive = false,
                suppressWorldFloatingOverlays = true,
            ),
        )
    }
}
