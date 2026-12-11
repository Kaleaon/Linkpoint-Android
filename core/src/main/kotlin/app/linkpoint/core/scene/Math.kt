package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))
    fun normalized(eps: Float = 1e-12f, fallback: Vec3 = Vec3(0f, 0f, 1f)): Vec3 {
        val l = length()
        return if (l > eps) Vec3(x / l, y / l, z / l) else fallback
    }
    companion object { val ZERO = Vec3(0f, 0f, 0f) }
}

data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(o: Quat) = Quat(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z,
    )

    fun rotate(v: Vec3): Vec3 {
        val u = Vec3(x, y, z)
        val t = u.cross(v) * 2f
        return v + t * w + u.cross(t)
    }

    /** The inverse rotation. Rotations in this codebase are unit quaternions, so the conjugate is the inverse. */
    fun inverse(): Quat = Quat(-x, -y, -z, w)

    fun normalized(eps: Float = 1e-6f, fallback: Quat = IDENTITY): Quat {
        val l = sqrt(x * x + y * y + z * z + w * w)
        return if (l > eps) Quat(x / l, y / l, z / l, w / l) else fallback
    }

    /**
     * Normalize and flip sign when [w] < 0 so the implied `w >= 0` reconstruction in
     * [fromPacked] and `Messages.multipleObjectUpdate` matches this exact rotation.
     */
    fun toPackedXyz(): Vec3 {
        val n = normalized()
        return if (n.w < 0f) Vec3(-n.x, -n.y, -n.z) else Vec3(n.x, n.y, n.z)
    }

    /**
     * Convert this quaternion to Second Life Euler angles `(xDeg, yDeg, zDeg)` in degrees
     * (intrinsic XYZ / extrinsic ZYX: `q = qZ(z) * qY(y) * qX(x)`).
     */
    fun toEulerDegrees(): Vec3 {
        val n = normalized()
        val sinrCosp = 2f * (n.w * n.x + n.y * n.z)
        val cosrCosp = 1f - 2f * (n.x * n.x + n.y * n.y)
        val roll = atan2(sinrCosp, cosrCosp)

        val sinp = (2f * (n.w * n.y - n.z * n.x)).coerceIn(-1f, 1f)
        val pitch = asin(sinp)

        val sinyCosp = 2f * (n.w * n.z + n.x * n.y)
        val cosyCosp = 1f - 2f * (n.y * n.y + n.z * n.z)
        val yaw = atan2(sinyCosp, cosyCosp)

        val radToDeg = (180.0 / PI).toFloat()
        fun cleanZero(v: Float): Float = if (v == 0f) 0f else v
        return Vec3(
            cleanZero(roll * radToDeg),
            cleanZero(pitch * radToDeg),
            cleanZero(yaw * radToDeg),
        )
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        /** The simulator sends only x, y, z; w is whatever makes the quaternion unit length. */
        fun fromPacked(x: Float, y: Float, z: Float): Quat {
            val s = 1f - (x * x + y * y + z * z)
            return Quat(x, y, z, if (s > 0f) sqrt(s) else 0f)
        }

        fun aroundZ(angle: Float) = Quat(0f, 0f, sin(angle / 2f), cos(angle / 2f))

        /**
         * Build a unit quaternion from Second Life Euler angles `(xDeg, yDeg, zDeg)` in degrees
         * (intrinsic XYZ / extrinsic ZYX: `q = qZ(z) * qY(y) * qX(x)`).
         */
        fun fromEulerDegrees(xDeg: Float, yDeg: Float, zDeg: Float): Quat {
            val degToRad = (PI / 180.0).toFloat()
            val hx = xDeg * degToRad * 0.5f
            val hy = yDeg * degToRad * 0.5f
            val hz = zDeg * degToRad * 0.5f
            val cr = cos(hx)
            val sr = sin(hx)
            val cp = cos(hy)
            val sp = sin(hy)
            val cy = cos(hz)
            val sy = sin(hz)
            return Quat(
                x = sr * cp * cy - cr * sp * sy,
                y = cr * sp * cy + sr * cp * sy,
                z = cr * cp * sy - sr * sp * cy,
                w = cr * cp * cy + sr * sp * sy,
            ).normalized()
        }

        fun fromEulerDegrees(eulerDeg: Vec3): Quat = fromEulerDegrees(eulerDeg.x, eulerDeg.y, eulerDeg.z)
    }
}

/** Smooth Hermite interpolation between 0 and 1 across `[edge0, edge1]`, guarding equal edges. */
fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge0 == edge1) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Write column-major 4x4 `T * R * diag(sx, sy, sz)` into [out] starting at [outOffset]. */
fun composeTrsMatrixInto(
    px: Float,
    py: Float,
    pz: Float,
    qx: Float,
    qy: Float,
    qz: Float,
    qw: Float,
    sx: Float,
    sy: Float,
    sz: Float,
    out: FloatArray,
    outOffset: Int,
) {
    val xx = qx * qx
    val yy = qy * qy
    val zz = qz * qz
    val xy = qx * qy
    val xz = qx * qz
    val yz = qy * qz
    val wx = qw * qx
    val wy = qw * qy
    val wz = qw * qz
    out[outOffset] = (1f - 2f * (yy + zz)) * sx
    out[outOffset + 1] = 2f * (xy + wz) * sx
    out[outOffset + 2] = 2f * (xz - wy) * sx
    out[outOffset + 3] = 0f
    out[outOffset + 4] = 2f * (xy - wz) * sy
    out[outOffset + 5] = (1f - 2f * (xx + zz)) * sy
    out[outOffset + 6] = 2f * (yz + wx) * sy
    out[outOffset + 7] = 0f
    out[outOffset + 8] = 2f * (xz + wy) * sz
    out[outOffset + 9] = 2f * (yz - wx) * sz
    out[outOffset + 10] = (1f - 2f * (xx + yy)) * sz
    out[outOffset + 11] = 0f
    out[outOffset + 12] = px
    out[outOffset + 13] = py
    out[outOffset + 14] = pz
    out[outOffset + 15] = 1f
}

/** Write column-major 4x4 `T * R * diag(sx, sy, sz)` into [out] and return it. */
fun composeTrsMatrix(
    px: Float,
    py: Float,
    pz: Float,
    qx: Float,
    qy: Float,
    qz: Float,
    qw: Float,
    sx: Float,
    sy: Float,
    sz: Float,
    out: FloatArray = FloatArray(16),
): FloatArray {
    composeTrsMatrixInto(px, py, pz, qx, qy, qz, qw, sx, sy, sz, out, 0)
    return out
}

/** Write column-major 4x4 `T * R * diag(sx, sy, sz)` into [out] and return it. */
fun composeTrsMatrix(
    position: Vec3,
    rotation: Quat,
    sx: Float,
    sy: Float,
    sz: Float,
    out: FloatArray = FloatArray(16),
): FloatArray = composeTrsMatrix(
    position.x, position.y, position.z,
    rotation.x, rotation.y, rotation.z, rotation.w,
    sx, sy, sz,
    out,
)

/** Write column-major 4x4 `T * R * uniformS` into [out] and return it. */
fun composeTrsMatrix(
    position: Vec3,
    rotation: Quat,
    scale: Float = 1f,
    out: FloatArray = FloatArray(16),
): FloatArray = composeTrsMatrix(
    position.x, position.y, position.z,
    rotation.x, rotation.y, rotation.z, rotation.w,
    scale, scale, scale,
    out,
)

/** Normalize packed `(x, y, z)` vectors in-place, replacing near-zero vectors with [fallback]. */
fun normalizeVec3Array(
    vectors: FloatArray,
    eps: Float = 1e-12f,
    fallback: Vec3 = Vec3(0f, 0f, 1f),
): FloatArray {
    var i = 0
    while (i + 2 < vectors.size) {
        val x = vectors[i]
        val y = vectors[i + 1]
        val z = vectors[i + 2]
        val len = sqrt(x * x + y * y + z * z)
        if (len > eps) {
            vectors[i] = x / len
            vectors[i + 1] = y / len
            vectors[i + 2] = z / len
        } else {
            vectors[i] = fallback.x
            vectors[i + 1] = fallback.y
            vectors[i + 2] = fallback.z
        }
        i += 3
    }
    return vectors
}

/** Compute area-weighted smooth vertex normals for triangle [indices] over packed [positions]. */
fun computeSmoothNormals(
    positions: FloatArray,
    indices: IntArray,
    eps: Float = 1e-12f,
    fallback: Vec3 = Vec3(0f, 0f, 1f),
    fallbackNormals: FloatArray? = null,
): FloatArray {
    val vertexCount = positions.size / 3
    val normals = FloatArray(positions.size)
    var i = 0
    while (i + 2 < indices.size) {
        val ia = indices[i]
        val ib = indices[i + 1]
        val ic = indices[i + 2]
        if (ia in 0 until vertexCount && ib in 0 until vertexCount && ic in 0 until vertexCount) {
            val a = ia * 3
            val b = ib * 3
            val c = ic * 3
            val ux = positions[b] - positions[a]
            val uy = positions[b + 1] - positions[a + 1]
            val uz = positions[b + 2] - positions[a + 2]
            val vx = positions[c] - positions[a]
            val vy = positions[c + 1] - positions[a + 1]
            val vz = positions[c + 2] - positions[a + 2]
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            normals[a] += nx; normals[a + 1] += ny; normals[a + 2] += nz
            normals[b] += nx; normals[b + 1] += ny; normals[b + 2] += nz
            normals[c] += nx; normals[c + 1] += ny; normals[c + 2] += nz
        }
        i += 3
    }
    if (fallbackNormals == null) {
        return normalizeVec3Array(normals, eps = eps, fallback = fallback)
    }
    var k = 0
    while (k + 2 < normals.size) {
        val x = normals[k]
        val y = normals[k + 1]
        val z = normals[k + 2]
        val len = sqrt(x * x + y * y + z * z)
        if (len > eps) {
            normals[k] = x / len
            normals[k + 1] = y / len
            normals[k + 2] = z / len
        } else {
            val fx = fallbackNormals.getOrElse(k) { fallback.x }
            val fy = fallbackNormals.getOrElse(k + 1) { fallback.y }
            val fz = fallbackNormals.getOrElse(k + 2) { fallback.z }
            val fLen = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(eps)
            normals[k] = fx / fLen
            normals[k + 1] = fy / fLen
            normals[k + 2] = fz / fLen
        }
        k += 3
    }
    return normals
}
