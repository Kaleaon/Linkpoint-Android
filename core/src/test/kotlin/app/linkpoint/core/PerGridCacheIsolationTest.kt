package app.linkpoint.core

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.MaterialFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PerGridCacheIsolationTest {
    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-per-grid-cache-test").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun gridCacheKeyDerivationIsDeterministicCollisionFreeAndFilesystemSafe() {
        val safePattern = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

        // Built-in presets resolve to clean canonical keys.
        assertEquals("agni", GridCacheKey.fromGrid(Grid.AGNI))
        assertEquals("aditi", GridCacheKey.fromGrid(Grid.ADITI))
        assertEquals("osgrid", GridCacheKey.fromGrid(Grid.OSGRID))
        assertEquals("kitely", GridCacheKey.fromGrid(Grid.KITELY))
        assertEquals("local", GridCacheKey.fromGrid(Grid.LOCAL))
        assertEquals("local", GridCacheKey.fromIdentity(Grid.LEGACY_MOCK_KEY))
        assertEquals(GridCacheKey.DEFAULT, GridCacheKey.fromIdentity("", ""))

        // Equivalent normalized URIs (case, default port) map to the same key.
        val customA1 = GridCacheKey.fromIdentity("custom-a", "HTTPS://MyGrid.Example:443/login/")
        val customA2 = GridCacheKey.fromIdentity("custom-a", "https://mygrid.example/login/")
        assertEquals(customA1, customA2)

        // Distinct ports, paths, schemes, and hosts never collide.
        val port8002 = GridCacheKey.fromIdentity("custom-1", "http://opensim.example:8002/")
        val port9000 = GridCacheKey.fromIdentity("custom-2", "http://opensim.example:9000/")
        val pathOne = GridCacheKey.fromIdentity("custom-3", "http://opensim.example:8002/grid1/")
        val pathTwo = GridCacheKey.fromIdentity("custom-4", "http://opensim.example:8002/grid2/")
        val httpsScheme = GridCacheKey.fromIdentity("custom-5", "https://opensim.example:8002/")
        val queryVariant = GridCacheKey.fromIdentity("custom-6", "http://opensim.example:8002/?tenant=b")

        // Path traversal and special characters are sanitized without collapsing distinct inputs.
        val traversal1 = GridCacheKey.sanitize("../../etc/passwd")
        val traversal2 = GridCacheKey.sanitize("..\\windows\\system32")
        val specialChars = GridCacheKey.fromIdentity("my grid / v2?*", "http://odd-host.example:8002/a b/../c")

        val allKeys = listOf(
            GridCacheKey.fromGrid(Grid.AGNI),
            GridCacheKey.fromGrid(Grid.ADITI),
            GridCacheKey.fromGrid(Grid.OSGRID),
            GridCacheKey.fromGrid(Grid.KITELY),
            GridCacheKey.fromGrid(Grid.LOCAL),
            GridCacheKey.DEFAULT,
            customA1,
            port8002,
            port9000,
            pathOne,
            pathTwo,
            httpsScheme,
            queryVariant,
            traversal1,
            traversal2,
            specialChars,
        )

        assertEquals("All distinct grids must produce unique cache keys", allKeys.size, allKeys.toSet().size)
        for (key in allKeys) {
            assertTrue("Key '$key' must be filesystem-safe", safePattern.matches(key))
            assertFalse("Key '$key' must not contain '..'", ".." in key)
            assertFalse("Key '$key' must not contain '/'", '/' in key)
            assertFalse("Key '$key' must not contain '\\'", '\\' in key)
        }
    }

    @Test
    fun coldLaunchPreservesExistingPerGridCacheEntries() {
        val baseDir = File(tempRoot, "cold-launch")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val payload = ByteArray(16 * 1024) { 0x42 }

        val firstRun = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )
        firstRun.textures.put("tex_cold_launch", payload)
        firstRun.sounds.put("snd_cold_launch", payload)
        assertArrayEquals(payload, firstRun.textures.get("tex_cold_launch"))
        assertArrayEquals(payload, firstRun.sounds.get("snd_cold_launch"))

        // Re-open on cold launch: existing files must survive intact (no 1L init trim wipe).
        val coldReopened = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )
        assertArrayEquals("Texture cache must survive cold launch", payload, coldReopened.textures.get("tex_cold_launch"))
        assertArrayEquals("Sound cache must survive cold launch", payload, coldReopened.sounds.get("snd_cold_launch"))
        assertEquals(1, coldReopened.textures.entryCount())
        assertEquals(1, coldReopened.sounds.entryCount())
    }

    @Test
    fun diskBucketsAndCachingHttpIsolateIdenticalKeysAcrossGrids() = runBlocking {
        val baseDir = File(tempRoot, "disk-isolation")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val customKey = GridCacheKey.fromIdentity("custom-opensim", "http://mygrid.example:8002/")

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )

        val sharedKey = "asset_${UUID.randomUUID()}"
        val agniBytes = "agni-payload-bytes".toByteArray()
        val osgridBytes = "osgrid-payload-bytes".toByteArray()
        val customBytes = "custom-grid-payload-bytes".toByteArray()

        // Store same key on Agni across all 5 disk buckets.
        manager.textures.put(sharedKey, agniBytes)
        manager.meshesAssets.put(sharedKey, agniBytes)
        manager.gltfAssets.put(sharedKey, agniBytes)
        manager.sounds.put(sharedKey, agniBytes)
        manager.downloads.put(sharedKey, agniBytes)
        assertEquals(File(File(baseDir, AssetCacheManager.GRIDS_DIR_NAME), agniKey).absolutePath, manager.rootDirectory().absolutePath)

        // Switch to OSgrid: Agni's data must not be visible.
        assertTrue(manager.switchGrid(osgridKey))
        assertNull(manager.textures.get(sharedKey))
        assertNull(manager.meshesAssets.get(sharedKey))
        assertNull(manager.gltfAssets.get(sharedKey))
        assertNull(manager.sounds.get(sharedKey))
        assertNull(manager.downloads.get(sharedKey))

        manager.textures.put(sharedKey, osgridBytes)
        manager.meshesAssets.put(sharedKey, osgridBytes)
        manager.gltfAssets.put(sharedKey, osgridBytes)
        manager.sounds.put(sharedKey, osgridBytes)
        manager.downloads.put(sharedKey, osgridBytes)

        // Switch to Custom grid and also verify CachingHttp isolation for identical URL.
        assertTrue(manager.switchGrid(customKey))
        assertNull(manager.textures.get(sharedKey))
        manager.textures.put(sharedKey, customBytes)

        val activeResponse = AtomicReference("custom-http-tile".toByteArray())
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(200, activeResponse.get())
            }

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val cachingHttp = CachingHttp(http, manager.downloads)
        val tileUrl = "http://tiles.example/map-1-1000-1000-objects.jpg"
        assertArrayEquals("custom-http-tile".toByteArray(), cachingHttp.get(tileUrl).body)
        assertEquals(1, httpCalls.get())

        // Switch back to Agni: same tileUrl must miss OSgrid/custom cache and fetch Agni's body.
        assertTrue(manager.switchGrid(agniKey))
        activeResponse.set("agni-http-tile".toByteArray())
        assertArrayEquals("agni-http-tile".toByteArray(), cachingHttp.get(tileUrl).body)
        assertEquals(2, httpCalls.get())
        // Second call on Agni hits Agni's disk cache.
        activeResponse.set("should-not-be-fetched".toByteArray())
        assertArrayEquals("agni-http-tile".toByteArray(), cachingHttp.get(tileUrl).body)
        assertEquals(2, httpCalls.get())

        // Verify all 3 grids retained their own distinct payloads.
        assertArrayEquals(agniBytes, manager.textures.get(sharedKey))
        assertTrue(manager.switchGrid(osgridKey))
        assertArrayEquals(osgridBytes, manager.textures.get(sharedKey))
        assertTrue(manager.switchGrid(customKey))
        assertArrayEquals(customBytes, manager.textures.get(sharedKey))
        assertArrayEquals("custom-http-tile".toByteArray(), cachingHttp.get(tileUrl).body)
        assertEquals(2, httpCalls.get())
    }

    @Test
    fun assetFetchersIsolateSameUuidAcrossGridSwitches() = runBlocking {
        val baseDir = File(tempRoot, "fetcher-isolation")
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 32L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
        )
        val sharedId = UUID.randomUUID()
        val agniAnim = encodeAnim(duration = 1.5f)
        val localAnim = encodeAnim(duration = 4.25f)
        val agniOgg = minimalOggVorbisBytes(sampleRate = 44_100)
        val localOgg = minimalOggVorbisBytes(sampleRate = 22_050)
        val agniMatJson = """{"asset":{"version":"2.0"},"materials":[{"pbrMetallicRoughness":{"metallicFactor":0.2}}]}"""
        val localMatJson = """{"asset":{"version":"2.0"},"materials":[{"pbrMetallicRoughness":{"metallicFactor":0.8}}]}"""
        val agniMat = "{'version':'1.1','type':'GLTF 2.0','data':'$agniMatJson'}".toByteArray(Charsets.UTF_8)
        val localMat = "{'version':'1.1','type':'GLTF 2.0','data':'$localMatJson'}".toByteArray(Charsets.UTF_8)

        val activeGrid = AtomicReference("agni")
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                val isAgni = activeGrid.get() == "agni"
                val bytes = when {
                    "animation_id=" in url -> if (isAgni) agniAnim else localAnim
                    "sound_id=" in url -> if (isAgni) agniOgg else localOgg
                    "material_id=" in url -> if (isAgni) agniMat else localMat
                    else -> ByteArray(0)
                }
                return HttpResponse(200, bytes)
            }

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val animFetcher = AnimFetcher(http, scope, { "https://sim.example/asset" }, diskCache = manager.meshesAssets)
            val soundFetcher = SoundFetcher(http, scope, { "https://sim.example/asset" }, diskCache = manager.sounds)
            val matFetcher = MaterialFetcher(http, scope, { "https://sim.example/asset" }, diskCache = manager.gltfAssets)

            // Fetch on Agni.
            val a1 = animFetcher.request(sharedId)!!.await().getOrThrow()
            assertEquals(1.5f, a1.duration, 0.01f)
            soundFetcher.request(sharedId)
            withTimeout(5_000) { while (!soundFetcher.isReady(sharedId)) delay(10) }
            assertEquals(44_100, soundFetcher.peek(sharedId)!!.info.sampleRate)
            val m1 = matFetcher.request(sharedId)!!.await().getOrThrow()
            assertEquals(0.2f, m1.metallicFactor, 0.001f)

            // Switch to LocalGrid: clear in-memory fetchers + switch AssetCacheManager.
            activeGrid.set("local")
            animFetcher.clear()
            soundFetcher.clear()
            matFetcher.clear()
            assertTrue(manager.switchGrid(GridCacheKey.fromGrid(Grid.LOCAL)))

            val a2 = animFetcher.request(sharedId)!!.await().getOrThrow()
            assertEquals(4.25f, a2.duration, 0.01f)
            soundFetcher.request(sharedId)
            withTimeout(5_000) { while (!soundFetcher.isReady(sharedId)) delay(10) }
            assertEquals(22_050, soundFetcher.peek(sharedId)!!.info.sampleRate)
            val m2 = matFetcher.request(sharedId)!!.await().getOrThrow()
            assertEquals(0.8f, m2.metallicFactor, 0.001f)
            assertNotEquals(a1.duration, a2.duration)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun backgroundEngineResetPreventsPendingWritesLeakingAcrossGridSwitch() = runBlocking {
        val baseDir = File(tempRoot, "bg-switch")
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 32L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = BackgroundAssetCacheEngine(
            cacheManager = manager,
            scope = scope,
            sweepIntervalMs = 60_000L,
        )
        try {
            engine.start()
            val key = "shared_gltf_key"
            val agniData = "agni-gltf-data".toByteArray()
            val osgridData = "osgrid-gltf-data".toByteArray()

            engine.cacheGltfAsset(key, agniData)
            // Reset pending writes right before switching grids so stale writes never hit OSgrid.
            engine.resetPendingWrites()
            assertTrue(manager.switchGrid(GridCacheKey.fromGrid(Grid.OSGRID)))

            // Pending reader and disk cache on OSgrid must not see Agni's data.
            assertNull(engine.getCachedGltfAsset(key))

            engine.cacheGltfAsset(key, osgridData)
            engine.flushPendingWrites()
            assertArrayEquals(osgridData, engine.getCachedGltfAsset(key))
        } finally {
            engine.stop()
            scope.cancel()
        }
    }

    @Test
    fun clearingSingleGridPreservesOtherGridsAndClearAllGridsCleansLegacyDirs() {
        val baseDir = File(tempRoot, "clear-isolation")
        // Seed a legacy un-namespaced bucket directory directly under baseDir.
        val legacyTextures = File(baseDir, CacheBucket.TEXTURES.dirName).apply { mkdirs() }
        val legacyFile = File(legacyTextures, "legacy.dat").apply { writeBytes(ByteArray(512) { 9 }) }
        assertTrue(legacyFile.exists())

        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )

        val agniPayload = ByteArray(4096) { 1 }
        val aditiPayload = ByteArray(8192) { 2 }
        manager.textures.put("k", agniPayload)
        assertTrue(manager.switchGrid(aditiKey))
        manager.textures.put("k", aditiPayload)

        // Overview should reflect both active grid bytes and combined all-grids bytes.
        val beforeClear = manager.overview()
        assertEquals(aditiKey, beforeClear.activeGridKey)
        assertEquals(8192L, beforeClear.totalBytesUsed)
        assertEquals(8192L + 4096L, beforeClear.allGridsBytesUsed)
        assertEquals(2, beforeClear.cachedGridCount)

        // Clearing active grid (Aditi) must NOT delete Agni's cache.
        manager.clearAll()
        assertNull(manager.textures.get("k"))
        assertTrue(manager.switchGrid(agniKey))
        assertArrayEquals("Agni cache must remain intact after clearing Aditi", agniPayload, manager.textures.get("k"))

        // Re-seed Aditi and verify clearGrid(aditiKey) leaves Agni intact.
        assertTrue(manager.switchGrid(aditiKey))
        manager.textures.put("k", aditiPayload)
        assertTrue(manager.switchGrid(agniKey))
        manager.clearGrid(aditiKey)
        assertArrayEquals(agniPayload, manager.textures.get("k"))
        assertTrue(manager.switchGrid(aditiKey))
        assertNull(manager.textures.get("k"))

        // Seed both grids again, then clearAllGrids() must wipe all grids AND legacy un-namespaced dirs.
        manager.textures.put("k", aditiPayload)
        assertTrue(manager.switchGrid(agniKey))
        manager.textures.put("k", agniPayload)
        manager.clearAllGrids()

        val afterClearAll = manager.overview()
        assertEquals(0L, afterClearAll.totalBytesUsed)
        assertEquals(0L, afterClearAll.allGridsBytesUsed)
        assertFalse("Legacy un-namespaced directory must be removed by clearAllGrids()", legacyTextures.exists())
        assertTrue(manager.switchGrid(aditiKey))
        assertNull(manager.textures.get("k"))
    }

    @Test
    fun switchGridWithDeferredIndexingPreservesIsolationAndIndexesTargetGrid() {
        val root = File(tempRoot, "deferred-switch-grid")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val agniPayload = ByteArray(1024) { 0x11 }
        val osgridPayload = ByteArray(2048) { 0x22 }

        // Seed both grids on disk in an initial session.
        val seeder = AssetCacheManager(
            initialRootDir = root,
            initialTotalLimitBytes = 64L * 1024L * 1024L,
            initialGridKey = agniKey,
        )
        seeder.textures.putImmediate("shared-key", agniPayload)
        assertTrue(seeder.switchGrid(osgridKey))
        seeder.textures.putImmediate("shared-key", osgridPayload)

        // Cold-launch with eagerScan = false on Agni (like ViewerHost).
        val manager = AssetCacheManager(
            initialRootDir = root,
            initialTotalLimitBytes = 64L * 1024L * 1024L,
            initialGridKey = agniKey,
            eagerScan = false,
        )
        assertFalse("Initial grid should defer indexing when eagerScan = false", manager.textures.isIndexed())
        assertEquals(0, manager.textures.entryCount())

        // No-op switch to the same grid must preserve deferred-indexing state.
        assertFalse(manager.switchGrid(agniKey))
        assertFalse(manager.textures.isIndexed())

        // Direct lookup before indexing still reads Agni's file from disk without leaking OSgrid.
        assertArrayEquals(agniPayload, manager.textures.get("shared-key"))

        // Switching to OSgrid indexes OSgrid's directory and isolates it from Agni.
        assertTrue(manager.switchGrid(osgridKey))
        assertTrue("switchGrid should index the target grid directory", manager.textures.isIndexed())
        assertEquals(1, manager.textures.entryCount())
        assertEquals(osgridPayload.size.toLong(), manager.textures.bytesUsed())
        assertArrayEquals(osgridPayload, manager.textures.get("shared-key"))

        // Switching back to Agni indexes Agni's untouched directory and serves Agni's payload.
        assertTrue(manager.switchGrid(agniKey))
        assertTrue(manager.textures.isIndexed())
        assertEquals(1, manager.textures.entryCount())
        assertEquals(agniPayload.size.toLong(), manager.textures.bytesUsed())
        assertArrayEquals(agniPayload, manager.textures.get("shared-key"))
    }

    @Test
    fun switchingFromCustomGridToAgniBeforeClearGridDeletesCustomDirectoryRecursively() {
        val baseDir = File(tempRoot, "delete-custom-grid")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val customKey = GridCacheKey.fromIdentity("custom-opensim", "http://custom-delete.example:8002/")
        val agniPayload = ByteArray(2048) { 0x33 }
        val customPayload = ByteArray(4096) { 0x44 }

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )
        manager.textures.putImmediate("agni-tex", agniPayload)

        assertTrue(manager.switchGrid(customKey))
        manager.textures.putImmediate("custom-tex", customPayload)
        manager.sounds.putImmediate("custom-snd", customPayload)
        val customDir = File(File(baseDir, AssetCacheManager.GRIDS_DIR_NAME), customKey)
        assertTrue("Custom grid directory must exist while active", customDir.isDirectory)

        // Calling clearGrid while custom grid is still active empties buckets but leaves the directory.
        manager.clearGrid(customKey)
        assertTrue("Active grid directory remains on disk when cleared while active", customDir.isDirectory)
        manager.textures.putImmediate("custom-tex", customPayload)

        // Switching to Agni first allows clearGrid(customKey) to take the inactive branch and remove the directory.
        assertTrue(manager.switchGrid(agniKey))
        manager.clearGrid(customKey)
        assertFalse("Removed custom grid directory must be recursively deleted once inactive", customDir.exists())

        val overview = manager.overview()
        assertEquals(agniKey, overview.activeGridKey)
        assertEquals(1, overview.cachedGridCount)
        assertEquals(agniPayload.size.toLong(), overview.totalBytesUsed)
        assertEquals(agniPayload.size.toLong(), overview.allGridsBytesUsed)
        assertArrayEquals("Agni cached data must remain intact", agniPayload, manager.textures.get("agni-tex"))
    }

    private fun encodeAnim(duration: Float): ByteArray = AnimDecoder.encode(
        KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 3,
            duration = duration,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = duration,
            loop = false,
            easeInDuration = 0.1f,
            easeOutDuration = 0.1f,
            handPose = 0,
            joints = emptyList(),
        ),
    )

    private fun minimalOggVorbisBytes(sampleRate: Int): ByteArray {
        val vorbisId = ByteArray(30)
        vorbisId[0] = 1
        "vorbis".toByteArray(Charsets.US_ASCII).copyInto(vorbisId, 1)
        vorbisId[11] = 1
        vorbisId[12] = (sampleRate and 0xFF).toByte()
        vorbisId[13] = ((sampleRate ushr 8) and 0xFF).toByte()
        vorbisId[14] = ((sampleRate ushr 16) and 0xFF).toByte()
        vorbisId[15] = ((sampleRate ushr 24) and 0xFF).toByte()

        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(0x02)
        repeat(8) { out.write(0) }
        repeat(4) { out.write(0) }
        repeat(4) { out.write(0) }
        repeat(4) { out.write(0) }
        out.write(1)
        out.write(vorbisId.size)
        out.write(vorbisId)
        return out.toByteArray()
    }
}
