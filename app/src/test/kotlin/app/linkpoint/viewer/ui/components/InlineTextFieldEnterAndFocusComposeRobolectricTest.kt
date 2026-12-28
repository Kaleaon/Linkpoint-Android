package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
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
class InlineTextFieldEnterAndFocusComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun composeKeyEvent(
        action: Int,
        keyCode: Int,
        repeatCount: Int = 0,
        metaState: Int = 0,
    ): KeyEvent = KeyEvent(AndroidKeyEvent(0L, 0L, action, keyCode, repeatCount, metaState))

    @Test
    fun readOnlyFieldFocusLeavesWorldTextInputUnfocusedWhileEditableFieldAcquiresIt() {
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                    Column {
                        LinkpointInlineTextField(
                            value = "Read-only value",
                            onValueChange = {},
                            fieldLabel = "Read-only inline field",
                            readOnly = true,
                            inputModifier = Modifier.testTag("inline_readonly_input"),
                        )
                        LinkpointInlineTextField(
                            value = "Editable value",
                            onValueChange = {},
                            fieldLabel = "Editable inline field",
                            readOnly = false,
                            inputModifier = Modifier.testTag("inline_editable_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(worldInput.textInputFocused)

        val readOnlyNode = composeRule.onNodeWithTag("inline_readonly_input")
        val _ = readOnlyNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = readOnlyNode.assertIsFocused()
        assertFalse(
            "Focusing a read-only LinkpointInlineTextField must not set WorldInputController.textInputFocused",
            worldInput.textInputFocused,
        )

        val editableNode = composeRule.onNodeWithTag("inline_editable_input")
        val _ = editableNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = editableNode.assertIsFocused()
        assertTrue(
            "Focusing an editable LinkpointInlineTextField must set WorldInputController.textInputFocused",
            worldInput.textInputFocused,
        )

        val _ = readOnlyNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = readOnlyNode.assertIsFocused()
        assertFalse(
            "Moving focus back to a read-only LinkpointInlineTextField must release WorldInputController.textInputFocused",
            worldInput.textInputFocused,
        )
    }

    @Test
    fun singleLineUnmodifiedEnterSubmitsOnceAndConsumesRepeatsAndKeyUp() {
        var submitCount = 0
        var parentReceivedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("hello") }
                Box(
                    modifier = Modifier.onKeyEvent {
                        parentReceivedCount += 1
                        true
                    },
                ) {
                    LinkpointInlineTextField(
                        value = value,
                        onValueChange = { value = it },
                        fieldLabel = "Search",
                        singleLine = true,
                        onSubmit = { submitCount += 1 },
                        inputModifier = Modifier.testTag("inline_enter_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("inline_enter_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0)))
        assertEquals(1, submitCount)

        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 1)))
        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 2)))
        assertEquals("Held Enter repeats must not re-submit", 1, submitCount)

        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ENTER)))
        assertEquals("Matching Enter KeyUp must be consumed without re-submitting", 1, submitCount)

        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 0)))
        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 1)))
        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER)))
        assertEquals(2, submitCount)
        assertEquals("Consumed Enter events must not leak to parent container", 0, parentReceivedCount)
    }

    @Test
    fun modifiedEnterOnSingleLineFieldPassesThroughWithoutSubmitting() {
        var submitCount = 0
        var parentReceivedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("hello") }
                Box(
                    modifier = Modifier.onKeyEvent {
                        parentReceivedCount += 1
                        true
                    },
                ) {
                    LinkpointInlineTextField(
                        value = value,
                        onValueChange = { value = it },
                        fieldLabel = "Search",
                        singleLine = true,
                        onSubmit = { submitCount += 1 },
                        inputModifier = Modifier.testTag("inline_modified_enter_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("inline_modified_enter_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        val modifierMasks = listOf(
            AndroidKeyEvent.META_SHIFT_ON,
            AndroidKeyEvent.META_CTRL_ON,
            AndroidKeyEvent.META_ALT_ON,
        )
        for (metaState in modifierMasks) {
            assertTrue(
                input.performKeyPress(
                    composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, metaState = metaState),
                ),
            )
            assertTrue(
                input.performKeyPress(
                    composeKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ENTER, metaState = metaState),
                ),
            )
        }
        assertEquals("Modified Enter must not trigger onSubmit", 0, submitCount)
        assertEquals(
            "All Shift/Ctrl/Alt Enter KeyDown and KeyUp events must pass through to parent",
            modifierMasks.size * 2,
            parentReceivedCount,
        )
    }

    @Test
    fun multilineFieldEnterPassesThroughWithoutSubmitting() {
        var submitCount = 0
        var parentKeyUpCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("line1") }
                Box(
                    modifier = Modifier.onKeyEvent { keyEvent ->
                        if (keyEvent.nativeKeyEvent.action == AndroidKeyEvent.ACTION_UP) {
                            parentKeyUpCount += 1
                            true
                        } else {
                            false
                        }
                    },
                ) {
                    LinkpointInlineTextField(
                        value = value,
                        onValueChange = { value = it },
                        fieldLabel = "Notes",
                        singleLine = false,
                        onSubmit = { submitCount += 1 },
                        inputModifier = Modifier.testTag("inline_multiline_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("inline_multiline_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        val _ = input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 0))
        val _ = input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ENTER, repeatCount = 1))
        assertTrue(input.performKeyPress(composeKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ENTER)))

        assertEquals("Multiline LinkpointInlineTextField must not trigger onSubmit on hardware Enter", 0, submitCount)
        assertEquals("Multiline Enter KeyUp must pass through instead of being consumed", 1, parentKeyUpCount)
    }
}
