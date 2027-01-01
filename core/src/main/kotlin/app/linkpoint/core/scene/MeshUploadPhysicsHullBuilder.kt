package app.linkpoint.core.scene

import app.linkpoint.core.llsd.LlsdBinary
import kotlin.math.max
import kotlin.math.min

/**
 * Physics convex-hull and multi-hull decomposition helpers extracted from [MeshUploadEncoder].
 */
internal object MeshUploadPhysicsHullBuilder {
    /**
     * Collect extremal convex-hull vertices along 26 cardinal/diagonal directions (plus AABB corners
     * if needed) along with bounding-box metadata for both LLMesh `physics_convex` encoding and
     * COLLADA physics export.
     */
    internal fun computePhysicsConvexHull(submeshes: List<MeshUploadEncoder.SubmeshInput>): MeshUploadEncoder.PhysicsConvexHull {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        val allVerts = ArrayList<FloatArray>()
        for (sm in submeshes) {
            val count = sm.positions.size / 3
            for (i in 0 until count) {
                val x = sm.positions[i * 3]
                val y = sm.positions[i * 3 + 1]
                val z = sm.positions[i * 3 + 2]
                if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
                allVerts += floatArrayOf(x, y, z)
            }
        }
        if (allVerts.isEmpty()) {
            minX = 0f
            minY = 0f
            minZ = 0f
            maxX = 1e-4f
            maxY = 1e-4f
            maxZ = 1e-4f
        }
        val sizeX = (maxX - minX).coerceAtLeast(1e-4f)
        val sizeY = (maxY - minY).coerceAtLeast(1e-4f)
        val sizeZ = (maxZ - minZ).coerceAtLeast(1e-4f)
        if (maxX - minX < 1e-6f) maxX = minX + 1e-4f
        if (maxY - minY < 1e-6f) maxY = minY + 1e-4f
        if (maxZ - minZ < 1e-6f) maxZ = minZ + 1e-4f

        // Collect unique extremal hull vertices along 26 unit directions (all combinations of -1, 0, +1).
        val hullSet = LinkedHashMap<String, FloatArray>()
        for (dx in -1..1) {
            for (dy in -1..1) {
                for (dz in -1..1) {
                    if (dx == 0 && dy == 0 && dz == 0) continue
                    var bestDot = Float.NEGATIVE_INFINITY
                    var best: FloatArray? = null
                    for (v in allVerts) {
                        val dot = v[0] * dx + v[1] * dy + v[2] * dz
                        if (dot > bestDot) {
                            bestDot = dot
                            best = v
                        }
                    }
                    if (best != null) {
                        val qx = MeshUploadEncoder.quantize(best[0], minX, maxX)
                        val qy = MeshUploadEncoder.quantize(best[1], minY, maxY)
                        val qz = MeshUploadEncoder.quantize(best[2], minZ, maxZ)
                        val _ = hullSet.putIfAbsent("$qx:$qy:$qz", best)
                    }
                }
            }
        }

        // Ensure at least 4 hull vertices (pad with AABB corners for tiny/flat meshes).
        if (hullSet.size < 4) {
            val corners = listOf(
                floatArrayOf(minX, minY, minZ),
                floatArrayOf(maxX, minY, minZ),
                floatArrayOf(minX, maxY, minZ),
                floatArrayOf(minX, minY, maxZ),
            )
            for (c in corners) {
                val qx = MeshUploadEncoder.quantize(c[0], minX, maxX)
                val qy = MeshUploadEncoder.quantize(c[1], minY, maxY)
                val qz = MeshUploadEncoder.quantize(c[2], minZ, maxZ)
                val _ = hullSet.putIfAbsent("$qx:$qy:$qz", c)
            }
        }

        return MeshUploadEncoder.PhysicsConvexHull(
            vertices = hullSet.values.toList(),
            min = floatArrayOf(minX, minY, minZ),
            max = floatArrayOf(maxX, maxY, maxZ),
            boundsSize = floatArrayOf(sizeX, sizeY, sizeZ),
        )
    }

    internal data class PhysicsConvexBlockResult(
        val blockBytes: ByteArray,
        val vertexCount: Int,
        val hullCount: Int,
        val boundsSize: FloatArray,
    )

    /**
     * Build a 3D convex-hull `physics_convex` block (`Min`, `Max`, quantized `BoundingVerts`, and
     * optional `HullList` + `Positions` for [MeshPhysicsDecompositionMode.MULTI_HULL]).
     */
    internal fun buildPhysicsConvexBlock(
        submeshes: List<MeshUploadEncoder.SubmeshInput>,
        decompositionMode: MeshPhysicsDecompositionMode,
    ): PhysicsConvexBlockResult {
        val hull = computePhysicsConvexHull(submeshes)
        val minX = hull.min[0]
        val minY = hull.min[1]
        val minZ = hull.min[2]
        val maxX = hull.max[0]
        val maxY = hull.max[1]
        val maxZ = hull.max[2]

        val boundingVerts = when (decompositionMode) {
            MeshPhysicsDecompositionMode.BOUNDING_BOX -> listOf(
                floatArrayOf(minX, minY, minZ),
                floatArrayOf(maxX, minY, minZ),
                floatArrayOf(minX, maxY, minZ),
                floatArrayOf(maxX, maxY, minZ),
                floatArrayOf(minX, minY, maxZ),
                floatArrayOf(maxX, minY, maxZ),
                floatArrayOf(minX, maxY, maxZ),
                floatArrayOf(maxX, maxY, maxZ),
            )

            MeshPhysicsDecompositionMode.SINGLE_HULL,
            MeshPhysicsDecompositionMode.MULTI_HULL,
            -> hull.vertices
        }

        val boundingVertBytes = ByteArray(boundingVerts.size * 6)
        for ((i, v) in boundingVerts.withIndex()) {
            MeshUploadEncoder.putU16(boundingVertBytes, i * 6, MeshUploadEncoder.quantize(v[0], minX, maxX))
            MeshUploadEncoder.putU16(boundingVertBytes, i * 6 + 2, MeshUploadEncoder.quantize(v[1], minY, maxY))
            MeshUploadEncoder.putU16(boundingVertBytes, i * 6 + 4, MeshUploadEncoder.quantize(v[2], minZ, maxZ))
        }

        val physMap = linkedMapOf<String, Any?>(
            "Min" to listOf(minX.toDouble(), minY.toDouble(), minZ.toDouble()),
            "Max" to listOf(maxX.toDouble(), maxY.toDouble(), maxZ.toDouble()),
            "BoundingVerts" to boundingVertBytes,
        )

        var totalVerts = boundingVerts.size
        var hullCount = 1
        if (decompositionMode == MeshPhysicsDecompositionMode.MULTI_HULL) {
            val subHulls = computeMultiHullDecomposition(submeshes, hull)
            if (subHulls.isNotEmpty()) {
                val hullListBytes = ByteArray(subHulls.size)
                val totalSubHullVerts = subHulls.sumOf { it.size }
                val positionsBytes = ByteArray(totalSubHullVerts * 6)
                var posCursor = 0
                for ((hIdx, verts) in subHulls.withIndex()) {
                    val clampedCount = verts.size.coerceAtMost(255)
                    hullListBytes[hIdx] = clampedCount.toByte()
                    for (i in 0 until clampedCount) {
                        val v = verts[i]
                        MeshUploadEncoder.putU16(positionsBytes, posCursor * 6, MeshUploadEncoder.quantize(v[0], minX, maxX))
                        MeshUploadEncoder.putU16(positionsBytes, posCursor * 6 + 2, MeshUploadEncoder.quantize(v[1], minY, maxY))
                        MeshUploadEncoder.putU16(positionsBytes, posCursor * 6 + 4, MeshUploadEncoder.quantize(v[2], minZ, maxZ))
                        posCursor++
                    }
                }
                physMap["HullList"] = hullListBytes
                physMap["Positions"] = positionsBytes.copyOf(posCursor * 6)
                totalVerts = posCursor
                hullCount = subHulls.size
            }
        }

        val compressed = MeshUploadEncoder.deflate(LlsdBinary.encode(physMap))
        return PhysicsConvexBlockResult(
            blockBytes = compressed,
            vertexCount = totalVerts,
            hullCount = hullCount,
            boundsSize = hull.boundsSize,
        )
    }

    private fun computeMultiHullDecomposition(
        submeshes: List<MeshUploadEncoder.SubmeshInput>,
        overallHull: MeshUploadEncoder.PhysicsConvexHull,
    ): List<List<FloatArray>> {
        if (submeshes.size > 1) {
            return submeshes.map { sm -> computePhysicsConvexHull(listOf(sm)).vertices }
        }
        val only = submeshes.firstOrNull() ?: return listOf(overallHull.vertices)
        val vertCount = only.positions.size / 3
        if (vertCount < 6) {
            return listOf(overallHull.vertices)
        }
        val spanX = overallHull.max[0] - overallHull.min[0]
        val spanY = overallHull.max[1] - overallHull.min[1]
        val spanZ = overallHull.max[2] - overallHull.min[2]
        val splitAxis = when {
            spanX >= spanY && spanX >= spanZ -> 0
            spanY >= spanZ -> 1
            else -> 2
        }
        val mid = (overallHull.min[splitAxis] + overallHull.max[splitAxis]) * 0.5f
        val leftVerts = ArrayList<Float>()
        val rightVerts = ArrayList<Float>()
        for (i in 0 until vertCount) {
            val x = only.positions[i * 3]
            val y = only.positions[i * 3 + 1]
            val z = only.positions[i * 3 + 2]
            val coord = when (splitAxis) {
                0 -> x
                1 -> y
                else -> z
            }
            val target = if (coord <= mid) leftVerts else rightVerts
            target += x
            target += y
            target += z
        }
        if (leftVerts.size < 9 || rightVerts.size < 9) {
            return listOf(overallHull.vertices)
        }
        val leftSub = MeshUploadEncoder.SubmeshInput("hull_a", leftVerts.toFloatArray(), FloatArray(0), FloatArray(0), intArrayOf(0, 1, 2))
        val rightSub = MeshUploadEncoder.SubmeshInput("hull_b", rightVerts.toFloatArray(), FloatArray(0), FloatArray(0), intArrayOf(0, 1, 2))
        return listOf(
            computePhysicsConvexHull(listOf(leftSub)).vertices,
            computePhysicsConvexHull(listOf(rightSub)).vertices,
        )
    }
}
