package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Behavioral unit tests for [MeshSkinner.skinFace], [MeshSkinner.skinFaceInto], and
 * [MeshSkinner.CpuSkinScratch]: inverse-transpose normal transforms under non-uniform scale,
 * degenerate matrix fallback safety, bit-for-bit parity, and scratch buffer reuse.
 */
class MeshSkinnerTest {
    private fun identity4(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun scale4(sx: Float, sy: Float, sz: Float): FloatArray = floatArrayOf(
        sx, 0f, 0f, 0f,
        0f, sy, 0f, 0f,
        0f, 0f, sz, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun makeSkin(
        jointNames: List<String> = listOf("mPelvis", "CHEST"),
        bindShape: FloatArray = identity4(),
    ): LlMesh.MeshSkin = LlMesh.MeshSkin(
        jointNames = jointNames,
        bindShape = bindShape,
        inverseBind = List(jointNames.size) { identity4() },
        altInverseBind = null,
        pelvisOffset = null,
    )

    @Test
    fun skinFaceProducesOrthogonalInverseTransposeNormalsUnderNonUniformScale() {
        val skin = makeSkin(listOf("mPelvis"))
        val pose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT)

        // Triangle on the slanted plane x + y = 1 (tangent1 = (-1, 1, 0), tangent2 = (0, 0, 1),
        // unit normal = (1/sqrt(2), 1/sqrt(2), 0)).
        val invSqrt2 = (1.0 / sqrt(2.0)).toFloat()
        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                1f, 0f, 1f,
            ),
            normals = floatArrayOf(
                invSqrt2, invSqrt2, 0f,
                invSqrt2, invSqrt2, 0f,
                invSqrt2, invSqrt2, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(
                0, 0, 0, 0,
                0, 0, 0, 0,
                0, 0, 0, 0,
            ),
            skinWeights = floatArrayOf(
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
            ),
        )

        // Strongly anisotropic fitted-mesh scale: (4x, 0.5x, 1x).
        val boneMatrix = scale4(4f, 0.5f, 1f)
        val skinned = MeshSkinner.skinFace(face, skin, pose, arrayOf(boneMatrix))

        // Deformed triangle edges:
        // e1 = v1 - v0 = (-4, 0.5, 0), e2 = v2 - v0 = (0, 0, 1)
        val e1x = skinned.positions[3] - skinned.positions[0]
        val e1y = skinned.positions[4] - skinned.positions[1]
        val e1z = skinned.positions[5] - skinned.positions[2]
        val e2x = skinned.positions[6] - skinned.positions[0]
        val e2y = skinned.positions[7] - skinned.positions[1]
        val e2z = skinned.positions[8] - skinned.positions[2]

        // Expected inverse-transpose normal: normalize((1/4, 1/0.5, 0)) = normalize((0.25, 2.0, 0)).
        val expectedLen = sqrt(0.25f * 0.25f + 2f * 2f)
        val expNx = 0.25f / expectedLen
        val expNy = 2f / expectedLen

        for (v in 0 until 3) {
            val nx = skinned.normals[v * 3]
            val ny = skinned.normals[v * 3 + 1]
            val nz = skinned.normals[v * 3 + 2]
            assertEquals("nx mismatch at vertex $v", expNx, nx, 1e-5f)
            assertEquals("ny mismatch at vertex $v", expNy, ny, 1e-5f)
            assertEquals("nz mismatch at vertex $v", 0f, nz, 1e-5f)

            val dot1 = nx * e1x + ny * e1y + nz * e1z
            val dot2 = nx * e2x + ny * e2y + nz * e2z
            assertEquals("Normal must be orthogonal to edge 1", 0f, dot1, 1e-5f)
            assertEquals("Normal must be orthogonal to edge 2", 0f, dot2, 1e-5f)
        }
    }

    @Test
    fun skinFaceFallbackVerticesUseInverseTransposeNormalMatrix() {
        // Non-uniform bindShape scale with zero weights so vertices take the fallback path.
        val bindShape = scale4(3f, 0.5f, 2f)
        val skin = makeSkin(listOf("mPelvis"), bindShape = bindShape)
        val pose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT)

        val invSqrt2 = (1.0 / sqrt(2.0)).toFloat()
        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                1f, 0f, 1f,
            ),
            normals = floatArrayOf(
                invSqrt2, invSqrt2, 0f,
                invSqrt2, invSqrt2, 0f,
                invSqrt2, invSqrt2, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = null,
            skinWeights = null,
        )

        val skinned = MeshSkinner.skinFace(face, skin, pose, arrayOf(identity4()))

        val e1x = skinned.positions[3] - skinned.positions[0]
        val e1y = skinned.positions[4] - skinned.positions[1]
        val e1z = skinned.positions[5] - skinned.positions[2]
        val e2x = skinned.positions[6] - skinned.positions[0]
        val e2y = skinned.positions[7] - skinned.positions[1]
        val e2z = skinned.positions[8] - skinned.positions[2]

        for (v in 0 until 3) {
            val nx = skinned.normals[v * 3]
            val ny = skinned.normals[v * 3 + 1]
            val nz = skinned.normals[v * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("Fallback normal must be unit length", 1f, len, 1e-5f)
            assertEquals("Fallback normal must be orthogonal to edge 1", 0f, nx * e1x + ny * e1y + nz * e1z, 1e-5f)
            assertEquals("Fallback normal must be orthogonal to edge 2", 0f, nx * e2x + ny * e2y + nz * e2z, 1e-5f)
        }
    }

    @Test
    fun skinFaceHandlesSingularNearZeroAndNonFiniteMatricesWithoutNaN() {
        val skin = makeSkin(listOf("zero", "singular", "tiny", "nan"))
        val pose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT)

        val zeroMat = FloatArray(16)
        val singularMat = scale4(2f, 0f, 3f) // det == 0, non-zero upper 3x3
        val tinyMat = scale4(1e-7f, 1e-7f, 1e-7f) // det == 1e-21 < 1e-12
        val nanMat = identity4().also {
            it[0] = Float.NaN
            it[5] = Float.POSITIVE_INFINITY
        }

        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1f, 1f, 1f,
            ),
            normals = floatArrayOf(
                1f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
            ),
            uvs = FloatArray(8),
            indices = intArrayOf(0, 1, 2, 1, 2, 3),
            skinJoints = intArrayOf(
                0, 0, 0, 0,
                1, 0, 0, 0,
                2, 0, 0, 0,
                3, 0, 0, 0,
            ),
            skinWeights = floatArrayOf(
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
            ),
        )

        val skinned = MeshSkinner.skinFace(face, skin, pose, arrayOf(zeroMat, singularMat, tinyMat, nanMat))
        for (v in 0 until face.vertexCount) {
            val nx = skinned.normals[v * 3]
            val ny = skinned.normals[v * 3 + 1]
            val nz = skinned.normals[v * 3 + 2]
            assertTrue("nx must be finite at v=$v (got $nx)", nx.isFinite())
            assertTrue("ny must be finite at v=$v (got $ny)", ny.isFinite())
            assertTrue("nz must be finite at v=$v (got $nz)", nz.isFinite())
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("Degenerate vertex $v must produce unit normal", 1f, len, 1e-5f)
        }
        // Zero and NaN bone matrices must fall back to unit Z normal (0, 0, 1).
        assertEquals(0f, skinned.normals[0], 1e-6f)
        assertEquals(0f, skinned.normals[1], 1e-6f)
        assertEquals(1f, skinned.normals[2], 1e-6f)
        assertEquals(0f, skinned.normals[9], 1e-6f)
        assertEquals(0f, skinned.normals[10], 1e-6f)
        assertEquals(1f, skinned.normals[11], 1e-6f)
        // Singular matrix with valid raw X normal (1, 0, 0) falls back to raw upper 3x3 -> (1, 0, 0).
        assertTrue(abs(skinned.normals[3] - 1f) < 1e-5f)
    }

    @Test
    fun skinFaceIntoMatchesSkinFaceBitForBitAndReusesScratchBuffers() {
        val skin = AvatarBodyMesh.SKIN
        val pose1 = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.25f)
        val pose2 = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.RUN, phaseSeconds = 0.90f)

        val scratch = MeshSkinner.CpuSkinScratch()
        val flatPal = MeshSkinner.paletteInto(skin, pose1)
        val arrayPal = MeshSkinner.palette(skin, pose1)

        val face0 = AvatarBodyMesh.FACES.first()
        val expected0 = MeshSkinner.skinFace(face0, skin, pose1, arrayPal)
        val written0 = MeshSkinner.skinFaceInto(face0, skin, pose1, flatPal, scratch)
        assertEquals(face0.vertexCount, written0)

        for (i in 0 until face0.vertexCount * 3) {
            assertEquals(
                "Position bit mismatch at index $i",
                expected0.positions[i].toBits(),
                scratch.positions[i].toBits(),
            )
            assertEquals(
                "Normal bit mismatch at index $i",
                expected0.normals[i].toBits(),
                scratch.normals[i].toBits(),
            )
        }

        // Warm up across all faces so scratch grows to the largest face.
        for (face in AvatarBodyMesh.FACES) {
            val _ = MeshSkinner.skinFaceInto(face, skin, pose1, flatPal, scratch)
        }
        val posRef = scratch.positions
        val nrmRef = scratch.normals
        val nrmMatRef = scratch.normalMatrices

        // Subsequent frame with a new pose reuses every scratch array without reallocating.
        val flatPal2 = MeshSkinner.paletteInto(skin, pose2, flatPal)
        assertSame(flatPal, flatPal2)
        val arrayPal2 = MeshSkinner.palette(skin, pose2)
        for (face in AvatarBodyMesh.FACES) {
            val expected = MeshSkinner.skinFace(face, skin, pose2, arrayPal2)
            val written = MeshSkinner.skinFaceInto(face, skin, pose2, flatPal2, scratch)
            assertEquals(face.vertexCount, written)
            assertSame("positions scratch must be reused", posRef, scratch.positions)
            assertSame("normals scratch must be reused", nrmRef, scratch.normals)
            assertSame("normalMatrices scratch must be reused", nrmMatRef, scratch.normalMatrices)
            for (i in 0 until face.vertexCount * 3) {
                assertEquals(expected.positions[i].toBits(), scratch.positions[i].toBits())
                assertEquals(expected.normals[i].toBits(), scratch.normals[i].toBits())
            }
        }
    }

    @Test
    fun compactMeshJointsRemapsMultiFaceIndicesAndMatchesUncompactedFittedMeshSkinning() {
        val skin = AvatarBodyMesh.SKIN
        // Pick scattered skeleton joints + non-uniform fitted-mesh collision volumes across 2 faces.
        val pelvis = AvatarRig.JOINT_INDEX.getValue("mPelvis")
        val chestVol = AvatarRig.JOINT_INDEX.getValue("CHEST")
        val upperArmLVol = AvatarRig.JOINT_INDEX.getValue("L_UPPER_ARM")
        val head = AvatarRig.JOINT_INDEX.getValue("mHead")
        val kneeR = AvatarRig.JOINT_INDEX.getValue("mKneeRight")

        val faceA = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0.05f, 0.02f, 0.30f,
                0.10f, 0.18f, 0.44f,
                -0.02f, 0.0f, 0.65f,
            ),
            normals = floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(
                pelvis, chestVol, 0, 0,
                chestVol, upperArmLVol, 0, 0,
                head, chestVol, 0, 0,
            ),
            skinWeights = floatArrayOf(
                0.4f, 0.6f, 0f, 0f,
                0.35f, 0.65f, 0f, 0f,
                0.7f, 0.3f, 0f, 0f,
            ),
        )
        val faceB = MeshFace(
            faceIndex = 1,
            positions = floatArrayOf(
                0.02f, -0.09f, -0.53f,
                0.08f, 0.25f, 0.44f,
                0.0f, 0.0f, 0.05f,
            ),
            normals = floatArrayOf(
                0f, -1f, 0f,
                1f, 0f, 0f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(
                kneeR, pelvis, 0, 0,
                upperArmLVol, 0, 0, 0,
                pelvis, 0, 0, 0,
            ),
            skinWeights = floatArrayOf(
                0.75f, 0.25f, 0f, 0f,
                1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f,
            ),
        )

        val faces = listOf(faceA, faceB)
        val compacted = MeshSkinner.compactMeshJoints(faces, skin.jointNames.size, maxBones = 255)
        assertTrue("Expected non-null compacted mesh", compacted != null)
        compacted!!
        assertEquals(5, compacted.boneCount)
        assertTrue("Compacted bone count must be strictly smaller than full skeleton", compacted.boneCount < skin.jointNames.size)
        for (cFace in compacted.faces) {
            val joints = cFace.skinJoints!!
            for (j in joints) {
                assertTrue("Remapped joint index $j must be in 0 until ${compacted.boneCount}", j in 0 until compacted.boneCount)
            }
        }

        // Apply non-uniform fitted-mesh collision-volume scales and a dynamic pose.
        val morph = AvatarShapeMorph(
            jointScales = mapOf(
                "CHEST" to Vec3(1.35f, 0.85f, 1.15f),
                "L_UPPER_ARM" to Vec3(1.25f, 0.90f, 1.10f),
            ),
            hasVisualParams = true,
        )
        val pose = AvatarRig.computePose(
            avatarScaleZ = 2.05f,
            motion = AvatarMotionPose.WALK,
            phaseSeconds = 0.6f,
            shapeMorph = morph,
        )

        val fullArrayPal = MeshSkinner.palette(skin, pose)
        val compactedFlatPal = MeshSkinner.paletteInto(skin, pose, compacted.activeJointIndices)
        assertEquals(compacted.boneCount * 16, compactedFlatPal.size)

        val scratch = MeshSkinner.CpuSkinScratch()
        for (i in faces.indices) {
            val expected = MeshSkinner.skinFace(faces[i], skin, pose, fullArrayPal)
            val written = MeshSkinner.skinFaceInto(
                face = compacted.faces[i],
                skin = skin,
                pose = pose,
                flatPalette = compactedFlatPal,
                scratch = scratch,
                paletteJointCount = compacted.boneCount,
            )
            assertEquals(faces[i].vertexCount, written)
            for (k in 0 until written * 3) {
                assertEquals(
                    "Position mismatch on face $i float $k",
                    expected.positions[k],
                    scratch.positions[k],
                    1e-5f,
                )
                assertEquals(
                    "Normal mismatch on face $i float $k",
                    expected.normals[k],
                    scratch.normals[k],
                    1e-5f,
                )
            }
        }
    }

    @Test
    fun compactMeshJointsReturnsNullForZeroWeightedJointsAndExcessActiveJoints() {
        val zeroWeightFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = IntArray(12),
            skinWeights = FloatArray(12),
        )
        assertEquals(
            "Zero weighted joints must return null so caller falls back safely",
            null,
            MeshSkinner.compactMeshJoints(listOf(zeroWeightFace), skinJointCount = 16, maxBones = 255),
        )

        val threeJointFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0),
            skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
        )
        assertEquals(
            "Active joint count exceeding maxBones must return null",
            null,
            MeshSkinner.compactMeshJoints(listOf(threeJointFace), skinJointCount = 16, maxBones = 2),
        )
    }

    @Test
    fun avatarBodyMeshCompactedReducesJointsAndMatchesUncompactedSkinning() {
        val compacted = AvatarBodyMesh.COMPACTED
        assertTrue(
            "AvatarBodyMesh compacted bone count (${compacted.boneCount}) must be much smaller than full skeleton (${AvatarBodyMesh.SKIN.jointNames.size})",
            compacted.boneCount < AvatarBodyMesh.SKIN.jointNames.size / 2,
        )
        val pose = AvatarRig.computePose(avatarScaleZ = 1.95f, motion = AvatarMotionPose.RUN, phaseSeconds = 0.45f)
        val uncompacted = AvatarBodyMesh.skinFor(pose)
        val compactedPal = MeshSkinner.paletteInto(AvatarBodyMesh.SKIN, pose, compacted.activeJointIndices)
        val scratch = MeshSkinner.CpuSkinScratch()

        assertEquals(uncompacted.size, compacted.faces.size)
        for (i in uncompacted.indices) {
            val written = MeshSkinner.skinFaceInto(
                face = compacted.faces[i],
                skin = AvatarBodyMesh.SKIN,
                pose = pose,
                flatPalette = compactedPal,
                scratch = scratch,
                paletteJointCount = compacted.boneCount,
            )
            assertEquals(uncompacted[i].vertexCount, written)
            for (k in 0 until written * 3) {
                assertEquals(uncompacted[i].positions[k], scratch.positions[k], 1e-5f)
                assertEquals(uncompacted[i].normals[k], scratch.normals[k], 1e-5f)
            }
        }
    }

    @Test
    fun singlePassNormalMatricesMatchAvatarBodyMeshSkinForAcrossAllMotionPoses() {
        val compacted = AvatarBodyMesh.COMPACTED_MESH
        val morph = AvatarShapeMorph(
            jointScales = mapOf(
                "CHEST" to Vec3(1.30f, 0.85f, 1.15f),
                "PELVIS" to Vec3(1.15f, 1.25f, 0.95f),
                "L_UPPER_ARM" to Vec3(1.20f, 0.90f, 1.05f),
            ),
            hasVisualParams = true,
        )
        val scratch = MeshSkinner.CpuSkinScratch()
        var flatPal: FloatArray? = null
        var warmedPosRef: FloatArray? = null
        var warmedNrmRef: FloatArray? = null
        var warmedNrmMatRef: FloatArray? = null
        var warmedPalRef: FloatArray? = null

        for ((poseIdx, motion) in AvatarMotionPose.entries.withIndex()) {
            val pose = AvatarRig.computePose(
                avatarScaleZ = 1.92f,
                motion = motion,
                phaseSeconds = 0.2f + poseIdx * 0.13f,
                shapeMorph = morph,
            )
            val fullArrayPal = MeshSkinner.palette(AvatarBodyMesh.SKIN, pose)
            val uncompactedFaces = AvatarBodyMesh.FACES.map { MeshSkinner.skinFace(it, AvatarBodyMesh.SKIN, pose, fullArrayPal) }
            val skinForFaces = AvatarBodyMesh.skinFor(pose)

            flatPal = MeshSkinner.paletteCompactedInto(AvatarBodyMesh.SKIN, pose, compacted.activeJointIndices, flatPal)
            val passesBefore = scratch.normalMatrixPasses
            val inversionsBefore = scratch.normalMatrixInversions
            val preparedJoints = MeshSkinner.prepareNormalMatrices(flatPal, scratch, compacted.boneCount)
            assertEquals(compacted.boneCount, preparedJoints)

            assertEquals(uncompactedFaces.size, skinForFaces.size)
            assertEquals(uncompactedFaces.size, compacted.faces.size)
            for (i in compacted.faces.indices) {
                val written = MeshSkinner.skinFaceInto(
                    face = compacted.faces[i],
                    skin = AvatarBodyMesh.SKIN,
                    pose = pose,
                    flatPalette = flatPal,
                    scratch = scratch,
                    paletteJointCount = compacted.boneCount,
                    normalMatricesPrepared = true,
                )
                assertEquals(uncompactedFaces[i].vertexCount, written)
                assertEquals(uncompactedFaces[i].vertexCount, skinForFaces[i].vertexCount)
                for (k in 0 until written * 3) {
                    assertEquals(
                        "skinFor position mismatch for $motion face $i float $k",
                        uncompactedFaces[i].positions[k],
                        skinForFaces[i].positions[k],
                        1e-5f,
                    )
                    assertEquals(
                        "skinFor normal mismatch for $motion face $i float $k",
                        uncompactedFaces[i].normals[k],
                        skinForFaces[i].normals[k],
                        1e-5f,
                    )
                    assertEquals(
                        "single-pass position bit mismatch for $motion face $i float $k",
                        skinForFaces[i].positions[k].toBits(),
                        scratch.positions[k].toBits(),
                    )
                    assertEquals(
                        "single-pass normal bit mismatch for $motion face $i float $k",
                        skinForFaces[i].normals[k].toBits(),
                        scratch.normals[k].toBits(),
                    )
                }
            }

            assertEquals(
                "Single-pass skinning for $motion must compute normal matrices exactly once across all faces",
                passesBefore + 1,
                scratch.normalMatrixPasses,
            )
            assertEquals(
                "Single-pass skinning for $motion must invert only compacted active joints",
                inversionsBefore + compacted.boneCount,
                scratch.normalMatrixInversions,
            )

            if (poseIdx == 0) {
                warmedPosRef = scratch.positions
                warmedNrmRef = scratch.normals
                warmedNrmMatRef = scratch.normalMatrices
                warmedPalRef = flatPal
            } else {
                assertSame("positions scratch must be reused across poses", warmedPosRef, scratch.positions)
                assertSame("normals scratch must be reused across poses", warmedNrmRef, scratch.normals)
                assertSame("normalMatrices scratch must be reused across poses", warmedNrmMatRef, scratch.normalMatrices)
                assertSame("compacted palette scratch must be reused across poses", warmedPalRef, flatPal)
            }
        }
    }

    @Test
    fun avatarBodyMeshSkinForUsesCompactedJointsAndSingleNormalMatrixPass() {
        val compacted = AvatarBodyMesh.COMPACTED_MESH
        val pose = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.35f)
        val scratch = MeshSkinner.CpuSkinScratch()

        val skinned = AvatarBodyMesh.skinFor(pose, scratch)

        assertEquals(AvatarBodyMesh.FACES.size, skinned.size)
        assertEquals(
            "AvatarBodyMesh.skinFor must compute normal matrices once per pose instead of per face",
            1,
            scratch.normalMatrixPasses,
        )
        assertEquals(
            "AvatarBodyMesh.skinFor must evaluate only compacted active joints",
            compacted.boneCount,
            scratch.normalMatrixInversions,
        )
        assertEquals(compacted.boneCount * 9, scratch.normalMatrices.size)
        assertTrue(
            "Compacted active joint count (${compacted.boneCount}) must be smaller than full skin (${AvatarBodyMesh.SKIN.jointNames.size})",
            compacted.boneCount < AvatarBodyMesh.SKIN.jointNames.size,
        )
        for (i in AvatarBodyMesh.FACES.indices) {
            val orig = AvatarBodyMesh.FACES[i]
            val out = skinned[i]
            assertEquals(orig.faceIndex, out.faceIndex)
            assertSame(orig.uvs, out.uvs)
            assertSame(orig.indices, out.indices)
            assertSame(orig.skinJoints, out.skinJoints)
            assertSame(orig.skinWeights, out.skinWeights)
        }
    }

    @Test
    fun cpuSkinScratchClearReleasesHighWaterMarkArraysAndReallocatesCleanly() {
        val scratch = MeshSkinner.CpuSkinScratch()
        scratch.ensureVertexCapacity(1024)
        scratch.ensureJointCapacity(64)
        assertEquals(1024 * 3, scratch.positions.size)
        assertEquals(1024 * 3, scratch.normals.size)
        assertEquals(64 * 9, scratch.normalMatrices.size)

        scratch.clear()
        assertEquals(0, scratch.positions.size)
        assertEquals(0, scratch.normals.size)
        assertEquals(0, scratch.normalMatrices.size)

        // Subsequent ensure* calls reallocate cleanly at the requested capacity.
        scratch.ensureVertexCapacity(32)
        scratch.ensureJointCapacity(8)
        assertEquals(32 * 3, scratch.positions.size)
        assertEquals(32 * 3, scratch.normals.size)
        assertEquals(8 * 9, scratch.normalMatrices.size)

        // Full CPU skinning via skinFaceInto succeeds immediately after clear() without stale state.
        scratch.clear()
        val compacted = AvatarBodyMesh.COMPACTED_MESH
        val pose = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.25f)
        val flatPal = MeshSkinner.paletteCompactedInto(AvatarBodyMesh.SKIN, pose, compacted.activeJointIndices)
        val face = compacted.faces.first()
        val written = MeshSkinner.skinFaceInto(
            face = face,
            skin = AvatarBodyMesh.SKIN,
            pose = pose,
            flatPalette = flatPal,
            scratch = scratch,
            paletteJointCount = compacted.boneCount,
        )
        assertEquals(face.vertexCount, written)
        assertTrue(scratch.positions.size >= face.positions.size)
        assertTrue(scratch.normals.size >= face.normals.size)
        assertTrue(scratch.normalMatrices.size >= compacted.boneCount * 9)
    }
}
