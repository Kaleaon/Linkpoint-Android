package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Consumes leftover [PointerEventType.Scroll] events on [PointerEventPass.Main] after child
 * scrollables have had a chance to scroll, preventing mouse-wheel gestures over docked panel
 * headers, drag handles, padding, or overscrolled list edges from leaking to `WorldSurfaceView`.
 */
internal fun Modifier.consumeUnconsumedScrollEvents(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.type == PointerEventType.Scroll) {
                event.changes.forEach { change ->
                    if (!change.isConsumed) {
                        change.consume()
                    }
                }
            }
        }
    }
}
