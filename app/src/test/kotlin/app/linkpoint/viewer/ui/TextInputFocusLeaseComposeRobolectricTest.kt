package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedTextField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TextInputFocusLeaseComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun focusTransfersAcrossDesktopInlineChatComposerAndModalKeepMovementSuppressedUntilUnmount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        var inlineDraft by mutableStateOf("")
        var composerDraft by mutableStateOf("")
        var modalDraft by mutableStateOf("")
        var showFields by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showFields) {
                        Column {
                            DesktopInlineChatInput(
                                value = inlineDraft,
                                onValueChange = { inlineDraft = it },
                                onSubmit = {},
                                minWidth = 120.dp,
                                maxWidth = 280.dp,
                                height = 36.dp,
                            )
                            Composer(
                                host = host,
                                text = composerDraft,
                                onText = { composerDraft = it },
                                hint = "Say something",
                                onSend = {},
                            )
                            ThemedTextField(
                                value = modalDraft,
                                onValueChange = { modalDraft = it },
                                modifier = Modifier.testTag("modal_themed_text_input"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // 1. Focus DesktopInlineChatInput -> movement keys suppressed, typing works.
        val inlineInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = inlineInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = inlineInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_SPACE, down = true))
        inlineInput.performTextInput("wasd")
        composeRule.waitForIdle()
        val _ = inlineInput.assertTextContains("wasd", substring = true)

        // 2. Transfer focus to Chat Composer -> textInputFocused stays true, no movement leak.
        val composerInput = composeRule.onNodeWithTag("chat_composer_input")
        val _ = composerInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composerInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
        composerInput.performTextInput("ec")
        composeRule.waitForIdle()
        val _ = composerInput.assertTextContains("ec", substring = true)

        // 3. Transfer focus to modal ThemedTextField -> textInputFocused stays true.
        val modalInput = composeRule.onNodeWithTag("modal_themed_text_input")
        val _ = modalInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = modalInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_C, down = true))

        // 4. Unmounting the focused tree releases the final lease immediately and restores WASD routing.
        composeRule.runOnUiThread { showFields = false }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(host.worldInput.axes.value.moveForward > 0.5f)
        host.worldInput.clearHeld()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun escapeInDesktopInlineChatInputReleasesFocusLeaseAndRestoresMovement() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        var inlineDraft by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        Box(Modifier.size(48.dp).focusable().testTag("viewport_focus_anchor"))
                        DesktopInlineChatInput(
                            value = inlineDraft,
                            onValueChange = { inlineDraft = it },
                            onSubmit = {},
                            minWidth = 120.dp,
                            maxWidth = 280.dp,
                            height = 36.dp,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inlineInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = inlineInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = inlineInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))

        val _ = inlineInput.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = inlineInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(host.worldInput.axes.value.moveForward > 0.5f)
        host.worldInput.clearHeld()
    }

    @Test
    fun unmountingFocusedModalTextFieldReleasesLeaseImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        var modalDraft by mutableStateOf("")
        var showModal by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showModal) {
                        ThemedTextField(
                            value = modalDraft,
                            onValueChange = { modalDraft = it },
                            modifier = Modifier.testTag("standalone_modal_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val modalInput = composeRule.onNodeWithTag("standalone_modal_input")
        val _ = modalInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = modalInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))

        composeRule.runOnUiThread { showModal = false }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(host.worldInput.axes.value.moveForward > 0.5f)
        host.worldInput.clearHeld()
    }

    @Test
    fun disposingSecondaryPanelWhileTypingDoesNotClearActiveFocusLease() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        var composerDraft by mutableStateOf("")
        var secondaryDraft by mutableStateOf("")
        var showSecondaryPanel by mutableStateOf(true)
        var showComposer by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        if (showComposer) {
                            Composer(
                                host = host,
                                text = composerDraft,
                                onText = { composerDraft = it },
                                hint = "Local chat",
                                onSend = {},
                            )
                        }
                        if (showSecondaryPanel) {
                            ThemedTextField(
                                value = secondaryDraft,
                                onValueChange = { secondaryDraft = it },
                                modifier = Modifier.testTag("secondary_panel_input"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val composerInput = composeRule.onNodeWithTag("chat_composer_input")
        val _ = composerInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composerInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)

        // Closing the secondary panel must not clear the active composer's focus lease.
        composeRule.runOnUiThread { showSecondaryPanel = false }
        composeRule.waitForIdle()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        composerInput.performTextInput("hello")
        composeRule.waitForIdle()
        val _ = composerInput.assertTextContains("hello", substring = true)

        // Disposing the focused composer finally releases the last lease.
        composeRule.runOnUiThread { showComposer = false }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        host.worldInput.clearHeld()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun escapeInDesktopInlineChatInputClearsFocusAndRestoresShortcutsAndMovement() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        var inlineDraft by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .focusable()
                                .testTag("world_viewport_focus_host"),
                        )
                        DesktopInlineChatInput(
                            value = inlineDraft,
                            onValueChange = { inlineDraft = it },
                            onSubmit = {},
                            minWidth = 120.dp,
                            maxWidth = 280.dp,
                            height = 36.dp,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inlineInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = inlineInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = inlineInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.I,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = host.worldInput.textInputFocused,
                hasOpenModal = false,
            ),
        )

        // Pressing Escape clears focus, releases the textInputFocused lease, and restores Ctrl+I and WASD.
        val _ = inlineInput.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = inlineInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
        assertEquals(
            DesktopMenuAction.ToggleFloater("inventory"),
            resolveDesktopShortcutAction(
                key = Key.I,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = host.worldInput.textInputFocused,
                hasOpenModal = false,
            ),
        )
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(host.worldInput.axes.value.moveForward > 0.5f)
        host.worldInput.clearHeld()
    }
}
