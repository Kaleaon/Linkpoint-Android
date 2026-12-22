package app.linkpoint.core

import app.linkpoint.core.model.DetectedRentalSignal
import java.util.WeakHashMap

/**
 * Lightweight per-session callback registry allowing [ViewerSessionChatHandler] to forward
 * parsed rental object IMs and task alerts to observers (such as `LandWatchdogController`)
 * without retaining strong references to disposed [ViewerSession] instances.
 */
object RentalNoticeSignalBus {
    private val lock = Any()
    private val listeners = WeakHashMap<ViewerSession, (DetectedRentalSignal) -> Unit>()

    fun register(
        session: ViewerSession,
        listener: (DetectedRentalSignal) -> Unit,
    ) {
        synchronized(lock) {
            listeners[session] = listener
        }
    }

    fun unregister(session: ViewerSession) {
        synchronized(lock) {
            val _ = listeners.remove(session)
        }
    }

    internal fun dispatch(
        session: ViewerSession,
        signal: DetectedRentalSignal,
    ) {
        val listener = synchronized(lock) { listeners[session] }
        listener?.invoke(signal)
    }
}
