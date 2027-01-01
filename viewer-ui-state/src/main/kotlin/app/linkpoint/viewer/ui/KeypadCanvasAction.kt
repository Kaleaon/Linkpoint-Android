package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

/**
 * Primary activation, item cycling, and item nudging actions resolved by
 * [classifyKeypadCanvasActionKey] for captured studio canvases across 12-key Flip Phone
 * T9 keypads, D-pad controllers, gamepads, and desktop keyboards.
 */
enum class KeypadCanvasAction {
    PRIMARY_ACTIVATE,
    PREVIOUS_ITEM,
    NEXT_ITEM,
    NUDGE_BACKWARD,
    NUDGE_FORWARD,
}

/**
 * Classifies hardware keypad, gamepad, and desktop keyboard canvas action events on
 * [KeyEventType.KeyDown].
 *
 * Non-[KeyEventType.KeyDown] events always return `null` so key-up events do not trigger
 * duplicate placements or playback toggles and `linkpointDpadCapture` exit keys behave unchanged.
 *
 * - Primary activation: `Key.Five`, `Key.DirectionCenter`, `Key.Enter`, `Key.NumPadEnter`,
 *   `Key.Spacebar`, `Key.ButtonA`.
 * - Item cycling: `Key.One` ([KeypadCanvasAction.PREVIOUS_ITEM]),
 *   `Key.Three` ([KeypadCanvasAction.NEXT_ITEM]).
 * - Item nudging: `Key.Four` ([KeypadCanvasAction.NUDGE_BACKWARD]),
 *   `Key.Six` ([KeypadCanvasAction.NUDGE_FORWARD]).
 */
fun classifyKeypadCanvasActionKey(
    key: Key,
    type: KeyEventType,
): KeypadCanvasAction? {
    if (type != KeyEventType.KeyDown) return null
    return when (key) {
        Key.Five,
        Key.DirectionCenter,
        Key.Enter,
        Key.NumPadEnter,
        Key.Spacebar,
        Key.ButtonA,
        -> KeypadCanvasAction.PRIMARY_ACTIVATE

        Key.One -> KeypadCanvasAction.PREVIOUS_ITEM

        Key.Three -> KeypadCanvasAction.NEXT_ITEM

        Key.Four -> KeypadCanvasAction.NUDGE_BACKWARD

        Key.Six -> KeypadCanvasAction.NUDGE_FORWARD

        else -> null
    }
}
