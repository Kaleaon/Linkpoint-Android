package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.DpadCaptureCoordinator
import app.linkpoint.viewer.ui.components.LocalDpadCaptureCoordinator
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class HardwareInputUiAudioComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun keyDown(keyCode: Int): KeyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, keyCode))

    private fun keyUp(keyCode: Int): KeyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_UP, keyCode))

    @Test
    fun dpadCaptureEmitsToggleOnEntryAndToggleOffOnUserExitOnly() {
        val sounds = mutableListOf<UiInteractionSound>()
        val coordinator = DpadCaptureCoordinator()
        var captureEnabled by mutableStateOf(true)
        var visible by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { sounds += it },
                LocalDpadCaptureCoordinator provides coordinator,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (visible) {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .linkpointDpadCapture(
                                    captureEnabled = captureEnabled,
                                    onCapturedKeyEvent = { true },
                                )
                                .testTag("capture_surface"),
                        )
                    }
                }
            }
        }

        val surface = composeRule.onNodeWithTag("capture_surface")
        surface.requestFocus()
        composeRule.waitForIdle()

        // Enter via Enter -> TOGGLE_ON, exit via Escape -> TOGGLE_OFF
        surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ENTER))
        surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ENTER))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF), sounds)

        // Enter via D-pad Center -> TOGGLE_ON, exit via modal coordinator (Back/Escape) -> TOGGLE_OFF
        sounds.clear()
        surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_DPAD_CENTER))
        surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_DPAD_CENTER))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        composeRule.runOnIdle {
            assertTrue(coordinator.tryExitActiveCapture())
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF), sounds)

        // Programmatic disablement clears capture without emitting TOGGLE_OFF
        sounds.clear()
        surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_SPACE))
        surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_SPACE))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        captureEnabled = false
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        // Re-enable, enter capture, and dispose component -> no exit audio emitted
        captureEnabled = true
        composeRule.waitForIdle()
        sounds.clear()
        surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ENTER))
        surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ENTER))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        visible = false
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)
    }

    @Test
    fun blockKeypadDialogHardwareKeysEmitButtonTapOnlyWhenAccepted() {
        val sounds = mutableListOf<UiInteractionSound>()
        var confirmedValue: Int? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Amount",
                        minValue = 10,
                        maxValue = 500,
                        allowDecimal = false,
                        onConfirm = { confirmedValue = it },
                        onDismiss = {},
                    )
                }
            }
        }

        val focusTarget = composeRule.onNodeWithTag("block_keypad_cancel")
        focusTarget.requestFocus()
        composeRule.waitForIdle()
        sounds.clear()

        // Invalid confirm (empty draft) and disabled decimal stay silent
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ENTER))
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_PERIOD))
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), sounds)

        // Accepted digits, backspace, and valid confirm each emit BUTTON_TAP
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_1))
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_2))
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_DEL))
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_5))
        focusTarget.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ENTER))
        composeRule.waitForIdle()

        assertEquals(15, confirmedValue)
        assertEquals(List(5) { UiInteractionSound.BUTTON_TAP }, sounds)
    }

    @Test
    fun dpadCaptureRightSoftKeyExitEmitsSingleToggleOffWithoutExtraButtonTap() {
        val sounds = mutableListOf<UiInteractionSound>()
        val softKeyHost = SoftKeyHost()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { sounds += it },
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RegisterSoftKeys(
                        right = SoftKeyAction("Close") {},
                    )
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .linkpointDpadCapture(
                                onCapturedKeyEvent = { true },
                            )
                            .testTag("capture_softkey_audio_surface"),
                    )
                }
            }
        }

        val surface = composeRule.onNodeWithTag("capture_softkey_audio_surface")
        val _ = surface.requestFocus()
        composeRule.waitForIdle()

        // Enter capture -> TOGGLE_ON
        val _ = surface.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_DPAD_CENTER))
        val _ = surface.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_DPAD_CENTER))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        // Exit capture via KEYCODE_SOFT_RIGHT -> single TOGGLE_OFF, no duplicate BUTTON_TAP
        sounds.clear()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(AndroidKeyEvent.KEYCODE_SOFT_RIGHT, AndroidKeyEvent.ACTION_DOWN))
            assertTrue(softKeyHost.dispatchKeyEvent(AndroidKeyEvent.KEYCODE_SOFT_RIGHT, AndroidKeyEvent.ACTION_UP))
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), sounds)
    }
}
