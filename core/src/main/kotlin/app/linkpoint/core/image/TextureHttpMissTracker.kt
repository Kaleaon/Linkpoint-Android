package app.linkpoint.core.image

import app.linkpoint.core.net.DynamicConcurrencyGate
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Count a logical cold fetch only once, at the first actual HTTP permit acquisition. */
internal class TextureHttpMissTracker(private val recordMiss: () -> Unit) {
    private var recorded = false

    suspend fun <T> withPermit(gate: DynamicConcurrencyGate, block: suspend () -> T): T = gate.withPermit {
        // A cancelled waiter must not become a cache miss, including immediate acquisitions.
        currentCoroutineContext().ensureActive()
        if (!recorded) {
            recorded = true
            recordMiss()
        }
        block()
    }
}
