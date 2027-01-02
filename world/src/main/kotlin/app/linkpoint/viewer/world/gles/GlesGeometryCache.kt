package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshTangentFrames
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedGlesMeshFace
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/** Low-level OpenGL ES geometry buffer/VAO calls, injectable for pure-JVM upload failure testing. */
internal interface GlesGeometryGlOps {
    fun glGenBuffer(): Int
    fun glDeleteBuffer(bufferId: Int)
    fun glBindBuffer(target: Int, buffer: Int)
    fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int)
    fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer)
    fun glGenVertexArray(): Int
    fun glDeleteVertexArray(vaoId: Int)
    fun glBindVertexArray(vao: Int)
    fun glEnableVertexAttribArray(index: Int)
    fun glVertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int)
    fun glGetError(): Int
}

internal object DefaultGlesGeometryGlOps : GlesGeometryGlOps {
    override fun glGenBuffer(): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        return ids[0]
    }

    override fun glDeleteBuffer(bufferId: Int) {
        GLES20.glDeleteBuffers(1, intArrayOf(bufferId), 0)
    }

    override fun glBindBuffer(target: Int, buffer: Int) {
        GLES20.glBindBuffer(target, buffer)
    }

    override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
        GLES20.glBufferData(target, size, data, usage)
    }

    override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) {
        GLES20.glBufferSubData(target, offset, size, data)
    }

    override fun glGenVertexArray(): Int {
        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        return vaos[0]
    }

    override fun glDeleteVertexArray(vaoId: Int) {
        GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
    }

    override fun glBindVertexArray(vao: Int) {
        GLES30.glBindVertexArray(vao)
    }

    override fun glEnableVertexAttribArray(index: Int) {
        GLES20.glEnableVertexAttribArray(index)
    }

    override fun glVertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) {
        GLES20.glVertexAttribPointer(index, size, type, normalized, stride, offset)
    }

    override fun glGetError(): Int = GLES20.glGetError()
}

/**
 * GPU VBO + IBO buffers for one mesh face in the OpenGL ES renderer.
 *
 * Static faces use a 48-byte interleaved stride: `position(3f) + normal(3f) + uv(2f) + tangent(4f)`.
 * Rigged faces use a 56-byte interleaved stride:
 * `position(3f) + normal(3f) + uv(2f) + tangent(4f) + joints(4ub) + weights(4ub)`.
 */
class GlesMeshBuffer(
    val vbo: Int,
    val ibo: Int,
    val indexCount: Int,
    val indexType: Int,
    val vertexCount: Int,
    val faceIndex: Int,
    val isRigged: Boolean,
    var boundsCenter: Vec3,
    var boundsHalfExtents: Vec3,
    val vao: Int = 0,
    internal var wireframeTriangleIndices: IntArray? = null,
) {
    internal var wireframeIbo: Int = 0
        private set
    internal var wireframeVao: Int = 0
        private set
    internal var wireframeIndexCount: Int = 0
        private set

    internal fun wireframeGpuBytes(): Long {
        val indexStride = if (indexType == GLES20.GL_UNSIGNED_INT) 4L else 2L
        return wireframeIndexCount.toLong().coerceAtLeast(0L) * indexStride
    }

    fun estimatedGpuBytes(): Long {
        val vertexStride = if (isRigged) GlesGeometryBuilder.RIGGED_STRIDE.toLong() else GlesGeometryBuilder.STATIC_STRIDE.toLong()
        val indexStride = if (indexType == GLES20.GL_UNSIGNED_INT) 4L else 2L
        return vertexCount.toLong().coerceAtLeast(1L) * vertexStride +
            indexCount.toLong().coerceAtLeast(0L) * indexStride +
            wireframeGpuBytes()
    }

    /** Lazily builds and uploads the `GL_LINES` wireframe IBO (and ES 3.0 VAO) on first wireframe draw. */
    fun ensureWireframeBuffers(
        isEs3: Boolean,
        scratchPool: NativeBufferPool = GlesGeometryBuilder.defaultScratchPool,
    ): Boolean {
        if (wireframeIbo != 0 && wireframeIndexCount > 0) return true
        val srcTris = wireframeTriangleIndices ?: return false
        val lineIndices = WireframeEdgeIndexBuilder.buildLineIndices(srcTris, vertexCount)
        if (lineIndices.isEmpty()) return false
        val useUint = indexType == GLES20.GL_UNSIGNED_INT
        val byteCount = lineIndices.size * if (useUint) 4 else 2
        val wIbo = scratchPool.withScratch(byteCount) { buf ->
            val _ = buf.clear()
            if (useUint) {
                for (idx in lineIndices) {
                    val _ = buf.putInt(idx)
                }
            } else {
                for (idx in lineIndices) {
                    val _ = buf.putShort(idx.toShort())
                }
            }
            val _ = buf.flip()
            GlesGeometryBuilder.createElementBuffer(buf)
        }
        if (wIbo == 0) return false
        wireframeIbo = wIbo
        wireframeIndexCount = lineIndices.size
        if (isEs3 && vao != 0) {
            wireframeVao = GlesGeometryBuilder.createWireframeVao(vbo, wIbo, isRigged)
        }
        GlesGeometryBuilder.recordWireframeGpuBytesChanged()
        return true
    }

    /** Releases lazily-allocated wireframe IBO/VAO and retained CPU triangle indices when wireframe mode turns off or memory is trimmed. */
    fun destroyWireframeBuffers() {
        val hadWireframeBytes = wireframeIndexCount > 0
        wireframeTriangleIndices = null
        if (wireframeVao != 0) {
            GlesGeometryBuilder.glOps.glDeleteVertexArray(wireframeVao)
            wireframeVao = 0
        }
        if (wireframeIbo != 0) {
            GlesGeometryBuilder.glOps.glDeleteBuffer(wireframeIbo)
            wireframeIbo = 0
        }
        wireframeIndexCount = 0
        if (hadWireframeBytes) {
            GlesGeometryBuilder.recordWireframeGpuBytesChanged()
        }
    }

    fun destroy() {
        destroyWireframeBuffers()
        if (vao != 0) GlesGeometryBuilder.glOps.glDeleteVertexArray(vao)
        if (vbo != 0) GlesGeometryBuilder.glOps.glDeleteBuffer(vbo)
        if (ibo != 0) GlesGeometryBuilder.glOps.glDeleteBuffer(ibo)
    }
}

/**
 * Uploads static, dynamically updated (CPU-skinned / flex), and GPU-rigged [MeshFace]s into
 * OpenGL ES VBO/IBO pairs and handles attribute binding during draw calls.
 */
object GlesGeometryBuilder {
    const val STATIC_STRIDE: Int = 48 // 3f pos + 3f normal + 2f uv + 4f tangent
    const val RIGGED_STRIDE: Int = 56 // 3f pos + 3f normal + 2f uv + 4f tangent + 4ub joints + 4ub weights
    const val MAX_PACKED_BONE_INDEX: Int = 255
    const val MAX_USHORT_VERTICES: Int = 65535
    private const val MAX_GL_ERROR_DRAIN_COUNT: Int = 16

    @Volatile
    internal var glOps: GlesGeometryGlOps = DefaultGlesGeometryGlOps

    private val wireframeGpuBytesRevisionCounter = AtomicLong(1L)

    internal val wireframeGpuBytesRevision: Long
        get() = wireframeGpuBytesRevisionCounter.get()

    internal fun recordWireframeGpuBytesChanged() {
        val _ = wireframeGpuBytesRevisionCounter.incrementAndGet()
    }

    internal val defaultScratchPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = 2 * 1024 * 1024,
        maxTotalRetainedBytes = 4L * 1024L * 1024L,
    )

    internal val scratchPoolPooledBytes: Long
        get() = defaultScratchPool.pooledBytes

    fun releaseScratchBuffers() {
        defaultScratchPool.clear()
    }

    internal fun seedScratchPoolForTest(byteCount: Int = 8 * 1024) {
        if (byteCount > 0) {
            defaultScratchPool.release(defaultScratchPool.acquire(byteCount))
        }
    }

    fun prepareFacesForUpload(face: MeshFace, supportsUintIndices: Boolean): List<MeshFace> {
        if (face.vertexCount <= 0 || face.indices.size < 3) return emptyList()
        if (supportsUintIndices || face.vertexCount <= MAX_USHORT_VERTICES) return listOf(face)
        return splitFaceFor16BitIndices(face, MAX_USHORT_VERTICES)
    }

    /**
     * Splits a [MeshFace] whose vertex count exceeds [maxVertices] along triangle boundaries into
     * sub-faces each containing at most [maxVertices] vertices. Preserves [MeshFace.faceIndex]
     * and optional rigging attributes on every sub-face, and drops triangles with out-of-bounds
     * vertex indices rather than clamping them.
     */
    fun splitFaceFor16BitIndices(
        face: MeshFace,
        maxVertices: Int = MAX_USHORT_VERTICES,
    ): List<MeshFace> {
        require(maxVertices >= 3) { "maxVertices must be at least 3 (was $maxVertices)" }
        val srcVertCount = face.vertexCount
        if (srcVertCount <= 0 || face.indices.size < 3) return emptyList()
        if (srcVertCount <= maxVertices) return listOf(face)

        val remap = IntArray(srcVertCount) { -1 }
        val touched = IntArray(maxVertices)
        var subIndices = IntArray(minOf(face.indices.size, maxVertices * 3).coerceAtLeast(3))
        var subIndexCount = 0
        var subVertCount = 0
        val result = ArrayList<MeshFace>()

        val srcPos = face.positions
        val srcNrm = face.normals
        val srcUv = face.uvs
        val srcJoints = face.skinJoints
        val srcWeights = face.skinWeights
        val isRigged = face.isRigged
        val nrmSize = srcNrm.size
        val uvSize = srcUv.size
        val jointsSize = srcJoints?.size ?: 0
        val weightsSize = srcWeights?.size ?: 0

        fun flush() {
            if (subIndexCount == 0) return
            val positions = FloatArray(subVertCount * 3)
            val normals = FloatArray(subVertCount * 3)
            val uvs = FloatArray(subVertCount * 2)
            val joints = if (isRigged) IntArray(subVertCount * 4) else null
            val weights = if (isRigged) FloatArray(subVertCount * 4) else null

            for (k in 0 until subVertCount) {
                val src = touched[k]
                val sp3 = src * 3
                val dp3 = k * 3
                positions[dp3] = srcPos[sp3]
                positions[dp3 + 1] = srcPos[sp3 + 1]
                positions[dp3 + 2] = srcPos[sp3 + 2]

                if (sp3 + 2 < nrmSize) {
                    normals[dp3] = srcNrm[sp3]
                    normals[dp3 + 1] = srcNrm[sp3 + 1]
                    normals[dp3 + 2] = srcNrm[sp3 + 2]
                } else {
                    normals[dp3] = 0f
                    normals[dp3 + 1] = 0f
                    normals[dp3 + 2] = 1f
                }

                val su2 = src * 2
                val du2 = k * 2
                if (su2 + 1 < uvSize) {
                    uvs[du2] = srcUv[su2]
                    uvs[du2 + 1] = srcUv[su2 + 1]
                }

                if (joints != null && weights != null && srcJoints != null && srcWeights != null) {
                    val s4 = src * 4
                    val d4 = k * 4
                    for (j in 0 until 4) {
                        joints[d4 + j] = if (s4 + j < jointsSize) srcJoints[s4 + j] else 0
                        weights[d4 + j] = if (s4 + j < weightsSize) srcWeights[s4 + j] else 0f
                    }
                }
                remap[src] = -1
            }

            result += MeshFace(
                faceIndex = face.faceIndex,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = subIndices.copyOf(subIndexCount),
                skinJoints = joints,
                skinWeights = weights,
            )
            subVertCount = 0
            subIndexCount = 0
        }

        fun mapVertex(src: Int): Int {
            val existing = remap[src]
            if (existing >= 0) return existing
            val local = subVertCount++
            remap[src] = local
            touched[local] = src
            return local
        }

        val indices = face.indices
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            t += 3
            if (i0 !in 0 until srcVertCount || i1 !in 0 until srcVertCount || i2 !in 0 until srcVertCount) {
                continue
            }
            var needed = 0
            if (remap[i0] < 0) needed++
            if (i1 != i0 && remap[i1] < 0) needed++
            if (i2 != i0 && i2 != i1 && remap[i2] < 0) needed++
            if (subVertCount + needed > maxVertices && subIndexCount > 0) {
                flush()
            }
            val m0 = mapVertex(i0)
            val m1 = mapVertex(i1)
            val m2 = mapVertex(i2)
            if (subIndexCount + 3 > subIndices.size) {
                subIndices = subIndices.copyOf(maxOf(subIndices.size * 2, subIndexCount + 3))
            }
            subIndices[subIndexCount++] = m0
            subIndices[subIndexCount++] = m1
            subIndices[subIndexCount++] = m2
        }
        flush()
        return result
    }

    fun packStatic(
        face: MeshFace,
        isEs3: Boolean = true,
        supportsUintIndices: Boolean = isEs3,
    ): PackedGlesMeshFace? {
        val n = face.vertexCount
        if (n <= 0 || face.indices.size < 3) return null
        val (idxBuf, useUint, indexCount) = packIndexBuffer(face, supportsUintIndices) ?: return null
        val (vertBuf, center, half) = packStaticVertices(face)
        return PackedGlesMeshFace(
            faceIndex = face.faceIndex,
            vertexCount = n,
            indexCount = indexCount,
            isRigged = false,
            useUintIndices = useUint,
            vertexBuffer = vertBuf,
            indexBuffer = idxBuf,
            boundsCenter = center,
            boundsHalfExtents = half,
        )
    }

    fun packStaticFaces(
        face: MeshFace,
        isEs3: Boolean = true,
        supportsUintIndices: Boolean = isEs3,
    ): List<PackedGlesMeshFace> = prepareFacesForUpload(face, supportsUintIndices).mapNotNull { subFace ->
        packStatic(subFace, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
    }

    fun packRigged(
        face: MeshFace,
        maxBoneIndex: Int,
        isEs3: Boolean = true,
        supportsUintIndices: Boolean = isEs3,
    ): PackedGlesMeshFace? {
        val n = face.vertexCount
        if (n <= 0 || face.indices.size < 3) return null
        val (idxBuf, useUint, indexCount) = packIndexBuffer(face, supportsUintIndices) ?: return null
        val data = ByteBuffer.allocateDirect(n * RIGGED_STRIDE).order(ByteOrder.nativeOrder())
        val (center, half) = fillRiggedVertices(face, maxBoneIndex, data)
        return PackedGlesMeshFace(
            faceIndex = face.faceIndex,
            vertexCount = n,
            indexCount = indexCount,
            isRigged = true,
            useUintIndices = useUint,
            vertexBuffer = data,
            indexBuffer = idxBuf,
            boundsCenter = center,
            boundsHalfExtents = half,
        )
    }

    fun packRiggedFaces(
        face: MeshFace,
        maxBoneIndex: Int,
        isEs3: Boolean = true,
        supportsUintIndices: Boolean = isEs3,
    ): List<PackedGlesMeshFace> = prepareFacesForUpload(face, supportsUintIndices).mapNotNull { subFace ->
        packRigged(subFace, maxBoneIndex, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
    }

    fun uploadPacked(
        packed: PackedGlesMeshFace,
        dynamicUsage: Boolean = false,
        isEs3: Boolean = packed.useUintIndices,
        retainWireframeIndices: Boolean = false,
    ): GlesMeshBuffer? {
        val usage = if (dynamicUsage) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW
        val vbo = createBuffer(
            GLES20.GL_ARRAY_BUFFER,
            packed.vertexBuffer.duplicate().order(ByteOrder.nativeOrder()),
            usage,
        )
        if (vbo == 0) return null
        val ibo = createBuffer(
            GLES20.GL_ELEMENT_ARRAY_BUFFER,
            packed.indexBuffer.duplicate().order(ByteOrder.nativeOrder()),
            GLES20.GL_STATIC_DRAW,
        )
        if (ibo == 0) {
            glOps.glDeleteBuffer(vbo)
            return null
        }
        val vao = if (isEs3) createVao(vbo, ibo, packed.isRigged) else 0
        return GlesMeshBuffer(
            vbo = vbo,
            ibo = ibo,
            indexCount = packed.indexCount,
            indexType = if (packed.useUintIndices) GLES20.GL_UNSIGNED_INT else GLES20.GL_UNSIGNED_SHORT,
            vertexCount = packed.vertexCount,
            faceIndex = packed.faceIndex,
            isRigged = packed.isRigged,
            boundsCenter = packed.boundsCenter,
            boundsHalfExtents = packed.boundsHalfExtents,
            vao = vao,
            wireframeTriangleIndices = resolveRetainedWireframeIndices(
                retainWireframeIndices = retainWireframeIndices,
                indexBuffer = packed.indexBuffer,
                indexCount = packed.indexCount,
                useUintIndices = packed.useUintIndices,
            ),
        )
    }

    fun uploadStatic(
        face: MeshFace,
        dynamicUsage: Boolean = false,
        isEs3: Boolean = true,
        scratchPool: NativeBufferPool? = null,
        supportsUintIndices: Boolean = isEs3,
        retainWireframeIndices: Boolean = false,
    ): GlesMeshBuffer? {
        if (scratchPool == null) {
            return packStatic(face, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                ?.let {
                    uploadPacked(
                        it,
                        dynamicUsage = dynamicUsage,
                        isEs3 = isEs3,
                        retainWireframeIndices = retainWireframeIndices,
                    )
                }
        }
        val n = face.vertexCount
        if (n <= 0 || face.indices.size < 3) return null
        val useUint = supportsUintIndices && n > MAX_USHORT_VERTICES
        val vertBytes = n * STATIC_STRIDE
        val idxBytes = face.indices.size * if (useUint) 4 else 2
        val vertBuf = scratchPool.acquire(vertBytes)
        val idxBuf = scratchPool.acquire(idxBytes)
        return try {
            val writtenIndices = fillIndexBuffer(face, useUint, idxBuf)
            if (writtenIndices <= 0) return null
            val (center, half) = packStaticVerticesInto(face, vertBuf)
            val usage = if (dynamicUsage) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW
            val vbo = createBuffer(GLES20.GL_ARRAY_BUFFER, vertBuf, usage)
            if (vbo == 0) return null
            val ibo = createBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, idxBuf, GLES20.GL_STATIC_DRAW)
            if (ibo == 0) {
                glOps.glDeleteBuffer(vbo)
                return null
            }
            val vao = if (isEs3) createVao(vbo, ibo, isRigged = false) else 0
            GlesMeshBuffer(
                vbo = vbo,
                ibo = ibo,
                indexCount = writtenIndices,
                indexType = if (useUint) GLES20.GL_UNSIGNED_INT else GLES20.GL_UNSIGNED_SHORT,
                vertexCount = n,
                faceIndex = face.faceIndex,
                isRigged = false,
                boundsCenter = center,
                boundsHalfExtents = half,
                vao = vao,
                wireframeTriangleIndices = resolveRetainedWireframeIndices(retainWireframeIndices, face.indices),
            )
        } finally {
            scratchPool.release(idxBuf)
            scratchPool.release(vertBuf)
        }
    }

    fun uploadStaticFaces(
        face: MeshFace,
        dynamicUsage: Boolean = false,
        isEs3: Boolean = true,
        scratchPool: NativeBufferPool? = null,
        supportsUintIndices: Boolean = isEs3,
        retainWireframeIndices: Boolean = false,
    ): List<GlesMeshBuffer> = prepareFacesForUpload(face, supportsUintIndices).mapNotNull { subFace ->
        uploadStatic(
            subFace,
            dynamicUsage = dynamicUsage,
            isEs3 = isEs3,
            scratchPool = scratchPool,
            supportsUintIndices = supportsUintIndices,
            retainWireframeIndices = retainWireframeIndices,
        )
    }

    fun uploadRigged(
        face: MeshFace,
        maxBoneIndex: Int,
        dynamicUsage: Boolean = false,
        isEs3: Boolean = true,
        scratchPool: NativeBufferPool? = null,
        supportsUintIndices: Boolean = isEs3,
        retainWireframeIndices: Boolean = false,
    ): GlesMeshBuffer? {
        if (scratchPool == null) {
            return packRigged(face, maxBoneIndex, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                ?.let {
                    uploadPacked(
                        it,
                        dynamicUsage = dynamicUsage,
                        isEs3 = isEs3,
                        retainWireframeIndices = retainWireframeIndices,
                    )
                }
        }
        val n = face.vertexCount
        if (n <= 0 || face.indices.size < 3) return null
        val useUint = supportsUintIndices && n > MAX_USHORT_VERTICES
        val vertBytes = n * RIGGED_STRIDE
        val idxBytes = face.indices.size * if (useUint) 4 else 2
        val vertBuf = scratchPool.acquire(vertBytes)
        val idxBuf = scratchPool.acquire(idxBytes)
        return try {
            val writtenIndices = fillIndexBuffer(face, useUint, idxBuf)
            if (writtenIndices <= 0) return null
            val (center, half) = fillRiggedVertices(face, maxBoneIndex, vertBuf)
            val usage = if (dynamicUsage) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW
            val vbo = createBuffer(GLES20.GL_ARRAY_BUFFER, vertBuf, usage)
            if (vbo == 0) return null
            val ibo = createBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, idxBuf, GLES20.GL_STATIC_DRAW)
            if (ibo == 0) {
                glOps.glDeleteBuffer(vbo)
                return null
            }
            val vao = if (isEs3) createVao(vbo, ibo, isRigged = true) else 0
            GlesMeshBuffer(
                vbo = vbo,
                ibo = ibo,
                indexCount = writtenIndices,
                indexType = if (useUint) GLES20.GL_UNSIGNED_INT else GLES20.GL_UNSIGNED_SHORT,
                vertexCount = n,
                faceIndex = face.faceIndex,
                isRigged = true,
                boundsCenter = center,
                boundsHalfExtents = half,
                vao = vao,
                wireframeTriangleIndices = resolveRetainedWireframeIndices(retainWireframeIndices, face.indices),
            )
        } finally {
            scratchPool.release(idxBuf)
            scratchPool.release(vertBuf)
        }
    }

    fun uploadRiggedFaces(
        face: MeshFace,
        maxBoneIndex: Int,
        dynamicUsage: Boolean = false,
        isEs3: Boolean = true,
        scratchPool: NativeBufferPool? = null,
        supportsUintIndices: Boolean = isEs3,
        retainWireframeIndices: Boolean = false,
    ): List<GlesMeshBuffer> = prepareFacesForUpload(face, supportsUintIndices).mapNotNull { subFace ->
        uploadRigged(
            subFace,
            maxBoneIndex,
            dynamicUsage = dynamicUsage,
            isEs3 = isEs3,
            scratchPool = scratchPool,
            supportsUintIndices = supportsUintIndices,
            retainWireframeIndices = retainWireframeIndices,
        )
    }

    /** Re-upload morphed bind-pose vertices into an existing rigged VBO via buffer orphaning using a pooled staging slab. */
    fun updateRiggedVertices(
        buffer: GlesMeshBuffer,
        face: MeshFace,
        maxBoneIndex: Int,
        scratchPool: NativeBufferPool? = defaultScratchPool,
    ): Boolean {
        if (!buffer.isRigged || buffer.vbo == 0 || face.vertexCount != buffer.vertexCount || face.vertexCount <= 0) return false
        val pool = scratchPool ?: defaultScratchPool
        return pool.withScratch(face.vertexCount * RIGGED_STRIDE) { vertBuf ->
            val (center, half) = fillRiggedVertices(face, maxBoneIndex, vertBuf)
            val byteCount = vertBuf.remaining()
            val uploadError = runCheckedBufferUpload(GLES20.GL_ARRAY_BUFFER, buffer.vbo) {
                glOps.glBufferData(GLES20.GL_ARRAY_BUFFER, byteCount, null, GLES20.GL_STREAM_DRAW)
                glOps.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, byteCount, vertBuf)
            }
            if (uploadError != GLES20.GL_NO_ERROR) {
                return@withScratch false
            }
            buffer.boundsCenter = center
            buffer.boundsHalfExtents = half
            true
        }
    }

    /** Re-upload CPU-skinned or flex vertex positions/normals into an existing static VBO via buffer orphaning using a pooled staging slab. */
    fun updateStaticVertices(
        buffer: GlesMeshBuffer,
        face: MeshFace,
        scratchPool: NativeBufferPool? = defaultScratchPool,
    ): Boolean {
        if (buffer.isRigged || buffer.vbo == 0 || face.vertexCount != buffer.vertexCount || face.vertexCount <= 0) return false
        val pool = scratchPool ?: defaultScratchPool
        return pool.withScratch(face.vertexCount * STATIC_STRIDE) { vertBuf ->
            val (center, half) = packStaticVerticesInto(face, vertBuf)
            val byteCount = vertBuf.remaining()
            val uploadError = runCheckedBufferUpload(GLES20.GL_ARRAY_BUFFER, buffer.vbo) {
                glOps.glBufferData(GLES20.GL_ARRAY_BUFFER, byteCount, null, GLES20.GL_STREAM_DRAW)
                glOps.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, byteCount, vertBuf)
            }
            if (uploadError != GLES20.GL_NO_ERROR) {
                return@withScratch false
            }
            buffer.boundsCenter = center
            buffer.boundsHalfExtents = half
            true
        }
    }

    /**
     * Allocation-free variant of [updateStaticVertices] that packs deformed vertex arrays directly
     * into a pooled staging slab, writes `[minX, minY, minZ, maxX, maxY, maxZ]` into
     * [outBoundsMinMax] without allocating `MeshFace` or `Pair`, and refreshes
     * [GlesMeshBuffer.boundsCenter] and [GlesMeshBuffer.boundsHalfExtents] on successful upload
     * (skipping `Vec3` allocation when the bounds are unchanged).
     */
    fun updateStaticVertices(
        buffer: GlesMeshBuffer,
        vertexCount: Int,
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        outBoundsMinMax: FloatArray,
        scratchPool: NativeBufferPool? = defaultScratchPool,
        indices: IntArray? = null,
        tangentsScratch: FloatArray? = null,
        bitangentsScratch: FloatArray? = null,
    ): Boolean {
        if (buffer.isRigged || buffer.vbo == 0 || vertexCount != buffer.vertexCount || vertexCount <= 0) return false
        val pool = scratchPool ?: defaultScratchPool
        return pool.withScratch(vertexCount * STATIC_STRIDE) { vertBuf ->
            packStaticVerticesInto(
                vertexCount = vertexCount,
                positions = positions,
                normals = normals,
                uvs = uvs,
                out = vertBuf,
                outBoundsMinMax = outBoundsMinMax,
                indices = indices,
                tangentsScratch = tangentsScratch,
                bitangentsScratch = bitangentsScratch,
            )
            val byteCount = vertBuf.remaining()
            val uploadError = runCheckedBufferUpload(GLES20.GL_ARRAY_BUFFER, buffer.vbo) {
                glOps.glBufferData(GLES20.GL_ARRAY_BUFFER, byteCount, null, GLES20.GL_STREAM_DRAW)
                glOps.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, byteCount, vertBuf)
            }
            if (uploadError != GLES20.GL_NO_ERROR) {
                return@withScratch false
            }
            val minX = outBoundsMinMax[0]
            val minY = outBoundsMinMax[1]
            val minZ = outBoundsMinMax[2]
            val maxX = outBoundsMinMax[3]
            val maxY = outBoundsMinMax[4]
            val maxZ = outBoundsMinMax[5]
            val centerX = (minX + maxX) * 0.5f
            val centerY = (minY + maxY) * 0.5f
            val centerZ = (minZ + maxZ) * 0.5f
            val halfX = ((maxX - minX) * 0.5f).coerceAtLeast(1e-4f)
            val halfY = ((maxY - minY) * 0.5f).coerceAtLeast(1e-4f)
            val halfZ = ((maxZ - minZ) * 0.5f).coerceAtLeast(1e-4f)
            val prevCenter = buffer.boundsCenter
            if (prevCenter.x != centerX || prevCenter.y != centerY || prevCenter.z != centerZ) {
                buffer.boundsCenter = Vec3(centerX, centerY, centerZ)
            }
            val prevHalf = buffer.boundsHalfExtents
            if (prevHalf.x != halfX || prevHalf.y != halfY || prevHalf.z != halfZ) {
                buffer.boundsHalfExtents = Vec3(halfX, halfY, halfZ)
            }
            true
        }
    }

    /**
     * Bind [buffer]'s ES 3.0 VAO without mutating it and issue `GLES30.glDrawElementsInstanced`
     * for [instanceCount] instances.
     *
     * Returns `true` when the instanced draw was issued, or `false` if [buffer] lacks a VAO or
     * [instanceCount] is non-positive so callers can fall back to [drawMesh].
     */
    fun drawMeshInstanced(
        buffer: GlesMeshBuffer,
        instanceCount: Int,
        wireframe: Boolean = false,
    ): Boolean {
        if (buffer.vao == 0 || instanceCount <= 0) return false
        if (wireframe && buffer.ensureWireframeBuffers(isEs3 = true) && buffer.wireframeVao != 0) {
            GLES30.glBindVertexArray(buffer.wireframeVao)
            GLES30.glDrawElementsInstanced(
                GLES20.GL_LINES,
                buffer.wireframeIndexCount,
                buffer.indexType,
                0,
                instanceCount,
            )
            GLES30.glBindVertexArray(0)
            return true
        }
        GLES30.glBindVertexArray(buffer.vao)
        GLES30.glDrawElementsInstanced(
            GLES20.GL_TRIANGLES,
            buffer.indexCount,
            buffer.indexType,
            0,
            instanceCount,
        )
        GLES30.glBindVertexArray(0)
        return true
    }

    /** Bind [buffer]'s VAO (ES 3.0) or VBO/IBO (ES 2.0 fallback) and issue `glDrawElements`. */
    fun drawMesh(
        program: GlesProgram,
        buffer: GlesMeshBuffer,
        wireframe: Boolean = false,
    ) {
        val drawWireframe = wireframe && buffer.ensureWireframeBuffers(isEs3 = buffer.vao != 0)
        val mode = if (drawWireframe) GLES20.GL_LINES else GLES20.GL_TRIANGLES
        val activeCount = if (drawWireframe) buffer.wireframeIndexCount else buffer.indexCount
        val activeIbo = if (drawWireframe) buffer.wireframeIbo else buffer.ibo
        val activeVao = if (drawWireframe) buffer.wireframeVao else buffer.vao

        if (activeVao != 0) {
            GLES30.glBindVertexArray(activeVao)
            GLES20.glDrawElements(mode, activeCount, buffer.indexType, 0)
            GLES30.glBindVertexArray(0)
            return
        }

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.vbo)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, activeIbo)

        bindNonVaoVertexAttributes(program, buffer.isRigged)

        GLES20.glDrawElements(mode, activeCount, buffer.indexType, 0)

        val locPos = program.aPositionLoc
        val locNrm = program.aNormalLoc
        val locUv = program.aUvLoc
        val locTan = program.aTangentLoc
        val locJoints = if (buffer.isRigged) program.aJointsLoc else -1
        val locWeights = if (buffer.isRigged) program.aWeightsLoc else -1
        if (locWeights >= 0) GLES20.glDisableVertexAttribArray(locWeights)
        if (locJoints >= 0) GLES20.glDisableVertexAttribArray(locJoints)
        if (locTan >= 0) GLES20.glDisableVertexAttribArray(locTan)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        if (locNrm >= 0) GLES20.glDisableVertexAttribArray(locNrm)
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    internal fun bindNonVaoVertexAttributes(
        program: GlesProgram,
        isRigged: Boolean,
    ) {
        val stride = if (isRigged) RIGGED_STRIDE else STATIC_STRIDE
        val locPos = program.aPositionLoc
        val locNrm = program.aNormalLoc
        val locUv = program.aUvLoc
        val locTan = program.aTangentLoc
        val locJoints = if (isRigged) program.aJointsLoc else -1
        val locWeights = if (isRigged) program.aWeightsLoc else -1

        if (locPos >= 0) {
            glOps.glEnableVertexAttribArray(locPos)
            glOps.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, stride, 0)
        }
        if (locNrm >= 0) {
            glOps.glEnableVertexAttribArray(locNrm)
            glOps.glVertexAttribPointer(locNrm, 3, GLES20.GL_FLOAT, false, stride, 12)
        }
        if (locUv >= 0) {
            glOps.glEnableVertexAttribArray(locUv)
            glOps.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, stride, 24)
        }
        if (locTan >= 0) {
            glOps.glEnableVertexAttribArray(locTan)
            glOps.glVertexAttribPointer(locTan, 4, GLES20.GL_FLOAT, false, stride, 32)
        }
        if (locJoints >= 0) {
            glOps.glEnableVertexAttribArray(locJoints)
            glOps.glVertexAttribPointer(locJoints, 4, GLES20.GL_UNSIGNED_BYTE, false, stride, 48)
        }
        if (locWeights >= 0) {
            glOps.glEnableVertexAttribArray(locWeights)
            glOps.glVertexAttribPointer(locWeights, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 52)
        }
    }

    internal fun createElementBuffer(data: ByteBuffer): Int = createBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, data, GLES20.GL_STATIC_DRAW)

    internal fun createWireframeVao(vbo: Int, ibo: Int, isRigged: Boolean): Int = createVao(vbo, ibo, isRigged)

    internal fun resolveRetainedWireframeIndices(
        retainWireframeIndices: Boolean,
        indexBuffer: ByteBuffer,
        indexCount: Int,
        useUintIndices: Boolean,
    ): IntArray? = if (retainWireframeIndices) {
        extractIndices(indexBuffer, indexCount, useUintIndices)
    } else {
        null
    }

    internal fun resolveRetainedWireframeIndices(
        retainWireframeIndices: Boolean,
        indices: IntArray,
    ): IntArray? = if (retainWireframeIndices) indices else null

    private fun extractIndices(indexBuffer: ByteBuffer, indexCount: Int, useUintIndices: Boolean): IntArray {
        if (indexCount <= 0) return IntArray(0)
        val src = indexBuffer.duplicate().order(ByteOrder.nativeOrder())
        src.position(0)
        val stride = if (useUintIndices) 4 else 2
        val safeCount = minOf(indexCount, src.capacity() / stride)
        val out = IntArray(safeCount)
        if (useUintIndices) {
            for (k in 0 until safeCount) out[k] = src.int
        } else {
            for (k in 0 until safeCount) out[k] = src.short.toInt() and 0xFFFF
        }
        return out
    }

    private fun createVao(vbo: Int, ibo: Int, isRigged: Boolean): Int {
        val vao = glOps.glGenVertexArray()
        if (vao == 0) return 0
        val stride = if (isRigged) RIGGED_STRIDE else STATIC_STRIDE
        glOps.glBindVertexArray(vao)
        glOps.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        glOps.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo)

        glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_POSITION)
        glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_POSITION, 3, GLES20.GL_FLOAT, false, stride, 0)
        glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_NORMAL)
        glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_NORMAL, 3, GLES20.GL_FLOAT, false, stride, 12)
        glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_UV)
        glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_UV, 2, GLES20.GL_FLOAT, false, stride, 24)
        glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_TANGENT)
        glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_TANGENT, 4, GLES20.GL_FLOAT, false, stride, 32)
        if (isRigged) {
            glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_JOINTS)
            glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_JOINTS, 4, GLES20.GL_UNSIGNED_BYTE, false, stride, 48)
            glOps.glEnableVertexAttribArray(GlesShaderCatalog.ATTR_WEIGHTS)
            glOps.glVertexAttribPointer(GlesShaderCatalog.ATTR_WEIGHTS, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 52)
        }

        // Unbind VAO BEFORE unbinding GL_ELEMENT_ARRAY_BUFFER so the VAO retains the IBO attachment.
        glOps.glBindVertexArray(0)
        glOps.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        glOps.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        return vao
    }

    internal fun quantizeBoneWeightsToBytes(
        w0In: Float,
        w1In: Float,
        w2In: Float,
        w3In: Float,
        out: ByteArray,
        offset: Int = 0,
    ) {
        val w0 = if (w0In.isFinite() && w0In > 0f) w0In else 0f
        val w1 = if (w1In.isFinite() && w1In > 0f) w1In else 0f
        val w2 = if (w2In.isFinite() && w2In > 0f) w2In else 0f
        val w3 = if (w3In.isFinite() && w3In > 0f) w3In else 0f
        val sum = w0 + w1 + w2 + w3
        if (!sum.isFinite() || sum <= 1e-5f) {
            out[offset] = 255.toByte()
            out[offset + 1] = 0
            out[offset + 2] = 0
            out[offset + 3] = 0
            return
        }
        val scale = 255f / sum
        val s0 = w0 * scale
        val s1 = w1 * scale
        val s2 = w2 * scale
        val s3 = w3 * scale
        var q0 = floor(s0).toInt().coerceIn(0, 255)
        var q1 = floor(s1).toInt().coerceIn(0, 255)
        var q2 = floor(s2).toInt().coerceIn(0, 255)
        var q3 = floor(s3).toInt().coerceIn(0, 255)
        var f0 = s0 - q0
        var f1 = s1 - q1
        var f2 = s2 - q2
        var f3 = s3 - q3
        var rem = 255 - (q0 + q1 + q2 + q3)
        while (rem > 0) {
            var bestIdx = -1
            var bestFrac = -1f
            if (q0 < 255 && f0 > bestFrac) {
                bestFrac = f0
                bestIdx = 0
            }
            if (q1 < 255 && f1 > bestFrac) {
                bestFrac = f1
                bestIdx = 1
            }
            if (q2 < 255 && f2 > bestFrac) {
                bestFrac = f2
                bestIdx = 2
            }
            if (q3 < 255 && f3 > bestFrac) {
                bestIdx = 3
            }
            when (bestIdx) {
                0 -> {
                    q0++
                    f0 = -1f
                }

                1 -> {
                    q1++
                    f1 = -1f
                }

                2 -> {
                    q2++
                    f2 = -1f
                }

                3 -> {
                    q3++
                    f3 = -1f
                }

                else -> break
            }
            rem--
        }
        while (rem < 0) {
            var bestIdx = -1
            var bestQ = 0
            if (q0 > bestQ) {
                bestQ = q0
                bestIdx = 0
            }
            if (q1 > bestQ) {
                bestQ = q1
                bestIdx = 1
            }
            if (q2 > bestQ) {
                bestQ = q2
                bestIdx = 2
            }
            if (q3 > bestQ) {
                bestIdx = 3
            }
            when (bestIdx) {
                0 -> q0--
                1 -> q1--
                2 -> q2--
                3 -> q3--
                else -> break
            }
            rem++
        }
        out[offset] = q0.toByte()
        out[offset + 1] = q1.toByte()
        out[offset + 2] = q2.toByte()
        out[offset + 3] = q3.toByte()
    }

    private fun writeVertexTangentVec4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        tangents: FloatArray?,
        bitangents: FloatArray?,
        vec3Offset: Int,
        out: ByteBuffer,
    ) {
        val nLenSq = nxIn * nxIn + nyIn * nyIn + nzIn * nzIn
        val nx: Float
        val ny: Float
        val nz: Float
        if (nLenSq.isFinite() && nLenSq > 1e-12f) {
            val invN = 1f / sqrt(nLenSq)
            nx = nxIn * invN
            ny = nyIn * invN
            nz = nzIn * invN
        } else {
            nx = 0f
            ny = 0f
            nz = 1f
        }
        if (tangents != null && bitangents != null) {
            val txIn = tangents[vec3Offset]
            val tyIn = tangents[vec3Offset + 1]
            val tzIn = tangents[vec3Offset + 2]
            val nDotT = nx * txIn + ny * tyIn + nz * tzIn
            val otx = txIn - nx * nDotT
            val oty = tyIn - ny * nDotT
            val otz = tzIn - nz * nDotT
            val tLenSq = otx * otx + oty * oty + otz * otz
            if (tLenSq.isFinite() && tLenSq > 1e-12f) {
                val invT = 1f / sqrt(tLenSq)
                val tx = otx * invT
                val ty = oty * invT
                val tz = otz * invT
                val cx = ny * tz - nz * ty
                val cy = nz * tx - nx * tz
                val cz = nx * ty - ny * tx
                val handedness = if (
                    cx * bitangents[vec3Offset] +
                    cy * bitangents[vec3Offset + 1] +
                    cz * bitangents[vec3Offset + 2] < 0f
                ) {
                    -1f
                } else {
                    1f
                }
                out.putFloat(tx).putFloat(ty).putFloat(tz).putFloat(handedness)
                return
            }
        }
        var tx: Float
        var ty: Float
        var tz: Float
        if (abs(nz) < 0.999f) {
            tx = -ny
            ty = nx
            tz = 0f
        } else {
            tx = 0f
            ty = -nz
            tz = ny
        }
        val tLen = sqrt(tx * tx + ty * ty + tz * tz)
        if (tLen > 1e-6f) {
            val invT = 1f / tLen
            tx *= invT
            ty *= invT
            tz *= invT
        } else {
            tx = 1f
            ty = 0f
            tz = 0f
        }
        out.putFloat(tx).putFloat(ty).putFloat(tz).putFloat(1f)
    }

    internal fun packStaticVerticesInto(
        vertexCount: Int,
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        out: ByteBuffer,
        outBoundsMinMax: FloatArray,
        indices: IntArray? = null,
        tangentsScratch: FloatArray? = null,
        bitangentsScratch: FloatArray? = null,
    ) {
        require(outBoundsMinMax.size >= 6) {
            "outBoundsMinMax too small: ${outBoundsMinMax.size} < 6"
        }
        out.clear()
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        val nrmSize = normals.size
        val uvSize = uvs.size
        val floatCount = vertexCount * 3
        val hasUvTriangles = indices != null &&
            indices.size >= 3 &&
            positions.size >= floatCount &&
            uvSize >= vertexCount * 2
        var tangents: FloatArray? = null
        var bitangents: FloatArray? = null
        if (hasUvTriangles) {
            val tBuf = if (tangentsScratch != null && tangentsScratch.size >= floatCount) {
                tangentsScratch
            } else {
                FloatArray(floatCount)
            }
            val bBuf = if (bitangentsScratch != null && bitangentsScratch.size >= floatCount) {
                bitangentsScratch
            } else {
                FloatArray(floatCount)
            }
            MeshTangentFrames.accumulateUvTangentsInto(
                vertexCount = vertexCount,
                positions = positions,
                uvs = uvs,
                indices = indices,
                outTangents = tBuf,
                outBitangents = bBuf,
            )
            tangents = tBuf
            bitangents = bBuf
        }
        for (i in 0 until vertexCount) {
            val p3 = i * 3
            val px = positions[p3]
            val py = positions[p3 + 1]
            val pz = positions[p3 + 2]
            val nx = if (p3 + 2 < nrmSize) normals[p3] else 0f
            val ny = if (p3 + 2 < nrmSize) normals[p3 + 1] else 0f
            val nz = if (p3 + 2 < nrmSize) normals[p3 + 2] else 1f
            val u2 = i * 2
            val u = if (u2 + 1 < uvSize) uvs[u2] else 0f
            val v = if (u2 + 1 < uvSize) uvs[u2 + 1] else 0f
            out.putFloat(px).putFloat(py).putFloat(pz)
            out.putFloat(nx).putFloat(ny).putFloat(nz)
            out.putFloat(u).putFloat(v)
            writeVertexTangentVec4(nx, ny, nz, tangents, bitangents, p3, out)
            if (px < minX) minX = px
            if (py < minY) minY = py
            if (pz < minZ) minZ = pz
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
            if (pz > maxZ) maxZ = pz
        }
        out.flip()
        outBoundsMinMax[0] = minX
        outBoundsMinMax[1] = minY
        outBoundsMinMax[2] = minZ
        outBoundsMinMax[3] = maxX
        outBoundsMinMax[4] = maxY
        outBoundsMinMax[5] = maxZ
    }

    internal fun packStaticVerticesInto(face: MeshFace, out: ByteBuffer): Pair<Vec3, Vec3> {
        val bounds = FloatArray(6)
        packStaticVerticesInto(
            vertexCount = face.vertexCount,
            positions = face.positions,
            normals = face.normals,
            uvs = face.uvs,
            out = out,
            outBoundsMinMax = bounds,
            indices = face.indices,
        )
        val minX = bounds[0]
        val minY = bounds[1]
        val minZ = bounds[2]
        val maxX = bounds[3]
        val maxY = bounds[4]
        val maxZ = bounds[5]
        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val half = Vec3(
            ((maxX - minX) * 0.5f).coerceAtLeast(1e-4f),
            ((maxY - minY) * 0.5f).coerceAtLeast(1e-4f),
            ((maxZ - minZ) * 0.5f).coerceAtLeast(1e-4f),
        )
        return center to half
    }

    private fun packStaticVertices(face: MeshFace): Triple<ByteBuffer, Vec3, Vec3> {
        val n = face.vertexCount
        val data = ByteBuffer.allocateDirect(n * STATIC_STRIDE).order(ByteOrder.nativeOrder())
        val (center, half) = packStaticVerticesInto(face, data)
        return Triple(data, center, half)
    }

    internal fun fillRiggedVertices(face: MeshFace, maxBoneIndex: Int, data: ByteBuffer): Pair<Vec3, Vec3> {
        val n = face.vertexCount
        data.clear()
        val joints = face.skinJoints
        val weights = face.skinWeights
        val clampMax = maxBoneIndex.coerceIn(0, MAX_PACKED_BONE_INDEX)
        val floatCount = n * 3
        val hasUvTriangles = face.indices.size >= 3 &&
            face.positions.size >= floatCount &&
            face.uvs.size >= n * 2
        var tangents: FloatArray? = null
        var bitangents: FloatArray? = null
        if (hasUvTriangles) {
            val tBuf = FloatArray(floatCount)
            val bBuf = FloatArray(floatCount)
            MeshTangentFrames.accumulateUvTangentsInto(
                vertexCount = n,
                positions = face.positions,
                uvs = face.uvs,
                indices = face.indices,
                outTangents = tBuf,
                outBitangents = bBuf,
            )
            tangents = tBuf
            bitangents = bBuf
        }
        val quantizedWeights = ByteArray(4)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (i in 0 until n) {
            val p3 = i * 3
            val px = face.positions[p3]
            val py = face.positions[p3 + 1]
            val pz = face.positions[p3 + 2]
            val nx = face.normals.getOrElse(p3) { 0f }
            val ny = face.normals.getOrElse(p3 + 1) { 0f }
            val nz = face.normals.getOrElse(p3 + 2) { 1f }
            val u = face.uvs.getOrElse(i * 2) { 0f }
            val v = face.uvs.getOrElse(i * 2 + 1) { 0f }

            val base = i * 4
            val j0 = (joints?.getOrNull(base) ?: 0).coerceIn(0, clampMax).toByte()
            val j1 = (joints?.getOrNull(base + 1) ?: 0).coerceIn(0, clampMax).toByte()
            val j2 = (joints?.getOrNull(base + 2) ?: 0).coerceIn(0, clampMax).toByte()
            val j3 = (joints?.getOrNull(base + 3) ?: 0).coerceIn(0, clampMax).toByte()

            quantizeBoneWeightsToBytes(
                w0In = weights?.getOrNull(base) ?: 0f,
                w1In = weights?.getOrNull(base + 1) ?: 0f,
                w2In = weights?.getOrNull(base + 2) ?: 0f,
                w3In = weights?.getOrNull(base + 3) ?: 0f,
                out = quantizedWeights,
                offset = 0,
            )

            data.putFloat(px).putFloat(py).putFloat(pz)
            data.putFloat(nx).putFloat(ny).putFloat(nz)
            data.putFloat(u).putFloat(v)
            writeVertexTangentVec4(nx, ny, nz, tangents, bitangents, p3, data)
            data.put(j0).put(j1).put(j2).put(j3)
            data.put(quantizedWeights[0]).put(quantizedWeights[1]).put(quantizedWeights[2]).put(quantizedWeights[3])

            if (px < minX) minX = px
            if (py < minY) minY = py
            if (pz < minZ) minZ = pz
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
            if (pz > maxZ) maxZ = pz
        }
        data.flip()
        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val half = Vec3(
            ((maxX - minX) * 0.5f + 0.5f).coerceAtLeast(1.0f),
            ((maxY - minY) * 0.5f + 0.5f).coerceAtLeast(1.0f),
            ((maxZ - minZ) * 0.5f + 1.2f).coerceAtLeast(1.2f),
        )
        return center to half
    }

    private fun fillIndexBuffer(face: MeshFace, useUint: Boolean, buf: ByteBuffer): Int {
        buf.clear()
        val maxValid = if (useUint) face.vertexCount - 1 else minOf(face.vertexCount - 1, MAX_USHORT_VERTICES - 1)
        val indices = face.indices
        var written = 0
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            t += 3
            if (i0 in 0..maxValid && i1 in 0..maxValid && i2 in 0..maxValid) {
                if (useUint) {
                    buf.putInt(i0).putInt(i1).putInt(i2)
                } else {
                    buf.putShort(i0.toShort()).putShort(i1.toShort()).putShort(i2.toShort())
                }
                written += 3
            }
        }
        buf.flip()
        return written
    }

    private fun packIndexBuffer(face: MeshFace, supportsUintIndices: Boolean): Triple<ByteBuffer, Boolean, Int>? {
        val useUint = supportsUintIndices && face.vertexCount > MAX_USHORT_VERTICES
        val buf = ByteBuffer.allocateDirect(face.indices.size * if (useUint) 4 else 2).order(ByteOrder.nativeOrder())
        val written = fillIndexBuffer(face, useUint, buf)
        if (written <= 0) return null
        return Triple(buf, useUint, written)
    }

    private fun drainGlErrors() {
        var drained = 0
        while (drained < MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
            drained++
        }
    }

    // Drain stale GL errors before uploading, check glGetError after the upload, and drain any
    // residual queued errors on failure so broken handles are never published and errors do not
    // leak across passes (modeled on GlesTextureUploadExecutor.runCheckedTextureUpload).
    internal inline fun runCheckedBufferUpload(
        target: Int,
        bufferId: Int,
        block: () -> Unit,
    ): Int {
        glOps.glBindBuffer(target, bufferId)
        return try {
            drainGlErrors()
            block()
            val err = glOps.glGetError()
            if (err != GLES20.GL_NO_ERROR) {
                drainGlErrors()
            }
            err
        } finally {
            glOps.glBindBuffer(target, 0)
        }
    }

    private fun createBuffer(target: Int, data: ByteBuffer, usage: Int): Int {
        val handle = glOps.glGenBuffer()
        if (handle == 0) {
            drainGlErrors()
            return 0
        }
        val uploadError = runCheckedBufferUpload(target, handle) {
            glOps.glBufferData(target, data.remaining(), data, usage)
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            glOps.glDeleteBuffer(handle)
            return 0
        }
        return handle
    }
}
