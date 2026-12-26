package app.linkpoint.core.sim

import java.net.Socket

/** Serializes registration, removal and draining without holding a lock during socket I/O. */
internal class LocalGridHttpSocketRegistry {
    private val lock = Any()
    private val sockets = LinkedHashSet<Socket>()

    /** Check the server's volatile running state while holding the same lock used by [drain]. */
    fun registerIfRunning(socket: Socket, isRunning: () -> Boolean): Boolean = synchronized(lock) {
        isRunning() && sockets.add(socket)
    }

    fun unregister(socket: Socket): Boolean = synchronized(lock) {
        sockets.remove(socket)
    }

    /** Call only after running becomes false, so late connections cannot enter the drained set. */
    fun drain(): List<Socket> = synchronized(lock) {
        sockets.toList().also { sockets.clear() }
    }
}
