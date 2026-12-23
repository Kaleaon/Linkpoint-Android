package app.linkpoint.core.util

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Default maximum number of concurrent capability quote or upload requests per asset batch. */
const val DEFAULT_ASSET_BATCH_CONCURRENCY: Int = 4

/**
 * Executes [transform] over [items] with at most [maxConcurrency] in-flight coroutines at once,
 * preserving the exact input order of [items] in the returned list.
 *
 * Uses structured concurrency ([coroutineScope], [async], and [awaitAll]) gated by a [Semaphore]
 * permit bound so exceptions and cancellation propagate cleanly and cancel sibling work.
 */
suspend fun <T, R> mapBoundedParallel(
    items: List<T>,
    maxConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    transform: suspend (index: Int, item: T) -> R,
): List<R> {
    require(maxConcurrency >= 1) { "maxConcurrency must be >= 1 (was $maxConcurrency)" }
    if (items.isEmpty()) return emptyList()
    val semaphore = Semaphore(maxConcurrency)
    return coroutineScope {
        items.mapIndexed { index, item ->
            async {
                semaphore.withPermit {
                    transform(index, item)
                }
            }
        }.awaitAll()
    }
}
