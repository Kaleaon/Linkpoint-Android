package app.linkpoint.core

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class TierAwareAssetCacheTrimTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun capabilityAssetCacheNormalTrimEvictsOldestHalfWhilePreservingHotInFlightFailuresAndDisk() = runBlocking {
        val inFlightId = UUID.randomUUID()
        val failedId = UUID.randomUUID()
        val inFlightEntered = CompletableDeferred<Unit>()
        val releaseInFlight = CompletableDeferred<Unit>()
        val httpGets = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpGets.incrementAndGet()
                val idStr = url.substringAfter("asset_id=").substringBefore('&')
                return when (UUID.fromString(idStr)) {
                    inFlightId -> {
                        val _ = inFlightEntered.complete(Unit)
                        releaseInFlight.await()
                        HttpResponse(200, ByteArray(100) { 0x11 })
                    }

                    failedId -> HttpResponse(500, ByteArray(0))

                    else -> HttpResponse(200, ByteArray(100) { 0x22 })
                }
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

        val cacheDir = Files.createTempDirectory("linkpoint-cap-trim-tier").toFile()
        val scope = liveIoTestScope()
        try {
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 1024L * 1024L)
            // Ceiling = 400 bytes (4 entries of 100 bytes). NORMAL target = 200 bytes (2 entries).
            val cache = CapabilityAssetCache<ByteArray>(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "asset_id",
                label = "TestAsset",
                diskCache = diskCache,
                cacheKeyPrefix = "test_asset",
                maxCachedBytes = 400L,
                sizeOf = { it.size.toLong() },
                decode = { it },
            )

            val ids = List(4) { UUID.randomUUID() }
            for (id in ids) {
                val _ = withTimeout(5_000L) { cache.request(id)!!.await().getOrThrow() }
            }
            // Record a transient failure cooldown.
            assertTrue(withTimeout(5_000L) { cache.request(failedId)!!.await() }.isFailure)
            assertNotNull(cache.failure(failedId))

            // Start an in-flight download before trimming.
            val inFlightDeferred = cache.request(inFlightId)!!
            withTimeout(5_000L) { inFlightEntered.await() }

            // MODERATE trim is a no-op.
            cache.trimMemory(MemoryTrimTier.MODERATE)
            for (id in ids) {
                assertNotNull("MODERATE trim must retain cached entries", cache.peek(id))
            }

            // Touch ids[0] so LRU order becomes [ids[1], ids[2], ids[3], ids[0]].
            assertNotNull(cache.peek(ids[0]))

            // NORMAL trim evicts oldest entries (ids[1], ids[2]) down to 50% (200 bytes), retaining hot ids[3], ids[0].
            cache.trimMemory(MemoryTrimTier.NORMAL)
            assertNull("Oldest entry ids[1] must be evicted on NORMAL", cache.peek(ids[1]))
            assertNull("Second oldest entry ids[2] must be evicted on NORMAL", cache.peek(ids[2]))
            assertNotNull("Hot entry ids[3] must be retained on NORMAL", cache.peek(ids[3]))
            assertNotNull("Most-recently-accessed entry ids[0] must be retained on NORMAL", cache.peek(ids[0]))
            assertNotNull("Failure cooldown must be preserved on NORMAL", cache.failure(failedId))
            assertTrue("In-flight request must remain active across NORMAL trim", !inFlightDeferred.isCompleted)

            // Evicted entry reloads from disk cache with zero additional HTTP GETs.
            val getsBeforeReload = httpGets.get()
            val _ = withTimeout(5_000L) { cache.request(ids[1])!!.await().getOrThrow() }
            assertEquals("Disk cache must satisfy evicted entry without HTTP", getsBeforeReload, httpGets.get())

            // AGGRESSIVE trim clears all completed RAM entries while preserving in-flight request.
            cache.trimMemory(MemoryTrimTier.AGGRESSIVE)
            for (id in ids) {
                assertNull("AGGRESSIVE trim must evict all completed entries", cache.peek(id))
            }
            assertTrue("In-flight request must remain active across AGGRESSIVE trim", !inFlightDeferred.isCompleted)

            val _ = releaseInFlight.complete(Unit)
            val completedInFlight = withTimeout(5_000L) { inFlightDeferred.await().getOrThrow() }
            assertEquals(100, completedInFlight.size)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun meshFetcherNormalTrimEvictsOldestHalfAndRetainsHotEntriesAndMetadataWhileAggressiveClearsAll() = runBlocking {
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, byteArrayOf(1, 2, 3, 4))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val scope = liveIoTestScope()
        try {
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetMesh2" },
                maxRawCacheBytes = 1024L * 1024L,
                maxDecodedEntries = 4,
                maxDecodedCacheBytes = 4L * 1024 * 1024,
            )
            val failDecodeIds = HashSet<UUID>()
            fetcher.meshDecoder = { _, _, _ ->
                if (failDecodeIds.isNotEmpty()) {
                    throw IOException("decode error")
                }
                syntheticDecodedMesh()
            }

            val ids = List(4) { UUID.randomUUID() }
            for (id in ids) {
                val _ = withTimeout(5_000L) { fetcher.request(id, "high_lod")!!.await().getOrThrow() }
            }
            val failedId = UUID.randomUUID()
            val _ = failDecodeIds.add(failedId)
            assertTrue(withTimeout(5_000L) { fetcher.request(failedId, "high_lod")!!.await() }.isFailure)
            failDecodeIds.clear()
            assertNotNull(fetcher.failure(failedId))

            // Touch ids[0] so hot entries are ids[3] and ids[0].
            assertNotNull(fetcher.peekNonBlocking(ids[0], "high_lod"))

            fetcher.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(4, fetcher.decodedMapEntryCount)

            fetcher.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals("NORMAL trim must reduce decoded entries to 50% (2)", 2, fetcher.decodedMapEntryCount)
            assertNull(fetcher.peekCached(ids[1], "high_lod"))
            assertNull(fetcher.peekCached(ids[2], "high_lod"))
            assertNotNull(fetcher.peekCached(ids[3], "high_lod"))
            assertNotNull(fetcher.peekCached(ids[0], "high_lod"))
            assertNotNull("Retained hot mesh must keep metadata", fetcher.peekTriangleCount(ids[0]))
            assertNull("Evicted mesh metadata must be pruned", fetcher.peekTriangleCount(ids[1]))
            assertNotNull("Decode failure cooldown must survive NORMAL trim", fetcher.failure(failedId))

            fetcher.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, fetcher.decodedMapEntryCount)
            assertEquals(0, fetcher.metadataEntryCount)
            assertNull(fetcher.failure(failedId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun legacyMaterialSoundAndSettingsFetchersRespectModerateNormalAndAggressiveTiers() = runBlocking {
        val oggBytes = buildMinimalOggVorbisBytes()
        val skyXml = EnvironmentSerializer.toSettingsAssetXml(
            EnvironmentSerializer.skyToLlsd(RegionEnvironment.FALLBACK.sample(7200.0).sky, "Tier Trim Sky"),
        ).toByteArray(Charsets.UTF_8)
        val matBytes = "{'version':'1.1','type':'GLTF 2.0','data':'{\"asset\":{\"version\":\"2.0\"},\"materials\":[{\"pbrMetallicRoughness\":{\"metallicFactor\":0.5}}]}'}"
            .toByteArray(Charsets.UTF_8)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                "sound_id=" in url -> HttpResponse(200, oggBytes)
                "settings_id=" in url -> HttpResponse(200, skyXml)
                "material_id=" in url -> HttpResponse(200, matBytes)
                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, "<llsd><array></array></llsd>".toByteArray(Charsets.UTF_8))
        }

        val scope = liveIoTestScope()
        try {
            val cap = { "https://sim.example/ViewerAsset" }

            // LegacyMaterialFetcher: maxEntries = 4 -> NORMAL trims to 2, AGGRESSIVE trims to 0.
            val legacy = LegacyMaterialFetcher(http, scope, cap, maxEntries = 4, batchDelayMs = 0L)
            val legacyIds = List(4) { UUID.randomUUID() }
            for (id in legacyIds) {
                legacy.put(id, LegacyMaterial(normMap = id))
            }
            assertNotNull(legacy.peek(legacyIds[0])) // promote legacyIds[0] to MRU
            legacy.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(4, legacy.cachedCount)
            legacy.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(2, legacy.cachedCount)
            assertNull(legacy.peek(legacyIds[1]))
            assertNull(legacy.peek(legacyIds[2]))
            assertNotNull(legacy.peek(legacyIds[3]))
            assertNotNull(legacy.peek(legacyIds[0]))
            legacy.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, legacy.cachedCount)

            // SoundFetcher: maxCacheBytes = 4 * oggBytes.size -> NORMAL trims to 2 sounds.
            val sound = SoundFetcher(http, scope, cap, maxCacheBytes = oggBytes.size.toLong() * 4L)
            val soundIds = List(4) { UUID.randomUUID() }
            for (id in soundIds) {
                val _ = withTimeout(5_000L) { sound.fetch(id).getOrThrow() }
            }
            sound.trimMemory(MemoryTrimTier.MODERATE)
            for (id in soundIds) {
                assertNotNull(sound.peek(id))
            }
            assertNotNull(sound.peek(soundIds[0])) // promote soundIds[0] to MRU
            sound.trimMemory(MemoryTrimTier.NORMAL)
            assertNull(sound.peek(soundIds[1]))
            assertNull(sound.peek(soundIds[2]))
            assertNotNull(sound.peek(soundIds[3]))
            assertNotNull(sound.peek(soundIds[0]))
            sound.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertNull(sound.peek(soundIds[0]))
            assertNull(sound.peek(soundIds[3]))

            // MaterialFetcher: cap = 4 * estimated bytes -> NORMAL trims to 2, AGGRESSIVE trims to 0.
            val matSize = MaterialFetcher.estimateMaterialBytes(app.linkpoint.core.scene.GltfMaterial.parseAsset(matBytes))
            val materials = MaterialFetcher(http, scope, cap, maxCachedBytes = matSize * 4L)
            val matIds = List(4) { UUID.randomUUID() }
            for (id in matIds) {
                val _ = withTimeout(5_000L) { materials.request(id)!!.await().getOrThrow() }
            }
            assertNotNull(materials.peek(matIds[0]))
            materials.trimMemory(MemoryTrimTier.NORMAL)
            assertNull(materials.peek(matIds[1]))
            assertNull(materials.peek(matIds[2]))
            assertNotNull(materials.peek(matIds[3]))
            assertNotNull(materials.peek(matIds[0]))
            materials.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertNull(materials.peek(matIds[0]))
            assertNull(materials.peek(matIds[3]))

            // SettingsAssetFetcher: Sky estimate = 2048 bytes -> cap 8192 bytes (4 entries), NORMAL -> 4096 (2 entries).
            val settings = SettingsAssetFetcher(http, scope, cap, maxCachedBytes = 8_192L)
            assertEquals(8_192L, settings.maxCachedBytes)
            val settingIds = List(4) { UUID.randomUUID() }
            for (id in settingIds) {
                val _ = withTimeout(5_000L) { settings.fetch(id) }
            }
            settings.trimMemory(MemoryTrimTier.MODERATE)
            for (id in settingIds) {
                assertNotNull(settings.peek(id))
            }
            assertNotNull(settings.peek(settingIds[0])) // promote settingIds[0] to MRU
            settings.trimMemory(MemoryTrimTier.NORMAL)
            assertNull(settings.peek(settingIds[1]))
            assertNull(settings.peek(settingIds[2]))
            assertNotNull(settings.peek(settingIds[3]))
            assertNotNull(settings.peek(settingIds[0]))

            // updateCacheLimits shrinks cap and immediately evicts oldest entries.
            settings.updateCacheLimits(2_048L)
            assertEquals(2_048L, settings.maxCachedBytes)
            assertNull(settings.peek(settingIds[3]))
            assertNotNull(settings.peek(settingIds[0]))

            settings.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertNull(settings.peek(settingIds[0]))

            // ViewerSession wires initialSettingsAssetCacheBytes into session.settingsAssets.
            val session = ViewerSession(
                http = http,
                scope = scope,
                initialSettingsAssetCacheBytes = 512L * 1024L,
                logoutTimeoutMs = 100L,
            )
            assertEquals(512L * 1024L, session.settingsAssets.maxCachedBytes)
        } finally {
            scope.cancel()
        }
    }

    private fun syntheticDecodedMesh(): LlMesh.Decoded = LlMesh.Decoded(
        lod = "high_lod",
        faces = listOf(
            MeshFace(
                faceIndex = 0,
                positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            ),
        ),
        hasSkin = false,
        skin = null,
    )

    private fun buildMinimalOggVorbisBytes(): ByteArray {
        val vorbisId = ByteArray(30)
        vorbisId[0] = 1
        "vorbis".toByteArray(Charsets.US_ASCII).copyInto(vorbisId, 1)
        vorbisId[11] = 1
        vorbisId[12] = (44100 and 0xFF).toByte()
        vorbisId[13] = ((44100 ushr 8) and 0xFF).toByte()
        vorbisId[14] = ((44100 ushr 16) and 0xFF).toByte()
        vorbisId[15] = ((44100 ushr 24) and 0xFF).toByte()
        val page = ByteArray(27 + 1 + vorbisId.size)
        "OggS".toByteArray(Charsets.US_ASCII).copyInto(page, 0)
        page[4] = 0
        page[5] = 0x06
        page[6] = (44100 and 0xFF).toByte()
        page[7] = ((44100 ushr 8) and 0xFF).toByte()
        page[26] = 1
        page[27] = vorbisId.size.toByte()
        vorbisId.copyInto(page, 28)
        return page
    }
}
