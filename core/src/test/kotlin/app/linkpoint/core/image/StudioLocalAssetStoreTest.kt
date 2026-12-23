package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

class StudioLocalAssetStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun patternedRgba(width: Int, height: Int, alpha: Int = 255): ByteArray {
        val out = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                out[i] = ((x * 7 + y * 3) and 0xFF).toByte()
                out[i + 1] = ((x * 11 + y * 5) and 0xFF).toByte()
                out[i + 2] = ((x * 13 + y * 17) and 0xFF).toByte()
                out[i + 3] = alpha.toByte()
            }
        }
        return out
    }

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())
    }

    @Test
    fun `persists PNG and JSON manifest and reloads identical synthetic UUIDs with lazy mip re-hydration`() {
        val projectDir = tempFolder.newFolder("offline_project")
        val rgba = patternedRgba(32, 16, alpha = 180)

        val store1 = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val (entry, evicted) = store1.register(
            displayName = "Stained Glass",
            width = 32,
            height = 16,
            rgbaBottomUp = rgba,
            hasAlpha = true,
        )
        assertTrue(evicted.isEmpty())
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        assertTrue("Manifest file must exist on disk", store1.manifestFile.isFile)
        assertTrue("PNG file must exist on disk", store1.pngFileFor(entry.id).isFile)

        val persistedPngBytes = store1.readPngBytes(entry.id)
        assertNotNull(persistedPngBytes)
        assertTrue(persistedPngBytes!!.size > 32)
        // Verify PNG magic signature
        assertEquals(0x89.toByte(), persistedPngBytes[0])
        assertEquals(0x50.toByte(), persistedPngBytes[1])
        assertEquals(0x4E.toByte(), persistedPngBytes[2])
        assertEquals(0x47.toByte(), persistedPngBytes[3])

        // Simulate app restart by constructing a brand-new store instance pointing at the same projectDir.
        val store2 = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1, store2.size)
        // Lazy hydration: nothing decoded into RAM on startup.
        assertEquals(0, store2.residentEntryCount)
        assertEquals(0L, store2.totalResidentBytes)
        assertFalse(store2.isHydrated(entry.id))

        val reloadedMeta = store2.get(entry.id)
        assertNotNull(reloadedMeta)
        assertEquals(entry.id, reloadedMeta!!.id)
        assertEquals("Stained Glass", reloadedMeta.displayName)
        assertEquals(32, reloadedMeta.width)
        assertEquals(16, reloadedMeta.height)
        assertTrue(reloadedMeta.hasAlpha)

        // Resolve triggers lazy re-hydration from disk PNG into a valid RGBA8 mip chain.
        val hydrated = store2.resolveTextureData(entry.id)
        assertNotNull(hydrated)
        assertEquals(32, hydrated!!.width)
        assertEquals(16, hydrated.height)
        assertTrue(hydrated.hasAlpha)
        assertEquals(TexturePixelFormat.RGBA8, hydrated.pixelFormat)
        assertEquals(hydrated.expectedGpuMipLevels(), hydrated.levels.size)
        assertArrayEquals(rgba, hydrated.levels[0])
        assertTrue(store2.isHydrated(entry.id))
        assertEquals(1, store2.residentEntryCount)
        assertTrue(store2.totalResidentBytes > 0L)
    }

    @Test
    fun `CONSTRAINED tier caps dimensions and evicts cold LRU mip chains while retaining disk files`() {
        val projectDir = tempFolder.newFolder("constrained_project")
        val store = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(256, store.maxDimension)
        assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES, store.maxEntries)
        assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES, store.maxTotalBytes)

        // Register 10 textures (exceeding CONSTRAINED maxEntries = 8), including an oversized 512x512 input.
        val registeredIds = ArrayList<UUID>()
        for (i in 0 until 10) {
            val dim = if (i == 0) 512 else 64
            val (entry, _) = store.register(
                displayName = "Tile $i",
                width = dim,
                height = dim,
                rgbaBottomUp = patternedRgba(dim, dim),
                hasAlpha = false,
            )
            if (i == 0) {
                assertEquals("512px input must downsample to 256px on CONSTRAINED", 256, entry.width)
                assertEquals(256, entry.height)
            }
            val _ = registeredIds.add(entry.id)
        }

        // All 10 remain persisted on disk and listed in metadata.
        assertEquals(10, store.size)
        for (id in registeredIds) {
            assertTrue("PNG for $id must remain on disk after LRU eviction", store.pngFileFor(id).isFile)
        }
        // Resident RAM cache strictly respects CONSTRAINED caps.
        assertTrue(
            "Resident entries (${store.residentEntryCount}) must be <= ${LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES}",
            store.residentEntryCount <= LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES,
        )
        assertTrue(
            "Resident bytes (${store.totalResidentBytes}) must be <= ${LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES}",
            store.totalResidentBytes <= LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
        )

        // Normal trim halves resident entry count without deleting disk files.
        val normalTrim = store.trimMemory(aggressive = false)
        assertTrue(normalTrim.evictedTextureIds.isNotEmpty())
        assertTrue(store.residentEntryCount <= LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES / 2)
        assertEquals(10, store.size)

        // Aggressive trim evicts all resident mip chains from RAM while retaining all 10 PNGs on disk.
        val aggressiveTrim = store.trimMemory(aggressive = true)
        assertTrue(aggressiveTrim.evictedTextureIds.isNotEmpty())
        assertEquals(0, store.residentEntryCount)
        assertEquals(0L, store.totalResidentBytes)
        assertEquals(10, store.size)
        for (id in registeredIds) {
            assertTrue(store.pngFileFor(id).isFile)
        }

        // Cold entry re-hydrates lazily on demand after aggressive trim.
        val rehydrated = store.resolveTextureData(registeredIds.first())
        assertNotNull(rehydrated)
        assertEquals(256, rehydrated!!.width)
        assertEquals(256, rehydrated.height)
        assertEquals(1, store.residentEntryCount)
    }

    @Test
    fun `rejects oversized PNG files on disk exceeding CONSTRAINED 16 MiB bound`() {
        val projectDir = tempFolder.newFolder("bounded_rehydrate")
        val store = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val (entry, _) = store.register(
            displayName = "Bounded",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16),
            hasAlpha = false,
        )
        val _ = store.trimMemory(aggressive = true)

        // Inflate the on-disk file past CONSTRAINED_MAX_INPUT_BYTES (16 MiB).
        val pngFile = store.pngFileFor(entry.id)
        RandomAccessFile(pngFile, "rw").use { raf ->
            raf.setLength(StudioLocalAssetStore.CONSTRAINED_MAX_INPUT_BYTES + 1024L)
        }

        assertNull("Oversized disk PNG must be rejected by readPngBytes", store.readPngBytes(entry.id))
        assertNull("Oversized disk PNG must be rejected during lazy re-hydration", store.resolveTextureData(entry.id))
    }

    @Test
    fun `ViewerSession logout clears online face bindings without deleting persisted studio project assets`() = runTest {
        val projectDir = tempFolder.newFolder("session_logout_project")
        val studioStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val (persistedEntry, _) = studioStore.register(
            displayName = "Cobblestone",
            width = 32,
            height = 32,
            rgbaBottomUp = patternedRgba(32, 32),
            hasAlpha = false,
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(
                http = stubHttp(),
                scope = scope,
                studioLocalAssets = studioStore,
            )
            val primLocalId = 777L
            val originalServerTex = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = primLocalId,
                    fullId = UUID.randomUUID(),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                    textures = TextureEntry(
                        default = FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            )

            // Bind the persisted studio texture onto a live prim face.
            assertTrue(session.applyLocalTextureOverride(primLocalId, 0, persistedEntry.id))
            assertNotNull(session.localTextures.bindingForFace(primLocalId, 0))
            assertEquals(persistedEntry.id, session.scene.get(primLocalId)?.textures?.face(0)?.textureId)

            // Trigger ViewerSession teardown() (same teardown path executed on logout/disconnect).
            session.triggerTransientDisconnectForTesting()

            // Online face binding is cleared, but persisted studio project texture & files remain intact.
            assertNull(session.localTextures.bindingForFace(primLocalId, 0))
            assertEquals(1, studioStore.size)
            assertNotNull(studioStore.get(persistedEntry.id))
            assertTrue(studioStore.pngFileFor(persistedEntry.id).isFile)
            assertTrue(studioStore.manifestFile.isFile)
            assertNotNull(studioStore.resolveTextureData(persistedEntry.id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `packet guards reject persisted synthetic local UUIDs on ObjectImage and ModifyMaterialParams paths`() {
        val projectDir = tempFolder.newFolder("packet_guard_project")
        val studioStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val (entry, _) = studioStore.register(
            displayName = "Secret Draft",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16),
            hasAlpha = false,
        )
        // Reload from disk to verify persisted synthetic UUID still triggers every guard.
        val reloadedStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val persistedId = reloadedStore.activeEntries.value.single().id
        assertEquals(entry.id, persistedId)
        assertTrue(LocalTextureRegistry.isLocalTextureId(persistedId))

        // 1. ObjectImage sanitization via LocalTextureRegistry.sanitizeForSimulator
        val originalServerTex = UUID.randomUUID()
        val registry = LocalTextureRegistry(externalTextureExists = reloadedStore::contains)
        assertTrue(registry.bindFace(42L, 0, persistedId, originalServerTex))
        val dirtyEntry = TextureEntry(
            default = FaceAppearance(persistedId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(0 to FaceAppearance(persistedId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
        )
        val sanitized = registry.sanitizeForSimulator(42L, dirtyEntry)
        assertFalse(
            "Sanitized ObjectImage TextureEntry must never contain synthetic local UUIDs",
            LocalTextureRegistry.containsSyntheticUuid(sanitized),
        )
        assertEquals(originalServerTex, sanitized.face(0).textureId)

        // 2. ModifyMaterialParams guards via MaterialWriter (both Modify glTF JSON and Apply assetId)
        val writer = MaterialWriter(http = stubHttp(), capability = { "https://example.invalid/ModifyMaterialParams" })
        val objectId = UUID.randomUUID()
        val gltfWithSyntheticUuid = """{"images":[{"uri":"$persistedId"}]}"""
        assertFalse(
            "MaterialWriter.queueModify must reject gltf_json embedding a persisted synthetic UUID",
            writer.queueModify(objectId, 0, gltfWithSyntheticUuid),
        )
        assertFalse(
            "MaterialWriter.queueApply must reject a persisted synthetic UUID as asset_id",
            writer.queueApply(objectId, 0, persistedId),
        )
        assertEquals(0, writer.pendingCount)

        // Confirm valid server UUID still succeeds.
        assertTrue(writer.queueApply(objectId, 0, originalServerTex))
        assertEquals(1, writer.pendingCount)
        assertTrue(File(projectDir, StudioLocalAssetStore.ASSETS_SUBDIR).isDirectory)
    }

    @Test
    fun `totalBytesOnDisk reports persisted PNG and manifest bytes and reclaimOrphanTempBytes removes only tmp files`() {
        val projectDir = tempFolder.newFolder("disk_accounting_project")
        val store = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(0L, store.totalBytesOnDisk())

        val (entry, _) = store.register(
            displayName = "Brick Wall",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16),
            hasAlpha = false,
        )
        val pngFile = store.pngFileFor(entry.id)
        val manifestFile = store.manifestFile
        val expectedPersistedBytes = pngFile.length() + manifestFile.length()
        assertTrue(expectedPersistedBytes > 0L)
        assertEquals(expectedPersistedBytes, store.totalBytesOnDisk())

        // Create two orphan .tmp files with distinct mtimes.
        val olderTmp = File(store.assetsDir, "orphan-old.png.tmp").apply {
            writeBytes(ByteArray(1024) { 0x11 })
            val _ = setLastModified(1_000_000L)
        }
        val newerTmp = File(store.assetsDir, "orphan-new.png.tmp").apply {
            writeBytes(ByteArray(2048) { 0x22 })
            val _ = setLastModified(2_000_000L)
        }
        assertEquals(expectedPersistedBytes + 3072L, store.totalBytesOnDisk())

        // Non-positive request is a no-op.
        val noop = store.reclaimOrphanTempBytes(0L)
        assertEquals(0, noop.filesRemoved)
        assertEquals(0L, noop.bytesFreed)

        // Requesting 512 bytes reclaims only the older .tmp file first.
        val partial = store.reclaimOrphanTempBytes(512L)
        assertEquals(1, partial.filesRemoved)
        assertEquals(1024L, partial.bytesFreed)
        assertFalse(olderTmp.exists())
        assertTrue(newerTmp.isFile)
        assertTrue(pngFile.isFile)
        assertTrue(manifestFile.isFile)

        // Requesting more than remaining bytes deletes the second .tmp file and leaves PNG + manifest intact.
        val rest = store.reclaimOrphanTempBytes(1024L * 1024L)
        assertEquals(1, rest.filesRemoved)
        assertEquals(2048L, rest.bytesFreed)
        assertFalse(newerTmp.exists())
        assertTrue(pngFile.isFile)
        assertTrue(manifestFile.isFile)
        assertEquals(expectedPersistedBytes, store.totalBytesOnDisk())
    }
}
