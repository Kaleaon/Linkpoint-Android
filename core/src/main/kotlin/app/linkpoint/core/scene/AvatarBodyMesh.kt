package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Articulated, anatomically proportioned humanoid system avatar body mesh aligned to
 * [AvatarRig]'s exact bind-pose skeleton and partitioned into Second Life's four classic
 * baked-texture regions (`HEAD`, `UPPER`, `LOWER`, `EYES`), with the head split into lower and
 * upper `HEAD_BAKED` sub-faces so every face compacts to at most 24 active joints for OpenGL ES 2.0.
 *
 * Every vertex carries normalized 4-slot joint weights into [SKIN] (blending base skeleton
 * bones, fitted-mesh collision volumes, and regional Bento `mFace*` facial bones), so the
 * classic system body deforms through the exact same [MeshSkinner] pipeline as rigged mesh
 * attachments and responds to body-girth and facial shape sliders.
 */
object AvatarBodyMesh {
    const val FACE_HEAD_LOWER = 0
    const val FACE_HEAD_UPPER = 1

    /** Compatibility alias for the primary (lower) head face. */
    const val FACE_HEAD = FACE_HEAD_LOWER
    const val FACE_UPPER = 2
    const val FACE_LOWER = 3
    const val FACE_EYES = 4

    /** Maps each face index of [FACES] to its Second Life baked texture slot. */
    val FACE_TO_BAKED_SLOT: IntArray = intArrayOf(
        AvatarTextureSlots.HEAD_BAKED,
        AvatarTextureSlots.HEAD_BAKED,
        AvatarTextureSlots.UPPER_BAKED,
        AvatarTextureSlots.LOWER_BAKED,
        AvatarTextureSlots.EYES_BAKED,
    )

    /**
     * Returns `true` when [faceIndex] is deformed by [ClassicVertexMorphWeights]
     * ([FACE_HEAD_LOWER], [FACE_HEAD_UPPER], [FACE_EYES]), and `false` for unmorphed torso/leg
     * faces ([FACE_UPPER], [FACE_LOWER]) that can be shared across all classic avatars.
     */
    fun isMorphableFaceIndex(faceIndex: Int): Boolean = faceIndex == FACE_HEAD_LOWER || faceIndex == FACE_HEAD_UPPER || faceIndex == FACE_EYES

    private val SKIN_JOINT_NAMES: List<String> = AvatarRig.JOINTS.map { it.name }

    /** Bind-pose skin matching [AvatarRig.REST_POSITIONS]: identity bindShape + inverse-bind translations. */
    val SKIN: LlMesh.MeshSkin by lazy {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        val invBind = AvatarRig.REST_POSITIONS.map { p ->
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, -p.x, -p.y, -p.z, 1f)
        }
        LlMesh.MeshSkin(SKIN_JOINT_NAMES, identity, invBind, null, null)
    }

    /**
     * Single-primitive, unskinned, unmorphed low-poly humanoid silhouette mesh matching
     * [AvatarRig] bind-pose proportions and vertical bounds (`-SOLE_TO_PELVIS` to
     * `REST_HEIGHT - SOLE_TO_PELVIS`), shared by instanced JellyDoll avatars.
     */
    val JELLYDOLL_SILHOUETTE_FACE: MeshFace by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildJellyDollSilhouetteFace()
    }

    /** Single-element list wrapper around [JELLYDOLL_SILHOUETTE_FACE] for renderer upload helpers. */
    val JELLYDOLL_SILHOUETTE_FACES: List<MeshFace> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        listOf(JELLYDOLL_SILHOUETTE_FACE)
    }

    /** The five bind-pose system avatar faces (`HEAD_LOWER`, `HEAD_UPPER`, `UPPER`, `LOWER`, `EYES`). */
    val FACES: List<MeshFace> by lazy {
        val headTemplate = HEAD_TEMPLATE
        listOf(
            headTemplate.lowerFace,
            headTemplate.upperFace,
            buildUpperFace(),
            buildLowerFace(),
            EYES_TEMPLATE.face,
        )
    }

    /** Precomputed compact per-joint bind-space bounding boxes for [FACES] and [SKIN]. */
    val JOINT_BOUNDS: MeshSkinner.JointBounds by lazy(LazyThreadSafetyMode.PUBLICATION) {
        MeshSkinner.computeJointBounds(FACES, SKIN.jointNames.size)
            ?: MeshSkinner.JointBounds(IntArray(0), FloatArray(0), floatArrayOf(-0.35f, -0.35f, -1.0f, 0.35f, 0.35f, 1.0f))
    }

    /** Mesh-level compacted bind-pose system avatar faces sharing a single active joint palette. */
    val COMPACTED_MESH: MeshSkinner.CompactedRiggedMesh by lazy(LazyThreadSafetyMode.PUBLICATION) {
        checkNotNull(MeshSkinner.compactMeshJoints(FACES, SKIN.jointNames.size, maxBones = 255)) {
            "AvatarBodyMesh.FACES must compact within 255 active joints"
        }
    }

    /** Alias for [COMPACTED_MESH] sharing the single precomputed compacted avatar body palette. */
    val COMPACTED: MeshSkinner.CompactedRiggedMesh get() = COMPACTED_MESH

    /** [JOINT_BOUNDS] remapped into [COMPACTED_MESH]'s compacted bone palette indices. */
    val COMPACTED_JOINT_BOUNDS: MeshSkinner.JointBounds by lazy(LazyThreadSafetyMode.PUBLICATION) {
        MeshSkinner.remapJointBounds(JOINT_BOUNDS, COMPACTED_MESH.activeJointIndices)
    }

    /**
     * Precomputed static GPU morph target payload for one [ClassicVertexMorphWeights] slider,
     * aligned vertex-for-vertex with the consolidated [COMPACTED_MESH] vertex buffer.
     */
    class MorphTargetData(
        val targetIndex: Int,
        val name: String,
        /** Position displacement deltas (`totalVertices * 3` floats) added to neutral positions. */
        val positionDeltas: FloatArray,
        /** Target tangent-frame quaternions (`totalVertices * 4` SNORM16 shorts) at weight `1.0`. */
        val morphedTangents: ShortArray,
    )

    /**
     * Consolidated 7-target morph table aligned to [COMPACTED_MESH], shared across all GPU-skinned
     * Filament classic avatars via one `MorphTargetBuffer`.
     */
    class MorphTargetTable(
        val totalVertices: Int,
        val faceVertexOffsets: IntArray,
        val faceVertexCounts: IntArray,
        val targets: List<MorphTargetData>,
    ) {
        val targetCount: Int get() = targets.size
    }

    /**
     * Precomputed static morph target position deltas and morphed tangent-frame quaternions for all
     * 7 weights in [ClassicVertexMorphWeights], aligned to [COMPACTED_MESH].
     *
     * `FACE_UPPER` and `FACE_LOWER` carry strictly zero position deltas and neutral tangent frames
     * across all 7 targets.
     */
    val MORPH_TARGETS: MorphTargetTable by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildMorphTargetTable()
    }

    private fun buildMorphTargetTable(): MorphTargetTable {
        val baseCompactedFaces = COMPACTED_MESH.faces
        val baseBindFaces = FACES
        val faceCount = baseCompactedFaces.size
        val faceVertexOffsets = IntArray(faceCount)
        val faceVertexCounts = IntArray(faceCount)
        var totalVertices = 0
        for (i in 0 until faceCount) {
            faceVertexOffsets[i] = totalVertices
            val count = baseCompactedFaces[i].vertexCount
            faceVertexCounts[i] = count
            totalVertices += count
        }

        val neutralFaceTangents = Array(faceCount) { i ->
            ShortArray(faceVertexCounts[i] * 4).also { out ->
                MeshTangentFrames.packFaceTangentsShort4Into(baseCompactedFaces[i], out)
            }
        }

        val targetSpecs = listOf(
            Triple(ClassicVertexMorphWeights.TARGET_EYELASH_LENGTH, "eyelashLength", ClassicVertexMorphWeights(eyelashLength = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_EYE_POP, "eyePop", ClassicVertexMorphWeights(eyePop = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_EAR_ANGLE, "earAngle", ClassicVertexMorphWeights(earAngle = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_ATTACHED_EARLOBES, "attachedEarlobes", ClassicVertexMorphWeights(attachedEarlobes = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_CHIN_CLEFT, "chinCleft", ClassicVertexMorphWeights(chinCleft = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_JOWLS, "jowls", ClassicVertexMorphWeights(jowls = 1f)),
            Triple(ClassicVertexMorphWeights.TARGET_UPPER_CHIN_CLEFT, "upperChinCleft", ClassicVertexMorphWeights(upperChinCleft = 1f)),
        )

        val targets = targetSpecs.map { (targetIndex, name, unitWeights) ->
            val morphedFaces = bindFacesFor(unitWeights)
            val positionDeltas = FloatArray(totalVertices * 3)
            val morphedTangents = ShortArray(totalVertices * 4)
            for (faceIdx in 0 until faceCount) {
                val baseVert = faceVertexOffsets[faceIdx]
                val vCount = faceVertexCounts[faceIdx]
                val morphedFace = morphedFaces[faceIdx]
                val baseFace = baseCompactedFaces[faceIdx]
                if (!isMorphableFaceIndex(faceIdx) || morphedFace === baseBindFaces[faceIdx]) {
                    neutralFaceTangents[faceIdx].copyInto(
                        destination = morphedTangents,
                        destinationOffset = baseVert * 4,
                    )
                } else {
                    val basePos = baseFace.positions
                    val morphPos = morphedFace.positions
                    val dstPosBase = baseVert * 3
                    val floatCount = vCount * 3
                    for (k in 0 until floatCount) {
                        positionDeltas[dstPosBase + k] = morphPos[k] - basePos[k]
                    }
                    MeshTangentFrames.packFaceTangentsShort4Into(
                        face = morphedFace,
                        out = morphedTangents,
                        outOffset = baseVert * 4,
                    )
                }
            }
            MorphTargetData(
                targetIndex = targetIndex,
                name = name,
                positionDeltas = positionDeltas,
                morphedTangents = morphedTangents,
            )
        }

        return MorphTargetTable(
            totalVertices = totalVertices,
            faceVertexOffsets = faceVertexOffsets,
            faceVertexCounts = faceVertexCounts,
            targets = targets,
        )
    }

    /**
     * Return the five bind-pose system avatar faces with [vertexMorphs] applied to
     * [FACE_HEAD_LOWER], [FACE_HEAD_UPPER], and [FACE_EYES], recomputing smooth normals across
     * the shared head split ring (`splitRingIdx = 6`) so lower and upper head faces stay seamless.
     *
     * Fast path: returns [FACES] with zero allocations when [vertexMorphs] is neutral.
     */
    fun bindFacesFor(
        vertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL,
    ): List<MeshFace> {
        if (vertexMorphs.isNeutral) return FACES

        val baseFaces = FACES
        val eps = ClassicVertexMorphWeights.EPSILON
        val hasHeadMorph = abs(vertexMorphs.chinCleft) > eps ||
            abs(vertexMorphs.jowls) > eps ||
            abs(vertexMorphs.upperChinCleft) > eps ||
            abs(vertexMorphs.earAngle) > eps ||
            abs(vertexMorphs.attachedEarlobes) > eps ||
            abs(vertexMorphs.eyelashLength) > eps ||
            abs(vertexMorphs.eyePop) > eps

        val headLower: MeshFace
        val headUpper: MeshFace
        if (hasHeadMorph) {
            val tpl = HEAD_TEMPLATE
            val morphedUnifiedPos = tpl.unifiedPositions.copyOf()
            if (abs(vertexMorphs.chinCleft) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.chinCleftDeltas, vertexMorphs.chinCleft)
            }
            if (abs(vertexMorphs.jowls) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.jowlsDeltas, vertexMorphs.jowls)
            }
            if (abs(vertexMorphs.upperChinCleft) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.upperChinCleftDeltas, vertexMorphs.upperChinCleft)
            }
            if (abs(vertexMorphs.earAngle) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.earAngleDeltas, vertexMorphs.earAngle)
            }
            if (abs(vertexMorphs.attachedEarlobes) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.attachedEarlobesDeltas, vertexMorphs.attachedEarlobes)
            }
            if (abs(vertexMorphs.eyelashLength) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.eyelashLengthDeltas, vertexMorphs.eyelashLength)
            }
            if (abs(vertexMorphs.eyePop) > eps) {
                addScaledDeltas(morphedUnifiedPos, tpl.eyePopHeadDeltas, vertexMorphs.eyePop)
            }

            val morphedUnifiedNormals = computeSmoothNormals(morphedUnifiedPos, tpl.unifiedIndices, eps = 1e-8f)
            val lowerFloatCount = tpl.lowerVertexCount * 3
            val upperStartFloat = tpl.upperStartVertex * 3
            val upperFloatCount = tpl.upperVertexCount * 3

            val lowerPos = morphedUnifiedPos.copyOfRange(0, lowerFloatCount)
            val lowerNrm = morphedUnifiedNormals.copyOfRange(0, lowerFloatCount)
            val upperPos = morphedUnifiedPos.copyOfRange(upperStartFloat, upperStartFloat + upperFloatCount)
            val upperNrm = morphedUnifiedNormals.copyOfRange(upperStartFloat, upperStartFloat + upperFloatCount)

            val baseLower = tpl.lowerFace
            val baseUpper = tpl.upperFace
            headLower = MeshFace(
                faceIndex = baseLower.faceIndex,
                positions = lowerPos,
                normals = lowerNrm,
                uvs = baseLower.uvs,
                indices = baseLower.indices,
                skinJoints = baseLower.skinJoints,
                skinWeights = baseLower.skinWeights,
            )
            headUpper = MeshFace(
                faceIndex = baseUpper.faceIndex,
                positions = upperPos,
                normals = upperNrm,
                uvs = baseUpper.uvs,
                indices = baseUpper.indices,
                skinJoints = baseUpper.skinJoints,
                skinWeights = baseUpper.skinWeights,
            )
        } else {
            headLower = baseFaces[FACE_HEAD_LOWER]
            headUpper = baseFaces[FACE_HEAD_UPPER]
        }

        val eyesFace = if (abs(vertexMorphs.eyePop) > eps) {
            val eyesTpl = EYES_TEMPLATE
            val baseEyes = eyesTpl.face
            val morphedEyePos = baseEyes.positions.copyOf()
            addScaledDeltas(morphedEyePos, eyesTpl.eyePopDeltas, vertexMorphs.eyePop)
            val morphedEyeNormals = computeSmoothNormals(morphedEyePos, baseEyes.indices, eps = 1e-8f)
            MeshFace(
                faceIndex = baseEyes.faceIndex,
                positions = morphedEyePos,
                normals = morphedEyeNormals,
                uvs = baseEyes.uvs,
                indices = baseEyes.indices,
                skinJoints = baseEyes.skinJoints,
                skinWeights = baseEyes.skinWeights,
            )
        } else {
            baseFaces[FACE_EYES]
        }

        return listOf(
            headLower,
            headUpper,
            baseFaces[FACE_UPPER],
            baseFaces[FACE_LOWER],
            eyesFace,
        )
    }

    /**
     * Return a mesh-level compacted bind-pose [MeshSkinner.CompactedRiggedMesh] with [vertexMorphs]
     * applied, sharing [COMPACTED_MESH]'s exact active joint palette and per-face skinning weights.
     *
     * Fast path: returns [COMPACTED_MESH] with zero allocations when [vertexMorphs] is neutral.
     */
    fun compactedMeshFor(
        vertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL,
    ): MeshSkinner.CompactedRiggedMesh {
        if (vertexMorphs.isNeutral) return COMPACTED_MESH
        val baseCompacted = COMPACTED_MESH
        val morphedBindFaces = bindFacesFor(vertexMorphs)
        val baseFaces = FACES
        val compactedFaces = List(baseCompacted.faces.size) { i ->
            val morphed = morphedBindFaces[i]
            val compactedBase = baseCompacted.faces[i]
            if (morphed === baseFaces[i]) {
                compactedBase
            } else {
                MeshFace(
                    faceIndex = compactedBase.faceIndex,
                    positions = morphed.positions,
                    normals = morphed.normals,
                    uvs = compactedBase.uvs,
                    indices = compactedBase.indices,
                    skinJoints = compactedBase.skinJoints,
                    skinWeights = compactedBase.skinWeights,
                )
            }
        }
        return MeshSkinner.CompactedRiggedMesh(
            faces = compactedFaces,
            activeJointIndices = baseCompacted.activeJointIndices,
        )
    }

    private fun addScaledDeltas(
        outPositions: FloatArray,
        deltas: FloatArray,
        weight: Float,
    ) {
        val count = minOf(outPositions.size, deltas.size)
        for (i in 0 until count) {
            val d = deltas[i]
            if (d != 0f) {
                outPositions[i] += d * weight
            }
        }
    }

    /** Skin the system avatar body faces for [pose] with optional classic [vertexMorphs]. */
    fun skinFor(
        pose: AvatarPose,
        vertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL,
    ): List<MeshFace> = skinFor(pose, MeshSkinner.CpuSkinScratch(), vertexMorphs)

    internal fun skinFor(
        pose: AvatarPose,
        scratch: MeshSkinner.CpuSkinScratch,
        vertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL,
    ): List<MeshFace> {
        val compacted = compactedMeshFor(vertexMorphs)
        val flatPal = MeshSkinner.paletteCompactedInto(SKIN, pose, compacted.activeJointIndices)
        val jointCount = compacted.boneCount
        val _ = MeshSkinner.prepareNormalMatrices(flatPal, scratch, jointCount)
        val origFaces = FACES
        val compactedFaces = compacted.faces
        return List(compactedFaces.size) { i ->
            val compactedFace = compactedFaces[i]
            val origFace = origFaces[i]
            val n = compactedFace.vertexCount
            val outPos = FloatArray(n * 3)
            val outNrm = FloatArray(n * 3)
            val _ = MeshSkinner.skinFaceInto(
                face = compactedFace,
                skin = SKIN,
                pose = pose,
                flatPalette = flatPal,
                outPositions = outPos,
                outNormals = outNrm,
                scratch = scratch,
                paletteJointCount = jointCount,
                normalMatricesPrepared = true,
            )
            MeshFace(
                faceIndex = origFace.faceIndex,
                positions = outPos,
                normals = outNrm,
                uvs = origFace.uvs,
                indices = origFace.indices,
                skinJoints = origFace.skinJoints,
                skinWeights = origFace.skinWeights,
            )
        }
    }

    // ---- mesh builder helper ------------------------------------------------------------------

    private fun jIdx(name: String): Int = AvatarRig.JOINT_INDEX.getValue(name)

    private data class SkinWeights(
        val j0: Int,
        val w0: Float,
        val j1: Int = 0,
        val w1: Float = 0f,
        val j2: Int = 0,
        val w2: Float = 0f,
        val j3: Int = 0,
        val w3: Float = 0f,
    )

    private class Builder(private val faceIndex: Int) {
        private val pos = ArrayList<Float>()
        private val uvs = ArrayList<Float>()
        private val idx = ArrayList<Int>()
        private val joints = ArrayList<Int>()
        private val weights = ArrayList<Float>()

        fun vertex(
            x: Float,
            y: Float,
            z: Float,
            u: Float,
            v: Float,
            j0: Int,
            w0: Float,
            j1: Int = 0,
            w1: Float = 0f,
            j2: Int = 0,
            w2: Float = 0f,
            j3: Int = 0,
            w3: Float = 0f,
        ): Int {
            val id = pos.size / 3
            pos += x
            pos += y
            pos += z
            uvs += u.coerceIn(0f, 1f)
            uvs += v.coerceIn(0f, 1f)
            val cw0 = w0.coerceAtLeast(0f)
            val cw1 = w1.coerceAtLeast(0f)
            val cw2 = w2.coerceAtLeast(0f)
            val cw3 = w3.coerceAtLeast(0f)
            val sum = (cw0 + cw1 + cw2 + cw3).coerceAtLeast(1e-6f)
            joints += j0
            joints += j1
            joints += j2
            joints += j3
            weights += cw0 / sum
            weights += cw1 / sum
            weights += cw2 / sum
            weights += cw3 / sum
            return id
        }

        fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, sw: SkinWeights): Int = vertex(x, y, z, u, v, sw.j0, sw.w0, sw.j1, sw.w1, sw.j2, sw.w2, sw.j3, sw.w3)

        fun tri(a: Int, b: Int, c: Int) {
            idx += a
            idx += b
            idx += c
        }

        fun quad(a: Int, b: Int, c: Int, d: Int) {
            tri(a, b, c)
            tri(a, c, d)
        }

        fun buildUnskinned(): MeshFace {
            val pArr = pos.toFloatArray()
            val iArr = idx.toIntArray()
            val nArr = computeSmoothNormals(pArr, iArr, eps = 1e-8f)
            return MeshFace(
                faceIndex = faceIndex,
                positions = pArr,
                normals = nArr,
                uvs = uvs.toFloatArray(),
                indices = iArr,
                skinJoints = null,
                skinWeights = null,
            )
        }

        fun build(normalsOverride: FloatArray? = null): MeshFace {
            val pArr = pos.toFloatArray()
            val iArr = idx.toIntArray()
            val nArr = normalsOverride ?: computeSmoothNormals(pArr, iArr, eps = 1e-8f)
            return MeshFace(
                faceIndex = faceIndex,
                positions = pArr,
                normals = nArr,
                uvs = uvs.toFloatArray(),
                indices = iArr,
                skinJoints = joints.toIntArray(),
                skinWeights = weights.toFloatArray(),
            )
        }
    }

    private data class Ring(
        val cx: Float,
        val cy: Float,
        val cz: Float,
        val rx: Float,
        val ry: Float,
        val v: Float,
        val j0: Int,
        val w0: Float,
        val j1: Int = 0,
        val w1: Float = 0f,
        val j2: Int = 0,
        val w2: Float = 0f,
        val j3: Int = 0,
        val w3: Float = 0f,
    ) {
        fun defaultWeights(): SkinWeights = SkinWeights(j0, w0, j1, w1, j2, w2, j3, w3)
    }

    /**
     * Loft a closed vertical tube along +Z from bottom ring to top ring.
     * Angle theta = 0 faces +X (front); CCW around +Z produces outward-facing triangles.
     */
    private fun loftZ(
        b: Builder,
        rings: List<Ring>,
        segs: Int,
        capBottom: Boolean,
        capTop: Boolean,
        uvMap: (theta: Float, v: Float) -> Pair<Float, Float>,
        radialDeform: ((ringIdx: Int, theta: Float, rx: Float, ry: Float) -> Pair<Float, Float>)? = null,
        weightOverride: ((ringIdx: Int, theta: Float, ring: Ring) -> SkinWeights)? = null,
    ) {
        val grid = Array(rings.size) { IntArray(segs + 1) }
        for ((rIdx, r) in rings.withIndex()) {
            for (s in 0..segs) {
                // Start seam at back (-X, theta = PI) so front face (+X, theta = 0) has continuous UVs.
                val frac = s.toFloat() / segs
                val theta = (-PI + frac * 2.0 * PI).toFloat()
                val (drx, dry) = radialDeform?.invoke(rIdx, theta, r.rx, r.ry) ?: (r.rx to r.ry)
                val x = r.cx + drx * cos(theta)
                val y = r.cy + dry * sin(theta)
                val (u, v) = uvMap(theta, r.v)
                val sw = weightOverride?.invoke(rIdx, theta, r) ?: r.defaultWeights()
                grid[rIdx][s] = b.vertex(x, y, r.cz, u, v, sw)
            }
        }
        for (r in 0 until rings.size - 1) {
            for (s in 0 until segs) {
                b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
            }
        }
        if (capBottom) {
            val first = rings.first()
            val (cu, cv) = uvMap(0f, first.v)
            val center = b.vertex(first.cx, first.cy, first.cz, cu, cv, first.defaultWeights())
            for (s in 0 until segs) b.tri(center, grid[0][s + 1], grid[0][s])
        }
        if (capTop) {
            val last = rings.last()
            val (cu, cv) = uvMap(0f, last.v)
            val center = b.vertex(last.cx, last.cy, last.cz, cu, cv, last.defaultWeights())
            val top = rings.size - 1
            for (s in 0 until segs) b.tri(center, grid[top][s], grid[top][s + 1])
        }
    }

    /**
     * Loft a limb along the Y axis (left arm: dir = +1 along +Y; right arm: dir = -1 along -Y).
     */
    private fun loftY(
        b: Builder,
        rings: List<Ring>,
        segs: Int,
        dirY: Float,
        capStart: Boolean,
        capEnd: Boolean,
        uRange: Pair<Float, Float>,
    ) {
        val grid = Array(rings.size) { IntArray(segs + 1) }
        for ((rIdx, r) in rings.withIndex()) {
            for (s in 0..segs) {
                val frac = s.toFloat() / segs
                val theta = (frac * 2.0 * PI).toFloat()
                // Flip Z sign for +Y vs -Y so triangle winding is always outward-facing.
                val x = r.cx + r.rx * cos(theta)
                val z = r.cz + (if (dirY > 0f) -r.ry else r.ry) * sin(theta)
                val u = uRange.first + frac * (uRange.second - uRange.first)
                grid[rIdx][s] = b.vertex(x, r.cy, z, u, r.v, r.defaultWeights())
            }
        }
        for (r in 0 until rings.size - 1) {
            for (s in 0 until segs) {
                b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
            }
        }
        if (capStart) {
            val first = rings.first()
            val c = b.vertex(first.cx, first.cy, first.cz, (uRange.first + uRange.second) * 0.5f, first.v, first.defaultWeights())
            for (s in 0 until segs) b.tri(c, grid[0][s + 1], grid[0][s])
        }
        if (capEnd) {
            val last = rings.last()
            val c = b.vertex(last.cx, last.cy, last.cz, (uRange.first + uRange.second) * 0.5f, last.v, last.defaultWeights())
            val end = rings.size - 1
            for (s in 0 until segs) b.tri(c, grid[end][s], grid[end][s + 1])
        }
    }

    // ---- Faces 0 & 1: Lower Head & Upper Head (TEX_HEAD_BAKED) --------------------------------

    private class HeadTemplate(
        val lowerFace: MeshFace,
        val upperFace: MeshFace,
        val unifiedPositions: FloatArray,
        val unifiedIndices: IntArray,
        val lowerVertexCount: Int,
        val upperStartVertex: Int,
        val upperVertexCount: Int,
        val chinCleftDeltas: FloatArray,
        val jowlsDeltas: FloatArray,
        val upperChinCleftDeltas: FloatArray,
        val earAngleDeltas: FloatArray,
        val attachedEarlobesDeltas: FloatArray,
        val eyelashLengthDeltas: FloatArray,
        val eyePopHeadDeltas: FloatArray,
    )

    private class EyesTemplate(
        val face: MeshFace,
        val eyePopDeltas: FloatArray,
    )

    private val HEAD_TEMPLATE: HeadTemplate by lazy(LazyThreadSafetyMode.PUBLICATION) { buildHeadTemplate() }
    private val EYES_TEMPLATE: EyesTemplate by lazy(LazyThreadSafetyMode.PUBLICATION) { buildEyesTemplate() }

    private fun buildHeadTemplate(): HeadTemplate {
        val neck = jIdx("mNeck")
        val head = jIdx("mHead")
        val skull = jIdx("mSkull")
        val neckVol = jIdx("NECK")
        val headVol = jIdx("HEAD")

        // Lower head Bento facial bones (23 total active joints on FACE_HEAD_LOWER <= 24 for ES2).
        val faceJaw = jIdx("mFaceJaw")
        val faceJawShaper = jIdx("mFaceJawShaper")
        val faceChin = jIdx("mFaceChin")
        val faceCheekLowerL = jIdx("mFaceCheekLowerLeft")
        val faceCheekLowerR = jIdx("mFaceCheekLowerRight")
        val faceLipLowerCenter = jIdx("mFaceLipLowerCenter")
        val faceLipLowerL = jIdx("mFaceLipLowerLeft")
        val faceLipLowerR = jIdx("mFaceLipLowerRight")
        val faceLipCornerL = jIdx("mFaceLipCornerLeft")
        val faceLipCornerR = jIdx("mFaceLipCornerRight")
        val faceLipUpperCenter = jIdx("mFaceLipUpperCenter")
        val faceLipUpperL = jIdx("mFaceLipUpperLeft")
        val faceLipUpperR = jIdx("mFaceLipUpperRight")
        val faceNoseBase = jIdx("mFaceNoseBase")
        val faceNoseL = jIdx("mFaceNoseLeft")
        val faceNoseR = jIdx("mFaceNoseRight")

        // Shared boundary ring Bento facial bones (present in both FACE_HEAD_LOWER and FACE_HEAD_UPPER).
        val faceNoseCenter = jIdx("mFaceNoseCenter")
        val faceCheekUpperL = jIdx("mFaceCheekUpperLeft")
        val faceCheekUpperR = jIdx("mFaceCheekUpperRight")

        // Upper head Bento facial bones (20 total active joints on FACE_HEAD_UPPER <= 24 for ES2).
        val faceNoseBridge = jIdx("mFaceNoseBridge")
        val faceEyeCornerInnerL = jIdx("mFaceEyecornerInnerLeft")
        val faceEyeCornerInnerR = jIdx("mFaceEyecornerInnerRight")
        val faceEyeLidLowerL = jIdx("mFaceEyeLidLowerLeft")
        val faceEyeLidLowerR = jIdx("mFaceEyeLidLowerRight")
        val faceEyeLidUpperL = jIdx("mFaceEyeLidUpperLeft")
        val faceEyeLidUpperR = jIdx("mFaceEyeLidUpperRight")
        val faceEyebrowOuterL = jIdx("mFaceEyebrowOuterLeft")
        val faceEyebrowOuterR = jIdx("mFaceEyebrowOuterRight")
        val faceEar1L = jIdx("mFaceEar1Left")
        val faceEar1R = jIdx("mFaceEar1Right")
        val faceEar2L = jIdx("mFaceEar2Left")
        val faceEar2R = jIdx("mFaceEar2Right")
        val faceForehead = jIdx("mFaceForeheadCenter")

        val rings = listOf(
            // 0..5: Lower head (neck base -> neck -> jaw -> chin/lower lip -> upper lip/corners -> nose base/nostrils)
            Ring(-0.008f, 0f, 0.510f, 0.058f, 0.056f, 0.08f, neck, 0.45f, neckVol, 0.45f, head, 0.10f),
            Ring(-0.006f, 0f, 0.555f, 0.052f, 0.050f, 0.17f, neck, 0.35f, neckVol, 0.40f, head, 0.25f),
            Ring(0.000f, 0f, 0.592f, 0.056f, 0.054f, 0.25f, head, 0.45f, neckVol, 0.25f, neck, 0.15f, headVol, 0.15f),
            Ring(0.020f, 0f, 0.614f, 0.070f, 0.062f, 0.33f, head, 0.55f, headVol, 0.35f, neck, 0.10f),
            Ring(0.025f, 0f, 0.632f, 0.082f, 0.070f, 0.40f, head, 0.60f, headVol, 0.40f),
            Ring(0.026f, 0f, 0.648f, 0.088f, 0.074f, 0.46f, head, 0.60f, headVol, 0.40f),
            // 6: Shared boundary ring (nose tip / upper cheeks) — identical geometry, normals, UVs, and weights on both faces
            Ring(0.024f, 0f, 0.667f, 0.092f, 0.078f, 0.53f, head, 0.60f, headVol, 0.40f),
            // 7..12: Upper head (lower eyelids/bridge/ears -> upper eyelids/ear tips -> forehead/outer brow -> cranium -> crown)
            Ring(0.022f, 0f, 0.688f, 0.095f, 0.080f, 0.60f, head, 0.45f, headVol, 0.30f, skull, 0.25f),
            Ring(0.019f, 0f, 0.706f, 0.097f, 0.081f, 0.66f, head, 0.35f, headVol, 0.30f, skull, 0.35f),
            Ring(0.015f, 0f, 0.732f, 0.098f, 0.082f, 0.74f, skull, 0.45f, headVol, 0.35f, head, 0.20f),
            Ring(0.008f, 0f, 0.768f, 0.092f, 0.078f, 0.83f, skull, 0.55f, headVol, 0.35f, head, 0.10f),
            Ring(0.002f, 0f, 0.796f, 0.068f, 0.060f, 0.92f, skull, 0.65f, headVol, 0.35f),
            Ring(0.000f, 0f, 0.812f, 0.026f, 0.024f, 0.98f, skull, 0.65f, headVol, 0.35f),
        )
        val splitRingIdx = 6
        val segs = 24
        val ringStride = segs + 1

        // 1. Build unified head positions, UVs, and indices to compute continuous smooth normals across the split ring.
        val unifiedPos = FloatArray((rings.size * ringStride + 1) * 3)
        val unifiedUvs = FloatArray((rings.size * ringStride + 1) * 2)
        val unifiedIdx = ArrayList<Int>((rings.size - 1) * segs * 6 + segs * 3)
        val ringThetas = FloatArray(ringStride) { s ->
            (-PI + (s.toFloat() / segs) * 2.0 * PI).toFloat()
        }

        for ((rIdx, r) in rings.withIndex()) {
            for (s in 0..segs) {
                val theta = ringThetas[s]
                val front = cos(theta).coerceAtLeast(0f)
                val nose = if (rIdx in 5..7) 0.012f * front * front * front else 0f
                val x = r.cx + (r.rx + nose) * cos(theta)
                val y = r.cy + r.ry * sin(theta)
                val u = (0.5f + (theta / (2.0 * PI).toFloat())).coerceIn(0f, 1f)
                val v = r.v.coerceIn(0f, 1f)
                val vId = rIdx * ringStride + s
                unifiedPos[vId * 3] = x
                unifiedPos[vId * 3 + 1] = y
                unifiedPos[vId * 3 + 2] = r.cz
                unifiedUvs[vId * 2] = u
                unifiedUvs[vId * 2 + 1] = v
            }
        }
        val capCenterId = rings.size * ringStride
        val lastRing = rings.last()
        unifiedPos[capCenterId * 3] = lastRing.cx
        unifiedPos[capCenterId * 3 + 1] = lastRing.cy
        unifiedPos[capCenterId * 3 + 2] = lastRing.cz
        unifiedUvs[capCenterId * 2] = 0.5f
        unifiedUvs[capCenterId * 2 + 1] = lastRing.v.coerceIn(0f, 1f)

        for (r in 0 until rings.size - 1) {
            for (s in 0 until segs) {
                val a = r * ringStride + s
                val bIdx = r * ringStride + s + 1
                val c = (r + 1) * ringStride + s + 1
                val d = (r + 1) * ringStride + s
                unifiedIdx += a
                unifiedIdx += bIdx
                unifiedIdx += c
                unifiedIdx += a
                unifiedIdx += c
                unifiedIdx += d
            }
        }
        val topRow = (rings.size - 1) * ringStride
        for (s in 0 until segs) {
            unifiedIdx += capCenterId
            unifiedIdx += topRow + s
            unifiedIdx += topRow + s + 1
        }
        val unifiedIndicesArr = unifiedIdx.toIntArray()
        val unifiedNormals = computeSmoothNormals(unifiedPos, unifiedIndicesArr, eps = 1e-8f)

        // Precompute procedural vertex morph target delta tables in unified head vertex space so
        // morphing and smooth normal recomputation stay seamless across splitRingIdx = 6.
        val chinCleftDeltas = FloatArray(unifiedPos.size)
        val jowlsDeltas = FloatArray(unifiedPos.size)
        val upperChinCleftDeltas = FloatArray(unifiedPos.size)
        val earAngleDeltas = FloatArray(unifiedPos.size)
        val attachedEarlobesDeltas = FloatArray(unifiedPos.size)
        val eyelashLengthDeltas = FloatArray(unifiedPos.size)
        val eyePopHeadDeltas = FloatArray(unifiedPos.size)

        for (rIdx in rings.indices) {
            for (s in 0..segs) {
                val theta = ringThetas[s]
                val front = cos(theta)
                val sideY = sin(theta)
                val absSide = abs(sideY)
                val sideSign = if (sideY >= 0f) 1f else -1f
                val v3 = (rIdx * ringStride + s) * 3

                // 1. Chin Cleft (id = 5, FACE_HEAD_LOWER): inward dimple at chin midline (rings 2..3),
                //    subtle outward puff on immediately flanking chin lobes.
                if (rIdx == 2 || rIdx == 3) {
                    val ringScale = if (rIdx == 3) 1.0f else 0.45f
                    if (front > 0.96f) {
                        val centerWeight = ((front - 0.96f) / 0.04f).coerceIn(0f, 1f)
                        chinCleftDeltas[v3] = -0.0085f * centerWeight * ringScale
                        chinCleftDeltas[v3 + 2] = -0.0015f * centerWeight * ringScale
                    } else if (front > 0.86f) {
                        val lobeWeight = sin(((front - 0.86f) / 0.10f) * PI.toFloat()).coerceAtLeast(0f)
                        chinCleftDeltas[v3] = 0.0030f * lobeWeight * ringScale
                    }
                }

                // 2. Upper Chin Cleft (id = 13, FACE_HEAD_LOWER): upper chin / labiomental crease
                //    midline indentation (rings 3..4).
                if (rIdx == 3 || rIdx == 4) {
                    val ringScale = if (rIdx == 4) 1.0f else 0.55f
                    if (front > 0.92f) {
                        val centerWeight = ((front - 0.92f) / 0.08f).coerceIn(0f, 1f)
                        upperChinCleftDeltas[v3] = -0.0065f * centerWeight * ringScale
                        upperChinCleftDeltas[v3 + 2] = -0.0018f * centerWeight * ringScale
                    }
                }

                // 3. Jowls (id = 12, FACE_HEAD_LOWER): lateral-lower jawline fullness (rings 2..4).
                if (rIdx in 2..4 && front in 0.10f..0.90f && absSide > 0.30f) {
                    val ringScale = when (rIdx) {
                        2 -> 0.70f
                        3 -> 1.00f
                        else -> 0.55f
                    }
                    val frontBell = sin(((front - 0.10f) / 0.80f) * PI.toFloat()).coerceAtLeast(0f)
                    val sideScale = ((absSide - 0.30f) / 0.70f).coerceIn(0f, 1f)
                    val w = ringScale * frontBell * sideScale
                    jowlsDeltas[v3] = 0.0030f * w
                    jowlsDeltas[v3 + 1] = sideSign * 0.0085f * w
                    jowlsDeltas[v3 + 2] = -0.0045f * w
                }

                // 4. Ear Angle (id = 15, FACE_HEAD_UPPER): lateral flare of ear vertices (rings 7..8).
                if ((rIdx == 7 || rIdx == 8) && absSide > 0.78f && front in -0.45f..0.38f) {
                    val ringScale = if (rIdx == 8) 1.0f else 0.60f
                    val sideScale = ((absSide - 0.78f) / 0.22f).coerceIn(0f, 1f)
                    val w = ringScale * sideScale
                    earAngleDeltas[v3] = 0.0030f * w
                    earAngleDeltas[v3 + 1] = sideSign * 0.0110f * w
                    earAngleDeltas[v3 + 2] = if (rIdx == 8) 0.0020f * w else 0f
                }

                // 5. Attached Earlobes (id = 22, FACE_HEAD_UPPER): pulls lower ear base (ring 7)
                //    inward toward the cheek/jaw and slightly downward.
                if (rIdx == 7 && absSide > 0.78f && front in -0.38f..0.32f) {
                    val sideScale = ((absSide - 0.78f) / 0.22f).coerceIn(0f, 1f)
                    attachedEarlobesDeltas[v3] = 0.0035f * sideScale
                    attachedEarlobesDeltas[v3 + 1] = -sideSign * 0.0080f * sideScale
                    attachedEarlobesDeltas[v3 + 2] = -0.0055f * sideScale
                }

                // 6. Eyelash Length (id = 518, FACE_HEAD_UPPER): extends upper eyelid / lash rim
                //    forward and slightly upward around both eye sockets (rings 7..8).
                if ((rIdx == 7 || rIdx == 8) && front in 0.62f..0.96f && absSide in 0.22f..0.78f) {
                    val ringScale = if (rIdx == 8) 1.0f else 0.35f
                    val eyeArc = sin(((absSide - 0.22f) / 0.56f) * PI.toFloat()).coerceAtLeast(0f)
                    val w = ringScale * eyeArc
                    eyelashLengthDeltas[v3] = 0.0065f * w
                    eyelashLengthDeltas[v3 + 2] = if (rIdx == 8) 0.0028f * w else 0.0008f * w
                }

                // 7. Eye Pop eyelid follow (id = 664, FACE_HEAD_UPPER): subtle forward/recessed socket
                //    follow matching eyeball protrusion on FACE_EYES.
                if ((rIdx == 7 || rIdx == 8) && front in 0.62f..0.96f && absSide in 0.22f..0.78f) {
                    val eyeArc = sin(((absSide - 0.22f) / 0.56f) * PI.toFloat()).coerceAtLeast(0f)
                    eyePopHeadDeltas[v3] = 0.0032f * eyeArc
                }
            }
        }

        fun weightsFor(rIdx: Int, theta: Float, ring: Ring): SkinWeights {
            val front = cos(theta)
            val sideY = sin(theta)
            val absSide = abs(sideY)
            val isLeft = sideY >= 0f
            val cheekLower = if (isLeft) faceCheekLowerL else faceCheekLowerR
            val cheekUpper = if (isLeft) faceCheekUpperL else faceCheekUpperR
            val lipLowerSide = if (isLeft) faceLipLowerL else faceLipLowerR
            val lipUpperSide = if (isLeft) faceLipUpperL else faceLipUpperR
            val lipCorner = if (isLeft) faceLipCornerL else faceLipCornerR
            val noseSide = if (isLeft) faceNoseL else faceNoseR
            val eyeCornerInner = if (isLeft) faceEyeCornerInnerL else faceEyeCornerInnerR
            val eyeLidLower = if (isLeft) faceEyeLidLowerL else faceEyeLidLowerR
            val eyeLidUpper = if (isLeft) faceEyeLidUpperL else faceEyeLidUpperR
            val eyebrowOuter = if (isLeft) faceEyebrowOuterL else faceEyebrowOuterR
            val ear1 = if (isLeft) faceEar1L else faceEar1R
            val ear2 = if (isLeft) faceEar2L else faceEar2R

            return when (rIdx) {
                // Ring 2: Jaw & Chin-Neck
                2 -> when {
                    front > 0.20f -> SkinWeights(head, 0.30f, headVol, 0.15f, faceJaw, 0.25f, faceJawShaper, 0.30f)
                    else -> ring.defaultWeights()
                }

                // Ring 3: Chin, Lower Lip, and Jaw Angle
                3 -> when {
                    front > 0.99f -> SkinWeights(head, 0.25f, headVol, 0.15f, faceChin, 0.35f, faceLipLowerCenter, 0.25f)
                    front > 0.90f -> SkinWeights(head, 0.25f, headVol, 0.15f, faceChin, 0.25f, lipLowerSide, 0.35f)
                    front > 0.78f -> SkinWeights(head, 0.25f, headVol, 0.15f, lipLowerSide, 0.30f, faceJawShaper, 0.30f)
                    front > 0.20f -> SkinWeights(head, 0.30f, headVol, 0.20f, faceJaw, 0.20f, faceJawShaper, 0.30f)
                    else -> ring.defaultWeights()
                }

                // Ring 4: Upper Lip, Lip Corners, and Lower Cheeks
                4 -> when {
                    front > 0.99f -> SkinWeights(head, 0.25f, headVol, 0.15f, faceLipUpperCenter, 0.45f, faceJaw, 0.15f)
                    front > 0.90f -> SkinWeights(head, 0.25f, headVol, 0.15f, lipUpperSide, 0.45f, faceLipUpperCenter, 0.15f)
                    front > 0.78f -> SkinWeights(head, 0.25f, headVol, 0.15f, lipCorner, 0.40f, cheekLower, 0.20f)
                    front > 0.20f -> SkinWeights(head, 0.30f, headVol, 0.20f, cheekLower, 0.35f, faceJawShaper, 0.15f)
                    else -> ring.defaultWeights()
                }

                // Ring 5: Nose Base, Nostrils, and Lower Cheeks
                5 -> when {
                    front > 0.99f -> SkinWeights(head, 0.25f, headVol, 0.15f, faceNoseBase, 0.45f, faceNoseCenter, 0.15f)
                    front > 0.90f -> SkinWeights(head, 0.25f, headVol, 0.15f, noseSide, 0.40f, faceNoseBase, 0.20f)
                    front > 0.78f -> SkinWeights(head, 0.25f, headVol, 0.15f, cheekLower, 0.35f, noseSide, 0.25f)
                    front > 0.20f -> SkinWeights(head, 0.30f, headVol, 0.20f, cheekLower, 0.50f)
                    else -> ring.defaultWeights()
                }

                // Ring 6 (shared boundary): Nose Tip and Upper Cheeks (only bones shared by both head sub-faces)
                6 -> when {
                    front > 0.90f -> SkinWeights(head, 0.30f, headVol, 0.20f, faceNoseCenter, 0.50f)
                    front > 0.20f -> SkinWeights(head, 0.35f, headVol, 0.25f, cheekUpper, 0.40f)
                    else -> ring.defaultWeights()
                }

                // Ring 7: Nose Bridge, Inner Eye Corners, Lower Eyelids, and Ears (base)
                7 -> when {
                    front > 0.99f -> SkinWeights(head, 0.25f, headVol, 0.15f, faceNoseBridge, 0.45f, skull, 0.15f)
                    front > 0.90f -> SkinWeights(head, 0.25f, headVol, 0.15f, eyeCornerInner, 0.35f, faceNoseBridge, 0.25f)
                    front > 0.78f -> SkinWeights(head, 0.25f, headVol, 0.15f, eyeLidLower, 0.45f, skull, 0.15f)
                    front > 0.55f -> SkinWeights(head, 0.30f, headVol, 0.20f, eyeLidLower, 0.30f, cheekUpper, 0.20f)
                    absSide > 0.85f && front > -0.35f -> SkinWeights(head, 0.30f, headVol, 0.20f, ear1, 0.40f, skull, 0.10f)
                    else -> ring.defaultWeights()
                }

                // Ring 8: Nose Bridge, Upper Eyelids, Outer Eye Corners, and Ear Tips
                8 -> when {
                    front > 0.99f -> SkinWeights(skull, 0.25f, headVol, 0.15f, faceNoseBridge, 0.45f, head, 0.15f)
                    front > 0.90f -> SkinWeights(skull, 0.25f, headVol, 0.15f, eyeCornerInner, 0.30f, faceNoseBridge, 0.30f)
                    front > 0.78f -> SkinWeights(skull, 0.25f, headVol, 0.15f, eyeLidUpper, 0.45f, head, 0.15f)
                    front > 0.55f -> SkinWeights(skull, 0.25f, headVol, 0.15f, eyebrowOuter, 0.35f, eyeLidUpper, 0.25f)
                    absSide > 0.85f && front > -0.35f -> SkinWeights(skull, 0.25f, headVol, 0.15f, ear2, 0.40f, ear1, 0.20f)
                    else -> ring.defaultWeights()
                }

                // Ring 9: Forehead and Outer Brow
                9 -> when {
                    front > 0.80f -> SkinWeights(skull, 0.30f, headVol, 0.20f, faceForehead, 0.35f, head, 0.15f)
                    front > 0.40f -> SkinWeights(skull, 0.30f, headVol, 0.20f, eyebrowOuter, 0.35f, head, 0.15f)
                    else -> ring.defaultWeights()
                }

                else -> ring.defaultWeights()
            }
        }

        // 2. Emit Lower Head face (rings 0..splitRingIdx) with precomputed unified smooth normals.
        val lowerBuilder = Builder(FACE_HEAD_LOWER)
        val lowerNormals = ArrayList<Float>((splitRingIdx + 1) * ringStride * 3)
        val lowerGrid = Array(splitRingIdx + 1) { IntArray(ringStride) }
        for (rIdx in 0..splitRingIdx) {
            val ring = rings[rIdx]
            for (s in 0..segs) {
                val vId = rIdx * ringStride + s
                val sw = weightsFor(rIdx, ringThetas[s], ring)
                lowerGrid[rIdx][s] = lowerBuilder.vertex(
                    unifiedPos[vId * 3],
                    unifiedPos[vId * 3 + 1],
                    unifiedPos[vId * 3 + 2],
                    unifiedUvs[vId * 2],
                    unifiedUvs[vId * 2 + 1],
                    sw,
                )
                lowerNormals += unifiedNormals[vId * 3]
                lowerNormals += unifiedNormals[vId * 3 + 1]
                lowerNormals += unifiedNormals[vId * 3 + 2]
            }
        }
        for (r in 0 until splitRingIdx) {
            for (s in 0 until segs) {
                lowerBuilder.quad(lowerGrid[r][s], lowerGrid[r][s + 1], lowerGrid[r + 1][s + 1], lowerGrid[r + 1][s])
            }
        }

        // 3. Emit Upper Head face (rings splitRingIdx..last + crown cap) with precomputed unified smooth normals.
        val upperRingCount = rings.size - splitRingIdx
        val upperBuilder = Builder(FACE_HEAD_UPPER)
        val upperNormals = ArrayList<Float>((upperRingCount * ringStride + 1) * 3)
        val upperGrid = Array(upperRingCount) { IntArray(ringStride) }
        for (localR in 0 until upperRingCount) {
            val rIdx = splitRingIdx + localR
            val ring = rings[rIdx]
            for (s in 0..segs) {
                val vId = rIdx * ringStride + s
                val sw = weightsFor(rIdx, ringThetas[s], ring)
                upperGrid[localR][s] = upperBuilder.vertex(
                    unifiedPos[vId * 3],
                    unifiedPos[vId * 3 + 1],
                    unifiedPos[vId * 3 + 2],
                    unifiedUvs[vId * 2],
                    unifiedUvs[vId * 2 + 1],
                    sw,
                )
                upperNormals += unifiedNormals[vId * 3]
                upperNormals += unifiedNormals[vId * 3 + 1]
                upperNormals += unifiedNormals[vId * 3 + 2]
            }
        }
        for (localR in 0 until upperRingCount - 1) {
            for (s in 0 until segs) {
                upperBuilder.quad(
                    upperGrid[localR][s],
                    upperGrid[localR][s + 1],
                    upperGrid[localR + 1][s + 1],
                    upperGrid[localR + 1][s],
                )
            }
        }
        val upperCapCenter = upperBuilder.vertex(
            unifiedPos[capCenterId * 3],
            unifiedPos[capCenterId * 3 + 1],
            unifiedPos[capCenterId * 3 + 2],
            unifiedUvs[capCenterId * 2],
            unifiedUvs[capCenterId * 2 + 1],
            lastRing.defaultWeights(),
        )
        upperNormals += unifiedNormals[capCenterId * 3]
        upperNormals += unifiedNormals[capCenterId * 3 + 1]
        upperNormals += unifiedNormals[capCenterId * 3 + 2]
        val upperTop = upperRingCount - 1
        for (s in 0 until segs) {
            upperBuilder.tri(upperCapCenter, upperGrid[upperTop][s], upperGrid[upperTop][s + 1])
        }

        return HeadTemplate(
            lowerFace = lowerBuilder.build(lowerNormals.toFloatArray()),
            upperFace = upperBuilder.build(upperNormals.toFloatArray()),
            unifiedPositions = unifiedPos,
            unifiedIndices = unifiedIndicesArr,
            lowerVertexCount = (splitRingIdx + 1) * ringStride,
            upperStartVertex = splitRingIdx * ringStride,
            upperVertexCount = upperRingCount * ringStride + 1,
            chinCleftDeltas = chinCleftDeltas,
            jowlsDeltas = jowlsDeltas,
            upperChinCleftDeltas = upperChinCleftDeltas,
            earAngleDeltas = earAngleDeltas,
            attachedEarlobesDeltas = attachedEarlobesDeltas,
            eyelashLengthDeltas = eyelashLengthDeltas,
            eyePopHeadDeltas = eyePopHeadDeltas,
        )
    }

    // ---- Face 1: Upper Body & Arms (TEX_UPPER_BAKED) ------------------------------------------

    private fun buildUpperFace(): MeshFace {
        val b = Builder(FACE_UPPER)
        val pelvis = jIdx("mPelvis")
        val torso = jIdx("mTorso")
        val chest = jIdx("mChest")
        val neck = jIdx("mNeck")
        val wristL = jIdx("mWristLeft")
        val wristR = jIdx("mWristRight")

        // Fitted-mesh collision volumes for upper body & arms (21 total active joints <= 24 for ES2 compaction).
        val bellyVol = jIdx("BELLY")
        val lowerBackVol = jIdx("LOWER_BACK")
        val leftHandleVol = jIdx("LEFT_HANDLE")
        val rightHandleVol = jIdx("RIGHT_HANDLE")
        val chestVol = jIdx("CHEST")
        val upperBackVol = jIdx("UPPER_BACK")
        val leftPecVol = jIdx("LEFT_PEC")
        val rightPecVol = jIdx("RIGHT_PEC")
        val neckVol = jIdx("NECK")
        val clavLVol = jIdx("L_CLAVICLE")
        val upperArmLVol = jIdx("L_UPPER_ARM")
        val lowerArmLVol = jIdx("L_LOWER_ARM")
        val clavRVol = jIdx("R_CLAVICLE")
        val upperArmRVol = jIdx("R_UPPER_ARM")
        val lowerArmRVol = jIdx("R_LOWER_ARM")

        val torsoRings = listOf(
            // Waist-pelvis join -> waist -> lower ribcage -> chest -> upper chest -> shoulders -> neck collar
            Ring(0.004f, 0f, 0.020f, 0.112f, 0.154f, 0.04f, pelvis, 0.35f, torso, 0.15f, bellyVol, 0.50f),
            Ring(0.006f, 0f, 0.095f, 0.104f, 0.136f, 0.14f, torso, 0.35f, bellyVol, 0.55f, pelvis, 0.10f),
            Ring(0.008f, 0f, 0.175f, 0.108f, 0.142f, 0.23f, torso, 0.30f, chest, 0.20f, bellyVol, 0.30f, chestVol, 0.20f),
            Ring(0.012f, 0f, 0.265f, 0.124f, 0.162f, 0.33f, chest, 0.40f, chestVol, 0.45f, torso, 0.15f),
            Ring(0.010f, 0f, 0.355f, 0.128f, 0.178f, 0.42f, chest, 0.40f, chestVol, 0.60f),
            Ring(-0.004f, 0f, 0.435f, 0.105f, 0.184f, 0.48f, chest, 0.40f, chestVol, 0.40f, neck, 0.20f),
            Ring(-0.010f, 0f, 0.492f, 0.076f, 0.112f, 0.52f, neck, 0.35f, neckVol, 0.35f, chest, 0.15f, chestVol, 0.15f),
            Ring(-0.010f, 0f, 0.532f, 0.058f, 0.058f, 0.55f, neck, 0.45f, neckVol, 0.45f, chest, 0.10f),
        )
        // SL Upper Body UV template: front torso occupies left half (u 0.04..0.48), back occupies right half (u 0.52..0.96).
        loftZ(
            b,
            torsoRings,
            segs = 20,
            capBottom = true,
            capTop = false,
            uvMap = { theta, v ->
                val isFront = abs(theta) <= (PI * 0.5).toFloat()
                val u = if (isFront) {
                    val t = (theta / (PI * 0.5).toFloat()) * 0.5f + 0.5f // 0..1 across front (viewer left -> right)
                    0.06f + t * 0.40f
                } else {
                    val backAng = if (theta > 0f) theta - (PI * 0.5).toFloat() else theta + (1.5 * PI).toFloat()
                    val t = (backAng / PI.toFloat()).coerceIn(0f, 1f)
                    0.54f + t * 0.40f
                }
                u to v
            },
            weightOverride = { rIdx, theta, ring ->
                val front = cos(theta)
                val sideY = sin(theta)
                val handle = if (sideY >= 0f) leftHandleVol else rightHandleVol
                val pec = if (sideY >= 0f) leftPecVol else rightPecVol
                val clav = if (sideY >= 0f) clavLVol else clavRVol
                when (rIdx) {
                    0 -> when {
                        front >= 0.25f -> SkinWeights(pelvis, 0.35f, torso, 0.15f, bellyVol, 0.50f)
                        front <= -0.25f -> SkinWeights(pelvis, 0.35f, torso, 0.15f, lowerBackVol, 0.50f)
                        else -> SkinWeights(pelvis, 0.35f, torso, 0.15f, handle, 0.50f)
                    }

                    1 -> when {
                        front >= 0.25f -> SkinWeights(torso, 0.35f, bellyVol, 0.55f, pelvis, 0.10f)
                        front <= -0.25f -> SkinWeights(torso, 0.35f, lowerBackVol, 0.55f, pelvis, 0.10f)
                        else -> SkinWeights(torso, 0.35f, handle, 0.55f, pelvis, 0.10f)
                    }

                    2 -> when {
                        front >= 0.25f -> SkinWeights(torso, 0.30f, chest, 0.20f, bellyVol, 0.30f, chestVol, 0.20f)
                        front <= -0.25f -> SkinWeights(torso, 0.30f, chest, 0.20f, lowerBackVol, 0.30f, upperBackVol, 0.20f)
                        else -> SkinWeights(torso, 0.30f, chest, 0.20f, handle, 0.30f, chestVol, 0.20f)
                    }

                    3 -> when {
                        front >= 0.25f -> SkinWeights(chest, 0.25f, chestVol, 0.25f, pec, 0.50f)
                        front <= -0.25f -> SkinWeights(chest, 0.35f, upperBackVol, 0.50f, torso, 0.15f)
                        else -> ring.defaultWeights()
                    }

                    4 -> when {
                        front >= 0.20f -> SkinWeights(chest, 0.20f, chestVol, 0.25f, pec, 0.55f)
                        front <= -0.25f -> SkinWeights(chest, 0.35f, upperBackVol, 0.65f)
                        else -> ring.defaultWeights()
                    }

                    5 -> when {
                        front <= -0.25f -> SkinWeights(chest, 0.35f, upperBackVol, 0.45f, neck, 0.20f)
                        else -> SkinWeights(chest, 0.35f, chestVol, 0.35f, clav, 0.20f, neck, 0.10f)
                    }

                    else -> ring.defaultWeights()
                }
            },
        )

        // Left arm (along +Y, from collar y=0.12 out to fingertips y=0.77)
        val armZ = 0.444f // mShoulderLeft Z = 0.084 + 0.205 + 0.165 - 0.010 = 0.444
        val leftArm = listOf(
            Ring(-0.018f, 0.120f, armZ + 0.006f, 0.064f, 0.068f, 0.58f, clavLVol, 0.60f, upperArmLVol, 0.40f),
            Ring(-0.020f, 0.175f, armZ, 0.058f, 0.060f, 0.64f, upperArmLVol, 0.85f, clavLVol, 0.15f),
            Ring(-0.021f, 0.285f, armZ, 0.049f, 0.051f, 0.72f, upperArmLVol, 0.90f, lowerArmLVol, 0.10f),
            Ring(-0.021f, 0.412f, armZ, 0.044f, 0.045f, 0.79f, lowerArmLVol, 0.65f, upperArmLVol, 0.35f),
            Ring(-0.020f, 0.520f, armZ, 0.040f, 0.041f, 0.86f, lowerArmLVol, 0.85f, wristL, 0.15f),
            Ring(-0.018f, 0.617f, armZ, 0.032f, 0.028f, 0.91f, wristL, 0.90f, lowerArmLVol, 0.10f),
            Ring(-0.014f, 0.695f, armZ, 0.042f, 0.018f, 0.95f, wristL, 1.0f),
            Ring(-0.012f, 0.768f, armZ, 0.028f, 0.011f, 0.99f, wristL, 1.0f),
        )
        loftY(b, leftArm, segs = 14, dirY = 1f, capStart = true, capEnd = true, uRange = 0.06f to 0.46f)

        // Right arm (mirrored along -Y)
        val rightArm = listOf(
            Ring(-0.018f, -0.120f, armZ + 0.006f, 0.064f, 0.068f, 0.58f, clavRVol, 0.60f, upperArmRVol, 0.40f),
            Ring(-0.020f, -0.175f, armZ, 0.058f, 0.060f, 0.64f, upperArmRVol, 0.85f, clavRVol, 0.15f),
            Ring(-0.021f, -0.285f, armZ, 0.049f, 0.051f, 0.72f, upperArmRVol, 0.90f, lowerArmRVol, 0.10f),
            Ring(-0.021f, -0.412f, armZ, 0.044f, 0.045f, 0.79f, lowerArmRVol, 0.65f, upperArmRVol, 0.35f),
            Ring(-0.020f, -0.520f, armZ, 0.040f, 0.041f, 0.86f, lowerArmRVol, 0.85f, wristR, 0.15f),
            Ring(-0.018f, -0.617f, armZ, 0.032f, 0.028f, 0.91f, wristR, 0.90f, lowerArmRVol, 0.10f),
            Ring(-0.014f, -0.695f, armZ, 0.042f, 0.018f, 0.95f, wristR, 1.0f),
            Ring(-0.012f, -0.768f, armZ, 0.028f, 0.011f, 0.99f, wristR, 1.0f),
        )
        loftY(b, rightArm, segs = 14, dirY = -1f, capStart = true, capEnd = true, uRange = 0.54f to 0.94f)

        return b.build()
    }

    // ---- Face 2: Lower Body & Feet (TEX_LOWER_BAKED) ------------------------------------------

    private fun buildLowerFace(): MeshFace {
        val b = Builder(FACE_LOWER)
        val pelvis = jIdx("mPelvis")
        val pelvisVol = jIdx("PELVIS")
        val buttVol = jIdx("BUTT")
        val hipL = jIdx("mHipLeft")
        val kneeL = jIdx("mKneeLeft")
        val ankleL = jIdx("mAnkleLeft")
        val footL = jIdx("mFootLeft")
        val toeL = jIdx("mToeLeft")
        val hipR = jIdx("mHipRight")
        val kneeR = jIdx("mKneeRight")
        val ankleR = jIdx("mAnkleRight")
        val footR = jIdx("mFootRight")
        val toeR = jIdx("mToeRight")
        val upperLegLVol = jIdx("L_UPPER_LEG")
        val lowerLegLVol = jIdx("L_LOWER_LEG")
        val footLVol = jIdx("L_FOOT")
        val upperLegRVol = jIdx("R_UPPER_LEG")
        val lowerLegRVol = jIdx("R_LOWER_LEG")
        val footRVol = jIdx("R_FOOT")

        val uvLower: (Float, Float) -> Pair<Float, Float> = { theta, v ->
            val isFront = abs(theta) <= (PI * 0.5).toFloat()
            val u = if (isFront) {
                val t = (theta / (PI * 0.5).toFloat()) * 0.5f + 0.5f
                0.06f + t * 0.40f
            } else {
                val backAng = if (theta > 0f) theta - (PI * 0.5).toFloat() else theta + (1.5 * PI).toFloat()
                val t = (backAng / PI.toFloat()).coerceIn(0f, 1f)
                0.54f + t * 0.40f
            }
            u to v
        }

        // Pelvis / Hips block (z = -0.14 up to z = +0.045 overlapping lower torso cleanly)
        val hipRings = listOf(
            Ring(-0.002f, 0f, -0.135f, 0.114f, 0.172f, 0.66f, pelvis, 0.40f, pelvisVol, 0.60f),
            Ring(0.002f, 0f, -0.055f, 0.122f, 0.178f, 0.78f, pelvis, 0.40f, pelvisVol, 0.60f),
            Ring(0.004f, 0f, 0.035f, 0.114f, 0.156f, 0.92f, pelvis, 0.40f, pelvisVol, 0.60f),
        )
        loftZ(
            b,
            hipRings,
            segs = 20,
            capBottom = true,
            capTop = true,
            uvMap = uvLower,
            weightOverride = { rIdx, theta, ring ->
                val front = cos(theta)
                if (front < -0.15f) {
                    when (rIdx) {
                        0 -> SkinWeights(pelvis, 0.25f, pelvisVol, 0.25f, buttVol, 0.50f)
                        1 -> SkinWeights(pelvis, 0.20f, pelvisVol, 0.25f, buttVol, 0.55f)
                        else -> SkinWeights(pelvis, 0.30f, pelvisVol, 0.40f, buttVol, 0.30f)
                    }
                } else {
                    ring.defaultWeights()
                }
            },
        )

        // Left & right legs + feet
        fun addLeg(
            side: Float,
            hip: Int,
            knee: Int,
            ankle: Int,
            foot: Int,
            toe: Int,
            upperLegVol: Int,
            lowerLegVol: Int,
            footVol: Int,
        ) {
            val hy = 0.108f * side
            val ky = 0.088f * side
            val ay = 0.086f * side
            val legRings = listOf(
                // Sole / ankle bottom -> ankle -> calf -> knee -> thigh -> hip join
                Ring(0.004f, ay, -1.065f, 0.052f, 0.044f, 0.08f, ankle, 0.35f, foot, 0.35f, footVol, 0.30f),
                Ring(0.004f, ay, -0.995f, 0.044f, 0.040f, 0.16f, ankle, 0.50f, lowerLegVol, 0.35f, knee, 0.15f),
                Ring(0.008f, ay, -0.780f, 0.062f, 0.056f, 0.30f, knee, 0.40f, lowerLegVol, 0.45f, ankle, 0.15f),
                Ring(0.030f, ky, -0.532f, 0.064f, 0.060f, 0.44f, knee, 0.30f, hip, 0.25f, lowerLegVol, 0.25f, upperLegVol, 0.20f),
                Ring(0.032f, (ky + hy) * 0.5f, -0.295f, 0.084f, 0.082f, 0.58f, hip, 0.40f, upperLegVol, 0.50f, knee, 0.10f),
                Ring(0.024f, hy, -0.060f, 0.092f, 0.090f, 0.72f, hip, 0.35f, upperLegVol, 0.35f, pelvis, 0.15f, pelvisVol, 0.15f),
            )
            loftZ(b, legRings, segs = 14, capBottom = true, capTop = true, uvMap = uvLower)

            // Sculpted foot extending forward along +X from heel (-0.04) to toes (+0.23), sole at z = -1.09
            val footRings = listOf(
                Ring(-0.020f, ay, -1.065f, 0.044f, 0.034f, 0.05f, ankle, 0.40f, foot, 0.30f, footVol, 0.30f),
                Ring(0.055f, ay, -1.066f, 0.054f, 0.040f, 0.04f, foot, 0.45f, footVol, 0.45f, ankle, 0.10f),
                Ring(0.135f, ay, -1.072f, 0.052f, 0.034f, 0.03f, foot, 0.35f, footVol, 0.35f, toe, 0.30f),
                Ring(0.215f, ay, -1.078f, 0.036f, 0.018f, 0.01f, toe, 0.70f, footVol, 0.30f),
            )
            // Loft foot along +X using cross-sections in (Y, Z)
            val segs = 12
            val grid = Array(footRings.size) { IntArray(segs + 1) }
            for ((rIdx, r) in footRings.withIndex()) {
                for (s in 0..segs) {
                    val frac = s.toFloat() / segs
                    val theta = (frac * 2.0 * PI).toFloat()
                    // Angle in Y-Z plane: (y = rx * cos, z = ry * sin); tangent x (+X) = (-sin, cos) -> outward!
                    val y = r.cy + r.rx * cos(theta)
                    val z = (r.cz + r.ry * sin(theta)).coerceAtLeast(-AvatarRig.SOLE_TO_PELVIS)
                    val u = if (side > 0f) 0.35f - frac * 0.25f else 0.90f - frac * 0.25f
                    grid[rIdx][s] = b.vertex(r.cx, y, z, u, r.v, r.defaultWeights())
                }
            }
            for (r in 0 until footRings.size - 1) {
                for (s in 0 until segs) {
                    b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
                }
            }
            val heel = footRings.first()
            val hc = b.vertex(heel.cx, heel.cy, heel.cz, 0.2f, heel.v, heel.defaultWeights())
            for (s in 0 until segs) b.tri(hc, grid[0][s + 1], grid[0][s])
            val tip = footRings.last()
            val tc = b.vertex(tip.cx, tip.cy, tip.cz, 0.2f, tip.v, tip.defaultWeights())
            val last = footRings.size - 1
            for (s in 0 until segs) b.tri(tc, grid[last][s], grid[last][s + 1])
        }

        addLeg(1f, hipL, kneeL, ankleL, footL, toeL, upperLegLVol, lowerLegLVol, footLVol)
        addLeg(-1f, hipR, kneeR, ankleR, footR, toeR, upperLegRVol, lowerLegRVol, footRVol)
        return b.build()
    }

    // ---- Face 3: Eyes (TEX_EYES_BAKED) --------------------------------------------------------

    private fun buildEyesTemplate(): EyesTemplate {
        val b = Builder(FACE_EYES)
        val eyeL = jIdx("mEyeLeft")
        val eyeR = jIdx("mEyeRight")
        val eyePopDeltaList = ArrayList<Float>()

        fun addEye(jointIdx: Int) {
            val center = AvatarRig.REST_POSITIONS[jointIdx]
            val radius = 0.0155f
            val stacks = 8
            val slices = 12
            val grid = Array(stacks + 1) { IntArray(slices + 1) }
            for (st in 0..stacks) {
                // Parameterize poles along +X (front iris center) -> -X (back sclera) so azimuthal UV
                // mapping is non-mirrored and monotonic across the entire eyeball without back-side fold-over.
                val alpha = (PI * st / stacks).toFloat()
                val ca = cos(alpha)
                val sa = sin(alpha)
                val uvRadius = (alpha / PI.toFloat()) * 0.46f
                val frontBulge = ca.coerceAtLeast(0f) * 0.0018f
                for (sl in 0..slices) {
                    val beta = (2.0 * PI * sl / slices).toFloat()
                    val cb = cos(beta)
                    val sb = sin(beta)
                    val nx = ca
                    val ny = sa * cb
                    val nz = sa * sb
                    val u = (0.5f + uvRadius * cb).coerceIn(0.02f, 0.98f)
                    val v = (0.5f + uvRadius * sb).coerceIn(0.02f, 0.98f)
                    grid[st][sl] = b.vertex(
                        center.x + radius * nx,
                        center.y + radius * ny,
                        center.z + radius * nz,
                        u,
                        v,
                        jointIdx,
                        1f,
                    )
                    // Eye Pop (id = 664): forward (+X) eyeball protrusion with slight front radial bulge.
                    eyePopDeltaList += (0.0065f + frontBulge * nx)
                    eyePopDeltaList += (frontBulge * ny)
                    eyePopDeltaList += (frontBulge * nz)
                }
            }
            for (st in 0 until stacks) {
                for (sl in 0 until slices) {
                    b.quad(grid[st][sl], grid[st + 1][sl], grid[st + 1][sl + 1], grid[st][sl + 1])
                }
            }
        }

        addEye(eyeL)
        addEye(eyeR)
        return EyesTemplate(
            face = b.build(),
            eyePopDeltas = eyePopDeltaList.toFloatArray(),
        )
    }

    // ---- Static single-primitive JellyDoll silhouette mesh --------------------------------------

    private fun buildJellyDollSilhouetteFace(): MeshFace {
        val b = Builder(faceIndex = 0)
        val soleZ = -AvatarRig.SOLE_TO_PELVIS
        val crownZ = AvatarRig.REST_HEIGHT - AvatarRig.SOLE_TO_PELVIS
        val uvMap: (Float, Float) -> Pair<Float, Float> = { theta, v ->
            val u = (0.5f + (theta / (2.0 * PI).toFloat())).coerceIn(0f, 1f)
            u to v.coerceIn(0f, 1f)
        }

        // Torso + neck + head in one low-poly vertical loft aligned to AvatarRig bind-pose Z bounds.
        val bodyRings = listOf(
            Ring(0.008f, 0f, -0.090f, 0.095f, 0.140f, 0.45f, 0, 1f),
            Ring(0.008f, 0f, 0.000f, 0.108f, 0.160f, 0.50f, 0, 1f),
            Ring(0.004f, 0f, 0.140f, 0.092f, 0.130f, 0.58f, 0, 1f),
            Ring(0.002f, 0f, 0.340f, 0.118f, 0.172f, 0.68f, 0, 1f),
            Ring(-0.006f, 0f, 0.450f, 0.100f, 0.195f, 0.74f, 0, 1f),
            Ring(-0.008f, 0f, 0.510f, 0.056f, 0.056f, 0.78f, 0, 1f),
            Ring(-0.004f, 0f, 0.585f, 0.052f, 0.052f, 0.82f, 0, 1f),
            Ring(0.014f, 0f, 0.625f, 0.078f, 0.068f, 0.86f, 0, 1f),
            Ring(0.015f, 0f, 0.705f, 0.095f, 0.080f, 0.92f, 0, 1f),
            Ring(0.006f, 0f, 0.775f, 0.078f, 0.068f, 0.97f, 0, 1f),
            Ring(0.000f, 0f, crownZ, 0.024f, 0.022f, 1.00f, 0, 1f),
        )
        loftZ(b, bodyRings, segs = 8, capBottom = true, capTop = true, uvMap = uvMap)

        // Standing left (+Y) and right (-Y) legs anchored at z = -AvatarRig.SOLE_TO_PELVIS.
        for (side in floatArrayOf(1f, -1f)) {
            val legRings = listOf(
                Ring(0.045f, side * 0.082f, soleZ, 0.075f, 0.042f, 0.00f, 0, 1f),
                Ring(0.005f, side * 0.082f, -1.000f, 0.042f, 0.038f, 0.06f, 0, 1f),
                Ring(0.008f, side * 0.082f, -0.740f, 0.058f, 0.055f, 0.18f, 0, 1f),
                Ring(0.024f, side * 0.082f, -0.530f, 0.058f, 0.055f, 0.28f, 0, 1f),
                Ring(0.026f, side * 0.104f, -0.280f, 0.078f, 0.074f, 0.38f, 0, 1f),
                Ring(0.020f, side * 0.116f, -0.050f, 0.085f, 0.082f, 0.46f, 0, 1f),
            )
            loftZ(b, legRings, segs = 6, capBottom = true, capTop = true, uvMap = uvMap)

            // Relaxed standing arms along the sides of the torso.
            val armRings = listOf(
                Ring(0.015f, side * 0.245f, -0.080f, 0.032f, 0.024f, 0.44f, 0, 1f),
                Ring(0.005f, side * 0.238f, 0.040f, 0.032f, 0.030f, 0.52f, 0, 1f),
                Ring(-0.012f, side * 0.222f, 0.220f, 0.044f, 0.042f, 0.62f, 0, 1f),
                Ring(-0.016f, side * 0.178f, 0.444f, 0.056f, 0.056f, 0.74f, 0, 1f),
            )
            loftZ(b, armRings, segs = 6, capBottom = true, capTop = true, uvMap = uvMap)
        }

        return b.buildUnskinned()
    }
}
