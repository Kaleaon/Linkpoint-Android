package app.linkpoint.core

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class DiskBeforeRamCacheClearConcurrencyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempRoot: File
    private lateinit var rev5Bytes: ByteArray
    private lateinit var toneOggBytes: ByteArray

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-disk-before-ram-test").toFile()
        rev5Bytes = File(javaClass.getResource("/j2k/rev5.j2k")!!.toURI()).readBytes()
        toneOggBytes = javaClass.getResourceAsStream("/mock/tone.ogg")!!.readBytes()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    private fun noNetworkHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun textureFetcherConcurrentRequestsDuringDiskFirstGridSwitchAndBucketClearDoNotRepopulateRam() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "tex-grid"), initialGridKey = "grid-a")
        Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val fetcher = TextureFetcher(
                    http = noNetworkHttp(),
                    scope = scope,
                    capability = { null },
                    diskCache = manager.textures,
                )

                // 1. Grid switch: disk switch before RAM clear.
                val gridAId = UUID.randomUUID()
                assertTrue(manager.textures.putImmediate("tex_$gridAId", rev5Bytes))

                val stopHammer = AtomicBoolean(false)
                val hammerJobs = List(4) {
                    launch(pool) {
                        while (!stopHammer.get()) {
                            val _ = fetcher.request(gridAId)
                        }
                    }
                }
                assertTrue(manager.switchGrid("grid-b"))
                fetcher.clear()
                stopHammer.set(true)
                hammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "texture fetcher idle after grid switch")

                assertNull("Grid-A disk bytes must not repopulate TextureFetcher RAM after grid switch", fetcher.peek(gridAId))
                assertNull("Grid-B disk cache must not contain Grid-A texture", manager.textures.get("tex_$gridAId"))

                // 2. Bucket clear: disk clear before RAM clear.
                val gridBId = UUID.randomUUID()
                assertTrue(manager.textures.putImmediate("tex_$gridBId", rev5Bytes))

                val stopClearHammer = AtomicBoolean(false)
                val clearHammerJobs = List(4) {
                    launch(pool) {
                        while (!stopClearHammer.get()) {
                            val _ = fetcher.request(gridBId)
                        }
                    }
                }
                manager.clearBucket(CacheBucket.TEXTURES)
                fetcher.clear()
                stopClearHammer.set(true)
                clearHammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "texture fetcher idle after bucket clear")

                assertNull("Pre-clear disk bytes must not repopulate TextureFetcher RAM after bucket clear", fetcher.peek(gridBId))
                assertNull("Disk cache must be empty after bucket clear", manager.textures.get("tex_$gridBId"))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun textureFetcherExpectedDirGenerationRejectsStaleInFlightHttpWriteAfterDiskSwitch() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "tex-inflight"), initialGridKey = "grid-a")
        val httpStarted = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpStarted.complete(Unit)
                releaseHttp.await()
                return HttpResponse(200, rev5Bytes)
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        Executors.newFixedThreadPool(2).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val fetcher = TextureFetcher(
                    http = http,
                    scope = scope,
                    capability = { "https://sim.example/GetTexture" },
                    diskCache = manager.textures,
                )
                val id = UUID.randomUUID()
                assertTrue(fetcher.request(id))
                httpStarted.await()

                assertTrue(manager.switchGrid("grid-b"))
                fetcher.clear()
                val _ = releaseHttp.complete(Unit)
                scope.awaitIdle(timeoutMs = 5_000L, what = "texture fetcher idle after in-flight switch")

                assertNull("In-flight Grid-A HTTP fetch must not populate Grid-B RAM", fetcher.peek(id))
                assertNull("In-flight Grid-A HTTP fetch must not write into Grid-B disk cache", manager.textures.get("tex_$id"))
            } finally {
                val _ = releaseHttp.complete(Unit)
                scope.cancel()
            }
        }
    }

    @Test
    fun capabilityAssetCacheConcurrentRequestsDuringDiskFirstGridSwitchAndBucketClearDoNotRepopulateRam() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "cap-grid"), initialGridKey = "grid-a")
        Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val cache = CapabilityAssetCache(
                    http = noNetworkHttp(),
                    scope = scope,
                    capability = { null },
                    queryParam = "mesh_id",
                    label = "Mesh",
                    diskCache = manager.meshesAssets,
                    cacheKeyPrefix = "mesh",
                    decode = { bytes -> bytes.decodeToString() },
                )

                // 1. Grid switch: disk switch before RAM clear.
                val gridAId = UUID.randomUUID()
                assertTrue(manager.meshesAssets.putImmediate("mesh_$gridAId", "grid-a-mesh".toByteArray()))

                val stopHammer = AtomicBoolean(false)
                val hammerJobs = List(4) {
                    launch(pool) {
                        while (!stopHammer.get()) {
                            val _ = cache.request(gridAId)
                        }
                    }
                }
                assertTrue(manager.switchGrid("grid-b"))
                cache.clear()
                stopHammer.set(true)
                hammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "capability cache idle after grid switch")

                assertNull("Grid-A disk bytes must not repopulate CapabilityAssetCache RAM after grid switch", cache.peek(gridAId))
                assertNull("Grid-B disk cache must not contain Grid-A mesh", manager.meshesAssets.get("mesh_$gridAId"))

                // 2. Bucket clear: disk clear before RAM clear.
                val gridBId = UUID.randomUUID()
                assertTrue(manager.meshesAssets.putImmediate("mesh_$gridBId", "grid-b-mesh".toByteArray()))

                val stopClearHammer = AtomicBoolean(false)
                val clearHammerJobs = List(4) {
                    launch(pool) {
                        while (!stopClearHammer.get()) {
                            val _ = cache.request(gridBId)
                        }
                    }
                }
                manager.clearBucket(CacheBucket.MESHES_ASSETS)
                cache.clear()
                stopClearHammer.set(true)
                clearHammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "capability cache idle after bucket clear")

                assertNull("Pre-clear disk bytes must not repopulate CapabilityAssetCache RAM after bucket clear", cache.peek(gridBId))
                assertNull("Disk cache must be empty after bucket clear", manager.meshesAssets.get("mesh_$gridBId"))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun capabilityAssetCacheExpectedDirGenerationRejectsStaleInFlightHttpWriteAfterDiskClear() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "cap-inflight"), initialGridKey = "grid-a")
        val httpStarted = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpStarted.complete(Unit)
                releaseHttp.await()
                return HttpResponse(200, "stale-mesh-bytes".toByteArray())
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        Executors.newFixedThreadPool(2).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val cache = CapabilityAssetCache(
                    http = http,
                    scope = scope,
                    capability = { "https://sim.example/GetMesh" },
                    queryParam = "mesh_id",
                    label = "Mesh",
                    diskCache = manager.meshesAssets,
                    cacheKeyPrefix = "mesh",
                    decode = { bytes -> bytes.decodeToString() },
                )
                val id = UUID.randomUUID()
                val _ = cache.request(id)
                httpStarted.await()

                manager.clearBucket(CacheBucket.MESHES_ASSETS)
                cache.clear()
                val _ = releaseHttp.complete(Unit)
                scope.awaitIdle(timeoutMs = 5_000L, what = "capability cache idle after in-flight clear")

                assertNull("In-flight pre-clear HTTP fetch must not populate RAM", cache.peek(id))
                assertNull("In-flight pre-clear HTTP fetch must not write into post-clear disk generation", manager.meshesAssets.get("mesh_$id"))
            } finally {
                val _ = releaseHttp.complete(Unit)
                scope.cancel()
            }
        }
    }

    @Test
    fun soundFetcherConcurrentRequestsDuringDiskFirstGridSwitchAndBucketClearDoNotRepopulateRam() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "sound-grid"), initialGridKey = "grid-a")
        Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val fetcher = SoundFetcher(
                    http = noNetworkHttp(),
                    scope = scope,
                    capability = { null },
                    diskCache = manager.sounds,
                )

                // 1. Grid switch: disk switch before RAM clear.
                val gridAId = UUID.randomUUID()
                assertTrue(manager.sounds.putImmediate("sound_$gridAId", toneOggBytes))

                val stopHammer = AtomicBoolean(false)
                val hammerJobs = List(4) {
                    launch(pool) {
                        while (!stopHammer.get()) {
                            fetcher.request(gridAId)
                        }
                    }
                }
                assertTrue(manager.switchGrid("grid-b"))
                fetcher.clear()
                stopHammer.set(true)
                hammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "sound fetcher idle after grid switch")

                assertNull("Grid-A disk bytes must not repopulate SoundFetcher RAM after grid switch", fetcher.peek(gridAId))
                assertNull("Grid-B disk cache must not contain Grid-A sound", manager.sounds.get("sound_$gridAId"))

                // 2. Bucket clear: disk clear before RAM clear.
                val gridBId = UUID.randomUUID()
                assertTrue(manager.sounds.putImmediate("sound_$gridBId", toneOggBytes))

                val stopClearHammer = AtomicBoolean(false)
                val clearHammerJobs = List(4) {
                    launch(pool) {
                        while (!stopClearHammer.get()) {
                            fetcher.request(gridBId)
                        }
                    }
                }
                manager.clearBucket(CacheBucket.SOUNDS)
                fetcher.clear()
                stopClearHammer.set(true)
                clearHammerJobs.joinAll()
                scope.awaitIdle(timeoutMs = 5_000L, what = "sound fetcher idle after bucket clear")

                assertNull("Pre-clear disk bytes must not repopulate SoundFetcher RAM after bucket clear", fetcher.peek(gridBId))
                assertNull("Disk cache must be empty after bucket clear", manager.sounds.get("sound_$gridBId"))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun soundFetcherExpectedDirGenerationRejectsStaleInFlightHttpWriteAfterDiskSwitch() = runBlocking {
        val manager = AssetCacheManager(initialRootDir = File(tempRoot, "sound-inflight"), initialGridKey = "grid-a")
        val httpStarted = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpStarted.complete(Unit)
                releaseHttp.await()
                return HttpResponse(200, toneOggBytes)
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        Executors.newFixedThreadPool(2).asCoroutineDispatcher().use { pool ->
            val scope = CoroutineScope(SupervisorJob() + pool)
            try {
                val fetcher = SoundFetcher(
                    http = http,
                    scope = scope,
                    capability = { "https://sim.example/ViewerAsset" },
                    diskCache = manager.sounds,
                )
                val id = UUID.randomUUID()
                fetcher.request(id)
                httpStarted.await()

                assertTrue(manager.switchGrid("grid-b"))
                fetcher.clear()
                val _ = releaseHttp.complete(Unit)
                scope.awaitIdle(timeoutMs = 5_000L, what = "sound fetcher idle after in-flight switch")

                assertNull("In-flight Grid-A HTTP sound must not populate Grid-B RAM", fetcher.peek(id))
                assertNull("In-flight Grid-A HTTP sound must not write into Grid-B disk cache", manager.sounds.get("sound_$id"))
                assertEquals("grid-b", manager.activeGridKey())
            } finally {
                val _ = releaseHttp.complete(Unit)
                scope.cancel()
            }
        }
    }
}
