package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.PI

/** Active camera control mode in the 3D world viewport. */
enum class CameraMode(val label: String) {
    /** Third-person movement mode locked behind the avatar's head; turning the camera turns the avatar. */
    ORBIT("Follow"),

    /** First-person view from the avatar's head with reticle targeting; turning the camera turns the avatar. */
    MOUSELOOK("Mouselook"),

    /** Camera-only orbit around the avatar or a focused world point without moving or turning the avatar. */
    FOCUS("Free Orbit"),

    /** Camera-only free pan decoupled from the avatar; dragging pans the camera without moving the avatar. */
    FREE_PAN("Camera Pan"),

    /** Free-flying 6DoF camera decoupled from the avatar with damped flight and optional auto-leveling. */
    FLYCAM("Flycam"),
    ;

    /** True when turning the camera should turn the avatar's facing heading in lockstep. */
    val couplesAvatarHeading: Boolean
        get() = this == ORBIT || this == MOUSELOOK

    /** True when the camera is decoupled from normal avatar follow/mouselook. */
    val isDecoupled: Boolean
        get() = this == FOCUS || this == FREE_PAN || this == FLYCAM
}

/**
 * Target anchor for [CameraMode.FOCUS], supporting both static world coordinates and live
 * entity tracking via [localId] and/or [fullId].
 */
data class CameraFocusTarget(
    val fallbackPosition: Vec3,
    val localId: Long? = null,
    val fullId: UUID? = null,
    val displayName: String? = null,
) {
    /** True when this target can be resolved dynamically against [SceneStore] each frame. */
    val isTrackedEntity: Boolean
        get() = localId != null || fullId != null
}

/** Deterministic camera angle presets relative to the avatar's current facing yaw. */
enum class CameraSnapPreset(
    val label: String,
    val yawOffsetRad: Float,
    val pitchRad: Float,
    val distanceMeters: Float,
    val decouplesAvatar: Boolean,
) {
    BEHIND(
        label = "Behind",
        yawOffsetRad = 0f,
        pitchRad = CameraRig.DEFAULT_PITCH,
        distanceMeters = CameraRig.DEFAULT_DISTANCE,
        decouplesAvatar = false,
    ),
    SHOULDER(
        label = "Shoulder",
        yawOffsetRad = 0.24f,
        pitchRad = 0.18f,
        distanceMeters = 3.2f,
        decouplesAvatar = false,
    ),
    FRONT(
        label = "Front",
        yawOffsetRad = PI.toFloat(),
        pitchRad = 0.14f,
        distanceMeters = 3.8f,
        decouplesAvatar = true,
    ),
    LEFT(
        label = "Left",
        yawOffsetRad = (PI / 2.0).toFloat(),
        pitchRad = 0.18f,
        distanceMeters = 4.6f,
        decouplesAvatar = true,
    ),
    RIGHT(
        label = "Right",
        yawOffsetRad = -(PI / 2.0).toFloat(),
        pitchRad = 0.18f,
        distanceMeters = 4.6f,
        decouplesAvatar = true,
    ),
    OVERHEAD(
        label = "Overhead",
        yawOffsetRad = 0f,
        pitchRad = 1.15f,
        distanceMeters = 12.0f,
        decouplesAvatar = false,
    ),
}

/** User-saved camera snap angle relative to the avatar's facing heading. */
data class CameraSnapAngle(
    val yawOffsetRad: Float,
    val pitchRad: Float,
    val distanceMeters: Float,
    val decouplesAvatar: Boolean,
) {
    fun serialize(): String = "$yawOffsetRad|$pitchRad|$distanceMeters|${if (decouplesAvatar) 1 else 0}"

    companion object {
        fun parse(raw: String?): CameraSnapAngle? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.trim().split('|')
            if (parts.size != 4) return null
            val yawOffset = parts[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            val pitch = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            val dist = parts[2].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            val decouples = when (parts[3]) {
                "1", "true" -> true
                "0", "false" -> false
                else -> return null
            }
            return CameraSnapAngle(
                yawOffsetRad = CameraRig.wrapAngle(yawOffset),
                pitchRad = pitch.coerceIn(-0.45f, 1.42f),
                distanceMeters = dist.coerceIn(CameraRig.MIN_DISTANCE, CameraRig.UNCONSTRAINED_MAX_DISTANCE),
                decouplesAvatar = decouples,
            )
        }
    }
}

/** Pure decision output describing whether and how a frame should dispatch avatar movement/turning. */
data class CameraMovementStep(
    val shouldDispatch: Boolean,
    val avatarYaw: Float,
    val effectiveTurn: Int,
    val headingChangedFromCamera: Boolean = false,
)

/** Saved camera preset bookmark for Phototools. */
data class CameraBookmark(
    val id: String,
    val name: String,
    val yaw: Float,
    val pitch: Float,
    val distance: Float,
    val fovDegrees: Float = 60f,
    val mode: CameraMode = CameraMode.ORBIT,
    /** Orbit anchor restored in [CameraMode.FOCUS]; null orbits the avatar. */
    val focusTarget: Vec3? = null,
    /** Pan offset restored in [CameraMode.FREE_PAN]. */
    val freeOffset: Vec3 = Vec3.ZERO,
    /** Camera roll in degrees, restored on apply. */
    val rollDegrees: Float = 0f,
    val dofFocusDistanceMeters: Float? = null,
    /** World-space eye position restored in [CameraMode.FLYCAM]; null for non-Flycam bookmarks. */
    val flycamEyePosition: Vec3? = null,
) {
    companion object {
        const val MAX_SAVED_BOOKMARKS = 50
        const val MAX_NAME_LENGTH = 64
    }
}

/** User-configured camera look sensitivity and axis inversion preferences applied to drag orbits. */
data class CameraLookPreferences(
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    val invertX: Boolean = false,
    val invertY: Boolean = false,
) {
    /** Returns a finite, positive sensitivity value clamped to safe operational bounds. */
    fun sanitizedSensitivity(): Float = if (sensitivity.isFinite()) sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY) else DEFAULT_SENSITIVITY

    companion object {
        const val DEFAULT_SENSITIVITY: Float = 1.0f
        const val MIN_SENSITIVITY: Float = 0.05f
        const val MAX_SENSITIVITY: Float = 5.0f
    }
}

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

/** Resolved eye pose and normalized local viewport coordinates for mono or split side-by-side stereo rendering. */
data class EyeViewportMapping(
    val pose: CameraPose,
    val normX: Float,
    val normY: Float,
    val aspect: Float,
    val viewportOffsetX: Int,
    val viewportWidth: Int,
    val isRightEye: Boolean,
)
