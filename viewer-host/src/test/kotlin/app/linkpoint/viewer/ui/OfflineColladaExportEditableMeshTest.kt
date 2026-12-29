package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID

class OfflineColladaExportEditableMeshTest {

    @Test
    fun exportSingleDaeUsesEditableMeshOverridePositions() {
        val prim = SimObject(
            localId = 42L,
            fullId = UUID(0L, 42L),
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val editable = EditableStudioMesh.fromPrim(prim.params)
            .translateVertices(listOf(0), Vec3(0.35f, 0f, 0f))

        val baselineOut = ByteArrayOutputStream()
        val _ = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = baselineOut,
            assetName = "BaselineBox",
        )
        val baselineDae = baselineOut.toString(StandardCharsets.UTF_8.name())

        val editedOut = ByteArrayOutputStream()
        val summary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = editedOut,
            assetName = "EditedBox",
            editableMeshProvider = { id -> if (id == prim.localId) editable else null },
        )
        val editedDae = editedOut.toString(StandardCharsets.UTF_8.name())

        assertEquals(1, summary.geometryCount)
        assertTrue(summary.triangleCount > 0)
        assertNotEquals(baselineDae, editedDae)
        val editedVertexX = editable.vertexPosition(0).x
        val formattedX = String.format(java.util.Locale.US, "%.2f", editedVertexX)
        assertTrue(
            "Expected exported COLLADA to contain edited vertex X=$formattedX",
            editedDae.contains(formattedX),
        )
    }

    @Test
    fun inspectFaceLimitWarningsResolvesEditableMeshOverride() {
        val prim = SimObject(
            localId = 77L,
            fullId = UUID(0L, 77L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val editable = EditableStudioMesh.fromPrim(prim.params)
        val warnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(
            prims = listOf(prim),
            editableMeshProvider = { id -> if (id == prim.localId) editable else null },
        )
        assertTrue("Standard 6-face box should have no face-limit warnings: $warnings", warnings.isEmpty())
    }
}
