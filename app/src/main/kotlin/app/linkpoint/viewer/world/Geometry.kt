package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MeshFace
import app.linkpoint.viewer.world.shared.PackedFilamentMeshFace
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.SurfaceOrientation
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** GPU buffers for one face. Positions are in unit space; the entity transform scales and places them. */
class GpuFace(
    val vb: VertexBuffer,
    val ib: IndexBuffer,
    val indexCount: Int,
    val bounds: Box,
    val faceIndex: Int,
    val vertexCount: Int = 0,
    val isGpuSkinned: Boolean = false,
) {
    fun destroy(engine: Engine) { engine.destroyVertexBuffer(vb); engine.destroyIndexBuffer(ib) }
}

object Geometry {
    private const val STRIDE = 12 + 8 + 8 // position, tangent frame quaternion (4 x int16), uv
    private const val SKIN_STRIDE = 4 + 16 // BONE_INDICES (4 x ubyte) + BONE_WEIGHTS (4 x float32)

    /** Bitmask of negative object scale axes: bit 0 = X, bit 1 = Y, bit 2 = Z. */
    fun mirrorMask(sx: Float, sy: Float, sz: Float): Int =
        (if (sx < 0f) 1 else 0) or (if (sy < 0f) 2 else 0) or (if (sz < 0f) 4 else 0)

    /**
     * Mirror geometry vertices and normals across negative-scaled axes in unit space and flip
     * triangle winding when an odd number of axes are mirrored, keeping positive scale determinants
     * so backface culling never turns meshes inside-out.
     */
    fun mirrorFace(f: MeshFace, mask: Int): MeshFace {
        if (mask == 0) return f
        val mx = (mask and 1) != 0
        val my = (mask and 2) != 0
        val mz = (mask and 4) != 0
        val p = f.positions.copyOf()
        val n = f.normals.copyOf()
        var i = 0
        while (i + 2 < p.size) {
            if (mx) { p[i] = -p[i]; n[i] = -n[i] }
            if (my) { p[i + 1] = -p[i + 1]; n[i + 1] = -n[i + 1] }
            if (mz) { p[i + 2] = -p[i + 2]; n[i + 2] = -n[i + 2] }
            i += 3
        }
        val flipWinding = (Integer.bitCount(mask) and 1) == 1
        val idx = if (flipWinding) {
            f.indices.copyOf().also { out ->
                var t = 0
                while (t + 2 < out.size) {
                    val tmp = out[t + 1]
                    out[t + 1] = out[t + 2]
                    out[t + 2] = tmp
                    t += 3
                }
            }
        } else {
            f.indices
        }
        return MeshFace(f.faceIndex, p, n, f.uvs, idx, f.skinJoints, f.skinWeights)
    }

    /** Fallback pooled direct scratch slabs when callers do not supply a shared pool. */
    private val defaultScratchPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = 2 * 1024 * 1024,
        maxTotalRetainedBytes = 8L * 1024L * 1024L,
    )

    /** Release retained fallback native scratch slabs when tearing down the renderer. */
    fun releaseScratchBuffers() {
        defaultScratchPool.clear()
    }

    private fun packVertices(
        f: MeshFace,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): Triple<ByteBuffer, FloatArray, FloatArray> {
        val n = f.vertexCount
        val quats = scratchPool.acquire(n * 4 * 2)
        val normals = scratchPool.acquire(n * 12)
        var posBuf: ByteBuffer? = null
        var uvBuf: ByteBuffer? = null
        var triBuf: ByteBuffer? = null
        try {
            normals.asFloatBuffer().put(f.normals, 0, minOf(f.normals.size, n * 3))
            val so = run {
                val triCount = f.indices.size / 3
                if (triCount > 0 && f.uvs.size >= n * 2 && f.positions.size >= n * 3) {
                    val p = scratchPool.acquire(n * 12).also { posBuf = it }
                    p.asFloatBuffer().put(f.positions, 0, n * 3)
                    val u = scratchPool.acquire(n * 8).also { uvBuf = it }
                    u.asFloatBuffer().put(f.uvs, 0, n * 2)
                    val t = scratchPool.acquire(triCount * 12).also { triBuf = it }
                    t.asIntBuffer().put(f.indices, 0, triCount * 3)
                    runCatching<SurfaceOrientation> {
                        SurfaceOrientation.Builder()
                            .vertexCount(n)
                            .normals(normals.asFloatBuffer())
                            .positions(p.asFloatBuffer())
                            .uvs(u.asFloatBuffer())
                            .triangleCount(triCount)
                            .triangles_uint32(t.asIntBuffer())
                            .build()
                    }.getOrNull()
                } else {
                    null
                }
            } ?: SurfaceOrientation.Builder().vertexCount(n).normals(normals.asFloatBuffer()).build()
            so.getQuatsAsShort(quats.asShortBuffer())
            so.destroy()

            val data = ByteBuffer.allocateDirect(n * STRIDE).order(ByteOrder.nativeOrder())
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (i in 0 until n) {
                val x = f.positions[i * 3]; val y = f.positions[i * 3 + 1]; val z = f.positions[i * 3 + 2]
                data.putFloat(x).putFloat(y).putFloat(z)
                data.putShort(quats.getShort(i * 8)).putShort(quats.getShort(i * 8 + 2)).putShort(quats.getShort(i * 8 + 4)).putShort(quats.getShort(i * 8 + 6))
                data.putFloat(f.uvs[i * 2]).putFloat(f.uvs[i * 2 + 1])
                if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
            }
            data.flip()
            val c = floatArrayOf((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2)
            val h = floatArrayOf(((maxX - minX) / 2).coerceAtLeast(1e-4f), ((maxY - minY) / 2).coerceAtLeast(1e-4f), ((maxZ - minZ) / 2).coerceAtLeast(1e-4f))
            return Triple(data, c, h)
        } finally {
            scratchPool.release(triBuf)
            scratchPool.release(uvBuf)
            scratchPool.release(posBuf)
            scratchPool.release(normals)
            scratchPool.release(quats)
        }
    }

    private fun packIndexBuffer(f: MeshFace): Pair<ByteBuffer, Boolean> {
        val big = f.vertexCount > 65535
        val ibData = ByteBuffer.allocateDirect(f.indices.size * if (big) 4 else 2).order(ByteOrder.nativeOrder())
        if (big) for (i in f.indices) ibData.putInt(i) else for (i in f.indices) ibData.putShort(i.toShort())
        ibData.flip()
        return ibData to big
    }

    /** Pack a static [MeshFace] into reusable direct buffers for Filament (and shared pool retention). */
    fun packStaticFace(
        f: MeshFace,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): PackedFilamentMeshFace {
        val (data, c, h) = packVertices(f, scratchPool)
        val (ibData, big) = packIndexBuffer(f)
        return PackedFilamentMeshFace(
            faceIndex = f.faceIndex,
            vertexCount = f.vertexCount,
            indexCount = f.indices.size,
            isGpuSkinned = false,
            useUintIndices = big,
            vertexBuffer = data,
            skinBuffer = null,
            indexBuffer = ibData,
            boundsCenter = c,
            boundsHalfExtents = h,
        )
    }

    /** Pack a bind-pose rigged [MeshFace] into reusable direct buffers for Filament GPU skinning. */
    fun packRiggedFace(
        f: MeshFace,
        maxBoneIndex: Int,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): PackedFilamentMeshFace {
        val n = f.vertexCount
        val (data, c, h) = packVertices(f, scratchPool)
        val joints = f.skinJoints
        val weights = f.skinWeights
        val skinData = ByteBuffer.allocateDirect(n * SKIN_STRIDE).order(ByteOrder.nativeOrder())
        val clampMax = maxBoneIndex.coerceIn(0, 255)
        for (i in 0 until n) {
            val base = i * 4
            val j0 = (joints?.getOrNull(base) ?: 0).coerceIn(0, clampMax)
            val j1 = (joints?.getOrNull(base + 1) ?: 0).coerceIn(0, clampMax)
            val j2 = (joints?.getOrNull(base + 2) ?: 0).coerceIn(0, clampMax)
            val j3 = (joints?.getOrNull(base + 3) ?: 0).coerceIn(0, clampMax)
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
            skinData.put(j0.toByte()).put(j1.toByte()).put(j2.toByte()).put(j3.toByte())
            skinData.putFloat(w0).putFloat(w1).putFloat(w2).putFloat(w3)
        }
        skinData.flip()
        val (ibData, big) = packIndexBuffer(f)
        val paddedHalf = floatArrayOf(
            (h[0] + 0.5f).coerceAtLeast(1.0f),
            (h[1] + 0.5f).coerceAtLeast(1.0f),
            (h[2] + 0.5f).coerceAtLeast(1.2f),
        )
        return PackedFilamentMeshFace(
            faceIndex = f.faceIndex,
            vertexCount = n,
            indexCount = f.indices.size,
            isGpuSkinned = true,
            useUintIndices = big,
            vertexBuffer = data,
            skinBuffer = skinData,
            indexBuffer = ibData,
            boundsCenter = c,
            boundsHalfExtents = paddedHalf,
        )
    }

    /** Upload a pre-packed [PackedFilamentMeshFace] directly into Filament GPU buffers. */
    fun uploadPacked(engine: Engine, packed: PackedFilamentMeshFace): GpuFace {
        val vbBuilder = VertexBuffer.Builder()
            .bufferCount(if (packed.isGpuSkinned) 2 else 1)
            .vertexCount(packed.vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, STRIDE)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
        if (packed.isGpuSkinned) {
            vbBuilder
                .attribute(VertexBuffer.VertexAttribute.BONE_INDICES, 1, VertexBuffer.AttributeType.UBYTE4, 0, SKIN_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.BONE_WEIGHTS, 1, VertexBuffer.AttributeType.FLOAT4, 4, SKIN_STRIDE)
        }
        val vb = vbBuilder.build(engine)
        vb.setBufferAt(engine, 0, packed.vertexBuffer.duplicate().order(ByteOrder.nativeOrder()))
        val skin = packed.skinBuffer
        if (packed.isGpuSkinned && skin != null) {
            vb.setBufferAt(engine, 1, skin.duplicate().order(ByteOrder.nativeOrder()))
        }
        val ib = IndexBuffer.Builder()
            .indexCount(packed.indexCount)
            .bufferType(if (packed.useUintIndices) IndexBuffer.Builder.IndexType.UINT else IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        ib.setBuffer(engine, packed.indexBuffer.duplicate().order(ByteOrder.nativeOrder()))
        val c = packed.boundsCenter
        val h = packed.boundsHalfExtents
        return GpuFace(
            vb = vb,
            ib = ib,
            indexCount = packed.indexCount,
            bounds = Box(c[0], c[1], c[2], h[0], h[1], h[2]),
            faceIndex = packed.faceIndex,
            vertexCount = packed.vertexCount,
            isGpuSkinned = packed.isGpuSkinned,
        )
    }

    /** Upload a face with an interleaved vertex layout of position, tangent-frame quaternion and UV. */
    fun upload(
        engine: Engine,
        f: MeshFace,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): GpuFace = uploadPacked(engine, packStaticFace(f, scratchPool))

    /**
     * Upload a static bind-pose rigged face with GPU `BONE_INDICES` (`UBYTE4`) and `BONE_WEIGHTS`
     * (`FLOAT4`) attributes so Filament skins vertices directly in the vertex shader via
     * `RenderableManager.setBonesAsMatrices(...)` with zero per-frame CPU vertex copies.
     */
    fun uploadRigged(
        engine: Engine,
        f: MeshFace,
        maxBoneIndex: Int,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): GpuFace = uploadPacked(engine, packRiggedFace(f, maxBoneIndex, scratchPool))

    /** Re-upload skinned vertex positions and normals into an existing [GpuFace] without recreating buffers. */
    fun updateVertices(
        engine: Engine,
        gpuFace: GpuFace,
        f: MeshFace,
        scratchPool: NativeBufferPool = defaultScratchPool,
    ): Box? {
        if (f.vertexCount != gpuFace.vertexCount || f.vertexCount <= 0) return null
        val (data, c, h) = packVertices(f, scratchPool)
        gpuFace.vb.setBufferAt(engine, 0, data)
        return Box(c[0], c[1], c[2], h[0], h[1], h[2])
    }

    /** Column-major 4x4 for translate * rotate(quaternion) * scale. */
    fun transform(px: Float, py: Float, pz: Float, qx: Float, qy: Float, qz: Float, qw: Float, sx: Float, sy: Float, sz: Float, out: FloatArray = FloatArray(16)): FloatArray {
        val xx = qx * qx; val yy = qy * qy; val zz = qz * qz
        val xy = qx * qy; val xz = qx * qz; val yz = qy * qz
        val wx = qw * qx; val wy = qw * qy; val wz = qw * qz
        out[0] = (1 - 2 * (yy + zz)) * sx; out[1] = 2 * (xy + wz) * sx; out[2] = 2 * (xz - wy) * sx; out[3] = 0f
        out[4] = 2 * (xy - wz) * sy; out[5] = (1 - 2 * (xx + zz)) * sy; out[6] = 2 * (yz + wx) * sy; out[7] = 0f
        out[8] = 2 * (xz + wy) * sz; out[9] = 2 * (yz - wx) * sz; out[10] = (1 - 2 * (xx + yy)) * sz; out[11] = 0f
        out[12] = px; out[13] = py; out[14] = pz; out[15] = 1f
        return out
    }
}
