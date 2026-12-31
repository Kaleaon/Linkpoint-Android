package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

/**
 * Zoom direction resolved by [classifyKeypadZoomKey] for captured canvas zoom and scale controls
 * across 12-key Flip Phone keypads, D-pad controllers, and desktop keyboards.
 */
enum class KeypadZoomAction {
    ZOOM_IN,
    ZOOM_OUT,
}

/**
 * Classifies hardware keypad and desktop keyboard zoom events on [KeyEventType.KeyDown].
 *
 * Non-[KeyEventType.KeyDown] events always return `null` so key-up events and
 * `linkpointDpadCapture` exit keys behave unchanged.
 *
 * - Zoom in: `Key.Plus`, `Key.Equals`, `Key.NumPadAdd`, `Key.ZoomIn`, `Key.Two`,
 *   `Key.VolumeUp`, `Key.Pound` (plus `Key.PageUp` when [includePageKeys] is `true`).
 * - Zoom out: `Key.Minus`, `Key.NumPadSubtract`, `Key.ZoomOut`, `Key.Eight`,
 *   `Key.VolumeDown`, `Key.Multiply` (Android `KEYCODE_STAR` / `*`; plus `Key.PageDown`
 *   when [includePageKeys] is `true`).
 */
fun classifyKeypadZoomKey(
    key: Key,
    type: KeyEventType,
    includePageKeys: Boolean = false,
): KeypadZoomAction? {
    if (type != KeyEventType.KeyDown) return null
    return when (key) {
        Key.Plus,
        Key.Equals,
        Key.NumPadAdd,
        Key.ZoomIn,
        Key.Two,
        Key.VolumeUp,
        Key.Pound,
        -> KeypadZoomAction.ZOOM_IN

        Key.Minus,
        Key.NumPadSubtract,
        Key.ZoomOut,
        Key.Eight,
        Key.VolumeDown,
        Key.Multiply,
        -> KeypadZoomAction.ZOOM_OUT

        Key.PageUp -> if (includePageKeys) KeypadZoomAction.ZOOM_IN else null

        Key.PageDown -> if (includePageKeys) KeypadZoomAction.ZOOM_OUT else null

        else -> null
    }
}
