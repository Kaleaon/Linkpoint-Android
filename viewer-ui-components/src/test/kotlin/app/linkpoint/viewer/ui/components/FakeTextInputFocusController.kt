package app.linkpoint.viewer.ui.components

import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.input.TextInputFocusLease
import java.util.concurrent.atomic.AtomicBoolean

/** Lightweight [TextInputFocusController] fake for `:viewer-ui-components` unit tests. */
internal class FakeTextInputFocusController : TextInputFocusController {
    private val lock = Any()
    private val activeTokens = HashSet<Any>()

    override val textInputFocused: Boolean
        get() = synchronized(lock) { activeTokens.isNotEmpty() }

    override val activeTextInputFocusCount: Int
        get() = synchronized(lock) { activeTokens.size }

    override fun acquireTextInputFocus(): TextInputFocusLease {
        val token = Any()
        synchronized(lock) { activeTokens.add(token) }
        return object : TextInputFocusLease {
            private val released = AtomicBoolean(false)

            override fun release() {
                if (released.compareAndSet(false, true)) {
                    synchronized(lock) { activeTokens.remove(token) }
                }
            }
        }
    }
}
