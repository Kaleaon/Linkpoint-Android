package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipInputStream

class OfflineColladaExportHelperTest {

    private fun makeNineFaceCutHollowPrim(localId: Long = 2001L): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = Vec3(128f, 128f, 25f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        params = PrimParams(
            pathCurve = 0x10,
            profileCurve = 1,
            profileBegin = 0.1f,
            profileEnd = 0.9f,
            profileHollow = 0.5f,
        ),
    )

    @Test
    fun resolveExportPrimsRespectsScopeAndFallsBackOnEmptySelection() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val p2 = state.createPrim(preset = OfflinePrimShapePreset.CYLINDER)
        val allPrims = state.primsSnapshot()

        val selectedOnly = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = listOf(p1.localId),
            scope = OfflineColladaExportScope.SELECTED,
        )
        assertEquals(listOf(p1.localId), selectedOnly.map { it.localId })

        val fallbackOnEmpty = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = emptyList(),
            scope = OfflineColladaExportScope.SELECTED,
        )
        assertEquals(listOf(p1.localId, p2.localId), fallbackOnEmpty.map { it.localId })

        val allScope = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = listOf(p2.localId),
            scope = OfflineColladaExportScope.ALL_SCENE,
        )
        assertEquals(listOf(p1.localId, p2.localId), allScope.map { it.localId })
    }

    @Test
    fun exportSingleDaeStreamsValidColladaForSinglePrimAndLinkset() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val singleOut = ByteArrayOutputStream()

        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(p1),
            output = singleOut,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        )

        val singleXml = singleOut.toString(Charsets.UTF_8.name())
        assertEquals(1, singleSummary.primCount)
        assertEquals(1, singleSummary.fileCount)
        assertEquals(1, singleSummary.geometryCount)
        assertTrue(singleSummary.triangleCount > 0)
        assertTrue(singleXml.contains("<COLLADA"))
        assertTrue(singleXml.contains("<library_geometries>"))
        assertTrue(singleXml.contains("<library_visual_scenes>"))

        val _ = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        val linksetOut = ByteArrayOutputStream()
        val linksetSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = state.primsSnapshot(),
            output = linksetOut,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        )
        val linksetXml = linksetOut.toString(Charsets.UTF_8.name())
        assertEquals(2, linksetSummary.primCount)
        assertEquals(2, linksetSummary.geometryCount)
        assertTrue(linksetSummary.triangleCount > singleSummary.triangleCount)
        assertTrue(linksetXml.contains("Prim_${p1.localId}"))
    }

    @Test
    fun exportLodZipStreamsFiveColladaEntriesAndCleansUpTempDir() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val _ = state.createPrim(preset = OfflinePrimShapePreset.CYLINDER)
        val cacheDir = Files.createTempDirectory("offline_collada_test_cache_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val summary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = state.primsSnapshot(),
                output = zipOut,
                cacheDir = cacheDir,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
            )

            assertEquals(2, summary.primCount)
            assertEquals(5, summary.fileCount)
            assertEquals(2, summary.geometryCount)
            assertTrue(summary.triangleCount > 0)

            val entries = LinkedHashMap<String, String>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                    zis.closeEntry()
                }
            }

            assertEquals(
                setOf(
                    "high_lod.dae",
                    "medium_lod.dae",
                    "low_lod.dae",
                    "lowest_lod.dae",
                    "physics_convex.dae",
                ),
                entries.keys,
            )
            for ((name, xml) in entries) {
                assertTrue("Entry $name should contain COLLADA root", xml.contains("<COLLADA"))
            }

            // Temporary LOD working directory must be deleted in finally.
            val leftover = cacheDir.listFiles().orEmpty()
            assertEquals("Expected temp LOD dir to be cleaned up", 0, leftover.size)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun nineFacePrimTriggersPreflightWarningFailPolicyAndCleansUpOnLodFailure() {
        val nineFacePrim = makeNineFaceCutHollowPrim()
        val warnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(listOf(nineFacePrim))
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("9"))
        assertTrue(warnings[0].contains("8"))

        // Single .dae with FAIL policy throws FaceLimitExceededException
        try {
            val _ = OfflineColladaExportHelper.exportSingleDaeToStream(
                prims = listOf(nineFacePrim),
                output = ByteArrayOutputStream(),
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
            )
            fail("Expected FaceLimitExceededException under FAIL policy")
        } catch (e: PrimToColladaExporter.FaceLimitExceededException) {
            assertEquals(9, e.faceCount)
            assertEquals(8, e.maxFaces)
        }

        // SPLIT_MESHES and REMAP_EXCESS_FACES both succeed
        val splitSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(nineFacePrim),
            output = ByteArrayOutputStream(),
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
        )
        assertEquals(2, splitSummary.geometryCount)

        val remapSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(nineFacePrim),
            output = ByteArrayOutputStream(),
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
        )
        assertEquals(1, remapSummary.geometryCount)

        // LOD ZIP failure under FAIL policy still cleans up temporary directory
        val cacheDir = Files.createTempDirectory("offline_collada_fail_cache_").toFile()
        try {
            try {
                val _ = OfflineColladaExportHelper.exportLodZipToStream(
                    prims = listOf(nineFacePrim),
                    output = ByteArrayOutputStream(),
                    cacheDir = cacheDir,
                    faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                )
                fail("Expected FaceLimitExceededException for LOD package under FAIL policy")
            } catch (_: PrimToColladaExporter.FaceLimitExceededException) {
                // expected
            }
            assertEquals(0, cacheDir.listFiles().orEmpty().size)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }
}
