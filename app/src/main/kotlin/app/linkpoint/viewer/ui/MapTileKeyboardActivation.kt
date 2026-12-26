package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * Key-only activation for a map tile with its own coordinate-sensitive pointer gesture.
 * Consume an activation press/release pair, not repeated downs or orphan/cancelled ups.
 */
internal class MapTileKeyboardActivation {
    private var armedKey: Key? = null

    fun reset() {
        armedKey = null
    }

    fun handle(
        event: KeyEvent,
        enabled: Boolean,
        onActivate: () -> Unit,
    ): Boolean = handleKey(
        key = event.key,
        type = event.type,
        enabled = enabled,
        isRepeat = event.nativeKeyEvent.repeatCount > 0,
        isCancelled = event.nativeKeyEvent.isCanceled,
        onActivate = onActivate,
    )

    internal fun handleKey(
        key: Key,
        type: KeyEventType,
        enabled: Boolean,
        isRepeat: Boolean = false,
        isCancelled: Boolean = false,
        onActivate: () -> Unit,
    ): Boolean {
        if (!enabled) {
            reset()
            return false
        }
        if (key !in activationKeys) return false
        if (isCancelled) {
            if (armedKey == key) reset()
            return true
        }
        return when (type) {
            KeyEventType.KeyDown -> {
                if (!isRepeat && armedKey == null) armedKey = key
                true
            }

            KeyEventType.KeyUp -> {
                if (armedKey == key) {
                    reset()
                    onActivate()
                }
                true
            }

            else -> false
        }
    }

    private companion object {
        val activationKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar)
    }
}
