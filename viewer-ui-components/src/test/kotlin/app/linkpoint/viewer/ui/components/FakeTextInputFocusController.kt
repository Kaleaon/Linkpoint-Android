package app.linkpoint.viewer.ui.components

import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.input.TextInputFocusLease
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Lightweight [TextInputFocusController] fake for `:viewer-ui-components` unit tests. */
internal class FakeTextInputFocusController : TextInputFocusController {
    private val lock = Any()
    private val activeTokens = HashSet<Any>()
    private val _textInputFocusedState = MutableStateFlow(false)

    override val textInputFocused: Boolean
        get() = synchronized(lock) { activeTokens.isNotEmpty() }

    override val textInputFocusedState: StateFlow<Boolean> = _textInputFocusedState.asStateFlow()

    override val activeTextInputFocusCount: Int
        get() = synchronized(lock) { activeTokens.size }

    override fun acquireTextInputFocus(): TextInputFocusLease {
        val token = Any()
        synchronized(lock) {
            activeTokens.add(token)
            _textInputFocusedState.value = true
        }
        return object : TextInputFocusLease {
            private val released = AtomicBoolean(false)

            override fun release() {
                if (released.compareAndSet(false, true)) {
                    synchronized(lock) {
                        activeTokens.remove(token)
                        _textInputFocusedState.value = activeTokens.isNotEmpty()
                    }
                }
            }
        }
    }
}
