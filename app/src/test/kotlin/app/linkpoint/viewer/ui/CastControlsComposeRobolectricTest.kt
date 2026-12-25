package app.linkpoint.viewer.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CastControlsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun castRouteButtonHidesWhenCastUnavailableAndShowsWhenAvailable() {
        var clicked = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CastRouteButton(
                    castState = CastRouteState(isPlayServicesAvailable = false, isCastAvailable = false),
                    onClick = { clicked = true },
                    testTag = "test_cast_hidden",
                )
                CastRouteButton(
                    castState = CastRouteState(isPlayServicesAvailable = true, isCastAvailable = true),
                    onClick = { clicked = true },
                    testTag = "test_cast_visible",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_cast_hidden").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("test_cast_visible").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }

    @Test
    fun activeCastRouteStripShowsDeviceVoiceAssuranceAndActionsWhenConnected() {
        var toggleCount = 0
        var stopCount = 0
        var disconnectCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ActiveCastRouteStrip(
                    castState = CastRouteState(
                        isPlayServicesAvailable = true,
                        isCastAvailable = true,
                        isConnected = true,
                        deviceName = "Living Room Speaker",
                        activeSource = CastMediaSource.PARCEL_MUSIC,
                        activeMediaTitle = "Lofi Chill Radio",
                        isRemotePlaying = true,
                        remoteVolume = 0.72f,
                    ),
                    onTogglePlayPause = { toggleCount++ },
                    onStop = { stopCount++ },
                    onVolumeChange = {},
                    onDisconnect = { disconnectCount++ },
                    testTagPrefix = "test_strip",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_strip_play_pause").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("test_strip_stop").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("test_strip_disconnect").assertIsDisplayed().performClick()
        assertTrue(toggleCount == 1)
        assertTrue(stopCount == 1)
        assertTrue(disconnectCount == 1)
    }

    @Test
    fun soundScreenShowsCastRouteButtonAndActiveStripWhenCastConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.castCoordinator.setRouteStateForTesting(
            CastRouteState(
                isPlayServicesAvailable = true,
                isCastAvailable = true,
                isConnected = true,
                deviceName = "Studio Speaker",
                activeSource = CastMediaSource.PARCEL_MUSIC,
                activeMediaTitle = "Grid Radio",
                isRemotePlaying = true,
                remoteVolume = 0.6f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_music_cast_button"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_music_cast_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip").assertIsDisplayed()
    }

    @Test
    fun parcelCastStripDispatchesUserPlayPauseAndStopThroughParcelTransport() {
        val state = mutableStateOf(
            CastRouteState(
                isConnected = true,
                activeSource = CastMediaSource.PARCEL_MUSIC,
                isRemotePlaying = true,
            ),
        )
        val requests = mutableListOf<String>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAudioCastRouteStrip(
                    castState = state.value,
                    onPlay = { requests += "play" },
                    onPause = { requests += "pause" },
                    onStop = { requests += "stop" },
                    onVolumeChange = {},
                    onDisconnect = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_play_pause").performClick()
        assertTrue(requests == listOf("pause"))
        composeRule.runOnIdle { state.value = state.value.copy(isRemotePlaying = false) }
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_play_pause").performClick()
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_stop").performClick()
        assertTrue(requests == listOf("pause", "play", "stop"))
    }
}
