package app.linkpoint.core

import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EditableStudioMeshTest {
    @Test
    fun primConversionPreservesAllFaceBuffers() {
        val shapes = listOf(
            PrimParams(),
            PrimParams(profileCurve = 0, profileHollow = 0.5f, profileBegin = 0.2f),
            PrimParams(pathCurve = 0x20, profileCurve = 5),
            PrimParams(pathCurve = 0x20, profileCurve = 0, pathScaleY = 0.25f),
        )
        for (params in shapes) {
            val generated = PrimVolume.build(params)
            val editable = EditableStudioMesh.fromPrim(params)
            val converted = editable.toPrimMesh()
            assertEquals(generated.faces.map { it.faceIndex }, converted.faces.map { it.faceIndex })
            assertEquals(generated.faces.sumOf { it.indices.size / 3 }, editable.triangleCount)
            for ((source, result) in generated.faces.zip(converted.faces)) {
                assertArrayEquals(source.positions, result.positions, 0f)
                assertArrayEquals(source.normals, result.normals, 0f)
                assertArrayEquals(source.uvs, result.uvs, 0f)
                assertArrayEquals(source.indices, result.indices)
            }
        }
    }

    @Test
    fun weldedCornerMovesAcrossMaterialFacesWithoutChangingUvsOrOldSnapshot() {
        val source = PrimVolume.build(PrimParams())
        val editable = EditableStudioMesh.fromMesh(source, weldCoincidentVertices = true)
        val corner = Vec3(0.5f, 0.5f, 0.5f)
        val id = (0 until editable.vertexCount).first { editable.vertexPosition(it) == corner }
        val delta = Vec3(0.2f, 0f, 0f)
        val moved = editable.translateVertices(listOf(id, id), delta)
        val converted = moved.toPrimMesh()
        assertEquals(corner, editable.vertexPosition(id))
        assertEquals(corner + delta, moved.vertexPosition(id))
        var materialFacesChanged = 0
        for ((before, after) in source.faces.zip(converted.faces)) {
            var modified = false
            for (i in 0 until before.vertexCount) {
                val start = Vec3(before.positions[i * 3], before.positions[i * 3 + 1], before.positions[i * 3 + 2])
                val end = Vec3(after.positions[i * 3], after.positions[i * 3 + 1], after.positions[i * 3 + 2])
                val normal = Vec3(after.normals[i * 3], after.normals[i * 3 + 1], after.normals[i * 3 + 2])
                assertEquals(if (start == corner) start + delta else start, end)
                assertTrue(normal.length().isFinite())
                assertEquals(1f, normal.length(), 1e-4f)
                modified = modified || start == corner
            }
            if (modified) materialFacesChanged++
            assertArrayEquals(before.uvs, after.uvs, 0f)
            assertArrayEquals(before.indices, after.indices)
        }
        assertTrue(materialFacesChanged >= 3)
        assertArrayEquals(source.bounds()!!, editable.toPrimMesh().bounds()!!, 0f)
        assertEquals(0.7f, converted.bounds()!![3], 1e-6f)
    }

    @Test
    fun edgeAndTriangleSelectionsTranslateSharedVerticesOnlyOnce() {
        val mesh = EditableStudioMesh.fromPrim(PrimParams())
        val triangle = mesh.triangle(0)
        val selected = setOf(triangle.a, triangle.b, triangle.c)
        val edgeIds = (0 until mesh.edgeCount).filter { id ->
            val edge = mesh.edge(id)
            edge.first in selected && edge.second in selected
        }
        assertEquals(3, edgeIds.size)
        val delta = Vec3(0f, 0f, 0.25f)
        val edgeMove = mesh.translateEdges(edgeIds, delta)
        val faceMove = mesh.translateTriangles(listOf(0, 0), delta)
        for (id in 0 until mesh.vertexCount) {
            val expected = mesh.vertexPosition(id) + if (id in selected) delta else Vec3.ZERO
            assertEquals(expected, edgeMove.vertexPosition(id))
            assertEquals(expected, faceMove.vertexPosition(id))
        }
    }

    @Test
    fun importedMeshKeepsDisconnectedCoincidentVerticesAndOwnsItsBuffers() {
        val positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        val source = PrimMesh(
            listOf(
                MeshFace(0, positions, normals, uvs, intArrayOf(0, 1, 2)),
                MeshFace(1, positions, normals, uvs, intArrayOf(0, 1, 2)),
            ),
        )
        val editable = EditableStudioMesh.fromMesh(source)
        assertEquals(6, editable.vertexCount)
        assertEquals(3, EditableStudioMesh.fromMesh(source, weldCoincidentVertices = true).vertexCount)
        positions[0] = 99f
        val converted = editable.toPrimMesh()
        assertEquals(0f, converted.faces[0].positions[0], 0f)
        converted.faces[1].positions[0] = 42f
        assertEquals(0f, editable.toPrimMesh().faces[1].positions[0], 0f)
        val moved = editable.translateVertices(listOf(0), Vec3(1f, 0f, 0f)).toPrimMesh()
        assertEquals(1f, moved.faces[0].positions[0], 0f)
        assertEquals(0f, moved.faces[1].positions[0], 0f)
    }

    @Test
    fun editedPrimExportsThroughExistingValidatedColladaPipeline() {
        val mesh = EditableStudioMesh.fromPrim(PrimParams())
        val moved = mesh.translateTriangles(listOf(0), Vec3(0f, 0f, 0.1f))
        val result = PrimToColladaExporter.exportPrimMesh(moved.toPrimMesh(), name = "EditedPrim")
        assertEquals(1, result.summary.geometryCount)
        assertEquals(mesh.triangleCount, result.summary.triangleCount)
        assertNotNull(result.summary.validation)
        assertTrue(result.daeBytes.isNotEmpty())
    }

    @Test
    fun invalidSelectionsAndMalformedGeometryAreRejectedWithoutEditing() {
        val mesh = EditableStudioMesh.fromPrim(PrimParams())
        val positionBefore = mesh.vertexPosition(0)
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = mesh.translateVertices(listOf(-1), Vec3.ZERO)
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = mesh.translateVertices(listOf(0), Vec3(Float.NaN, 0f, 0f))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = mesh.translateTriangles(listOf(mesh.triangleCount), Vec3.ZERO)
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = EditableStudioMesh.fromMesh(PrimMesh(listOf(MeshFace(0, FloatArray(3), FloatArray(3), FloatArray(2), intArrayOf(0, 1, 2)))))
        }
        assertEquals(positionBefore, mesh.vertexPosition(0))
    }
}
