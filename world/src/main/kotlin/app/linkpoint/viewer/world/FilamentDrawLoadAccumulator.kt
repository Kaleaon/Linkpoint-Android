package app.linkpoint.viewer.world

/**
 * Reusable zero-allocation accumulator for per-frame Filament draw call and triangle counts across
 * all rendered main passes (prims/avatars, terrain, sky/water, particles/weather, 3D overlays, and
 * HUDs) and active offscreen passes (shadows, reflections, mirrors, local probes, and depth),
 * matching the pass coverage tracked by `GlesWorldRenderer`.
 */
internal class FilamentDrawLoadAccumulator {
    var mainPassDrawCalls: Int = 0
        private set
    var mainPassTriangleCount: Int = 0
        private set
    var offscreenDrawCalls: Int = 0
        private set
    var offscreenTriangleCount: Int = 0
        private set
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
        offscreenDrawCalls: Int = 0,
        offscreenTriangles: Int = 0,
    ): FilamentDrawLoadAccumulator {
        mainPassDrawCalls =
            primAndAvatarDrawCalls.coerceAtLeast(0) +
            terrainDrawCalls.coerceAtLeast(0) +
            skyAndWaterDrawCalls.coerceAtLeast(0) +
            particleDrawCalls.coerceAtLeast(0) +
            hudDrawCalls.coerceAtLeast(0) +
            overlayDrawCalls.coerceAtLeast(0)
        mainPassTriangleCount =
            primAndAvatarTriangles.coerceAtLeast(0) +
            terrainTriangles.coerceAtLeast(0) +
            skyAndWaterTriangles.coerceAtLeast(0) +
            particleTriangles.coerceAtLeast(0) +
            hudTriangles.coerceAtLeast(0) +
            overlayTriangles.coerceAtLeast(0)
        this.offscreenDrawCalls = offscreenDrawCalls.coerceAtLeast(0)
        this.offscreenTriangleCount = offscreenTriangles.coerceAtLeast(0)
        drawCalls = mainPassDrawCalls + this.offscreenDrawCalls
        triangleCount = mainPassTriangleCount + this.offscreenTriangleCount
        return this
    }
}
