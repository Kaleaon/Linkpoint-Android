package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.MeshFace
import kotlin.math.pow

/**
 * Pure-Kotlin post-transform vertex-cache (Forsyth) triangle reorderer and linear vertex-fetch
 * locality remapper.
 *
 * Uses flat primitive arrays and precomputed lookup tables so off-thread mesh packing stays
 * allocation-bounded and linear in triangle count while preserving exact triangle winding,
 * vertex attributes, skin weights, and vertex count.
 */
object VertexCacheOptimizer {
    internal const val CACHE_SIZE = 32
    private const val CACHE_DECAY_POWER = 1.5f
    private const val LAST_TRI_SCORE = 0.75f
    private const val VALENCE_BOOST_SCALE = 2.0f
    private const val VALENCE_BOOST_POWER = 0.5f
    private const val VALENCE_LUT_SIZE = 32
    private const val FALLBACK_SCAN_WINDOW = 64

    private val CACHE_SCORE_LUT: FloatArray = FloatArray(CACHE_SIZE) { pos ->
        if (pos < 3) {
            LAST_TRI_SCORE
        } else {
            val scale = 1.0f / (CACHE_SIZE - 3)
            val s = 1.0f - (pos - 3) * scale
            s.pow(CACHE_DECAY_POWER)
        }
    }

    private val VALENCE_SCORE_LUT: FloatArray = FloatArray(VALENCE_LUT_SIZE) { valence ->
        if (valence <= 0) {
            0f
        } else {
            VALENCE_BOOST_SCALE * valence.toFloat().pow(-VALENCE_BOOST_POWER)
        }
    }

    private fun computeVertexScore(cachePosition: Int, activeValence: Int): Float {
        if (activeValence <= 0) return -1.0f
        var score = if (cachePosition >= 0 && cachePosition < CACHE_SIZE) {
            CACHE_SCORE_LUT[cachePosition]
        } else {
            0.0f
        }
        score += if (activeValence < VALENCE_LUT_SIZE) {
            VALENCE_SCORE_LUT[activeValence]
        } else {
            VALENCE_BOOST_SCALE * activeValence.toFloat().pow(-VALENCE_BOOST_POWER)
        }
        return score
    }

    /**
     * Reorder triangle triples in [indices] using Tom Forsyth's linear-speed vertex-cache
     * optimization algorithm to minimize post-transform vertex-cache misses.
     *
     * Exact triangle winding `(v0, v1, v2)` is preserved for every emitted triangle. Returns
     * [indices] unchanged if there is at most one triangle or if any index is out of range.
     */
    fun optimizeTriangleOrder(indices: IntArray, vertexCount: Int): IntArray {
        val triCount = indices.size / 3
        if (triCount <= 1 || vertexCount <= 0) return indices
        val triIndexLimit = triCount * 3
        for (i in 0 until triIndexLimit) {
            val v = indices[i]
            if (v < 0 || v >= vertexCount) return indices
        }

        // Build CSR vertex -> incident triangle adjacency using flat primitive arrays.
        val valence = IntArray(vertexCount)
        for (i in 0 until triIndexLimit) {
            valence[indices[i]]++
        }
        val offsets = IntArray(vertexCount + 1)
        var running = 0
        for (v in 0 until vertexCount) {
            offsets[v] = running
            running += valence[v]
        }
        offsets[vertexCount] = running

        val writePos = offsets.copyOf(vertexCount)
        val adjTris = IntArray(triIndexLimit)
        for (t in 0 until triCount) {
            val base = t * 3
            val v0 = indices[base]
            val v1 = indices[base + 1]
            val v2 = indices[base + 2]
            adjTris[writePos[v0]++] = t
            adjTris[writePos[v1]++] = t
            adjTris[writePos[v2]++] = t
        }

        val remainingValence = valence
        val cachePos = IntArray(vertexCount) { -1 }
        val vertexScore = FloatArray(vertexCount) { v -> computeVertexScore(-1, remainingValence[v]) }

        val triEmitted = BooleanArray(triCount)
        val triScore = FloatArray(triCount) { t ->
            val base = t * 3
            vertexScore[indices[base]] + vertexScore[indices[base + 1]] + vertexScore[indices[base + 2]]
        }

        val outIndices = IntArray(indices.size)
        val cache = IntArray(CACHE_SIZE + 3) { -1 }
        val nextCache = IntArray(CACHE_SIZE + 3) { -1 }
        var cacheLen = 0
        var bestTri = -1
        var scanCursor = 0

        for (emitted in 0 until triCount) {
            if (bestTri < 0 || triEmitted[bestTri]) {
                bestTri = findNextUnemittedTriangle(triEmitted, triScore, triCount, scanCursor)
                while (scanCursor < triCount && triEmitted[scanCursor]) {
                    scanCursor++
                }
                if (bestTri < 0) break
            }

            val triBase = bestTri * 3
            val v0 = indices[triBase]
            val v1 = indices[triBase + 1]
            val v2 = indices[triBase + 2]

            val outBase = emitted * 3
            outIndices[outBase] = v0
            outIndices[outBase + 1] = v1
            outIndices[outBase + 2] = v2
            triEmitted[bestTri] = true

            remainingValence[v0]--
            remainingValence[v1]--
            remainingValence[v2]--

            // Build updated LRU cache: [v0, v1, v2] at front (deduplicated), followed by previous entries.
            var newLen = 0
            nextCache[newLen++] = v0
            if (v1 != v0) nextCache[newLen++] = v1
            if (v2 != v0 && v2 != v1) nextCache[newLen++] = v2
            for (i in 0 until cacheLen) {
                val cv = cache[i]
                if (cv != v0 && cv != v1 && cv != v2) {
                    nextCache[newLen++] = cv
                }
            }

            // Update cache positions; entries at index >= CACHE_SIZE are evicted (-1).
            for (i in 0 until newLen) {
                val cv = nextCache[i]
                cache[i] = cv
                cachePos[cv] = if (i < CACHE_SIZE) i else -1
            }

            // Recompute scores for all touched/evicted vertices and find best adjacent triangle.
            var nextBestTri = -1
            var nextBestScore = -1.0f
            for (i in 0 until newLen) {
                val cv = cache[i]
                val newScore = computeVertexScore(cachePos[cv], remainingValence[cv])
                val delta = newScore - vertexScore[cv]
                vertexScore[cv] = newScore
                val inActiveCache = i < CACHE_SIZE
                val start = offsets[cv]
                val end = offsets[cv + 1]
                for (a in start until end) {
                    val adjT = adjTris[a]
                    if (triEmitted[adjT]) continue
                    val updatedScore = triScore[adjT] + delta
                    triScore[adjT] = updatedScore
                    if (inActiveCache && updatedScore > nextBestScore) {
                        nextBestScore = updatedScore
                        nextBestTri = adjT
                    }
                }
            }

            cacheLen = minOf(newLen, CACHE_SIZE)
            bestTri = nextBestTri
        }

        // Preserve any trailing non-triangle indices verbatim.
        for (i in triIndexLimit until indices.size) {
            outIndices[i] = indices[i]
        }
        return outIndices
    }

    private fun findNextUnemittedTriangle(
        triEmitted: BooleanArray,
        triScore: FloatArray,
        triCount: Int,
        startCursor: Int,
    ): Int {
        var bestTri = -1
        var bestScore = -Float.MAX_VALUE
        var inspected = 0
        var t = startCursor
        while (t < triCount) {
            if (!triEmitted[t]) {
                val s = triScore[t]
                if (s > bestScore) {
                    bestScore = s
                    bestTri = t
                }
                inspected++
                if (inspected >= FALLBACK_SCAN_WINDOW) break
            }
            t++
        }
        return bestTri
    }

    /**
     * Remap vertices of [face] in linear first-use order along [indices] to maximize GPU
     * vertex-fetch cache locality.
     *
     * Remaps `positions`, `normals`, `uvs`, `skinJoints`, and `skinWeights` together while
     * preserving [MeshFace.vertexCount] and exact triangle winding. Unreferenced vertices (if any)
     * are appended in original order at the tail so `vertexCount` never shrinks unexpectedly.
     */
    fun optimizeVertexFetch(
        face: MeshFace,
        indices: IntArray = face.indices,
    ): MeshFace {
        val vertexCount = face.vertexCount
        if (vertexCount <= 1 || indices.isEmpty()) {
            return if (indices === face.indices) {
                face
            } else {
                MeshFace(
                    faceIndex = face.faceIndex,
                    positions = face.positions,
                    normals = face.normals,
                    uvs = face.uvs,
                    indices = indices,
                    skinJoints = face.skinJoints,
                    skinWeights = face.skinWeights,
                )
            }
        }
        for (i in indices.indices) {
            val v = indices[i]
            if (v < 0 || v >= vertexCount) {
                return if (indices === face.indices) {
                    face
                } else {
                    MeshFace(
                        faceIndex = face.faceIndex,
                        positions = face.positions,
                        normals = face.normals,
                        uvs = face.uvs,
                        indices = indices,
                        skinJoints = face.skinJoints,
                        skinWeights = face.skinWeights,
                    )
                }
            }
        }

        val oldToNew = IntArray(vertexCount) { -1 }
        val newToOld = IntArray(vertexCount)
        var nextVertex = 0
        val remappedIndices = IntArray(indices.size)
        for (i in indices.indices) {
            val oldIdx = indices[i]
            var newIdx = oldToNew[oldIdx]
            if (newIdx < 0) {
                newIdx = nextVertex++
                oldToNew[oldIdx] = newIdx
                newToOld[newIdx] = oldIdx
            }
            remappedIndices[i] = newIdx
        }
        if (nextVertex < vertexCount) {
            for (v in 0 until vertexCount) {
                if (oldToNew[v] < 0) {
                    val newIdx = nextVertex++
                    oldToNew[v] = newIdx
                    newToOld[newIdx] = v
                }
            }
        }

        var isIdentity = true
        for (v in 0 until vertexCount) {
            if (newToOld[v] != v) {
                isIdentity = false
                break
            }
        }
        if (isIdentity) {
            return if (indices === face.indices) {
                face
            } else {
                MeshFace(
                    faceIndex = face.faceIndex,
                    positions = face.positions,
                    normals = face.normals,
                    uvs = face.uvs,
                    indices = indices,
                    skinJoints = face.skinJoints,
                    skinWeights = face.skinWeights,
                )
            }
        }

        val newPositions = FloatArray(face.positions.size)
        val hasNormals = face.normals.size >= vertexCount * 3
        val newNormals = if (hasNormals) FloatArray(face.normals.size) else face.normals
        val hasUvs = face.uvs.size >= vertexCount * 2
        val newUvs = if (hasUvs) FloatArray(face.uvs.size) else face.uvs
        val srcJoints = face.skinJoints
        val dstJoints = if (srcJoints != null && srcJoints.size >= vertexCount * 4) {
            IntArray(srcJoints.size)
        } else {
            null
        }
        val srcWeights = face.skinWeights
        val dstWeights = if (srcWeights != null && srcWeights.size >= vertexCount * 4) {
            FloatArray(srcWeights.size)
        } else {
            null
        }

        for (newIdx in 0 until vertexCount) {
            val oldIdx = newToOld[newIdx]
            val dst3 = newIdx * 3
            val src3 = oldIdx * 3
            newPositions[dst3] = face.positions[src3]
            newPositions[dst3 + 1] = face.positions[src3 + 1]
            newPositions[dst3 + 2] = face.positions[src3 + 2]
            if (hasNormals) {
                newNormals[dst3] = face.normals[src3]
                newNormals[dst3 + 1] = face.normals[src3 + 1]
                newNormals[dst3 + 2] = face.normals[src3 + 2]
            }
            if (hasUvs) {
                val dst2 = newIdx * 2
                val src2 = oldIdx * 2
                newUvs[dst2] = face.uvs[src2]
                newUvs[dst2 + 1] = face.uvs[src2 + 1]
            }
            if (dstJoints != null && srcJoints != null) {
                val dst4 = newIdx * 4
                val src4 = oldIdx * 4
                dstJoints[dst4] = srcJoints[src4]
                dstJoints[dst4 + 1] = srcJoints[src4 + 1]
                dstJoints[dst4 + 2] = srcJoints[src4 + 2]
                dstJoints[dst4 + 3] = srcJoints[src4 + 3]
            }
            if (dstWeights != null && srcWeights != null) {
                val dst4 = newIdx * 4
                val src4 = oldIdx * 4
                dstWeights[dst4] = srcWeights[src4]
                dstWeights[dst4 + 1] = srcWeights[src4 + 1]
                dstWeights[dst4 + 2] = srcWeights[src4 + 2]
                dstWeights[dst4 + 3] = srcWeights[src4 + 3]
            }
        }

        return MeshFace(
            faceIndex = face.faceIndex,
            positions = newPositions,
            normals = newNormals,
            uvs = newUvs,
            indices = remappedIndices,
            skinJoints = dstJoints ?: srcJoints,
            skinWeights = dstWeights ?: srcWeights,
        )
    }

    /**
     * Run Forsyth post-transform vertex-cache triangle reordering and (when [remapVertexFetch] is
     * `true`) linear vertex-fetch remapping on [face].
     */
    fun optimizeFace(
        face: MeshFace,
        remapVertexFetch: Boolean = true,
    ): MeshFace {
        if (face.vertexCount <= 1 || face.indices.size < 6) return face
        val reorderedIndices = optimizeTriangleOrder(face.indices, face.vertexCount)
        return if (remapVertexFetch) {
            optimizeVertexFetch(face, reorderedIndices)
        } else if (reorderedIndices === face.indices) {
            face
        } else {
            MeshFace(
                faceIndex = face.faceIndex,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                indices = reorderedIndices,
                skinJoints = face.skinJoints,
                skinWeights = face.skinWeights,
            )
        }
    }

    /**
     * Simulate a FIFO post-transform vertex cache of [cacheSize] entries and return the Average
     * Cache Miss Ratio (misses per triangle). Lower is better (ideal closed mesh approaches ~0.5).
     */
    internal fun computeAcmr(indices: IntArray, cacheSize: Int = CACHE_SIZE): Float {
        val triCount = indices.size / 3
        if (triCount <= 0 || cacheSize <= 0) return 0f
        val fifo = IntArray(cacheSize) { -1 }
        var head = 0
        var misses = 0
        val limit = triCount * 3
        for (i in 0 until limit) {
            val v = indices[i]
            var hit = false
            for (c in 0 until cacheSize) {
                if (fifo[c] == v) {
                    hit = true
                    break
                }
            }
            if (!hit) {
                misses++
                fifo[head] = v
                head++
                if (head >= cacheSize) head = 0
            }
        }
        return misses.toFloat() / triCount.toFloat()
    }
}
