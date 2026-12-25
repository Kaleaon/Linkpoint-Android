package app.linkpoint.core.scene

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin tangent-frame quaternion encoder producing Filament-compatible SNORM16 (`SHORT4`)
 * quaternions without depending on Android or Filament JNI.
 *
 * Single source of truth used by both [AvatarBodyMesh.MORPH_TARGETS] (precomputing morphed
 * tangent frames in `:core`) and `Geometry` (packing static, rigged, and dynamic vertex buffers in
 * `:world`).
 */
object MeshTangentFrames {
    private const val QUAT_SHORT_SCALE = 32767f

    /**
     * Compute UV-aligned orthonormal tangent-frame quaternions for [face] and write `vertexCount * 4`
     * SNORM16 shorts into [out] starting at [outOffset] (in shorts).
     */
    fun packFaceTangentsShort4Into(
        face: MeshFace,
        out: ShortArray,
        outOffset: Int = 0,
    ) {
        val vertexCount = face.vertexCount
        if (vertexCount <= 0) return
        require(outOffset >= 0 && outOffset + vertexCount * 4 <= out.size) {
            "Tangent output array too small: need ${outOffset + vertexCount * 4}, have ${out.size}"
        }
        val positions = face.positions
        val normals = face.normals
        val uvs = face.uvs
        val indices = face.indices
        val floatCount = vertexCount * 3
        val hasUvTriangles = indices.size >= 3 &&
            positions.size >= floatCount &&
            uvs.size >= vertexCount * 2

        var tangents: FloatArray? = null
        var bitangents: FloatArray? = null
        if (hasUvTriangles) {
            val tBuf = FloatArray(floatCount)
            val bBuf = FloatArray(floatCount)
            accumulateUvTangentsInto(vertexCount, positions, uvs, indices, tBuf, bBuf)
            tangents = tBuf
            bitangents = bBuf
        }

        for (i in 0 until vertexCount) {
            val p3 = i * 3
            val q4 = outOffset + i * 4
            val nxIn = if (p3 + 2 < normals.size) normals[p3] else 0f
            val nyIn = if (p3 + 2 < normals.size) normals[p3 + 1] else 0f
            val nzIn = if (p3 + 2 < normals.size) normals[p3 + 2] else 1f
            packVertexTangentShort4(nxIn, nyIn, nzIn, tangents, bitangents, p3, out, q4)
        }
    }

    /**
     * Accumulate per-vertex UV-aligned tangent and bitangent sums from triangle [indices] into
     * caller-supplied [outTangents] and [outBitangents] scratch arrays (each length >=
     * `vertexCount * 3`), clearing `0 until vertexCount * 3` first so reused scratch buffers never
     * leak stale floats, and filling vertices that only belonged to degenerate-UV triangles from
     * valid triangle neighbors.
     */
    fun accumulateUvTangentsInto(
        vertexCount: Int,
        positions: FloatArray,
        uvs: FloatArray,
        indices: IntArray,
        outTangents: FloatArray,
        outBitangents: FloatArray,
    ) {
        if (vertexCount <= 0) return
        val floatCount = vertexCount * 3
        require(outTangents.size >= floatCount) {
            "outTangents too small: need $floatCount, have ${outTangents.size}"
        }
        require(outBitangents.size >= floatCount) {
            "outBitangents too small: need $floatCount, have ${outBitangents.size}"
        }
        outTangents.fill(0f, 0, floatCount)
        outBitangents.fill(0f, 0, floatCount)
        if (indices.size < 3 || positions.size < floatCount || uvs.size < vertexCount * 2) {
            return
        }

        var sawDegenerateUv = false
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            t += 3
            if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                continue
            }
            val p0 = i0 * 3
            val p1 = i1 * 3
            val p2 = i2 * 3
            val e1x = positions[p1] - positions[p0]
            val e1y = positions[p1 + 1] - positions[p0 + 1]
            val e1z = positions[p1 + 2] - positions[p0 + 2]
            val e2x = positions[p2] - positions[p0]
            val e2y = positions[p2 + 1] - positions[p0 + 1]
            val e2z = positions[p2 + 2] - positions[p0 + 2]

            val uv0 = i0 * 2
            val uv1 = i1 * 2
            val uv2 = i2 * 2
            val du1 = uvs[uv1] - uvs[uv0]
            val dv1 = uvs[uv1 + 1] - uvs[uv0 + 1]
            val du2 = uvs[uv2] - uvs[uv0]
            val dv2 = uvs[uv2 + 1] - uvs[uv0 + 1]

            val det = du1 * dv2 - du2 * dv1
            if (!det.isFinite() || abs(det) <= 1e-12f) {
                sawDegenerateUv = true
                continue
            }
            val invDet = 1f / det
            val tx = (dv2 * e1x - dv1 * e2x) * invDet
            val ty = (dv2 * e1y - dv1 * e2y) * invDet
            val tz = (dv2 * e1z - dv1 * e2z) * invDet
            val bx = (-du2 * e1x + du1 * e2x) * invDet
            val by = (-du2 * e1y + du1 * e2y) * invDet
            val bz = (-du2 * e1z + du1 * e2z) * invDet

            outTangents[p0] += tx
            outTangents[p0 + 1] += ty
            outTangents[p0 + 2] += tz
            outTangents[p1] += tx
            outTangents[p1 + 1] += ty
            outTangents[p1 + 2] += tz
            outTangents[p2] += tx
            outTangents[p2 + 1] += ty
            outTangents[p2 + 2] += tz

            outBitangents[p0] += bx
            outBitangents[p0 + 1] += by
            outBitangents[p0 + 2] += bz
            outBitangents[p1] += bx
            outBitangents[p1 + 1] += by
            outBitangents[p1 + 2] += bz
            outBitangents[p2] += bx
            outBitangents[p2 + 1] += by
            outBitangents[p2 + 2] += bz
        }
        if (sawDegenerateUv) {
            var dt = 0
            while (dt + 2 < indices.size) {
                val i0 = indices[dt]
                val i1 = indices[dt + 1]
                val i2 = indices[dt + 2]
                dt += 3
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                    continue
                }
                val p0 = i0 * 3
                val p1 = i1 * 3
                val p2 = i2 * 3
                val has0 = outTangents[p0] != 0f || outTangents[p0 + 1] != 0f || outTangents[p0 + 2] != 0f
                val has1 = outTangents[p1] != 0f || outTangents[p1 + 1] != 0f || outTangents[p1 + 2] != 0f
                val has2 = outTangents[p2] != 0f || outTangents[p2 + 1] != 0f || outTangents[p2 + 2] != 0f
                val src = when {
                    has0 -> p0
                    has1 -> p1
                    has2 -> p2
                    else -> -1
                }
                if (src < 0) continue
                if (!has0) {
                    outTangents[p0] = outTangents[src]
                    outTangents[p0 + 1] = outTangents[src + 1]
                    outTangents[p0 + 2] = outTangents[src + 2]
                    outBitangents[p0] = outBitangents[src]
                    outBitangents[p0 + 1] = outBitangents[src + 1]
                    outBitangents[p0 + 2] = outBitangents[src + 2]
                }
                if (!has1) {
                    outTangents[p1] = outTangents[src]
                    outTangents[p1 + 1] = outTangents[src + 1]
                    outTangents[p1 + 2] = outTangents[src + 2]
                    outBitangents[p1] = outBitangents[src]
                    outBitangents[p1 + 1] = outBitangents[src + 1]
                    outBitangents[p1 + 2] = outBitangents[src + 2]
                }
                if (!has2) {
                    outTangents[p2] = outTangents[src]
                    outTangents[p2 + 1] = outTangents[src + 1]
                    outTangents[p2 + 2] = outTangents[src + 2]
                    outBitangents[p2] = outBitangents[src]
                    outBitangents[p2 + 1] = outBitangents[src + 1]
                    outBitangents[p2 + 2] = outBitangents[src + 2]
                }
            }
        }
    }

    /**
     * Orthonormalize a vertex's accumulated tangent against `(nxIn, nyIn, nzIn)` via Gram-Schmidt,
     * compute bitangent handedness, or fall back to [packNormalToTangentQuatShort4], writing 4
     * SNORM16 shorts into [out] at [outOffset].
     */
    fun packVertexTangentShort4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        tangents: FloatArray?,
        bitangents: FloatArray?,
        vec3Offset: Int,
        out: ShortArray,
        outOffset: Int,
    ) {
        packVertexTangentCore(nxIn, nyIn, nzIn, tangents, bitangents, vec3Offset) { qx, qy, qz, qw ->
            out[outOffset] = qx
            out[outOffset + 1] = qy
            out[outOffset + 2] = qz
            out[outOffset + 3] = qw
        }
    }

    /**
     * Orthonormalize a vertex's accumulated tangent against `(nxIn, nyIn, nzIn)` via Gram-Schmidt,
     * compute bitangent handedness, or fall back to [packNormalToTangentQuatShort4], writing 4
     * SNORM16 shorts into [out] at its current position.
     */
    fun packVertexTangentShort4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        tangents: FloatArray?,
        bitangents: FloatArray?,
        vec3Offset: Int,
        out: ByteBuffer,
    ) {
        packVertexTangentCore(nxIn, nyIn, nzIn, tangents, bitangents, vec3Offset) { qx, qy, qz, qw ->
            out.putShort(qx)
            out.putShort(qy)
            out.putShort(qz)
            out.putShort(qw)
        }
    }

    /**
     * Encode an orthonormal TBN basis `(T, N)` and [handedness] (`>= 0f` for right-handed, `< 0f`
     * for left-handed) as a Filament-compatible SNORM16 `SHORT4` quaternion into [out] at
     * [outOffset].
     */
    fun packOrthonormalTbnToShort4(
        nx: Float,
        ny: Float,
        nz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        handedness: Float,
        out: ShortArray,
        outOffset: Int,
    ) {
        packOrthonormalTbnCore(nx, ny, nz, tx, ty, tz, handedness) { qx, qy, qz, qw ->
            out[outOffset] = qx
            out[outOffset + 1] = qy
            out[outOffset + 2] = qz
            out[outOffset + 3] = qw
        }
    }

    /**
     * Encode an orthonormal TBN basis `(T, N)` and [handedness] (`>= 0f` for right-handed, `< 0f`
     * for left-handed) as a Filament-compatible SNORM16 `SHORT4` quaternion into [out] at its
     * current position.
     */
    fun packOrthonormalTbnToShort4(
        nx: Float,
        ny: Float,
        nz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        handedness: Float,
        out: ByteBuffer,
    ) {
        packOrthonormalTbnCore(nx, ny, nz, tx, ty, tz, handedness) { qx, qy, qz, qw ->
            out.putShort(qx)
            out.putShort(qy)
            out.putShort(qz)
            out.putShort(qw)
        }
    }

    /**
     * Encode a surface normal `(nxIn, nyIn, nzIn)` into a right-handed Filament-compatible SNORM16
     * `SHORT4` tangent-frame quaternion in [out] at [outOffset].
     */
    fun packNormalToTangentQuatShort4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        out: ShortArray,
        outOffset: Int,
    ) {
        packNormalToTangentQuatCore(nxIn, nyIn, nzIn) { qx, qy, qz, qw ->
            out[outOffset] = qx
            out[outOffset + 1] = qy
            out[outOffset + 2] = qz
            out[outOffset + 3] = qw
        }
    }

    /**
     * Encode a surface normal `(nxIn, nyIn, nzIn)` into a right-handed Filament-compatible SNORM16
     * `SHORT4` tangent-frame quaternion in [out] at its current position.
     */
    fun packNormalToTangentQuatShort4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        out: ByteBuffer,
    ) {
        packNormalToTangentQuatCore(nxIn, nyIn, nzIn) { qx, qy, qz, qw ->
            out.putShort(qx)
            out.putShort(qy)
            out.putShort(qz)
            out.putShort(qw)
        }
    }

    private inline fun packVertexTangentCore(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        tangents: FloatArray?,
        bitangents: FloatArray?,
        vec3Offset: Int,
        emit: (qx: Short, qy: Short, qz: Short, qw: Short) -> Unit,
    ) {
        if (tangents != null && bitangents != null) {
            val txIn = tangents[vec3Offset]
            val tyIn = tangents[vec3Offset + 1]
            val tzIn = tangents[vec3Offset + 2]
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
                val handedness = if (cx * bitangents[vec3Offset] + cy * bitangents[vec3Offset + 1] + cz * bitangents[vec3Offset + 2] < 0f) {
                    -1f
                } else {
                    1f
                }
                packOrthonormalTbnCore(nx, ny, nz, tx, ty, tz, handedness, emit)
            } else {
                packNormalToTangentQuatCore(nx, ny, nz, emit)
            }
        } else {
            packNormalToTangentQuatCore(nxIn, nyIn, nzIn, emit)
        }
    }

    private inline fun packOrthonormalTbnCore(
        nx: Float,
        ny: Float,
        nz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        handedness: Float,
        emit: (qx: Short, qy: Short, qz: Short, qw: Short) -> Unit,
    ) {
        // Right-handed B = cross(N, T) so [T, B, N] has determinant +1.
        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx

        // Convert 3x3 rotation matrix with columns (T, B, N) to unit quaternion (qx, qy, qz, qw).
        val m00 = tx
        val m01 = bx
        val m02 = nx
        val m10 = ty
        val m11 = by
        val m12 = ny
        val m20 = tz
        val m21 = bz
        val m22 = nz
        val trace = m00 + m11 + m22
        var qx: Float
        var qy: Float
        var qz: Float
        var qw: Float
        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            qw = 0.25f * s
            qx = (m21 - m12) / s
            qy = (m02 - m20) / s
            qz = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = sqrt(1f + m00 - m11 - m22) * 2f
            qw = (m21 - m12) / s
            qx = 0.25f * s
            qy = (m01 + m10) / s
            qz = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = sqrt(1f + m11 - m00 - m22) * 2f
            qw = (m02 - m20) / s
            qx = (m01 + m10) / s
            qy = 0.25f * s
            qz = (m12 + m21) / s
        } else {
            val s = sqrt(1f + m22 - m00 - m11) * 2f
            qw = (m10 - m01) / s
            qx = (m02 + m20) / s
            qy = (m12 + m21) / s
            qz = 0.25f * s
        }

        // Normalize quaternion.
        val qLen = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (qLen.isFinite() && qLen > 1e-6f) {
            val invQ = 1f / qLen
            qx *= invQ
            qy *= invQ
            qz *= invQ
            qw *= invQ
        } else {
            qx = 0f
            qy = 0f
            qz = 0f
            qw = 1f
        }
        // Canonicalize to qw >= 0, clamp qw away from zero, then flip sign for left-handed frames.
        if (qw < 0f) {
            qx = -qx
            qy = -qy
            qz = -qz
            qw = -qw
        }
        val minBias = 1f / QUAT_SHORT_SCALE
        if (qw < minBias) {
            qw = minBias
            val scale = sqrt((1f - minBias * minBias).coerceAtLeast(0f))
            val xyzLen = sqrt(qx * qx + qy * qy + qz * qz)
            if (xyzLen > 1e-6f) {
                val k = scale / xyzLen
                qx *= k
                qy *= k
                qz *= k
            }
        }
        val rightHanded = handedness >= 0f
        if (!rightHanded) {
            qx = -qx
            qy = -qy
            qz = -qz
            qw = -qw
        }
        val qxShort = (qx * QUAT_SHORT_SCALE).roundToInt().coerceIn(-32767, 32767).toShort()
        val qyShort = (qy * QUAT_SHORT_SCALE).roundToInt().coerceIn(-32767, 32767).toShort()
        val qzShort = (qz * QUAT_SHORT_SCALE).roundToInt().coerceIn(-32767, 32767).toShort()
        val qwShort = if (rightHanded) {
            (qw * QUAT_SHORT_SCALE).roundToInt().coerceIn(1, 32767).toShort()
        } else {
            (qw * QUAT_SHORT_SCALE).roundToInt().coerceIn(-32767, -1).toShort()
        }
        emit(qxShort, qyShort, qzShort, qwShort)
    }

    private inline fun packNormalToTangentQuatCore(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        emit: (qx: Short, qy: Short, qz: Short, qw: Short) -> Unit,
    ) {
        val lenSq = nxIn * nxIn + nyIn * nyIn + nzIn * nzIn
        val nx: Float
        val ny: Float
        val nz: Float
        if (lenSq.isFinite() && lenSq > 1e-12f) {
            val inv = 1f / sqrt(lenSq)
            nx = nxIn * inv
            ny = nyIn * inv
            nz = nzIn * inv
        } else {
            nx = 0f
            ny = 0f
            nz = 1f
        }

        // Build orthonormal right-handed basis [T, B, N] from N.
        var tx: Float
        var ty: Float
        var tz: Float
        if (abs(nz) < 0.999f) {
            // cross((0, 0, 1), N) = (-ny, nx, 0)
            tx = -ny
            ty = nx
            tz = 0f
        } else {
            // cross((1, 0, 0), N) = (0, -nz, ny)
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
        packOrthonormalTbnCore(nx, ny, nz, tx, ty, tz, handedness = 1f, emit = emit)
    }
}
