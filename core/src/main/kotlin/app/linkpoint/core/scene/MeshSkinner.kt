package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Linear-blend CPU mesh skinner for both Second Life `LlMesh` rigged attachments
 * (mesh bodies, heads, hair, clothing) and the articulated system avatar body.
 */
object MeshSkinner {
    /** Column-major 4x4 matrix product `out = a * b`. */
    fun mul4(a: FloatArray, b: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
        for (col in 0..3) {
            val c = col * 4
            val b0 = b[c]
            val b1 = b[c + 1]
            val b2 = b[c + 2]
            val b3 = b[c + 3]
            out[c] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
            out[c + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
            out[c + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            out[c + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
        return out
    }

    /** Number of scratch floats written by [evaluatePosedBounds]: `[cx, cy, cz, hx, hy, hz]`. */
    const val POSED_BOUNDS_SCRATCH_SIZE: Int = 6

    /** Default safety margin (meters) added to posed half-extents to absorb inter-frame motion. */
    const val DEFAULT_POSED_BOUNDS_MARGIN: Float = 0.15f

    /** Minimum clamped posed half-extent (meters) so degenerate meshes keep a valid non-zero box. */
    const val MIN_POSED_HALF_EXTENT: Float = 0.02f

    /** Maximum clamped posed half-extent (meters) guarding against extreme or corrupt transforms. */
    const val MAX_POSED_HALF_EXTENT: Float = 256f

    /**
     * Compact per-joint bind-space bounding boxes precomputed once for a rigged mesh or
     * [AvatarBodyMesh].
     *
     * Each entry `i` in [activeJointIndices] references a joint index into [LlMesh.MeshSkin.jointNames]
     * whose bind-space AABB `[minX, minY, minZ, maxX, maxY, maxZ]` is stored at `jointMinMax[i * 6 .. i * 6 + 5]`.
     * Vertices with no valid positive joint weight are collected into [uninfluencedMinMax] so
     * partially weighted meshes never shrink their bounds.
     */
    class JointBounds(
        val activeJointIndices: IntArray,
        val jointMinMax: FloatArray,
        val uninfluencedMinMax: FloatArray? = null,
    ) {
        val activeJointCount: Int get() = activeJointIndices.size
    }

    /**
     * Precompute compact per-joint bind-space bounding boxes across [faces] for a skin with
     * [skinJointCount] joints. Each finite vertex contributes to the box of every influencing joint
     * with positive weight (`> 1e-6f`); uninfluenced vertices contribute to a static fallback box.
     *
     * Returns `null` when [faces] contain no finite vertices.
     */
    fun computeJointBounds(
        faces: List<MeshFace>,
        skinJointCount: Int,
    ): JointBounds? {
        val safeJointCount = skinJointCount.coerceAtLeast(0)
        val jointUsed = BooleanArray(safeJointCount)
        val rawMinMax = FloatArray(safeJointCount * 6)
        for (j in 0 until safeJointCount) {
            val base = j * 6
            rawMinMax[base] = Float.MAX_VALUE
            rawMinMax[base + 1] = Float.MAX_VALUE
            rawMinMax[base + 2] = Float.MAX_VALUE
            rawMinMax[base + 3] = -Float.MAX_VALUE
            rawMinMax[base + 4] = -Float.MAX_VALUE
            rawMinMax[base + 5] = -Float.MAX_VALUE
        }
        var activeCount = 0
        var hasUninfluenced = false
        var uMinX = Float.MAX_VALUE
        var uMinY = Float.MAX_VALUE
        var uMinZ = Float.MAX_VALUE
        var uMaxX = -Float.MAX_VALUE
        var uMaxY = -Float.MAX_VALUE
        var uMaxZ = -Float.MAX_VALUE

        for (face in faces) {
            val n = face.vertexCount
            if (n <= 0) continue
            val pos = face.positions
            if (pos.size < n * 3) continue
            val joints = face.skinJoints
            val weights = face.skinWeights
            val hasSkinData = safeJointCount > 0 &&
                joints != null &&
                weights != null &&
                joints.size >= n * 4 &&
                weights.size >= n * 4

            for (v in 0 until n) {
                val p3 = v * 3
                val vx = pos[p3]
                val vy = pos[p3 + 1]
                val vz = pos[p3 + 2]
                if (!vx.isFinite() || !vy.isFinite() || !vz.isFinite()) continue

                var influenced = false
                if (hasSkinData) {
                    val base = v * 4
                    for (k in 0 until 4) {
                        val w = weights[base + k]
                        if (!w.isFinite() || w <= 1e-6f) continue
                        val jIdx = joints[base + k]
                        if (jIdx !in 0 until safeJointCount) continue
                        if (!jointUsed[jIdx]) {
                            jointUsed[jIdx] = true
                            activeCount++
                        }
                        val b = jIdx * 6
                        if (vx < rawMinMax[b]) rawMinMax[b] = vx
                        if (vy < rawMinMax[b + 1]) rawMinMax[b + 1] = vy
                        if (vz < rawMinMax[b + 2]) rawMinMax[b + 2] = vz
                        if (vx > rawMinMax[b + 3]) rawMinMax[b + 3] = vx
                        if (vy > rawMinMax[b + 4]) rawMinMax[b + 4] = vy
                        if (vz > rawMinMax[b + 5]) rawMinMax[b + 5] = vz
                        influenced = true
                    }
                }
                if (!influenced) {
                    hasUninfluenced = true
                    if (vx < uMinX) uMinX = vx
                    if (vy < uMinY) uMinY = vy
                    if (vz < uMinZ) uMinZ = vz
                    if (vx > uMaxX) uMaxX = vx
                    if (vy > uMaxY) uMaxY = vy
                    if (vz > uMaxZ) uMaxZ = vz
                }
            }
        }

        if (activeCount == 0 && !hasUninfluenced) return null

        val activeJointIndices = IntArray(activeCount)
        val compactMinMax = FloatArray(activeCount * 6)
        var outIdx = 0
        for (j in 0 until safeJointCount) {
            if (!jointUsed[j]) continue
            activeJointIndices[outIdx] = j
            rawMinMax.copyInto(
                destination = compactMinMax,
                destinationOffset = outIdx * 6,
                startIndex = j * 6,
                endIndex = j * 6 + 6,
            )
            outIdx++
        }
        val uninfluenced = if (hasUninfluenced) {
            floatArrayOf(uMinX, uMinY, uMinZ, uMaxX, uMaxY, uMaxZ)
        } else {
            null
        }
        return JointBounds(
            activeJointIndices = activeJointIndices,
            jointMinMax = compactMinMax,
            uninfluencedMinMax = uninfluenced,
        )
    }

    /**
     * Remap [jointBounds] from full skin joint indices into the compacted local palette indices
     * defined by [activeJointIndices] (`0 until activeJointIndices.size`), so
     * [evaluatePosedBounds] can run directly on a compacted flat palette without computing
     * matrices for unused joints.
     */
    fun remapJointBounds(
        jointBounds: JointBounds,
        activeJointIndices: IntArray,
    ): JointBounds {
        val srcJoints = jointBounds.activeJointIndices
        if (srcJoints.isEmpty() || activeJointIndices.isEmpty()) {
            return JointBounds(
                activeJointIndices = IntArray(0),
                jointMinMax = FloatArray(0),
                uninfluencedMinMax = jointBounds.uninfluencedMinMax,
            )
        }
        var maxOrig = -1
        for (orig in activeJointIndices) {
            if (orig > maxOrig) maxOrig = orig
        }
        val origToCompact = if (maxOrig in 0..4096) {
            IntArray(maxOrig + 1) { -1 }.also { map ->
                for (c in activeJointIndices.indices) {
                    val orig = activeJointIndices[c]
                    if (orig >= 0) map[orig] = c
                }
            }
        } else {
            null
        }
        val fallbackMap = if (origToCompact == null) {
            HashMap<Int, Int>(activeJointIndices.size * 2).also { map ->
                for (c in activeJointIndices.indices) {
                    map[activeJointIndices[c]] = c
                }
            }
        } else {
            null
        }

        val remappedJoints = IntArray(srcJoints.size)
        val remappedBoxes = FloatArray(srcJoints.size * 6)
        var outCount = 0
        for (i in srcJoints.indices) {
            val orig = srcJoints[i]
            val compactIdx = if (origToCompact != null) {
                if (orig in origToCompact.indices) origToCompact[orig] else -1
            } else {
                fallbackMap!![orig] ?: -1
            }
            if (compactIdx < 0) continue
            remappedJoints[outCount] = compactIdx
            jointBounds.jointMinMax.copyInto(
                destination = remappedBoxes,
                destinationOffset = outCount * 6,
                startIndex = i * 6,
                endIndex = i * 6 + 6,
            )
            outCount++
        }
        return JointBounds(
            activeJointIndices = if (outCount == remappedJoints.size) remappedJoints else remappedJoints.copyOf(outCount),
            jointMinMax = if (outCount == srcJoints.size) remappedBoxes else remappedBoxes.copyOf(outCount * 6),
            uninfluencedMinMax = jointBounds.uninfluencedMinMax,
        )
    }

    /**
     * Evaluate posed local-space union bounds in O(activeJoints) time with zero heap allocations.
     *
     * Transforms each active joint's bind-space AABB in [jointBounds] by its column-major 4x4
     * affine matrix in [flatPalette] (Arvo's affine AABB transform), unions any static
     * [JointBounds.uninfluencedMinMax] fallback box, adds [margin], clamps half-extents into
     * `[minHalfExtent, maxHalfExtent]`, and writes `[cx, cy, cz, hx, hy, hz]` into
     * [outCenterHalfExtents] (length >= [POSED_BOUNDS_SCRATCH_SIZE]).
     *
     * Non-finite matrix entries or transformed coordinates are skipped safely. Returns `true`
     * when valid finite bounds were written, or `false` otherwise.
     */
    fun evaluatePosedBounds(
        jointBounds: JointBounds,
        flatPalette: FloatArray,
        outCenterHalfExtents: FloatArray,
        margin: Float = DEFAULT_POSED_BOUNDS_MARGIN,
        minHalfExtent: Float = MIN_POSED_HALF_EXTENT,
        maxHalfExtent: Float = MAX_POSED_HALF_EXTENT,
    ): Boolean {
        if (outCenterHalfExtents.size < POSED_BOUNDS_SCRATCH_SIZE) return false
        val safeMargin = if (margin.isFinite() && margin > 0f) margin else 0f
        val safeMinHalf = if (minHalfExtent.isFinite() && minHalfExtent > 0f) minHalfExtent else MIN_POSED_HALF_EXTENT
        val safeMaxHalf = if (maxHalfExtent.isFinite() && maxHalfExtent >= safeMinHalf) maxHalfExtent else MAX_POSED_HALF_EXTENT

        var uMinX = Float.MAX_VALUE
        var uMinY = Float.MAX_VALUE
        var uMinZ = Float.MAX_VALUE
        var uMaxX = -Float.MAX_VALUE
        var uMaxY = -Float.MAX_VALUE
        var uMaxZ = -Float.MAX_VALUE
        var any = false

        val activeJoints = jointBounds.activeJointIndices
        val boxes = jointBounds.jointMinMax
        val paletteJointCount = flatPalette.size / 16

        for (i in activeJoints.indices) {
            val jIdx = activeJoints[i]
            if (jIdx !in 0 until paletteJointCount) continue
            val mOff = jIdx * 16
            val m0 = flatPalette[mOff]
            val m1 = flatPalette[mOff + 1]
            val m2 = flatPalette[mOff + 2]
            val m4 = flatPalette[mOff + 4]
            val m5 = flatPalette[mOff + 5]
            val m6 = flatPalette[mOff + 6]
            val m8 = flatPalette[mOff + 8]
            val m9 = flatPalette[mOff + 9]
            val m10 = flatPalette[mOff + 10]
            val m12 = flatPalette[mOff + 12]
            val m13 = flatPalette[mOff + 13]
            val m14 = flatPalette[mOff + 14]
            if (!m0.isFinite() || !m1.isFinite() || !m2.isFinite() ||
                !m4.isFinite() || !m5.isFinite() || !m6.isFinite() ||
                !m8.isFinite() || !m9.isFinite() || !m10.isFinite() ||
                !m12.isFinite() || !m13.isFinite() || !m14.isFinite()
            ) {
                continue
            }

            val bOff = i * 6
            val bMinX = boxes[bOff]
            val bMinY = boxes[bOff + 1]
            val bMinZ = boxes[bOff + 2]
            val bMaxX = boxes[bOff + 3]
            val bMaxY = boxes[bOff + 4]
            val bMaxZ = boxes[bOff + 5]

            val cx = (bMinX + bMaxX) * 0.5f
            val cy = (bMinY + bMaxY) * 0.5f
            val cz = (bMinZ + bMaxZ) * 0.5f
            val hx = (bMaxX - bMinX) * 0.5f
            val hy = (bMaxY - bMinY) * 0.5f
            val hz = (bMaxZ - bMinZ) * 0.5f

            val tcx = m0 * cx + m4 * cy + m8 * cz + m12
            val tcy = m1 * cx + m5 * cy + m9 * cz + m13
            val tcz = m2 * cx + m6 * cy + m10 * cz + m14
            val thx = abs(m0) * hx + abs(m4) * hy + abs(m8) * hz
            val thy = abs(m1) * hx + abs(m5) * hy + abs(m9) * hz
            val thz = abs(m2) * hx + abs(m6) * hy + abs(m10) * hz

            val jMinX = tcx - thx
            val jMinY = tcy - thy
            val jMinZ = tcz - thz
            val jMaxX = tcx + thx
            val jMaxY = tcy + thy
            val jMaxZ = tcz + thz
            if (!jMinX.isFinite() || !jMinY.isFinite() || !jMinZ.isFinite() ||
                !jMaxX.isFinite() || !jMaxY.isFinite() || !jMaxZ.isFinite()
            ) {
                continue
            }
            if (jMinX < uMinX) uMinX = jMinX
            if (jMinY < uMinY) uMinY = jMinY
            if (jMinZ < uMinZ) uMinZ = jMinZ
            if (jMaxX > uMaxX) uMaxX = jMaxX
            if (jMaxY > uMaxY) uMaxY = jMaxY
            if (jMaxZ > uMaxZ) uMaxZ = jMaxZ
            any = true
        }

        val uninfluenced = jointBounds.uninfluencedMinMax
        if (uninfluenced != null && uninfluenced.size >= 6) {
            val fMinX = uninfluenced[0]
            val fMinY = uninfluenced[1]
            val fMinZ = uninfluenced[2]
            val fMaxX = uninfluenced[3]
            val fMaxY = uninfluenced[4]
            val fMaxZ = uninfluenced[5]
            if (fMinX.isFinite() && fMinY.isFinite() && fMinZ.isFinite() &&
                fMaxX.isFinite() && fMaxY.isFinite() && fMaxZ.isFinite()
            ) {
                if (fMinX < uMinX) uMinX = fMinX
                if (fMinY < uMinY) uMinY = fMinY
                if (fMinZ < uMinZ) uMinZ = fMinZ
                if (fMaxX > uMaxX) uMaxX = fMaxX
                if (fMaxY > uMaxY) uMaxY = fMaxY
                if (fMaxZ > uMaxZ) uMaxZ = fMaxZ
                any = true
            }
        }

        if (!any) return false

        val outCx = (uMinX + uMaxX) * 0.5f
        val outCy = (uMinY + uMaxY) * 0.5f
        val outCz = (uMinZ + uMaxZ) * 0.5f
        val rawHx = (uMaxX - uMinX) * 0.5f + safeMargin
        val rawHy = (uMaxY - uMinY) * 0.5f + safeMargin
        val rawHz = (uMaxZ - uMinZ) * 0.5f + safeMargin
        if (!outCx.isFinite() || !outCy.isFinite() || !outCz.isFinite() ||
            !rawHx.isFinite() || !rawHy.isFinite() || !rawHz.isFinite()
        ) {
            return false
        }

        outCenterHalfExtents[0] = outCx
        outCenterHalfExtents[1] = outCy
        outCenterHalfExtents[2] = outCz
        outCenterHalfExtents[3] = rawHx.coerceIn(safeMinHalf, safeMaxHalf)
        outCenterHalfExtents[4] = rawHy.coerceIn(safeMinHalf, safeMaxHalf)
        outCenterHalfExtents[5] = rawHz.coerceIn(safeMinHalf, safeMaxHalf)
        return true
    }

    /**
     * Static per-skin bind invariants computed once per [LlMesh.MeshSkin]:
     * - [jointIndices]: index into [AvatarRig.JOINTS] for each skin joint, or `-1` for unknown/custom joints.
     * - [preparedBind]: flat `jointCount * 16` array storing `diag(scale) * inverseBind[j] * bindShape`
     *   (with `diag(scale)` baked when collision-volume rest scale applies, or plain `inverseBind[j] * bindShape`).
     */
    internal class PreparedSkin(
        val jointIndices: IntArray,
        val preparedBind: FloatArray,
    )

    internal fun prepareSkin(skin: LlMesh.MeshSkin): PreparedSkin {
        val count = skin.jointNames.size
        val jointIndices = IntArray(count)
        val preparedBind = FloatArray(count * 16)
        val referenceUnitScale = detectReferenceUnitScale(skin)
        val tmp = FloatArray(16)
        for (j in 0 until count) {
            val resolvedName = resolveJointAlias(skin.jointNames[j])
            val jointIdx = AvatarRig.JOINT_INDEX[resolvedName]
            jointIndices[j] = jointIdx ?: -1
            val ibm = skin.inverseBind[j]
            mul4(ibm, skin.bindShape, tmp)
            val base = j * 16
            if (jointIdx != null) {
                val jointDef = AvatarRig.JOINTS[jointIdx]
                if (shouldApplyCollisionVolumeBaseScale(jointDef, ibm, tmp, referenceUnitScale)) {
                    // Matrix multiplication is associative:
                    // (jointWorld * diag(sx, sy, sz, 1)) * combinedBind == jointWorld * (diag(sx, sy, sz, 1) * combinedBind).
                    val sx = jointDef.scale.x
                    val sy = jointDef.scale.y
                    val sz = jointDef.scale.z
                    for (col in 0..3) {
                        val c = col * 4
                        preparedBind[base + c] = tmp[c] * sx
                        preparedBind[base + c + 1] = tmp[c + 1] * sy
                        preparedBind[base + c + 2] = tmp[c + 2] * sz
                        preparedBind[base + c + 3] = tmp[c + 3]
                    }
                    continue
                }
            }
            tmp.copyInto(preparedBind, destinationOffset = base, startIndex = 0, endIndex = 16)
        }
        return PreparedSkin(jointIndices, preparedBind)
    }

    /**
     * Multiply column-major 4x4 matrix at [aOffset] in [aFlat] by the 4x4 matrix at [bOffset]
     * in [bFlat], and enforce affine row 3 `(0, 0, 0, 1)`.
     */
    private fun mul4AffineFromFlat(
        aFlat: FloatArray,
        aOffset: Int,
        bFlat: FloatArray,
        bOffset: Int,
        out: FloatArray,
        outOffset: Int,
    ) {
        val a0 = aFlat[aOffset]
        val a1 = aFlat[aOffset + 1]
        val a2 = aFlat[aOffset + 2]
        val a4 = aFlat[aOffset + 4]
        val a5 = aFlat[aOffset + 5]
        val a6 = aFlat[aOffset + 6]
        val a8 = aFlat[aOffset + 8]
        val a9 = aFlat[aOffset + 9]
        val a10 = aFlat[aOffset + 10]
        val a12 = aFlat[aOffset + 12]
        val a13 = aFlat[aOffset + 13]
        val a14 = aFlat[aOffset + 14]

        // Column 0
        var b0 = bFlat[bOffset]
        var b1 = bFlat[bOffset + 1]
        var b2 = bFlat[bOffset + 2]
        var b3 = bFlat[bOffset + 3]
        out[outOffset] = a0 * b0 + a4 * b1 + a8 * b2 + a12 * b3
        out[outOffset + 1] = a1 * b0 + a5 * b1 + a9 * b2 + a13 * b3
        out[outOffset + 2] = a2 * b0 + a6 * b1 + a10 * b2 + a14 * b3
        out[outOffset + 3] = 0f

        // Column 1
        b0 = bFlat[bOffset + 4]
        b1 = bFlat[bOffset + 5]
        b2 = bFlat[bOffset + 6]
        b3 = bFlat[bOffset + 7]
        out[outOffset + 4] = a0 * b0 + a4 * b1 + a8 * b2 + a12 * b3
        out[outOffset + 5] = a1 * b0 + a5 * b1 + a9 * b2 + a13 * b3
        out[outOffset + 6] = a2 * b0 + a6 * b1 + a10 * b2 + a14 * b3
        out[outOffset + 7] = 0f

        // Column 2
        b0 = bFlat[bOffset + 8]
        b1 = bFlat[bOffset + 9]
        b2 = bFlat[bOffset + 10]
        b3 = bFlat[bOffset + 11]
        out[outOffset + 8] = a0 * b0 + a4 * b1 + a8 * b2 + a12 * b3
        out[outOffset + 9] = a1 * b0 + a5 * b1 + a9 * b2 + a13 * b3
        out[outOffset + 10] = a2 * b0 + a6 * b1 + a10 * b2 + a14 * b3
        out[outOffset + 11] = 0f

        // Column 3
        b0 = bFlat[bOffset + 12]
        b1 = bFlat[bOffset + 13]
        b2 = bFlat[bOffset + 14]
        b3 = bFlat[bOffset + 15]
        out[outOffset + 12] = a0 * b0 + a4 * b1 + a8 * b2 + a12 * b3
        out[outOffset + 13] = a1 * b0 + a5 * b1 + a9 * b2 + a13 * b3
        out[outOffset + 14] = a2 * b0 + a6 * b1 + a10 * b2 + a14 * b3
        out[outOffset + 15] = 1f
    }

    /**
     * Compute one column-major 4x4 skinning matrix per joint in [skin] and write them into a
     * contiguous flat buffer (`skin.jointNames.size * 16` floats). Reuses [outFlat] when non-null
     * and large enough; otherwise allocates a new array.
     */
    fun paletteInto(skin: LlMesh.MeshSkin, pose: AvatarPose, outFlat: FloatArray? = null): FloatArray {
        val prepared = skin.prepared
        val jointIndices = prepared.jointIndices
        val preparedBind = prepared.preparedBind
        val count = jointIndices.size
        val needed = count * 16
        val dst = if (outFlat != null && outFlat.size >= needed) outFlat else FloatArray(needed)
        val poseMatrices = pose.matricesFlat
        for (j in 0 until count) {
            val idx = jointIndices[j]
            val aOffset = if (idx >= 0) idx * 16 else 0
            val base = j * 16
            mul4AffineFromFlat(poseMatrices, aOffset, preparedBind, base, dst, base)
        }
        return dst
    }

    /**
     * Compute column-major 4x4 affine skinning matrices only for the joints listed in
     * [activeJointIndices] and write them into a contiguous flat buffer
     * (`activeJointIndices.size * 16` floats). Reuses [outFlat] when non-null and large enough;
     * otherwise allocates a new array.
     *
     * Preserves non-uniform fitted-mesh collision volume scale baked into [skin]'s prepared bind
     * matrices while skipping unreferenced Bento joints.
     */
    fun paletteCompactedInto(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        activeJointIndices: IntArray,
        outFlat: FloatArray? = null,
    ): FloatArray {
        val prepared = skin.prepared
        val jointIndices = prepared.jointIndices
        val preparedBind = prepared.preparedBind
        val skinJointCount = jointIndices.size
        val activeCount = activeJointIndices.size
        val needed = activeCount * 16
        val dst = if (outFlat != null && outFlat.size >= needed) outFlat else FloatArray(needed)
        val poseMatrices = pose.matricesFlat
        for (i in 0 until activeCount) {
            val j = activeJointIndices[i]
            val outOffset = i * 16
            if (j in 0 until skinJointCount) {
                val idx = jointIndices[j]
                val aOffset = if (idx >= 0) idx * 16 else 0
                mul4AffineFromFlat(poseMatrices, aOffset, preparedBind, j * 16, dst, outOffset)
            } else {
                for (k in 0 until 16) dst[outOffset + k] = 0f
                dst[outOffset] = 1f
                dst[outOffset + 5] = 1f
                dst[outOffset + 10] = 1f
                dst[outOffset + 15] = 1f
            }
        }
        return dst
    }

    /** Overload delegating to [paletteCompactedInto] for direct compacted palette evaluation. */
    fun paletteInto(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        activeJointIndices: IntArray,
        outFlat: FloatArray? = null,
    ): FloatArray = paletteCompactedInto(skin, pose, activeJointIndices, outFlat)

    /**
     * Precompute one column-major 4x4 skinning matrix per joint in [skin]:
     * `M[j] = JointWorld[j] * InverseBind[j] * BindShape`.
     *
     * For Second Life fitted-mesh collision volumes (`PELVIS`, `CHEST`, `LEFT_PEC`, etc.),
     * `inverseBind[j]` embeds the inverse of the collision volume's `avatar_skeleton.xml` rest
     * scale (`1 / j.scale`, ~3.1x..33x). When detected via row norms of `inverseBind[j]`, the
     * joint's rest scale `j.scale` is applied to `JointWorld[j]` so fitted mesh bodies and
     * clothing cancel out to 1:1 size and deform smoothly with shape sliders.
     *
     * Unknown/custom joints fall back to the pelvis while retaining their inverse-bind transform,
     * so their vertices remain in the mesh's authored bind pose.
     */
    fun palette(skin: LlMesh.MeshSkin, pose: AvatarPose): Array<FloatArray> {
        val prepared = skin.prepared
        val jointIndices = prepared.jointIndices
        val preparedBind = prepared.preparedBind
        val poseMatrices = pose.matricesFlat
        return Array(jointIndices.size) { j ->
            val idx = jointIndices[j]
            val aOffset = if (idx >= 0) idx * 16 else 0
            val mat = FloatArray(16)
            mul4AffineFromFlat(poseMatrices, aOffset, preparedBind, j * 16, mat, 0)
            mat
        }
    }

    private fun resolveJointAlias(name: String): String = when (name) {
        "BACK" -> "UPPER_BACK"
        else -> name
    }

    private fun rowNorm(m: FloatArray, row: Int): Float {
        val a = m[row]
        val b = m[4 + row]
        val c = m[8 + row]
        return sqrt(a * a + b * b + c * c)
    }

    /**
     * Infer the unit scale `u` embedded in [skin]'s `inverseBind` matrices (e.g. `1.0` for meters,
     * `0.01` for cm-authored Maya/3dsMax/ZBrush meshes, `0.0254` for inches):
     * 1. Prefer the median mean-row-norm of standard skeleton (`m*`) joints in the same skin, whose
     *    rest scale is `(1, 1, 1)`.
     * 2. If the mesh is weighted solely to collision volumes, detect non-uniform collision volumes
     *    whose row-norm anisotropy collapses to ~1.0 when multiplied by `jointDef.scale`, yielding `u`
     *    for both anisotropic and isotropic (`LEFT_PEC`/`RIGHT_PEC`/`NECK`) collision volumes in the
     *    same skin.
     */
    private fun detectReferenceUnitScale(skin: LlMesh.MeshSkin): Float {
        val standardScales = ArrayList<Float>()
        val inferredScales = ArrayList<Float>()
        for (j in skin.jointNames.indices) {
            val resolvedName = resolveJointAlias(skin.jointNames[j])
            val jointIdx = AvatarRig.JOINT_INDEX[resolvedName] ?: continue
            val jDef = AvatarRig.JOINTS[jointIdx]
            val ibm = skin.inverseBind[j]
            val r0 = rowNorm(ibm, 0)
            val r1 = rowNorm(ibm, 1)
            val r2 = rowNorm(ibm, 2)
            if (!r0.isFinite() || !r1.isFinite() || !r2.isFinite()) continue
            val sx = jDef.scale.x
            val sy = jDef.scale.y
            val sz = jDef.scale.z
            if (sx == 1f && sy == 1f && sz == 1f) {
                val mean = (r0 + r1 + r2) / 3f
                if (mean > 1e-5f) standardScales += mean
            } else {
                val rawMin = minOf(r0, minOf(r1, r2))
                val rawMax = maxOf(r0, maxOf(r1, r2))
                if (rawMin > 1e-6f) {
                    val rawRatio = rawMax / rawMin
                    val s0 = r0 * sx
                    val s1 = r1 * sy
                    val s2 = r2 * sz
                    val scaledMin = minOf(s0, minOf(s1, s2))
                    val scaledMax = maxOf(s0, maxOf(s1, s2))
                    val scaledRatio = if (scaledMin > 1e-6f) scaledMax / scaledMin else Float.MAX_VALUE
                    if (rawRatio >= 1.12f && scaledRatio < rawRatio * 0.90f && scaledRatio <= 1.20f) {
                        val inferred = (s0 + s1 + s2) / 3f
                        if (inferred > 1e-5f) inferredScales += inferred
                    }
                }
            }
        }
        val source = if (standardScales.isNotEmpty()) standardScales else inferredScales
        if (source.isEmpty()) return 0f
        source.sort()
        return source[source.size / 2]
    }

    /**
     * Detect whether a collision volume's `inverseBind` matrix carries the baked inverse of its
     * `avatar_skeleton.xml` rest scale (`u * S_base^-1 * R^T * T^-1`). Non-collision bones and
     * unit-scale inverse-bind matrices return false regardless of meter/cm/inch authoring units.
     */
    private fun shouldApplyCollisionVolumeBaseScale(
        jointDef: AvatarRig.JointDef,
        inverseBind: FloatArray,
        combinedBind: FloatArray,
        referenceUnitScale: Float,
    ): Boolean {
        val sx = jointDef.scale.x
        val sy = jointDef.scale.y
        val sz = jointDef.scale.z
        if (sx == 1f && sy == 1f && sz == 1f) return false
        val r0 = rowNorm(inverseBind, 0)
        val r1 = rowNorm(inverseBind, 1)
        val r2 = rowNorm(inverseBind, 2)
        val maxRaw = maxOf(r0, maxOf(r1, r2))
        return if (referenceUnitScale > 0f) {
            maxRaw > referenceUnitScale * 1.5f
        } else {
            val maxCombined = maxOf(
                rowNorm(combinedBind, 0),
                maxOf(rowNorm(combinedBind, 1), rowNorm(combinedBind, 2)),
            )
            maxRaw > 1.5f || (maxCombined > 1.5f && maxRaw < 0.8f)
        }
    }

    /**
     * A rigged [MeshFace] whose per-vertex joint indices have been remapped into a compact
     * local palette (`0 until activeJointIndices.size`) containing only joints weighted by this face.
     */
    data class CompactedRiggedFace(
        val face: MeshFace,
        val activeJointIndices: IntArray,
    ) {
        val boneCount: Int get() = activeJointIndices.size
    }

    /**
     * A multi-face rigged mesh whose per-vertex joint indices across all [faces] have been
     * remapped into a single shared compact local palette (`0 until activeJointIndices.size`)
     * containing only joints actively weighted by at least one vertex in the mesh.
     */
    data class CompactedRiggedMesh(
        val faces: List<MeshFace>,
        val activeJointIndices: IntArray,
    ) {
        val boneCount: Int get() = activeJointIndices.size
    }

    /**
     * Compact the active weighted joints across all [faces] of a rigged mesh into one shared
     * contiguous `0..N-1` local palette so Filament renderables upload only actively weighted
     * bones instead of the full Bento skeleton.
     *
     * Returns `null` if [faces] is empty, any face lacks valid skinning arrays, [skinJointCount] <= 0,
     * [maxBones] <= 0, no weighted joints exist (`activeCount == 0`), or the union of weighted
     * joints exceeds [maxBones], allowing callers to fall back safely to uncompacted GPU skinning
     * or CPU skinning.
     */
    fun compactMeshJoints(
        faces: List<MeshFace>,
        skinJointCount: Int,
        maxBones: Int = 255,
    ): CompactedRiggedMesh? {
        if (faces.isEmpty() || skinJointCount <= 0 || maxBones <= 0) return null

        val oldToNew = IntArray(skinJointCount) { -1 }
        val active = IntArray(minOf(skinJointCount, maxBones))
        var activeCount = 0

        for (face in faces) {
            val joints = face.skinJoints ?: return null
            val weights = face.skinWeights ?: return null
            val n = face.vertexCount
            if (n <= 0 || joints.size < n * 4 || weights.size < n * 4) return null
            for (v in 0 until n) {
                val base = v * 4
                for (k in 0 until 4) {
                    val w = weights[base + k]
                    if (!w.isFinite() || w <= 1e-6f) continue
                    val orig = joints[base + k]
                    if (orig !in 0 until skinJointCount) continue
                    if (oldToNew[orig] < 0) {
                        if (activeCount >= maxBones) return null
                        oldToNew[orig] = activeCount
                        active[activeCount++] = orig
                    }
                }
            }
        }

        if (activeCount == 0) return null

        val remappedFaces = ArrayList<MeshFace>(faces.size)
        for (face in faces) {
            val joints = face.skinJoints!!
            val weights = face.skinWeights!!
            val n = face.vertexCount
            val remappedJoints = IntArray(joints.size)
            for (v in 0 until n) {
                val base = v * 4
                for (k in 0 until 4) {
                    val w = weights[base + k]
                    if (w.isFinite() && w > 1e-6f) {
                        val orig = joints[base + k]
                        remappedJoints[base + k] = if (orig in 0 until skinJointCount && oldToNew[orig] >= 0) {
                            oldToNew[orig]
                        } else {
                            0
                        }
                    } else {
                        remappedJoints[base + k] = 0
                    }
                }
            }
            remappedFaces += MeshFace(
                faceIndex = face.faceIndex,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                indices = face.indices,
                skinJoints = remappedJoints,
                skinWeights = weights,
            )
        }

        return CompactedRiggedMesh(
            faces = remappedFaces,
            activeJointIndices = active.copyOf(activeCount),
        )
    }

    /**
     * Compact the active weighted joints of [face] into a contiguous `0..N-1` local palette so
     * Bento meshes and `AvatarBodyMesh` parts whose whole-skeleton joint count exceeds a GPU
     * backend's uniform limit (e.g. 56 on OpenGL ES 3.0 or 24 on ES 2.0) can still run on GPU
     * skinning whenever the face itself references at most [maxBones] distinct joints.
     *
     * Returns `null` if [face] is not rigged, [maxBones] <= 0, or the face references more than
     * [maxBones] distinct weighted joints (in which case that face stays on CPU skinning).
     */
    fun compactFaceJoints(
        face: MeshFace,
        skinJointCount: Int,
        maxBones: Int,
    ): CompactedRiggedFace? {
        val joints = face.skinJoints ?: return null
        val weights = face.skinWeights ?: return null
        if (skinJointCount <= 0 || maxBones <= 0 || face.vertexCount <= 0) return null
        val n = face.vertexCount
        if (joints.size < n * 4 || weights.size < n * 4) return null

        val oldToNew = IntArray(skinJointCount) { -1 }
        val active = IntArray(minOf(skinJointCount, maxBones))
        var activeCount = 0

        for (v in 0 until n) {
            val base = v * 4
            for (k in 0 until 4) {
                val w = weights[base + k]
                if (w <= 1e-6f) continue
                val orig = joints[base + k]
                if (orig !in 0 until skinJointCount) continue
                if (oldToNew[orig] < 0) {
                    if (activeCount >= maxBones) return null
                    oldToNew[orig] = activeCount
                    active[activeCount++] = orig
                }
            }
        }

        if (activeCount == 0) {
            oldToNew[0] = 0
            active[0] = 0
            activeCount = 1
        }

        val remappedJoints = IntArray(joints.size)
        for (v in 0 until n) {
            val base = v * 4
            for (k in 0 until 4) {
                val w = weights[base + k]
                if (w > 1e-6f) {
                    val orig = joints[base + k]
                    remappedJoints[base + k] = if (orig in 0 until skinJointCount && oldToNew[orig] >= 0) {
                        oldToNew[orig]
                    } else {
                        0
                    }
                } else {
                    remappedJoints[base + k] = 0
                }
            }
        }

        val compactedFace = MeshFace(
            faceIndex = face.faceIndex,
            positions = face.positions,
            normals = face.normals,
            uvs = face.uvs,
            indices = face.indices,
            skinJoints = remappedJoints,
            skinWeights = weights,
        )
        return CompactedRiggedFace(
            face = compactedFace,
            activeJointIndices = active.copyOf(activeCount),
        )
    }

    /**
     * Flatten a joint matrix [palette] into a contiguous column-major float array (`count * 16` floats)
     * ready for Filament's `RenderableManager.setBonesAsMatrices(...)` GPU hardware skinning.
     */
    fun flattenPalette(palette: Array<FloatArray>, out: FloatArray = FloatArray(palette.size * 16)): FloatArray {
        val count = minOf(palette.size, out.size / 16)
        for (j in 0 until count) {
            palette[j].copyInto(out, destinationOffset = j * 16, startIndex = 0, endIndex = 16)
        }
        return out
    }

    /**
     * Gather only [activeJointIndices] from a full [fullPalette] into a contiguous column-major
     * float array (`activeJointIndices.size * 16` floats) for per-face compacted GPU skinning.
     */
    fun flattenCompactedPalette(
        fullPalette: Array<FloatArray>,
        activeJointIndices: IntArray,
        out: FloatArray? = null,
    ): FloatArray {
        val needed = activeJointIndices.size * 16
        val dst = if (out != null && out.size >= needed) out else FloatArray(needed)
        for (i in activeJointIndices.indices) {
            val srcIdx = activeJointIndices[i]
            if (srcIdx in fullPalette.indices) {
                fullPalette[srcIdx].copyInto(dst, destinationOffset = i * 16, startIndex = 0, endIndex = 16)
            }
        }
        return dst
    }

    /**
     * Gather only [activeJointIndices] from a flat [flatPalette] (`jointCount * 16` floats) into a
     * contiguous column-major float array (`activeJointIndices.size * 16` floats) for per-face
     * compacted GPU skinning.
     */
    fun flattenCompactedPalette(
        flatPalette: FloatArray,
        activeJointIndices: IntArray,
        out: FloatArray? = null,
    ): FloatArray {
        val needed = activeJointIndices.size * 16
        val dst = if (out != null && out.size >= needed) out else FloatArray(needed)
        val jointCount = flatPalette.size / 16
        for (i in activeJointIndices.indices) {
            val srcIdx = activeJointIndices[i]
            if (srcIdx in 0 until jointCount) {
                flatPalette.copyInto(dst, destinationOffset = i * 16, startIndex = srcIdx * 16, endIndex = srcIdx * 16 + 16)
            }
        }
        return dst
    }

    /**
     * Reusable caller-owned scratch buffers for allocation-free per-frame CPU skinning via
     * [skinFaceInto].
     */
    class CpuSkinScratch {
        var positions: FloatArray = FloatArray(0)
            private set
        var normals: FloatArray = FloatArray(0)
            private set
        var tangents: FloatArray = FloatArray(0)
            private set
        var bitangents: FloatArray = FloatArray(0)
            private set
        var normalMatrices: FloatArray = FloatArray(0)
            private set
        val fallbackMatrix: FloatArray = FloatArray(16)
        val fallbackNormalMatrix: FloatArray = FloatArray(9)
        val boundsMinMax: FloatArray = FloatArray(6)

        /** Number of normal-matrix passes computed into [normalMatrices] on this scratch instance. */
        var normalMatrixPasses: Int = 0
            internal set

        /** Number of individual 3x3 normal matrices computed into [normalMatrices] on this scratch instance. */
        var normalMatrixInversions: Int = 0
            internal set

        fun ensureVertexCapacity(vertexCount: Int) {
            val needed = vertexCount * 3
            if (positions.size < needed) {
                positions = FloatArray(needed)
                normals = FloatArray(needed)
                tangents = FloatArray(needed)
                bitangents = FloatArray(needed)
            }
        }

        fun ensureJointCapacity(jointCount: Int) {
            val needed = jointCount * 9
            if (normalMatrices.size < needed) {
                normalMatrices = FloatArray(needed)
            }
        }

        /** Release high-water-mark vertex and normal-matrix scratch arrays back to empty arrays. */
        fun clear() {
            positions = FloatArray(0)
            normals = FloatArray(0)
            tangents = FloatArray(0)
            bitangents = FloatArray(0)
            normalMatrices = FloatArray(0)
        }
    }

    /**
     * Compute the row-major 3x3 inverse-transpose normal matrix `(A^-1)^T = cof(A) / det(A)`
     * for the upper 3x3 of a column-major 4x4 matrix stored at `m[mOffset..mOffset+15]`.
     *
     * Singular, near-zero, or non-finite determinants fall back cleanly to the raw upper 3x3
     * (when finite) or zero (so vertex normalization yields unit Z) without producing `NaN`
     * or infinite components.
     */
    private fun computeNormalMatrix3x3(m: FloatArray, mOffset: Int, out: FloatArray, outOffset: Int) {
        val a00 = m[mOffset]
        val a10 = m[mOffset + 1]
        val a20 = m[mOffset + 2]
        val a01 = m[mOffset + 4]
        val a11 = m[mOffset + 5]
        val a21 = m[mOffset + 6]
        val a02 = m[mOffset + 8]
        val a12 = m[mOffset + 9]
        val a22 = m[mOffset + 10]

        val c00 = a11 * a22 - a12 * a21
        val c01 = a12 * a20 - a10 * a22
        val c02 = a10 * a21 - a11 * a20

        val c10 = a02 * a21 - a01 * a22
        val c11 = a00 * a22 - a02 * a20
        val c12 = a01 * a20 - a00 * a21

        val c20 = a01 * a12 - a02 * a11
        val c21 = a02 * a10 - a00 * a12
        val c22 = a00 * a11 - a01 * a10

        val det = a00 * c00 + a01 * c01 + a02 * c02
        if (det.isFinite() && abs(det) > 1e-12f) {
            val invDet = 1f / det
            val n00 = c00 * invDet
            val n01 = c01 * invDet
            val n02 = c02 * invDet
            val n10 = c10 * invDet
            val n11 = c11 * invDet
            val n12 = c12 * invDet
            val n20 = c20 * invDet
            val n21 = c21 * invDet
            val n22 = c22 * invDet
            if (invDet.isFinite() &&
                n00.isFinite() && n01.isFinite() && n02.isFinite() &&
                n10.isFinite() && n11.isFinite() && n12.isFinite() &&
                n20.isFinite() && n21.isFinite() && n22.isFinite()
            ) {
                out[outOffset] = n00
                out[outOffset + 1] = n01
                out[outOffset + 2] = n02
                out[outOffset + 3] = n10
                out[outOffset + 4] = n11
                out[outOffset + 5] = n12
                out[outOffset + 6] = n20
                out[outOffset + 7] = n21
                out[outOffset + 8] = n22
                return
            }
        }

        if (a00.isFinite() && a01.isFinite() && a02.isFinite() &&
            a10.isFinite() && a11.isFinite() && a12.isFinite() &&
            a20.isFinite() && a21.isFinite() && a22.isFinite()
        ) {
            out[outOffset] = a00
            out[outOffset + 1] = a01
            out[outOffset + 2] = a02
            out[outOffset + 3] = a10
            out[outOffset + 4] = a11
            out[outOffset + 5] = a12
            out[outOffset + 6] = a20
            out[outOffset + 7] = a21
            out[outOffset + 8] = a22
        } else {
            for (i in 0 until 9) out[outOffset + i] = 0f
        }
    }

    /**
     * Precompute row-major 3x3 inverse-transpose normal matrices for `0 until jointCount` joints
     * from [flatPalette] into [scratch.normalMatrices] once per pose so subsequent [skinFaceInto]
     * calls on faces sharing the same palette can pass `normalMatricesPrepared = true` and skip
     * redundant per-face 3x3 matrix inversions.
     *
     * Returns the number of joint normal matrices computed (`min(paletteJointCount, flatPalette.size / 16)`).
     */
    fun prepareNormalMatrices(
        flatPalette: FloatArray,
        scratch: CpuSkinScratch,
        paletteJointCount: Int = flatPalette.size / 16,
    ): Int {
        val jointCount = minOf(paletteJointCount.coerceAtLeast(0), flatPalette.size / 16)
        scratch.ensureJointCapacity(jointCount)
        val nrmMats = scratch.normalMatrices
        for (j in 0 until jointCount) {
            computeNormalMatrix3x3(flatPalette, j * 16, nrmMats, j * 9)
        }
        scratch.normalMatrixPasses += 1
        scratch.normalMatrixInversions += jointCount
        return jointCount
    }

    /**
     * Deform one rigged [MeshFace] into avatar-root space using a flat column-major bone palette
     * ([flatPalette], `jointCount * 16` floats) and reusable [scratch] buffers without allocating
     * per-face vertex arrays after warmup.
     *
     * When [normalMatricesPrepared] is `true` and [scratch.normalMatrices] was precomputed for the
     * active palette via [prepareNormalMatrices], per-face 3x3 normal matrix inversions are skipped.
     *
     * Returns the number of vertices written (`face.vertexCount`).
     */
    fun skinFaceInto(
        face: MeshFace,
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        flatPalette: FloatArray,
        scratch: CpuSkinScratch,
        paletteJointCount: Int = flatPalette.size / 16,
        normalMatricesPrepared: Boolean = false,
    ): Int {
        val n = face.vertexCount
        if (n <= 0) return 0
        scratch.ensureVertexCapacity(n)
        return skinFaceInto(
            face = face,
            skin = skin,
            pose = pose,
            flatPalette = flatPalette,
            outPositions = scratch.positions,
            outNormals = scratch.normals,
            scratch = scratch,
            paletteJointCount = paletteJointCount,
            normalMatricesPrepared = normalMatricesPrepared,
        )
    }

    /**
     * Deform one rigged [MeshFace] into avatar-root space using a flat column-major bone palette
     * ([flatPalette], `jointCount * 16` floats), writing deformed positions (`face.vertexCount * 3`)
     * into [outPositions] and unit inverse-transpose normals (`face.vertexCount * 3`) into
     * [outNormals].
     *
     * When [scratch] is provided, its `normalMatrices`, `fallbackMatrix`, and
     * `fallbackNormalMatrix` arrays are reused to avoid per-call allocations. Pass
     * `normalMatricesPrepared = true` after calling [prepareNormalMatrices] once per pose to reuse
     * [scratch.normalMatrices] across all faces of the same mesh.
     *
     * Returns the number of vertices written (`face.vertexCount`).
     */
    fun skinFaceInto(
        face: MeshFace,
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        flatPalette: FloatArray,
        outPositions: FloatArray,
        outNormals: FloatArray,
        scratch: CpuSkinScratch? = null,
        paletteJointCount: Int = flatPalette.size / 16,
        normalMatricesPrepared: Boolean = false,
    ): Int {
        val n = face.vertexCount
        if (n <= 0) return 0
        require(outPositions.size >= n * 3) { "outPositions too small: ${outPositions.size} < ${n * 3}" }
        require(outNormals.size >= n * 3) { "outNormals too small: ${outNormals.size} < ${n * 3}" }

        val jointCount = minOf(paletteJointCount.coerceAtLeast(0), flatPalette.size / 16)
        val nrmMats =
            if (scratch != null) {
                if (normalMatricesPrepared && scratch.normalMatrices.size >= jointCount * 9) {
                    scratch.normalMatrices
                } else {
                    val _ = prepareNormalMatrices(flatPalette, scratch, jointCount)
                    scratch.normalMatrices
                }
            } else {
                FloatArray(jointCount * 9).also { dst ->
                    for (j in 0 until jointCount) {
                        computeNormalMatrix3x3(flatPalette, j * 16, dst, j * 9)
                    }
                }
            }

        val joints = face.skinJoints
        val weights = face.skinWeights
        var fallbackReady = false
        var fallbackMat: FloatArray? = null
        var fallbackNrmMat: FloatArray? = null

        for (v in 0 until n) {
            val p3 = v * 3
            val vx = face.positions[p3]
            val vy = face.positions[p3 + 1]
            val vz = face.positions[p3 + 2]
            val nx = face.normals[p3]
            val ny = face.normals[p3 + 1]
            val nz = face.normals[p3 + 2]

            var rx = 0f
            var ry = 0f
            var rz = 0f
            var rnx = 0f
            var rny = 0f
            var rnz = 0f
            var wSum = 0f

            if (joints != null && weights != null) {
                val base = v * 4
                for (k in 0 until 4) {
                    val w = weights[base + k]
                    if (w <= 1e-6f) continue
                    val jIdx = joints[base + k]
                    if (jIdx !in 0 until jointCount) continue
                    val mBase = jIdx * 16
                    rx += w * (flatPalette[mBase] * vx + flatPalette[mBase + 4] * vy + flatPalette[mBase + 8] * vz + flatPalette[mBase + 12])
                    ry += w * (flatPalette[mBase + 1] * vx + flatPalette[mBase + 5] * vy + flatPalette[mBase + 9] * vz + flatPalette[mBase + 13])
                    rz += w * (flatPalette[mBase + 2] * vx + flatPalette[mBase + 6] * vy + flatPalette[mBase + 10] * vz + flatPalette[mBase + 14])
                    val nBase = jIdx * 9
                    rnx += w * (nrmMats[nBase] * nx + nrmMats[nBase + 1] * ny + nrmMats[nBase + 2] * nz)
                    rny += w * (nrmMats[nBase + 3] * nx + nrmMats[nBase + 4] * ny + nrmMats[nBase + 5] * nz)
                    rnz += w * (nrmMats[nBase + 6] * nx + nrmMats[nBase + 7] * ny + nrmMats[nBase + 8] * nz)
                    wSum += w
                }
            }

            if (wSum <= 1e-5f) {
                if (!fallbackReady) {
                    val fm = scratch?.fallbackMatrix ?: FloatArray(16)
                    val fnm = scratch?.fallbackNormalMatrix ?: FloatArray(9)
                    val _ = mul4(pose.matricesFlat, skin.bindShape, fm)
                    computeNormalMatrix3x3(fm, 0, fnm, 0)
                    fallbackMat = fm
                    fallbackNrmMat = fnm
                    fallbackReady = true
                }
                val m = fallbackMat!!
                val fn = fallbackNrmMat!!
                rx = m[0] * vx + m[4] * vy + m[8] * vz + m[12]
                ry = m[1] * vx + m[5] * vy + m[9] * vz + m[13]
                rz = m[2] * vx + m[6] * vy + m[10] * vz + m[14]
                rnx = fn[0] * nx + fn[1] * ny + fn[2] * nz
                rny = fn[3] * nx + fn[4] * ny + fn[5] * nz
                rnz = fn[6] * nx + fn[7] * ny + fn[8] * nz
            } else if (wSum < 0.999f || wSum > 1.001f) {
                val inv = 1f / wSum
                rx *= inv
                ry *= inv
                rz *= inv
            }

            outPositions[p3] = rx
            outPositions[p3 + 1] = ry
            outPositions[p3 + 2] = rz
            val nLen = sqrt(rnx * rnx + rny * rny + rnz * rnz)
            if (nLen.isFinite() && nLen > 1e-6f) {
                outNormals[p3] = rnx / nLen
                outNormals[p3 + 1] = rny / nLen
                outNormals[p3 + 2] = rnz / nLen
            } else {
                outNormals[p3] = 0f
                outNormals[p3 + 1] = 0f
                outNormals[p3 + 2] = 1f
            }
        }
        return n
    }

    /**
     * Deform one rigged [MeshFace] into avatar-root space using [pose] and [skin].
     * If the face is unrigged, transforms rigidly by `PelvisWorld * BindShape` when [skin] is present.
     */
    fun skinFace(face: MeshFace, skin: LlMesh.MeshSkin, pose: AvatarPose, palette: Array<FloatArray> = palette(skin, pose)): MeshFace {
        val n = face.vertexCount
        val outPos = FloatArray(n * 3)
        val outNrm = FloatArray(n * 3)
        val flatPal = flattenPalette(palette)
        val _ = skinFaceInto(face, skin, pose, flatPal, outPos, outNrm)
        return MeshFace(face.faceIndex, outPos, outNrm, face.uvs, face.indices, face.skinJoints, face.skinWeights)
    }
}
