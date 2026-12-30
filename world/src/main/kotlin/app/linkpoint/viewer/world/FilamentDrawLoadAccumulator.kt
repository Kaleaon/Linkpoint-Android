package app.linkpoint.viewer.world

/**
 * Reusable zero-allocation accumulator for per-frame Filament draw call and triangle counts across
 * all rendered passes (prims/avatars, terrain, sky/water, particles/weather, 3D overlays, and
 * HUDs), matching the pass coverage tracked by `GlesWorldRenderer`.
 */
internal class FilamentDrawLoadAccumulator {
    var drawCalls: Int = 0
        private set
    var triangleCount: Int = 0
        private set

    fun populate(
        primAndAvatarDrawCalls: Int,
        primAndAvatarTriangles: Int,
        terrainDrawCalls: Int = 0,
        terrainTriangles: Int = 0,
        skyAndWaterDrawCalls: Int = 0,
        skyAndWaterTriangles: Int = 0,
        particleDrawCalls: Int = 0,
        particleTriangles: Int = 0,
        hudDrawCalls: Int = 0,
        hudTriangles: Int = 0,
        overlayDrawCalls: Int = 0,
        overlayTriangles: Int = 0,
    ): FilamentDrawLoadAccumulator {
        drawCalls =
            primAndAvatarDrawCalls.coerceAtLeast(0) +
            terrainDrawCalls.coerceAtLeast(0) +
            skyAndWaterDrawCalls.coerceAtLeast(0) +
            particleDrawCalls.coerceAtLeast(0) +
            hudDrawCalls.coerceAtLeast(0) +
            overlayDrawCalls.coerceAtLeast(0)
        triangleCount =
            primAndAvatarTriangles.coerceAtLeast(0) +
            terrainTriangles.coerceAtLeast(0) +
            skyAndWaterTriangles.coerceAtLeast(0) +
            particleTriangles.coerceAtLeast(0) +
            hudTriangles.coerceAtLeast(0) +
            overlayTriangles.coerceAtLeast(0)
        return this
    }
}
