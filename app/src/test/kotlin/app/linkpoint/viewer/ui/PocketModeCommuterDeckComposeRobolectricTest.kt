package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PocketModeCommuterDeckComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun commuterDeckRendersAllCardsEnforces48dpTargetsAndWiresCallbacks() {
        var playPauseClicks = 0
        var audioMuteClicks = 0
        var voiceMuteClicks = 0
        var pttStarts = 0
        var pttEnds = 0
        var radarClicks = 0
        var resumeClicks = 0

        val entries = listOf(
            PocketDeckNearbyEntry(id = "1", displayName = "Aria Vance", distanceMeters = 4),
            PocketDeckNearbyEntry(id = "2", displayName = "Kaelen Thorne", distanceMeters = 12),
            PocketDeckNearbyEntry(id = "3", displayName = "Unknown Resident", distanceMeters = null),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "SomaFM Groove Salad",
                    isParcelAudioPlaying = true,
                    isParcelAudioMuted = false,
                    voiceSubtitle = "Ready · Bluetooth",
                    isMicMuted = false,
                    isPttTransmitting = false,
                    nearbyCount = 3,
                    nearbyEntries = entries,
                    onToggleParcelAudioPlayPause = { playPauseClicks++ },
                    onToggleParcelAudioMute = { audioMuteClicks++ },
                    onToggleVoiceMicMute = { voiceMuteClicks++ },
                    onPttHoldStart = { pttStarts++ },
                    onPttHoldEnd = { pttEnds++ },
                    onViewRadar = { radarClicks++ },
                    onResume3dWorld = { resumeClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("pocket_mode_commuter_deck").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pocket_mode_data_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("0 MB 3D").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SomaFM Groove Salad").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ready · Bluetooth").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Aria Vance · 4 m").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Kaelen Thorne · 12 m").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("—").performScrollTo().assertIsDisplayed()

        // Parcel Audio play/pause and mute buttons meet 48dp minimum target and trigger callbacks.
        val playPauseNode = composeRule.onNodeWithTag("pocket_mode_audio_play_pause")
        val _ = playPauseNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, playPauseClicks)

        val audioMuteNode = composeRule.onNodeWithTag("pocket_mode_audio_mute")
        val _ = audioMuteNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, audioMuteClicks)

        // Spatial Voice mute button meets 48dp minimum height and triggers callback.
        val voiceMuteNode = composeRule.onNodeWithTag("pocket_mode_voice_mute_button")
        val _ = voiceMuteNode.assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, voiceMuteClicks)

        // Hold-to-Talk triggers press and release callbacks.
        val pttNode = composeRule.onNodeWithTag("pocket_mode_voice_ptt_button")
        val _ = pttNode.assertHeightIsAtLeast(48.dp).performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        val _ = pttNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertEquals(1, pttEnds)

        // View Radar button opens Radar.
        val radarNode = composeRule.onNodeWithTag("pocket_mode_view_radar_button")
        val _ = radarNode.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, radarClicks)

        // Primary Resume 3D World button meets 48dp minimum height and triggers resume callback.
        val resumeNode = composeRule.onNodeWithTag("pocket_mode_resume_3d_button")
        val _ = resumeNode.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, resumeClicks)
    }

    @Test
    fun topBarPocketModePillMeetsTouchTargetAndTriggersOneTapResume() {
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeHeaderPill(
                    compact = false,
                    onClick = { clicks++ },
                )
            }
        }

        val pill = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
        val _ = pill.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithText("3D Off").assertIsDisplayed()
        assertEquals(1, clicks)
    }

    @Test
    fun formatPocketDeckNearbyEntriesSortsByDistanceRedactsWhenShieldActiveAndUsesEmDashForUnknown() {
        val raw = listOf(
            NearbyAvatar(id = UUID.randomUUID(), name = "Far Resident", x = 100, y = 100, z = 25, distance = 28.4),
            NearbyAvatar(id = UUID.randomUUID(), name = null, x = 100, y = 100, z = 25, distance = null),
            NearbyAvatar(id = UUID.randomUUID(), name = "Near Resident", x = 100, y = 100, z = 25, distance = 3.6),
            NearbyAvatar(id = UUID.randomUUID(), name = "Mid Resident", x = 100, y = 100, z = 25, distance = 12.1),
        )

        val visible = formatPocketDeckNearbyEntries(raw, redacted = false, limit = 3)
        assertEquals(3, visible.size)
        assertEquals("Near Resident", visible[0].displayName)
        assertEquals(4, visible[0].distanceMeters)
        assertEquals("Mid Resident", visible[1].displayName)
        assertEquals(12, visible[1].distanceMeters)
        assertEquals("Far Resident", visible[2].displayName)
        assertEquals(28, visible[2].distanceMeters)

        val redacted = formatPocketDeckNearbyEntries(raw, redacted = true, limit = 2)
        assertEquals(listOf("Resident 1", "Resident 2"), redacted.map { it.displayName })

        val unknown = formatPocketDeckNearbyEntries(
            listOf(NearbyAvatar(id = UUID.randomUUID(), name = "", x = 0, y = 0, z = 0, distance = null)),
        )
        assertTrue(unknown.size == 1)
        assertEquals("—", unknown[0].displayName)
        assertEquals(null, unknown[0].distanceMeters)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pttButtonSupportsDpadHoldReleaseAndTalkBackToggleFallback() {
        var pttStarts = 0
        var pttEnds = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "Idle",
                    isParcelAudioPlaying = false,
                    isParcelAudioMuted = false,
                    voiceSubtitle = "Ready",
                    isMicMuted = false,
                    isPttTransmitting = false,
                    nearbyCount = 0,
                    nearbyEntries = emptyList(),
                    onToggleParcelAudioPlayPause = {},
                    onToggleParcelAudioMute = {},
                    onToggleVoiceMicMute = {},
                    onPttHoldStart = { pttStarts++ },
                    onPttHoldEnd = { pttEnds++ },
                    onViewRadar = {},
                    onResume3dWorld = {},
                )
            }
        }

        val pttNode = composeRule.onNodeWithTag("pocket_mode_voice_ptt_button")
        val _ = pttNode.assertHeightIsAtLeast(48.dp).requestFocus().assertIsFocused()

        // Holding D-pad Center starts transmitting; releasing stops transmitting.
        val _ = pttNode.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        assertEquals(0, pttEnds)

        val _ = pttNode.performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        assertEquals(1, pttEnds)

        // TalkBack / single-switch semantics action toggles PTT on then off.
        val _ = pttNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(2, pttStarts)
        assertEquals(1, pttEnds)

        val _ = pttNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(2, pttStarts)
        assertEquals(2, pttEnds)
    }
}
