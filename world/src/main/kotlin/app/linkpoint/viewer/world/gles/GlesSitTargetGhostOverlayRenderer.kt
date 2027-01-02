package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SitTargetPosture
import app.linkpoint.core.scene.SitTargetSolver
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder

/**
 * On-demand OpenGL ES translucent 3D ghost avatar overlay for Build Studio's Sit Target tab.
 *
 * - Caches uploaded posed humanoid [GlesMeshBuffer] lists keyed by `(SitTargetPosture, SitTargetAvatarHeight)`.
 * - Draws active seat ghosts in bright translucent cyan fill + wireframe and secondary linkset
 *   seats in dimmed slate-cyan fill + wireframe.
 * - Immediately releases all GL buffers when [preview] is cleared, on context loss, or on destroy.
 */
internal class GlesSitTargetGhostOverlayRenderer {
    private data class MeshKey(
        val posture: SitTargetPosture,
        val height: SitTargetAvatarHeight,
    )

    private val cachedBuffersByKey = LinkedHashMap<MeshKey, List<GlesMeshBuffer>>()
    private val scratchModel = FloatArray(16)

    internal val estimatedGeometryBytes: Long
        get() {
            var total = 0L
            for (buffers in cachedBuffersByKey.values) {
                for (i in 0 until buffers.size) {
                    total += buffers[i].estimatedGpuBytes()
                }
            }
            return total.coerceAtLeast(0L)
        }

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        preview: SitTargetGhostPreview?,
        isEs3: Boolean,
        directToneMap: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        if (preview == null || preview.instances.isEmpty()) {
            if (cachedBuffersByKey.isNotEmpty()) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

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
            val buffers = ensureBuffersForPose(instance.posture, instance.height, isEs3)
            if (buffers.isEmpty()) continue

            val _ = composeTrsMatrix(
                px = instance.worldPosition.x,
                py = instance.worldPosition.y,
                pz = instance.worldPosition.z,
                qx = instance.worldRotation.x,
                qy = instance.worldRotation.y,
                qz = instance.worldRotation.z,
                qw = instance.worldRotation.w,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                out = scratchModel,
            )
            if (modelLoc >= 0) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, scratchModel, 0)
            }

            // Pass 1: translucent cyan fill (GL_TRIANGLES)
            if (colorLoc >= 0) {
                if (instance.isActive) {
                    GLES20.glUniform4f(colorLoc, ACTIVE_FILL_R, ACTIVE_FILL_G, ACTIVE_FILL_B, ACTIVE_FILL_A)
                } else {
                    GLES20.glUniform4f(colorLoc, DIMMED_FILL_R, DIMMED_FILL_G, DIMMED_FILL_B, DIMMED_FILL_A)
                }
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = false)
                counters?.recordIndexedTriangles(buf.indexCount)
            }

            // Pass 2: subtle wireframe outline (GL_LINES)
            if (colorLoc >= 0) {
                if (instance.isActive) {
                    GLES20.glUniform4f(colorLoc, ACTIVE_WIRE_R, ACTIVE_WIRE_G, ACTIVE_WIRE_B, ACTIVE_WIRE_A)
                } else {
                    GLES20.glUniform4f(colorLoc, DIMMED_WIRE_R, DIMMED_WIRE_G, DIMMED_WIRE_B, DIMMED_WIRE_A)
                }
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = true)
            }
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun ensureBuffersForPose(
        posture: SitTargetPosture,
        height: SitTargetAvatarHeight,
        isEs3: Boolean,
    ): List<GlesMeshBuffer> {
        val key = MeshKey(posture, height)
        cachedBuffersByKey[key]?.let { if (it.isNotEmpty()) return it }

        if (cachedBuffersByKey.size >= MAX_CACHED_POSES) {
            val oldestKey = cachedBuffersByKey.keys.firstOrNull()
            if (oldestKey != null) {
                cachedBuffersByKey.remove(oldestKey)?.forEach { it.destroy() }
            }
        }

        val builtFaces = runCatching {
            SitTargetSolver.buildPosedGhostAvatarFaces(posture, height)
        }.getOrDefault(emptyList())
        val uploaded = if (builtFaces.isNotEmpty()) {
            builtFaces.flatMap { face ->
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
        val resolved = if (uploaded.isNotEmpty()) {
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
        cachedBuffersByKey[key] = resolved
        return resolved
    }

    private fun destroyCachedBuffers() {
        for (buffers in cachedBuffersByKey.values) {
            for (buf in buffers) {
                buf.destroy()
            }
        }
        cachedBuffersByKey.clear()
    }

    fun resetAfterContextLoss() {
        cachedBuffersByKey.clear()
    }

    fun clearGpuResources() {
        destroyCachedBuffers()
    }

    fun destroy() {
        clearGpuResources()
    }

    companion object {
        private const val MAX_CACHED_POSES: Int = 6
        private const val ACTIVE_FILL_R: Float = 0.13f
        private const val ACTIVE_FILL_G: Float = 0.83f
        private const val ACTIVE_FILL_B: Float = 0.93f
        private const val ACTIVE_FILL_A: Float = 0.42f
        private const val ACTIVE_WIRE_R: Float = 0.54f
        private const val ACTIVE_WIRE_G: Float = 0.92f
        private const val ACTIVE_WIRE_B: Float = 1.0f
        private const val ACTIVE_WIRE_A: Float = 0.72f
        private const val DIMMED_FILL_R: Float = 0.30f
        private const val DIMMED_FILL_G: Float = 0.65f
        private const val DIMMED_FILL_B: Float = 0.78f
        private const val DIMMED_FILL_A: Float = 0.18f
        private const val DIMMED_WIRE_R: Float = 0.45f
        private const val DIMMED_WIRE_G: Float = 0.78f
        private const val DIMMED_WIRE_B: Float = 0.88f
        private const val DIMMED_WIRE_A: Float = 0.35f
    }
}
