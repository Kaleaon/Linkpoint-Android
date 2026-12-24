package app.linkpoint.core.scene

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AvatarBodyMeshMorphTargetsTest {
    @Test
    fun `MORPH_TARGETS exports 7 targets aligned to COMPACTED_MESH vertex count and face offsets`() {
        val compactedFaces = AvatarBodyMesh.COMPACTED_MESH.faces
        val table = AvatarBodyMesh.MORPH_TARGETS

        assertEquals(ClassicVertexMorphWeights.TARGET_COUNT, table.targetCount)
        assertEquals(7, table.targets.size)
        assertEquals(compactedFaces.size, table.faceVertexOffsets.size)
        assertEquals(compactedFaces.size, table.faceVertexCounts.size)

        var expectedOffset = 0
        for (i in compactedFaces.indices) {
            assertEquals("Face $i vertex offset mismatch", expectedOffset, table.faceVertexOffsets[i])
            assertEquals("Face $i vertex count mismatch", compactedFaces[i].vertexCount, table.faceVertexCounts[i])
            expectedOffset += compactedFaces[i].vertexCount
        }
        assertEquals(expectedOffset, table.totalVertices)

        for ((idx, target) in table.targets.withIndex()) {
            assertEquals(idx, target.targetIndex)
            assertEquals(table.totalVertices * 3, target.positionDeltas.size)
            assertEquals(table.totalVertices * 4, target.morphedTangents.size)
        }
    }

    @Test
    fun `MORPH_TARGETS has zero deltas and neutral tangents on FACE_UPPER and FACE_LOWER across all 7 targets`() {
        val compactedFaces = AvatarBodyMesh.COMPACTED_MESH.faces
        val table = AvatarBodyMesh.MORPH_TARGETS
        val neutralUpperTangents = ShortArray(compactedFaces[AvatarBodyMesh.FACE_UPPER].vertexCount * 4).also {
            MeshTangentFrames.packFaceTangentsShort4Into(compactedFaces[AvatarBodyMesh.FACE_UPPER], it)
        }
        val neutralLowerTangents = ShortArray(compactedFaces[AvatarBodyMesh.FACE_LOWER].vertexCount * 4).also {
            MeshTangentFrames.packFaceTangentsShort4Into(compactedFaces[AvatarBodyMesh.FACE_LOWER], it)
        }

        for (target in table.targets) {
            for (unmorphedFace in listOf(AvatarBodyMesh.FACE_UPPER, AvatarBodyMesh.FACE_LOWER)) {
                val baseVert = table.faceVertexOffsets[unmorphedFace]
                val count = table.faceVertexCounts[unmorphedFace]
                for (k in (baseVert * 3) until ((baseVert + count) * 3)) {
                    assertEquals(
                        "Target ${target.name} must have zero position delta on face $unmorphedFace",
                        0f,
                        target.positionDeltas[k],
                        0f,
                    )
                }
            }
            val upperSlice = target.morphedTangents.copyOfRange(
                table.faceVertexOffsets[AvatarBodyMesh.FACE_UPPER] * 4,
                (table.faceVertexOffsets[AvatarBodyMesh.FACE_UPPER] + table.faceVertexCounts[AvatarBodyMesh.FACE_UPPER]) * 4,
            )
            val lowerSlice = target.morphedTangents.copyOfRange(
                table.faceVertexOffsets[AvatarBodyMesh.FACE_LOWER] * 4,
                (table.faceVertexOffsets[AvatarBodyMesh.FACE_LOWER] + table.faceVertexCounts[AvatarBodyMesh.FACE_LOWER]) * 4,
            )
            assertArrayEquals("Target ${target.name} must keep neutral FACE_UPPER tangents", neutralUpperTangents, upperSlice)
            assertArrayEquals("Target ${target.name} must keep neutral FACE_LOWER tangents", neutralLowerTangents, lowerSlice)
        }
    }

    @Test
    fun `MORPH_TARGETS carries non-zero position deltas and morphed tangents on expected morphable faces`() {
        val compactedFaces = AvatarBodyMesh.COMPACTED_MESH.faces
        val table = AvatarBodyMesh.MORPH_TARGETS
        val neutralTangentsByFace = Array(compactedFaces.size) { faceIdx ->
            ShortArray(compactedFaces[faceIdx].vertexCount * 4).also {
                MeshTangentFrames.packFaceTangentsShort4Into(compactedFaces[faceIdx], it)
            }
        }

        fun maxPositionDeltaOnFace(target: AvatarBodyMesh.MorphTargetData, faceIdx: Int): Float {
            val base = table.faceVertexOffsets[faceIdx] * 3
            val end = base + table.faceVertexCounts[faceIdx] * 3
            var maxAbs = 0f
            for (i in base until end) {
                val v = abs(target.positionDeltas[i])
                if (v > maxAbs) maxAbs = v
            }
            return maxAbs
        }

        fun hasChangedTangentOnFace(target: AvatarBodyMesh.MorphTargetData, faceIdx: Int): Boolean {
            val base = table.faceVertexOffsets[faceIdx] * 4
            val neutral = neutralTangentsByFace[faceIdx]
            for (i in neutral.indices) {
                if (target.morphedTangents[base + i] != neutral[i]) return true
            }
            return false
        }

        val lowerHeadTargets = listOf(
            ClassicVertexMorphWeights.TARGET_CHIN_CLEFT,
            ClassicVertexMorphWeights.TARGET_JOWLS,
            ClassicVertexMorphWeights.TARGET_UPPER_CHIN_CLEFT,
        )
        for (idx in lowerHeadTargets) {
            val t = table.targets[idx]
            assertTrue("${t.name} must deform FACE_HEAD_LOWER", maxPositionDeltaOnFace(t, AvatarBodyMesh.FACE_HEAD_LOWER) > 0.002f)
            assertTrue("${t.name} must update tangents on FACE_HEAD_LOWER", hasChangedTangentOnFace(t, AvatarBodyMesh.FACE_HEAD_LOWER))
            assertEquals("${t.name} must not deform FACE_EYES", 0f, maxPositionDeltaOnFace(t, AvatarBodyMesh.FACE_EYES), 0f)
        }

        val upperHeadTargets = listOf(
            ClassicVertexMorphWeights.TARGET_EYELASH_LENGTH,
            ClassicVertexMorphWeights.TARGET_EAR_ANGLE,
            ClassicVertexMorphWeights.TARGET_ATTACHED_EARLOBES,
        )
        for (idx in upperHeadTargets) {
            val t = table.targets[idx]
            assertTrue("${t.name} must deform FACE_HEAD_UPPER", maxPositionDeltaOnFace(t, AvatarBodyMesh.FACE_HEAD_UPPER) > 0.002f)
            assertTrue("${t.name} must update tangents on FACE_HEAD_UPPER", hasChangedTangentOnFace(t, AvatarBodyMesh.FACE_HEAD_UPPER))
            assertEquals("${t.name} must not deform FACE_EYES", 0f, maxPositionDeltaOnFace(t, AvatarBodyMesh.FACE_EYES), 0f)
        }

        val eyePop = table.targets[ClassicVertexMorphWeights.TARGET_EYE_POP]
        assertTrue("eyePop must deform FACE_HEAD_UPPER", maxPositionDeltaOnFace(eyePop, AvatarBodyMesh.FACE_HEAD_UPPER) > 0.002f)
        assertTrue("eyePop must deform FACE_EYES", maxPositionDeltaOnFace(eyePop, AvatarBodyMesh.FACE_EYES) > 0.005f)
        assertTrue("eyePop must update tangents on FACE_EYES", hasChangedTangentOnFace(eyePop, AvatarBodyMesh.FACE_EYES))
    }

    @Test
    fun `ClassicVertexMorphWeights writeToFloatArray preserves canonical 7-target order`() {
        val weights = ClassicVertexMorphWeights(
            eyelashLength = 0.1f,
            eyePop = 0.2f,
            earAngle = 0.3f,
            attachedEarlobes = 0.4f,
            chinCleft = 0.5f,
            jowls = 0.6f,
            upperChinCleft = 0.7f,
        )
        val arr = weights.toFloatArray()
        assertEquals(7, arr.size)
        assertEquals(0.1f, arr[ClassicVertexMorphWeights.TARGET_EYELASH_LENGTH], 0f)
        assertEquals(0.2f, arr[ClassicVertexMorphWeights.TARGET_EYE_POP], 0f)
        assertEquals(0.3f, arr[ClassicVertexMorphWeights.TARGET_EAR_ANGLE], 0f)
        assertEquals(0.4f, arr[ClassicVertexMorphWeights.TARGET_ATTACHED_EARLOBES], 0f)
        assertEquals(0.5f, arr[ClassicVertexMorphWeights.TARGET_CHIN_CLEFT], 0f)
        assertEquals(0.6f, arr[ClassicVertexMorphWeights.TARGET_JOWLS], 0f)
        assertEquals(0.7f, arr[ClassicVertexMorphWeights.TARGET_UPPER_CHIN_CLEFT], 0f)
    }
}
