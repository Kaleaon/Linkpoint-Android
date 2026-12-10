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
    private val planes: Array<Plane>,
    private val frustumMinX: Float,
    private val frustumMinY: Float,
    private val frustumMinZ: Float,
    private val frustumMaxX: Float,
    private val frustumMaxY: Float,
    private val frustumMaxZ: Float,
) {
    /** Plane equation `nx*x + ny*y + nz*z + d >= 0` means inside the frustum. */
    private class Plane(val nx: Float, val ny: Float, val nz: Float, val d: Float) {
        fun signedDistance(p: Vec3): Float = nx * p.x + ny * p.y + nz * p.z + d
    }

    /** True when the sphere `(center, radius)` intersects or lies inside the view frustum. */
    fun intersectsSphere(center: Vec3, radius: Float): Boolean {
        val r = radius.coerceAtLeast(0f)
        for (p in planes) {
            if (p.signedDistance(center) < -r) return false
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
        for (p in planes) {
            val px = if (p.nx >= 0f) maxX else minX
            val py = if (p.ny >= 0f) maxY else minY
            val pz = if (p.nz >= 0f) maxZ else minZ
            if (p.nx * px + p.ny * py + p.nz * pz + p.d < 0f) return false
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

            val nearP = planeFromPointNormal(nearCenter, fwd)
            val farP = planeFromPointNormal(farCenter, Vec3(-fwd.x, -fwd.y, -fwd.z))
            val rightP = planeFromPointNormal(pose.eye, normalize(cross(up, frontFar + right * halfH)))
            val leftP = planeFromPointNormal(pose.eye, normalize(cross(frontFar - right * halfH, up)))
            val topP = planeFromPointNormal(pose.eye, normalize(cross(frontFar + up * halfV, right)))
            val bottomP = planeFromPointNormal(pose.eye, normalize(cross(right, frontFar - up * halfV)))

            val absRx = abs(right.x); val absRy = abs(right.y); val absRz = abs(right.z)
            val absUx = abs(up.x); val absUy = abs(up.y); val absUz = abs(up.z)
            val nearExtX = absRx * nearHalfH + absUx * nearHalfV
            val nearExtY = absRy * nearHalfH + absUy * nearHalfV
            val nearExtZ = absRz * nearHalfH + absUz * nearHalfV
            val farExtX = absRx * halfH + absUx * halfV
            val farExtY = absRy * halfH + absUy * halfV
            val farExtZ = absRz * halfH + absUz * halfV

            return FrustumCuller(
                planes = arrayOf(nearP, farP, leftP, rightP, topP, bottomP),
                frustumMinX = minOf(nearCenter.x - nearExtX, farCenter.x - farExtX),
                frustumMinY = minOf(nearCenter.y - nearExtY, farCenter.y - farExtY),
                frustumMinZ = minOf(nearCenter.z - nearExtZ, farCenter.z - farExtZ),
                frustumMaxX = maxOf(nearCenter.x + nearExtX, farCenter.x + farExtX),
                frustumMaxY = maxOf(nearCenter.y + nearExtY, farCenter.y + farExtY),
                frustumMaxZ = maxOf(nearCenter.z + nearExtZ, farCenter.z + farExtZ),
            )
        }

        private operator fun Vec3.times(s: Float) = Vec3(x * s, y * s, z * s)

        private fun planeFromPointNormal(point: Vec3, normal: Vec3): Plane {
            val n = normalize(normal)
            return Plane(n.x, n.y, n.z, -(n.x * point.x + n.y * point.y + n.z * point.z))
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
