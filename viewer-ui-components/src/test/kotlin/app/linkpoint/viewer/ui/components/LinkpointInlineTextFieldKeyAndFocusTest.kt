package app.linkpoint.viewer.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LinkpointInlineTextFieldKeyAndFocusTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun singleLineUnmodifiedInitialEnterAndNumPadEnterSubmit() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            assertEquals(
                InlineTextFieldEnterAction.SUBMIT,
                resolveInlineTextFieldEnterAction(
                    singleLine = true,
                    key = key,
                    type = KeyEventType.KeyDown,
                    repeatCount = 0,
                    isShiftPressed = false,
                    isCtrlPressed = false,
                    isAltPressed = false,
                ),
            )
        }
    }

    @Test
    fun singleLineUnmodifiedRepeatedEnterKeyDownConsumesWithoutSubmitting() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            for (repeatCount in listOf(1, 2, 5)) {
                assertEquals(
                    InlineTextFieldEnterAction.CONSUME,
                    resolveInlineTextFieldEnterAction(
                        singleLine = true,
                        key = key,
                        type = KeyEventType.KeyDown,
                        repeatCount = repeatCount,
                        isShiftPressed = false,
                        isCtrlPressed = false,
                        isAltPressed = false,
                    ),
                )
            }
        }
    }

    @Test
    fun singleLineUnmodifiedEnterKeyUpConsumesWithoutSubmitting() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            assertEquals(
                InlineTextFieldEnterAction.CONSUME,
                resolveInlineTextFieldEnterAction(
                    singleLine = true,
                    key = key,
                    type = KeyEventType.KeyUp,
                    repeatCount = 0,
                    isShiftPressed = false,
                    isCtrlPressed = false,
                    isAltPressed = false,
                ),
            )
        }
    }

    @Test
    fun modifiedEnterPassesThroughOnKeyDownAndKeyUp() {
        val modifierCombinations = listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
            Triple(true, true, false),
            Triple(true, false, true),
            Triple(false, true, true),
            Triple(true, true, true),
        )
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                for ((shift, ctrl, alt) in modifierCombinations) {
                    assertEquals(
                        InlineTextFieldEnterAction.IGNORE,
                        resolveInlineTextFieldEnterAction(
                            singleLine = true,
                            key = key,
                            type = type,
                            repeatCount = 0,
                            isShiftPressed = shift,
                            isCtrlPressed = ctrl,
                            isAltPressed = alt,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun multilineEnterPassesThrough() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                assertEquals(
                    InlineTextFieldEnterAction.IGNORE,
                    resolveInlineTextFieldEnterAction(
                        singleLine = false,
                        key = key,
                        type = type,
                        repeatCount = 0,
                        isShiftPressed = false,
                        isCtrlPressed = false,
                        isAltPressed = false,
                    ),
                )
            }
        }
    }

    @Test
    fun nonEnterKeysAndUnknownEventTypesPassThrough() {
        assertEquals(
            InlineTextFieldEnterAction.IGNORE,
            resolveInlineTextFieldEnterAction(
                singleLine = true,
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                repeatCount = 0,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
            ),
        )
        assertEquals(
            InlineTextFieldEnterAction.IGNORE,
            resolveInlineTextFieldEnterAction(
                singleLine = true,
                key = Key.Enter,
                type = KeyEventType.Unknown,
                repeatCount = 0,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
            ),
        )
    }
}
