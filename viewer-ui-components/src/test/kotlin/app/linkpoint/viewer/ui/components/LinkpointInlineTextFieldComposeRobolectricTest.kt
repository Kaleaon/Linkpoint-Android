package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class LinkpointInlineTextFieldComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun keyEvent(
        action: Int,
        keyCode: Int,
        repeatCount: Int = 0,
        metaState: Int = 0,
    ): KeyEvent = KeyEvent(
        AndroidKeyEvent(0L, 0L, action, keyCode, repeatCount, metaState),
    )

    @Test
    fun readOnlyFocusLeavesWorldTextInputUnfocusedWhileEditableFocusAcquiresLease() {
        val worldInput = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }

        var editableText by mutableStateOf("hello")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        LinkpointInlineTextField(
                            value = "read-only value",
                            onValueChange = {},
                            fieldLabel = "Read-only field",
                            readOnly = true,
                            inputModifier = Modifier.testTag("readonly_inline_input"),
                        )
                        LinkpointInlineTextField(
                            value = editableText,
                            onValueChange = { editableText = it },
                            fieldLabel = "Editable field",
                            readOnly = false,
                            inputModifier = Modifier.testTag("editable_inline_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)

        // Focusing the read-only field must NOT acquire the 3D world text-input focus lease.
        val readOnlyInput = composeRule.onNodeWithTag("readonly_inline_input")
        val _ = readOnlyInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = readOnlyInput.assertIsFocused()
        assertFalse(
            "Read-only LinkpointInlineTextField must not lock out 3D world keyboard movement",
            worldInput.textInputFocused,
        )
        assertEquals(0, worldInput.activeTextInputFocusCount)
        assertTrue(worldInput.dispatchKeyDirect(AndroidKeyEvent.KEYCODE_W, down = true))
        worldInput.clearHeld()

        // Focusing the editable field must still acquire the world text-input focus lease.
        val editableInput = composeRule.onNodeWithTag("editable_inline_input")
        val _ = editableInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = editableInput.assertIsFocused()
        assertTrue(worldInput.textInputFocused)
        assertEquals(1, worldInput.activeTextInputFocusCount)
        assertFalse(worldInput.dispatchKeyDirect(AndroidKeyEvent.KEYCODE_W, down = true))
    }

    @Test
    fun singleLineEnterSubmitsOnceConsumesRepeatsAndKeyUpAndPassesThroughModifiedEnter() {
        var submissions = 0
        var text by mutableStateOf("command")
        val parentBubbledEvents = mutableListOf<Pair<Int, Int>>()
        val innerPreviewEvents = mutableListOf<Pair<Int, Int>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier.onKeyEvent { event ->
                        parentBubbledEvents += event.nativeKeyEvent.action to event.nativeKeyEvent.keyCode
                        false
                    },
                ) {
                    LinkpointInlineTextField(
                        value = text,
                        onValueChange = { text = it },
                        fieldLabel = "Command query",
                        singleLine = true,
                        onSubmit = { submissions++ },
                        inputModifier = Modifier
                            .testTag("single_line_inline_input")
                            .onPreviewKeyEvent { event ->
                                innerPreviewEvents += event.nativeKeyEvent.action to event.nativeKeyEvent.keyCode
                                false
                            },
                    )
                }
            }
        }

        val input = composeRule.onNodeWithTag("single_line_inline_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        // Initial unmodified Enter submits once and is consumed.
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)

        // Held Enter repeats are consumed without re-submitting.
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 1),
            ),
        )
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 3),
            ),
        )
        assertEquals(1, submissions)

        // Matching Enter KeyUp is consumed without submitting or bubbling.
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)

        // Initial unmodified NumPadEnter submits once; repeat and KeyUp are consumed without re-submitting.
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 0),
            ),
        )
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 1),
            ),
        )
        assertTrue(
            input.performKeyPress(
                keyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(2, submissions)
        assertTrue(
            "Consumed unmodified Enter events must not reach inner preview or parent key handlers",
            innerPreviewEvents.isEmpty() && parentBubbledEvents.isEmpty(),
        )

        // Modified Enter combinations (Shift, Ctrl, Alt) must pass through LinkpointInlineTextField's
        // onPreviewKeyEvent (reaching innerPreviewEvents) so default editing or global shortcuts run.
        for (metaState in listOf(
            AndroidKeyEvent.META_SHIFT_ON,
            AndroidKeyEvent.META_CTRL_ON,
            AndroidKeyEvent.META_ALT_ON,
        )) {
            val _ = input.performKeyPress(
                keyEvent(
                    action = AndroidKeyEvent.ACTION_DOWN,
                    keyCode = AndroidKeyEvent.KEYCODE_ENTER,
                    repeatCount = 0,
                    metaState = metaState,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "Shift+Enter, Ctrl+Enter, and Alt+Enter must all pass through onPreviewKeyEvent",
            3,
            innerPreviewEvents.size,
        )
    }

    @Test
    fun multilineEnterPassesThroughWithoutSubmitting() {
        var submissions = 0
        var text by mutableStateOf("line 1")
        val innerPreviewEvents = mutableListOf<Pair<Int, Int>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LinkpointInlineTextField(
                    value = text,
                    onValueChange = { text = it },
                    fieldLabel = "Multiline notes",
                    singleLine = false,
                    onSubmit = { submissions++ },
                    inputModifier = Modifier
                        .testTag("multiline_inline_input")
                        .onPreviewKeyEvent { event ->
                            innerPreviewEvents += event.nativeKeyEvent.action to event.nativeKeyEvent.keyCode
                            false
                        },
                )
            }
        }

        val input = composeRule.onNodeWithTag("multiline_inline_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        val _ = input.performKeyPress(
            keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
        )
        val _ = input.performKeyPress(
            keyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
        )
        composeRule.waitForIdle()

        assertEquals(0, submissions)
        assertEquals(
            listOf(
                AndroidKeyEvent.ACTION_DOWN to AndroidKeyEvent.KEYCODE_ENTER,
                AndroidKeyEvent.ACTION_UP to AndroidKeyEvent.KEYCODE_ENTER,
            ),
            innerPreviewEvents,
        )
    }

    @Test
    fun desktopInlineChatInputDisabledOfflineBlocksSubmitAndAudioAndPreservesDraft() {
        val sounds = mutableListOf<UiInteractionSound>()
        var submissions = 0
        var viewportFocusReturns = 0
        var inputFocused = false
        var enabled by mutableStateOf(false)
        var draft by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    DesktopInlineChatInput(
                        value = draft,
                        onValueChange = { draft = it },
                        onSubmit = { submissions++ },
                        minWidth = 180.dp,
                        maxWidth = 320.dp,
                        height = 48.dp,
                        enabled = enabled,
                        onFocusChanged = { inputFocused = it },
                        onReturnFocusToViewport = { viewportFocusReturns++ },
                        submitSound = UiInteractionSound.BUTTON_TAP,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        val _ = input.assertIsNotEnabled()
        val _ = sayButton.assertIsNotEnabled()
        val _ = composeRule.onNodeWithText("Offline — reconnect to send.", useUnmergedTree = true).assertIsDisplayed()

        val _ = sayButton.performClick()
        val _ = input.performKeyPress(
            keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Offline submit attempts must not play submitSound", sounds.isEmpty())

        // Connect, enter a draft while focused, then disconnect: draft stays intact and Escape recovers focus.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        val _ = input.assertIsEnabled()
        val _ = sayButton.assertIsEnabled()
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        input.performTextInput("Unsent draft")
        composeRule.waitForIdle()
        assertEquals("Unsent draft", draft)

        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        val _ = input.assertIsNotEnabled()
        assertFalse("Disabling Quick Chat input must release focus", inputFocused)
        val _ = sayButton.assertIsNotEnabled()
        assertEquals("Unsent draft", draft)
        assertEquals(
            "Disabling a focused Quick Chat input must return focus to the viewport",
            1,
            viewportFocusReturns,
        )

        val _ = sayButton.performClick()
        val _ = input.performKeyPress(
            keyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Disconnected submit attempts must not play submitSound", sounds.isEmpty())

        // Reconnect: preserved draft submits normally with audio feedback.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
    }
}
