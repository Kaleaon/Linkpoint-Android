package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlockKeypadHardwareModeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val activeKeypadState = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun generalizedLindexKeypadInKeypadModeFits320x533Renders2x2PresetsHandlesHardwareKeysAndSoftKeys() {
        val softKeyHost = SoftKeyHost()
        var confirmedAmount: Int? = null
        var dismissedCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides activeKeypadState,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Buy L$",
                        subtitle = "Custom amount",
                        unit = "L$",
                        unitPosition = BlockKeypadUnitPosition.PREFIX,
                        minValue = 1,
                        maxValue = null,
                        presets = listOf(500, 1000, 2500, 5000),
                        confirmLabel = "Open LindeX",
                        presetPrefix = "+",
                        onConfirm = { confirmedAmount = it },
                        onDismiss = { dismissedCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Digit matrix collapsed by default in keypad mode; hint and toggle are shown
        composeRule.onNodeWithTag("block_keypad_digit_7").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_hardware_hint").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_toggle_matrix")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        // All four LindeX presets render in a 2x2 grid with >= 48dp targets and ample width
        val preset500 = composeRule.onNodeWithTag("block_keypad_preset_500")
            .assertIsDisplayed()
            .assertTextContains("+500")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val preset1000 = composeRule.onNodeWithTag("block_keypad_preset_1000")
            .assertIsDisplayed()
            .assertTextContains("+1000")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val preset2500 = composeRule.onNodeWithTag("block_keypad_preset_2500")
            .assertIsDisplayed()
            .assertTextContains("+2500")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val preset5000 = composeRule.onNodeWithTag("block_keypad_preset_5000")
            .assertIsDisplayed()
            .assertTextContains("+5000")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        val b500 = preset500.getUnclippedBoundsInRoot()
        val b1000 = preset1000.getUnclippedBoundsInRoot()
        val b2500 = preset2500.getUnclippedBoundsInRoot()
        val b5000 = preset5000.getUnclippedBoundsInRoot()
        assertEquals("Row 1 presets should share top coordinate", b500.top.value, b1000.top.value, 1f)
        assertEquals("Row 2 presets should share top coordinate", b2500.top.value, b5000.top.value, 1f)
        assertTrue(
            "Row 2 presets (${b2500.top}) must sit below row 1 presets (${b500.bottom})",
            b2500.top >= b500.bottom,
        )
        assertTrue(
            "2x2 preset buttons should be wide enough (>= 100dp) to avoid truncating +5000, was ${b5000.right - b5000.left}",
            (b5000.right - b5000.left) >= 100.dp,
        )

        // Verify all key dialog controls fit inside 533dp viewport without vertical overflow
        val dialogBounds = composeRule.onNodeWithTag("block_keypad_dialog").getUnclippedBoundsInRoot()
        val confirmBounds = composeRule.onNodeWithTag("block_keypad_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("block_keypad_toggle_matrix").getUnclippedBoundsInRoot()
        assertTrue(
            "Dialog height (${dialogBounds.bottom - dialogBounds.top}) must fit within 533.dp",
            (dialogBounds.bottom - dialogBounds.top) <= 533.dp,
        )
        assertTrue("Toggle button bottom (${toggleBounds.bottom}) must fit within 533.dp", toggleBounds.bottom <= 533.dp)
        assertTrue("Confirm button bottom (${confirmBounds.bottom}) must fit within 533.dp", confirmBounds.bottom <= 533.dp)

        // Verify soft-key slots are registered
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_left").assertTextContains("CLR")
        val _ = composeRule.onNodeWithTag("modal_soft_key_center").assertTextContains("Open LindeX")
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextContains("Cancel")

        // Physical digits, NumPad digits, Backspace, and Enter work without expanding the matrix
        val dialogNode = composeRule.onNodeWithTag("block_keypad_dialog")
        val _ = dialogNode.performKeyInput {
            pressKey(Key.Two)
            pressKey(Key.NumPad5)
            pressKey(Key.Zero)
            pressKey(Key.Nine)
            pressKey(Key.Backspace)
            pressKey(Key.NumPad0)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("2,500", substring = true)

        // Soft-key left clears the draft
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("—")

        // Type 1000 and confirm with physical Enter
        val _ = dialogNode.performKeyInput {
            pressKey(Key.One)
            pressKey(Key.Zero)
            pressKey(Key.Zero)
            pressKey(Key.Zero)
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()
        assertEquals(1000, confirmedAmount)

        // Toggle expands and hides the on-screen 3x4 digit matrix
        composeRule.onNodeWithTag("block_keypad_toggle_matrix").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_7")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("block_keypad_toggle_matrix").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_keypad_digit_7").assertDoesNotExist()

        // Escape still dismisses cleanly
        val _ = dialogNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissedCount)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun coordinateKeypadInKeypadModeFits320x533CyclesAxesViaSoftKeyAndConfirmsWithNumPadEnter() {
        val softKeyHost = SoftKeyHost()
        var confirmedSlurl: String? = null
        var dismissedCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides activeKeypadState,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        currentSlurl = "secondlife://Ahern",
                        defaultRegion = "Ahern",
                        onConfirmSlurl = { confirmedSlurl = it },
                        onDismiss = { dismissedCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Collapsed by default and fits within 533dp
        composeRule.onNodeWithTag("block_keypad_digit_5").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_hardware_hint").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_toggle_matrix").assertIsDisplayed()
        val dialogBounds = composeRule.onNodeWithTag("block_keypad_dialog").getUnclippedBoundsInRoot()
        val confirmBounds = composeRule.onNodeWithTag("block_keypad_confirm")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Coordinate dialog height (${dialogBounds.bottom - dialogBounds.top}) must fit within 533.dp",
            (dialogBounds.bottom - dialogBounds.top) <= 533.dp,
        )
        assertTrue("Confirm button bottom (${confirmBounds.bottom}) must fit within 533.dp", confirmBounds.bottom <= 533.dp)

        // Type X=64, cycle axis via soft-key left to Y, type Y=192, confirm with NumPadEnter
        val dialogNode = composeRule.onNodeWithTag("block_keypad_dialog")
        val _ = dialogNode.performKeyInput {
            pressKey(Key.Six)
            pressKey(Key.Four)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_axis_x").assertTextContains("64", substring = true)

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()

        val _ = dialogNode.performKeyInput {
            pressKey(Key.NumPad1)
            pressKey(Key.NumPad9)
            pressKey(Key.NumPad2)
            pressKey(Key.NumPadEnter)
        }
        composeRule.waitForIdle()
        assertEquals("secondlife://Ahern/64/192", confirmedSlurl)

        // Soft-key right dismisses cleanly
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        assertEquals(1, dismissedCount)
    }

    @Test
    fun decimalKeyExposesDecimalPointContentDescriptionAndHardwarePeriodAppendsDecimal() {
        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides KeypadModeState.INACTIVE) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Amount",
                        allowDecimal = true,
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Touch-only phone keeps on-screen digit matrix expanded and hides hardware hint/toggle
        composeRule.onNodeWithTag("block_keypad_hardware_hint").assertDoesNotExist()
        composeRule.onNodeWithTag("block_keypad_toggle_matrix").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_1").assertIsDisplayed()

        // Decimal key exposes "Decimal point" contentDescription instead of "Clear value"
        val decimalNode = composeRule.onNodeWithTag("block_keypad_decimal").assertIsDisplayed()
        val _ = decimalNode.assert(
            SemanticsMatcher("contentDescription is Decimal point") { node ->
                val descriptions = node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }
                descriptions?.any { it == "Decimal point" } == true &&
                    descriptions.none { it == "Clear value" }
            },
        )

        // Hardware digits + Period append decimal point
        val _ = composeRule.onNodeWithTag("block_keypad_dialog").performKeyInput {
            pressKey(Key.One)
            pressKey(Key.Two)
            pressKey(Key.Period)
            pressKey(Key.Five)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("12.5")
    }

    @Test
    fun hardwarePeriodIgnoredWhenAllowDecimalIsFalse() {
        var confirmed: Int? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides activeKeypadState) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Integer Amount",
                        allowDecimal = false,
                        onConfirm = { confirmed = it },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("block_keypad_dialog").performKeyInput {
            pressKey(Key.Four)
            pressKey(Key.Period)
            pressKey(Key.NumPadDot)
            pressKey(Key.Two)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("42")
        assertFalse(confirmed != null)
    }
}
