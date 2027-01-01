package app.linkpoint.viewer.ui

import android.view.KeyEvent
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SoftKeyAction(
    val label: String,
    val enabled: Boolean = true,
    val legendOnly: Boolean = false,
    val sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    val allowDuringTextInput: Boolean = false,
    val onInvoke: () -> Unit = {},
)

/**
 * Priority tier for a [SoftKeyEntry] registered with [SoftKeyHost].
 *
 * Higher-priority tiers always win over lower-priority tiers regardless of registration order;
 * within the same tier, entries resolve in LIFO order.
 */
enum class SoftKeyPriority {
    SCREEN,
    TOP_OVERLAY,
    MODAL,
}

/**
 * Soft-key bar configuration pushed onto [SoftKeyHost] by a screen, overlay, sheet, or modal dialog.
 *
 * The active entry in [SoftKeyHost] (highest [priority], then LIFO within the same tier) owns
 * hardware [KeyEvent.KEYCODE_SOFT_LEFT], [KeyEvent.KEYCODE_SOFT_RIGHT], and [KeyEvent.KEYCODE_MENU]
 * dispatch and drives [SoftKeyBar].
 */
data class SoftKeyEntry(
    val id: String,
    val left: SoftKeyAction? = null,
    val center: SoftKeyAction? = null,
    val right: SoftKeyAction? = null,
    val priority: SoftKeyPriority = SoftKeyPriority.SCREEN,
)

/**
 * Priority-layered LIFO registry coordinating context-aware soft-key hints and hardware soft-key
 * dispatch across primary screens, top overlays, sheets, and modal dialogs.
 */
class SoftKeyHost(
    private val isInterceptBlocked: () -> Boolean = { false },
    private val isExternalTextInputFocused: () -> Boolean = { false },
    private val externalTextInputFocusedFlowProvider: () -> StateFlow<Boolean>? = { null },
) {
    private val lock = Any()
    private val stack = ArrayDeque<SoftKeyEntry>()
    private val consumedDownKeyCodes = mutableSetOf<Int>()
    private val _activeEntry = MutableStateFlow<SoftKeyEntry?>(null)
    private val _isTextInputFocused = MutableStateFlow(false)
    private var textInputFocusCount = 0

    /** Currently active (highest-priority, then LIFO) soft-key entry, or `null` when empty. */
    val activeEntry: StateFlow<SoftKeyEntry?> = _activeEntry.asStateFlow()

    /** Number of registered entries currently on the stack. */
    val depth: Int
        get() = synchronized(lock) { stack.size }

    /** Observable state indicating whether one or more Compose text inputs registered with this host hold focus. */
    val isTextInputFocused: StateFlow<Boolean> = _isTextInputFocused.asStateFlow()

    /** Observable external text-input focus flow (e.g. `TextInputFocusController.textInputFocusedState`), when wired. */
    val externalTextInputFocusedState: StateFlow<Boolean>?
        get() = externalTextInputFocusedFlowProvider()

    /** Increments the active text-input focus reference count while a Compose text input holds focus. */
    fun acquireTextInputFocus() {
        synchronized(lock) {
            textInputFocusCount += 1
            _isTextInputFocused.value = textInputFocusCount > 0
        }
    }

    /** Decrements the active text-input focus reference count when a text input blurs or detaches. */
    fun releaseTextInputFocus() {
        synchronized(lock) {
            textInputFocusCount = (textInputFocusCount - 1).coerceAtLeast(0)
            _isTextInputFocused.value = textInputFocusCount > 0
        }
    }

    /**
     * Pushes [entry] onto the stack, or updates it in place if an entry with the same
     * [SoftKeyEntry.id] is already present so recompositions keep stack ordering intact.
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
     * Resolves the active entry by highest [SoftKeyEntry.priority] first, breaking ties in LIFO
     * order (latest pushed entry within the winning tier). Caller must hold [lock].
     */
    private fun topEntryLocked(): SoftKeyEntry? {
        var best: SoftKeyEntry? = null
        for (entry in stack) {
            if (best == null || entry.priority.ordinal >= best.priority.ordinal) {
                best = entry
            }
        }
        return best
    }

    /**
     * Publishes the active entry to [activeEntry] only when its visible state changed.
     *
     * `RegisterSoftKeys` rebuilds its entry (with fresh lambdas, so never equal) on every
     * recomposition; republishing an identical-looking active entry would recompose
     * `SoftKeyBar` for no visible reason. The stack itself is always updated first, so
     * [dispatchKeyEvent] still invokes the latest action even when nothing is republished.
     * Caller must hold [lock].
     */
    private fun publishActiveEntryLocked() {
        val top = topEntryLocked()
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
        if (current.priority != next.priority) return false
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
            current.sound == next.sound &&
            current.allowDuringTextInput == next.allowDuringTextInput
    }

    /** Removes the entry with [id] from the stack and restores the next active entry. */
    fun pop(id: String) {
        synchronized(lock) {
            val existingIndex = stack.indexOfFirst { it.id == id }
            if (existingIndex >= 0) {
                stack.removeAt(existingIndex)
                publishActiveEntryLocked()
            }
        }
    }

    /** Clears all registered entries and text-input focus leases. */
    fun clear() {
        synchronized(lock) {
            stack.clear()
            consumedDownKeyCodes.clear()
            textInputFocusCount = 0
            _isTextInputFocused.value = false
            publishActiveEntryLocked()
        }
    }

    /**
     * Dispatches a hardware soft-key event (`KEYCODE_SOFT_LEFT`, `KEYCODE_SOFT_RIGHT`,
     * or `KEYCODE_MENU`) to the active entry.
     *
     * Returns `true` when a matching enabled action exists and handled/consumed the event.
     */
    fun dispatchKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
        isTextEditorFocused: Boolean = false,
        ignoreTextInputLock: Boolean = false,
        isImeVisible: Boolean = false,
    ): Boolean {
        if (!isSoftKeyCode(keyCode)) return false
        if (action == KeyEvent.ACTION_UP) {
            return synchronized(lock) { consumedDownKeyCodes.remove(keyCode) }
        }
        if (action == KeyEvent.ACTION_DOWN && repeatCount > 0) {
            val wasConsumedDown = synchronized(lock) { keyCode in consumedDownKeyCodes }
            if (wasConsumedDown) return true
        }
        if (isInterceptBlocked()) return false
        val targetAction = synchronized(lock) {
            val top = topEntryLocked() ?: return false
            when (keyCode) {
                KeyEvent.KEYCODE_SOFT_LEFT,
                KeyEvent.KEYCODE_MENU,
                -> top.left

                KeyEvent.KEYCODE_SOFT_RIGHT -> top.right

                else -> null
            }
        } ?: return false
        if (!targetAction.enabled || targetAction.legendOnly) return false
        val hasTextInputFocus =
            (!ignoreTextInputLock && (_isTextInputFocused.value || isExternalTextInputFocused())) ||
                isTextEditorFocused ||
                isImeVisible
        if (hasTextInputFocus && !targetAction.allowDuringTextInput) return false
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) {
                    synchronized(lock) { consumedDownKeyCodes.add(keyCode) }
                    targetAction.onInvoke()
                }
                true
            }

            else -> false
        }
    }
}

/** Returns true when [keyCode] is one of the hardware soft-key / menu codes handled by [SoftKeyHost]. */
fun isSoftKeyCode(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_SOFT_LEFT ||
    keyCode == KeyEvent.KEYCODE_SOFT_RIGHT ||
    keyCode == KeyEvent.KEYCODE_MENU

/**
 * Pure guard ensuring soft-key interception never steals events from key-rebind capture,
 * or from active IME composition / text-input focus unless the action opts in via
 * [allowDuringTextInput].
 */
fun shouldInterceptSoftKeyEvent(
    keyCode: Int,
    textInputFocused: Boolean,
    rebindCaptureActive: Boolean,
    isTextEditorFocused: Boolean,
    isImeVisible: Boolean = false,
    allowDuringTextInput: Boolean = false,
): Boolean {
    if (!isSoftKeyCode(keyCode)) return false
    if (rebindCaptureActive) return false
    if ((textInputFocused || isTextEditorFocused || isImeVisible) && !allowDuringTextInput) return false
    return true
}
