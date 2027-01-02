package app.linkpoint.viewer.world.shared

/**
 * Reusable, zero-allocation GPU memory breakdown shared by both Filament (`WorldRenderer`) and
 * OpenGL ES (`GlesWorldRenderer`) so cross-backend VRAM telemetry, soak tests, and `WorldStats`
 * report identical texture, geometry, and pass-buffer residency totals.
 */
class GpuMemoryBreakdown {
    var textureBytes: Long = 0L
        private set
    var geometryBytes: Long = 0L
        private set
    var passBufferBytes: Long = 0L
        private set

    val totalBytes: Long
        get() = textureBytes + geometryBytes + passBufferBytes

    fun update(
        textureBytes: Long,
        geometryBytes: Long,
        passBufferBytes: Long,
    ): GpuMemoryBreakdown {
        this.textureBytes = textureBytes.coerceAtLeast(0L)
        this.geometryBytes = geometryBytes.coerceAtLeast(0L)
        this.passBufferBytes = passBufferBytes.coerceAtLeast(0L)
        return this
    }

    companion object {
        /**
         * Pure-Kotlin aggregation helper summing all live GPU memory owners without allocating or
         * including transient CPU scratch pools. All inputs are clamped with `coerceAtLeast(0L)`
         * so partial teardown never produces negative totals.
         */
        fun populate(
            out: GpuMemoryBreakdown,
            cachedTextureBytes: Long,
            mediaTextureBytes: Long,
            legacyBumpTextureBytes: Long = 0L,
            skyIblTextureBytes: Long = 0L,
            splitSpecularTextureBytes: Long = 0L,
            environmentTextureBytes: Long = 0L,
            sharedGeometryCacheBytes: Long,
            ownedDrawnGeometryBytes: Long,
            environmentGeometryBytes: Long,
            waterPrimGeometryBytes: Long,
            parcelOverlayGeometryBytes: Long,
            physicsOverlayGeometryBytes: Long = 0L,
            renderMetadataOverlayGeometryBytes: Long = 0L,
            hudGeometryBytes: Long,
            postPassGeometryBytes: Long = 0L,
            morphTargetGeometryBytes: Long = 0L,
            shadowTargetBytes: Long,
            postTargetBytes: Long,
            waterReflectionTargetBytes: Long,
            localProbeTargetBytes: Long = 0L,
            planarMirrorTargetBytes: Long = 0L,
            splitTransmissionThicknessTextureBytes: Long = 0L,
            ormRepackTextureBytes: Long = 0L,
            splitClearcoatTextureBytes: Long = 0L,
            splitSheenTextureBytes: Long = 0L,
            refractionTargetBytes: Long = 0L,
            sceneDepthTargetBytes: Long = 0L,
            projectorGoboAtlasTargetBytes: Long = 0L,
            godRaysTargetBytes: Long = 0L,
            pboStagingBytes: Long = 0L,
            arrayGhostOverlayGeometryBytes: Long = 0L,
            sitTargetGhostOverlayGeometryBytes: Long = 0L,
            debugMarkerGeometryBytes: Long = 0L,
            uniformBufferBytes: Long = 0L,
        ): GpuMemoryBreakdown = out.update(
            textureBytes =
            cachedTextureBytes.coerceAtLeast(0L) +
                mediaTextureBytes.coerceAtLeast(0L) +
                legacyBumpTextureBytes.coerceAtLeast(0L) +
                skyIblTextureBytes.coerceAtLeast(0L) +
                splitSpecularTextureBytes.coerceAtLeast(0L) +
                splitTransmissionThicknessTextureBytes.coerceAtLeast(0L) +
                ormRepackTextureBytes.coerceAtLeast(0L) +
                splitClearcoatTextureBytes.coerceAtLeast(0L) +
                splitSheenTextureBytes.coerceAtLeast(0L) +
                environmentTextureBytes.coerceAtLeast(0L) +
                pboStagingBytes.coerceAtLeast(0L),
            geometryBytes =
            sharedGeometryCacheBytes.coerceAtLeast(0L) +
                ownedDrawnGeometryBytes.coerceAtLeast(0L) +
                environmentGeometryBytes.coerceAtLeast(0L) +
                waterPrimGeometryBytes.coerceAtLeast(0L) +
                parcelOverlayGeometryBytes.coerceAtLeast(0L) +
                physicsOverlayGeometryBytes.coerceAtLeast(0L) +
                renderMetadataOverlayGeometryBytes.coerceAtLeast(0L) +
                arrayGhostOverlayGeometryBytes.coerceAtLeast(0L) +
                sitTargetGhostOverlayGeometryBytes.coerceAtLeast(0L) +
                debugMarkerGeometryBytes.coerceAtLeast(0L) +
                hudGeometryBytes.coerceAtLeast(0L) +
                postPassGeometryBytes.coerceAtLeast(0L) +
                morphTargetGeometryBytes.coerceAtLeast(0L),
            passBufferBytes =
            shadowTargetBytes.coerceAtLeast(0L) +
                postTargetBytes.coerceAtLeast(0L) +
                waterReflectionTargetBytes.coerceAtLeast(0L) +
                localProbeTargetBytes.coerceAtLeast(0L) +
                planarMirrorTargetBytes.coerceAtLeast(0L) +
                refractionTargetBytes.coerceAtLeast(0L) +
                sceneDepthTargetBytes.coerceAtLeast(0L) +
                projectorGoboAtlasTargetBytes.coerceAtLeast(0L) +
                godRaysTargetBytes.coerceAtLeast(0L) +
                uniformBufferBytes.coerceAtLeast(0L),
        )
    }
}
