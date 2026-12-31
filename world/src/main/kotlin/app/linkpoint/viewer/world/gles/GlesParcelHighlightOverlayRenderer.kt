package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.ParcelHighlightOverlayCollector
import app.linkpoint.viewer.world.shared.ParcelHighlightOverlayPalette
import app.linkpoint.viewer.world.shared.ParcelHighlightTarget
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder

/**
 * On-demand OpenGL ES 3D bounding-box overlay for About Land parcel object highlighting
 * (`ParcelSelectObjects` / `ForceObjectSelect`).
 *
 * - Allocates zero GL buffers when `highlightedLocalIds` is empty.
 * - Draws a translucent cyan fill (`GL_TRIANGLES`) plus a crisp luminous cyan wireframe (`GL_LINES`)
 *   for each matching linkset root, bounded by [DeviceTier].
 * - Releases the shared unit-box GL buffer immediately when cleared, on context loss, under
 *   memory trim, or on destroy.
 */
internal class GlesParcelHighlightOverlayRenderer(
    private val session: ViewerSession,
) {
    private var unitBoxBuffer: GlesMeshBuffer? = null
    private val scratchModel = FloatArray(16)

    internal val estimatedGeometryBytes: Long
        get() = (unitBoxBuffer?.estimatedGpuBytes() ?: 0L).coerceAtLeast(0L)

    @Volatile
    internal var lastTargetCount: Int = 0
        private set

    internal fun collectTargets(
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        deviceTier: DeviceTier,
    ): List<ParcelHighlightTarget> = ParcelHighlightOverlayCollector.collect(
        scene = session.scene,
        highlightedLocalIds = highlightedLocalIds,
        cameraPos = cameraPos,
        deviceTier = deviceTier,
    )

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        deviceTier: DeviceTier,
        isEs3: Boolean,
        directToneMap: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        if (highlightedLocalIds.isEmpty()) {
            if (unitBoxBuffer != null || lastTargetCount != 0) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

        val targets = collectTargets(highlightedLocalIds, cameraPos, deviceTier)
        lastTargetCount = targets.size
        if (targets.isEmpty()) return

        val boxBuffer = ensureUnitBoxBuffer(isEs3) ?: return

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

        for (target in targets) {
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
                GLES20.glUniform4f(
                    colorLoc,
                    ParcelHighlightOverlayPalette.FILL_R,
                    ParcelHighlightOverlayPalette.FILL_G,
                    ParcelHighlightOverlayPalette.FILL_B,
                    ParcelHighlightOverlayPalette.FILL_A,
                )
            }
            GlesGeometryBuilder.drawMesh(program, boxBuffer, wireframe = false)
            counters?.recordIndexedTriangles(boxBuffer.indexCount)

            // Pass 2: crisp luminous cyan wireframe outline (GL_LINES)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(
                    colorLoc,
                    ParcelHighlightOverlayPalette.WIRE_R,
                    ParcelHighlightOverlayPalette.WIRE_G,
                    ParcelHighlightOverlayPalette.WIRE_B,
                    ParcelHighlightOverlayPalette.WIRE_A,
                )
            }
            GlesGeometryBuilder.drawMesh(program, boxBuffer, wireframe = true)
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
        unitBoxBuffer = null
        lastTargetCount = 0
    }

    fun clearGpuResources() {
        unitBoxBuffer?.destroy()
        unitBoxBuffer = null
        lastTargetCount = 0
    }

    fun destroy() {
        clearGpuResources()
    }
}
