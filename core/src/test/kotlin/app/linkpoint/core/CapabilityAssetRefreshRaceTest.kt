package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

class CapabilityAssetRefreshRaceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class CountingHttp : Http {
        val requests = AtomicInteger()

        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
            val serial = requests.incrementAndGet()
            return HttpResponse(200, "response-$serial".toByteArray())
        }

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(405, ByteArray(0))
    }

    @Test
    fun immediateRequestWaitsForDiskRemovalAndReturnsFreshBytes() = runBlocking {
        val dir = Files.createTempDirectory("refresh-disk-race").toFile()
        val disk = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dispatched = AtomicInteger()
        var holdNext = false
        var heldRemoval: Runnable? = null
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = dispatched.incrementAndGet()
                if (holdNext) {
                    heldRemoval = block
                    holdNext = false
                } else {
                    liveIoTestDispatcher().dispatch(context, block)
                }
            }
        }
        val http = CountingHttp()
        val id = UUID.randomUUID()
        try {
            val fetcher = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "http://sim.example/cap" },
                queryParam = "material_id",
                cacheKeyPrefix = "mat",
                label = "Material",
                ioDispatcher = io,
                diskCache = disk,
            ) { it.decodeToString() }
            assertEquals("response-1", withTimeout(5_000) { fetcher.request(id)!!.await().getOrThrow() })
            assertEquals("response-1", disk.get("mat_$id")?.decodeToString())
            holdNext = true
            val beforeEvict = dispatched.get()
            assertEquals(1, fetcher.evict(listOf(id)))
            val removal = checkNotNull(heldRemoval)
            val fresh = fetcher.request(id)!!
            assertFalse(fresh.isCompleted)
            assertEquals("Fresh request must not queue a disk read ahead of removal", beforeEvict + 1, dispatched.get())
            assertEquals(1, http.requests.get())
            heldRemoval = null
            removal.run()
            assertEquals("response-2", withTimeout(5_000) { fresh.await().getOrThrow() })
            assertEquals(2, http.requests.get())
            assertEquals("response-2", disk.get("mat_$id")?.decodeToString())
        } finally {
            heldRemoval?.run()
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun repeatedRefreshWaitsForRetiredRequestBeforeReusingKey() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requests = AtomicInteger()
        val id = UUID.randomUUID()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                val number = requests.incrementAndGet()
                if (number == 1) {
                    // Model a transport callback already running despite cancellation.
                    withContext(NonCancellable) {
                        val _ = started.complete(Unit)
                        release.await()
                    }
                }
                return HttpResponse(200, "response-$number".toByteArray())
            }

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        try {
            val fetcher = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "http://sim.example/cap" },
                queryParam = "material_id",
                label = "Material",
            ) { it.decodeToString() }
            val initial = fetcher.request(id)!!
            withTimeout(5_000) { started.await() }
            assertEquals(1, fetcher.evict(listOf(id)))
            val superseded = fetcher.request(id)!!
            assertEquals(1, fetcher.evict(listOf(id)))
            val fresh = fetcher.request(id)!!
            assertTrue(initial.isCancelled)
            assertTrue(superseded.isCancelled)
            assertFalse(fresh.isCompleted)
            assertEquals(1, requests.get())
            val _ = release.complete(Unit)
            assertEquals("response-2", withTimeout(5_000) { fresh.await().getOrThrow() })
            assertEquals(2, requests.get())
        } finally {
            val _ = release.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun pendingWriteCannotResurrectEvictedBytesAfterFreshFetch() = runBlocking {
        val dir = Files.createTempDirectory("refresh-pending-race").toFile()
        val manager = AssetCacheManager(initialRootDir = dir, initialTotalLimitBytes = 32L * AssetCacheManager.BYTES_PER_MIB)
        val scope = liveIoTestScope()
        val engine = BackgroundAssetCacheEngine(cacheManager = manager, scope = scope, sweepIntervalMs = 60_000L)
        val enteredWrite = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val id = UUID.randomUUID()
        val key = "mat_$id"
        val http = CountingHttp()
        try {
            engine.beforeDiskWrite = { bucket, pendingKey ->
                if (bucket == CacheBucket.GLTF_ASSETS && pendingKey == key) {
                    enteredWrite.countDown()
                    val _ = releaseWrite.await(5, TimeUnit.SECONDS)
                }
            }
            engine.start()
            val fetcher = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "http://sim.example/cap" },
                queryParam = "material_id",
                cacheKeyPrefix = "mat",
                label = "Material",
                diskCache = manager.gltfAssets,
            ) { it.decodeToString() }
            assertEquals("response-1", withTimeout(5_000) { fetcher.request(id)!!.await().getOrThrow() })
            assertTrue(enteredWrite.await(5, TimeUnit.SECONDS))
            assertEquals(1, fetcher.evict(listOf(id)))
            assertEquals("response-2", withTimeout(5_000) { fetcher.request(id)!!.await().getOrThrow() })
            assertEquals(2, http.requests.get())
            releaseWrite.countDown()
            withTimeout(5_000) { engine.flushPendingWrites() }
            assertEquals("response-2", manager.gltfAssets.get(key)?.decodeToString())
            val telemetry = withTimeout(5_000) {
                engine.telemetry.first { it.pendingWrites == 0 && it.completedWrites > 0 }
            }
            assertEquals("Only the fresh write should publish", 1L, telemetry.completedWrites)
        } finally {
            releaseWrite.countDown()
            engine.stop()
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }
}
