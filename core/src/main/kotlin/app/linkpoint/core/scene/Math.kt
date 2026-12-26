package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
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
    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
    }
}

/** 4-component vector, used for simulator collision planes `(nx, ny, nz, d)` where `n · p + d = 0`. */
data class Vec4(val x: Float, val y: Float, val z: Float, val w: Float) {
    fun normalLength(): Float = sqrt(x * x + y * y + z * z)
    companion object {
        val ZERO = Vec4(0f, 0f, 0f, 0f)
    }
}

data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(o: Quat) = Quat(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z,
    )

    fun dot(o: Quat): Float = x * o.x + y * o.y + z * o.z + w * o.w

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
     * Advance this orientation by parent-frame angular velocity [omega] (rad/s) over [dtSeconds],
     * wrapping the accumulated angle modulo `2*pi` in double precision before converting to float
     * so long-running spins remain numerically stable. Returns a unit-length quaternion.
     */
    fun stepAngularVelocity(omega: Vec3, dtSeconds: Float): Quat = stepAngularVelocity(omega, dtSeconds.toDouble())

    /**
     * Double-precision elapsed-time variant of [stepAngularVelocity] that wraps the accumulated
     * angle modulo `2*pi` in double precision for numerical stability over multi-hour spins.
     */
    fun stepAngularVelocity(omega: Vec3, dtSeconds: Double): Quat {
        if (!dtSeconds.isFinite() || dtSeconds == 0.0) return normalized()
        val ox = omega.x.toDouble()
        val oy = omega.y.toDouble()
        val oz = omega.z.toDouble()
        val speed = sqrt(ox * ox + oy * oy + oz * oz)
        if (!speed.isFinite() || speed < 1e-6) return normalized()
        val totalAngle = speed * dtSeconds
        if (!totalAngle.isFinite()) return normalized()
        val twoPi = 2.0 * PI
        var wrapped = totalAngle % twoPi
        if (wrapped < 0.0) wrapped += twoPi
        if (wrapped < 1e-6 || (twoPi - wrapped) < 1e-6) return normalized()
        val invSpeed = 1.0 / speed
        val half = wrapped * 0.5
        val s = sin(half)
        val c = cos(half)
        val delta = Quat(
            (ox * invSpeed * s).toFloat(),
            (oy * invSpeed * s).toFloat(),
            (oz * invSpeed * s).toFloat(),
            c.toFloat(),
        )
        return (delta * this).normalized()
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

        fun fromAxisAngle(axis: Vec3, angleRad: Float): Quat {
            val len = axis.length()
            if (!angleRad.isFinite() || len < 1e-6f) return IDENTITY
            val half = angleRad * 0.5f
            val s = sin(half) / len
            return Quat(axis.x * s, axis.y * s, axis.z * s, cos(half)).normalized()
        }

        /** Shortest-path spherical linear interpolation between unit quaternions [a] and [b]. */
        fun slerp(a: Quat, b: Quat, t: Float): Quat {
            val u = a.normalized()
            var v = b.normalized()
            val clamped = t.coerceIn(0f, 1f)
            if (clamped <= 0f) return u
            if (clamped >= 1f) return v
            var d = u.dot(v)
            if (d < 0f) {
                v = Quat(-v.x, -v.y, -v.z, -v.w)
                d = -d
            }
            if (d > 0.9995f) {
                val w0 = 1f - clamped
                return Quat(
                    w0 * u.x + clamped * v.x,
                    w0 * u.y + clamped * v.y,
                    w0 * u.z + clamped * v.z,
                    w0 * u.w + clamped * v.w,
                ).normalized()
            }
            val theta = acos(d.coerceIn(-1f, 1f))
            val sinTheta = sin(theta)
            val w0 = sin((1f - clamped) * theta) / sinTheta
            val w1 = sin(clamped * theta) / sinTheta
            return Quat(
                w0 * u.x + w1 * v.x,
                w0 * u.y + w1 * v.y,
                w0 * u.z + w1 * v.z,
                w0 * u.w + w1 * v.w,
            ).normalized()
        }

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

private val DEFAULT_NORMAL_FALLBACK = Vec3(0f, 0f, 1f)

/**
 * Compute area-weighted smooth vertex normals for triangle [indices] over packed [positions],
 * writing results in-place into [outNormals] (which must have size `>= vertexCount * 3`) with
 * zero heap allocations.
 */
fun computeSmoothNormalsInto(
    positions: FloatArray,
    indices: IntArray,
    outNormals: FloatArray,
    vertexCount: Int = positions.size / 3,
    eps: Float = 1e-12f,
    fallback: Vec3 = DEFAULT_NORMAL_FALLBACK,
    fallbackNormals: FloatArray? = null,
) {
    val floatCount = vertexCount * 3
    if (floatCount <= 0) return
    require(positions.size >= floatCount) {
        "positions too small: ${positions.size} < $floatCount"
    }
    require(outNormals.size >= floatCount) {
        "outNormals too small: ${outNormals.size} < $floatCount"
    }
    outNormals.fill(0f, 0, floatCount)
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
            outNormals[a] += nx
            outNormals[a + 1] += ny
            outNormals[a + 2] += nz
            outNormals[b] += nx
            outNormals[b + 1] += ny
            outNormals[b + 2] += nz
            outNormals[c] += nx
            outNormals[c + 1] += ny
            outNormals[c + 2] += nz
        }
        i += 3
    }
    if (fallbackNormals == null) {
        var k = 0
        while (k + 2 < floatCount) {
            val x = outNormals[k]
            val y = outNormals[k + 1]
            val z = outNormals[k + 2]
            val len = sqrt(x * x + y * y + z * z)
            if (len > eps) {
                outNormals[k] = x / len
                outNormals[k + 1] = y / len
                outNormals[k + 2] = z / len
            } else {
                outNormals[k] = fallback.x
                outNormals[k + 1] = fallback.y
                outNormals[k + 2] = fallback.z
            }
            k += 3
        }
        return
    }
    val fbSize = fallbackNormals.size
    var k = 0
    while (k + 2 < floatCount) {
        val x = outNormals[k]
        val y = outNormals[k + 1]
        val z = outNormals[k + 2]
        val len = sqrt(x * x + y * y + z * z)
        if (len > eps) {
            outNormals[k] = x / len
            outNormals[k + 1] = y / len
            outNormals[k + 2] = z / len
        } else {
            val fx = if (k < fbSize) fallbackNormals[k] else fallback.x
            val fy = if (k + 1 < fbSize) fallbackNormals[k + 1] else fallback.y
            val fz = if (k + 2 < fbSize) fallbackNormals[k + 2] else fallback.z
            val fLen = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(eps)
            outNormals[k] = fx / fLen
            outNormals[k + 1] = fy / fLen
            outNormals[k + 2] = fz / fLen
        }
        k += 3
    }
}

/** Compute area-weighted smooth vertex normals for triangle [indices] over packed [positions]. */
fun computeSmoothNormals(
    positions: FloatArray,
    indices: IntArray,
    eps: Float = 1e-12f,
    fallback: Vec3 = DEFAULT_NORMAL_FALLBACK,
    fallbackNormals: FloatArray? = null,
): FloatArray {
    val normals = FloatArray(positions.size)
    computeSmoothNormalsInto(
        positions = positions,
        indices = indices,
        outNormals = normals,
        vertexCount = positions.size / 3,
        eps = eps,
        fallback = fallback,
        fallbackNormals = fallbackNormals,
    )
    return normals
}

/** Return a new column-major 4x4 identity matrix. */
fun identityMat4(): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

/** Return true when column-major 4x4 matrix [m] is within [eps] of the 4x4 identity matrix. */
fun isIdentityMat4(m: FloatArray, eps: Float = 1e-6f): Boolean {
    if (m.size < 16) return false
    for (col in 0 until 4) {
        for (row in 0 until 4) {
            val expected = if (col == row) 1f else 0f
            if (abs(m[col * 4 + row] - expected) > eps) return false
        }
    }
    return true
}

/** Transpose a row-major 4x4 matrix (e.g. COLLADA `<matrix>`) into a column-major 4x4 `FloatArray(16)`. */
fun mat4FromRowMajor(rowMajor: FloatArray): FloatArray {
    require(rowMajor.size >= 16) { "rowMajor must have at least 16 elements" }
    val out = FloatArray(16)
    for (row in 0 until 4) {
        for (col in 0 until 4) {
            out[col * 4 + row] = rowMajor[row * 4 + col]
        }
    }
    return out
}

/** Build a column-major 4x4 translation matrix for `(tx, ty, tz)`. */
fun translationMat4(tx: Float, ty: Float, tz: Float): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    tx, ty, tz, 1f,
)

/** Build a column-major 4x4 non-uniform scale matrix for `(sx, sy, sz)`. */
fun scaleMat4(sx: Float, sy: Float, sz: Float): FloatArray = floatArrayOf(
    sx, 0f, 0f, 0f,
    0f, sy, 0f, 0f,
    0f, 0f, sz, 0f,
    0f, 0f, 0f, 1f,
)

/** Build a column-major 4x4 rotation matrix from axis `(ax, ay, az)` and angle [angleRad] in radians. */
fun rotationAxisAngleMat4(ax: Float, ay: Float, az: Float, angleRad: Float): FloatArray {
    val q = Quat.fromAxisAngle(Vec3(ax, ay, az), angleRad)
    return composeTrsMatrix(Vec3.ZERO, q, 1f)
}

/** Multiply two column-major 4x4 matrices (`out = a * b`), supporting aliased [out]. */
fun multiplyMat4(a: FloatArray, b: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
    require(a.size >= 16 && b.size >= 16 && out.size >= 16) { "Matrices must have at least 16 elements" }
    val target = if (out === a || out === b) FloatArray(16) else out
    for (col in 0 until 4) {
        val b0 = b[col * 4]
        val b1 = b[col * 4 + 1]
        val b2 = b[col * 4 + 2]
        val b3 = b[col * 4 + 3]
        for (row in 0 until 4) {
            target[col * 4 + row] =
                a[row] * b0 +
                a[4 + row] * b1 +
                a[8 + row] * b2 +
                a[12 + row] * b3
        }
    }
    if (target !== out) {
        target.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = 16)
    }
    return out
}

/** Determinant of the upper-left 3x3 linear submatrix of column-major 4x4 matrix [m]. */
fun mat4Determinant3x3(m: FloatArray): Float {
    require(m.size >= 16) { "Matrix must have at least 16 elements" }
    val a00 = m[0]
    val a10 = m[1]
    val a20 = m[2]
    val a01 = m[4]
    val a11 = m[5]
    val a21 = m[6]
    val a02 = m[8]
    val a12 = m[9]
    val a22 = m[10]
    return a00 * (a11 * a22 - a12 * a21) -
        a01 * (a10 * a22 - a12 * a20) +
        a02 * (a10 * a21 - a11 * a20)
}

/**
 * Compute the column-major 3x3 inverse-transpose normal matrix of the upper-left 3x3 of column-major
 * 4x4 matrix [m], writing into [out] and returning it, or returning `null` if [m] is singular.
 */
fun computeNormalMatrix3x3(m: FloatArray, out: FloatArray = FloatArray(9)): FloatArray? {
    require(m.size >= 16) { "Matrix must have at least 16 elements" }
    require(out.size >= 9) { "out must have at least 9 elements" }
    val a00 = m[0]
    val a10 = m[1]
    val a20 = m[2]
    val a01 = m[4]
    val a11 = m[5]
    val a21 = m[6]
    val a02 = m[8]
    val a12 = m[9]
    val a22 = m[10]

    val c00 = a11 * a22 - a12 * a21
    val c01 = a12 * a20 - a10 * a22
    val c02 = a10 * a21 - a11 * a20

    val det = a00 * c00 + a01 * c01 + a02 * c02
    if (!det.isFinite() || abs(det) <= 1e-12f) return null
    val invDet = 1f / det

    val c10 = a02 * a21 - a01 * a22
    val c11 = a00 * a22 - a02 * a20
    val c12 = a01 * a20 - a00 * a21

    val c20 = a01 * a12 - a02 * a11
    val c21 = a02 * a10 - a00 * a12
    val c22 = a00 * a11 - a01 * a10

    // Store A^-T = (1 / det) * C in column-major order.
    out[0] = c00 * invDet
    out[1] = c10 * invDet
    out[2] = c20 * invDet
    out[3] = c01 * invDet
    out[4] = c11 * invDet
    out[5] = c21 * invDet
    out[6] = c02 * invDet
    out[7] = c12 * invDet
    out[8] = c22 * invDet
    return out
}

/** Transform packed `(x, y, z)` vertex positions by column-major 4x4 affine [matrix]. */
fun transformPositions(positions: FloatArray, matrix: FloatArray): FloatArray {
    require(matrix.size >= 16) { "Matrix must have at least 16 elements" }
    val out = FloatArray(positions.size)
    val m00 = matrix[0]
    val m10 = matrix[1]
    val m20 = matrix[2]
    val m01 = matrix[4]
    val m11 = matrix[5]
    val m21 = matrix[6]
    val m02 = matrix[8]
    val m12 = matrix[9]
    val m22 = matrix[10]
    val tx = matrix[12]
    val ty = matrix[13]
    val tz = matrix[14]
    var i = 0
    while (i + 2 < positions.size) {
        val x = positions[i]
        val y = positions[i + 1]
        val z = positions[i + 2]
        out[i] = m00 * x + m01 * y + m02 * z + tx
        out[i + 1] = m10 * x + m11 * y + m12 * z + ty
        out[i + 2] = m20 * x + m21 * y + m22 * z + tz
        i += 3
    }
    return out
}

/**
 * Transform packed `(nx, ny, nz)` vertex normals by the inverse-transpose 3x3 of column-major 4x4
 * [matrix] and re-normalize each vector to unit length, replacing near-zero vectors with [fallback].
 */
fun transformNormals(
    normals: FloatArray,
    matrix: FloatArray,
    fallback: Vec3 = DEFAULT_NORMAL_FALLBACK,
): FloatArray {
    require(matrix.size >= 16) { "Matrix must have at least 16 elements" }
    val out = FloatArray(normals.size)
    val nm = computeNormalMatrix3x3(matrix)
    val n00: Float
    val n10: Float
    val n20: Float
    val n01: Float
    val n11: Float
    val n21: Float
    val n02: Float
    val n12: Float
    val n22: Float
    if (nm != null) {
        n00 = nm[0]
        n10 = nm[1]
        n20 = nm[2]
        n01 = nm[3]
        n11 = nm[4]
        n21 = nm[5]
        n02 = nm[6]
        n12 = nm[7]
        n22 = nm[8]
    } else {
        n00 = matrix[0]
        n10 = matrix[1]
        n20 = matrix[2]
        n01 = matrix[4]
        n11 = matrix[5]
        n21 = matrix[6]
        n02 = matrix[8]
        n12 = matrix[9]
        n22 = matrix[10]
    }
    var i = 0
    while (i + 2 < normals.size) {
        val x = normals[i]
        val y = normals[i + 1]
        val z = normals[i + 2]
        out[i] = n00 * x + n01 * y + n02 * z
        out[i + 1] = n10 * x + n11 * y + n12 * z
        out[i + 2] = n20 * x + n21 * y + n22 * z
        i += 3
    }
    return normalizeVec3Array(out, fallback = fallback)
}

/** Return a copy of triangle [indices] with every triangle `(i0, i1, i2)` wound as `(i0, i2, i1)`. */
fun flipTriangleWinding(indices: IntArray): IntArray {
    val out = indices.copyOf()
    var i = 0
    while (i + 2 < out.size) {
        val tmp = out[i + 1]
        out[i + 1] = out[i + 2]
        out[i + 2] = tmp
        i += 3
    }
    return out
}
