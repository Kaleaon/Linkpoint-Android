package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying [VirtualTouchJoystick] and
 * [WorldRadialPieMenuContent] under [LayoutPacks.STARGATE] (`NavChrome.STARGATE_COMMAND`),
 * covering standard and high-contrast modes, touch tracking (idle -> pressed -> run detent ->
 * release), and 8-slice radial pie interaction and semantics.
 */
@RunWith(RobolectricTestRunner::class)
class StargateRadialHudComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateVirtualTouchJoystickTracksWalkRunDetentAndNeutralRelease() {
        val observedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = LayoutPacks.STARGATE,
            ) {
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.TURN,
                    onStateChanged = { observedStates += it },
                )
            }
        }

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystick.assertIsDisplayed()

        // Drag upward from center through walk into run detent, then release back to neutral.
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, -height * 0.20f))
            moveBy(Offset(0f, -height * 0.25f))
            up()
        }

        composeRule.waitForIdle()
        assertTrue("Expected joystick state updates during drag", observedStates.isNotEmpty())
        assertTrue(
            "Expected forward walk state before run detent",
            observedStates.any { it.active && it.forwardDir == 1 && !it.runDetent },
        )
        assertTrue(
            "Expected run-detent state at outer perimeter",
            observedStates.any { it.active && it.forwardDir == 1 && it.runDetent },
        )
        assertEquals(
            "Expected final state to reset to NEUTRAL on release",
            TouchJoystickState.NEUTRAL,
            observedStates.last(),
        )
    }

    @Test
    fun stargateVirtualTouchJoystickRendersInHighContrastAndRecessedModes() {
        composeRule.setContent {
            CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_atlantis"),
                    layout = LayoutPacks.STARGATE,
                ) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.STRAFE,
                        onStateChanged = {},
                        recessed = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_touch_joystick").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun stargateRadialPieMenuRendersAll8SlicesAndDispatchesFocusAndClickCallbacks() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var moreClicks = 0
        var dismissClicks = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = true,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_destiny"),
                layout = LayoutPacks.STARGATE,
            ) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Chappa'ai Dialing Device",
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = { moreClicks++ },
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }

        val menu = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = menu.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()

        // Verify all 8 slices remain visible and meet >= 48dp touch targets
        for (action in RadialPieAction.entries) {
            val node = composeRule.onNodeWithTag("world_radial_slice_${action.name.lowercase()}")
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        // Disabled RLVa-blocked SIT slice stays disabled
        val _ = composeRule.onNodeWithTag("world_radial_slice_sit")
            .assertIsNotEnabled()
            .performClick()

        // Keyboard right moves focus from TOUCH (0) -> PAY (1) and triggers active chevron lock + action
        val _ = menu.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.Enter)
        }

        // Click TOUCH directly
        val _ = composeRule.onNodeWithTag("world_radial_slice_touch")
            .assertIsEnabled()
            .performClick()

        // More Actions and Cancel hub work unchanged
        val _ = composeRule.onNodeWithTag("world_radial_more_actions")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_radial_cancel_hub")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.PAY, RadialPieAction.TOUCH), selectedActions)
        assertFalse("Disabled SIT action must not dispatch", RadialPieAction.SIT in selectedActions)
        assertEquals(1, moreClicks)
        assertEquals(1, dismissClicks)
    }

    @Test
    fun stargateRadialPieMenuRendersInHighContrastMode() {
        val slices = resolveRadialPieSlices(
            isAvatar = true,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_sg1"),
                    layout = LayoutPacks.STARGATE,
                ) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Samantha Carter",
                            anchorXPx = 200f,
                            anchorYPx = 400f,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
    }
}
