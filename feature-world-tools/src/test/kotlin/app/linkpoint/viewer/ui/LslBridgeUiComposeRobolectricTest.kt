package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeConnectionState
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslBridgeUnavailableReason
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
class LslBridgeUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectedBridgeControlsRenderTogglesAndSetupGuideWithTouchTargets() {
        var flightAssistToggled: Boolean? = null
        var moveLockToggled: Boolean? = null
        var reconnectClicked = false

        val status = LslBridgeStatusSnapshot(
            enabled = true,
            connectionState = LslBridgeConnectionState.CONNECTED,
            bridgeChannel = -19088743,
            bridgeObjectId = UUID.randomUUID(),
            bridgeObjectName = "#Firestorm LSL Bridge v2.27",
            bridgeVersion = "2.27",
            parcelAllowsScripts = true,
            flightAssistEnabled = false,
            moveLockEnabled = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LslBridgeControlsContent(
                        config = LslBridgeConfig(enabled = true),
                        status = status,
                        rlvaCanFly = true,
                        showEnableToggle = true,
                        onSetEnabled = {},
                        onSetFlightAssist = { flightAssistToggled = it },
                        onSetMoveLock = { moveLockToggled = it },
                        onSetMoveLockAutoRelease = {},
                        onReconnect = { reconnectClicked = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("lsl_bridge_status_text").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_channel_text").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_flight_assist_toggle").assertIsDisplayed().performClick()
        assertEquals(true, flightAssistToggled)

        val _ = composeRule.onNodeWithTag("lsl_bridge_movelock_toggle").assertIsDisplayed().performClick()
        assertEquals(true, moveLockToggled)

        val _ = composeRule.onNodeWithTag("lsl_bridge_reconnect_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(reconnectClicked)

        val _ = composeRule.onNodeWithTag("lsl_bridge_setup_guide_toggle")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("lsl_bridge_setup_guide_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_copy_script_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
    }

    @Test
    fun noScriptParcelAndRlvaRestrictionSurfaceClearFeedback() {
        val status = LslBridgeStatusSnapshot(
            enabled = true,
            connectionState = LslBridgeConnectionState.UNAVAILABLE,
            unavailableReason = LslBridgeUnavailableReason.NO_SCRIPT_PARCEL,
            bridgeChannel = -19088743,
            parcelAllowsScripts = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LslBridgeControlsContent(
                        config = LslBridgeConfig(enabled = true),
                        status = status,
                        rlvaCanFly = false,
                        showEnableToggle = true,
                        onSetEnabled = {},
                        onSetFlightAssist = {},
                        onSetMoveLock = {},
                        onSetMoveLockAutoRelease = {},
                        onReconnect = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("lsl_bridge_no_script_warning").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_flight_assist_toggle").assertIsNotEnabled()
    }
}
