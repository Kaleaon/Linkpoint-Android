package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID

class OfflineColladaFlexibleWarningTest {

    @Test
    fun `inspectFaceLimitWarnings and export summaries emit rest-pose bake warning for flexible prims`() {
        val flexiblePrim = SimObject(
            localId = 801L,
            fullId = UUID(0L, 801L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
            params = PrimParams(),
            flexible = FlexibleParams(softness = 2, gravity = 0.5f, wind = 1.0f),
        )
        val rigidPrim = flexiblePrim.copy(localId = 802L, fullId = UUID(0L, 802L), flexible = null)

        val rigidPreflight = OfflineColladaExportHelper.inspectFaceLimitWarnings(listOf(rigidPrim))
        assertFalse(
            "Rigid prim must not emit flexible bake warning",
            rigidPreflight.any { it.contains("flexible", ignoreCase = true) },
        )

        val flexPreflight = OfflineColladaExportHelper.inspectFaceLimitWarnings(listOf(flexiblePrim))
        assertTrue(
            "Pre-flight inspection must warn that static COLLADA bakes flexible rest pose; got $flexPreflight",
            flexPreflight.any { it.contains("flexible", ignoreCase = true) && it.contains("rest pose", ignoreCase = true) },
        )

        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(flexiblePrim),
            output = singleOut,
        )
        assertTrue(
            "Single DAE export summary must include flexible bake warning; got ${singleSummary.warnings}",
            singleSummary.warnings.any { it.contains("flexible", ignoreCase = true) && it.contains("rest pose", ignoreCase = true) },
        )

        val tempCacheDir = Files.createTempDirectory("linkpoint-flexi-export-test").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(flexiblePrim),
                output = zipOut,
                cacheDir = tempCacheDir,
                minFreeSpaceBytes = 0L,
            )
            assertTrue(
                "LOD ZIP export summary must include flexible bake warning; got ${zipSummary.warnings}",
                zipSummary.warnings.any { it.contains("flexible", ignoreCase = true) && it.contains("rest pose", ignoreCase = true) },
            )
        } finally {
            val _ = tempCacheDir.deleteRecursively()
        }
    }
}
