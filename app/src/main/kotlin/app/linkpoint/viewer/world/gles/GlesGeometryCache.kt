package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * GPU VBO + IBO buffers for one mesh face in the OpenGL ES renderer.
 *
 * Static faces use a 32-byte interleaved stride: `position(3f) + normal(3f) + uv(2f)`.
 * Rigged faces use a 64-byte interleaved stride: `position(3f) + normal(3f) + uv(2f) + joints(4f) + weights(4f)`.
 */
internal class GlesMeshBuffer(
    val vbo: Int,
    val ibo: Int,
    val indexCount: Int,
    val indexType: Int,
    val vertexCount: Int,
    val faceIndex: Int,
    val isRigged: Boolean,
    var boundsCenter: Vec3,
    var boundsHalfExtents: Vec3,
) {
    fun destroy() {
        if (vbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(vbo), 0)
        if (ibo != 0) GLES20.glDeleteBuffers(1, intArrayOf(ibo), 0)
    }
}

/**
 * Uploads static, dynamically updated (CPU-skinned / flex), and GPU-rigged [MeshFace]s into
 * OpenGL ES VBO/IBO pairs and handles attribute binding during draw calls.
 */
internal object GlesGeometryBuilder {
    const val STATIC_STRIDE: Int = 32 // 3f pos + 3f normal + 2f uv
    const val RIGGED_STRIDE: Int = 64 // 3f pos + 3f normal + 2f uv + 4f joints + 4f weights

    fun uploadStatic(face: MeshFace, dynamicUsage: Boolean = false, isEs3: Boolean = true): GlesMeshBuffer? {
        val n = face.vertexCount
        if (n <= 0 || face.indices.isEmpty()) return null
        val (vertBuf, center, half) = packStaticVertices(face)
        val usage = if (dynamicUsage) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW
        val vbo = createBuffer(GLES20.GL_ARRAY_BUFFER, vertBuf, usage)
        if (vbo == 0) return null
        val (ibo, indexType) = createIndexBuffer(face, isEs3)
        if (ibo == 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(vbo), 0)
            return null
        }
        return GlesMeshBuffer(
            vbo = vbo,
            ibo = ibo,
            indexCount = face.indices.size,
            indexType = indexType,
            vertexCount = n,
            faceIndex = face.faceIndex,
            isRigged = false,
            boundsCenter = center,
            boundsHalfExtents = half,
        )
    }

    fun uploadRigged(face: MeshFace, maxBoneIndex: Int, isEs3: Boolean = true): GlesMeshBuffer? {
        val n = face.vertexCount
        if (n <= 0 || face.indices.isEmpty()) return null
        val data = ByteBuffer.allocateDirect(n * RIGGED_STRIDE).order(ByteOrder.nativeOrder())
        val joints = face.skinJoints
        val weights = face.skinWeights
        val clampMax = maxBoneIndex.coerceAtLeast(0)

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

        for (i in 0 until n) {
            val px = face.positions[i * 3]
            val py = face.positions[i * 3 + 1]
            val pz = face.positions[i * 3 + 2]
            val nx = face.normals.getOrElse(i * 3) { 0f }
            val ny = face.normals.getOrElse(i * 3 + 1) { 0f }
            val nz = face.normals.getOrElse(i * 3 + 2) { 1f }
            val u = face.uvs.getOrElse(i * 2) { 0f }
            val v = face.uvs.getOrElse(i * 2 + 1) { 0f }

            val base = i * 4
            val j0 = (joints?.getOrNull(base) ?: 0).coerceIn(0, clampMax).toFloat()
            val j1 = (joints?.getOrNull(base + 1) ?: 0).coerceIn(0, clampMax).toFloat()
            val j2 = (joints?.getOrNull(base + 2) ?: 0).coerceIn(0, clampMax).toFloat()
            val j3 = (joints?.getOrNull(base + 3) ?: 0).coerceIn(0, clampMax).toFloat()

            var w0 = (weights?.getOrNull(base) ?: 0f).coerceAtLeast(0f)
            var w1 = (weights?.getOrNull(base + 1) ?: 0f).coerceAtLeast(0f)
            var w2 = (weights?.getOrNull(base + 2) ?: 0f).coerceAtLeast(0f)
            var w3 = (weights?.getOrNull(base + 3) ?: 0f).coerceAtLeast(0f)
            val sum = w0 + w1 + w2 + w3
            if (sum > 1e-5f) {
                val inv = 1f / sum
                w0 *= inv; w1 *= inv; w2 *= inv; w3 *= inv
            } else {
                w0 = 1f; w1 = 0f; w2 = 0f; w3 = 0f
            }

            data.putFloat(px).putFloat(py).putFloat(pz)
            data.putFloat(nx).putFloat(ny).putFloat(nz)
            data.putFloat(u).putFloat(v)
            data.putFloat(j0).putFloat(j1).putFloat(j2).putFloat(j3)
            data.putFloat(w0).putFloat(w1).putFloat(w2).putFloat(w3)

            if (px < minX) minX = px; if (py < minY) minY = py; if (pz < minZ) minZ = pz
            if (px > maxX) maxX = px; if (py > maxY) maxY = py; if (pz > maxZ) maxZ = pz
        }
        data.flip()

        val vbo = createBuffer(GLES20.GL_ARRAY_BUFFER, data, GLES20.GL_STATIC_DRAW)
        if (vbo == 0) return null
        val (ibo, indexType) = createIndexBuffer(face, isEs3)
        if (ibo == 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(vbo), 0)
            return null
        }

        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val half = Vec3(
            ((maxX - minX) * 0.5f + 0.5f).coerceAtLeast(1.0f),
            ((maxY - minY) * 0.5f + 0.5f).coerceAtLeast(1.0f),
            ((maxZ - minZ) * 0.5f + 0.5f).coerceAtLeast(1.2f),
        )
        return GlesMeshBuffer(
            vbo = vbo,
            ibo = ibo,
            indexCount = face.indices.size,
            indexType = indexType,
            vertexCount = n,
            faceIndex = face.faceIndex,
            isRigged = true,
            boundsCenter = center,
            boundsHalfExtents = half,
        )
    }

    /** Re-upload CPU-skinned or flex vertex positions/normals into an existing static VBO in place. */
    fun updateStaticVertices(buffer: GlesMeshBuffer, face: MeshFace): Boolean {
        if (buffer.isRigged || face.vertexCount != buffer.vertexCount || face.vertexCount <= 0) return false
        val (vertBuf, center, half) = packStaticVertices(face)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.vbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, vertBuf.remaining(), vertBuf)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        buffer.boundsCenter = center
        buffer.boundsHalfExtents = half
        return true
    }

    /** Bind [buffer]'s VBO/IBO and issue `glDrawElements` for [program]. */
    fun drawMesh(program: GlesProgram, buffer: GlesMeshBuffer) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.vbo)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffer.ibo)

        val stride = if (buffer.isRigged) RIGGED_STRIDE else STATIC_STRIDE
        val locPos = program.attrib("aPosition")
        val locNrm = program.attrib("aNormal")
        val locUv = program.attrib("aUv")
        val locJoints = if (buffer.isRigged) program.attrib("aJoints") else -1
        val locWeights = if (buffer.isRigged) program.attrib("aWeights") else -1

        if (locPos >= 0) {
            GLES20.glEnableVertexAttribArray(locPos)
            GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, stride, 0)
        }
        if (locNrm >= 0) {
            GLES20.glEnableVertexAttribArray(locNrm)
            GLES20.glVertexAttribPointer(locNrm, 3, GLES20.GL_FLOAT, false, stride, 12)
        }
        if (locUv >= 0) {
            GLES20.glEnableVertexAttribArray(locUv)
            GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, stride, 24)
        }
        if (locJoints >= 0) {
            GLES20.glEnableVertexAttribArray(locJoints)
            GLES20.glVertexAttribPointer(locJoints, 4, GLES20.GL_FLOAT, false, stride, 32)
        }
        if (locWeights >= 0) {
            GLES20.glEnableVertexAttribArray(locWeights)
            GLES20.glVertexAttribPointer(locWeights, 4, GLES20.GL_FLOAT, false, stride, 48)
        }

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, buffer.indexCount, buffer.indexType, 0)

        if (locWeights >= 0) GLES20.glDisableVertexAttribArray(locWeights)
        if (locJoints >= 0) GLES20.glDisableVertexAttribArray(locJoints)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        if (locNrm >= 0) GLES20.glDisableVertexAttribArray(locNrm)
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun packStaticVertices(face: MeshFace): Triple<ByteBuffer, Vec3, Vec3> {
        val n = face.vertexCount
        val data = ByteBuffer.allocateDirect(n * STATIC_STRIDE).order(ByteOrder.nativeOrder())
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until n) {
            val px = face.positions[i * 3]
            val py = face.positions[i * 3 + 1]
            val pz = face.positions[i * 3 + 2]
            val nx = face.normals.getOrElse(i * 3) { 0f }
            val ny = face.normals.getOrElse(i * 3 + 1) { 0f }
            val nz = face.normals.getOrElse(i * 3 + 2) { 1f }
            val u = face.uvs.getOrElse(i * 2) { 0f }
            val v = face.uvs.getOrElse(i * 2 + 1) { 0f }
            data.putFloat(px).putFloat(py).putFloat(pz)
            data.putFloat(nx).putFloat(ny).putFloat(nz)
            data.putFloat(u).putFloat(v)
            if (px < minX) minX = px; if (py < minY) minY = py; if (pz < minZ) minZ = pz
            if (px > maxX) maxX = px; if (py > maxY) maxY = py; if (pz > maxZ) maxZ = pz
        }
        data.flip()
        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val half = Vec3(
            ((maxX - minX) * 0.5f).coerceAtLeast(1e-4f),
            ((maxY - minY) * 0.5f).coerceAtLeast(1e-4f),
            ((maxZ - minZ) * 0.5f).coerceAtLeast(1e-4f),
        )
        return Triple(data, center, half)
    }

    private fun createIndexBuffer(face: MeshFace, isEs3: Boolean): Pair<Int, Int> {
        val useUint = isEs3 && face.vertexCount > 65535
        val buf = ByteBuffer.allocateDirect(face.indices.size * if (useUint) 4 else 2).order(ByteOrder.nativeOrder())
        if (useUint) {
            for (idx in face.indices) buf.putInt(idx)
        } else {
            for (idx in face.indices) buf.putShort(idx.coerceIn(0, 65535).toShort())
        }
        buf.flip()
        val ibo = createBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf, GLES20.GL_STATIC_DRAW)
        return ibo to if (useUint) GLES20.GL_UNSIGNED_INT else GLES20.GL_UNSIGNED_SHORT
    }

    private fun createBuffer(target: Int, data: ByteBuffer, usage: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        val handle = ids[0]
        if (handle == 0) return 0
        GLES20.glBindBuffer(target, handle)
        GLES20.glBufferData(target, data.remaining(), data, usage)
        GLES20.glBindBuffer(target, 0)
        return handle
    }
}
