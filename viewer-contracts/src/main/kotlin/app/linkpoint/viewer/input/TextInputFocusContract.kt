package app.linkpoint.viewer.input

import kotlinx.coroutines.flow.StateFlow

/**
 * Idempotent focus lease representing a single focused text input.
 * Calling [release] (or [close]) more than once is a safe no-op.
 */
interface TextInputFocusLease : AutoCloseable {
    fun release()

    override fun close() {
        release()
    }
}

/**
 * Narrow contract for tracking active text-input focus leases so Compose text fields can
 * suppress 3D movement hotkeys and hardware soft-key interception without depending on
 * `:viewer-host`'s `WorldInputController`.
 */
interface TextInputFocusController {
    val textInputFocused: Boolean
    val textInputFocusedState: StateFlow<Boolean>
    val activeTextInputFocusCount: Int

    fun acquireTextInputFocus(): TextInputFocusLease
}
