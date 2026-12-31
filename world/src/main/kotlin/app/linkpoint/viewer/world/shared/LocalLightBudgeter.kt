package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Vec3
import kotlin.math.sqrt

/**
 * Shared local-light candidate scorer and capper used by both Filament (`WorldRenderer.syncLights`)
 * and OpenGL ES (`GlesWorldRenderer.syncLights`).
 *
 * Scores lights by effective reach relative to camera distance (`distanceSq - radius²` bias plus
 * intensity weighting) so nearby bright lights win deterministically when a dense region exposes
 * dozens of light-bearing prims.
 */
object LocalLightBudgeter {
    const val DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS = 24
    const val DEFAULT_GLES_MAX_LOCAL_LIGHTS = 24
    const val DEFAULT_GLES_ES2_MAX_LOCAL_LIGHTS = 8
    internal const val FORWARD_WEIGHT_MAX_PENALTY = 1.0f
    internal const val HYSTERESIS_SCORE_MULTIPLIER = 0.85f
    private const val INSERTION_SORT_THRESHOLD = 16

    /**
     * Bounded directional score penalty (`[1.0, 1.0 + FORWARD_WEIGHT_MAX_PENALTY]`) applied to
     * lights whose influence spheres do not contain the camera position. Lower score = higher
     * priority, so forward-facing lights (`dot = +1`) receive `1.0` while grazing and
     * rear-overlapping lights are penalized without ever dropping camera-enclosing lights.
     */
    internal fun forwardPenaltyMultiplier(
        dx: Float,
        dy: Float,
        dz: Float,
        distSq: Float,
        radius: Float,
        fwdX: Float,
        fwdY: Float,
        fwdZ: Float,
    ): Float {
        if (distSq <= radius * radius) return 1f
        val dist = sqrt(distSq)
        if (dist <= 1e-6f) return 1f
        val dot = ((dx * fwdX + dy * fwdY + dz * fwdZ) / dist).coerceIn(-1f, 1f)
        return 1f + (1f - dot) * 0.5f * FORWARD_WEIGHT_MAX_PENALTY
    }

    /** Allocation-free membership check over the first [count] entries of [ids]. */
    internal fun containsId(ids: LongArray?, count: Int, target: Long): Boolean {
        if (ids == null || count <= 0) return false
        val limit = minOf(count, ids.size)
        var i = 0
        while (i < limit) {
            if (ids[i] == target) return true
            i++
        }
        return false
    }

    /**
     * Reusable primitive scratch buffers for [selectTopLightsInto] to avoid per-frame `Pair`
     * boxing and intermediate list allocations on the render thread.
     */
    class Scratch(initialCapacity: Int = DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS) {
        private val cap = initialCapacity.coerceAtLeast(8)
        internal var scores = FloatArray(cap)
        internal var ids = LongArray(cap)
        internal var candidateIndices = IntArray(cap)
        internal var order = IntArray(cap)
        internal var mergeTmp = IntArray(cap)

        internal fun ensureCapacity(required: Int) {
            if (required <= scores.size) return
            var next = scores.size.coerceAtLeast(8)
            while (next < required) next = next shl 1
            scores = FloatArray(next)
            ids = LongArray(next)
            candidateIndices = IntArray(next)
            order = IntArray(next)
            mergeTmp = IntArray(next)
        }
    }

    /**
     * Select up to [maxLights] highest-priority lights within [maxRangeMeters] of [cameraPos].
     * Preserves deterministic ordering (best-scored first, tie-broken by [idOf]).
     *
     * When [frustumCuller] is provided, candidates whose influence spheres (`posOf`, `radiusOf`)
     * lie completely outside the frustum are discarded. When [cameraForward] is provided,
     * frustum-intersecting lights whose influence spheres do not contain [cameraPos] receive a
     * bounded directional penalty so lights in front of the camera rank ahead of grazing or
     * rear-overlapping lights at equal distance and intensity. When [previousActiveIds] is
     * provided, previously selected lights receive a small priority hysteresis bonus to avoid
     * slot thrashing at the cap boundary.
     */
    fun <T> selectTopLights(
        candidates: List<T>,
        cameraPos: Vec3,
        maxLights: Int,
        maxRangeMeters: Float,
        idOf: (T) -> Long,
        posOf: (T) -> Vec3,
        radiusOf: (T) -> Float,
        intensityOf: (T) -> Float,
        frustumCuller: FrustumCuller? = null,
        cameraForward: Vec3? = null,
        previousActiveIds: LongArray? = null,
        previousActiveCount: Int = previousActiveIds?.size ?: 0,
    ): List<T> {
        if (candidates.isEmpty() || maxLights <= 0) return emptyList()
        val out = ArrayList<T>(minOf(candidates.size, maxLights))
        selectTopLightsInto(
            candidates = candidates,
            cameraPos = cameraPos,
            maxLights = maxLights,
            maxRangeMeters = maxRangeMeters,
            out = out,
            scratch = Scratch(candidates.size),
            idOf = idOf,
            posOf = posOf,
            radiusOf = radiusOf,
            intensityOf = intensityOf,
            frustumCuller = frustumCuller,
            cameraForward = cameraForward,
            previousActiveIds = previousActiveIds,
            previousActiveCount = previousActiveCount,
        )
        return out
    }

    /**
     * Scratch-buffer variant of [selectTopLights] that clears and populates [out] without
     * allocating `Pair<Float, T>` wrappers or intermediate lists.
     */
    fun <T> selectTopLightsInto(
        candidates: List<T>,
        cameraPos: Vec3,
        maxLights: Int,
        maxRangeMeters: Float,
        out: MutableList<T>,
        scratch: Scratch,
        idOf: (T) -> Long,
        posOf: (T) -> Vec3,
        radiusOf: (T) -> Float,
        intensityOf: (T) -> Float,
        frustumCuller: FrustumCuller? = null,
        cameraForward: Vec3? = null,
        previousActiveIds: LongArray? = null,
        previousActiveCount: Int = previousActiveIds?.size ?: 0,
    ) {
        out.clear()
        if (candidates.isEmpty() || maxLights <= 0) return
        scratch.ensureCapacity(candidates.size)
        val scores = scratch.scores
        val ids = scratch.ids
        val candidateIndices = scratch.candidateIndices
        val order = scratch.order
        var hasForward = false
        var fwdX = 0f
        var fwdY = 0f
        var fwdZ = 0f
        if (cameraForward != null) {
            val lenSq =
                cameraForward.x * cameraForward.x +
                    cameraForward.y * cameraForward.y +
                    cameraForward.z * cameraForward.z
            if (lenSq > 1e-12f) {
                val invLen = 1f / sqrt(lenSq)
                fwdX = cameraForward.x * invLen
                fwdY = cameraForward.y * invLen
                fwdZ = cameraForward.z * invLen
                hasForward = true
            }
        }
        val prevCount = if (previousActiveIds != null) minOf(previousActiveCount, previousActiveIds.size) else 0
        var count = 0
        for (i in 0 until candidates.size) {
            val c = candidates[i]
            val radius = radiusOf(c)
            val intensity = intensityOf(c)
            if (radius <= 0.05f || intensity <= 0.001f) continue
            val p = posOf(c)
            val dx = p.x - cameraPos.x
            val dy = p.y - cameraPos.y
            val dz = p.z - cameraPos.z
            val distSq = dx * dx + dy * dy + dz * dz
            val reach = maxRangeMeters + radius
            if (distSq > reach * reach) continue
            if (frustumCuller != null && !frustumCuller.intersectsSphere(p.x, p.y, p.z, radius)) continue
            // Lower score = higher priority: reward closer lights, larger radius, and higher intensity.
            val effectiveDistSq = (distSq - radius * radius * 0.5f).coerceAtLeast(0f)
            var score = effectiveDistSq / intensity.coerceAtLeast(0.1f)
            if (hasForward) {
                score *= forwardPenaltyMultiplier(dx, dy, dz, distSq, radius, fwdX, fwdY, fwdZ)
            }
            val id = idOf(c)
            if (prevCount > 0 && containsId(previousActiveIds, prevCount, id)) {
                score *= HYSTERESIS_SCORE_MULTIPLIER
            }
            scores[count] = score
            ids[count] = id
            candidateIndices[count] = i
            order[count] = count
            count++
        }
        if (count == 0) return
        if (count > 1) {
            mergeSortOrder(order, scratch.mergeTmp, scores, ids, 0, count)
        }
        val limit = minOf(count, maxLights)
        for (i in 0 until limit) {
            out += candidates[candidateIndices[order[i]]]
        }
    }

    private fun compareEntries(a: Int, b: Int, scores: FloatArray, ids: LongArray): Int {
        val cmp = scores[a].compareTo(scores[b])
        return if (cmp != 0) cmp else ids[a].compareTo(ids[b])
    }

    private fun mergeSortOrder(
        order: IntArray,
        tmp: IntArray,
        scores: FloatArray,
        ids: LongArray,
        fromIndex: Int,
        toIndex: Int,
    ) {
        val len = toIndex - fromIndex
        if (len <= INSERTION_SORT_THRESHOLD) {
            for (i in (fromIndex + 1) until toIndex) {
                val key = order[i]
                var j = i - 1
                while (j >= fromIndex && compareEntries(order[j], key, scores, ids) > 0) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = key
            }
            return
        }
        val mid = (fromIndex + toIndex) ushr 1
        mergeSortOrder(order, tmp, scores, ids, fromIndex, mid)
        mergeSortOrder(order, tmp, scores, ids, mid, toIndex)
        if (compareEntries(order[mid - 1], order[mid], scores, ids) <= 0) return
        var i = fromIndex
        var j = mid
        var k = fromIndex
        while (i < mid && j < toIndex) {
            if (compareEntries(order[i], order[j], scores, ids) <= 0) {
                tmp[k++] = order[i++]
            } else {
                tmp[k++] = order[j++]
            }
        }
        while (i < mid) tmp[k++] = order[i++]
        while (j < toIndex) tmp[k++] = order[j++]
        tmp.copyInto(order, destinationOffset = fromIndex, startIndex = fromIndex, endIndex = fromIndex + len)
    }
}
