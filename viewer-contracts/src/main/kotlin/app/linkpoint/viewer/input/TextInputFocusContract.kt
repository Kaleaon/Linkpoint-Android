package app.linkpoint.viewer.input

/**
 * Idempotent focus lease representing a single focused text input registered with a
 * [TextInputFocusOwner]. Calling [release] (or [close]) more than once is a safe no-op.
 */
interface TextInputFocusLease : AutoCloseable {
    val isActive: Boolean

    fun release()

    override fun close() {
        release()
    }
}

/**
 * Narrow contract for tracking active Compose text-input focus leases so shared UI controls in
 * `:viewer-ui-components` can guard 3D movement hotkeys without depending on `:viewer-host`.
 */
interface TextInputFocusOwner {
    val textInputFocused: Boolean
    val activeTextInputFocusCount: Int

    fun acquireTextInputFocus(): TextInputFocusLease
}
