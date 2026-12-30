package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Shared power-of-two terrain stride selection policy used by both Filament ([TerrainRenderer])
 * and OpenGL ES ([app.linkpoint.viewer.world.gles.GlesEnvironmentPasses]).
 */
internal object TerrainLodPolicy {
    const val STEP_FULL = 1
    const val STEP_MEDIUM = 2
    const val STEP_COARSE = 4
    const val MIN_STRIDE_REBUILD_INTERVAL_NANOS = 2_000_000_000L

    /** Maximum distance (m) from camera to chunk AABB for full 1m resolution (`step = 1`). */
    const val NEAR_RING_MAX_DISTANCE_METERS = 64f

    /** Maximum distance (m) from camera to chunk AABB for medium 2m resolution (`step = 2`). */
    const val MID_RING_MAX_DISTANCE_METERS = 128f

    /** Hysteresis margin (m) around ring transitions to prevent repeated rebuilds on small camera motion. */
    const val RING_HYSTERESIS_METERS = 8f

    /** Default maximum distance (m) from camera to chunk AABB for terrain shadow casting. */
    const val DEFAULT_SHADOW_CAST_DISTANCE_METERS = 96f

    /** Fraction of effective draw distance used to cap terrain shadow casting, matching scene objects. */
    const val SHADOW_CAST_DRAW_DISTANCE_FACTOR = 0.65f

    /** Maximum terrain shadow-casting radius (m) under [AdaptiveFrameGovernor.BudgetTier.BALANCED]. */
    const val BALANCED_SHADOW_CAST_DISTANCE_METERS = 64f

    /** Maximum terrain shadow-casting radius (m) on [DeviceTier.CONSTRAINED] hardware. */
    const val CONSTRAINED_SHADOW_CAST_DISTANCE_METERS = 48f

    /** Maximum terrain shadow-casting radius (m) under [AdaptiveFrameGovernor.BudgetTier.CONSERVE] or Battery Saver. */
    const val CONSERVE_SHADOW_CAST_DISTANCE_METERS = 32f

    /** Hysteresis margin (m) around the shadow-casting cutoff distance. */
    const val SHADOW_CAST_HYSTERESIS_METERS = 8f

    fun sanitizeStep(step: Int): Int = when {
        step <= STEP_FULL -> STEP_FULL
        step <= STEP_MEDIUM -> STEP_MEDIUM
        else -> STEP_COARSE
    }

    /**
     * Select power-of-two terrain sample stride (`1`, `2`, or `4`) from [effectiveLodFactor] and
     * [budgetTier], clamped to at least [minStep] (e.g. `2` on OpenGL ES 2.0 for 16-bit index safety).
     */
    fun selectStep(
        effectiveLodFactor: Float,
        budgetTier: AdaptiveFrameGovernor.BudgetTier,
        minStep: Int = STEP_FULL,
    ): Int {
        val lodStep = when {
            effectiveLodFactor < 0.85f -> STEP_COARSE
            effectiveLodFactor < 1.5f -> STEP_MEDIUM
            else -> STEP_FULL
        }
        val tierStep = when (budgetTier) {
            AdaptiveFrameGovernor.BudgetTier.FULL -> STEP_FULL
            AdaptiveFrameGovernor.BudgetTier.BALANCED -> STEP_MEDIUM
            AdaptiveFrameGovernor.BudgetTier.CONSERVE -> STEP_COARSE
        }
        return sanitizeStep(maxOf(lodStep, tierStep, minStep))
    }

    /**
     * Compute Euclidean distance from the camera to a chunk's axis-aligned bounding box.
     * Uses 3D distance when [camZ], [minZ], and [maxZ] are finite, otherwise 2D XY distance.
     */
    fun chunkDistance(
        bounds: TerrainChunkGrid.ChunkBounds,
        camX: Float,
        camY: Float,
        camZ: Float = Float.NaN,
        minZ: Float = Float.NaN,
        maxZ: Float = Float.NaN,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
    ): Float {
        val xStart = offsetX + bounds.xStart * scaleX
        val xEnd = offsetX + bounds.xEnd * scaleX
        val yStart = offsetY + bounds.yStart * scaleY
        val yEnd = offsetY + bounds.yEnd * scaleY
        val dx = when {
            camX < xStart -> xStart - camX
            camX > xEnd -> camX - xEnd
            else -> 0f
        }
        val dy = when {
            camY < yStart -> yStart - camY
            camY > yEnd -> camY - yEnd
            else -> 0f
        }
        val dz = if (camZ.isFinite() && minZ.isFinite() && maxZ.isFinite()) {
            when {
                camZ < minZ -> minZ - camZ
                camZ > maxZ -> camZ - maxZ
                else -> 0f
            }
        } else {
            0f
        }
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * Select a per-chunk power-of-two stride (`1`, `2`, or `4`) from camera [distance] to the
     * chunk bounding box, [effectiveLodFactor], [budgetTier], and [minStep], applying hysteresis
     * around ring boundaries relative to [previousStep].
     */
    fun selectChunkStep(
        distance: Float,
        effectiveLodFactor: Float,
        budgetTier: AdaptiveFrameGovernor.BudgetTier,
        minStep: Int = STEP_FULL,
        previousStep: Int? = null,
        nearMaxMeters: Float = NEAR_RING_MAX_DISTANCE_METERS,
        midMaxMeters: Float = MID_RING_MAX_DISTANCE_METERS,
        hysteresisMeters: Float = RING_HYSTERESIS_METERS,
    ): Int {
        val baseStep = selectStep(effectiveLodFactor, budgetTier, minStep)
        return selectChunkStepForBase(
            distance = distance,
            baseStep = baseStep,
            previousStep = previousStep,
            nearMaxMeters = nearMaxMeters,
            midMaxMeters = midMaxMeters,
            hysteresisMeters = hysteresisMeters,
        )
    }

    /**
     * Select a per-chunk stride given a precomputed [baseStep] floor and camera [distance],
     * applying hysteresis relative to [previousStep].
     */
    fun selectChunkStepForBase(
        distance: Float,
        baseStep: Int,
        previousStep: Int? = null,
        nearMaxMeters: Float = NEAR_RING_MAX_DISTANCE_METERS,
        midMaxMeters: Float = MID_RING_MAX_DISTANCE_METERS,
        hysteresisMeters: Float = RING_HYSTERESIS_METERS,
    ): Int {
        val safeBase = sanitizeStep(baseStep)
        val safeDist = if (distance.isFinite()) distance.coerceAtLeast(0f) else 0f
        val safeHyst = hysteresisMeters.coerceAtLeast(0f)
        val distanceStep = if (previousStep == null) {
            when {
                safeDist <= nearMaxMeters -> STEP_FULL
                safeDist <= midMaxMeters -> STEP_MEDIUM
                else -> STEP_COARSE
            }
        } else {
            val prev = sanitizeStep(previousStep)
            val nearCoarsen = nearMaxMeters + safeHyst
            val nearRefine = (nearMaxMeters - safeHyst).coerceAtLeast(0f)
            val midCoarsen = midMaxMeters + safeHyst
            val midRefine = (midMaxMeters - safeHyst).coerceAtLeast(nearMaxMeters)
            when (prev) {
                STEP_FULL -> when {
                    safeDist > midCoarsen -> STEP_COARSE
                    safeDist > nearCoarsen -> STEP_MEDIUM
                    else -> STEP_FULL
                }

                STEP_MEDIUM -> when {
                    safeDist > midCoarsen -> STEP_COARSE
                    safeDist < nearRefine -> STEP_FULL
                    else -> STEP_MEDIUM
                }

                else -> when {
                    safeDist < nearRefine -> STEP_FULL
                    safeDist < midRefine -> STEP_MEDIUM
                    else -> STEP_COARSE
                }
            }
        }
        return sanitizeStep(maxOf(distanceStep, safeBase))
    }

    /**
     * Resolve the runtime terrain shadow-casting radius (m) from [drawDistanceMeters], hardware
     * [deviceTier], adaptive governor [budgetTier], [batterySaverEnabled], and [shadowsEnabled].
     *
     * Returns `0f` when shadows are disabled or [drawDistanceMeters] is non-finite or non-positive.
     */
    fun resolveShadowRadiusMeters(
        drawDistanceMeters: Float,
        deviceTier: DeviceTier,
        budgetTier: AdaptiveFrameGovernor.BudgetTier,
        batterySaverEnabled: Boolean,
        shadowsEnabled: Boolean,
    ): Float {
        if (!shadowsEnabled || !drawDistanceMeters.isFinite() || drawDistanceMeters <= 0f) {
            return 0f
        }
        val baseRadius = minOf(
            drawDistanceMeters * SHADOW_CAST_DRAW_DISTANCE_FACTOR,
            DEFAULT_SHADOW_CAST_DISTANCE_METERS,
        )
        val tierCap = when {
            batterySaverEnabled || budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_SHADOW_CAST_DISTANCE_METERS

            deviceTier == DeviceTier.CONSTRAINED ->
                CONSTRAINED_SHADOW_CAST_DISTANCE_METERS

            budgetTier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_SHADOW_CAST_DISTANCE_METERS

            else -> DEFAULT_SHADOW_CAST_DISTANCE_METERS
        }
        return minOf(baseRadius, tierCap).coerceAtLeast(0f)
    }

    /**
     * Determine whether a terrain chunk at [distance] from the camera should cast shadows into
     * directional and spot shadow maps, with hysteresis relative to [previouslyCasting].
     */
    fun shouldCastShadows(
        distance: Float,
        previouslyCasting: Boolean? = null,
        shadowRadiusMeters: Float = DEFAULT_SHADOW_CAST_DISTANCE_METERS,
        hysteresisMeters: Float = SHADOW_CAST_HYSTERESIS_METERS,
    ): Boolean {
        if (!shadowRadiusMeters.isFinite() || shadowRadiusMeters <= 0f) return false
        val safeDist = if (distance.isFinite()) distance.coerceAtLeast(0f) else 0f
        val safeHyst = if (hysteresisMeters.isFinite()) hysteresisMeters.coerceAtLeast(0f) else 0f
        return when (previouslyCasting) {
            null -> safeDist <= shadowRadiusMeters
            true -> safeDist <= shadowRadiusMeters + safeHyst
            false -> safeDist < (shadowRadiusMeters - safeHyst).coerceAtLeast(0f)
        }
    }
}

/**
 * Pure-Kotlin 8x8 chunk partitioning and mesh construction for a 256x256 region heightmap.
 * Each chunk covers a 2x2 block of 16x16 simulator patches (at most 33x33 surface vertices plus
 * downward edge skirts, guaranteeing 16-bit USHORT index buffers) and computes central-difference
 * normals across the full 256x256 height array so adjacent chunk seams share identical normals.
 */
internal object TerrainChunkGrid {
    const val CHUNKS_PER_EDGE = 8
    const val CHUNK_COUNT = CHUNKS_PER_EDGE * CHUNKS_PER_EDGE
    const val PATCHES_PER_CHUNK = 2
    const val SAMPLES_PER_CHUNK = 32

    /** Minimum downward skirt drop (m) so flat coastal terrain does not leak beneath shallow water. */
    const val MIN_SKIRT_DEPTH_METERS = 0.25f

    /** Base downward skirt drop per sample stride (m). */
    const val SKIRT_BASE_DROP_PER_STEP_METERS = 0.25f

    /** Maximum downward skirt drop (m) to seal steep height-gradient cracks without deep overhang. */
    const val MAX_SKIRT_DEPTH_METERS = 4.0f

    data class ChunkBounds(
        val cx: Int,
        val cy: Int,
        val xStart: Int,
        val xEnd: Int,
        val yStart: Int,
        val yEnd: Int,
    ) {
        val width: Int get() = xEnd - xStart + 1
        val height: Int get() = yEnd - yStart + 1
        val vertexCount: Int get() = width * height
        val triangleCount: Int get() = (width - 1) * (height - 1) * 2
    }

    fun chunkIndex(cx: Int, cy: Int): Int = cy * CHUNKS_PER_EDGE + cx

    fun chunkBounds(
        cx: Int,
        cy: Int,
        stitchEast: Boolean = false,
        stitchNorth: Boolean = false,
    ): ChunkBounds {
        require(cx in 0 until CHUNKS_PER_EDGE && cy in 0 until CHUNKS_PER_EDGE) {
            "Chunk ($cx, $cy) out of bounds"
        }
        val maxSampleX = if (stitchEast) Heightmap.SIZE else Heightmap.SIZE - 1
        val maxSampleY = if (stitchNorth) Heightmap.SIZE else Heightmap.SIZE - 1
        val xStart = cx * SAMPLES_PER_CHUNK
        val yStart = cy * SAMPLES_PER_CHUNK
        val xEnd = minOf(xStart + SAMPLES_PER_CHUNK, maxSampleX)
        val yEnd = minOf(yStart + SAMPLES_PER_CHUNK, maxSampleY)
        return ChunkBounds(cx, cy, xStart, xEnd, yStart, yEnd)
    }

    fun chunkSampleWidth(bounds: ChunkBounds, step: Int): Int {
        val stride = TerrainLodPolicy.sanitizeStep(step)
        return (bounds.xEnd - bounds.xStart + stride - 1) / stride + 1
    }

    fun chunkSampleHeight(bounds: ChunkBounds, step: Int): Int {
        val stride = TerrainLodPolicy.sanitizeStep(step)
        return (bounds.yEnd - bounds.yStart + stride - 1) / stride + 1
    }

    fun chunkVertexCount(w: Int, h: Int, includeSkirts: Boolean = true): Int = w * h + if (includeSkirts) 2 * (w + h) else 0

    fun chunkIndexCount(w: Int, h: Int, includeSkirts: Boolean = true): Int = (w - 1) * (h - 1) * 6 + if (includeSkirts) 12 * (w + h - 2) else 0

    /**
     * Map a 16x16 dirty-patch mask to the 8x8 dirty-chunk mask, including adjacent chunks whose
     * shared border vertices or central-difference normals depend on any sample in the dirty patch.
     */
    fun dirtyChunksForPatches(dirtyPatches: BooleanArray): BooleanArray {
        val dirtyChunks = BooleanArray(CHUNK_COUNT)
        val patchesPerEdge = Heightmap.PATCHES_PER_EDGE
        for (py in 0 until patchesPerEdge) {
            for (px in 0 until patchesPerEdge) {
                if (!dirtyPatches[py * patchesPerEdge + px]) continue
                val cx = px / PATCHES_PER_CHUNK
                val cy = py / PATCHES_PER_CHUNK
                dirtyChunks[chunkIndex(cx, cy)] = true

                val leftEdge = (px and 1) == 0 && cx > 0
                val rightEdge = (px and 1) == 1 && cx < CHUNKS_PER_EDGE - 1
                val bottomEdge = (py and 1) == 0 && cy > 0
                val topEdge = (py and 1) == 1 && cy < CHUNKS_PER_EDGE - 1

                if (leftEdge) dirtyChunks[chunkIndex(cx - 1, cy)] = true
                if (rightEdge) dirtyChunks[chunkIndex(cx + 1, cy)] = true
                if (bottomEdge) dirtyChunks[chunkIndex(cx, cy - 1)] = true
                if (topEdge) dirtyChunks[chunkIndex(cx, cy + 1)] = true
                if (leftEdge && bottomEdge) dirtyChunks[chunkIndex(cx - 1, cy - 1)] = true
                if (leftEdge && topEdge) dirtyChunks[chunkIndex(cx - 1, cy + 1)] = true
                if (rightEdge && bottomEdge) dirtyChunks[chunkIndex(cx + 1, cy - 1)] = true
            }
        }
        return dirtyChunks
    }

    /**
     * Build counter-clockwise triangle indices (seen from above) for a chunk grid of [w] x [h]
     * surface vertices, optionally appending outward-facing CCW downward edge skirt strips along
     * all four chunk borders.
     */
    internal fun buildChunkIndices(
        w: Int,
        h: Int,
        includeSkirts: Boolean = true,
    ): IntArray {
        val idx = IntArray(chunkIndexCount(w, h, includeSkirts))
        var t = 0
        for (lj in 0 until h - 1) {
            for (li in 0 until w - 1) {
                val a = lj * w + li
                val b = a + 1
                val c = a + w
                val d = c + 1
                // Counter-clockwise seen from above.
                idx[t++] = a
                idx[t++] = b
                idx[t++] = d
                idx[t++] = a
                idx[t++] = d
                idx[t++] = c
            }
        }
        if (includeSkirts) {
            val southSkirtStart = w * h
            val northSkirtStart = southSkirtStart + w
            val westSkirtStart = northSkirtStart + w
            val eastSkirtStart = westSkirtStart + h

            // South edge (lj = 0, outward normal -Y): CCW outward triangles (t0, b0, b1), (t0, b1, t1).
            for (li in 0 until w - 1) {
                val t0 = li
                val t1 = li + 1
                val b0 = southSkirtStart + li
                val b1 = b0 + 1
                idx[t++] = t0
                idx[t++] = b0
                idx[t++] = b1
                idx[t++] = t0
                idx[t++] = b1
                idx[t++] = t1
            }

            // North edge (lj = h - 1, outward normal +Y): CCW outward triangles (t0, t1, b1), (t0, b1, b0).
            val northRow = (h - 1) * w
            for (li in 0 until w - 1) {
                val t0 = northRow + li
                val t1 = t0 + 1
                val b0 = northSkirtStart + li
                val b1 = b0 + 1
                idx[t++] = t0
                idx[t++] = t1
                idx[t++] = b1
                idx[t++] = t0
                idx[t++] = b1
                idx[t++] = b0
            }

            // West edge (li = 0, outward normal -X): CCW outward triangles (t0, t1, b1), (t0, b1, b0).
            for (lj in 0 until h - 1) {
                val t0 = lj * w
                val t1 = (lj + 1) * w
                val b0 = westSkirtStart + lj
                val b1 = b0 + 1
                idx[t++] = t0
                idx[t++] = t1
                idx[t++] = b1
                idx[t++] = t0
                idx[t++] = b1
                idx[t++] = b0
            }

            // East edge (li = w - 1, outward normal +X): CCW outward triangles (t0, b0, b1), (t0, b1, t1).
            val eastCol = w - 1
            for (lj in 0 until h - 1) {
                val t0 = lj * w + eastCol
                val t1 = (lj + 1) * w + eastCol
                val b0 = eastSkirtStart + lj
                val b1 = b0 + 1
                idx[t++] = t0
                idx[t++] = b0
                idx[t++] = b1
                idx[t++] = t0
                idx[t++] = b1
                idx[t++] = t1
            }
        }
        return idx
    }

    private fun sampleHeight(
        heights: FloatArray,
        neighbors: AdjacentTerrainHeights?,
        x: Int,
        y: Int,
    ): Float {
        if (neighbors != null) {
            return neighbors.sampleHeight(heights, x, y)
        }
        val n = Heightmap.SIZE
        val cx = x.coerceIn(0, n - 1)
        val cy = y.coerceIn(0, n - 1)
        return heights[cy * n + cx]
    }

    private fun computeSkirtDrop(
        heights: FloatArray,
        neighbors: AdjacentTerrainHeights?,
        n: Int,
        i: Int,
        j: Int,
        stride: Int,
        alongX: Boolean,
    ): Float {
        val baseDrop = (SKIRT_BASE_DROP_PER_STEP_METERS * stride).coerceIn(
            MIN_SKIRT_DEPTH_METERS,
            MAX_SKIRT_DEPTH_METERS,
        )
        val centerH = sampleHeight(heights, neighbors, i, j)
        var maxLocalDrop = 0f
        if (alongX) {
            val startX = maxOf(i - stride, 0)
            val endX = minOf(i + stride, if (neighbors?.hasEast == true) n else n - 1)
            for (sx in startX..endX) {
                val drop = centerH - sampleHeight(heights, neighbors, sx, j)
                if (drop > maxLocalDrop) maxLocalDrop = drop
            }
            val dropDown = centerH - sampleHeight(heights, neighbors, i, j - 1)
            val dropUp = centerH - sampleHeight(heights, neighbors, i, j + 1)
            if (dropDown > maxLocalDrop) maxLocalDrop = dropDown
            if (dropUp > maxLocalDrop) maxLocalDrop = dropUp
        } else {
            val startY = maxOf(j - stride, 0)
            val endY = minOf(j + stride, if (neighbors?.hasNorth == true) n else n - 1)
            for (sy in startY..endY) {
                val drop = centerH - sampleHeight(heights, neighbors, i, sy)
                if (drop > maxLocalDrop) maxLocalDrop = drop
            }
            val dropLeft = centerH - sampleHeight(heights, neighbors, i - 1, j)
            val dropRight = centerH - sampleHeight(heights, neighbors, i + 1, j)
            if (dropLeft > maxLocalDrop) maxLocalDrop = dropLeft
            if (dropRight > maxLocalDrop) maxLocalDrop = dropRight
        }
        return maxOf(baseDrop, maxLocalDrop + 0.1f).coerceIn(
            MIN_SKIRT_DEPTH_METERS,
            MAX_SKIRT_DEPTH_METERS,
        )
    }

    /**
     * Populate world positions, central-difference normals (sampled from the full 256x256
     * [heights] grid and optional 8-neighbor [neighbors] so chunk and region seams match), and
     * global UVs into caller-supplied scratch arrays at power-of-two sample stride [step] (`1`, `2`, or `4`).
     *
     * When [includeSkirts] is `true`, appends `2 * (w + h)` downward edge skirt vertices after the
     * `w * h` surface grid vertices, copying each border vertex's exact central-difference normal
     * and UV so skirts blend smoothly without dark self-shadowing bands.
     */
    fun fillChunkVertices(
        heights: FloatArray,
        cx: Int,
        cy: Int,
        pos: FloatArray,
        nrm: FloatArray,
        uv: FloatArray,
        step: Int = TerrainLodPolicy.STEP_FULL,
        includeSkirts: Boolean = true,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ) {
        val n = Heightmap.SIZE
        val invMax = 1f / (n - 1f)
        val stride = TerrainLodPolicy.sanitizeStep(step)
        val stitchEast = neighbors?.hasEast == true
        val stitchNorth = neighbors?.hasNorth == true
        val bounds = chunkBounds(cx, cy, stitchEast = stitchEast, stitchNorth = stitchNorth)
        val w = (bounds.xEnd - bounds.xStart + stride - 1) / stride + 1
        val h = (bounds.yEnd - bounds.yStart + stride - 1) / stride + 1
        val safeScaleX = if (scaleX.isFinite() && scaleX > 0f) scaleX else 1f
        val safeScaleY = if (scaleY.isFinite() && scaleY > 0f) scaleY else 1f
        val minSampleX = if (neighbors?.hasWest == true) -1 else 0
        val maxSampleX = if (stitchEast) n else n - 1
        val minSampleY = if (neighbors?.hasSouth == true) -1 else 0
        val maxSampleY = if (stitchNorth) n else n - 1

        var v = 0
        for (lj in 0 until h) {
            val j = minOf(bounds.yStart + lj * stride, bounds.yEnd)
            val jDown = maxOf(j - 1, minSampleY)
            val jUp = minOf(j + 1, maxSampleY)
            val dySpan = (jUp - jDown).coerceAtLeast(1).toFloat() * safeScaleY
            for (li in 0 until w) {
                val i = minOf(bounds.xStart + li * stride, bounds.xEnd)
                val iLeft = maxOf(i - 1, minSampleX)
                val iRight = minOf(i + 1, maxSampleX)
                val dxSpan = (iRight - iLeft).coerceAtLeast(1).toFloat() * safeScaleX
                val hl = sampleHeight(heights, neighbors, iLeft, j)
                val hr = sampleHeight(heights, neighbors, iRight, j)
                val hd = sampleHeight(heights, neighbors, i, jDown)
                val hu = sampleHeight(heights, neighbors, i, jUp)
                val dx = (hr - hl) / dxSpan
                val dy = (hu - hd) / dySpan
                val len = sqrt(dx * dx + dy * dy + 1f)

                val v3 = v * 3
                pos[v3] = offsetX + i * safeScaleX
                pos[v3 + 1] = offsetY + j * safeScaleY
                pos[v3 + 2] = sampleHeight(heights, neighbors, i, j)
                nrm[v3] = -dx / len
                nrm[v3 + 1] = -dy / len
                nrm[v3 + 2] = 1f / len

                val v2 = v * 2
                uv[v2] = (i * invMax).coerceIn(0f, 1f)
                uv[v2 + 1] = (j * invMax).coerceIn(0f, 1f)
                v++
            }
        }

        if (!includeSkirts) return

        // Append South, North, West, East downward skirt vertices reusing border normals and UVs.
        // South (lj = 0)
        val southJ = bounds.yStart
        for (li in 0 until w) {
            val i = minOf(bounds.xStart + li * stride, bounds.xEnd)
            val srcVert = li
            val drop = computeSkirtDrop(heights, neighbors, n, i, southJ, stride, alongX = true)
            copySkirtVertex(pos, nrm, uv, srcVert, v++, drop)
        }
        // North (lj = h - 1)
        val northJ = bounds.yEnd
        val northRow = (h - 1) * w
        for (li in 0 until w) {
            val i = minOf(bounds.xStart + li * stride, bounds.xEnd)
            val srcVert = northRow + li
            val drop = computeSkirtDrop(heights, neighbors, n, i, northJ, stride, alongX = true)
            copySkirtVertex(pos, nrm, uv, srcVert, v++, drop)
        }
        // West (li = 0)
        val westI = bounds.xStart
        for (lj in 0 until h) {
            val j = minOf(bounds.yStart + lj * stride, bounds.yEnd)
            val srcVert = lj * w
            val drop = computeSkirtDrop(heights, neighbors, n, westI, j, stride, alongX = false)
            copySkirtVertex(pos, nrm, uv, srcVert, v++, drop)
        }
        // East (li = w - 1)
        val eastI = bounds.xEnd
        val eastCol = w - 1
        for (lj in 0 until h) {
            val j = minOf(bounds.yStart + lj * stride, bounds.yEnd)
            val srcVert = lj * w + eastCol
            val drop = computeSkirtDrop(heights, neighbors, n, eastI, j, stride, alongX = false)
            copySkirtVertex(pos, nrm, uv, srcVert, v++, drop)
        }
    }

    private fun copySkirtVertex(
        pos: FloatArray,
        nrm: FloatArray,
        uv: FloatArray,
        srcVert: Int,
        dstVert: Int,
        drop: Float,
    ) {
        val s3 = srcVert * 3
        val d3 = dstVert * 3
        pos[d3] = pos[s3]
        pos[d3 + 1] = pos[s3 + 1]
        pos[d3 + 2] = pos[s3 + 2] - drop
        nrm[d3] = nrm[s3]
        nrm[d3 + 1] = nrm[s3 + 1]
        nrm[d3 + 2] = nrm[s3 + 2]
        val s2 = srcVert * 2
        val d2 = dstVert * 2
        uv[d2] = uv[s2]
        uv[d2 + 1] = uv[s2 + 1]
    }

    /**
     * Build one chunk's [MeshFace] with world positions, global UVs matching the 256x256
     * composition texture, central-difference normals sampled from the full [heights] grid
     * (and optional 8-neighbor [neighbors]), and optional downward edge skirts at power-of-two
     * sample stride [step] (`1`, `2`, or `4`).
     */
    fun buildChunkMesh(
        heights: FloatArray,
        cx: Int,
        cy: Int,
        step: Int = TerrainLodPolicy.STEP_FULL,
        includeSkirts: Boolean = true,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ): MeshFace {
        val stride = TerrainLodPolicy.sanitizeStep(step)
        val bounds = chunkBounds(
            cx = cx,
            cy = cy,
            stitchEast = neighbors?.hasEast == true,
            stitchNorth = neighbors?.hasNorth == true,
        )
        val w = (bounds.xEnd - bounds.xStart + stride - 1) / stride + 1
        val h = (bounds.yEnd - bounds.yStart + stride - 1) / stride + 1
        val vertCount = chunkVertexCount(w, h, includeSkirts)
        val pos = FloatArray(vertCount * 3)
        val nrm = FloatArray(vertCount * 3)
        val uv = FloatArray(vertCount * 2)
        fillChunkVertices(
            heights = heights,
            cx = cx,
            cy = cy,
            pos = pos,
            nrm = nrm,
            uv = uv,
            step = stride,
            includeSkirts = includeSkirts,
            offsetX = offsetX,
            offsetY = offsetY,
            scaleX = scaleX,
            scaleY = scaleY,
            neighbors = neighbors,
        )

        val idx = buildChunkIndices(w, h, includeSkirts)
        return MeshFace(0, pos, nrm, uv, idx)
    }

    /**
     * Compute the surface height range (`[minZ, maxZ]`) for chunk ([cx], [cy]) from [heights]
     * and write it into [outMinZ]/[outMaxZ] at [chunkIdx].
     */
    fun computeChunkHeightRange(
        heights: FloatArray,
        cx: Int,
        cy: Int,
        outMinZ: FloatArray,
        outMaxZ: FloatArray,
        chunkIdx: Int,
        neighbors: AdjacentTerrainHeights? = null,
    ) {
        val bounds = chunkBounds(
            cx = cx,
            cy = cy,
            stitchEast = neighbors?.hasEast == true,
            stitchNorth = neighbors?.hasNorth == true,
        )
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (j in bounds.yStart..bounds.yEnd) {
            for (i in bounds.xStart..bounds.xEnd) {
                val z = sampleHeight(heights, neighbors, i, j)
                if (z < minZ) minZ = z
                if (z > maxZ) maxZ = z
            }
        }
        outMinZ[chunkIdx] = minZ
        outMaxZ[chunkIdx] = maxZ
    }
}
