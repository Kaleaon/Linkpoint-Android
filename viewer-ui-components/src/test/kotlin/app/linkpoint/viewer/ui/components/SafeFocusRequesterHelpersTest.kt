package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Unit and Compose Robolectric regression tests for shared safe [FocusRequester] helpers and
 * detached/disabled focus transitions in [ThemedLabeledSlider], [Modifier.movableFocusPreserving],
 * and [DesktopWindowGeometryPopover].
 */
@RunWith(RobolectricTestRunner::class)
class SafeFocusRequesterHelpersTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun unattachedFocusRequesterSafeHelpersReturnFalseWithoutThrowing() {
        val unattached = FocusRequester()
        assertFalse(unattached.requestFocusSafely())
        assertFalse(unattached.restoreFocusedChildSafely())
        assertFalse(unattached.saveFocusedChildSafely())
    }

    @Test
    fun requestFocusSafelyFocusesAttachedTargetAndReturnsFalseWhenDetached() {
        var attached by mutableStateOf(true)
        val requester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (attached) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .focusRequester(requester)
                            .focusable()
                            .testTag("safe_focus_target"),
                    )
                }
            }
        }

        var granted = false
        composeRule.runOnIdle {
            granted = requester.requestFocusSafely()
        }
        composeRule.waitForIdle()
        assertTrue(granted)
        val _ = composeRule.onNodeWithTag("safe_focus_target").assertIsFocused()

        composeRule.runOnIdle {
            attached = false
        }
        composeRule.waitForIdle()

        var grantedDetached = true
        composeRule.runOnIdle {
            grantedDetached = requester.requestFocusSafely()
        }
        assertFalse(grantedDetached)
    }

    @Test
    fun precisionSliderDisablingWhileEditingDoesNotThrowOnFocusRequest() {
        var sliderValue by mutableFloatStateOf(0.5f)
        var sliderEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedLabeledSlider(
                    label = "Height",
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    enabled = sliderEnabled,
                    numericInputConfig = SliderNumericInputConfig(
                        mode = SliderNumericInputMode.INTEGER_0_TO_100,
                        onNumericCommit = { sliderValue = it },
                    ),
                    valueChipTestTag = "precision_slider_chip",
                    numericFieldTestTag = "precision_slider_field",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("precision_slider_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("precision_slider_field").assertIsDisplayed()

        // Disabling the slider removes the inline numeric field from composition while editing is true.
        composeRule.runOnIdle {
            sliderEnabled = false
        }
        composeRule.waitForIdle()

        // Re-enabling cleanly restores the value chip and allows entering inline edit mode again.
        composeRule.runOnIdle {
            sliderEnabled = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("precision_slider_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("precision_slider_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("precision_slider_field").assertIsDisplayed()
    }

    @Test
    fun movableFocusPreservingHandlesDetachedTransitionWithoutThrowing() {
        var transitionKey by mutableStateOf("compact")
        var attached by mutableStateOf(true)
        var deferRestore by mutableStateOf(false)
        lateinit var controllerRef: MovableFocusController

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val controller = remember { MovableFocusController("compact") }
                controllerRef = controller
                controller.onTransitionKey(transitionKey)
                if (attached) {
                    Column(
                        modifier = Modifier.movableFocusPreserving(
                            controller = controller,
                            deferRestore = deferRestore,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .focusable()
                                .testTag("movable_child"),
                        )
                    }
                }
            }
        }

        // Simulate focus held on container, then detach and trigger transitionKey change so
        // saveFocusedChildSafely / restoreFocusedChildSafely / requestFocusSafely run safely.
        composeRule.runOnIdle {
            controllerRef.hasFocus = true
            attached = false
            transitionKey = "wide"
        }
        composeRule.waitForIdle()

        // Trigger a detached controller transition directly as well.
        val detachedController = MovableFocusController("initial").apply {
            hasFocus = true
        }
        detachedController.onTransitionKey("next")
        assertTrue(detachedController.restoreFocusPending)

        // Re-attach with pending restore; must complete without throwing.
        composeRule.runOnIdle {
            deferRestore = false
            attached = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("movable_child").assertIsDisplayed()
    }

    @Test
    fun desktopWindowGeometryPopoverRapidPanelSwitchAndDismissDoesNotThrow() {
        var open by mutableStateOf(true)
        var panelId by mutableStateOf("inventory")
        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 60, widthDp = 420, heightDp = 360))
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp)) {
                    Text("Anchor")
                    if (open) {
                        DesktopWindowGeometryPopover(
                            panelId = panelId,
                            windowTitle = "Inventory",
                            rect = rect,
                            viewport = viewport,
                            onFocus = {},
                            onRectChange = { rect = it },
                            onReset = {},
                            onDismiss = { open = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_inventory").assertIsDisplayed()

        // Switch panelId and dismiss across rapid recompositions.
        composeRule.runOnIdle {
            panelId = "chat"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_chat").assertIsDisplayed()

        composeRule.runOnIdle {
            open = false
        }
        composeRule.waitForIdle()
    }
}
