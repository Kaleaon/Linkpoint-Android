package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Lightweight 6-plane perspective view frustum culler in region space (Z-up).
 *
 * Allows `WorldRenderer` to skip bounding spheres that lie completely outside the camera
 * frustum, cutting GPU draw calls and CPU skinning/flexi updates in crowded regions.
 */
class FrustumCuller private constructor(
    // 6 planes * 4 floats (nx, ny, nz, d) where nx*x + ny*y + nz*z + d >= 0 means inside.
    private val planeData: FloatArray,
    private val frustumMinX: Float,
    private val frustumMinY: Float,
    private val frustumMinZ: Float,
    private val frustumMaxX: Float,
    private val frustumMaxY: Float,
    private val frustumMaxZ: Float,
) {
    /** True when the sphere `(center, radius)` intersects or lies inside the view frustum. */
    fun intersectsSphere(center: Vec3, radius: Float): Boolean =
        intersectsSphere(center.x, center.y, center.z, radius)

    /** Allocation-free sphere-frustum intersection test. */
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        val negR = -radius.coerceAtLeast(0f)
        val pd = planeData
        var i = 0
        while (i < 24) {
            if (pd[i] * cx + pd[i + 1] * cy + pd[i + 2] * cz + pd[i + 3] < negR) return false
            i += 4
        }
        return true
    }

    /**
     * True when the axis-aligned bounding box `[minX..maxX, minY..maxY, minZ..maxZ]` intersects or
     * lies inside the view frustum (uses frustum-bounds overlap plus positive p-vertex testing
     * against all 6 planes).
     */
    fun intersectsAabb(
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
    ): Boolean {
        if (maxX < frustumMinX || minX > frustumMaxX ||
            maxY < frustumMinY || minY > frustumMaxY ||
            maxZ < frustumMinZ || minZ > frustumMaxZ
        ) {
            return false
        }
        val pd = planeData
        var i = 0
        while (i < 24) {
            val nx = pd[i]
            val ny = pd[i + 1]
            val nz = pd[i + 2]
            val px = if (nx >= 0f) maxX else minX
            val py = if (ny >= 0f) maxY else minY
            val pz = if (nz >= 0f) maxZ else minZ
            if (nx * px + ny * py + nz * pz + pd[i + 3] < 0f) return false
            i += 4
        }
        return true
    }

    companion object {
        /**
         * Construct the 6 frustum planes directly from a [CameraPose], viewport aspect ratio,
         * and near/far clip distances (meters).
         */
        fun fromCamera(
            pose: CameraPose,
            aspect: Float,
            near: Float = 0.1f,
            far: Float = 256f,
        ): FrustumCuller {
            val fwd = normalize(pose.center - pose.eye)
            val right = normalize(cross(fwd, pose.up))
            val up = normalize(cross(right, fwd))

            val halfTan = tan(Math.toRadians((pose.fovYDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
            val safeAspect = aspect.coerceAtLeast(0.2f)
            val halfV = far * halfTan
            val halfH = halfV * safeAspect
            val nearHalfV = near * halfTan
            val nearHalfH = nearHalfV * safeAspect
            val frontFar = fwd * far

            val nearCenter = pose.eye + fwd * near
            val farCenter = pose.eye + frontFar

            val data = FloatArray(24)
            writePlane(data, 0, nearCenter, fwd)
            writePlane(data, 4, farCenter, Vec3(-fwd.x, -fwd.y, -fwd.z))
            writePlane(data, 8, pose.eye, normalize(cross(frontFar - right * halfH, up)))
            writePlane(data, 12, pose.eye, normalize(cross(up, frontFar + right * halfH)))
            writePlane(data, 16, pose.eye, normalize(cross(frontFar + up * halfV, right)))
            writePlane(data, 20, pose.eye, normalize(cross(right, frontFar - up * halfV)))

            val absRx = abs(right.x); val absRy = abs(right.y); val absRz = abs(right.z)
            val absUx = abs(up.x); val absUy = abs(up.y); val absUz = abs(up.z)
            val nearExtX = absRx * nearHalfH + absUx * nearHalfV
            val nearExtY = absRy * nearHalfH + absUy * nearHalfV
            val nearExtZ = absRz * nearHalfH + absUz * nearHalfV
            val farExtX = absRx * halfH + absUx * halfV
            val farExtY = absRy * halfH + absUy * halfV
            val farExtZ = absRz * halfH + absUz * halfV

            return FrustumCuller(
                planeData = data,
                frustumMinX = minOf(nearCenter.x - nearExtX, farCenter.x - farExtX),
                frustumMinY = minOf(nearCenter.y - nearExtY, farCenter.y - farExtY),
                frustumMinZ = minOf(nearCenter.z - nearExtZ, farCenter.z - farExtZ),
                frustumMaxX = maxOf(nearCenter.x + nearExtX, farCenter.x + farExtX),
                frustumMaxY = maxOf(nearCenter.y + nearExtY, farCenter.y + farExtY),
                frustumMaxZ = maxOf(nearCenter.z + nearExtZ, farCenter.z + farExtZ),
            )
        }

        private fun writePlane(out: FloatArray, offset: Int, point: Vec3, normal: Vec3) {
            val n = normalize(normal)
            out[offset] = n.x
            out[offset + 1] = n.y
            out[offset + 2] = n.z
            out[offset + 3] = -(n.x * point.x + n.y * point.y + n.z * point.z)
        }

        private fun cross(a: Vec3, b: Vec3) = Vec3(
            a.y * b.z - a.z * b.y,
            a.z * b.x - a.x * b.z,
            a.x * b.y - a.y * b.x,
        )

        private fun normalize(v: Vec3): Vec3 {
            val l = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (l > 1e-6f) Vec3(v.x / l, v.y / l, v.z / l) else Vec3(1f, 0f, 0f)
        }
    }
}
