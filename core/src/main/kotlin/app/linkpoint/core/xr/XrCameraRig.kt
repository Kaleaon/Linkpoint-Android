package app.linkpoint.core.xr

import kotlin.math.tan

/**
 * Per-eye view + projection math for the Phase 6 OpenXR spike (design §9,
 * session 274) — pure Kotlin, no Android imports, no native code, no loader.
 *
 * Conventions (the trunk's own, pinned here so the native bridge and the
 * Filament stereo views agree with the flat world instead of inventing a
 * second one):
 * - SL world, z-up, metres. Identity head orientation looks along +X with
 *   up +Z — the orbit camera's convention (`WorldRenderer`: yaw 0 = +X,
 *   `lookAt` up `(0, 0, 1)`).
 * - Orientation is a quaternion `DoubleArray [x, y, z, w]`, the same
 *   convention as `Environment.directionFrom`, which rotates +X.
 * - `forward = q·(1,0,0)`, `up = q·(0,0,1)`, `right = q·(0,1,0)`;
 *   `(forward, right, up)` is right-handed (`forward × right = up`).
 * - Left eye is `head − (IPD/2)·right`, right eye `head + (IPD/2)·right`;
 *   eye target = eye position + forward — the exact triple Filament's
 *   `Camera.lookAt(eye, target, up)` takes.
 * - The live path uses the per-eye poses from `xrLocateViews` verbatim
 *   (the runtime already applies the wearer's IPD); the IPD-derived split
 *   here exists for the flat fallback and for procedural poses only.
 * - Projection is the standard asymmetric frustum in OpenGL clip
 *   convention (near → NDC z −1, far → +1), row-major `DoubleArray` 16.
 */
object XrCameraRig {

    /** Trunk fallback IPD (m) — used only when the runtime supplies no per-eye poses. */
    const val DEFAULT_IPD_METERS: Double = 0.064

    enum class XrEye { LEFT, RIGHT }

    /** One eye's `lookAt` triple, ready for a Filament camera. */
    data class EyeView(val eye: DoubleArray, val target: DoubleArray, val up: DoubleArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EyeView) return false
            return eye.contentEquals(other.eye) && target.contentEquals(other.target) &&
                up.contentEquals(other.up)
        }

        override fun hashCode(): Int {
            var result = eye.contentHashCode()
            result = 31 * result + target.contentHashCode()
            result = 31 * result + up.contentHashCode()
            return result
        }
    }

    /** Per-eye field of view from the runtime (`XrFovf`): angles in radians; left/down are negative. */
    data class XrFov(val angleLeft: Double, val angleRight: Double, val angleUp: Double, val angleDown: Double)

    /**
     * Rotates [v] by the quaternion [q] (`[x, y, z, w]`); [q] is normalised
     * first, so a non-unit quaternion still rotates correctly, and a
     * zero-norm quaternion is the identity. Agrees with
     * `Environment.directionFrom` on +X (checked in [XrCameraRigTest]).
     */
    fun rotateVector(q: DoubleArray, v: DoubleArray): DoubleArray {
        require(q.size == 4) { "quaternion must have 4 components" }
        require(v.size == 3) { "vector must have 3 components" }
        require(q.all { it.isFinite() } && v.all { it.isFinite() }) { "non-finite quaternion/vector" }
        val n = kotlin.math.sqrt(q.sumOf { it * it })
        if (n < 1e-9) return v.copyOf()
        val x = q[0] / n; val y = q[1] / n; val z = q[2] / n; val w = q[3] / n
        // v' = v + w·t + q.xyz × t, t = 2·(q.xyz × v).
        val tx = 2.0 * (y * v[2] - z * v[1])
        val ty = 2.0 * (z * v[0] - x * v[2])
        val tz = 2.0 * (x * v[1] - y * v[0])
        return doubleArrayOf(
            v[0] + w * tx + (y * tz - z * ty),
            v[1] + w * ty + (z * tx - x * tz),
            v[2] + w * tz + (x * ty - y * tx),
        )
    }

    /**
     * One eye's view from a head pose. [headPosition] is metres in SL world,
     * [headOrientation] a `[x, y, z, w]` quaternion. [ipdMeters] must be ≥ 0.
     */
    fun eyeView(
        headPosition: DoubleArray,
        headOrientation: DoubleArray,
        eye: XrEye,
        ipdMeters: Double = DEFAULT_IPD_METERS,
    ): EyeView {
        require(headPosition.size == 3) { "head position must have 3 components" }
        require(headOrientation.size == 4) { "head orientation must have 4 components" }
        require(headPosition.all { it.isFinite() } && headOrientation.all { it.isFinite() }) {
            "non-finite head pose"
        }
        require(ipdMeters.isFinite() && ipdMeters >= 0.0) { "IPD must be finite and >= 0" }
        val forward = rotateVector(headOrientation, doubleArrayOf(1.0, 0.0, 0.0))
        val up = rotateVector(headOrientation, doubleArrayOf(0.0, 0.0, 1.0))
        val right = rotateVector(headOrientation, doubleArrayOf(0.0, 1.0, 0.0))
        val half = ipdMeters / 2.0
        val sign = if (eye == XrEye.LEFT) -1.0 else 1.0
        val eyePos = DoubleArray(3) { headPosition[it] + sign * half * right[it] }
        val target = DoubleArray(3) { eyePos[it] + forward[it] }
        return EyeView(eyePos, target, up)
    }

    /**
     * Flat mode (no session): both eyes take the orbit camera's
     * eye/target/up, so XR is a second presentation of the one world.
     */
    fun flatEyeViews(eye: DoubleArray, target: DoubleArray, up: DoubleArray): Pair<EyeView, EyeView> {
        require(eye.size == 3 && target.size == 3 && up.size == 3) {
            "flat eye/target/up must have 3 components each"
        }
        require(eye.all { it.isFinite() } && target.all { it.isFinite() } && up.all { it.isFinite() }) {
            "non-finite flat camera"
        }
        val view = EyeView(eye.copyOf(), target.copyOf(), up.copyOf())
        return view to view
    }

    /**
     * Asymmetric-frustum projection from a runtime per-eye FOV plus near/far
     * (both > 0, far > near). Row-major 4×4, OpenGL clip convention.
     */
    fun fovToProjection(fov: XrFov, near: Double, far: Double): DoubleArray {
        require(fov.angleLeft.isFinite() && fov.angleRight.isFinite() &&
            fov.angleUp.isFinite() && fov.angleDown.isFinite()) { "non-finite FOV" }
        require(near > 0.0 && near.isFinite() && far > near && far.isFinite()) {
            "need 0 < near < far"
        }
        val left = near * tan(fov.angleLeft)
        val right = near * tan(fov.angleRight)
        val bottom = near * tan(fov.angleDown)
        val top = near * tan(fov.angleUp)
        require(right > left && top > bottom) { "FOV must span a non-empty frustum" }
        return frustum(left, right, bottom, top, near, far)
    }

    /**
     * Symmetric projection from a vertical FOV (radians) + aspect — the flat
     * world's shape (`WorldRenderer` uses 60° vertical). The rig never
     * re-derives the flat camera's projection; this is the per-eye
     * symmetric fallback only.
     */
    fun symmetricProjection(verticalFovRadians: Double, aspect: Double, near: Double, far: Double): DoubleArray {
        require(verticalFovRadians > 0.0 && verticalFovRadians < Math.PI && verticalFovRadians.isFinite()) {
            "vertical FOV must be in (0, PI)"
        }
        require(aspect > 0.0 && aspect.isFinite()) { "aspect must be > 0" }
        require(near > 0.0 && near.isFinite() && far > near && far.isFinite()) {
            "need 0 < near < far"
        }
        val top = near * tan(verticalFovRadians / 2.0)
        val right = top * aspect
        return frustum(-right, right, -top, top, near, far)
    }

    private fun frustum(
        left: Double, right: Double, bottom: Double, top: Double, near: Double, far: Double,
    ): DoubleArray {
        val m = DoubleArray(16)
        m[0] = 2.0 * near / (right - left)
        m[2] = (right + left) / (right - left)
        m[5] = 2.0 * near / (top - bottom)
        m[6] = (top + bottom) / (top - bottom)
        m[10] = -(far + near) / (far - near)
        m[11] = -2.0 * far * near / (far - near)
        m[14] = -1.0
        return m
    }

    /** Projects a view-space point through row-major [m] to NDC (divides by w). */
    fun project(m: DoubleArray, x: Double, y: Double, z: Double): DoubleArray {
        require(m.size == 16) { "projection matrix must have 16 components" }
        val w = m[12] * x + m[13] * y + m[14] * z + m[15]
        require(w != 0.0 && w.isFinite()) { "projection w is 0" }
        return doubleArrayOf(
            (m[0] * x + m[1] * y + m[2] * z + m[3]) / w,
            (m[4] * x + m[5] * y + m[6] * z + m[7]) / w,
            (m[8] * x + m[9] * y + m[10] * z + m[11]) / w,
        )
    }
}
