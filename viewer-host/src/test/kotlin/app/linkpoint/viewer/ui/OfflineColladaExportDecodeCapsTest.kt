package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class OfflineColladaExportDecodeCapsTest {

    private fun encodeSolidJ2k(width: Int, height: Int, levels: Int = 0): ByteArray {
        val pixels = ByteArray(width * height * 3) { 0x80.toByte() }
        return J2kEncoder.encodeCodestream(
            pixels = pixels,
            width = width,
            height = height,
            components = 3,
            levels = levels,
        )
    }

    private fun sculptPrim(localId: Long, assetId: UUID): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = Vec3.ZERO,
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        params = PrimParams(),
        sculpt = SculptInfo(assetId = assetId, type = 1),
    )

    private fun meshPrim(localId: Long, assetId: UUID): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = Vec3.ZERO,
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        params = PrimParams(),
        sculpt = SculptInfo(assetId = assetId, type = 5),
    )

    @Test
    fun exportEnforcesMaxMeshInflatedBytesAndFallsBackWithWarning() {
        val sphereDae = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(pathCurve = 0x20, profileCurve = 5),
            name = "CapSphere",
        )
        val uploadModel = MeshUploadEncoder.parseCollada(sphereDae.daeBytes, "CapSphere.dae")
        val llMeshBytes = MeshUploadEncoder.encodeMultiLodPackage(uploadModel).llMeshBytes
        val expectedMeshTris = LlMesh.decode(llMeshBytes, preferred = "high_lod").faces.sumOf { it.indices.size / 3 }
        val fallbackBoxTris = PrimVolume.build(PrimParams()).faces.sumOf { it.indices.size / 3 }

        val meshId = UUID.randomUUID()
        val prim = meshPrim(localId = 1001L, assetId = meshId)
        val provider: (UUID) -> ByteArray? = { id -> if (id == meshId) llMeshBytes else null }

        // Standard and constrained tier caps both succeed for normal meshes.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.CONSTRAINED)) {
            val streamingTier = AssetStreamingTier.fromDeviceTier(tier)
            val out = ByteArrayOutputStream()
            val summary = OfflineColladaExportHelper.exportSingleDaeToStream(
                prims = listOf(prim),
                output = out,
                meshBytesProvider = provider,
                maxMeshInflatedBytes = streamingTier.meshMaxInflatedBytes,
                maxSculptSourcePixels = streamingTier.sculptMaxSourcePixels,
            )
            assertEquals("Expected decoded mesh on $tier", expectedMeshTris, summary.triangleCount)
            assertTrue("Expected no warnings on $tier, got ${summary.warnings}", summary.warnings.isEmpty())
        }

        // Tight maxMeshInflatedBytes rejects inflation and falls back to parametric prim with warning.
        val cappedOut = ByteArrayOutputStream()
        val cappedSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = cappedOut,
            meshBytesProvider = provider,
            maxMeshInflatedBytes = 64,
        )
        assertEquals(fallbackBoxTris, cappedSummary.triangleCount)
        assertTrue(
            "Expected mesh decode fallback warning, got ${cappedSummary.warnings}",
            cappedSummary.warnings.any { it.contains("could not be decoded") && it.contains(meshId.toString()) },
        )
    }

    @Test
    fun exportEnforcesMaxSculptSourcePixelsAndDownsamplesSculptsToAtMost64Px() {
        // 128x128 with levels = 0 forces post-decode downsampling via TextureOps.downsampleToMaxDimension.
        val sculpt128Dwt0 = encodeSolidJ2k(width = 128, height = 128, levels = 0)
        val sculptId = UUID.randomUUID()
        val prim = sculptPrim(localId = 2001L, assetId = sculptId)
        val provider: (UUID) -> ByteArray? = { id -> if (id == sculptId) sculpt128Dwt0 else null }

        // Standard and constrained tier caps allow 128x128 (16,384 px) and produce valid sculpt geometry.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.CONSTRAINED)) {
            val streamingTier = AssetStreamingTier.fromDeviceTier(tier)
            val out = ByteArrayOutputStream()
            val summary = OfflineColladaExportHelper.exportSingleDaeToStream(
                prims = listOf(prim),
                output = out,
                sculptBytesProvider = provider,
                maxMeshInflatedBytes = streamingTier.meshMaxInflatedBytes,
                maxSculptSourcePixels = streamingTier.sculptMaxSourcePixels,
            )
            assertTrue("Expected sculpt geometry on $tier", summary.triangleCount > 0)
            assertTrue("Expected no warnings on $tier, got ${summary.warnings}", summary.warnings.isEmpty())
        }

        // A cap below 128x128 (16,384 px) rejects decode and preserves fallback warning.
        val fallbackBoxTris = PrimVolume.build(PrimParams()).faces.sumOf { it.indices.size / 3 }
        val rejectedOut = ByteArrayOutputStream()
        val rejectedSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = rejectedOut,
            sculptBytesProvider = provider,
            maxSculptSourcePixels = 64L * 64L,
        )
        assertEquals(fallbackBoxTris, rejectedSummary.triangleCount)
        assertTrue(
            "Expected sculpt decode fallback warning, got ${rejectedSummary.warnings}",
            rejectedSummary.warnings.any { it.contains("could not be decoded") && it.contains(sculptId.toString()) },
        )

        // Verify J2kDecoder telemetry records <= 64x64 decoded pixels when DWT levels exist.
        val sculpt256Dwt2 = encodeSolidJ2k(width = 256, height = 256, levels = 2)
        val decodedWithDiscard = J2kDecoder.decode(
            bytes = sculpt256Dwt2,
            discardLevels = app.linkpoint.core.image.J2kHeader.discardLevelsFor(
                sculpt256Dwt2,
                OfflineColladaExportHelper.DEFAULT_SCULPT_MAX_DIMENSION,
            ),
            maxSourcePixels = AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels,
        )
        assertTrue(
            "Expected sculpt decode <= 64px, got ${decodedWithDiscard.width}x${decodedWithDiscard.height}",
            decodedWithDiscard.width <= OfflineColladaExportHelper.DEFAULT_SCULPT_MAX_DIMENSION &&
                decodedWithDiscard.height <= OfflineColladaExportHelper.DEFAULT_SCULPT_MAX_DIMENSION,
        )
    }

    @Test
    fun exportBoundsDecodedSculptCacheWithLruEvictionAcrossManyUniqueSculpts() {
        // Within the cache cap (2 unique sculpts), repeated references hit the LRU cache (1 provider call).
        val cachedHitCalls = AtomicInteger(0)
        val tinySculpt = J2kImage(width = 16, height = 16, components = 4, data = ByteArray(16 * 16 * 4))
        val smallA = UUID.randomUUID()
        val smallB = UUID.randomUUID()
        val smallOut = ByteArrayOutputStream()
        val smallSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(
                sculptPrim(localId = 2901L, assetId = smallA),
                sculptPrim(localId = 2902L, assetId = smallB),
                sculptPrim(localId = 2903L, assetId = smallA),
            ),
            output = smallOut,
            decodedSculptProvider = { id ->
                if (id == smallA) {
                    val _ = cachedHitCalls.incrementAndGet()
                }
                tinySculpt
            },
        )
        assertEquals(3, smallSummary.primCount)
        assertEquals("Within LRU cap, repeated sculpt asset should be served from cache", 1, cachedHitCalls.get())

        // 40 unique sculpts exceed DEFAULT_SCULPT_CACHE_MAX_ENTRIES (32).
        // Referencing the first sculpt again at the end must re-invoke the provider due to LRU eviction.
        val uniqueIds = List(40) { UUID.randomUUID() }
        val prims = ArrayList<SimObject>(41)
        for ((idx, id) in uniqueIds.withIndex()) {
            prims += sculptPrim(localId = 3000L + idx, assetId = id)
        }
        // Re-reference the oldest sculpt at the end of the linkset.
        prims += sculptPrim(localId = 3999L, assetId = uniqueIds.first())

        val firstIdCalls = AtomicInteger(0)
        val out = ByteArrayOutputStream()
        val summary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = prims,
            output = out,
            decodedSculptProvider = { id ->
                if (id == uniqueIds.first()) {
                    val _ = firstIdCalls.incrementAndGet()
                }
                tinySculpt
            },
        )
        assertEquals(prims.size, summary.primCount)
        assertTrue("Expected no warnings, got ${summary.warnings}", summary.warnings.isEmpty())
        assertTrue(
            "Oldest sculpt entry should have been evicted from bounded LRU cache and reloaded (calls=${firstIdCalls.get()})",
            firstIdCalls.get() >= 2,
        )

        // Verify byte-cap eviction also works cleanly in staging.
        val cacheDir = Files.createTempDirectory("collada_sculpt_lru_").toFile()
        try {
            val byteCappedFirstCalls = AtomicInteger(0)
            val sculpt64 = J2kImage(width = 64, height = 64, components = 4, data = ByteArray(64 * 64 * 4))
            val idA = UUID.randomUUID()
            val idB = UUID.randomUUID()
            val staged = OfflineColladaExportHelper.stageExportToCacheFile(
                prims = listOf(
                    sculptPrim(localId = 4001L, assetId = idA),
                    sculptPrim(localId = 4002L, assetId = idB),
                    sculptPrim(localId = 4003L, assetId = idA),
                ),
                format = OfflineColladaExportFormat.SINGLE_DAE,
                cacheDir = cacheDir,
                minFreeSpaceBytes = 0L,
                decodedSculptProvider = { id ->
                    if (id == idA) {
                        val _ = byteCappedFirstCalls.incrementAndGet()
                    }
                    sculpt64
                },
                // Enough for 1 entry (16 KiB + overhead), not 2 entries (32 KiB).
                maxSculptCacheBytes = 20L * 1024L,
            )
            OfflineColladaExportHelper.discardStagedFile(cacheDir, staged.file.absolutePath)
            assertTrue(
                "Byte-bounded LRU cache must evict idA when idB is inserted (calls=${byteCappedFirstCalls.get()})",
                byteCappedFirstCalls.get() >= 2,
            )
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }
}
