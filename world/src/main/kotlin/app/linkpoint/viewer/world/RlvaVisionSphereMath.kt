package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3D math and shader-parity helpers for the RLVa `@setsphere` / `@camdraw*`
 * depth-buffer vision sphere shared by both Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`).
 */
internal object RlvaVisionSphereMath {

    /**
     * Resolve the 3D world-space origin of the active vision sphere:
     * - [RlvaVisionSphereState.ORIGIN_CAMERA] (`1`) anchors at [cameraPose].eye.
     * - [RlvaVisionSphereState.ORIGIN_AVATAR] (`0`, default) anchors at [avatarHeadWorldPos].
     */
    fun resolveOriginWorldPos(
        state: RlvaVisionSphereState,
        avatarHeadWorldPos: Vec3,
        cameraPose: CameraPose,
    ): Vec3 = if (state.origin == RlvaVisionSphereState.ORIGIN_CAMERA) {
        cameraPose.eye
    } else {
        avatarHeadWorldPos
    }

    /** Resolve the sphere origin in world space and transform it into camera view space in [out]. */
    fun resolveOriginViewSpace(
        state: RlvaVisionSphereState,
        avatarHeadWorldPos: Vec3,
        cameraPose: CameraPose,
        out: FloatArray,
    ) {
        worldToViewSpace(
            originWorldPos = resolveOriginWorldPos(state, avatarHeadWorldPos, cameraPose),
            cameraPose = cameraPose,
            out = out,
        )
    }

    /**
     * Transform [originWorldPos] into OpenGL right-handed camera view space (`+X` right,
     * `+Y` up, `-Z` forward) for the active [cameraPose], writing `(x, y, z)` into [out]
     * without heap allocations on the render thread.
     */
    fun worldToViewSpace(
        originWorldPos: Vec3,
        cameraPose: CameraPose,
        out: FloatArray,
    ) {
        val fx = cameraPose.center.x - cameraPose.eye.x
        val fy = cameraPose.center.y - cameraPose.eye.y
        val fz = cameraPose.center.z - cameraPose.eye.z
        val fLen = sqrt(fx * fx + fy * fy + fz * fz)
        if (fLen <= 1e-6f || !fLen.isFinite()) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
        }
        val invF = 1f / fLen
        val fwdX = fx * invF
        val fwdY = fy * invF
        val fwdZ = fz * invF

        // right = normalize(cross(forward, up))
        var rx = fwdY * cameraPose.up.z - fwdZ * cameraPose.up.y
        var ry = fwdZ * cameraPose.up.x - fwdX * cameraPose.up.z
        var rz = fwdX * cameraPose.up.y - fwdY * cameraPose.up.x
        val rLen = sqrt(rx * rx + ry * ry + rz * rz)
        if (rLen <= 1e-6f || !rLen.isFinite()) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
        }
        val invR = 1f / rLen
        rx *= invR
        ry *= invR
        rz *= invR

        // camUp = cross(right, forward)
        val ux = ry * fwdZ - rz * fwdY
        val uy = rz * fwdX - rx * fwdZ
        val uz = rx * fwdY - ry * fwdX

        val dx = originWorldPos.x - cameraPose.eye.x
        val dy = originWorldPos.y - cameraPose.eye.y
        val dz = originWorldPos.z - cameraPose.eye.z

        out[0] = dx * rx + dy * ry + dz * rz
        out[1] = dx * ux + dy * uy + dz * uz
        out[2] = -(dx * fwdX + dy * fwdY + dz * fwdZ)
    }

    /**
     * Evaluate per-pixel vision sphere opacity `[0, 1]` for a surface at 3D Euclidean [distanceMeters]
     * from the resolved sphere origin, matching both `materials/rlva_vision_sphere.mat` and
     * `GlesPostBloomShaders.kt` (including `distMinMeters == distMaxMeters`, `distMinMeters == 0f`,
     * and full `valueMax == 1.0f` with no division by zero or NaN artifacts).
     */
    fun evaluateDepthAlpha(
        state: RlvaVisionSphereState,
        distanceMeters: Float,
    ): Float {
        if (!state.active) return 0f
        val safeDist = if (distanceMeters.isFinite()) distanceMeters.coerceAtLeast(0f) else Float.MAX_VALUE
        val dMin = if (state.distMinMeters.isFinite()) state.distMinMeters.coerceAtLeast(0f) else 0f
        val dMax = if (state.distMaxMeters.isFinite()) state.distMaxMeters.coerceAtLeast(dMin) else dMin
        val span = dMax - dMin
        val rawT = if (span <= 1e-4f) {
            if (safeDist >= dMin) 1f else 0f
        } else {
            ((safeDist - dMin) / span).coerceIn(0f, 1f)
        }
        val t = if (state.mode == 2) {
            rawT * rawT * (3f - 2f * rawT)
        } else {
            rawT
        }
        val vMin = if (state.valueMin.isFinite()) state.valueMin.coerceIn(0f, 1f) else 0f
        val vMax = if (state.valueMax.isFinite()) state.valueMax.coerceIn(0f, 1f) else 1f
        return (vMin + (vMax - vMin) * t).coerceIn(0f, 1f)
    }
}
