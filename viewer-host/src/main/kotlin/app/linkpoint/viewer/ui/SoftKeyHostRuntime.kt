package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SoftKeyAction(
    val label: String,
    val enabled: Boolean = true,
    val legendOnly: Boolean = false,
    val sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    val onInvoke: () -> Unit = {},
)

/**
 * Soft-key bar configuration pushed onto [SoftKeyHost] by a screen, sheet, or modal dialog.
 *
 * The top-most entry in [SoftKeyHost] owns hardware [KeyEvent.KEYCODE_SOFT_LEFT],
 * [KeyEvent.KEYCODE_SOFT_RIGHT], and [KeyEvent.KEYCODE_MENU] dispatch and drives [SoftKeyBar].
 */
data class SoftKeyEntry(
    val id: String,
    val left: SoftKeyAction? = null,
    val center: SoftKeyAction? = null,
    val right: SoftKeyAction? = null,
)

/**
 * LIFO registry coordinating context-aware soft-key hints and hardware soft-key dispatch
 * across primary screens, sheets, and modal dialogs.
 */
class SoftKeyHost(
    private val isInterceptBlocked: () -> Boolean = { false },
    private val isExternalTextInputFocused: () -> Boolean = { false },
) {
    private val lock = Any()
    private val stack = ArrayDeque<SoftKeyEntry>()
    private val consumedDownKeyCodes = mutableSetOf<Int>()
    private val _activeEntry = MutableStateFlow<SoftKeyEntry?>(null)
    private var textInputFocusCount = 0

    /** Currently active (top-of-stack) soft-key entry, or `null` when the stack is empty. */
    val activeEntry: StateFlow<SoftKeyEntry?> = _activeEntry.asStateFlow()

    /** Number of registered entries currently on the LIFO stack. */
    val depth: Int
        get() = synchronized(lock) { stack.size }

    /** True while one or more Compose text inputs registered with this host currently hold focus. */
    val isTextInputFocused: Boolean
        get() = synchronized(lock) { textInputFocusCount > 0 }

    /** Increments the active text-input focus reference count to block soft-key interception while typing. */
    fun acquireTextInputFocus() {
        synchronized(lock) {
            textInputFocusCount += 1
        }
    }

    /** Decrements the active text-input focus reference count when a text input blurs or detaches. */
    fun releaseTextInputFocus() {
        synchronized(lock) {
            textInputFocusCount = (textInputFocusCount - 1).coerceAtLeast(0)
        }
    }

    /**
     * Pushes [entry] onto the top of the LIFO stack, or updates it in place if an entry with
     * the same [SoftKeyEntry.id] is already present so recompositions keep stack ordering intact.
     */
    fun pushOrUpdate(entry: SoftKeyEntry) {
        synchronized(lock) {
            val existingIndex = stack.indexOfFirst { it.id == entry.id }
            if (existingIndex >= 0) {
                stack[existingIndex] = entry
            } else {
                stack.addLast(entry)
            }
            publishActiveEntryLocked()
        }
    }

    /**
     * Publishes the top entry to [activeEntry] only when its visible state changed.
     *
     * `RegisterSoftKeys` rebuilds its entry (with fresh lambdas, so never equal) on every
     * recomposition; republishing an identical-looking top entry would recompose
     * `SoftKeyBar` for no visible reason. The stack itself is always updated first, so
     * [dispatchKeyEvent] still invokes the latest action even when nothing is republished.
     * Caller must hold [lock].
     */
    private fun publishActiveEntryLocked() {
        val top = stack.lastOrNull()
        if (!hasSameVisibleState(_activeEntry.value, top)) {
            _activeEntry.value = top
        }
    }

    private fun hasSameVisibleState(
        current: SoftKeyEntry?,
        next: SoftKeyEntry?,
    ): Boolean {
        if (current === next) return true
        if (current == null || next == null) return false
        if (current.id != next.id) return false
        return hasSameVisibleState(current.left, next.left) &&
            hasSameVisibleState(current.center, next.center) &&
            hasSameVisibleState(current.right, next.right)
    }

    private fun hasSameVisibleState(
        current: SoftKeyAction?,
        next: SoftKeyAction?,
    ): Boolean {
        if (current === next) return true
        if (current == null || next == null) return false
        return current.label == next.label &&
            current.enabled == next.enabled &&
            current.legendOnly == next.legendOnly &&
            current.sound == next.sound
    }

    /** Removes the entry with [id] from the stack and restores the previous top entry. */
    fun pop(id: String) {
        synchronized(lock) {
            val existingIndex = stack.indexOfFirst { it.id == id }
            if (existingIndex >= 0) {
                stack.removeAt(existingIndex)
                publishActiveEntryLocked()
            }
        }
    }

    /** Clears all registered entries. */
    fun clear() {
        synchronized(lock) {
            stack.clear()
            consumedDownKeyCodes.clear()
            publishActiveEntryLocked()
        }
    }

    /**
     * Dispatches a hardware soft-key event (`KEYCODE_SOFT_LEFT`, `KEYCODE_SOFT_RIGHT`,
     * or `KEYCODE_MENU`) to the active top-of-stack entry.
     *
     * Returns `true` when a matching enabled action exists and handled/consumed the event.
     */
    fun dispatchKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
        isTextEditorFocused: Boolean = false,
        ignoreTextInputLock: Boolean = false,
    ): Boolean {
        if (!isSoftKeyCode(keyCode)) return false
        if (action == KeyEvent.ACTION_UP) {
            val wasConsumedDown = synchronized(lock) { consumedDownKeyCodes.remove(keyCode) }
            if (wasConsumedDown) return true
        }
        if (action == KeyEvent.ACTION_DOWN && repeatCount > 0) {
            val wasConsumedDown = synchronized(lock) { keyCode in consumedDownKeyCodes }
            if (wasConsumedDown) return true
        }
        val textInputLocked = !ignoreTextInputLock && (isTextInputFocused || isExternalTextInputFocused())
        if (isInterceptBlocked() || textInputLocked || isTextEditorFocused) return false
        val targetAction = synchronized(lock) {
            val top = stack.lastOrNull() ?: return false
            when (keyCode) {
                KeyEvent.KEYCODE_SOFT_LEFT,
                KeyEvent.KEYCODE_MENU,
                -> top.left

                KeyEvent.KEYCODE_SOFT_RIGHT -> top.right

                else -> null
            }
        } ?: return false
        if (!targetAction.enabled || targetAction.legendOnly) return false
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) {
                    synchronized(lock) { consumedDownKeyCodes.add(keyCode) }
                    targetAction.onInvoke()
                }
                true
            }

            KeyEvent.ACTION_UP -> true

            else -> false
        }
    }
}

/** Returns true when [keyCode] is one of the hardware soft-key / menu codes handled by [SoftKeyHost]. */
fun isSoftKeyCode(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_SOFT_LEFT ||
    keyCode == KeyEvent.KEYCODE_SOFT_RIGHT ||
    keyCode == KeyEvent.KEYCODE_MENU

/**
 * Pure guard ensuring soft-key interception never steals events from active text fields,
 * IME composition, or key-rebind capture in [WorldInputController].
 */
fun shouldInterceptSoftKeyEvent(
    keyCode: Int,
    textInputFocused: Boolean,
    rebindCaptureActive: Boolean,
    isTextEditorFocused: Boolean,
): Boolean {
    if (!isSoftKeyCode(keyCode)) return false
    if (textInputFocused || rebindCaptureActive || isTextEditorFocused) return false
    return true
}

/**
 * Activity-level soft-key dispatch helper invoked from `MainActivity`'s `Window.Callback`.
 */
fun dispatchSoftKeyIfEligible(
    event: KeyEvent,
    softKeyHost: SoftKeyHost,
    worldInput: WorldInputController,
    currentFocus: View?,
): Boolean {
    val eligible = shouldInterceptSoftKeyEvent(
        keyCode = event.keyCode,
        textInputFocused = worldInput.textInputFocused,
        rebindCaptureActive = worldInput.captureListener != null,
        isTextEditorFocused = currentFocus?.onCheckIsTextEditor() == true,
    )
    if (!eligible) return false
    return softKeyHost.dispatchKeyEvent(
        keyCode = event.keyCode,
        action = event.action,
        repeatCount = event.repeatCount,
    )
}
