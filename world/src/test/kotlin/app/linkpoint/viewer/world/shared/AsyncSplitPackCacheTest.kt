package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AsyncSplitPackCacheTest {
    private fun solidTex(r: Int): TextureData = TextureData(
        width = 2,
        height = 2,
        levels = listOf(ByteArray(16) { r.toByte() }),
        hasAlpha = false,
        isTopDown = false,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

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

    @Test
    fun fetchTexturePairConcurrentlyStartsBothFetchesConcurrentlyAndHalvesSimulatedLatency() = runTest {
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val firstTex = solidTex(10)
        val secondTex = solidTex(20)

        val startTime = currentTime
        val result = fetchTexturePairConcurrently(
            firstId = firstId,
            secondId = secondId,
            targetMaxDimension = 64,
            fetchUncompressed = { id, dim ->
                assertEquals(64, dim)
                if (id == firstId) {
                    val _ = firstStarted.complete(Unit)
                    secondStarted.await()
                    delay(100L)
                    firstTex
                } else {
                    val _ = secondStarted.complete(Unit)
                    firstStarted.await()
                    delay(100L)
                    secondTex
                }
            },
        )
        val elapsedMs = currentTime - startTime

        assertNotNull(result)
        assertSame(firstTex, result!!.first)
        assertSame(secondTex, result.second)
        assertEquals("Concurrent pair fetch should complete in max(T1, T2) = 100ms, not 200ms", 100L, elapsedMs)
    }

    @Test
    fun fetchTexturePairConcurrentlyCancelsSiblingImmediatelyWhenEitherReturnsNull() = runTest {
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()

        // First returns null while second is still suspended -> second cancels immediately.
        val secondStarted = CompletableDeferred<Unit>()
        var secondCancelled = false
        val firstNullResult = fetchTexturePairConcurrently(
            firstId = firstId,
            secondId = secondId,
            targetMaxDimension = 64,
            fetchUncompressed = { id, _ ->
                if (id == firstId) {
                    secondStarted.await()
                    null
                } else {
                    val _ = secondStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        secondCancelled = true
                    }
                }
            },
        )
        assertNull(firstNullResult)
        assertTrue("Second fetch must cancel immediately when first returns null", secondCancelled)

        // Second returns null while first is still suspended -> first cancels immediately.
        val firstStarted = CompletableDeferred<Unit>()
        var firstCancelled = false
        val secondNullResult = fetchTexturePairConcurrently(
            firstId = firstId,
            secondId = secondId,
            targetMaxDimension = 64,
            fetchUncompressed = { id, _ ->
                if (id == secondId) {
                    firstStarted.await()
                    null
                } else {
                    val _ = firstStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        firstCancelled = true
                    }
                }
            },
        )
        assertNull(secondNullResult)
        assertTrue("First fetch must cancel immediately when second returns null", firstCancelled)
    }

    @Test
    fun fetchTexturePairConcurrentlyDeduplicatesIdenticalTextureIds() = runTest {
        val sharedId = UUID.randomUUID()
        val sharedTex = solidTex(77)
        var fetchCalls = 0

        val result = fetchTexturePairConcurrently(
            firstId = sharedId,
            secondId = sharedId,
            targetMaxDimension = 128,
            fetchUncompressed = { id, dim ->
                assertEquals(sharedId, id)
                assertEquals(128, dim)
                fetchCalls++
                sharedTex
            },
        )

        assertEquals(1, fetchCalls)
        assertNotNull(result)
        assertSame(sharedTex, result!!.first)
        assertSame(sharedTex, result.second)
    }

    @Test
    fun fetchTexturePairConcurrentlyPropagatesCancellationOnClearTrimEvictAndClose() = runTest {
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()

        suspend fun verifyLifecycleCancellation(
            trigger: (AsyncSplitPackCache<String, Pair<TextureData, TextureData>>) -> Unit,
        ) {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1)
            val cache = AsyncSplitPackCache<String, Pair<TextureData, TextureData>>(
                maxEntries = 4,
                maxBytes = 1024L,
                workerScope = scope,
                ownsScope = true,
                workerPermitLimiter = limiter,
                isDisallowedKey = { false },
                estimatedBytesOf = { 16L },
            )
            var cancelledChildren = 0
            try {
                val _ = cache.getOrEnqueue("pair") {
                    fetchTexturePairConcurrently(
                        firstId = firstId,
                        secondId = secondId,
                        targetMaxDimension = 64,
                        fetchUncompressed = { _, _ ->
                            try {
                                awaitCancellation()
                            } finally {
                                cancelledChildren++
                            }
                        },
                    )
                }
                runCurrent()
                assertEquals(1, limiter.activeWorkerCount)

                trigger(cache)
                runCurrent()
                assertEquals(2, cancelledChildren)
                assertEquals(0, limiter.activeWorkerCount)
                assertNull(cache.get("pair"))
            } finally {
                cache.close()
                scope.cancel()
            }
        }

        verifyLifecycleCancellation { it.clear() }
        verifyLifecycleCancellation { it.trimMemory(aggressive = true) }
        verifyLifecycleCancellation { val _ = it.evictWhere { key -> key == "pair" } }
        verifyLifecycleCancellation { it.close() }
    }
}
