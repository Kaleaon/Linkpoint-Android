package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightCollector
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightFramePlan
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightPalette
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder

/**
 * On-demand OpenGL ES 3D overlay for parcel object highlighting (`ParcelSelectObjects` / `ForceObjectSelect`).
 *
 * - Allocates zero GPU buffers when [highlightedLocalIds] is empty.
 * - Draws translucent cyan bounding-box fills (`GL_TRIANGLES`) and crisp wireframe outlines (`GL_LINES`)
 *   bounded by [DeviceTier] for frame-pacing safety on crowded parcels.
 * - Frees all GPU buffers immediately when cleared, on memory trim, or on destroy.
 */
internal class GlesParcelObjectHighlightOverlayRenderer(
    private val session: ViewerSession,
) {
    private var unitBoxBuffer: GlesMeshBuffer? = null
    private val scratchModel = FloatArray(16)
    private var cachedPlan: ParcelObjectHighlightFramePlan? = null
    private var lastSyncNanos: Long = Long.MIN_VALUE
    private var lastSceneVersion: Long = Long.MIN_VALUE
    private var lastIdsHash: Int = 0
    private var lastDeviceTier: DeviceTier? = null

    internal val estimatedGeometryBytes: Long
        get() = (unitBoxBuffer?.estimatedGpuBytes() ?: 0L).coerceAtLeast(0L)

    @Volatile
    internal var activeTargetCount: Int = 0
        private set

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        maxDrawDistanceMeters: Float,
        deviceTier: DeviceTier,
        nowNanos: Long,
        isEs3: Boolean,
        directToneMap: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        if (highlightedLocalIds.isEmpty()) {
            if (unitBoxBuffer != null || cachedPlan != null || activeTargetCount != 0) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

        val sceneVersion = session.scene.version
        val idsHash = highlightedLocalIds.hashCode()
        val needsRefresh = cachedPlan == null ||
            idsHash != lastIdsHash ||
            deviceTier != lastDeviceTier ||
            (sceneVersion != lastSceneVersion && (nowNanos < lastSyncNanos || (nowNanos - lastSyncNanos) >= REFRESH_INTERVAL_NANOS))

        val plan = if (needsRefresh) {
            ParcelObjectHighlightCollector.collect(
                scene = session.scene,
                highlightedLocalIds = highlightedLocalIds,
                cameraPos = cameraPos,
                maxRangeMeters = maxDrawDistanceMeters,
                deviceTier = deviceTier,
            ).also {
                cachedPlan = it
                lastSyncNanos = nowNanos
                lastSceneVersion = sceneVersion
                lastIdsHash = idsHash
                lastDeviceTier = deviceTier
            }
        } else {
            cachedPlan!!
        }

        activeTargetCount = plan.targets.size
        if (plan.targets.isEmpty()) return

        val box = ensureUnitBoxBuffer(isEs3) ?: return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program.use()
        bindGlesPhysicsOverlayUniforms(
            usesFrameUbo = program.usesFrameUbo,
            viewProj = viewProj,
            whiteTextureId = whiteTextureId,
            directToneMap = directToneMap,
            uniformLocation = program::uniform,
            uploadMat4 = { loc, value -> GLES20.glUniformMatrix4fv(loc, 1, false, value, 0) },
            uploadFloat = GLES20::glUniform1f,
            uploadVec2 = GLES20::glUniform2f,
            uploadVec4 = GLES20::glUniform4f,
            uploadInt = GLES20::glUniform1i,
            bindTextureUnit0 = { texId ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            },
        )

        val modelLoc = program.uniform("uModel")
        val colorLoc = program.uniform("uColor")
        val fillCol = ParcelObjectHighlightPalette.FILL_COLOR
        val wireCol = ParcelObjectHighlightPalette.WIRE_COLOR

        for (target in plan.targets) {
            val _ = composeTrsMatrix(
                px = target.worldPos.x,
                py = target.worldPos.y,
                pz = target.worldPos.z,
                qx = target.worldRot.x,
                qy = target.worldRot.y,
                qz = target.worldRot.z,
                qw = target.worldRot.w,
                sx = target.scale.x,
                sy = target.scale.y,
                sz = target.scale.z,
                out = scratchModel,
            )
            if (modelLoc >= 0) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, scratchModel, 0)
            }

            // Pass 1: translucent cyan fill (GL_TRIANGLES)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, fillCol.r, fillCol.g, fillCol.b, fillCol.a)
            }
            GlesGeometryBuilder.drawMesh(program, box, wireframe = false)
            counters?.recordIndexedTriangles(box.indexCount)

            // Pass 2: crisp cyan wireframe outline (GL_LINES)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, wireCol.r, wireCol.g, wireCol.b, wireCol.a)
            }
            GlesGeometryBuilder.drawMesh(program, box, wireframe = true)
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun ensureUnitBoxBuffer(isEs3: Boolean): GlesMeshBuffer? {
        unitBoxBuffer?.let { return it }
        return GlesGeometryBuilder.uploadStatic(
            WireframeEdgeIndexBuilder.buildUnitBoxFace(),
            dynamicUsage = false,
            isEs3 = isEs3,
            retainWireframeIndices = true,
        )?.also { unitBoxBuffer = it }
    }

    fun resetAfterContextLoss() {
        cachedPlan = null
        lastSyncNanos = Long.MIN_VALUE
        lastSceneVersion = Long.MIN_VALUE
        lastIdsHash = 0
        lastDeviceTier = null
        unitBoxBuffer = null
        activeTargetCount = 0
    }

    fun clearGpuResources() {
        cachedPlan = null
        lastSyncNanos = Long.MIN_VALUE
        lastSceneVersion = Long.MIN_VALUE
        lastIdsHash = 0
        lastDeviceTier = null
        unitBoxBuffer?.destroy()
        unitBoxBuffer = null
        activeTargetCount = 0
    }

    fun destroy() {
        clearGpuResources()
    }

    companion object {
        internal const val REFRESH_INTERVAL_NANOS: Long = 120_000_000L
    }
}
