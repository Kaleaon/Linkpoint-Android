package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class AvatarBodyMeshSilhouetteTest {
    @Test
    fun silhouetteIsSinglePrimitiveUnskinnedAndLowPoly() {
        val face = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE
        val faces = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACES

        assertEquals(1, faces.size)
        assertSame(face, faces[0])
        assertEquals(0, face.faceIndex)
        assertNull("JellyDoll silhouette must not carry skinJoints", face.skinJoints)
        assertNull("JellyDoll silhouette must not carry skinWeights", face.skinWeights)

        val detailedVertexCount = AvatarBodyMesh.FACES.sumOf { it.vertexCount }
        val detailedTriangleCount = AvatarBodyMesh.FACES.sumOf { it.indices.size / 3 }
        val silhouetteTriangles = face.indices.size / 3

        assertTrue("Silhouette must have vertices", face.vertexCount > 50)
        assertTrue("Silhouette must have triangles", silhouetteTriangles > 80)
        assertTrue(
            "Silhouette vertex count (${face.vertexCount}) must be much smaller than detailed body ($detailedVertexCount)",
            face.vertexCount < detailedVertexCount / 4,
        )
        assertTrue(
            "Silhouette triangle count ($silhouetteTriangles) must be much smaller than detailed body ($detailedTriangleCount)",
            silhouetteTriangles < detailedTriangleCount / 4,
        )
    }

    @Test
    fun silhouetteMatchesAvatarRigVerticalBoundsAndProportions() {
        val face = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE
        val pos = face.positions
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        for (i in 0 until face.vertexCount) {
            val x = pos[i * 3]
            val y = pos[i * 3 + 1]
            val z = pos[i * 3 + 2]
            assertTrue("Position X must be finite", x.isFinite())
            assertTrue("Position Y must be finite", y.isFinite())
            assertTrue("Position Z must be finite", z.isFinite())
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }

        val expectedMinZ = -AvatarRig.SOLE_TO_PELVIS
        val expectedMaxZ = AvatarRig.REST_HEIGHT - AvatarRig.SOLE_TO_PELVIS
        assertEquals("Soles must align with -AvatarRig.SOLE_TO_PELVIS", expectedMinZ, minZ, 1e-4f)
        assertEquals("Crown must align with AvatarRig.REST_HEIGHT - SOLE_TO_PELVIS", expectedMaxZ, maxZ, 1e-4f)
        assertEquals("Total silhouette height must match AvatarRig.REST_HEIGHT", AvatarRig.REST_HEIGHT, maxZ - minZ, 1e-4f)

        // Compact humanoid lateral/depth proportions (not T-pose arms sticking out 1.5m wide).
        val widthY = maxY - minY
        val depthX = maxX - minX
        assertTrue("Silhouette width ($widthY) should match standing humanoid proportions", widthY in 0.40f..0.75f)
        assertTrue("Silhouette depth ($depthX) should match standing humanoid proportions", depthX in 0.18f..0.40f)
    }

    @Test
    fun silhouetteHasValidNormalsUvsAndIndices() {
        val face = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE
        assertEquals(0, face.indices.size % 3)
        for (idx in face.indices) {
            assertTrue("Index $idx out of bounds [0, ${face.vertexCount})", idx in 0 until face.vertexCount)
        }

        val nrm = face.normals
        for (i in 0 until face.vertexCount) {
            val nx = nrm[i * 3]
            val ny = nrm[i * 3 + 1]
            val nz = nrm[i * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            assertTrue("Normal $i must be finite unit length (got $len)", len.isFinite() && len in 0.95f..1.05f)
        }

        val uvs = face.uvs
        for (i in uvs.indices) {
            assertTrue("UV $i must be in [0, 1] (got ${uvs[i]})", uvs[i].isFinite() && uvs[i] in 0f..1f)
        }
    }
}
