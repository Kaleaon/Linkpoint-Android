package app.linkpoint.core.scene

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class AvatarVertexMorphTargetsTest {
    private val expectedPrimaryFaceByParamId = mapOf(
        VisualParams.PARAM_ID_CHIN_CLEFT to AvatarBodyMesh.FACE_HEAD_LOWER,
        VisualParams.PARAM_ID_JOWLS to AvatarBodyMesh.FACE_HEAD_LOWER,
        VisualParams.PARAM_ID_UPPER_CHIN_CLEFT to AvatarBodyMesh.FACE_HEAD_LOWER,
        VisualParams.PARAM_ID_EAR_ANGLE to AvatarBodyMesh.FACE_HEAD_UPPER,
        VisualParams.PARAM_ID_ATTACHED_EARLOBES to AvatarBodyMesh.FACE_HEAD_UPPER,
        VisualParams.PARAM_ID_EYELASH_LENGTH to AvatarBodyMesh.FACE_HEAD_UPPER,
        VisualParams.PARAM_ID_EYE_POP to AvatarBodyMesh.FACE_EYES,
    )

    @Test
    fun all83EditableSlidersReportHasLocalVisualEffectTrue() {
        val sliders = VisualParams.EDITABLE_SLIDERS
        assertEquals(83, sliders.size)
        for (spec in sliders) {
            assertTrue(
                "Expected hasLocalVisualEffect == true for ${spec.label} (id=${spec.id})",
                spec.hasLocalVisualEffect,
            )
        }
    }

    @Test
    fun defaultParamsDecodeToNeutralVertexMorphsAndUseZeroAllocationFastPath() {
        val decoded = VisualParams.decode(VisualParams.defaultParams())
        assertTrue("Default visual params must decode to neutral vertex morphs", decoded.vertexMorphs.isNeutral)
        assertSame(ClassicVertexMorphWeights.NEUTRAL, decoded.vertexMorphs)
        assertSame(AvatarBodyMesh.FACES, AvatarBodyMesh.bindFacesFor(decoded.vertexMorphs))
        assertSame(AvatarBodyMesh.COMPACTED_MESH, AvatarBodyMesh.compactedMeshFor(decoded.vertexMorphs))
    }

    @Test
    fun sweepingEachOfSevenFacialSlidersDeformsExpectedFaceWithZeroRing6SeamGapAndIsReversible() {
        val baseParams = VisualParams.defaultParams()
        val baseFaces = AvatarBodyMesh.FACES
        val pose = AvatarRig.computePose(1.75f)
        val baseSkinned = AvatarBodyMesh.skinFor(pose)

        for ((paramId, expectedFaceIdx) in expectedPrimaryFaceByParamId) {
            val spec = VisualParams.EDITABLE_SLIDERS.first { it.id == paramId }
            val minParams = VisualParams.writeSlider(baseParams, spec, 0f)
            val maxParams = VisualParams.writeSlider(baseParams, spec, 1f)

            val minMorph = VisualParams.decode(minParams).vertexMorphs
            val maxMorph = VisualParams.decode(maxParams).vertexMorphs
            assertFalse("Max value for ${spec.label} must produce non-neutral vertex morph", maxMorph.isNeutral)

            val minFaces = AvatarBodyMesh.bindFacesFor(minMorph)
            val maxFaces = AvatarBodyMesh.bindFacesFor(maxMorph)

            // Sweeping min -> max must measurably deform vertices on the expected primary face.
            val maxDisplacement = maxVertexDelta(minFaces[expectedFaceIdx].positions, maxFaces[expectedFaceIdx].positions)
            assertTrue(
                "Sweeping ${spec.label} (id=$paramId) from min to max must move vertices on face $expectedFaceIdx (maxDelta=$maxDisplacement)",
                maxDisplacement > 0.002f,
            )

            // Body torso and legs must remain untouched (zero-copy reference reuse).
            assertSame(baseFaces[AvatarBodyMesh.FACE_UPPER], maxFaces[AvatarBodyMesh.FACE_UPPER])
            assertSame(baseFaces[AvatarBodyMesh.FACE_LOWER], maxFaces[AvatarBodyMesh.FACE_LOWER])

            // Shared boundary ring 6 (25 vertices) must have zero seam gap in both positions and normals.
            assertRing6SeamContinuous(minFaces, "${spec.label} min")
            assertRing6SeamContinuous(maxFaces, "${spec.label} max")

            // Skinning with the morphed weights must produce distinct skinned positions on the expected face.
            val morphedSkinned = AvatarBodyMesh.skinFor(pose, maxMorph)
            val skinnedDelta = maxVertexDelta(baseSkinned[expectedFaceIdx].positions, morphedSkinned[expectedFaceIdx].positions)
            assertTrue(
                "Skinned avatar face $expectedFaceIdx must reflect ${spec.label} morph (delta=$skinnedDelta)",
                skinnedDelta > 0.001f,
            )

            // Resetting back to default must restore exact neutral bind pose.
            val resetParams = VisualParams.writeSlider(maxParams, spec, spec.defaultNormalized)
            val resetMorph = VisualParams.decode(resetParams).vertexMorphs
            assertTrue("Resetting ${spec.label} to default must return to neutral", resetMorph.isNeutral)
            assertSame(baseFaces, AvatarBodyMesh.bindFacesFor(resetMorph))
        }
    }

    @Test
    fun movingOnlySevenClassicMorphSlidersLeavesJointScalesAndJointOffsetsUnchanged() {
        val baseParams = VisualParams.defaultParams()
        val baseMorph = VisualParams.decode(baseParams)

        var combinedParams = baseParams.copyOf()
        for (paramId in expectedPrimaryFaceByParamId.keys) {
            val spec = VisualParams.EDITABLE_SLIDERS.first { it.id == paramId }
            val minParams = VisualParams.writeSlider(baseParams, spec, 0f)
            val maxParams = VisualParams.writeSlider(baseParams, spec, 1f)
            combinedParams = VisualParams.writeSlider(combinedParams, spec, 1f)

            val minDecoded = VisualParams.decode(minParams)
            val maxDecoded = VisualParams.decode(maxParams)

            assertEquals(
                "jointScales must not change for ${spec.label} at min",
                baseMorph.jointScales,
                minDecoded.jointScales,
            )
            assertEquals(
                "jointOffsets must not change for ${spec.label} at min",
                baseMorph.jointOffsets,
                minDecoded.jointOffsets,
            )
            assertEquals(
                "jointScales must not change for ${spec.label} at max",
                baseMorph.jointScales,
                maxDecoded.jointScales,
            )
            assertEquals(
                "jointOffsets must not change for ${spec.label} at max",
                baseMorph.jointOffsets,
                maxDecoded.jointOffsets,
            )
        }

        val combinedDecoded = VisualParams.decode(combinedParams)
        assertEquals(baseMorph.jointScales, combinedDecoded.jointScales)
        assertEquals(baseMorph.jointOffsets, combinedDecoded.jointOffsets)
        assertFalse(combinedDecoded.vertexMorphs.isNeutral)
    }

    @Test
    fun morphedHeadSubFacesPreserveEs2ActiveJointBudgetAndCompactedPalette() {
        val maxMorph = ClassicVertexMorphWeights(
            eyelashLength = 1.5f,
            eyePop = 1.3f,
            earAngle = 1.5f,
            attachedEarlobes = 1.0f,
            chinCleft = 1.0f,
            jowls = 2.5f,
            upperChinCleft = 1.5f,
        )
        val morphedFaces = AvatarBodyMesh.bindFacesFor(maxMorph)
        val skinJointCount = AvatarBodyMesh.SKIN.jointNames.size

        val lowerCompacted = MeshSkinner.compactFaceJoints(morphedFaces[AvatarBodyMesh.FACE_HEAD_LOWER], skinJointCount, 24)
        val upperCompacted = MeshSkinner.compactFaceJoints(morphedFaces[AvatarBodyMesh.FACE_HEAD_UPPER], skinJointCount, 24)
        assertTrue("FACE_HEAD_LOWER must stay <= 24 active joints for ES2", lowerCompacted != null && lowerCompacted.activeJointIndices.size <= 24)
        assertTrue("FACE_HEAD_UPPER must stay <= 24 active joints for ES2", upperCompacted != null && upperCompacted.activeJointIndices.size <= 24)

        val compactedMesh = AvatarBodyMesh.compactedMeshFor(maxMorph)
        assertArrayEquals(AvatarBodyMesh.COMPACTED_MESH.activeJointIndices, compactedMesh.activeJointIndices)
        assertEquals(AvatarBodyMesh.COMPACTED_MESH.boneCount, compactedMesh.boneCount)
    }

    private fun assertRing6SeamContinuous(faces: List<MeshFace>, label: String) {
        val lower = faces[AvatarBodyMesh.FACE_HEAD_LOWER]
        val upper = faces[AvatarBodyMesh.FACE_HEAD_UPPER]
        val ringStride = 25
        val lowerRing6Start = lower.vertexCount - ringStride
        for (s in 0 until ringStride) {
            val l3 = (lowerRing6Start + s) * 3
            val u3 = s * 3
            for (axis in 0..2) {
                assertEquals(
                    "Ring 6 position seam mismatch ($label, s=$s, axis=$axis)",
                    lower.positions[l3 + axis],
                    upper.positions[u3 + axis],
                    0f,
                )
                assertEquals(
                    "Ring 6 normal seam mismatch ($label, s=$s, axis=$axis)",
                    lower.normals[l3 + axis],
                    upper.normals[u3 + axis],
                    1e-6f,
                )
            }
        }
    }

    private fun maxVertexDelta(a: FloatArray, b: FloatArray): Float {
        assertEquals(a.size, b.size)
        var maxDist = 0f
        var i = 0
        while (i + 2 < a.size) {
            val dx = a[i] - b[i]
            val dy = a[i + 1] - b[i + 1]
            val dz = a[i + 2] - b[i + 2]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d > maxDist) maxDist = d
            i += 3
        }
        return maxDist
    }
}
