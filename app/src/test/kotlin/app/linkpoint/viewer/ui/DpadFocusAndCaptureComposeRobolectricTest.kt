package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class DpadFocusAndCaptureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dpadCaptureDefaultsToNavigationPassThroughAndCyclesCaptureWithCenterEnterSpaceBackEscapeAndBlur() {
        val capturedKeys = mutableListOf<Key>()
        var exitCalls = 0
        var lastCaptureState = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.size(320.dp, 533.dp)) {
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("before_button"),
                    ) { Text("Before") }
                    Box(
                        modifier = Modifier
                            .testTag("capture_target")
                            .size(96.dp)
                            .linkpointDpadCapture(
                                baseStateDescription = "Idle",
                                onCaptureChanged = { lastCaptureState = it },
                                onExitCapture = { exitCalls++ },
                                onCapturedKeyEvent = { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        capturedKeys += event.key
                                    }
                                    true
                                },
                            ),
                    )
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("after_button"),
                    ) { Text("After") }
                }
            }
        }

        val target = composeRule.onNodeWithTag("capture_target")
        val after = composeRule.onNodeWithTag("after_button")

        // Focus defaults to navigation mode (not captured); D-pad down moves focus past the control.
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.assertIsFocused()
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = target.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        assertTrue(capturedKeys.isEmpty())
        val _ = after.assertIsFocused()

        // Enter capture with DirectionCenter, route DirectionUp to captured handler, exit with Back.
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = target.assert(
            SemanticsMatcher("stateDescription announces capture") { node ->
                val stateDesc = node.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
                stateDesc != null && stateDesc.contains("Control captured")
            },
        )
        val _ = target.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(listOf(Key.DirectionUp), capturedKeys)
        val _ = target.assertIsFocused()

        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(lastCaptureState)
        assertEquals(1, exitCalls)
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = target.assertIsFocused()

        // Enter with Enter, exit with Escape.
        val _ = target.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = target.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(lastCaptureState)
        assertEquals(2, exitCalls)

        // Enter with Spacebar, exit on focus loss.
        val _ = target.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = after.requestFocus()
        composeRule.waitForIdle()
        val _ = target.assertIsNotFocused()
        assertFalse(lastCaptureState)
        assertEquals(3, exitCalls)
    }

    @Test
    fun backExitsCaptureBeforeDismissingAccessibleModalOverlayHost() {
        var modalDismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AccessibleModalOverlayHost(
                    paneTitle = "Capture Test Modal",
                    onDismiss = { modalDismissCount++ },
                    canDismiss = true,
                ) { _, _ ->
                    Box(
                        modifier = Modifier
                            .testTag("modal_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("modal_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(captured)

        // First Back exits capture mode without dismissing the modal.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, modalDismissCount)

        // Second Back (now in navigation mode) dismisses the modal overlay.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, modalDismissCount)
    }

    @Test
    fun shouldDismissOverlayOnKeyEventAcceptsBackAndEscapeAndHonorsCanDismiss() {
        assertTrue(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyDown, canDismiss = true))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyDown, canDismiss = false))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyUp, canDismiss = true))
        assertTrue(shouldDismissOverlayOnKeyEvent(Key.Escape, KeyEventType.KeyDown, canDismiss = true))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Escape, KeyEventType.KeyDown, canDismiss = false))

        var closed = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .testTag("transcript_search_host")
                        .size(64.dp)
                        .transcriptSearchKeyShortcuts(
                            isOpen = true,
                            onOpen = {},
                            onClose = { closed++ },
                        )
                        .focusable(),
                )
            }
        }
        val host = composeRule.onNodeWithTag("transcript_search_host")
        val _ = host.requestFocus()
        composeRule.waitForIdle()
        val _ = host.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun virtualTouchJoystickCapturesOnCenterDrivesMovementAndResetsNeutralOnBack() {
        val states = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.size(320.dp, 533.dp)) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = { states += it },
                        modifier = Modifier.testTag("test_joystick"),
                    )
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("next_control"),
                    ) { Text("Next") }
                }
            }
        }

        val joystick = composeRule.onNodeWithTag("test_joystick")
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()

        // In navigation mode, DirectionDown moves focus rather than driving the joystick.
        val _ = joystick.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("next_control").assertIsFocused()

        // Refocus and enter capture mode with DirectionCenter.
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = joystick.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        // Press DirectionUp in capture mode -> forwardDir == 1, active == true.
        val _ = joystick.performKeyInput { keyDown(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertTrue(states.any { it.active && it.forwardDir == 1 })

        // Back exits capture mode and resets to neutral.
        val _ = joystick.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = joystick.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(TouchJoystickState.NEUTRAL, states.last())
    }

    @Test
    fun radialPieMenuActivatesOnDirectionCenterAndDismissesOnBackAndEscape() {
        val selected = mutableListOf<RadialPieAction>()
        var dismissCount = 0
        val slices = listOf(
            RadialPieSliceState(
                action = RadialPieAction.INSPECT,
                label = "Inspect",
                enabled = true,
            ),
            RadialPieSliceState(
                action = RadialPieAction.TOUCH,
                label = "Touch",
                enabled = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(320.dp, 533.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Crate",
                        anchorXPx = null,
                        anchorYPx = null,
                        slices = slices,
                        onSelectAction = { selected += it },
                        onMoreActions = {},
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }

        val pieOverlay = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = pieOverlay.assertIsDisplayed()
        val _ = pieOverlay.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.INSPECT), selected)

        val _ = pieOverlay.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)

        val _ = pieOverlay.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
    }

    @Test
    fun adaptiveCompactNavBarAndFocusableHorizontalStripScrollOffscreenFocusedItemIntoView() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.width(240.dp)) {
                    AdaptiveCompactNavBar(
                        modifier = Modifier.testTag("test_compact_nav_bar"),
                        forceScroll = true,
                    ) {
                        for (i in 0..7) {
                            Box(Modifier.adaptiveItemModifier(selected = i == 0)) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier
                                        .width(96.dp)
                                        .testTag("nav_item_$i"),
                                ) {
                                    Text("Tab $i")
                                }
                            }
                        }
                    }

                    val stripScroll = rememberScrollState()
                    FocusableHorizontalStrip(
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("test_focus_strip"),
                        scrollState = stripScroll,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (i in 0..7) {
                            Row(Modifier.stripFocusableItem()) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier
                                        .width(96.dp)
                                        .testTag("strip_item_$i"),
                                ) {
                                    Text("Chip $i")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Request focus on the far-right descendant inside AdaptiveCompactNavBar -> hasFocus brings it into view.
        val lastNavItem = composeRule.onNodeWithTag("nav_item_7")
        val _ = lastNavItem.requestFocus()
        composeRule.waitForIdle()
        val _ = lastNavItem.assertIsDisplayed()

        // Request focus on the far-right descendant inside FocusableHorizontalStrip -> hasFocus brings it into view.
        val lastStripItem = composeRule.onNodeWithTag("strip_item_7")
        val _ = lastStripItem.requestFocus()
        composeRule.waitForIdle()
        val _ = lastStripItem.assertIsDisplayed()
    }
}
