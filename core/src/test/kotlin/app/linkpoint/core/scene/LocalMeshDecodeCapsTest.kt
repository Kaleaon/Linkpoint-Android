package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.reloadLocalMesh
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMeshDecodeCapsTest {

    private fun buildTestCubeDae(): ByteArray = PrimToColladaExporter.exportPrimParams(
        params = PrimParams(),
        name = "TestCube",
    ).daeBytes

    @Test
    fun decodeAllLodsEnforcesConstrainedAndStandardInflationCaps() {
        val cubeDae = buildTestCubeDae()
        val parsed = MeshUploadEncoder.parseCollada(cubeDae, "cube.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed)

        // Both CONSTRAINED and STANDARD caps decode normal small meshes cleanly.
        val constrainedDecoded = MeshUploadEncoder.decodeAllLods(
            llMeshBytes = encoded.llMeshBytes,
            maxInflatedBytes = AssetStreamingTier.fromDeviceTier(DeviceTier.CONSTRAINED).meshMaxInflatedBytes,
            maxTotalDecodedBytes = LocalMeshRegistry.budgetForTier(DeviceTier.CONSTRAINED).maxTotalBytes,
        )
        assertEquals(LlMesh.LODS.toSet(), constrainedDecoded.keys)

        val standardDecoded = MeshUploadEncoder.decodeAllLods(
            llMeshBytes = encoded.llMeshBytes,
            maxInflatedBytes = AssetStreamingTier.fromDeviceTier(DeviceTier.STANDARD).meshMaxInflatedBytes,
            maxTotalDecodedBytes = LocalMeshRegistry.budgetForTier(DeviceTier.STANDARD).maxTotalBytes,
        )
        assertEquals(LlMesh.LODS.toSet(), standardDecoded.keys)

        // Tight inflation cap rejects compressed blocks that inflate past maxInflatedBytes.
        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.decodeAllLods(
                llMeshBytes = encoded.llMeshBytes,
                maxInflatedBytes = 64,
            )
        }
        assertTrue(
            "Expected inflation limit error, got: ${err.message}",
            err.message.orEmpty().contains("too large", ignoreCase = true),
        )
    }

    @Test
    fun decodeAllLodsFailsFastWithLocalMeshBudgetExceededExceptionWhenCumulativeBytesExceedCap() {
        val sphereDae = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(pathCurve = 0x20, profileCurve = 5),
            name = "TestSphere",
        ).daeBytes
        val parsed = MeshUploadEncoder.parseCollada(sphereDae, "sphere.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed)

        val allLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)
        val highBytes = MeshFetcher.estimateDecodedMeshBytes(allLods.getValue("high_lod"))
        val totalBytes = allLods.values.sumOf { MeshFetcher.estimateDecodedMeshBytes(it) }
        assertTrue("Expected multi-LOD total bytes > high_lod bytes", totalBytes > highBytes)

        // Budget smaller than high_lod fails on the very first LOD.
        val tooSmallBudget = (highBytes - 1L).coerceAtLeast(1L)
        val firstLodEx = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = MeshUploadEncoder.decodeAllLods(
                llMeshBytes = encoded.llMeshBytes,
                maxInflatedBytes = AssetStreamingTier.CONSTRAINED.meshMaxInflatedBytes,
                maxTotalDecodedBytes = tooSmallBudget,
            )
        }
        assertEquals(tooSmallBudget, firstLodEx.maxBytes)

        // Budget allowing high_lod but less than cumulative 4-LOD total fails mid-loop.
        val partialBudget = (totalBytes - 1L).coerceAtLeast(highBytes)
        val cumulativeEx = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = MeshUploadEncoder.decodeAllLods(
                llMeshBytes = encoded.llMeshBytes,
                maxInflatedBytes = AssetStreamingTier.CONSTRAINED.meshMaxInflatedBytes,
                maxTotalDecodedBytes = partialBudget,
            )
        }
        assertEquals(partialBudget, cumulativeEx.maxBytes)

        // Exact cumulative total succeeds.
        val exact = MeshUploadEncoder.decodeAllLods(
            llMeshBytes = encoded.llMeshBytes,
            maxInflatedBytes = AssetStreamingTier.CONSTRAINED.meshMaxInflatedBytes,
            maxTotalDecodedBytes = totalBytes,
        )
        assertEquals(LlMesh.LODS.toSet(), exact.keys)
    }

    @Test
    fun viewerSessionReloadLocalMeshEnforcesTierCapsAndCumulativeBudgetAcrossTiers() = runTest {
        val noHttp = object : Http {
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
        val sphereDae = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(pathCurve = 0x20, profileCurve = 5),
            name = "ReloadSphere",
        ).daeBytes
        val parsed = MeshUploadEncoder.parseCollada(sphereDae, "sphere.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed)
        val allLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)
        val decodedTotalBytes = allLods.values.sumOf { MeshFetcher.estimateDecodedMeshBytes(it) }
        val smallCubeDae = buildTestCubeDae()

        for (tier in listOf(DeviceTier.CONSTRAINED, DeviceTier.STANDARD)) {
            val session = createTestViewerSession(
                http = noHttp,
                scope = backgroundScope,
                deviceTier = tier,
            )
            // Register a tiny entry first.
            val entry = session.localMeshes.register(
                displayName = "cube",
                sourceFileName = "cube.dae",
                sourceBytes = smallCubeDae,
                decodedLods = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false)),
                lodTriangleCounts = mapOf(MeshLodTier.HIGH to 12),
            ).first

            // Reload succeeds under the tier's normal budget.
            val reloaded = session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = sphereDae,
                sourceFileName = "sphere.dae",
            )
            assertTrue("Expected reload to succeed on $tier", reloaded != null)

            // Tighten registry maxTotalBytes so source fits, but cumulative decoded LODs exceed it.
            val tightBudget = (decodedTotalBytes - 1L).coerceAtLeast(sphereDae.size.toLong() + 1L)
            assertTrue("Sphere source must fit under tightBudget", sphereDae.size.toLong() <= tightBudget)
            val _ = session.localMeshes.updateBudget(maxEntries = 4, maxTotalBytes = tightBudget)
            val reRegistered = session.localMeshes.register(
                displayName = "tiny",
                sourceFileName = "tiny.dae",
                sourceBytes = ByteArray(16),
                decodedLods = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false)),
                lodTriangleCounts = mapOf(MeshLodTier.HIGH to 1),
            ).first

            val ex = assertThrows(LocalMeshBudgetExceededException::class.java) {
                val _ = session.reloadLocalMesh(
                    localMeshId = reRegistered.id,
                    sourceBytes = sphereDae,
                    sourceFileName = "sphere.dae",
                )
            }
            assertEquals(tightBudget, ex.maxBytes)
        }
    }
}
