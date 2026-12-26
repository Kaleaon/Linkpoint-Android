package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.theme.LayoutPacks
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

        composeRule.onNodeWithTag("test_cast_hidden").assertDoesNotExist()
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
    fun activeCastRouteStripRendersInMetroLayoutPackWithAllControlsClickable() {
        var toggleCount = 0
        var stopCount = 0
        var disconnectCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                ActiveCastRouteStrip(
                    castState = CastRouteState(
                        isPlayServicesAvailable = true,
                        isCastAvailable = true,
                        isConnected = true,
                        deviceName = "Living Room TV",
                        activeSource = CastMediaSource.PARCEL_VIDEO,
                        activeMediaTitle = "Live Concert Stream",
                        activeMediaSubtitle = "Main Stage",
                        isRemotePlaying = true,
                        remoteVolume = 0.65f,
                    ),
                    onTogglePlayPause = { toggleCount++ },
                    onStop = { stopCount++ },
                    onVolumeChange = {},
                    onDisconnect = { disconnectCount++ },
                    testTagPrefix = "metro_strip",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("metro_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_strip_volume").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_strip_play_pause").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("metro_strip_stop").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("metro_strip_disconnect").assertIsDisplayed().performClick()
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
    fun activeCastRouteStripStacksDisconnectBelowStatusOn320DpWidthAtLargeFontScale() {
        var disconnectCount = 0
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ActiveCastRouteStrip(
                            castState = CastRouteState(
                                isPlayServicesAvailable = true,
                                isCastAvailable = true,
                                isConnected = true,
                                deviceName = "Living Room Surround Sound System",
                                activeSource = CastMediaSource.PARCEL_MUSIC,
                                activeMediaTitle = "Lofi Chill Radio",
                                isRemotePlaying = true,
                                remoteVolume = 0.72f,
                            ),
                            onTogglePlayPause = {},
                            onStop = {},
                            onVolumeChange = {},
                            onDisconnect = { disconnectCount++ },
                            testTagPrefix = "compact_strip",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val statusBounds = composeRule.onNodeWithText("Casting to Living Room Surround Sound System", substring = true)
            .getUnclippedBoundsInRoot()
        val disconnectNode = composeRule.onNodeWithTag("compact_strip_disconnect")
        val _ = disconnectNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val disconnectBounds = disconnectNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Disconnect button (${disconnectBounds.top}) to stack below cast status (${statusBounds.bottom})",
            disconnectBounds.top >= statusBounds.bottom,
        )
        val _ = disconnectNode.performClick()
        assertTrue(disconnectCount == 1)
    }
}
