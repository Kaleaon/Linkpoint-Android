package app.linkpoint.viewer.world.shared

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AsyncSplitPackCacheTest {
    @Test
    fun aggressiveTrimDoesNotRepopulateFromPackAlreadyInProgress() = runTest {
        val cache = AsyncSplitPackCache<String, String>(
            maxEntries = 4,
            maxBytes = 100L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1),
            isDisallowedKey = { false },
            estimatedBytesOf = { it.length.toLong() },
        )
        val pending = CompletableDeferred<String>()
        val completed = mutableListOf<String>()
        val _ = cache.getOrEnqueue("key", onReady = { completed += it }) { pending.await() }
        runCurrent()
        cache.trimMemory(aggressive = true)
        val _ = pending.complete("old")
        runCurrent()

        assertNull(cache.get("key"))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.totalBytes)
        assertEquals(0L, cache.readyGeneration)
        assertEquals(emptyList<String>(), completed)
    }

    @Test
    fun aggressiveTrimDiscardsPendingPackAndAcceptsFreshRequestForSameKey() = runTest {
        val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 2)
        val cache = AsyncSplitPackCache<String, String>(
            maxEntries = 4,
            maxBytes = 100L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = limiter,
            isDisallowedKey = { false },
            estimatedBytesOf = { it.length.toLong() },
        )
        val oldPack = CompletableDeferred<String>()
        val freshPack = CompletableDeferred<String>()
        val completed = mutableListOf<String>()
        val _ = cache.getOrEnqueue("key", onReady = { completed += "stale" }) { oldPack.await() }
        runCurrent()
        assertEquals(1, limiter.activeWorkerCount)

        cache.trimMemory(aggressive = true)
        assertEquals(0, cache.size)
        assertEquals(0L, cache.totalBytes)

        val _ = cache.getOrEnqueue("key", onReady = { completed += "fresh" }) { freshPack.await() }
        runCurrent()
        // Aggressive trim calls clear(), which cancels the stale job and releases its permit immediately.
        assertEquals(1, limiter.activeWorkerCount)
        val _ = oldPack.complete("old")
        runCurrent()
        assertEquals(1, limiter.activeWorkerCount)
        assertNull(cache.get("key"))
        assertEquals(0L, cache.readyGeneration)
        assertEquals(emptyList<String>(), completed)

        // Completion of the stale generation must not clear the new in-flight dedup entry.
        val _ = cache.getOrEnqueue("key", onReady = { completed += "duplicate" }) { "duplicate" }
        runCurrent()
        assertNull(cache.get("key"))
        assertEquals(1, limiter.activeWorkerCount)
        val _ = freshPack.complete("fresh")
        runCurrent()
        assertEquals("fresh", cache.get("key"))
        assertEquals(listOf("fresh"), completed)
        assertEquals(1L, cache.readyGeneration)
        assertEquals(5L, cache.totalBytes)
        assertEquals(0, limiter.activeWorkerCount)
    }

    @Test
    fun moderateTrimKeepsPendingPackWhileEvictingResidentEntries() = runTest {
        val cache = AsyncSplitPackCache<String, String>(
            maxEntries = 4,
            maxBytes = 100L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1),
            isDisallowedKey = { false },
            estimatedBytesOf = { it.length.toLong() },
        )
        val _ = cache.put("resident", "resident")
        val pending = CompletableDeferred<String>()
        val _ = cache.getOrEnqueue("key") { pending.await() }
        runCurrent()
        cache.trimMemory(aggressive = false)
        assertNull(cache.get("resident"))

        val _ = pending.complete("new")
        runCurrent()
        assertEquals("new", cache.get("key"))
        assertEquals(1L, cache.readyGeneration)
    }
}
