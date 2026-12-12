package app.linkpoint.viewer

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reference-counted foreground visibility tracker (Lumiya-style active activity counter).
 * Emits `true` when the first UI activity becomes visible and `false` only when the last
 * visible UI activity stops, avoiding false background transitions across multi-activity
 * or configuration transitions.
 */
class ActivityVisibilityTracker(
    private val onVisibilityChanged: (inForeground: Boolean) -> Unit,
) {
    private val startedCount = AtomicInteger(0)
    private val _inForeground = MutableStateFlow(false)
    val inForeground: StateFlow<Boolean> = _inForeground.asStateFlow()

    val visibleCount: Int get() = startedCount.get()

    fun onActivityStarted() {
        val count = startedCount.incrementAndGet()
        if (count == 1) {
            _inForeground.value = true
            onVisibilityChanged(true)
        }
    }

    fun onActivityStopped() {
        val count = startedCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        if (count == 0 && _inForeground.value) {
            _inForeground.value = false
            onVisibilityChanged(false)
        }
    }
}
