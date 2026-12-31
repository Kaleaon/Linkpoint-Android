package app.linkpoint.core.image

import app.linkpoint.core.net.DynamicConcurrencyGate
import app.linkpoint.core.net.PriorityConcurrencyGate
import app.linkpoint.core.net.PriorityToken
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

    suspend fun <T> withPermit(
        gate: PriorityConcurrencyGate<TextureHttpPriority>,
        token: PriorityToken<TextureHttpPriority>,
        onWaitRecorded: ((TextureHttpPriority, Long) -> Unit)? = null,
        block: suspend () -> T,
    ): T {
        val waitStartNs = System.nanoTime()
        return gate.withPermit(token) {
            // A cancelled waiter must not become a cache miss, including immediate acquisitions.
            currentCoroutineContext().ensureActive()
            onWaitRecorded?.invoke(token.priority, (System.nanoTime() - waitStartNs).coerceAtLeast(0L))
            if (!recorded) {
                recorded = true
                recordMiss()
            }
            block()
        }
    }
}
