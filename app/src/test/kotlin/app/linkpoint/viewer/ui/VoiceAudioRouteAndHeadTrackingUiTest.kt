package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.VoiceAudioRoute
import app.linkpoint.viewer.voice.VoiceAudioRouteKind
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VoiceAudioRouteAndHeadTrackingUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioOutputChipsAndActiveHeadTrackingCardMeetTouchTargetsAndInvokeCallbacks() {
        val selectedRoutes = mutableListOf<Int>()
        var recenterCount = 0

        val btRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            kind = VoiceAudioRouteKind.BLUETOOTH,
            productName = "Pixel Buds Pro",
        )
        val speakerRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            kind = VoiceAudioRouteKind.SPEAKER,
        )
        val earpieceRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            kind = VoiceAudioRouteKind.EARPIECE,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                VoiceAudioOutputAndHeadTrackingSection(
                    routingState = VoiceAudioRoutingState(
                        availableRoutes = listOf(speakerRoute, earpieceRoute, btRoute),
                        activeRoute = btRoute,
                    ),
                    headTrackingStatus = HeadTrackingStatus(
                        supportedByOs = true,
                        sensorAvailable = true,
                        active = true,
                    ),
                    headTrackedSpatialAudioEnabled = true,
                    onSelectRoute = { deviceType, _ -> selectedRoutes += deviceType },
                    onRecenterHeadTracking = { recenterCount++ },
                )
            }
        }

        val speakerChip = composeRule.onNodeWithTag("voice_audio_route_chip_speaker")
        val earpieceChip = composeRule.onNodeWithTag("voice_audio_route_chip_earpiece")
        val btChip = composeRule.onNodeWithTag("voice_audio_route_chip_bluetooth")
        val recenterButton = composeRule.onNodeWithTag("voice_head_tracking_recenter_button")

        speakerChip.assertIsDisplayed()
        earpieceChip.assertIsDisplayed()
        btChip.assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("voice_head_tracking_status")
            .assertIsDisplayed()
            .assertTextContains("Active on spatial earbuds")
        recenterButton.assertIsDisplayed().assertIsEnabled()

        // Verify >= 48.dp touch targets on all interactive controls.
        listOf(speakerChip, earpieceChip, btChip, recenterButton).forEach { node ->
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected width >= 48.dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("Expected height >= 48.dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        speakerChip.performClick()
        earpieceChip.performClick()
        recenterButton.performClick()

        assertEquals(
            listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE),
            selectedRoutes,
        )
        assertEquals(1, recenterCount)
    }

    @Test
    fun headTrackingCardPausesOnHandheldSpeakerAndDisablesRecenter() {
        val speakerRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            kind = VoiceAudioRouteKind.SPEAKER,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                VoiceAudioOutputAndHeadTrackingSection(
                    routingState = VoiceAudioRoutingState(
                        availableRoutes = listOf(speakerRoute),
                        activeRoute = speakerRoute,
                    ),
                    headTrackingStatus = HeadTrackingStatus(
                        supportedByOs = true,
                        sensorAvailable = true,
                        active = true,
                    ),
                    headTrackedSpatialAudioEnabled = true,
                    onSelectRoute = { _, _ -> },
                    onRecenterHeadTracking = {},
                )
            }
        }

        composeRule.onNodeWithTag("voice_head_tracking_status")
            .assertIsDisplayed()
            .assertTextContains("Paused on handheld output")
        composeRule.onNodeWithTag("voice_head_tracking_recenter_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    @SuppressLint("InlinedApi")
    fun multipleBluetoothChipsSelectByEndpointIdAndBleSpeakerPausesHeadTracking() {
        val selectedRoutes = mutableListOf<Pair<Int, String?>>()

        val budsRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            kind = VoiceAudioRouteKind.BLUETOOTH,
            productName = "Pixel Buds Pro",
            endpointId = "bt-1",
        )
        val sonyRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            kind = VoiceAudioRouteKind.BLUETOOTH,
            productName = "Sony WH-1000XM5",
            endpointId = "bt-2",
        )
        val bleSpeakerRoute = VoiceAudioRoute(
            deviceType = AudioDeviceInfo.TYPE_BLE_SPEAKER,
            kind = VoiceAudioRouteKind.BLUETOOTH,
            productName = "JBL Go 4",
            endpointId = "ble-1",
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                VoiceAudioOutputAndHeadTrackingSection(
                    routingState = VoiceAudioRoutingState(
                        availableRoutes = listOf(budsRoute, sonyRoute, bleSpeakerRoute),
                        activeRoute = bleSpeakerRoute,
                    ),
                    headTrackingStatus = HeadTrackingStatus(
                        supportedByOs = true,
                        sensorAvailable = true,
                        active = true,
                    ),
                    headTrackedSpatialAudioEnabled = true,
                    onSelectRoute = { deviceType, endpointId ->
                        selectedRoutes += deviceType to endpointId
                    },
                    onRecenterHeadTracking = {},
                )
            }
        }

        val budsChip = composeRule.onNodeWithText("Pixel Buds Pro")
        val sonyChip = composeRule.onNodeWithText("Sony WH-1000XM5")
        val bleSpeakerChip = composeRule.onNodeWithText("JBL Go 4")

        budsChip.assertIsDisplayed().assertIsNotSelected()
        sonyChip.assertIsDisplayed().assertIsNotSelected()
        bleSpeakerChip.assertIsDisplayed().assertIsSelected()

        // BLE speaker is not a worn headset, so head-tracking pauses and recenter is disabled.
        composeRule.onNodeWithTag("voice_head_tracking_status")
            .assertIsDisplayed()
            .assertTextContains("Paused on handheld output")
        composeRule.onNodeWithTag("voice_head_tracking_recenter_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        sonyChip.performClick()
        budsChip.performClick()

        assertEquals(
            listOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "bt-2",
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "bt-1",
            ),
            selectedRoutes,
        )
    }
}
