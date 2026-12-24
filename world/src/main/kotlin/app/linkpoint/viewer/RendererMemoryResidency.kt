package app.linkpoint.viewer

/**
 * Snapshot of live GPU cache residency and pending trim state exposed by `WorldRenderer` and
 * `GlesWorldRenderer` for on-device memory soak and trim verification.
 */
data class RendererMemoryResidency(
    val gpuTextureBytes: Long,
    val gpuGeometryBytes: Long,
    val pendingTrim: Boolean,
    val drawnCount: Int,
) {
    val totalGpuBytes: Long
        get() = (gpuTextureBytes.coerceAtLeast(0L) + gpuGeometryBytes.coerceAtLeast(0L))
}
