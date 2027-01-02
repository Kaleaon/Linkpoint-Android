package app.linkpoint.viewer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Application-scoped registry inside [ViewerHost] tracking active tear-off companion windows
 * (`CompanionPaneActivity` instances) by [app.linkpoint.viewer.ui.SplitCockpitPane] key.
 *
 * Coordinates three cross-window workflows without leaking Activity references past teardown:
 * 1. Focusing an existing companion window on duplicate launch requests instead of spawning
 *    a duplicate Android document task.
 * 2. Exposing [openPanes] so `MainActivity` hides popped-out panes from redundant docked display.
 * 3. Coordinating dock-back requests ([pendingDockBackPane]) and closing all open companion
 *    windows cleanly when the session logs out or disconnects.
 */
class CompanionWindowRegistry {
    private data class WindowEntry(
        val paneKey: String,
        val token: Any,
        val bringToFront: () -> Boolean,
        val close: () -> Unit,
    )

    private val lock = Any()
    private val entriesByPane = LinkedHashMap<String, WindowEntry>()
    private val dockBackRequestSeq = AtomicLong(0L)

    private val _openPanes = MutableStateFlow<Set<String>>(emptySet())

    /** Canonical pane keys (`SplitCockpitPane.name`) currently hosted in open companion windows. */
    val openPanes: StateFlow<Set<String>> = _openPanes.asStateFlow()

    private val _pendingDockBackPane = MutableStateFlow<Pair<Long, String>?>(null)

    /** Pending `(requestId, paneKey)` emitted when a resident taps Dock back in a companion window. */
    val pendingDockBackPane: StateFlow<Pair<Long, String>?> = _pendingDockBackPane.asStateFlow()

    /** Registers or refreshes an active companion window for [paneKey]. */
    fun registerWindow(
        paneKey: String,
        token: Any,
        bringToFront: () -> Boolean,
        close: () -> Unit,
    ) {
        val normalized = paneKey.trim().uppercase()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            entriesByPane[normalized] = WindowEntry(
                paneKey = normalized,
                token = token,
                bringToFront = bringToFront,
                close = close,
            )
            _openPanes.value = entriesByPane.keys.toSet()
        }
    }

    /** Unregisters [token] for [paneKey] if it is still the active entry for that pane. */
    fun unregisterWindow(paneKey: String, token: Any) {
        val normalized = paneKey.trim().uppercase()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            val current = entriesByPane[normalized]
            if (current != null && current.token === token) {
                val _ = entriesByPane.remove(normalized)
                _openPanes.value = entriesByPane.keys.toSet()
            }
        }
    }

    /** Returns `true` when [paneKey] currently has an active torn-off companion window. */
    fun isPanePoppedOut(paneKey: String): Boolean {
        val normalized = paneKey.trim().uppercase()
        if (normalized.isEmpty()) return false
        return synchronized(lock) { normalized in entriesByPane }
    }

    /**
     * Brings an existing companion window for [paneKey] to the front if one is open.
     *
     * Returns `true` when an existing window was found and focused; `false` when the caller
     * should launch a new companion window task.
     */
    fun focusExisting(paneKey: String): Boolean {
        val normalized = paneKey.trim().uppercase()
        if (normalized.isEmpty()) return false
        val entry = synchronized(lock) { entriesByPane[normalized] } ?: return false
        return runCatching { entry.bringToFront() }.getOrDefault(false)
    }

    /**
     * Requests that `MainActivity` restore [paneKey] in its docked cockpit / floater workspace.
     * Returns the monotonic request ID that `MainActivity` passes to [consumeDockBack].
     */
    fun requestDockBack(paneKey: String): Long {
        val normalized = paneKey.trim().uppercase()
        val requestId = dockBackRequestSeq.incrementAndGet()
        if (normalized.isNotEmpty()) {
            _pendingDockBackPane.value = requestId to normalized
        }
        return requestId
    }

    /** Marks the pending dock-back request with [requestId] as consumed. */
    fun consumeDockBack(requestId: Long) {
        val current = _pendingDockBackPane.value
        if (current != null && current.first == requestId) {
            _pendingDockBackPane.value = null
        }
    }

    /**
     * Closes all open companion windows and clears pending dock-back state when the active
     * session logs out or disconnects so stale chat or inventory windows never linger.
     */
    fun closeAllForSessionDisconnect() {
        val snapshot = synchronized(lock) {
            val copy = entriesByPane.values.toList()
            entriesByPane.clear()
            _openPanes.value = emptySet()
            copy
        }
        _pendingDockBackPane.value = null
        for (entry in snapshot) {
            val _ = runCatching { entry.close() }
        }
    }
}
