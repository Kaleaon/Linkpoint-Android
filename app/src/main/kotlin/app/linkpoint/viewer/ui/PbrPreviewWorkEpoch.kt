package app.linkpoint.viewer.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Main-thread generation guard for asynchronous preview production. Trimming, confirming and
 * disposing invalidate earlier work, without discarding the user's captured source bitmap.
 */
internal class PbrPreviewWorkEpoch {
    var current: Long = 0L
        private set

    fun invalidate() {
        current += 1L
    }

    fun accepts(token: Long): Boolean = token == current

    /**
     * Produce off-main, publish only for the current generation and discard unpublished owned
     * outputs even when cancellation occurs after production but before dispatching to Main.
     */
    suspend fun <T : Any> produceIfCurrent(
        token: Long,
        dispatcher: CoroutineDispatcher,
        produce: suspend () -> T,
        discard: (T) -> Unit = {},
        publish: (T) -> Unit,
    ) {
        if (!accepts(token)) return
        var result: T? = null
        try {
            withContext(dispatcher) {
                result = produce()
            }
            if (accepts(token)) {
                result?.let(publish)
                result = null
            }
        } finally {
            result?.let(discard)
        }
    }
}
