package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayBudget
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayCollector
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayPlanCache
import app.linkpoint.viewer.world.shared.RenderMetadataRaycastSample
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Minimal OpenGL ES VBO operations contract used by [GlesRenderMetadataOverlayRenderer] so buffer
 * reuse, geometric growth, and lifecycle resets can be verified directly in pure-JVM unit tests.
 */
internal interface GlesOverlayBufferOps {
    fun genBuffer(): Int

    fun deleteBuffer(vbo: Int)

    fun bindArrayBuffer(vbo: Int)

    fun bufferData(sizeBytes: Int, data: Buffer?, usage: Int)

    fun bufferSubData(offsetBytes: Int, sizeBytes: Int, data: Buffer)
}

internal object SystemGlesOverlayBufferOps : GlesOverlayBufferOps {
    override fun genBuffer(): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        return ids[0]
    }

    override fun deleteBuffer(vbo: Int) {
        val ids = intArrayOf(vbo)
        GLES20.glDeleteBuffers(1, ids, 0)
    }

    override fun bindArrayBuffer(vbo: Int) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
    }

    override fun bufferData(sizeBytes: Int, data: Buffer?, usage: Int) {
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, sizeBytes, data, usage)
    }

    override fun bufferSubData(offsetBytes: Int, sizeBytes: Int, data: Buffer) {
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, offsetBytes, sizeBytes, data)
    }
}

/**
 * On-demand OpenGL ES 3D Render Metadata overlay renderer drawing depth-tested `GL_LINES` batches
 * via the shared `PARTICLE` unlit per-vertex-color shader program.
 *
 * - Performs zero scene queries and allocates zero GPU buffers while
 *   `RenderDebugFilter.hasActiveRenderMetadataGeometry` is `false`.
 * - Reuses a persistent direct scratch [ByteBuffer] and updates the existing VBO in place via
 *   `glBufferSubData` whenever current VBO capacity covers the upload size, growing geometrically
 *   only on overflow.
 * - Releases all GPU and direct scratch buffers immediately on disable, memory trim, context loss,
 *   or teardown.
 */
internal class GlesRenderMetadataOverlayRenderer(
    private val session: ViewerSession,
    private val glOps: GlesOverlayBufferOps = SystemGlesOverlayBufferOps,
) {
    private var vbo: Int = 0
    private var vboCapacityBytes: Int = 0
    private var vertexCount: Int = 0
    private var uploadedSignature: Long = 0L
    private var scratchByteBuffer: ByteBuffer? = null
    private var scratchFloatBuffer: FloatBuffer? = null
    private var scratchCapacityBytes: Int = 0
    internal val planCache = RenderMetadataOverlayPlanCache()

    internal val currentVboCapacityBytes: Int get() = vboCapacityBytes
    internal val currentScratchCapacityBytes: Int get() = scratchCapacityBytes
    internal val currentScratchByteBuffer: ByteBuffer? get() = scratchByteBuffer

    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        filter: RenderDebugFilter,
        cameraPos: Vec3,
        cameraForward: Vec3,
        maxDrawDistanceMeters: Float,
        nowNanos: Long,
        linearOutput: Boolean,
        avatarPoseProvider: (Long) -> AvatarPose?,
        meshFacesProvider: (SimObject) -> List<MeshFace>?,
        lastRaycast: RenderMetadataRaycastSample? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        counters: GlesFrameCounters? = null,
    ) {
        val geoMask = filter.effectiveRenderMetadataMask and RenderMetadataOverlay.GEOMETRY_3D_MASK
        if (geoMask == 0) {
            if (vbo != 0 || estimatedGeometryBytes > 0L || scratchByteBuffer != null || planCache.cachedPlan != null) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

        val effectiveRange = minOf(filter.renderMetadataRangeMeters, maxDrawDistanceMeters)
            .coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )
        val budget = RenderMetadataOverlayBudget.resolve(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            budgetTier = budgetTier,
        )

        val plan = planCache.resolve(
            nowNanos = nowNanos,
            sceneVersion = session.scene.version,
            effectiveMask = geoMask,
            cameraPos = cameraPos,
            effectiveRangeMeters = effectiveRange,
            budget = budget,
        ) {
            RenderMetadataOverlayCollector.collect(
                scene = session.scene,
                cameraPos = cameraPos,
                cameraForward = cameraForward,
                effectiveMask = geoMask,
                maxRangeMeters = effectiveRange,
                avatarPoseProvider = avatarPoseProvider,
                meshFacesProvider = meshFacesProvider,
                lastRaycast = lastRaycast,
                budget = budget,
            )
        }

        if (plan.isEmpty) {
            if (vbo != 0 || estimatedGeometryBytes > 0L) {
                deleteVbo()
            }
            return
        }

        if (vbo == 0 || plan.signature != uploadedSignature) {
            uploadPlan(plan)
            uploadedSignature = plan.signature
        }
        if (vbo == 0 || vertexCount <= 0) return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program.use()
        if (!program.usesFrameUbo) {
            val vpLoc = program.uniform("uViewProj")
            if (vpLoc >= 0) GLES20.glUniformMatrix4fv(vpLoc, 1, false, viewProj, 0)
            val bloomLoc = program.uniform("uBloomStrength")
            if (bloomLoc >= 0) GLES20.glUniform1f(bloomLoc, 0f)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, whiteTextureId)
        GLES20.glUniform1i(program.uniform("uTex"), 0)
        val flipLoc = program.uniform("uTexFlipY")
        if (flipLoc >= 0) GLES20.glUniform1f(flipLoc, 0f)
        val linearOutLoc = program.uniform("uLinearOutput")
        if (linearOutLoc >= 0) GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
        val useSceneDepthLoc = program.uniform("uUseSceneDepth")
        if (useSceneDepthLoc >= 0) GLES20.glUniform1f(useSceneDepthLoc, 0f)
        val fogModeLoc = program.uniform("uParticleFogMode")
        if (fogModeLoc >= 0) GLES20.glUniform1f(fogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)

        val locPos = program.attrib("aPosition")
        val locCol = program.attrib("aColor")
        val locUv = program.attrib("aUv")
        val locParams = program.attrib("aParticleParams")
        if (locPos >= 0) GLES20.glEnableVertexAttribArray(locPos)
        if (locCol >= 0) GLES20.glEnableVertexAttribArray(locCol)
        if (locUv >= 0) GLES20.glEnableVertexAttribArray(locUv)
        if (locParams >= 0) {
            GLES20.glDisableVertexAttribArray(locParams)
            GLES20.glVertexAttrib2f(locParams, 0f, 1f)
        }

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        if (locPos >= 0) GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, VERTEX_STRIDE_BYTES, 0)
        if (locCol >= 0) GLES20.glVertexAttribPointer(locCol, 4, GLES20.GL_FLOAT, false, VERTEX_STRIDE_BYTES, 12)
        if (locUv >= 0) GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, VERTEX_STRIDE_BYTES, 28)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, vertexCount)
        counters?.recordTriangles(0)

        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
        if (locCol >= 0) GLES20.glDisableVertexAttribArray(locCol)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    internal fun uploadPlan(plan: RenderMetadataOverlayFramePlan) {
        val totalVerts = plan.totalSegmentCount * 2
        if (totalVerts <= 0) {
            deleteVbo()
            return
        }
        val byteSize = totalVerts * VERTEX_STRIDE_BYTES
        val buf = ensureScratchBuffer(byteSize)
        for (bIdx in 0 until plan.batches.size) {
            val batch = plan.batches[bIdx]
            val r = batch.color.r
            val g = batch.color.g
            val b = batch.color.b
            val a = batch.color.a
            val pts = batch.endpoints
            val vCount = batch.vertexCount
            for (v in 0 until vCount) {
                val p3 = v * 3
                val _ = buf.put(pts[p3])
                val _ = buf.put(pts[p3 + 1])
                val _ = buf.put(pts[p3 + 2])
                val _ = buf.put(r)
                val _ = buf.put(g)
                val _ = buf.put(b)
                val _ = buf.put(a)
                val _ = buf.put(0.5f)
                val _ = buf.put(0.5f)
            }
        }
        val _ = buf.position(0)
        val _ = buf.limit(totalVerts * FLOATS_PER_VERTEX)

        if (vbo == 0) {
            vbo = glOps.genBuffer()
            vboCapacityBytes = 0
        }
        if (vbo == 0) {
            vertexCount = 0
            vboCapacityBytes = 0
            estimatedGeometryBytes = 0L
            return
        }
        glOps.bindArrayBuffer(vbo)
        if (byteSize > vboCapacityBytes) {
            val newCapacity = growCapacityBytes(vboCapacityBytes, byteSize)
            if (newCapacity == byteSize) {
                glOps.bufferData(newCapacity, buf, GLES20.GL_DYNAMIC_DRAW)
            } else {
                glOps.bufferData(newCapacity, null, GLES20.GL_DYNAMIC_DRAW)
                glOps.bufferSubData(0, byteSize, buf)
            }
            vboCapacityBytes = newCapacity
        } else {
            glOps.bufferSubData(0, byteSize, buf)
        }
        glOps.bindArrayBuffer(0)
        vertexCount = totalVerts
        estimatedGeometryBytes = vboCapacityBytes.toLong()
    }

    private fun ensureScratchBuffer(requiredBytes: Int): FloatBuffer {
        val existing = scratchFloatBuffer
        if (existing != null && requiredBytes <= scratchCapacityBytes) {
            val _ = existing.clear()
            return existing
        }
        val newCapacity = growCapacityBytes(scratchCapacityBytes, requiredBytes)
        val bb = ByteBuffer.allocateDirect(newCapacity).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        scratchByteBuffer = bb
        scratchFloatBuffer = fb
        scratchCapacityBytes = newCapacity
        return fb
    }

    private fun releaseScratchBuffer() {
        scratchByteBuffer = null
        scratchFloatBuffer = null
        scratchCapacityBytes = 0
    }

    private fun deleteVbo() {
        if (vbo != 0) {
            glOps.deleteBuffer(vbo)
            vbo = 0
        }
        vboCapacityBytes = 0
        vertexCount = 0
        uploadedSignature = 0L
        estimatedGeometryBytes = 0L
    }

    fun resetAfterContextLoss() {
        planCache.reset()
        vbo = 0
        vboCapacityBytes = 0
        vertexCount = 0
        uploadedSignature = 0L
        estimatedGeometryBytes = 0L
        releaseScratchBuffer()
    }

    fun clearGpuResources() {
        planCache.reset()
        deleteVbo()
        releaseScratchBuffer()
    }

    fun destroy() {
        clearGpuResources()
    }

    companion object {
        internal const val VERTEX_STRIDE_BYTES: Int = 36 // 3f pos + 4f color + 2f uv
        private const val FLOATS_PER_VERTEX: Int = VERTEX_STRIDE_BYTES / 4
        internal const val STATIC_REFRESH_INTERVAL_NANOS: Long =
            RenderMetadataOverlayBudget.STANDARD_STATIC_REFRESH_INTERVAL_NANOS
        internal const val ANIMATED_REFRESH_INTERVAL_NANOS: Long =
            RenderMetadataOverlayBudget.STANDARD_ANIMATED_REFRESH_INTERVAL_NANOS
        internal const val CAMERA_MOVE_EPSILON_METERS: Float =
            RenderMetadataOverlayPlanCache.DEFAULT_CAMERA_MOVE_EPSILON_METERS
        internal val ANIMATED_RIG_MASK: Int = RenderMetadataOverlayPlanCache.ANIMATED_RIG_MASK

        internal fun growCapacityBytes(currentCapacityBytes: Int, requiredBytes: Int): Int {
            if (requiredBytes <= currentCapacityBytes) return currentCapacityBytes
            if (currentCapacityBytes <= 0) return requiredBytes
            val doubled = (currentCapacityBytes.toLong() * 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return maxOf(requiredBytes, doubled)
        }
    }
}

internal typealias GlesRenderMetadataOverlayPlanCache = RenderMetadataOverlayPlanCache
