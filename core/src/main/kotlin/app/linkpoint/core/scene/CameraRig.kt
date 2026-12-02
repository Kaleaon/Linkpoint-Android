package app.linkpoint.core.scene

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Active camera control mode in the 3D world viewport. */
enum class CameraMode(val label: String) {
    /** Third-person orbit around the avatar (classic Second Life default). */
    ORBIT("Orbit"),
    /** First-person view from the avatar's head with reticle targeting. */
    MOUSELOOK("Mouselook"),
    /** Orbiting around a chosen world point or selected object/avatar. */
    FOCUS("Focus"),
    /** Free-flying camera offset decoupled from the avatar until reset. */
    FREE_PAN("Free Pan"),
}

/** Saved camera preset bookmark for Phototools. */
data class CameraBookmark(
    val id: String,
    val name: String,
    val yaw: Float,
    val pitch: Float,
    val distance: Float,
    val fovDegrees: Float = 60f,
    val mode: CameraMode = CameraMode.ORBIT,
)

/** OpenXR-ready stereo camera configuration (dual-eye IPD + pose offsets). */
data class StereoConfig(
    val enabled: Boolean = false,
    /** Interpupillary distance in meters (standard human average = 64 mm). */
    val ipdMeters: Float = 0.064f,
    /** Optional 6-DOF head offset from the OpenXR runtime pose. */
    val headOffset: Vec3 = Vec3.ZERO,
    val headRotation: Quat = Quat.IDENTITY,
    /** Near/far clip planes in meters. */
    val nearPlane: Float = 0.1f,
    val farPlane: Float = 512f,
)

/** One resolved eye or mono camera pose in region space (Z-up). */
data class CameraPose(
    val eye: Vec3,
    val center: Vec3,
    val up: Vec3 = Vec3(0f, 0f, 1f),
    val fovYDegrees: Float = 60f,
)

/**
 * Unified multi-mode, stereo-ready, and 360°-cubemap-ready camera rig.
 *
 * Keeps all camera math pure Kotlin and unit-testable, powering:
 * - Orbit / Mouselook / Focus-on-Object / Free-Pan controls (touch, keyboard, gamepad)
 * - 6-face cubemap poses for 360° equirectangular snapshots
 * - Dual-eye stereo left/right poses for OpenXR preparation
 */
class CameraRig {
    var mode: CameraMode = CameraMode.ORBIT
    var yaw: Float = 0f
    var pitch: Float = 0.32f
    var distance: Float = 7.5f
    var fovDegrees: Float = 60f
    var focusTarget: Vec3? = null
    var freeOffset: Vec3 = Vec3.ZERO
    var stereo: StereoConfig = StereoConfig()

    fun orbit(deltaYaw: Float, deltaPitch: Float) {
        yaw += deltaYaw
        val minPitch = if (mode == CameraMode.MOUSELOOK) -1.42f else -0.45f
        val maxPitch = 1.42f
        pitch = (pitch + deltaPitch).coerceIn(minPitch, maxPitch)
    }

    fun zoom(deltaMeters: Float) {
        if (mode == CameraMode.MOUSELOOK) {
            if (deltaMeters > 0.2f) {
                mode = CameraMode.ORBIT
                distance = 2.5f
            }
            return
        }
        distance = (distance + deltaMeters).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        if (distance <= MIN_DISTANCE + 0.05f && deltaMeters < 0f) {
            mode = CameraMode.MOUSELOOK
        }
    }

    fun pan(deltaRight: Float, deltaUp: Float) {
        if (mode != CameraMode.FREE_PAN) {
            mode = CameraMode.FREE_PAN
            freeOffset = Vec3.ZERO
        }
        val rightX = sin(yaw)
        val rightY = -cos(yaw)
        freeOffset = Vec3(
            freeOffset.x + rightX * deltaRight,
            freeOffset.y + rightY * deltaRight,
            freeOffset.z + deltaUp,
        )
    }

    fun focusOn(target: Vec3, focusDistance: Float = 4.5f) {
        mode = CameraMode.FOCUS
        focusTarget = target
        distance = focusDistance.coerceIn(1.2f, 48f)
    }

    fun toggleMouselook() {
        if (mode == CameraMode.MOUSELOOK) {
            mode = CameraMode.ORBIT
            distance = distance.coerceAtLeast(4.5f)
            pitch = pitch.coerceIn(-0.45f, 1.42f)
        } else {
            mode = CameraMode.MOUSELOOK
            pitch = pitch.coerceIn(-1.2f, 1.2f)
        }
    }

    fun cycleMode() {
        mode = when (mode) {
            CameraMode.ORBIT -> CameraMode.MOUSELOOK
            CameraMode.MOUSELOOK -> CameraMode.FREE_PAN
            CameraMode.FREE_PAN -> CameraMode.ORBIT
            CameraMode.FOCUS -> CameraMode.ORBIT
        }
        if (mode == CameraMode.ORBIT) {
            focusTarget = null
            freeOffset = Vec3.ZERO
        }
    }

    fun resetToDefault(avatarYaw: Float? = null) {
        mode = CameraMode.ORBIT
        focusTarget = null
        freeOffset = Vec3.ZERO
        distance = 7.5f
        pitch = 0.32f
        if (avatarYaw != null) yaw = avatarYaw
    }

    fun applyBookmark(b: CameraBookmark) {
        mode = b.mode
        yaw = b.yaw
        pitch = b.pitch
        distance = b.distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        fovDegrees = b.fovDegrees.coerceIn(25f, 110f)
    }

    /** Resolve the primary mono camera pose in region space given the resident's avatar anchor. */
    fun resolveMono(avatarPos: Vec3, avatarEyeHeight: Float = 1.62f): CameraPose {
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + avatarEyeHeight)
        return when (mode) {
            CameraMode.MOUSELOOK -> {
                val cp = cos(pitch)
                val lookDir = Vec3(cos(yaw) * cp, sin(yaw) * cp, -sin(pitch))
                val eye = head + stereo.headOffset
                CameraPose(eye = eye, center = eye + lookDir, fovYDegrees = fovDegrees)
            }
            CameraMode.FOCUS -> {
                val anchor = focusTarget ?: head
                orbitPoseAround(anchor)
            }
            CameraMode.FREE_PAN -> {
                val anchor = head + freeOffset
                orbitPoseAround(anchor)
            }
            CameraMode.ORBIT -> orbitPoseAround(head)
        }
    }

    private fun orbitPoseAround(anchor: Vec3): CameraPose {
        val horiz = distance * cos(pitch)
        val eye = Vec3(
            anchor.x - cos(yaw) * horiz,
            anchor.y - sin(yaw) * horiz,
            anchor.z + distance * sin(pitch),
        )
        return CameraPose(eye = eye, center = anchor, fovYDegrees = fovDegrees)
    }

    /**
     * Resolve stereo Left & Right eye poses for OpenXR / side-by-side stereo rendering,
     * offsetting each eye by `±ipd/2` along the camera's local right vector.
     */
    fun resolveStereoEyes(avatarPos: Vec3, avatarEyeHeight: Float = 1.62f): Pair<CameraPose, CameraPose> {
        val mono = resolveMono(avatarPos, avatarEyeHeight)
        val fwd = normalize(mono.center - mono.eye)
        val rotatedFwd = if (stereo.headRotation != Quat.IDENTITY) stereo.headRotation.rotate(fwd) else fwd
        val right = normalize(cross(rotatedFwd, mono.up))
        val halfIpd = stereo.ipdMeters * 0.5f
        val leftEye = Vec3(mono.eye.x - right.x * halfIpd, mono.eye.y - right.y * halfIpd, mono.eye.z - right.z * halfIpd)
        val rightEye = Vec3(mono.eye.x + right.x * halfIpd, mono.eye.y + right.y * halfIpd, mono.eye.z + right.z * halfIpd)
        val convergence = if (mode == CameraMode.MOUSELOOK) 10f else distance.coerceAtLeast(2f)
        val leftCenter = leftEye + rotatedFwd * convergence
        val rightCenter = rightEye + rotatedFwd * convergence
        return CameraPose(leftEye, leftCenter, mono.up, mono.fovYDegrees) to
            CameraPose(rightEye, rightCenter, mono.up, mono.fovYDegrees)
    }

    /**
     * Return the 6 aligned 90° FOV camera poses (+X, -X, +Y, -Y, +Z, -Z) around [origin]
     * used to capture a seamless 360° cubemap for equirectangular panorama stitching.
     */
    fun cubemapPoses(origin: Vec3): List<CameraPose> = listOf(
        CameraPose(origin, origin + Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f), 90f),   // +X East (Front)
        CameraPose(origin, origin + Vec3(-1f, 0f, 0f), Vec3(0f, 0f, 1f), 90f),  // -X West (Back)
        CameraPose(origin, origin + Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f), 90f),   // +Y North (Left)
        CameraPose(origin, origin + Vec3(0f, -1f, 0f), Vec3(0f, 0f, 1f), 90f),  // -Y South (Right)
        CameraPose(origin, origin + Vec3(0f, 0f, 1f), Vec3(-1f, 0f, 0f), 90f),  // +Z Zenith (Up)
        CameraPose(origin, origin + Vec3(0f, 0f, -1f), Vec3(1f, 0f, 0f), 90f),  // -Z Nadir (Down)
    )

    companion object {
        const val MIN_DISTANCE = 1.2f
        const val MAX_DISTANCE = 64f

        private operator fun Vec3.times(s: Float) = Vec3(x * s, y * s, z * s)
        private fun cross(a: Vec3, b: Vec3) = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
        private fun normalize(v: Vec3): Vec3 {
            val l = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (l > 1e-6f) Vec3(v.x / l, v.y / l, v.z / l) else Vec3(1f, 0f, 0f)
        }
    }
}
