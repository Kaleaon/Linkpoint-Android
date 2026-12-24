package app.linkpoint.viewer.world

/**
 * Static concentric LOD grid generator for region water ([EnvironmentRenderer.buildWater]).
 *
 * Vertices lie in local XY coordinates centered at `(0, 0)` with `z = 0`. `materialVertex`
 * (`materials/include/water_vertex_waves.glsl`) snaps the grid origin to quantized
 * `getWorldCameraPosition().xy`, maps its outer rings monotonically to fixed region water bounds (`128 - 1536` to `128 + 1536`),
 * and displaces `worldPosition.z` around `uWaterHeight`.
 *
 * Ring layout (24,801 vertices, 48,512 triangles, 1 draw call, valid `USHORT` indices):
 * - Ring 0 (core): `[-16, 16]` at `0.5 m` spacing
 * - Ring 1: `[-32, 32]` at `1.0 m` spacing
 * - Ring 2: `[-64, 64]` at `2.0 m` spacing
 * - Ring 3: `[-128, 128]` at `4.0 m` spacing
 * - Ring 4: `[-256, 256]` at `8.0 m` spacing
 * - Ring 5: `[-512, 512]` at `16.0 m` spacing
 * - Ring 6: `[-1024, 1024]` at `32.0 m` spacing
 * - Ring 7: `[-1536, 1536]` at `64.0 m` spacing
 *
 * Adjacent 2:1 rings are stitched without T-junctions by emitting 3 CCW triangles on each
 * outer-ring cell whose inner edge borders the finer ring, sharing the exact midpoint vertex.
 */
internal object WaterLodGrid {

    /**
     * Quantization step (meters) for camera-follow origin snapping in `materialVertex`.
     * Matches the coarsest displaced ring (`Ring 4`, `8.0 m`, covering up to `256 m` where
     * displacement attenuates to `0.0`) so every displaced ring (`0.5, 1, 2, 4, 8 m`) divides
     * it evenly and exhibits zero vertex swimming while moving or panning.
     */
    const val SNAP_STEP_METERS: Float = 8.0f

    /** Half-extent (meters) of the outermost ring, matching region water bounds (`128 ± 1536`). */
    const val MAX_RADIUS_METERS: Float = 1536.0f

    /** Region center (meters) along X and Y, matching `WATER_BOUNDS_MIN` / `WATER_BOUNDS_MAX`. */
    const val REGION_CENTER_METERS: Float = 128.0f

    /** Minimum world XY coordinate (meters) of the fixed region water perimeter (`128 - 1536`). */
    const val REGION_BOUNDS_MIN_METERS: Float = REGION_CENTER_METERS - MAX_RADIUS_METERS

    /** Maximum world XY coordinate (meters) of the fixed region water perimeter (`128 + 1536`). */
    const val REGION_BOUNDS_MAX_METERS: Float = REGION_CENTER_METERS + MAX_RADIUS_METERS

    /**
     * Vertical bounding box half-height (meters) around the water plane, expanded beyond peak
     * four-wave vertex displacement (`sum(uAmplitude) * HIGH_END_SCALE ~= 0.374 m`, max `1.7 m`).
     */
    const val BOUNDING_BOX_HALF_HEIGHT: Float = 4.0f

    /** Maximum vertex count representable by `IndexBuffer.Builder.IndexType.USHORT` (`65,535`). */
    const val MAX_USHORT_VERTICES: Int = 65_535

    data class RingSpec(
        val innerRadiusMeters: Int,
        val outerRadiusMeters: Int,
        val stepHalfMeters: Int,
    ) {
        val stepMeters: Float get() = stepHalfMeters * 0.5f
    }

    /** Concentric rings in integer half-meter units for exact seam deduplication. */
    val RINGS: List<RingSpec> = listOf(
        RingSpec(innerRadiusMeters = 0, outerRadiusMeters = 16, stepHalfMeters = 1),
        RingSpec(innerRadiusMeters = 16, outerRadiusMeters = 32, stepHalfMeters = 2),
        RingSpec(innerRadiusMeters = 32, outerRadiusMeters = 64, stepHalfMeters = 4),
        RingSpec(innerRadiusMeters = 64, outerRadiusMeters = 128, stepHalfMeters = 8),
        RingSpec(innerRadiusMeters = 128, outerRadiusMeters = 256, stepHalfMeters = 16),
        RingSpec(innerRadiusMeters = 256, outerRadiusMeters = 512, stepHalfMeters = 32),
        RingSpec(innerRadiusMeters = 512, outerRadiusMeters = 1024, stepHalfMeters = 64),
        RingSpec(innerRadiusMeters = 1024, outerRadiusMeters = 1536, stepHalfMeters = 128),
    )

    class Mesh(
        val positions: FloatArray,
        val indices: ShortArray,
        val vertexCount: Int,
        val indexCount: Int,
    )

    /** Builds the static concentric LOD mesh in local XY (`z = 0`). */
    fun build(): Mesh {
        val vertexIndexByKey = HashMap<Long, Int>(32_768)
        val positions = FloatArray(32_768 * 3)
        var vertexCount = 0

        // Worst-case index buffer size: ~48,512 triangles * 3 = 145,536 indices.
        var indices = ShortArray(160_000)
        var indexCount = 0

        fun packKey(xHalfMeters: Int, yHalfMeters: Int): Long = (xHalfMeters.toLong() shl 32) or (yHalfMeters.toLong() and 0xFFFF_FFFFL)

        fun getOrAddVertex(xHalfMeters: Int, yHalfMeters: Int): Int {
            val key = packKey(xHalfMeters, yHalfMeters)
            val existing = vertexIndexByKey[key]
            if (existing != null) return existing
            val id = vertexCount
            check(id < MAX_USHORT_VERTICES) {
                "WaterLodGrid vertex count exceeded USHORT limit ($MAX_USHORT_VERTICES)"
            }
            vertexIndexByKey[key] = id
            val base = id * 3
            positions[base] = xHalfMeters * 0.5f
            positions[base + 1] = yHalfMeters * 0.5f
            positions[base + 2] = 0f
            vertexCount = id + 1
            return id
        }

        fun emitTriangle(a: Int, b: Int, c: Int) {
            if (indexCount + 3 > indices.size) {
                indices = indices.copyOf(indices.size * 2)
            }
            indices[indexCount++] = a.toShort()
            indices[indexCount++] = b.toShort()
            indices[indexCount++] = c.toShort()
        }

        for (ring in RINGS) {
            val step = ring.stepHalfMeters
            val halfStep = step / 2
            val inner = ring.innerRadiusMeters * 2
            val outer = ring.outerRadiusMeters * 2

            var y0 = -outer
            while (y0 < outer) {
                val y1 = y0 + step
                var x0 = -outer
                while (x0 < outer) {
                    val x1 = x0 + step
                    // Skip cells strictly inside the finer inner ring.
                    val insideInner = inner > 0 && x0 >= -inner && x1 <= inner && y0 >= -inner && y1 <= inner
                    if (!insideInner) {
                        val bl = getOrAddVertex(x0, y0)
                        val br = getOrAddVertex(x1, y0)
                        val tr = getOrAddVertex(x1, y1)
                        val tl = getOrAddVertex(x0, y1)

                        when {
                            inner > 0 && y0 == inner && x0 >= -inner && x1 <= inner -> {
                                // Cell immediately above the inner ring: midpoint on bottom edge.
                                val mid = getOrAddVertex(x0 + halfStep, y0)
                                emitTriangle(bl, mid, tl)
                                emitTriangle(mid, br, tr)
                                emitTriangle(mid, tr, tl)
                            }

                            inner > 0 && y1 == -inner && x0 >= -inner && x1 <= inner -> {
                                // Cell immediately below the inner ring: midpoint on top edge.
                                val mid = getOrAddVertex(x0 + halfStep, y1)
                                emitTriangle(bl, br, mid)
                                emitTriangle(bl, mid, tl)
                                emitTriangle(br, tr, mid)
                            }

                            inner > 0 && x0 == inner && y0 >= -inner && y1 <= inner -> {
                                // Cell immediately right of the inner ring: midpoint on left edge.
                                val mid = getOrAddVertex(x0, y0 + halfStep)
                                emitTriangle(bl, br, mid)
                                emitTriangle(mid, br, tr)
                                emitTriangle(mid, tr, tl)
                            }

                            inner > 0 && x1 == -inner && y0 >= -inner && y1 <= inner -> {
                                // Cell immediately left of the inner ring: midpoint on right edge.
                                val mid = getOrAddVertex(x1, y0 + halfStep)
                                emitTriangle(bl, br, mid)
                                emitTriangle(bl, mid, tl)
                                emitTriangle(tl, mid, tr)
                            }

                            else -> {
                                emitTriangle(bl, br, tr)
                                emitTriangle(bl, tr, tl)
                            }
                        }
                    }
                    x0 = x1
                }
                y0 = y1
            }
        }

        return Mesh(
            positions = positions.copyOf(vertexCount * 3),
            indices = indices.copyOf(indexCount),
            vertexCount = vertexCount,
            indexCount = indexCount,
        )
    }

    /**
     * Builds a 4-vertex, 2-triangle (6-index) CCW flat quad in world XY (`z = 0`) covering
     * `[REGION_BOUNDS_MIN_METERS, REGION_BOUNDS_MAX_METERS]` (`[128 - 1536, 128 + 1536]`).
     *
     * Used when vertex wave displacement is disabled (e.g. [app.linkpoint.core.DeviceTier.CONSTRAINED])
     * with `uWaterCameraFollow = 0` so no camera-follow vertex remapping is required.
     */
    fun buildFlatQuad(): Mesh {
        val lo = REGION_BOUNDS_MIN_METERS
        val hi = REGION_BOUNDS_MAX_METERS
        val positions = floatArrayOf(
            lo, lo, 0f,
            hi, lo, 0f,
            hi, hi, 0f,
            lo, hi, 0f,
        )
        val indices = shortArrayOf(0, 1, 2, 0, 2, 3)
        return Mesh(
            positions = positions,
            indices = indices,
            vertexCount = 4,
            indexCount = 6,
        )
    }
}
