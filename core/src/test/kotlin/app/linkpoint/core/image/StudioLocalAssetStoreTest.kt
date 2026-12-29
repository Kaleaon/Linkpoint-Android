package app.linkpoint.core.image

import app.linkpoint.core.DEFAULT_AWAIT_TIMEOUT_MS
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.triggerTransientDisconnectForTesting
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    fun `ViewerSession disconnect with studioLocalAssets clears BoM overrides notifies appearanceRevision and preserves disk store`() = runTest {
        val projectDir = tempFolder.newFolder("session_logout_bom_project")
        val studioStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val (persistedEntry, _) = studioStore.register(
            displayName = "Persisted Studio Asset",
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
            val (bomEntry, _) = session.localTextures.register(
                displayName = "Session BoM Tattoo",
                width = 32,
                height = 32,
                rgbaBottomUp = patternedRgba(32, 32, alpha = 220),
                hasAlpha = true,
                pngBytes = byteArrayOf(1, 2, 3),
            )

            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, bomEntry.id))
            assertEquals(bomEntry.id, session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertEquals(1, session.localTextures.activeBomBindings.value.size)

            val revBeforeDisconnect = session.scene.appearanceRevision.value
            val structBeforeDisconnect = session.scene.structuralVersion
            session.triggerTransientDisconnectForTesting()

            // BoM binding is cleared and appearance revision bumped, while StudioLocalAssetStore remains intact on disk.
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertTrue(session.localTextures.activeBomBindings.value.isEmpty())
            assertTrue(session.scene.appearanceRevision.value > revBeforeDisconnect)
            assertTrue(session.scene.structuralVersion > structBeforeDisconnect)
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
    fun `enforces disk entry and byte quotas with LRU eviction while protecting newly registered entry`() {
        val projectDir = tempFolder.newFolder("disk_quota_lru")
        var nowMs = 1_000L
        val store = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 2,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 3,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        assertEquals(3, store.maxDiskEntries)

        val (first, _) = store.register("First", 32, 32, patternedRgba(32, 32), false)
        val (second, _) = store.register("Second", 32, 32, patternedRgba(32, 32), false)
        val (third, _) = store.register("Third", 32, 32, patternedRgba(32, 32), false)

        // Touch First via resolveTextureData so Second becomes the least-recently-used on disk.
        assertNotNull(store.resolveTextureData(first.id))

        // Registering Fourth exceeds maxDiskEntries = 3 -> Second must be evicted from disk, First/Third/Fourth retained.
        val (fourth, evicted) = store.register("Fourth", 32, 32, patternedRgba(32, 32), false)
        assertTrue("Evicted IDs should include disk-evicted Second", evicted.contains(second.id))
        assertEquals(3, store.size)
        assertFalse("Second PNG must be deleted from disk", store.pngFileFor(second.id).exists())
        assertTrue(store.pngFileFor(first.id).isFile)
        assertTrue(store.pngFileFor(third.id).isFile)
        assertTrue(store.pngFileFor(fourth.id).isFile)

        // Byte-quota enforcement: compute single PNG size and set maxDiskBytes to hold ~1.5x one PNG.
        val singlePngSize = store.pngFileFor(fourth.id).length()
        assertTrue(singlePngSize > 0L)
        val byteBoundedDir = tempFolder.newFolder("disk_byte_quota")
        val byteStore = StudioLocalAssetStore(
            projectDir = byteBoundedDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 16,
            maxDiskBytes = singlePngSize + (singlePngSize / 2L),
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        val (b1, _) = byteStore.register("B1", 32, 32, patternedRgba(32, 32), false)
        val (b2, _) = byteStore.register("B2", 32, 32, patternedRgba(32, 32), false)
        assertEquals(1, byteStore.size)
        assertFalse("Older B1 must be evicted to stay within maxDiskBytes", byteStore.pngFileFor(b1.id).exists())
        assertTrue("Newly registered B2 must be protected and kept on disk", byteStore.pngFileFor(b2.id).isFile)
        assertTrue(byteStore.pngFileFor(b2.id).length() <= byteStore.maxDiskBytes)
    }

    @Test
    fun `updateBudget tightening disk caps evicts oldest persisted PNGs and updates manifest`() {
        val projectDir = tempFolder.newFolder("update_budget_disk")
        var nowMs = 5_000L
        val store = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            clockMs = {
                nowMs += 50L
                nowMs
            },
        )
        assertEquals(LocalTextureRegistry.DEFAULT_MAX_DISK_ENTRIES, store.maxDiskEntries)
        assertEquals(LocalTextureRegistry.DEFAULT_MAX_DISK_BYTES, store.maxDiskBytes)

        val (a, _) = store.register("A", 16, 16, patternedRgba(16, 16), false)
        val (b, _) = store.register("B", 16, 16, patternedRgba(16, 16), false)
        val (c, _) = store.register("C", 16, 16, patternedRgba(16, 16), false)
        // Touch A via readPngBytes so B is now the oldest.
        assertNotNull(store.readPngBytes(a.id))

        val trim = store.updateBudget(
            maxDimension = 256,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDiskEntries = 2,
            maxDiskBytes = 32L * 1024L * 1024L,
        )
        assertTrue(trim.evictedTextureIds.contains(b.id))
        assertEquals(2, store.size)
        assertFalse(store.pngFileFor(b.id).exists())
        assertTrue(store.pngFileFor(a.id).isFile)
        assertTrue(store.pngFileFor(c.id).isFile)

        // Reloading into a fresh store confirms manifest.json reflects the eviction.
        val reloaded = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(2, reloaded.size)
        assertFalse(reloaded.contains(b.id))
        assertTrue(reloaded.contains(a.id))
        assertTrue(reloaded.contains(c.id))
    }

    @Test
    fun `loadFromDisk reconciles orphan png and tmp files and resets corrupt or oversized manifests`() {
        val validDir = tempFolder.newFolder("orphan_valid")
        val store = StudioLocalAssetStore.forDeviceTier(validDir, DeviceTier.STANDARD)
        val (kept, _) = store.register("Kept", 16, 16, patternedRgba(16, 16), false)
        val strayPng = File(store.assetsDir, "stray_orphan.png").apply { writeBytes(ByteArray(128) { 0x11 }) }
        val strayTmp = File(store.assetsDir, "manifest.json.tmp").apply { writeBytes(ByteArray(64) { 0x22 }) }

        val reloaded = StudioLocalAssetStore.forDeviceTier(validDir, DeviceTier.STANDARD)
        assertEquals(1, reloaded.size)
        assertTrue(reloaded.pngFileFor(kept.id).isFile)
        assertFalse("Unreferenced .png orphan must be deleted on loadFromDisk", strayPng.exists())
        assertFalse("Leftover .tmp file must be deleted on loadFromDisk", strayTmp.exists())

        // Corrupt manifest deletes all orphaned .png and .tmp files and resets manifest cleanly.
        val corruptDir = tempFolder.newFolder("orphan_corrupt")
        val corruptAssets = File(corruptDir, StudioLocalAssetStore.ASSETS_SUBDIR).apply { val _ = mkdirs() }
        val corruptManifest = File(corruptAssets, StudioLocalAssetStore.MANIFEST_FILE_NAME).apply {
            writeText("{not valid json")
        }
        val corruptPng = File(corruptAssets, "dead.png").apply { writeBytes(ByteArray(256) { 0x33 }) }
        val corruptTmp = File(corruptAssets, "dead.png.tmp").apply { writeBytes(ByteArray(64) { 0x44 }) }
        val corruptStore = StudioLocalAssetStore.forDeviceTier(corruptDir, DeviceTier.CONSTRAINED)
        assertEquals(0, corruptStore.size)
        assertFalse(corruptPng.exists())
        assertFalse(corruptTmp.exists())
        assertTrue(corruptManifest.isFile)
        assertTrue("Corrupt manifest must be reset cleanly", corruptManifest.length() < 128L)

        // Oversized (> 2 MiB) manifest deletes all orphaned .png and .tmp files and resets manifest cleanly.
        val hugeDir = tempFolder.newFolder("orphan_oversized")
        val hugeAssets = File(hugeDir, StudioLocalAssetStore.ASSETS_SUBDIR).apply { val _ = mkdirs() }
        val hugeManifest = File(hugeAssets, StudioLocalAssetStore.MANIFEST_FILE_NAME)
        RandomAccessFile(hugeManifest, "rw").use { raf ->
            raf.setLength(2L * 1024L * 1024L + 4096L)
        }
        val hugePng = File(hugeAssets, "stranded.png").apply { writeBytes(ByteArray(512) { 0x55 }) }
        val hugeTmp = File(hugeAssets, "partial.tmp").apply { writeBytes(ByteArray(128) { 0x66 }) }
        val hugeStore = StudioLocalAssetStore.forDeviceTier(hugeDir, DeviceTier.CONSTRAINED)
        assertEquals(0, hugeStore.size)
        assertFalse(hugePng.exists())
        assertFalse(hugeTmp.exists())
        assertTrue(hugeManifest.length() < 128L)
    }

    @Test
    fun `loads legacy v1 manifest without fileSizeBytes or lastAccessedAtMs`() {
        val projectDir = tempFolder.newFolder("legacy_v1_manifest")
        val assetsDir = File(projectDir, StudioLocalAssetStore.ASSETS_SUBDIR).apply { val _ = mkdirs() }
        val id = LocalTextureRegistry.generateSyntheticUuid(42L, 10_000L)
        val pngBytes = MinimalRgbaPngCodec.encodePng(patternedRgba(16, 16), 16, 16)
        File(assetsDir, "$id.png").writeBytes(pngBytes)
        File(assetsDir, StudioLocalAssetStore.MANIFEST_FILE_NAME).writeText(
            """{"version":1,"entries":[{"id":"$id","displayName":"Legacy V1","width":16,"height":16,"hasAlpha":false,"createdAtMs":10000,"pngFileName":"$id.png"}]}""",
        )

        val store = StudioLocalAssetStore.forDeviceTier(projectDir, DeviceTier.STANDARD)
        assertEquals(1, store.size)
        val entry = store.get(id)
        assertNotNull(entry)
        assertEquals("Legacy V1", entry!!.displayName)
        assertEquals(10_000L, entry.createdAtMs)
        assertNotNull(store.resolveTextureData(id))
    }

    @Test
    fun `totalBytesOnDisk avoids lazy load and reclaimBytes frees tmp then orphans then LRU PNGs`() = runTest {
        val projectDir = tempFolder.newFolder("reclaim_and_lazy")
        var nowMs = 2_000L
        val writerStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        val (e1, _) = writerStore.register("Oldest", 32, 32, patternedRgba(32, 32), false)
        val (e2, _) = writerStore.register("Newest", 32, 32, patternedRgba(32, 32), false)
        val tmpFile = File(writerStore.assetsDir, "uncommitted.tmp").apply { writeBytes(ByteArray(300) { 0x01 }) }
        val orphanPng = File(writerStore.assetsDir, "orphan.png").apply { writeBytes(ByteArray(400) { 0x02 }) }

        // Fresh store with autoLoad = false: totalBytesOnDisk() must NOT load manifest.json.
        val lazyStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            autoLoad = false,
        )
        assertFalse(lazyStore.isLoaded)
        assertEquals(0, lazyStore.size)
        val diskBytesBefore = lazyStore.totalBytesOnDisk()
        assertTrue(diskBytesBefore >= 700L + writerStore.pngFileFor(e1.id).length() + writerStore.pngFileFor(e2.id).length())
        assertFalse("totalBytesOnDisk() must not trigger manifest load", lazyStore.isLoaded)

        // Step 1: reclaimBytes(200) reclaims .tmp first without touching orphans or valid PNGs.
        val r1 = lazyStore.reclaimBytes(200L)
        assertEquals(1, r1.filesRemoved)
        assertEquals(300L, r1.bytesFreed)
        assertFalse(tmpFile.exists())
        assertTrue(orphanPng.isFile)
        assertEquals(2, lazyStore.size)

        // Step 2: reclaimBytes(300) reclaims orphan .png next without touching valid PNGs.
        val r2 = lazyStore.reclaimBytes(300L)
        assertEquals(1, r2.filesRemoved)
        assertEquals(400L, r2.bytesFreed)
        assertFalse(orphanPng.exists())
        assertEquals(2, lazyStore.size)

        // Step 3: reclaimBytes(1) reclaims least-recently-used persisted PNG (e1) and updates activeEntries + manifest.
        val e1Size = lazyStore.pngFileFor(e1.id).length()
        val r3 = lazyStore.reclaimBytes(1L)
        assertEquals(1, r3.filesRemoved)
        assertEquals(e1Size, r3.bytesFreed)
        assertFalse(lazyStore.pngFileFor(e1.id).exists())
        assertTrue(lazyStore.pngFileFor(e2.id).isFile)
        assertEquals(1, lazyStore.size)
        assertEquals(listOf(e2.id), lazyStore.activeEntries.value.map { it.id })

        // Verify ensureLoadedAsync is idempotent and switchProject(..., loadImmediately = false) resets loaded state.
        lazyStore.ensureLoadedAsync()
        assertTrue(lazyStore.isLoaded)
        val secondProject = tempFolder.newFolder("second_project")
        lazyStore.switchProject(secondProject, loadImmediately = false)
        assertFalse(lazyStore.isLoaded)
        assertEquals(0, lazyStore.size)
        lazyStore.ensureLoaded()
        assertTrue(lazyStore.isLoaded)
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

    @Test
    fun `concurrent register with reclaimBytes and loadFromDisk preserves newly registered PNGs`() {
        val projectDir = tempFolder.newFolder("concurrent_register_sweep")
        val step3EvictedIds = CopyOnWriteArrayList<UUID>()
        val store = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 16,
            maxTotalBytes = 16L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 64,
            maxDiskBytes = 64L * 1024L * 1024L,
            onDiskEvicted = { evicted -> val _ = step3EvictedIds.addAll(evicted) },
        )
        val rgba = patternedRgba(16, 16)
        val registeredIds = CopyOnWriteArrayList<UUID>()
        val stopSweeps = AtomicBoolean(false)
        val workerError = AtomicReference<Throwable?>(null)
        val startLatch = CountDownLatch(1)
        val maxReclaimSweeps = 12
        val reclaimPermits = Semaphore(0)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val reclaimFuture = executor.submit {
                try {
                    assertTrue(
                        "Timed out waiting for startLatch",
                        startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                    )
                    var sweeps = 0
                    while (!stopSweeps.get() && sweeps < maxReclaimSweeps) {
                        reclaimPermits.acquire()
                        if (stopSweeps.get()) break
                        // Drop an orphan .png to exercise Step 2 orphan sweeps concurrently with register().
                        val dir = store.assetsDir
                        if (dir.isDirectory) {
                            File(dir, "sweep_orphan_${System.nanoTime()}.png").writeBytes(ByteArray(128) { 0x42 })
                        }
                        val _ = store.reclaimBytes(64L)
                        sweeps += 1
                    }
                } catch (t: Throwable) {
                    val _ = workerError.compareAndSet(null, t)
                }
            }
            val reloadFuture = executor.submit {
                try {
                    assertTrue(
                        "Timed out waiting for startLatch",
                        startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                    )
                    while (!stopSweeps.get()) {
                        store.loadFromDisk()
                    }
                } catch (t: Throwable) {
                    val _ = workerError.compareAndSet(null, t)
                }
            }
            val registerFuture = executor.submit {
                try {
                    assertTrue(
                        "Timed out waiting for startLatch",
                        startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                    )
                    var permitsReleased = 0
                    repeat(25) { idx ->
                        val (entry, _) = store.register(
                            displayName = "Concurrent $idx",
                            width = 16,
                            height = 16,
                            rgbaBottomUp = rgba,
                            hasAlpha = false,
                        )
                        val _ = registeredIds.add(entry.id)
                        if (idx % 2 == 1 && permitsReleased < maxReclaimSweeps) {
                            reclaimPermits.release()
                            permitsReleased += 1
                        }
                    }
                } catch (t: Throwable) {
                    val _ = workerError.compareAndSet(null, t)
                } finally {
                    stopSweeps.set(true)
                    reclaimPermits.release()
                }
            }

            startLatch.countDown()
            val _ = registerFuture.get(30, TimeUnit.SECONDS)
            val _ = reclaimFuture.get(30, TimeUnit.SECONDS)
            val _ = reloadFuture.get(30, TimeUnit.SECONDS)
            assertNull("Unexpected worker exception: ${workerError.get()}", workerError.get())
            assertEquals(25, registeredIds.size)

            // Every registered entry not explicitly evicted by Step 3 LRU must still exist in the
            // store and have its PNG file intact on disk (never deleted as a false orphan).
            val evictedSet = step3EvictedIds.toSet()
            val retainedIds = registeredIds.filterNot { it in evictedSet }
            assertTrue("Expected retained registered entries after concurrent sweeps", retainedIds.isNotEmpty())
            for (id in retainedIds) {
                assertTrue("Retained entry $id must remain tracked", store.contains(id))
                assertTrue("Retained PNG for $id must not be deleted as an orphan", store.pngFileFor(id).isFile)
                assertNotNull("Retained entry $id must remain resolvable", store.resolveTextureData(id))
            }
            for (entry in store.activeEntries.value) {
                assertTrue("Active manifest entry ${entry.id} must have its PNG on disk", store.pngFileFor(entry.id).isFile)
            }
        } finally {
            stopSweeps.set(true)
            reclaimPermits.release()
            executor.shutdownNow()
        }
    }

    @Test
    fun `disk quota and reclaimBytes evictions invoke onDiskEvicted outside locks while RAM trims do not`() {
        val projectDir = tempFolder.newFolder("disk_eviction_callback")
        var nowMs = 10_000L
        val callbackEvents = ArrayList<List<UUID>>()
        lateinit var store: StudioLocalAssetStore
        store = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 1,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 2,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = {
                nowMs += 100L
                nowMs
            },
            onDiskEvicted = { evictedIds ->
                // Verify callback runs strictly outside diskLock and lock by re-entering store queries.
                for (id in evictedIds) {
                    assertFalse("Evicted ID $id must already be removed from store", store.contains(id))
                }
                val _ = store.totalBytesOnDisk()
                val _ = callbackEvents.add(evictedIds)
            },
        )

        val (first, _) = store.register("First", 16, 16, patternedRgba(16, 16), false)
        // Second triggers RAM-only LRU eviction of First (maxEntries = 1), NOT disk eviction (maxDiskEntries = 2).
        val (second, evictedOnSecond) = store.register("Second", 16, 16, patternedRgba(16, 16), false)
        assertEquals(listOf(first.id), evictedOnSecond)
        assertTrue("RAM-only LRU eviction must not fire onDiskEvicted", callbackEvents.isEmpty())

        // RAM-only trimMemory must not fire onDiskEvicted.
        val trim = store.trimMemory(aggressive = true)
        assertTrue(trim.evictedTextureIds.isNotEmpty())
        assertTrue("RAM-only trimMemory must not fire onDiskEvicted", callbackEvents.isEmpty())

        // Third exceeds maxDiskEntries = 2 -> First is evicted from disk and reported to onDiskEvicted.
        val (third, _) = store.register("Third", 16, 16, patternedRgba(16, 16), false)
        assertEquals(listOf(listOf(first.id)), callbackEvents)

        // Tightening disk budget via updateBudget evicts Second and fires onDiskEvicted.
        val _ = store.updateBudget(
            maxDimension = 256,
            maxEntries = 2,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDiskEntries = 1,
            maxDiskBytes = 10L * 1024L * 1024L,
        )
        assertEquals(listOf(listOf(first.id), listOf(second.id)), callbackEvents)

        // reclaimBytes Step 3 LRU eviction evicts Third and fires onDiskEvicted.
        val _ = store.reclaimBytes(1L)
        assertEquals(listOf(listOf(first.id), listOf(second.id), listOf(third.id)), callbackEvents)
    }

    @Test
    fun `ViewerSession handleStudioLocalTexturesEvicted restores bound prim faces and BoM channels`() = runTest {
        val projectDir = tempFolder.newFolder("session_evict_restore")
        var nowMs = 20_000L
        val studioStore = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 4,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 2,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(
                http = stubHttp(),
                scope = scope,
                studioLocalAssets = studioStore,
            )
            studioStore.setOnDiskEvictedListener { evictedIds ->
                session.handleStudioLocalTexturesEvicted(evictedIds)
            }

            val (first, _) = studioStore.register("First", 16, 16, patternedRgba(16, 16), false)
            val (second, _) = studioStore.register("Second", 16, 16, patternedRgba(16, 16), false)

            val primLocalId = 888L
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

            assertTrue(session.applyLocalTextureOverride(primLocalId, 0, first.id))
            assertEquals(first.id, session.scene.get(primLocalId)?.textures?.face(0)?.textureId)

            // Registering a third texture exceeds maxDiskEntries = 2 and evicts First from disk.
            val (third, _) = studioStore.register("Third", 16, 16, patternedRgba(16, 16), false)
            assertFalse(studioStore.contains(first.id))
            assertTrue(studioStore.contains(second.id))
            assertTrue(studioStore.contains(third.id))

            // Prim face binding for First must be automatically restored to originalServerTex.
            assertNull(session.localTextures.bindingForFace(primLocalId, 0))
            assertEquals(originalServerTex, session.scene.get(primLocalId)?.textures?.face(0)?.textureId)

            // Also verify BoM channel bindings are cleared and appearance revision is bumped.
            val (bomTex, _) = session.localTextures.register("BoM", 16, 16, patternedRgba(16, 16), false)
            val bakedSlot = app.linkpoint.core.scene.AvatarTextureSlots.BAKED_INDEX_TO_SLOT.first()
            assertTrue(session.applyLocalBomOverride(bakedSlot, bomTex.id))
            assertTrue(session.localTextures.bomBindingsForTexture(bomTex.id).isNotEmpty())
            val revBefore = session.scene.appearanceRevision.value
            session.handleStudioLocalTexturesEvicted(listOf(bomTex.id))
            assertTrue(session.localTextures.bomBindingsForTexture(bomTex.id).isEmpty())
            assertTrue(session.scene.appearanceRevision.value > revBefore)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `read touches persist LRU order across restarts and flush dirty timestamps on switchProject`() {
        val projectDir = tempFolder.newFolder("restart_lru_persistence")
        val otherProjectDir = tempFolder.newFolder("restart_lru_other")
        var nowMs = 1_000L
        val store1 = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 3,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = { nowMs },
        )

        val (first, _) = store1.register("First", 16, 16, patternedRgba(16, 16), false)
        nowMs = 2_000L
        val (second, _) = store1.register("Second", 16, 16, patternedRgba(16, 16), false)
        nowMs = 3_000L
        val (third, _) = store1.register("Third", 16, 16, patternedRgba(16, 16), false)

        // First read touch via resolveTextureData flushes immediately to manifest.json.
        nowMs = 4_000L
        assertNotNull(store1.resolveTextureData(first.id))
        val manifestAfterFirstTouch = store1.manifestFile.readText()
        assertTrue(manifestAfterFirstTouch.contains("\"lastAccessedAtMs\":4000"))

        // Read touch within the throttle window updates RAM only without rewriting manifest.json yet.
        nowMs = 4_500L
        assertNotNull(store1.readPngBytes(second.id))
        val manifestWhileThrottled = store1.manifestFile.readText()
        assertFalse(manifestWhileThrottled.contains("\"lastAccessedAtMs\":4500"))

        // Once the flush interval elapses, a subsequent read touch flushes the updated timestamp.
        nowMs = 4_000L + StudioLocalAssetStore.ACCESS_MANIFEST_FLUSH_INTERVAL_MS
        assertNotNull(store1.get(second.id))
        val manifestAfterInterval = store1.manifestFile.readText()
        assertTrue(manifestAfterInterval.contains("\"lastAccessedAtMs\":$nowMs"))

        // Touch Third within the throttle window, then switchProject forces a flush before leaving projectDir.
        nowMs += 500L
        val thirdTouchedAt = nowMs
        assertNotNull(store1.readPngBytes(third.id))
        assertFalse(store1.manifestFile.readText().contains("\"lastAccessedAtMs\":$thirdTouchedAt"))
        store1.switchProject(otherProjectDir, loadImmediately = false)
        val manifestFile = File(File(projectDir, StudioLocalAssetStore.ASSETS_SUBDIR), StudioLocalAssetStore.MANIFEST_FILE_NAME)
        assertTrue(manifestFile.readText().contains("\"lastAccessedAtMs\":$thirdTouchedAt"))

        // Simulate restart: First (4000) is now oldest, followed by Second (9000) and Third (9500).
        nowMs = 20_000L
        val restarted = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 3,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = { nowMs },
        )
        val (fourth, evicted) = restarted.register("Fourth", 16, 16, patternedRgba(16, 16), false)
        assertTrue("Restarted store must evict First (oldest persisted access time)", evicted.contains(first.id))
        assertFalse(restarted.contains(first.id))
        assertFalse(restarted.pngFileFor(first.id).exists())
        assertTrue(restarted.contains(second.id))
        assertTrue(restarted.contains(third.id))
        assertTrue(restarted.contains(fourth.id))

        // Missing or oversized PNG reads must not dirty or rewrite manifest.json.
        val _ = restarted.trimMemory(aggressive = true)
        assertTrue(restarted.pngFileFor(second.id).delete())
        val manifestBeforeFailedRead = restarted.manifestFile.readText()
        nowMs = 40_000L
        assertNull(restarted.readPngBytes(second.id))
        assertNull(restarted.resolveTextureData(second.id))
        assertEquals(manifestBeforeFailedRead, restarted.manifestFile.readText())
    }

    @Test
    fun `cold reclaimBytes enforces disk quotas even when tmp cleanup satisfies bytesToFree`() {
        val projectDir = tempFolder.newFolder("cold_reclaim_disk_quota")
        var nowMs = 1_000L
        val writerStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        val (oldest, _) = writerStore.register("Oldest", 16, 16, patternedRgba(16, 16), false)
        val (middle, _) = writerStore.register("Middle", 16, 16, patternedRgba(16, 16), false)
        val (newest, _) = writerStore.register("Newest", 16, 16, patternedRgba(16, 16), false)

        val tmpFile = File(writerStore.assetsDir, "pending.tmp").apply { writeBytes(ByteArray(512) { 0x0A }) }
        val orphanPng = File(writerStore.assetsDir, "orphan.png").apply { writeBytes(ByteArray(512) { 0x0B }) }

        val evictedCallbacks = ArrayList<List<UUID>>()
        lateinit var coldStore: StudioLocalAssetStore
        coldStore = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 2,
            maxDiskBytes = 10L * 1024L * 1024L,
            autoLoad = false,
            onDiskEvicted = { evictedIds ->
                for (id in evictedIds) {
                    assertFalse("Quota-evicted ID must already be removed before callback", coldStore.contains(id))
                }
                val _ = coldStore.totalBytesOnDisk()
                val _ = evictedCallbacks.add(evictedIds)
            },
        )
        assertFalse(coldStore.isLoaded)

        // Request 200 bytes: the 512-byte .tmp file alone satisfies bytesToFree in Step 1,
        // yet the cold load must still enforce maxDiskEntries = 2 and evict Oldest.
        val oldestBytes = coldStore.pngFileFor(oldest.id).length()
        assertTrue(oldestBytes > 0L)
        val result = coldStore.reclaimBytes(200L)
        assertEquals(2, result.filesRemoved)
        assertEquals(512L + oldestBytes, result.bytesFreed)
        assertTrue(coldStore.isLoaded)
        assertFalse("Step 1 must reclaim .tmp file", tmpFile.exists())
        assertTrue("reconcileOrphans = false must preserve orphan .png when Step 1 already satisfied bytesToFree", orphanPng.isFile)
        assertEquals(2, coldStore.size)
        assertFalse("Oldest entry must be evicted by disk quota during cold reclaimBytes", coldStore.contains(oldest.id))
        assertFalse("Oldest PNG must be deleted from disk", coldStore.pngFileFor(oldest.id).exists())
        assertTrue(coldStore.contains(middle.id))
        assertTrue(coldStore.contains(newest.id))
        assertEquals(listOf(listOf(oldest.id)), evictedCallbacks)

        // Confirm manifest.json was rewritten to drop Oldest.
        val reloaded = StudioLocalAssetStore.forDeviceTier(projectDir, DeviceTier.STANDARD)
        assertEquals(2, reloaded.size)
        assertFalse(reloaded.contains(oldest.id))
        assertTrue(reloaded.contains(middle.id))
        assertTrue(reloaded.contains(newest.id))
    }

    @Test
    fun `cold quota eviction counts towards requested bytes and preserves other valid PNGs`() {
        val projectDir = tempFolder.newFolder("cold_reclaim_counts_quota")
        var nowMs = 1_000L
        val writer = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            clockMs = { nowMs++ },
        )
        val oldest = writer.register("Oldest", 16, 16, patternedRgba(16, 16), false).first
        val middle = writer.register("Middle", 16, 16, patternedRgba(16, 16), false).first
        val newest = writer.register("Newest", 16, 16, patternedRgba(16, 16), false).first
        val bytes = writer.pngFileFor(oldest.id).length()
        assertTrue(bytes > 0L)
        val cold = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 2,
            maxDiskBytes = 10L * 1024L * 1024L,
            autoLoad = false,
        )

        val result = cold.reclaimBytes(bytes)
        assertEquals(1, result.filesRemoved)
        assertEquals(bytes, result.bytesFreed)
        assertFalse(cold.contains(oldest.id))
        assertTrue(cold.contains(middle.id))
        assertTrue(cold.contains(newest.id))
        assertTrue(cold.pngFileFor(middle.id).isFile)
        assertTrue(cold.pngFileFor(newest.id).isFile)
    }

    @Test
    fun `concurrent loadFromDisk and updateBudget tier downgrade always enforces downgraded disk quota`() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(20) { iteration ->
                val projectDir = tempFolder.newFolder("concurrent_load_budget_$iteration")
                var nowMs = 1_000L
                val seedStore = StudioLocalAssetStore.forDeviceTier(
                    projectDir = projectDir,
                    deviceTier = DeviceTier.STANDARD,
                    clockMs = {
                        nowMs += 100L
                        nowMs
                    },
                )
                val seededIds = (0 until 5).map { idx ->
                    seedStore.register("Seed $idx", 16, 16, patternedRgba(16, 16), false).first.id
                }

                val evictedCallbacks = CopyOnWriteArrayList<UUID>()
                lateinit var racingStore: StudioLocalAssetStore
                racingStore = StudioLocalAssetStore(
                    projectDir = projectDir,
                    maxEntries = 8,
                    maxTotalBytes = 4L * 1024L * 1024L,
                    maxDimension = 512,
                    maxDiskEntries = 10,
                    maxDiskBytes = 10L * 1024L * 1024L,
                    autoLoad = false,
                    onDiskEvicted = { evictedIds ->
                        // Re-enter store methods to confirm notifyDiskEvicted runs outside loadLock/diskLock/lock.
                        for (id in evictedIds) {
                            assertFalse(racingStore.contains(id))
                        }
                        val _ = racingStore.totalBytesOnDisk()
                        val _ = evictedCallbacks.addAll(evictedIds)
                    },
                )

                val ready = CountDownLatch(2)
                val go = CountDownLatch(1)
                val workerError = AtomicReference<Throwable?>(null)

                val loadFuture = executor.submit {
                    try {
                        ready.countDown()
                        assertTrue(
                            "Timed out waiting for go latch",
                            go.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        racingStore.loadFromDisk()
                    } catch (t: Throwable) {
                        val _ = workerError.compareAndSet(null, t)
                    }
                }
                val budgetFuture = executor.submit {
                    try {
                        ready.countDown()
                        assertTrue(
                            "Timed out waiting for go latch",
                            go.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        val _ = racingStore.updateBudget(
                            maxDimension = 256,
                            maxEntries = 4,
                            maxTotalBytes = 2L * 1024L * 1024L,
                            maxDiskEntries = 2,
                            maxDiskBytes = 10L * 1024L * 1024L,
                        )
                    } catch (t: Throwable) {
                        val _ = workerError.compareAndSet(null, t)
                    }
                }

                assertTrue(ready.await(5, TimeUnit.SECONDS))
                go.countDown()
                val _ = loadFuture.get(15, TimeUnit.SECONDS)
                val _ = budgetFuture.get(15, TimeUnit.SECONDS)
                assertNull("Unexpected worker exception on iteration $iteration: ${workerError.get()}", workerError.get())

                assertTrue(racingStore.isLoaded)
                assertEquals("Downgraded maxDiskEntries = 2 must be enforced on iteration $iteration", 2, racingStore.size)
                val expectedEvicted = seededIds.take(3).toSet()
                val expectedRetained = seededIds.drop(3).toSet()
                assertEquals(expectedEvicted, evictedCallbacks.toSet())
                for (id in expectedEvicted) {
                    assertFalse(racingStore.contains(id))
                    assertFalse(racingStore.pngFileFor(id).exists())
                }
                for (id in expectedRetained) {
                    assertTrue(racingStore.contains(id))
                    assertTrue(racingStore.pngFileFor(id).isFile)
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `computes and persists isFullyTransparent across register, manifest reload, legacy manifests, and lazy hydration`() {
        val projectDir = tempFolder.newFolder("fully_transparent_project")
        val store1 = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )

        val (clearEntry, _) = store1.register(
            displayName = "Clear Alpha",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16, alpha = 0),
            hasAlpha = true,
        )
        assertTrue(clearEntry.textureData.hasAlpha)
        assertTrue(clearEntry.textureData.isFullyTransparent)

        val partialRgba = patternedRgba(16, 16, alpha = 0)
        partialRgba[3] = 128.toByte()
        val (partialEntry, _) = store1.register(
            displayName = "Partial Alpha",
            width = 16,
            height = 16,
            rgbaBottomUp = partialRgba,
            hasAlpha = true,
        )
        assertTrue(partialEntry.textureData.hasAlpha)
        assertFalse(partialEntry.textureData.isFullyTransparent)

        val (opaqueEntry, _) = store1.register(
            displayName = "Opaque",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16, alpha = 255),
            hasAlpha = false,
        )
        assertFalse(opaqueEntry.textureData.hasAlpha)
        assertFalse(opaqueEntry.textureData.isFullyTransparent)

        val (noAlphaFlagEntry, _) = store1.register(
            displayName = "No Alpha Flag",
            width = 16,
            height = 16,
            rgbaBottomUp = patternedRgba(16, 16, alpha = 0),
            hasAlpha = false,
        )
        assertFalse(noAlphaFlagEntry.textureData.isFullyTransparent)

        // Reload in a fresh store and verify metadata-only TextureData preserves isFullyTransparent before hydration.
        val store2 = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(store2.isHydrated(clearEntry.id))
        assertTrue(store2.get(clearEntry.id)!!.textureData.isFullyTransparent)
        assertFalse(store2.get(partialEntry.id)!!.textureData.isFullyTransparent)
        assertFalse(store2.get(opaqueEntry.id)!!.textureData.isFullyTransparent)
        assertFalse(store2.get(noAlphaFlagEntry.id)!!.textureData.isFullyTransparent)

        // Hydrate from disk PNGs and verify isFullyTransparent matches pixel alpha.
        assertTrue(store2.resolveTextureData(clearEntry.id)!!.isFullyTransparent)
        assertFalse(store2.resolveTextureData(partialEntry.id)!!.isFullyTransparent)
        assertFalse(store2.resolveTextureData(opaqueEntry.id)!!.isFullyTransparent)
        // Note: MinimalRgbaPngCodec decodes PNGs with alpha=0 pixels as decoded.hasAlpha=true,
        // so clearEntry remains true while opaque/partial remain false.

        // Legacy manifest compatibility: strip isFullyTransparent from manifest.json and reload.
        val rawManifest = store2.manifestFile.readText(Charsets.UTF_8)
        assertTrue("Manifest must persist isFullyTransparent=true", rawManifest.contains("\"isFullyTransparent\":true"))
        val legacyManifest = rawManifest.replace(",\"isFullyTransparent\":true", "")
        store2.manifestFile.writeText(legacyManifest, Charsets.UTF_8)

        val legacyStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(
            "Older manifest without isFullyTransparent must default to false before hydration",
            legacyStore.get(clearEntry.id)!!.textureData.isFullyTransparent,
        )
        val hydratedLegacy = legacyStore.resolveTextureData(clearEntry.id)
        assertNotNull(hydratedLegacy)
        assertTrue(
            "Lazy hydration must compute isFullyTransparent=true from decoded PNG bytes",
            hydratedLegacy!!.isFullyTransparent,
        )
        // After evicting RAM cache, metadata retains the backfilled isFullyTransparent flag.
        val _ = legacyStore.trimMemory(aggressive = true)
        assertFalse(legacyStore.isHydrated(clearEntry.id))
        assertTrue(legacyStore.get(clearEntry.id)!!.textureData.isFullyTransparent)

        // importBundledPng computes isFullyTransparent from decoded PNG bytes.
        val bundledPng = store1.readPngBytes(clearEntry.id)!!
        val importDir = tempFolder.newFolder("import_transparent_project")
        val importStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = importDir,
            deviceTier = DeviceTier.STANDARD,
        )
        val imported = importStore.importBundledPng(clearEntry.id, "Imported Clear Alpha", bundledPng)
        assertNotNull(imported)
        assertTrue(imported!!.textureData.isFullyTransparent)
    }

    @Test
    fun `unloaded ID-keyed reads lazily load persisted metadata on cold startup and after lazy switchProject`() {
        val projectA = tempFolder.newFolder("lazy_reads_project_a")
        val projectB = tempFolder.newFolder("lazy_reads_project_b")

        val seedA = StudioLocalAssetStore.forDeviceTier(projectA, DeviceTier.STANDARD)
        val (entryA, _) = seedA.register("Alpha", 16, 16, patternedRgba(16, 16), false)
        val expectedPngA = seedA.readPngBytes(entryA.id)!!

        val seedB = StudioLocalAssetStore.forDeviceTier(projectB, DeviceTier.STANDARD)
        val (entryB, _) = seedB.register("Beta", 16, 16, patternedRgba(16, 16), false)
        val expectedPngB = seedB.readPngBytes(entryB.id)!!

        val nonLocalId = UUID.randomUUID()

        // 1. Cold startup with autoLoad = false: non-local UUIDs and size must not load; each ID-keyed read must load.
        fun newColdStore(): StudioLocalAssetStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectA,
            deviceTier = DeviceTier.STANDARD,
            autoLoad = false,
        )

        val getStore = newColdStore()
        assertFalse(getStore.isLoaded)
        assertEquals(0, getStore.size)
        assertNull(getStore.get(nonLocalId))
        assertFalse("get() with non-local UUID must not trigger manifest load", getStore.isLoaded)
        assertEquals(entryA.id, getStore.get(entryA.id)?.id)
        assertTrue(getStore.isLoaded)
        assertEquals(1, getStore.size)

        val resolveStore = newColdStore()
        assertNull(resolveStore.resolveTextureData(nonLocalId))
        assertFalse("resolveTextureData() with non-local UUID must not trigger manifest load", resolveStore.isLoaded)
        assertNotNull(resolveStore.resolveTextureData(entryA.id))
        assertTrue(resolveStore.isLoaded)

        val readBytesStore = newColdStore()
        assertNull(readBytesStore.readPngBytes(nonLocalId))
        assertFalse("readPngBytes() with non-local UUID must not trigger manifest load", readBytesStore.isLoaded)
        assertArrayEquals(expectedPngA, readBytesStore.readPngBytes(entryA.id))
        assertTrue(readBytesStore.isLoaded)

        val hasPngStore = newColdStore()
        assertFalse(hasPngStore.hasPng(nonLocalId))
        assertFalse("hasPng() with non-local UUID must not trigger manifest load", hasPngStore.isLoaded)
        assertTrue(hasPngStore.hasPng(entryA.id))
        assertTrue(hasPngStore.isLoaded)

        val streamStore = newColdStore()
        assertFalse(streamStore.streamPngTo(nonLocalId, ByteArrayOutputStream()))
        assertFalse("streamPngTo() with non-local UUID must not trigger manifest load", streamStore.isLoaded)
        val streamedA = ByteArrayOutputStream()
        assertTrue(streamStore.streamPngTo(entryA.id, streamedA))
        assertArrayEquals(expectedPngA, streamedA.toByteArray())
        assertTrue(streamStore.isLoaded)

        // 2. Post-switchProject(..., loadImmediately = false): each ID-keyed read must load projectB on demand.
        getStore.switchProject(projectB, loadImmediately = false)
        assertFalse(getStore.isLoaded)
        assertEquals(0, getStore.size)
        assertEquals(entryB.id, getStore.get(entryB.id)?.id)
        assertTrue(getStore.isLoaded)

        resolveStore.switchProject(projectB, loadImmediately = false)
        assertFalse(resolveStore.isLoaded)
        assertNotNull(resolveStore.resolveTextureData(entryB.id))
        assertTrue(resolveStore.isLoaded)

        readBytesStore.switchProject(projectB, loadImmediately = false)
        assertFalse(readBytesStore.isLoaded)
        assertArrayEquals(expectedPngB, readBytesStore.readPngBytes(entryB.id))
        assertTrue(readBytesStore.isLoaded)

        hasPngStore.switchProject(projectB, loadImmediately = false)
        assertFalse(hasPngStore.isLoaded)
        assertTrue(hasPngStore.hasPng(entryB.id))
        assertTrue(hasPngStore.isLoaded)

        streamStore.switchProject(projectB, loadImmediately = false)
        assertFalse(streamStore.isLoaded)
        val streamedB = ByteArrayOutputStream()
        assertTrue(streamStore.streamPngTo(entryB.id, streamedB))
        assertArrayEquals(expectedPngB, streamedB.toByteArray())
        assertTrue(streamStore.isLoaded)
    }

    @Test
    fun `streamPngTo persists LRU access metadata and flushAccessMetadata flushes without dirtying failed streams`() {
        val projectDir = tempFolder.newFolder("stream_lru_flush")
        var nowMs = 1_000L
        val store = StudioLocalAssetStore(
            projectDir = projectDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 3,
            maxDiskBytes = 10L * 1024L * 1024L,
            clockMs = { nowMs },
        )

        val (first, _) = store.register("First", 16, 16, patternedRgba(16, 16), false)
        nowMs = 2_000L
        val (second, _) = store.register("Second", 16, 16, patternedRgba(16, 16), false)
        nowMs = 3_000L
        val (third, _) = store.register("Third", 16, 16, patternedRgba(16, 16), false)

        // First streamPngTo touch flushes immediately.
        nowMs = 4_000L
        val outFirst = ByteArrayOutputStream()
        assertTrue(store.streamPngTo(first.id, outFirst))
        assertTrue(outFirst.size() > 0)
        assertTrue(store.manifestFile.readText().contains("\"lastAccessedAtMs\":4000"))

        // Second streamPngTo touch within throttle window stays in RAM until flushAccessMetadata() is called.
        nowMs = 4_500L
        val outSecond = ByteArrayOutputStream()
        assertTrue(store.streamPngTo(second.id, outSecond))
        assertTrue(outSecond.size() > 0)
        assertFalse(store.manifestFile.readText().contains("\"lastAccessedAtMs\":4500"))

        store.flushAccessMetadata()
        assertTrue(store.manifestFile.readText().contains("\"lastAccessedAtMs\":4500"))

        // Failed stream (missing PNG) must not dirty or rewrite manifest.json.
        assertTrue(store.pngFileFor(third.id).delete())
        val manifestBeforeMissing = store.manifestFile.readText()
        nowMs = 20_000L
        assertFalse(store.streamPngTo(third.id, ByteArrayOutputStream()))
        store.flushAccessMetadata()
        assertEquals(manifestBeforeMissing, store.manifestFile.readText())

        // Failed stream (oversized PNG > CONSTRAINED_MAX_INPUT_BYTES) must not dirty or rewrite manifest.json.
        RandomAccessFile(store.pngFileFor(second.id), "rw").use { raf ->
            raf.setLength(StudioLocalAssetStore.CONSTRAINED_MAX_INPUT_BYTES + 1024L)
        }
        val manifestBeforeOversized = store.manifestFile.readText()
        nowMs = 30_000L
        assertFalse(store.streamPngTo(second.id, ByteArrayOutputStream()))
        store.flushAccessMetadata()
        assertEquals(manifestBeforeOversized, store.manifestFile.readText())

        // Failed stream (OutputStream throws IOException) must not dirty or rewrite manifest.json.
        val manifestBeforeIoError = store.manifestFile.readText()
        nowMs = 40_000L
        val failingOutput = object : OutputStream() {
            override fun write(b: Int): Unit = throw IOException("simulated write failure")

            override fun write(b: ByteArray, off: Int, len: Int): Unit = throw IOException("simulated write failure")
        }
        var threwIo = false
        try {
            val _ = store.streamPngTo(first.id, failingOutput)
        } catch (_: IOException) {
            threwIo = true
        }
        assertTrue("Expected IOException from failing OutputStream", threwIo)
        store.flushAccessMetadata()
        assertEquals(manifestBeforeIoError, store.manifestFile.readText())

        // Calling flushAccessMetadata() on an unloaded store must be a no-op and not trigger disk load.
        val unloaded = StudioLocalAssetStore.forDeviceTier(projectDir, DeviceTier.STANDARD, autoLoad = false)
        assertFalse(unloaded.isLoaded)
        unloaded.flushAccessMetadata()
        assertFalse(unloaded.isLoaded)
    }

    @Test
    fun `readManifestLocked recovers valid synthetic-UUID PNGs on corrupt or oversized manifest and enforces disk quotas`() {
        // 1. Corrupt manifest: recover valid synthetic-UUID PNGs and clean up invalid/non-POT/oversized/orphan/tmp files.
        val corruptDir = tempFolder.newFolder("recover_corrupt_manifest")
        val seedStore = StudioLocalAssetStore.forDeviceTier(corruptDir, DeviceTier.CONSTRAINED)
        val (valid1, _) = seedStore.register("Valid 1", 16, 16, patternedRgba(16, 16), false)
        val (valid2, _) = seedStore.register("Valid 2", 32, 16, patternedRgba(32, 16, alpha = 128), true)

        val validPngBytes = seedStore.readPngBytes(valid1.id)!!
        val strayNonUuid = File(seedStore.assetsDir, "stray_name.png").apply { writeBytes(validPngBytes) }
        val nonLocalUuidFile = File(seedStore.assetsDir, "${UUID.randomUUID()}.png").apply { writeBytes(validPngBytes) }
        val corruptLocalUuid = LocalTextureRegistry.generateSyntheticUuid(901L, 50_000L)
        val corruptLocalPng = File(seedStore.assetsDir, "$corruptLocalUuid.png").apply { writeBytes(ByteArray(64) { 0x7A }) }
        val nonPotLocalUuid = LocalTextureRegistry.generateSyntheticUuid(902L, 50_000L)
        val nonPotPngBytes = MinimalRgbaPngCodec.encodePng(patternedRgba(12, 12), 12, 12)
        val nonPotLocalPng = File(seedStore.assetsDir, "$nonPotLocalUuid.png").apply { writeBytes(nonPotPngBytes) }
        val oversizedLocalUuid = LocalTextureRegistry.generateSyntheticUuid(903L, 50_000L)
        val oversizedLocalPng = File(seedStore.assetsDir, "$oversizedLocalUuid.png")
        RandomAccessFile(oversizedLocalPng, "rw").use { raf ->
            raf.setLength(StudioLocalAssetStore.CONSTRAINED_MAX_INPUT_BYTES + 2048L)
        }
        val strayTmp = File(seedStore.assetsDir, "interrupted.png.tmp").apply { writeBytes(ByteArray(32) { 0x11 }) }

        seedStore.manifestFile.writeText("{corrupt json", Charsets.UTF_8)

        val recoveredStore = StudioLocalAssetStore.forDeviceTier(corruptDir, DeviceTier.CONSTRAINED)
        assertEquals(2, recoveredStore.size)
        assertTrue(recoveredStore.contains(valid1.id))
        assertTrue(recoveredStore.contains(valid2.id))
        assertTrue(recoveredStore.pngFileFor(valid1.id).isFile)
        assertTrue(recoveredStore.pngFileFor(valid2.id).isFile)
        assertNotNull(recoveredStore.resolveTextureData(valid1.id))
        val hydrated2 = recoveredStore.resolveTextureData(valid2.id)
        assertNotNull(hydrated2)
        assertEquals(32, hydrated2!!.width)
        assertEquals(16, hydrated2.height)
        assertTrue(hydrated2.hasAlpha)

        val rewrittenManifest = recoveredStore.manifestFile.readText(Charsets.UTF_8)
        assertTrue(rewrittenManifest.contains(valid1.id.toString()))
        assertTrue(rewrittenManifest.contains(valid2.id.toString()))

        assertFalse("Non-UUID stray PNG must be deleted", strayNonUuid.exists())
        assertFalse("Non-local UUID PNG must be deleted", nonLocalUuidFile.exists())
        assertFalse("Corrupt local-UUID PNG must be deleted", corruptLocalPng.exists())
        assertFalse("Non-power-of-two local-UUID PNG must be deleted", nonPotLocalPng.exists())
        assertFalse("Oversized local-UUID PNG must be deleted", oversizedLocalPng.exists())
        assertFalse("Stray .tmp file must be deleted", strayTmp.exists())

        // 2. Oversized (> 2 MiB) manifest: recover valid PNGs and enforce disk quota after recovery.
        val oversizedDir = tempFolder.newFolder("recover_oversized_manifest")
        val quotaSeed = StudioLocalAssetStore.forDeviceTier(oversizedDir, DeviceTier.STANDARD)
        val (t1, _) = quotaSeed.register("T1", 16, 16, patternedRgba(16, 16), false)
        val (t2, _) = quotaSeed.register("T2", 16, 16, patternedRgba(16, 16), false)
        val (t3, _) = quotaSeed.register("T3", 16, 16, patternedRgba(16, 16), false)
        assertTrue(quotaSeed.pngFileFor(t1.id).setLastModified(1_000_000L))
        assertTrue(quotaSeed.pngFileFor(t2.id).setLastModified(2_000_000L))
        assertTrue(quotaSeed.pngFileFor(t3.id).setLastModified(3_000_000L))

        RandomAccessFile(quotaSeed.manifestFile, "rw").use { raf ->
            raf.setLength(2L * 1024L * 1024L + 4096L)
        }

        val evictedAfterRecovery = ArrayList<UUID>()
        val quotaRecovered = StudioLocalAssetStore(
            projectDir = oversizedDir,
            maxEntries = 8,
            maxTotalBytes = 4L * 1024L * 1024L,
            maxDimension = 256,
            maxDiskEntries = 2,
            maxDiskBytes = 10L * 1024L * 1024L,
            onDiskEvicted = { ids -> val _ = evictedAfterRecovery.addAll(ids) },
        )
        assertEquals(2, quotaRecovered.size)
        assertFalse("Oldest recovered PNG must be evicted by disk quota", quotaRecovered.contains(t1.id))
        assertFalse(quotaRecovered.pngFileFor(t1.id).exists())
        assertEquals(listOf(t1.id), evictedAfterRecovery)
        assertTrue(quotaRecovered.contains(t2.id))
        assertTrue(quotaRecovered.contains(t3.id))
        assertNotNull(quotaRecovered.resolveTextureData(t2.id))
        assertNotNull(quotaRecovered.resolveTextureData(t3.id))
        assertTrue(quotaRecovered.manifestFile.length() < 2L * 1024L * 1024L)
        val quotaManifestText = quotaRecovered.manifestFile.readText(Charsets.UTF_8)
        assertFalse(quotaManifestText.contains(t1.id.toString()))
        assertTrue(quotaManifestText.contains(t2.id.toString()))
        assertTrue(quotaManifestText.contains(t3.id.toString()))
    }
}
