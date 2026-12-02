package app.linkpoint.core

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFetcher
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CacheAndCredentialsTest {
    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-cache-test").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun diskByteCachePersistsAndEvictsLru() {
        val dir = File(tempRoot, "lru")
        val cache = DiskByteCache(dir, initialMaxBytes = 100L)
        cache.put("k1", ByteArray(40) { 1 })
        cache.put("k2", ByteArray(40) { 2 })
        // Touch k1 so k2 becomes least-recently-used.
        assertNotNull(cache.get("k1"))
        cache.put("k3", ByteArray(40) { 3 })

        assertNull("k2 should be evicted first", cache.get("k2"))
        assertEquals(1.toByte(), cache.get("k1")?.firstOrNull())
        assertEquals(3.toByte(), cache.get("k3")?.firstOrNull())
        assertTrue(cache.bytesUsed() <= 100L)

        // Reloading from disk picks up persisted entries.
        val reopened = DiskByteCache(dir, initialMaxBytes = 100L)
        assertEquals(1.toByte(), reopened.get("k1")?.firstOrNull())
        assertEquals(3.toByte(), reopened.get("k3")?.firstOrNull())
        assertEquals(2, reopened.entryCount())
    }

    @Test
    fun assetCacheManagerScalesUpTo100GiBWithoutOverflow() {
        val manager = AssetCacheManager(File(tempRoot, "mgr"))
        manager.setTotalLimitMb(AssetCacheManager.MAX_TOTAL_CACHE_MB) // 102,400 MiB = 100 GiB

        assertEquals(AssetCacheManager.MAX_TOTAL_CACHE_BYTES, manager.totalLimitBytes())
        assertEquals(107_374_182_400L, manager.totalLimitBytes())
        assertTrue(manager.bucketLimitBytes(CacheBucket.TEXTURES) > Int.MAX_VALUE.toLong())
        assertTrue(manager.bucketLimitBytes(CacheBucket.STREAMING) > Int.MAX_VALUE.toLong())
        assertTrue(manager.bucketLimitBytes(CacheBucket.SOUNDS) > Int.MAX_VALUE.toLong())
        assertTrue(manager.bucketLimitBytes(CacheBucket.MESHES_ASSETS) > Int.MAX_VALUE.toLong())
        assertTrue(manager.bucketLimitBytes(CacheBucket.DOWNLOADS) > Int.MAX_VALUE.toLong())

        val sumLimits = CacheBucket.entries.sumOf { manager.bucketLimitBytes(it) }
        assertEquals(manager.totalLimitBytes().toDouble(), sumLimits.toDouble(), 1024.0)
        assertEquals("100 GB", AssetCacheManager.formatMbBudget(AssetCacheManager.MAX_TOTAL_CACHE_MB))
    }

    @Test
    fun disablingBucketReallocatesBudgetAndClearResetsStats() {
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "rebalance"),
            initialTotalLimitBytes = 1000L * 1024L * 1024L,
        )
        manager.sounds.put("s1", ByteArray(4096) { 7 })
        assertTrue(manager.sounds.bytesUsed() > 0L)

        val beforeTextures = manager.bucketLimitBytes(CacheBucket.TEXTURES)
        manager.setBucketEnabled(CacheBucket.STREAMING, false)
        assertEquals(0L, manager.bucketLimitBytes(CacheBucket.STREAMING))
        assertTrue(manager.bucketLimitBytes(CacheBucket.TEXTURES) > beforeTextures)

        manager.clearBucket(CacheBucket.SOUNDS)
        assertEquals(0L, manager.sounds.bytesUsed())
        assertEquals(0, manager.sounds.entryCount())
    }

    @Test
    fun soundFetcherServesCachedOggFromDiskWithoutRepeatHttp() = runBlocking {
        val oggBytes = minimalOggVorbisBytes()
        val calls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse {
                calls.incrementAndGet()
                return HttpResponse(200, oggBytes)
            }

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse =
                HttpResponse(404, ByteArray(0))
        }

        val disk = DiskByteCache(File(tempRoot, "sounds"), 8L * 1024L * 1024L)
        val soundId = UUID.randomUUID()

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher1 = SoundFetcher(http, scope1, { "https://grid.example/asset" }, diskCache = disk)
            fetcher1.request(soundId)
            withTimeout(5_000) {
                while (!fetcher1.isReady(soundId)) kotlinx.coroutines.delay(10)
            }
            assertEquals(1, calls.get())
        } finally {
            scope1.cancel()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Even with null capability, persisted sound is served from disk with zero HTTP calls.
            val fetcher2 = SoundFetcher(http, scope2, { null }, diskCache = disk)
            fetcher2.request(soundId)
            withTimeout(5_000) {
                while (!fetcher2.isReady(soundId)) kotlinx.coroutines.delay(10)
            }
            assertEquals(1, calls.get())
            assertArrayEquals(oggBytes, fetcher2.peek(soundId)?.bytes)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun animFetcherAndCachingHttpPersistAndBypassVolatileEndpoints() = runBlocking {
        val animBytes = AnimDecoder.encode(
            KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 3,
                duration = 1.0f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1.0f,
                loop = false,
                easeInDuration = 0.1f,
                easeOutDuration = 0.1f,
                handPose = 0,
                joints = emptyList(),
            ),
        )
        val calls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse {
                calls.incrementAndGet()
                return HttpResponse(200, if ("animation_id=" in url) animBytes else "payload:$url".toByteArray())
            }

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse {
                calls.incrementAndGet()
                return HttpResponse(200, "posted".toByteArray())
            }
        }

        val assetDisk = DiskByteCache(File(tempRoot, "assets"), 1024L * 1024L)
        val downloadDisk = DiskByteCache(File(tempRoot, "downloads"), 1024L * 1024L)
        val animId = UUID.randomUUID()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val f1 = AnimFetcher(http, scope, { "https://grid.example/asset" }, diskCache = assetDisk)
            assertTrue(f1.request(animId)!!.await().isSuccess)
            assertEquals(1, calls.get())

            val f2 = AnimFetcher(http, scope, { null }, diskCache = assetDisk)
            assertTrue(f2.request(animId)!!.await().isSuccess)
            assertEquals(1, calls.get())
        } finally {
            scope.cancel()
        }

        val cachingHttp = CachingHttp(http, downloadDisk)
        val r1 = cachingHttp.get("https://map.secondlife.com/map-1-1000-1000-objects.jpg")
        val r2 = cachingHttp.get("https://map.secondlife.com/map-1-1000-1000-objects.jpg")
        assertArrayEquals(r1.body, r2.body)
        assertEquals(2, calls.get()) // +1 GET cached on 2nd call

        // Volatile / stateful endpoints bypass cache cleanly.
        cachingHttp.get("https://sim.example/cap/ExtEnvironment")
        cachingHttp.get("https://sim.example/cap/ExtEnvironment")
        assertEquals(4, calls.get())
    }

    @Test
    fun passwordStorageKeysScopeCustomGridsAndMatchMfaRules() {
        val agni = AccountKey.passwordStorageKey(Grid.AGNI.key, "Test.Resident")
        val agniAlt = AccountKey.passwordStorageKey(Grid.AGNI.key, "test resident")
        assertEquals(agni, agniAlt)
        assertTrue(agni.startsWith(AccountKey.PASSWORD_KEY_PREFIX))

        val customPrefix = AccountKey.passwordCustomPrefix("custom-mygrid")
        val customKey = AccountKey.passwordStorageKey("custom-mygrid", "Alice")
        assertTrue(customKey.startsWith(customPrefix))
        assertNotEquals(agni, customKey)
    }

    private fun minimalOggVorbisBytes(): ByteArray {
        // Minimal Ogg page wrapping a Vorbis identification header packet (channels=1, rate=44100).
        val vorbisId = ByteArray(30)
        vorbisId[0] = 1
        "vorbis".toByteArray(Charsets.US_ASCII).copyInto(vorbisId, 1)
        vorbisId[11] = 1 // channels = 1
        // 44100 little-endian = 0x0000AC44
        vorbisId[12] = 0x44
        vorbisId[13] = 0xAC.toByte()
        vorbisId[14] = 0x00
        vorbisId[15] = 0x00

        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray(Charsets.US_ASCII)) // capture_pattern
        out.write(0) // version
        out.write(0x02) // BOS flag
        repeat(8) { out.write(0) } // granule_position
        repeat(4) { out.write(0) } // bitstream_serial_number
        repeat(4) { out.write(0) } // page_sequence_number
        repeat(4) { out.write(0) } // checksum (not checked by OggInfo)
        out.write(1) // page_segments
        out.write(vorbisId.size) // segment_table[0]
        out.write(vorbisId)
        return out.toByteArray()
    }
}
