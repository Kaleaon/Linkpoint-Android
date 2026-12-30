package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder

/**
 * On-demand OpenGL ES translucent cyan ghost preview overlay for Build Studio's parametric
 * array and arch generator.
 *
 * - Shares a single uploaded [GlesMeshBuffer] set for the active [PrimParams] across all preview
 *   instances.
 * - Draws translucent cyan fill (`GL_TRIANGLES`) plus crisp cyan wire outline (`GL_LINES`).
 * - Immediately releases all GL buffers when [preview] is cleared, on context loss, or on destroy.
 */
internal class GlesArrayGhostOverlayRenderer {
    private var cachedParams: PrimParams? = null
    private var cachedBuffers: List<GlesMeshBuffer> = emptyList()
    private val scratchModel = FloatArray(16)

    internal val estimatedGeometryBytes: Long
        get() {
            val buffers: List<GlesMeshBuffer>? = cachedBuffers
            if (buffers == null) return 0L
            var total = 0L
            for (i in 0 until buffers.size) {
                total += buffers[i].estimatedGpuBytes()
            }
            return total.coerceAtLeast(0L)
        }

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        preview: ProceduralArrayGhostPreview?,
        isEs3: Boolean,
        directToneMap: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        if (preview == null || preview.instances.isEmpty()) {
            if (cachedBuffers.isNotEmpty()) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

        val buffers = ensureBuffersForParams(preview.params, isEs3)
        if (buffers.isEmpty()) return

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

        for (instance in preview.instances) {
            val _ = composeTrsMatrix(
                px = instance.position.x,
                py = instance.position.y,
                pz = instance.position.z,
                qx = instance.rotation.x,
                qy = instance.rotation.y,
                qz = instance.rotation.z,
                qw = instance.rotation.w,
                sx = instance.scale.x,
                sy = instance.scale.y,
                sz = instance.scale.z,
                out = scratchModel,
            )
            if (modelLoc >= 0) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, scratchModel, 0)
            }

            // Pass 1: translucent cyan fill (GL_TRIANGLES)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, FILL_R, FILL_G, FILL_B, FILL_A)
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = false)
                counters?.recordIndexedTriangles(buf.indexCount)
            }

            // Pass 2: crisp cyan wireframe outline (GL_LINES)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, WIRE_R, WIRE_G, WIRE_B, WIRE_A)
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = true)
            }
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun ensureBuffersForParams(params: PrimParams, isEs3: Boolean): List<GlesMeshBuffer> {
        if (cachedParams == params && cachedBuffers.isNotEmpty()) {
            return cachedBuffers
        }
        destroyCachedBuffers()
        val builtMesh = runCatching { PrimVolume.build(params) }.getOrNull()
        val uploaded = if (builtMesh != null && builtMesh.faces.isNotEmpty()) {
            builtMesh.faces.flatMap { face ->
                GlesGeometryBuilder.uploadStaticFaces(
                    face,
                    dynamicUsage = false,
                    isEs3 = isEs3,
                    retainWireframeIndices = true,
                )
            }
        } else {
            emptyList()
        }
        cachedBuffers = if (uploaded.isNotEmpty()) {
            uploaded
        } else {
            listOfNotNull(
                GlesGeometryBuilder.uploadStatic(
                    WireframeEdgeIndexBuilder.buildUnitBoxFace(),
                    dynamicUsage = false,
                    isEs3 = isEs3,
                    retainWireframeIndices = true,
                ),
            )
        }
        cachedParams = params
        return cachedBuffers
    }

    private fun destroyCachedBuffers() {
        for (buf in cachedBuffers) {
            buf.destroy()
        }
        cachedBuffers = emptyList()
        cachedParams = null
    }

    fun resetAfterContextLoss() {
        cachedBuffers = emptyList()
        cachedParams = null
    }

    fun clearGpuResources() {
        destroyCachedBuffers()
    }

    fun destroy() {
        clearGpuResources()
    }

    companion object {
        private const val FILL_R: Float = 0.0f
        private const val FILL_G: Float = 0.83f
        private const val FILL_B: Float = 1.0f
        private const val FILL_A: Float = 0.28f
        private const val WIRE_R: Float = 0.36f
        private const val WIRE_G: Float = 0.90f
        private const val WIRE_B: Float = 1.0f
        private const val WIRE_A: Float = 0.85f
    }
}
