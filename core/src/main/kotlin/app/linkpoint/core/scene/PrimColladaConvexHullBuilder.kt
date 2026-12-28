package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3D convex hull triangulation helpers for [PrimToColladaExporter] physics COLLADA
 * exports. Extracted into a same-package helper to keep `PrimToColladaExporter.kt` under its
 * file-size ratchet budget.
 */
internal object PrimColladaConvexHullBuilder {

    private data class HullTri(val a: Int, val b: Int, val c: Int, val nx: Float, val ny: Float, val nz: Float)

    fun buildPhysicsHullPrimMesh(sourceMesh: PrimMesh, primName: String): PrimMesh {
        val submeshes = sourceMesh.faces.mapIndexed { idx, face ->
            MeshUploadEncoder.SubmeshInput(
                name = "${primName}_$idx",
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                indices = face.indices,
            )
        }
        val hull = MeshUploadEncoder.computePhysicsConvexHull(submeshes)
        val pts = deduplicatePoints(hull.vertices)
        val triFace = triangulateConvexHull(pts) ?: buildBoxHullFace(hull.min, hull.max)
        return PrimMesh(listOf(triFace))
    }

    private fun deduplicatePoints(raw: List<FloatArray>, eps: Float = 1e-4f): List<FloatArray> {
        val out = ArrayList<FloatArray>(raw.size)
        val epsSq = eps * eps
        for (p in raw) {
            if (!p[0].isFinite() || !p[1].isFinite() || !p[2].isFinite()) continue
            val dup = out.any { q ->
                val dx = p[0] - q[0]
                val dy = p[1] - q[1]
                val dz = p[2] - q[2]
                dx * dx + dy * dy + dz * dz <= epsSq
            }
            if (!dup) out += p
        }
        return out
    }

    /**
     * Pure-Kotlin incremental 3D convex hull triangulation over the <=26 extremal points returned
     * by [MeshUploadEncoder.computePhysicsConvexHull]. Returns null if the point set is coplanar
     * or degenerate, triggering the AABB box fallback.
     */
    private fun triangulateConvexHull(pts: List<FloatArray>): MeshFace? {
        if (pts.size < 4) return null

        // 1. Pick p0 (min X) and p1 (farthest from p0).
        var i0 = 0
        for (i in 1 until pts.size) {
            if (pts[i][0] < pts[i0][0]) i0 = i
        }
        var i1 = -1
        var bestDistSq = 0f
        for (i in pts.indices) {
            if (i == i0) continue
            val d2 = distSq(pts[i0], pts[i])
            if (d2 > bestDistSq) {
                bestDistSq = d2
                i1 = i
            }
        }
        if (i1 < 0 || bestDistSq < 1e-10f) return null

        // 2. Pick p2 maximizing area with (p0, p1).
        var i2 = -1
        var bestAreaSq = 0f
        val e01x = pts[i1][0] - pts[i0][0]
        val e01y = pts[i1][1] - pts[i0][1]
        val e01z = pts[i1][2] - pts[i0][2]
        for (i in pts.indices) {
            if (i == i0 || i == i1) continue
            val ex = pts[i][0] - pts[i0][0]
            val ey = pts[i][1] - pts[i0][1]
            val ez = pts[i][2] - pts[i0][2]
            val cx = e01y * ez - e01z * ey
            val cy = e01z * ex - e01x * ez
            val cz = e01x * ey - e01y * ex
            val areaSq = cx * cx + cy * cy + cz * cz
            if (areaSq > bestAreaSq) {
                bestAreaSq = areaSq
                i2 = i
            }
        }
        if (i2 < 0 || bestAreaSq < 1e-10f) return null

        // 3. Pick p3 maximizing distance to plane (p0, p1, p2).
        val p0 = pts[i0]
        val p1 = pts[i1]
        val p2 = pts[i2]
        val baseN = crossUnit(p0, p1, p2) ?: return null
        var i3 = -1
        var bestPlaneDist = 0f
        for (i in pts.indices) {
            if (i == i0 || i == i1 || i == i2) continue
            val d = abs(
                (pts[i][0] - p0[0]) * baseN[0] +
                    (pts[i][1] - p0[1]) * baseN[1] +
                    (pts[i][2] - p0[2]) * baseN[2],
            )
            if (d > bestPlaneDist) {
                bestPlaneDist = d
                i3 = i
            }
        }
        if (i3 < 0 || bestPlaneDist < 1e-5f) return null

        val p3 = pts[i3]
        val centroid = floatArrayOf(
            (p0[0] + p1[0] + p2[0] + p3[0]) * 0.25f,
            (p0[1] + p1[1] + p2[1] + p3[1]) * 0.25f,
            (p0[2] + p1[2] + p2[2] + p3[2]) * 0.25f,
        )

        val faces = ArrayList<HullTri>()
        fun addOriented(a: Int, b: Int, c: Int) {
            val n = crossUnit(pts[a], pts[b], pts[c]) ?: return
            val dot = (pts[a][0] - centroid[0]) * n[0] +
                (pts[a][1] - centroid[1]) * n[1] +
                (pts[a][2] - centroid[2]) * n[2]
            if (dot >= 0f) {
                faces += HullTri(a, b, c, n[0], n[1], n[2])
            } else {
                faces += HullTri(a, c, b, -n[0], -n[1], -n[2])
            }
        }
        addOriented(i0, i1, i2)
        addOriented(i0, i1, i3)
        addOriented(i1, i2, i3)
        addOriented(i2, i0, i3)
        if (faces.size < 4) return null

        // 4. Incrementally add remaining points.
        for (idx in pts.indices) {
            if (idx == i0 || idx == i1 || idx == i2 || idx == i3) continue
            val p = pts[idx]
            val visible = ArrayList<HullTri>()
            for (f in faces) {
                val va = pts[f.a]
                val dist = (p[0] - va[0]) * f.nx + (p[1] - va[1]) * f.ny + (p[2] - va[2]) * f.nz
                if (dist > 1e-5f) {
                    visible += f
                }
            }
            if (visible.isEmpty()) continue

            val directedEdges = HashSet<Long>(visible.size * 3)
            for (f in visible) {
                val _ = directedEdges.add(edgeKey(f.a, f.b))
                val _ = directedEdges.add(edgeKey(f.b, f.c))
                val _ = directedEdges.add(edgeKey(f.c, f.a))
            }
            val horizon = ArrayList<Pair<Int, Int>>()
            for (f in visible) {
                if (edgeKey(f.b, f.a) !in directedEdges) horizon += f.a to f.b
                if (edgeKey(f.c, f.b) !in directedEdges) horizon += f.b to f.c
                if (edgeKey(f.a, f.c) !in directedEdges) horizon += f.c to f.a
            }
            val _ = faces.removeAll(visible.toSet())
            for ((u, v) in horizon) {
                addOriented(u, v, idx)
            }
        }

        if (faces.size < 4) return null

        // Emit flat-shaded outward-facing triangles so every vertex normal matches its face normal.
        val vertCount = faces.size * 3
        val pos = FloatArray(vertCount * 3)
        val norm = FloatArray(vertCount * 3)
        val uvs = FloatArray(vertCount * 2)
        val indices = IntArray(vertCount) { it }
        for ((fIdx, f) in faces.withIndex()) {
            val baseV = fIdx * 3
            val corners = intArrayOf(f.a, f.b, f.c)
            for (k in 0..2) {
                val vi = baseV + k
                val pt = pts[corners[k]]
                pos[vi * 3] = pt[0]
                pos[vi * 3 + 1] = pt[1]
                pos[vi * 3 + 2] = pt[2]
                norm[vi * 3] = f.nx
                norm[vi * 3 + 1] = f.ny
                norm[vi * 3 + 2] = f.nz
                uvs[vi * 2] = if (k == 1) 1f else 0f
                uvs[vi * 2 + 1] = if (k == 2) 1f else 0f
            }
        }
        return MeshFace(
            faceIndex = 0,
            positions = pos,
            normals = norm,
            uvs = uvs,
            indices = indices,
        )
    }

    private fun buildBoxHullFace(min: FloatArray, max: FloatArray): MeshFace {
        val x0 = min[0]
        val y0 = min[1]
        val z0 = min[2]
        val x1 = max(max[0], x0 + 1e-4f)
        val y1 = max(max[1], y0 + 1e-4f)
        val z1 = max(max[2], z0 + 1e-4f)
        val corners = arrayOf(
            floatArrayOf(x0, y0, z0),
            floatArrayOf(x1, y0, z0),
            floatArrayOf(x1, y1, z0),
            floatArrayOf(x0, y1, z0),
            floatArrayOf(x0, y0, z1),
            floatArrayOf(x1, y0, z1),
            floatArrayOf(x1, y1, z1),
            floatArrayOf(x0, y1, z1),
        )
        // 6 outward-facing quads (12 triangles), right-handed CCW.
        val quads = arrayOf(
            intArrayOf(4, 5, 6, 7), // +Z
            intArrayOf(0, 3, 2, 1), // -Z
            intArrayOf(1, 2, 6, 5), // +X
            intArrayOf(0, 4, 7, 3), // -X
            intArrayOf(3, 7, 6, 2), // +Y
            intArrayOf(0, 1, 5, 4), // -Y
        )
        val pos = FloatArray(12 * 3 * 3)
        val norm = FloatArray(12 * 3 * 3)
        val uvs = FloatArray(12 * 3 * 2)
        val indices = IntArray(12 * 3) { it }
        var vi = 0
        for (q in quads) {
            val n = crossUnit(corners[q[0]], corners[q[1]], corners[q[2]]) ?: floatArrayOf(0f, 0f, 1f)
            val tris = arrayOf(intArrayOf(q[0], q[1], q[2]), intArrayOf(q[0], q[2], q[3]))
            for (tri in tris) {
                for (k in 0..2) {
                    val p = corners[tri[k]]
                    pos[vi * 3] = p[0]
                    pos[vi * 3 + 1] = p[1]
                    pos[vi * 3 + 2] = p[2]
                    norm[vi * 3] = n[0]
                    norm[vi * 3 + 1] = n[1]
                    norm[vi * 3 + 2] = n[2]
                    uvs[vi * 2] = if (k == 1) 1f else 0f
                    uvs[vi * 2 + 1] = if (k == 2) 1f else 0f
                    vi++
                }
            }
        }
        return MeshFace(0, pos, norm, uvs, indices)
    }

    private fun edgeKey(u: Int, v: Int): Long = (u.toLong() shl 32) or (v.toLong() and 0xFFFFFFFFL)

    private fun distSq(a: FloatArray, b: FloatArray): Float {
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val dz = b[2] - a[2]
        return dx * dx + dy * dy + dz * dz
    }

    private fun crossUnit(a: FloatArray, b: FloatArray, c: FloatArray): FloatArray? {
        val ux = b[0] - a[0]
        val uy = b[1] - a[1]
        val uz = b[2] - a[2]
        val vx = c[0] - a[0]
        val vy = c[1] - a[1]
        val vz = c[2] - a[2]
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-8f || !len.isFinite()) return null
        return floatArrayOf(nx / len, ny / len, nz / len)
    }
}
