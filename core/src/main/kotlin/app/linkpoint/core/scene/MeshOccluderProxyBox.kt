package app.linkpoint.core.scene

import kotlin.math.abs

/**
 * Conservative local-space axis-aligned bounding box inscribed strictly inside a closed,
 * solid, non-rigged [LlMesh.Decoded] asset for software Hi-Z occlusion culling.
 *
 * Coordinates are in Second Life mesh unit space (before multiplying by [SimObject.scale]).
 */
data class MeshOccluderProxyBox(
    val minX: Float,
    val minY: Float,
    val minZ: Float,
    val maxX: Float,
    val maxY: Float,
    val maxZ: Float,
    val faceCount: Int,
) {
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
    val centerZ: Float get() = (minZ + maxZ) * 0.5f
    val halfExtentX: Float get() = (maxX - minX) * 0.5f
    val halfExtentY: Float get() = (maxY - minY) * 0.5f
    val halfExtentZ: Float get() = (maxZ - minZ) * 0.5f
    val extentX: Float get() = maxX - minX
    val extentY: Float get() = maxY - minY
    val extentZ: Float get() = maxZ - minZ
}

/**
 * Computes a strictly conservative inscribed [MeshOccluderProxyBox] for closed, solid,
 * non-rigged meshes. Returns `null` for rigged, open, single-sided, hollow-interior,
 * inverted, or excessively complex meshes so false occlusion never occurs.
 */
object MeshOccluderProxyBuilder {
    private const val MIN_TRIANGLES: Int = 4
    private const val MAX_TRIANGLES: Int = 16_384
    private const val MIN_OUTER_EXTENT: Float = 1e-3f
    private const val MIN_PROXY_EXTENT: Float = 0.02f
    private const val QUANT_STEPS: Float = 10_000f
    private const val GRID_N: Int = 8
    private const val SHRINK_FRACTION: Float = 1e-3f
    private const val MIN_SHRINK_MARGIN: Float = 1e-4f
    private const val RAY_JITTER_X: Float = 1.1317e-4f
    private const val RAY_JITTER_Y: Float = 2.7183e-4f
    private const val RAY_JITTER_Z: Float = 4.1927e-4f

    private data class UndirectedEdge(val a: Long, val b: Long)

    fun buildConservativeInscribedBox(mesh: LlMesh.Decoded): MeshOccluderProxyBox? {
        if (mesh.hasSkin || mesh.skin != null) return null
        val faces = mesh.faces
        if (faces.isEmpty()) return null

        var totalTris = 0
        var bMinX = Float.POSITIVE_INFINITY
        var bMinY = Float.POSITIVE_INFINITY
        var bMinZ = Float.POSITIVE_INFINITY
        var bMaxX = Float.NEGATIVE_INFINITY
        var bMaxY = Float.NEGATIVE_INFINITY
        var bMaxZ = Float.NEGATIVE_INFINITY

        for (fi in faces.indices) {
            val face = faces[fi]
            if (face.isRigged) return null
            val triCount = face.indices.size / 3
            totalTris += triCount
            if (totalTris > MAX_TRIANGLES) return null
            val pos = face.positions
            val vCount = face.vertexCount
            for (vi in 0 until vCount) {
                val base = vi * 3
                val x = pos[base]
                val y = pos[base + 1]
                val z = pos[base + 2]
                if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
                if (x < bMinX) bMinX = x
                if (x > bMaxX) bMaxX = x
                if (y < bMinY) bMinY = y
                if (y > bMaxY) bMaxY = y
                if (z < bMinZ) bMinZ = z
                if (z > bMaxZ) bMaxZ = z
            }
        }
        if (totalTris < MIN_TRIANGLES) return null

        val extX = bMaxX - bMinX
        val extY = bMaxY - bMinY
        val extZ = bMaxZ - bMinZ
        if (extX < MIN_OUTER_EXTENT || extY < MIN_OUTER_EXTENT || extZ < MIN_OUTER_EXTENT) return null

        // Collect validated triangle coordinates and verify positive signed volume + watertight half-edges.
        val triCoords = FloatArray(totalTris * 9)
        var validTris = 0
        var signedVol6 = 0.0
        val edgeNetCount = HashMap<UndirectedEdge, Int>(totalTris * 2)
        val invExtX = QUANT_STEPS / extX
        val invExtY = QUANT_STEPS / extY
        val invExtZ = QUANT_STEPS / extZ

        for (fi in faces.indices) {
            val face = faces[fi]
            val pos = face.positions
            val idx = face.indices
            val vCount = face.vertexCount
            val triCount = idx.size / 3
            for (t in 0 until triCount) {
                val i0 = idx[t * 3]
                val i1 = idx[t * 3 + 1]
                val i2 = idx[t * 3 + 2]
                if (i0 < 0 || i0 >= vCount || i1 < 0 || i1 >= vCount || i2 < 0 || i2 >= vCount) return null

                val x0 = pos[i0 * 3]
                val y0 = pos[i0 * 3 + 1]
                val z0 = pos[i0 * 3 + 2]
                val x1 = pos[i1 * 3]
                val y1 = pos[i1 * 3 + 1]
                val z1 = pos[i1 * 3 + 2]
                val x2 = pos[i2 * 3]
                val y2 = pos[i2 * 3 + 1]
                val z2 = pos[i2 * 3 + 2]

                val q0 = quantizeVertex(x0, y0, z0, bMinX, bMinY, bMinZ, invExtX, invExtY, invExtZ)
                val q1 = quantizeVertex(x1, y1, z1, bMinX, bMinY, bMinZ, invExtX, invExtY, invExtZ)
                val q2 = quantizeVertex(x2, y2, z2, bMinX, bMinY, bMinZ, invExtX, invExtY, invExtZ)
                if (q0 == q1 || q1 == q2 || q2 == q0) continue

                recordDirectedEdge(edgeNetCount, q0, q1)
                recordDirectedEdge(edgeNetCount, q1, q2)
                recordDirectedEdge(edgeNetCount, q2, q0)

                // Signed volume relative to outer AABB min corner for numerical stability.
                val ax = (x0 - bMinX).toDouble()
                val ay = (y0 - bMinY).toDouble()
                val az = (z0 - bMinZ).toDouble()
                val bx = (x1 - bMinX).toDouble()
                val by = (y1 - bMinY).toDouble()
                val bz = (z1 - bMinZ).toDouble()
                val cx = (x2 - bMinX).toDouble()
                val cy = (y2 - bMinY).toDouble()
                val cz = (z2 - bMinZ).toDouble()
                signedVol6 += ax * (by * cz - bz * cy) + ay * (bz * cx - bx * cz) + az * (bx * cy - by * cx)

                val out = validTris * 9
                triCoords[out] = x0
                triCoords[out + 1] = y0
                triCoords[out + 2] = z0
                triCoords[out + 3] = x1
                triCoords[out + 4] = y1
                triCoords[out + 5] = z1
                triCoords[out + 6] = x2
                triCoords[out + 7] = y2
                triCoords[out + 8] = z2
                validTris++
            }
        }

        if (validTris < MIN_TRIANGLES || !signedVol6.isFinite() || signedVol6 <= 1e-6) return null
        if (edgeNetCount.isNotEmpty()) return null

        // Classify an 8x8x8 grid of cell centers using +X ray-crossing parity.
        val inside = BooleanArray(GRID_N * GRID_N * GRID_N)
        val dx = extX / GRID_N
        val dy = extY / GRID_N
        val dz = extZ / GRID_N
        val hits = FloatArray(validTris)

        for (iz in 0 until GRID_N) {
            val rz = bMinZ + (iz + 0.5f) * dz + RAY_JITTER_Z * dz
            for (iy in 0 until GRID_N) {
                val ry = bMinY + (iy + 0.5f) * dy + RAY_JITTER_Y * dy
                val hitCount = collectRayHitsAlongX(triCoords, validTris, ry, rz, hits)
                if (hitCount < 2) continue
                java.util.Arrays.sort(hits, 0, hitCount)
                var hIdx = 0
                for (ix in 0 until GRID_N) {
                    val cx = bMinX + (ix + 0.5f) * dx
                    while (hIdx < hitCount && hits[hIdx] < cx) {
                        hIdx++
                    }
                    if ((hIdx and 1) == 1) {
                        inside[ix + iy * GRID_N + iz * GRID_N * GRID_N] = true
                    }
                }
            }
        }

        // Find the maximum-volume all-inside axis-aligned sub-box in the 8x8x8 grid.
        var bestVol = 0
        var bestX0 = 0
        var bestX1 = -1
        var bestY0 = 0
        var bestY1 = -1
        var bestZ0 = 0
        var bestZ1 = -1
        val colOk = BooleanArray(GRID_N)

        for (z0 in 0 until GRID_N) {
            for (z1 in z0 until GRID_N) {
                for (y0 in 0 until GRID_N) {
                    for (y1 in y0 until GRID_N) {
                        val yzArea = (y1 - y0 + 1) * (z1 - z0 + 1)
                        if (yzArea * GRID_N <= bestVol) continue
                        for (x in 0 until GRID_N) {
                            var ok = true
                            loopZ@ for (z in z0..z1) {
                                val zOff = z * GRID_N * GRID_N
                                for (y in y0..y1) {
                                    if (!inside[x + y * GRID_N + zOff]) {
                                        ok = false
                                        break@loopZ
                                    }
                                }
                            }
                            colOk[x] = ok
                        }
                        var runStart = -1
                        for (x in 0..GRID_N) {
                            if (x < GRID_N && colOk[x]) {
                                if (runStart < 0) runStart = x
                            } else if (runStart >= 0) {
                                val runLen = x - runStart
                                val vol = runLen * yzArea
                                if (vol > bestVol) {
                                    bestVol = vol
                                    bestX0 = runStart
                                    bestX1 = x - 1
                                    bestY0 = y0
                                    bestY1 = y1
                                    bestZ0 = z0
                                    bestZ1 = z1
                                }
                                runStart = -1
                            }
                        }
                    }
                }
            }
        }
        if (bestVol == 0) return null

        val marginX = maxOf(extX * SHRINK_FRACTION, MIN_SHRINK_MARGIN)
        val marginY = maxOf(extY * SHRINK_FRACTION, MIN_SHRINK_MARGIN)
        val marginZ = maxOf(extZ * SHRINK_FRACTION, MIN_SHRINK_MARGIN)
        val minX = bMinX + bestX0 * dx + marginX
        val maxX = bMinX + (bestX1 + 1) * dx - marginX
        val minY = bMinY + bestY0 * dy + marginY
        val maxY = bMinY + (bestY1 + 1) * dy - marginY
        val minZ = bMinZ + bestZ0 * dz + marginZ
        val maxZ = bMinZ + (bestZ1 + 1) * dz - marginZ

        if ((maxX - minX) < MIN_PROXY_EXTENT ||
            (maxY - minY) < MIN_PROXY_EXTENT ||
            (maxZ - minZ) < MIN_PROXY_EXTENT
        ) {
            return null
        }

        // Strictly conservative verification: zero mesh triangles may intersect the shrunk box interior,
        // and the box center must be strictly inside the closed mesh along all 3 cardinal axes.
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = (maxX - minX) * 0.5f
        val hy = (maxY - minY) * 0.5f
        val hz = (maxZ - minZ) * 0.5f

        for (t in 0 until validTris) {
            if (triangleIntersectsAabb(triCoords, t * 9, cx, cy, cz, hx, hy, hz)) {
                return null
            }
        }

        if (!isPointStrictlyInsideAllAxes(triCoords, validTris, cx, cy, cz, dx, dy, dz)) {
            return null
        }

        return MeshOccluderProxyBox(
            minX = minX,
            minY = minY,
            minZ = minZ,
            maxX = maxX,
            maxY = maxY,
            maxZ = maxZ,
            faceCount = LlMesh.faceSlotCount(faces),
        )
    }

    private fun quantizeVertex(
        x: Float,
        y: Float,
        z: Float,
        minX: Float,
        minY: Float,
        minZ: Float,
        invExtX: Float,
        invExtY: Float,
        invExtZ: Float,
    ): Long {
        val qx = ((x - minX) * invExtX + 0.5f).toInt().coerceIn(0, QUANT_STEPS.toInt())
        val qy = ((y - minY) * invExtY + 0.5f).toInt().coerceIn(0, QUANT_STEPS.toInt())
        val qz = ((z - minZ) * invExtZ + 0.5f).toInt().coerceIn(0, QUANT_STEPS.toInt())
        return (qx.toLong() shl 32) or (qy.toLong() shl 16) or qz.toLong()
    }

    private fun recordDirectedEdge(map: HashMap<UndirectedEdge, Int>, u: Long, v: Long) {
        val key = if (u < v) UndirectedEdge(u, v) else UndirectedEdge(v, u)
        val delta = if (u < v) 1 else -1
        val next = (map[key] ?: 0) + delta
        if (next == 0) {
            val _ = map.remove(key)
        } else {
            map[key] = next
        }
    }

    private fun collectRayHitsAlongX(
        triCoords: FloatArray,
        triCount: Int,
        ry: Float,
        rz: Float,
        outHits: FloatArray,
    ): Int {
        var count = 0
        for (t in 0 until triCount) {
            val o = t * 9
            val hit = intersectRayAxis(
                p0 = triCoords[o],
                u0 = triCoords[o + 1],
                v0 = triCoords[o + 2],
                p1 = triCoords[o + 3],
                u1 = triCoords[o + 4],
                v1 = triCoords[o + 5],
                p2 = triCoords[o + 6],
                u2 = triCoords[o + 7],
                v2 = triCoords[o + 8],
                ru = ry,
                rv = rz,
            )
            if (hit.isFinite()) {
                outHits[count++] = hit
            }
        }
        return count
    }

    private fun isPointStrictlyInsideAllAxes(
        triCoords: FloatArray,
        triCount: Int,
        cx: Float,
        cy: Float,
        cz: Float,
        dx: Float,
        dy: Float,
        dz: Float,
    ): Boolean {
        val jx = RAY_JITTER_X * dx
        val jy = RAY_JITTER_Y * dy
        val jz = RAY_JITTER_Z * dz
        var hitsX = 0
        var hitsY = 0
        var hitsZ = 0
        for (t in 0 until triCount) {
            val o = t * 9
            val x0 = triCoords[o]
            val y0 = triCoords[o + 1]
            val z0 = triCoords[o + 2]
            val x1 = triCoords[o + 3]
            val y1 = triCoords[o + 4]
            val z1 = triCoords[o + 5]
            val x2 = triCoords[o + 6]
            val y2 = triCoords[o + 7]
            val z2 = triCoords[o + 8]

            val hx = intersectRayAxis(x0, y0, z0, x1, y1, z1, x2, y2, z2, cy + jy, cz + jz)
            if (hx.isFinite() && hx > cx) hitsX++
            val hy = intersectRayAxis(y0, z0, x0, y1, z1, x1, y2, z2, x2, cz + jz, cx + jx)
            if (hy.isFinite() && hy > cy) hitsY++
            val hz = intersectRayAxis(z0, x0, y0, z1, x1, y1, z2, x2, y2, cx + jx, cy + jy)
            if (hz.isFinite() && hz > cz) hitsZ++
        }
        return (hitsX and 1) == 1 && (hitsY and 1) == 1 && (hitsZ and 1) == 1
    }

    /**
     * Intersects a ray parallel to the primary axis (at `(ru, rv)` in the orthogonal 2D plane)
     * with triangle `(p0,u0,v0)-(p1,u1,v1)-(p2,u2,v2)`. Returns the primary coordinate or `Float.NaN`.
     */
    private fun intersectRayAxis(
        p0: Float,
        u0: Float,
        v0: Float,
        p1: Float,
        u1: Float,
        v1: Float,
        p2: Float,
        u2: Float,
        v2: Float,
        ru: Float,
        rv: Float,
    ): Float {
        val eu1 = u1 - u0
        val ev1 = v1 - v0
        val eu2 = u2 - u0
        val ev2 = v2 - v0
        val det = eu1 * ev2 - ev1 * eu2
        if (abs(det) < 1e-12f) return Float.NaN
        val invDet = 1.0f / det
        val tu = ru - u0
        val tv = rv - v0
        val b1 = (tu * ev2 - tv * eu2) * invDet
        if (b1 < 0f || b1 > 1f) return Float.NaN
        val b2 = (eu1 * tv - ev1 * tu) * invDet
        if (b2 < 0f || b1 + b2 > 1f) return Float.NaN
        return p0 + b1 * (p1 - p0) + b2 * (p2 - p0)
    }

    /**
     * Exact Separating Axis Theorem (Akenine-Möller) test for triangle-AABB overlap.
     */
    private fun triangleIntersectsAabb(
        triCoords: FloatArray,
        offset: Int,
        cx: Float,
        cy: Float,
        cz: Float,
        hx: Float,
        hy: Float,
        hz: Float,
    ): Boolean {
        val v0x = triCoords[offset] - cx
        val v0y = triCoords[offset + 1] - cy
        val v0z = triCoords[offset + 2] - cz
        val v1x = triCoords[offset + 3] - cx
        val v1y = triCoords[offset + 4] - cy
        val v1z = triCoords[offset + 5] - cz
        val v2x = triCoords[offset + 6] - cx
        val v2y = triCoords[offset + 7] - cy
        val v2z = triCoords[offset + 8] - cz

        // 1. AABB axes (X, Y, Z)
        if (minOf(v0x, minOf(v1x, v2x)) > hx || maxOf(v0x, maxOf(v1x, v2x)) < -hx) return false
        if (minOf(v0y, minOf(v1y, v2y)) > hy || maxOf(v0y, maxOf(v1y, v2y)) < -hy) return false
        if (minOf(v0z, minOf(v1z, v2z)) > hz || maxOf(v0z, maxOf(v1z, v2z)) < -hz) return false

        val e0x = v1x - v0x
        val e0y = v1y - v0y
        val e0z = v1z - v0z
        val e1x = v2x - v1x
        val e1y = v2y - v1y
        val e1z = v2z - v1z
        val e2x = v0x - v2x
        val e2y = v0y - v2y
        val e2z = v0z - v2z

        // 2. Triangle plane normal
        val nx = e0y * e1z - e0z * e1y
        val ny = e0z * e1x - e0x * e1z
        val nz = e0x * e1y - e0y * e1x
        val planeR = hx * abs(nx) + hy * abs(ny) + hz * abs(nz)
        val planeD = nx * v0x + ny * v0y + nz * v0z
        if (abs(planeD) > planeR) return false

        // 3. 9 cross-product axes (edge x cardinal axis)
        if (!testEdgeCrossAxes(e0x, e0y, e0z, v0x, v0y, v0z, v1x, v1y, v1z, v2x, v2y, v2z, hx, hy, hz)) return false
        if (!testEdgeCrossAxes(e1x, e1y, e1z, v0x, v0y, v0z, v1x, v1y, v1z, v2x, v2y, v2z, hx, hy, hz)) return false
        if (!testEdgeCrossAxes(e2x, e2y, e2z, v0x, v0y, v0z, v1x, v1y, v1z, v2x, v2y, v2z, hx, hy, hz)) return false
        return true
    }

    private fun testEdgeCrossAxes(
        ex: Float,
        ey: Float,
        ez: Float,
        v0x: Float,
        v0y: Float,
        v0z: Float,
        v1x: Float,
        v1y: Float,
        v1z: Float,
        v2x: Float,
        v2y: Float,
        v2z: Float,
        hx: Float,
        hy: Float,
        hz: Float,
    ): Boolean {
        val fex = abs(ex)
        val fey = abs(ey)
        val fez = abs(ez)

        // Axis (0, -ez, ey)
        run {
            val p0 = -ez * v0y + ey * v0z
            val p1 = -ez * v1y + ey * v1z
            val p2 = -ez * v2y + ey * v2z
            val rad = fez * hy + fey * hz
            if (minOf(p0, minOf(p1, p2)) > rad || maxOf(p0, maxOf(p1, p2)) < -rad) return false
        }
        // Axis (ez, 0, -ex)
        run {
            val p0 = ez * v0x - ex * v0z
            val p1 = ez * v1x - ex * v1z
            val p2 = ez * v2x - ex * v2z
            val rad = fez * hx + fex * hz
            if (minOf(p0, minOf(p1, p2)) > rad || maxOf(p0, maxOf(p1, p2)) < -rad) return false
        }
        // Axis (-ey, ex, 0)
        run {
            val p0 = -ey * v0x + ex * v0y
            val p1 = -ey * v1x + ex * v1y
            val p2 = -ey * v2x + ex * v2y
            val rad = fey * hx + fex * hy
            if (minOf(p0, minOf(p1, p2)) > rad || maxOf(p0, maxOf(p1, p2)) < -rad) return false
        }
        return true
    }
}
