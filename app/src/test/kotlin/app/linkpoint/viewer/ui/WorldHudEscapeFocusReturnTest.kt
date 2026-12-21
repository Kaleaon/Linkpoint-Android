package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.viewinterop.AndroidView
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class WorldHudEscapeFocusReturnTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `shouldClearStandardHudFocusOnEscape returns true only when standard HUD is active and unobstructed`() {
        assertTrue(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = false,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = true,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = true,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = true,
            ),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `standard HUD chip focus drops viewport focus and unmodified Escape restores WASD movement`() {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        var composeHudFocused by mutableStateOf(false)
        var surfaceHasViewFocus by mutableStateOf(true)
        var chipActivations = 0
        var clearFocusCalls = 0
        var viewportView: View? = null

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            val viewportHoldsFocus = resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = composeHudFocused,
                surfaceHasViewFocus = surfaceHasViewFocus,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            )
            LaunchedEffect(viewportHoldsFocus) {
                input.viewportFocused = viewportHoldsFocus
            }
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { ctx ->
                            View(ctx).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                viewportView = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .worldHudFocusAndEscape(
                                onFocusChanged = { hasFocus ->
                                    composeHudFocused = hasFocus
                                    if (!hasFocus) {
                                        surfaceHasViewFocus = true
                                    }
                                },
                                canClearFocusOnEscape = {
                                    shouldClearStandardHudFocusOnEscape(
                                        isActive = true,
                                        isInPip = false,
                                        theaterCockpitActive = false,
                                        composeHudFocused = composeHudFocused,
                                        anyOverlayOpen = false,
                                        textInputFocused = false,
                                        imeVisible = false,
                                    )
                                },
                                onClearFocusOnEscape = {
                                    clearFocusCalls++
                                    focusManager.clearFocus()
                                    composeHudFocused = false
                                    surfaceHasViewFocus = true
                                    viewportView?.requestFocus()
                                },
                            ),
                    ) {
                        Button(
                            onClick = { chipActivations++ },
                            modifier = Modifier.testTag("standard_hud_chip"),
                        ) {
                            Text("Fly")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Standard HUD should start unfocused", composeHudFocused)
        assertTrue("Viewport should start focused for hardware WASD", input.viewportFocused)

        // Focusing a Standard HUD chip sets composeHudFocused=true and drops viewportFocused so Space/Enter activate it.
        val hudChip = composeRule.onNodeWithTag("standard_hud_chip")
        val _ = hudChip.requestFocus()
        composeRule.waitForIdle()
        val _ = hudChip.assertIsFocused()
        assertTrue("Focusing HUD chip must set composeHudFocused=true", composeHudFocused)
        assertFalse("Focusing HUD chip must drop WorldInput.viewportFocused", input.viewportFocused)
        assertFalse(
            "WorldInput.onKeyEvent must pass Space to Compose on focused HUD chip",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)),
        )
        assertFalse(
            "WorldInput.onKeyEvent must pass Enter to Compose on focused HUD chip",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)),
        )
        assertFalse(
            "WorldInput.onKeyEvent must block W movement while HUD chip is focused",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )

        val _ = hudChip.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertEquals("Space must activate focused HUD chip", 1, chipActivations)

        val _ = hudChip.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals("Enter must activate focused HUD chip", 2, chipActivations)

        // Modified Escape chords must be ignored.
        val _ = hudChip.performKeyInput {
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Shift+Escape must not clear composeHudFocused", composeHudFocused)
        assertFalse("Shift+Escape must not restore WorldInput.viewportFocused", input.viewportFocused)

        val _ = hudChip.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Ctrl+Escape must not clear composeHudFocused", composeHudFocused)

        val _ = hudChip.performKeyInput {
            withKeyDown(Key.AltLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Alt+Escape must not clear composeHudFocused", composeHudFocused)
        assertEquals("Modified Escape chords must not trigger clearFocus", 0, clearFocusCalls)

        // Unmodified Escape clears Compose focus and restores hardware WASD movement.
        val _ = hudChip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("Unmodified Escape must invoke clearFocus once", 1, clearFocusCalls)
        val _ = hudChip.assertIsNotFocused()
        assertTrue("Viewport surface view must receive focus after Escape", viewportView?.hasFocus() == true)
        assertFalse("Unmodified Escape must clear composeHudFocused", composeHudFocused)
        assertTrue("Unmodified Escape must restore WorldInput.viewportFocused", input.viewportFocused)
        assertTrue(
            "Hardware W key must resume through WorldInput after Escape",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )
        assertTrue("Hardware W key must drive forward axis after Escape", input.axes.value.moveForward > 0.5f)
        val _ = input.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_W))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `standard HUD Escape respects overlay, text input, IME, PiP, inactive, and child-consumed guards`() {
        var isActive by mutableStateOf(true)
        var isInPip by mutableStateOf(false)
        var anyOverlayOpen by mutableStateOf(false)
        var textInputFocused by mutableStateOf(false)
        var imeVisible by mutableStateOf(false)
        var childConsumesEscape by mutableStateOf(false)
        var childEscapeCount = 0
        var clearFocusCalls = 0
        var composeHudFocused by mutableStateOf(false)

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            MaterialTheme {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .worldHudFocusAndEscape(
                            onFocusChanged = { composeHudFocused = it },
                            canClearFocusOnEscape = {
                                shouldClearStandardHudFocusOnEscape(
                                    isActive = isActive,
                                    isInPip = isInPip,
                                    theaterCockpitActive = false,
                                    composeHudFocused = composeHudFocused,
                                    anyOverlayOpen = anyOverlayOpen,
                                    textInputFocused = textInputFocused,
                                    imeVisible = imeVisible,
                                )
                            },
                            onClearFocusOnEscape = {
                                clearFocusCalls++
                                focusManager.clearFocus()
                                composeHudFocused = false
                            },
                        ),
                ) {
                    Button(
                        onClick = {},
                        modifier = Modifier
                            .testTag("guarded_hud_chip")
                            .onKeyEvent { event ->
                                if (childConsumesEscape &&
                                    event.type == KeyEventType.KeyDown &&
                                    event.key == Key.Escape
                                ) {
                                    childEscapeCount++
                                    true
                                } else {
                                    false
                                }
                            },
                    ) {
                        Text("Guarded")
                    }
                }
            }
        }

        val chip = composeRule.onNodeWithTag("guarded_hud_chip")
        val _ = chip.requestFocus()
        composeRule.waitForIdle()
        assertTrue(composeHudFocused)

        // Child control consuming Escape in bubble-up order prevents HUD container from clearing focus.
        childConsumesEscape = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("Child must receive Escape first", 1, childEscapeCount)
        assertEquals("Container must not clear focus when child consumes Escape", 0, clearFocusCalls)
        assertTrue(composeHudFocused)
        childConsumesEscape = false

        // Guarded states must prevent Escape from clearing focus.
        anyOverlayOpen = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        anyOverlayOpen = false

        textInputFocused = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        textInputFocused = false

        imeVisible = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        imeVisible = false

        isInPip = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        isInPip = false

        isActive = false
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        isActive = true

        // Once all guards are clear, Escape clears focus.
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, clearFocusCalls)
        assertFalse(composeHudFocused)
    }
}
