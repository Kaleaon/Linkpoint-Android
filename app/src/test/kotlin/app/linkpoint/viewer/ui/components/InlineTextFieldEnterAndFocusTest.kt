package app.linkpoint.viewer.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import org.junit.Assert.assertEquals
import org.junit.Test

class InlineTextFieldEnterAndFocusTest {

    @Test
    fun singleLineUnmodifiedEnterInitialKeyDownSubmits() {
        assertEquals(
            InlineTextFieldEnterAction.SUBMIT,
            classifyInlineTextFieldEnterKey(
                key = Key.Enter,
                type = KeyEventType.KeyDown,
                singleLine = true,
                repeatCount = 0,
            ),
        )
        assertEquals(
            InlineTextFieldEnterAction.SUBMIT,
            classifyInlineTextFieldEnterKey(
                key = Key.NumPadEnter,
                type = KeyEventType.KeyDown,
                singleLine = true,
                repeatCount = 0,
            ),
        )
    }

    @Test
    fun heldEnterRepeatsConsumeWithoutSubmitting() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            for (repeat in listOf(1, 2, 5)) {
                assertEquals(
                    InlineTextFieldEnterAction.CONSUME_ONLY,
                    classifyInlineTextFieldEnterKey(
                        key = key,
                        type = KeyEventType.KeyDown,
                        singleLine = true,
                        repeatCount = repeat,
                    ),
                )
            }
        }
    }

    @Test
    fun matchingUnmodifiedEnterKeyUpConsumesWithoutSubmitting() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            assertEquals(
                InlineTextFieldEnterAction.CONSUME_ONLY,
                classifyInlineTextFieldEnterKey(
                    key = key,
                    type = KeyEventType.KeyUp,
                    singleLine = true,
                    repeatCount = 0,
                ),
            )
        }
    }

    @Test
    fun modifiedEnterPassesThroughOnKeyDownAndKeyUp() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                assertEquals(
                    InlineTextFieldEnterAction.PASS_THROUGH,
                    classifyInlineTextFieldEnterKey(
                        key = key,
                        type = type,
                        singleLine = true,
                        isShiftPressed = true,
                    ),
                )
                assertEquals(
                    InlineTextFieldEnterAction.PASS_THROUGH,
                    classifyInlineTextFieldEnterKey(
                        key = key,
                        type = type,
                        singleLine = true,
                        isCtrlPressed = true,
                    ),
                )
                assertEquals(
                    InlineTextFieldEnterAction.PASS_THROUGH,
                    classifyInlineTextFieldEnterKey(
                        key = key,
                        type = type,
                        singleLine = true,
                        isAltPressed = true,
                    ),
                )
            }
        }
    }

    @Test
    fun multilineEnterPassesThrough() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            assertEquals(
                InlineTextFieldEnterAction.PASS_THROUGH,
                classifyInlineTextFieldEnterKey(
                    key = key,
                    type = KeyEventType.KeyDown,
                    singleLine = false,
                    repeatCount = 0,
                ),
            )
            assertEquals(
                InlineTextFieldEnterAction.PASS_THROUGH,
                classifyInlineTextFieldEnterKey(
                    key = key,
                    type = KeyEventType.KeyDown,
                    singleLine = false,
                    repeatCount = 1,
                ),
            )
            assertEquals(
                InlineTextFieldEnterAction.PASS_THROUGH,
                classifyInlineTextFieldEnterKey(
                    key = key,
                    type = KeyEventType.KeyUp,
                    singleLine = false,
                ),
            )
        }
    }

    @Test
    fun nonEnterKeysAndUnknownEventTypePassThrough() {
        for (key in listOf(Key.Escape, Key.Spacebar, Key.Tab, Key.A)) {
            assertEquals(
                InlineTextFieldEnterAction.PASS_THROUGH,
                classifyInlineTextFieldEnterKey(
                    key = key,
                    type = KeyEventType.KeyDown,
                    singleLine = true,
                ),
            )
        }
        assertEquals(
            InlineTextFieldEnterAction.PASS_THROUGH,
            classifyInlineTextFieldEnterKey(
                key = Key.Enter,
                type = KeyEventType.Unknown,
                singleLine = true,
            ),
        )
    }
}
