package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying Stargate Command (`LayoutPacks.STARGATE`)
 * composition, interaction, and state transitions for `VirtualTouchJoystick` and
 * `WorldRadialPieMenuContent`.
 */
@RunWith(RobolectricTestRunner::class)
class StargateRadialHudComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateVirtualTouchJoystickComposesAndTracksDragToRunDetentAndRelease() {
        val observedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.TURN,
                    onStateChanged = { observedStates += it },
                    diameter = 136.dp,
                )
            }
        }

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        joystick.assertIsDisplayed()

        joystick.performTouchInput {
            down(center)
            // Drag upward past the run detent threshold
            moveTo(Offset(center.x, top + 2f))
            up()
        }

        assertTrue("Expected at least one forward state while dragging", observedStates.any { it.forwardDir == 1 })
        assertTrue("Expected runDetent=true at full upward deflection", observedStates.any { it.runDetent })
        assertEquals(
            "Releasing joystick must emit TouchJoystickState.NEUTRAL",
            TouchJoystickState.NEUTRAL,
            observedStates.last(),
        )
    }

    @Test
    fun stargateVirtualTouchJoystickComposesInHighContrastMode() {
        val observedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = LayoutPacks.STARGATE,
                highContrastOverride = true,
            ) {
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.STRAFE,
                    onStateChanged = { observedStates += it },
                    diameter = 136.dp,
                )
            }
        }

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        joystick.assertIsDisplayed()
        joystick.performTouchInput {
            down(center)
            moveTo(Offset(right - 2f, center.y))
            up()
        }

        assertTrue("Expected strafe right state in HC mode", observedStates.any { it.strafeDir == -1 })
        assertEquals(TouchJoystickState.NEUTRAL, observedStates.last())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun stargateWorldRadialPieMenuComposesAllSlicesAndDispatchesSelectionAndDismiss() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var dismissCount = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "DHD Dialing Pedestal",
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = {},
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        assertEquals(RADIAL_PIE_SLICE_COUNT, slices.size)
        for (slice in slices) {
            composeRule.onNodeWithTag("world_radial_slice_${slice.action.name.lowercase()}").assertIsDisplayed()
        }

        // Advance active slice via keyboard and verify selection callback
        composeRule.onNodeWithTag("world_radial_pie_menu").performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.Enter)
        }
        assertEquals(1, selectedActions.size)

        // Direct tap on an enabled slice dispatches its action
        composeRule.onNodeWithTag("world_radial_slice_${RadialPieAction.INSPECT.name.lowercase()}").performClick()
        assertEquals(RadialPieAction.INSPECT, selectedActions.last())

        // Center hub dismisses the radial menu
        composeRule.onNodeWithTag("world_radial_cancel_hub").performClick()
        assertEquals(1, dismissCount)
    }

    @Test
    fun stargateStylusHoverReticleComposesInStandardHighContrastAndHudTargetStates() {
        var highContrast by mutableStateOf(false)
        var hoverState by mutableStateOf(
            StylusHoverState(
                xPx = 140f,
                yPx = 120f,
                targetLabel = "DHD Dialing Pedestal",
                isHudTarget = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(320.dp, 240.dp)) {
                    StylusHoverReticleOverlay(
                        hoverState = hoverState,
                        visible = true,
                    )
                }
            }
        }

        // Standard contrast, world hover target
        composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        // High contrast, world hover target
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        // High contrast, HUD hover target
        composeRule.runOnUiThread {
            hoverState = StylusHoverState(
                xPx = 180f,
                yPx = 110f,
                targetLabel = "HUD Gate Status",
                isHudTarget = true,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        // Standard contrast, HUD hover target
        composeRule.runOnUiThread { highContrast = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()
    }
}
