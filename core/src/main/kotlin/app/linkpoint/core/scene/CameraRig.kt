package app.linkpoint.core.scene

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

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
    ;

    /** True when turning the camera should turn the avatar's facing heading in lockstep. */
    val couplesAvatarHeading: Boolean
        get() = this == ORBIT || this == MOUSELOOK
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
    fun serialize(): String =
        "$yawOffsetRad|$pitchRad|$distanceMeters|${if (decouplesAvatar) 1 else 0}"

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
                distanceMeters = dist.coerceIn(CameraRig.MIN_DISTANCE, CameraRig.MAX_DISTANCE),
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
)

/** Saved camera preset bookmark for Phototools. */
data class CameraBookmark(
    val id: String,
    val name: String,
    val yaw: Float,
    val pitch: Float,
    val distance: Float,
    val fovDegrees: Float = CameraRig.DEFAULT_FOV_DEGREES,
    val mode: CameraMode = CameraMode.ORBIT,
    val focusTarget: Vec3? = null,
    val freeOffset: Vec3 = Vec3.ZERO,
    val rollDegrees: Float = 0f,
) {
    /** Return a sanitized copy with all numeric fields finite and clamped to safe ranges. */
    fun sanitized(): CameraBookmark {
        val safeName = name.trim().take(MAX_NAME_LENGTH).ifEmpty { "Saved Shot" }
        val safeId = id.trim().take(64).ifEmpty { safeName }
        val minPitch = if (mode == CameraMode.MOUSELOOK) -1.42f else -0.45f
        val safePitch = pitch.takeIf { it.isFinite() }?.coerceIn(minPitch, 1.42f) ?: CameraRig.DEFAULT_PITCH
        val safeDistance = distance.takeIf { it.isFinite() }
            ?.coerceIn(CameraRig.MIN_DISTANCE, CameraRig.MAX_DISTANCE)
            ?: CameraRig.DEFAULT_DISTANCE
        val safeFov = fovDegrees.takeIf { it.isFinite() }
            ?.coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES)
            ?: CameraRig.DEFAULT_FOV_DEGREES
        val safeRoll = CameraRig.clampRollDegrees(rollDegrees)
        val safeFocus = focusTarget?.takeIf { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
            ?.let { Vec3(it.x.coerceIn(-4096f, 4096f), it.y.coerceIn(-4096f, 4096f), it.z.coerceIn(-4096f, 4096f)) }
        val safeFree = if (freeOffset.x.isFinite() && freeOffset.y.isFinite() && freeOffset.z.isFinite()) {
            Vec3(
                freeOffset.x.coerceIn(-256f, 256f),
                freeOffset.y.coerceIn(-256f, 256f),
                freeOffset.z.coerceIn(-256f, 256f),
            )
        } else {
            Vec3.ZERO
        }
        return CameraBookmark(
            id = safeId,
            name = safeName,
            yaw = CameraRig.wrapAngle(yaw),
            pitch = safePitch,
            distance = safeDistance,
            fovDegrees = safeFov,
            mode = mode,
            focusTarget = safeFocus,
            freeOffset = safeFree,
            rollDegrees = safeRoll,
        )
    }

    companion object {
        const val MAX_NAME_LENGTH = 64
        const val MAX_SAVED_BOOKMARKS = 32
    }
}

/** Validated JSON codec for persisting [CameraBookmark] presets without risking startup crashes. */
object CameraBookmarkCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(bookmarks: List<CameraBookmark>): String {
        val safeList = bookmarks
            .asSequence()
            .map { it.sanitized() }
            .take(CameraBookmark.MAX_SAVED_BOOKMARKS)
            .toList()
        val arr = buildJsonArray {
            for (b in safeList) {
                addJsonObject {
                    put("id", b.id)
                    put("name", b.name)
                    put("yaw", b.yaw)
                    put("pitch", b.pitch)
                    put("distance", b.distance)
                    put("fovDegrees", b.fovDegrees)
                    put("mode", b.mode.name)
                    put("rollDegrees", b.rollDegrees)
                    b.focusTarget?.let { ft ->
                        putJsonObject("focusTarget") {
                            put("x", ft.x)
                            put("y", ft.y)
                            put("z", ft.z)
                        }
                    }
                    if (b.freeOffset != Vec3.ZERO) {
                        putJsonObject("freeOffset") {
                            put("x", b.freeOffset.x)
                            put("y", b.freeOffset.y)
                            put("z", b.freeOffset.z)
                        }
                    }
                }
            }
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<CameraBookmark> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return emptyList()
        val out = ArrayList<CameraBookmark>(minOf(root.size, CameraBookmark.MAX_SAVED_BOOKMARKS))
        val seenNames = HashSet<String>()
        for (elem in root) {
            if (out.size >= CameraBookmark.MAX_SAVED_BOOKMARKS) break
            val obj = elem as? JsonObject ?: continue
            val name = obj.stringOrNull("name")?.trim()?.take(CameraBookmark.MAX_NAME_LENGTH)
            if (name.isNullOrEmpty() || !seenNames.add(name)) continue
            val id = obj.stringOrNull("id")?.trim()?.take(64).orEmpty().ifEmpty { name }
            val yaw = obj.floatOrNull("yaw") ?: 0f
            val pitch = obj.floatOrNull("pitch") ?: CameraRig.DEFAULT_PITCH
            val distance = obj.floatOrNull("distance") ?: CameraRig.DEFAULT_DISTANCE
            val fov = obj.floatOrNull("fovDegrees") ?: CameraRig.DEFAULT_FOV_DEGREES
            val roll = obj.floatOrNull("rollDegrees") ?: 0f
            val modeName = obj.stringOrNull("mode")
            val mode = CameraMode.entries.firstOrNull { it.name == modeName } ?: CameraMode.ORBIT
            val focusTarget = (obj["focusTarget"] as? JsonObject)?.toVec3OrNull()
            val freeOffset = (obj["freeOffset"] as? JsonObject)?.toVec3OrNull() ?: Vec3.ZERO
            out += CameraBookmark(
                id = id,
                name = name,
                yaw = yaw,
                pitch = pitch,
                distance = distance,
                fovDegrees = fov,
                mode = mode,
                focusTarget = focusTarget,
                freeOffset = freeOffset,
                rollDegrees = roll,
            ).sanitized()
        }
        return out
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.floatOrNull(key: String): Float? =
        (this[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.toVec3OrNull(): Vec3? {
        val x = floatOrNull("x") ?: return null
        val y = floatOrNull("y") ?: return null
        val z = floatOrNull("z") ?: return null
        return Vec3(x, y, z)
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

/**
 * Unified multi-mode, stereo-ready, and 360°-cubemap-ready camera rig.
 *
 * Keeps all camera math pure Kotlin and unit-testable, powering:
 * - Follow (locked behind avatar head, coupled turning), Mouselook, Free Orbit, and Camera Pan
 * - Deterministic relative snap-angle presets + user-saved custom angle + reset to default
 * - 6-face cubemap poses for 360° equirectangular snapshots
 * - Dual-eye stereo left/right poses for OpenXR preparation
 */
class CameraRig {
    var mode: CameraMode = CameraMode.ORBIT
    var yaw: Float = 0f
    var pitch: Float = DEFAULT_PITCH
    var distance: Float = DEFAULT_DISTANCE
    var fovDegrees: Float = DEFAULT_FOV_DEGREES
    var rollDegrees: Float = 0f
    var focusTarget: Vec3? = null
    var freeOffset: Vec3 = Vec3.ZERO
    /** Relative yaw offset maintained while in coupled follow mode (0f = directly behind avatar head). */
    var lockedYawOffset: Float = 0f
    var stereo: StereoConfig = StereoConfig()

    /** Copy camera pose, mode, offsets, and stereo configuration from another rig (e.g. during backend swap). */
    fun copyFrom(other: CameraRig) {
        mode = other.mode
        yaw = other.yaw
        pitch = other.pitch
        distance = other.distance
        fovDegrees = other.fovDegrees
        rollDegrees = other.rollDegrees
        focusTarget = other.focusTarget
        freeOffset = other.freeOffset
        lockedYawOffset = other.lockedYawOffset
        stereo = other.stereo
    }

    fun orbit(deltaYaw: Float, deltaPitch: Float) {
        yaw = wrapAngle(yaw + deltaYaw)
        val minPitch = if (mode == CameraMode.MOUSELOOK) -1.42f else -0.45f
        val maxPitch = 1.42f
        pitch = (pitch + deltaPitch).coerceIn(minPitch, maxPitch)
    }

    /**
     * Handle a single-finger viewport drag gesture according to the active [mode]:
     * - [CameraMode.FREE_PAN]: pans the camera smoothly without changing yaw or turning the avatar.
     * - [CameraMode.FOCUS]: orbits the camera around the avatar/target without turning the avatar.
     * - [CameraMode.ORBIT] / [CameraMode.MOUSELOOK]: turns camera yaw & pitch (which turns the avatar).
     */
    fun handleTouchDrag(deltaXPx: Float, deltaYPx: Float) {
        if (deltaXPx == 0f && deltaYPx == 0f) return
        if (mode == CameraMode.FREE_PAN) {
            val panScale = (distance * 0.0022f).coerceIn(0.006f, 0.09f)
            pan(deltaRight = -deltaXPx * panScale, deltaUp = deltaYPx * panScale)
        } else {
            orbit(deltaYaw = -deltaXPx * 0.006f, deltaPitch = deltaYPx * 0.004f)
        }
    }

    fun zoom(deltaMeters: Float) {
        if (mode == CameraMode.MOUSELOOK) {
            if (deltaMeters > 0.2f) {
                mode = CameraMode.ORBIT
                lockedYawOffset = 0f
                distance = 2.5f
            }
            return
        }
        distance = (distance + deltaMeters).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        if (distance <= MIN_DISTANCE + 0.05f && deltaMeters < 0f && mode == CameraMode.ORBIT) {
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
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

    /** Switch to movement follow mode locked directly behind the avatar's head. */
    fun enterMovementFollow(avatarYaw: Float) {
        mode = CameraMode.ORBIT
        focusTarget = null
        freeOffset = Vec3.ZERO
        lockedYawOffset = 0f
        yaw = wrapAngle(avatarYaw)
    }

    /** Switch to camera-only free orbit around the avatar without moving or turning the avatar. */
    fun enterCameraOnlyOrbit() {
        mode = CameraMode.FOCUS
        focusTarget = null
        freeOffset = Vec3.ZERO
    }

    /** Switch to camera-only pan mode starting from the current view without moving the avatar. */
    fun enterCameraOnlyPan() {
        if (mode != CameraMode.FREE_PAN) {
            mode = CameraMode.FREE_PAN
            focusTarget = null
            freeOffset = Vec3.ZERO
        }
    }

    fun toggleMouselook() {
        if (mode == CameraMode.MOUSELOOK) {
            mode = CameraMode.ORBIT
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            distance = distance.coerceAtLeast(4.5f)
            pitch = pitch.coerceIn(-0.45f, 1.42f)
        } else {
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            pitch = pitch.coerceIn(-1.2f, 1.2f)
        }
    }

    fun cycleMode(avatarYaw: Float? = null) {
        mode = when (mode) {
            CameraMode.ORBIT -> CameraMode.FOCUS
            CameraMode.FOCUS -> CameraMode.FREE_PAN
            CameraMode.FREE_PAN -> CameraMode.MOUSELOOK
            CameraMode.MOUSELOOK -> CameraMode.ORBIT
        }
        when (mode) {
            CameraMode.ORBIT -> {
                focusTarget = null
                freeOffset = Vec3.ZERO
                lockedYawOffset = 0f
                if (avatarYaw != null) yaw = wrapAngle(avatarYaw)
            }
            CameraMode.MOUSELOOK -> {
                focusTarget = null
                freeOffset = Vec3.ZERO
                lockedYawOffset = 0f
                if (avatarYaw != null) yaw = wrapAngle(avatarYaw)
                pitch = pitch.coerceIn(-1.2f, 1.2f)
            }
            CameraMode.FOCUS -> {
                focusTarget = null
                freeOffset = Vec3.ZERO
            }
            CameraMode.FREE_PAN -> {
                focusTarget = null
                freeOffset = Vec3.ZERO
            }
        }
    }

    /** Snap camera cleanly to a preset angle relative to [avatarYaw] without cumulative drift. */
    fun snapToPreset(preset: CameraSnapPreset, avatarYaw: Float) {
        focusTarget = null
        freeOffset = Vec3.ZERO
        if (preset.decouplesAvatar) {
            mode = CameraMode.FOCUS
            lockedYawOffset = 0f
        } else {
            mode = CameraMode.ORBIT
            lockedYawOffset = preset.yawOffsetRad
        }
        yaw = wrapAngle(avatarYaw + preset.yawOffsetRad)
        pitch = preset.pitchRad.coerceIn(-0.45f, 1.42f)
        distance = preset.distanceMeters.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
    }

    /** Snap camera to a user-saved custom angle relative to [avatarYaw]. */
    fun snapToCustomAngle(angle: CameraSnapAngle, avatarYaw: Float) {
        focusTarget = null
        freeOffset = Vec3.ZERO
        if (angle.decouplesAvatar) {
            mode = CameraMode.FOCUS
            lockedYawOffset = 0f
        } else {
            mode = CameraMode.ORBIT
            lockedYawOffset = wrapAngle(angle.yawOffsetRad)
        }
        yaw = wrapAngle(avatarYaw + angle.yawOffsetRad)
        pitch = angle.pitchRad.coerceIn(-0.45f, 1.42f)
        distance = angle.distanceMeters.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
    }

    /** Capture the current camera angle relative to [avatarYaw] so the user can snap back to it later. */
    fun captureCustomAngle(avatarYaw: Float): CameraSnapAngle = CameraSnapAngle(
        yawOffsetRad = wrapAngle(yaw - avatarYaw),
        pitchRad = pitch.coerceIn(-0.45f, 1.42f),
        distanceMeters = distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE),
        decouplesAvatar = !mode.couplesAvatarHeading,
    )

    /**
     * Resolve the avatar's target facing heading for movement updates:
     * - Coupled modes ([CameraMode.ORBIT], [CameraMode.MOUSELOOK]): follows camera yaw minus [lockedYawOffset].
     * - Camera-only modes ([CameraMode.FOCUS], [CameraMode.FREE_PAN]): leaves [currentAvatarYaw] untouched.
     */
    fun avatarHeadingForMovement(currentAvatarYaw: Float): Float =
        if (mode.couplesAvatarHeading) wrapAngle(yaw - lockedYawOffset) else wrapAngle(currentAvatarYaw)

    fun resetToDefault(avatarYaw: Float? = null) {
        mode = CameraMode.ORBIT
        focusTarget = null
        freeOffset = Vec3.ZERO
        lockedYawOffset = 0f
        distance = DEFAULT_DISTANCE
        pitch = DEFAULT_PITCH
        fovDegrees = DEFAULT_FOV_DEGREES
        rollDegrees = 0f
        if (avatarYaw != null) yaw = wrapAngle(avatarYaw)
    }

    fun applyBookmark(b: CameraBookmark) {
        val safe = b.sanitized()
        mode = safe.mode
        focusTarget = if (safe.mode == CameraMode.FOCUS) safe.focusTarget else null
        freeOffset = if (safe.mode == CameraMode.FREE_PAN) safe.freeOffset else Vec3.ZERO
        lockedYawOffset = 0f
        yaw = safe.yaw
        pitch = safe.pitch
        distance = safe.distance
        fovDegrees = safe.fovDegrees
        rollDegrees = safe.rollDegrees
    }

    /** Resolve the primary mono camera pose in region space given the resident's avatar anchor. */
    fun resolveMono(avatarPos: Vec3, avatarEyeHeight: Float = 1.62f): CameraPose {
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + avatarEyeHeight)
        val safeFov = clampFovDegrees(fovDegrees)
        val basePose = when (mode) {
            CameraMode.MOUSELOOK -> {
                val cp = cos(pitch)
                val lookDir = Vec3(cos(yaw) * cp, sin(yaw) * cp, -sin(pitch))
                val eye = head + stereo.headOffset
                CameraPose(eye = eye, center = eye + lookDir, fovYDegrees = safeFov)
            }
            CameraMode.FOCUS -> {
                val anchor = focusTarget ?: head
                orbitPoseAround(anchor, safeFov)
            }
            CameraMode.FREE_PAN -> {
                val anchor = head + freeOffset
                orbitPoseAround(anchor, safeFov)
            }
            CameraMode.ORBIT -> orbitPoseAround(head, safeFov)
        }
        val rolledUp = computeRolledUp(basePose.eye, basePose.center, rollDegrees)
        return if (rolledUp == basePose.up) basePose else basePose.copy(up = rolledUp)
    }

    private fun orbitPoseAround(anchor: Vec3, safeFov: Float): CameraPose {
        val horiz = distance * cos(pitch)
        val eye = Vec3(
            anchor.x - cos(yaw) * horiz,
            anchor.y - sin(yaw) * horiz,
            anchor.z + distance * sin(pitch),
        )
        return CameraPose(eye = eye, center = anchor, fovYDegrees = safeFov)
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
        const val DEFAULT_DISTANCE = 7.5f
        const val DEFAULT_PITCH = 0.32f
        const val MIN_FOV_DEGREES = 10f
        const val MAX_FOV_DEGREES = 150f
        const val DEFAULT_FOV_DEGREES = 60f
        const val MIN_ROLL_DEGREES = -180f
        const val MAX_ROLL_DEGREES = 180f

        fun clampFovDegrees(fov: Float): Float =
            fov.takeIf { it.isFinite() }?.coerceIn(MIN_FOV_DEGREES, MAX_FOV_DEGREES) ?: DEFAULT_FOV_DEGREES

        fun clampRollDegrees(roll: Float): Float =
            roll.takeIf { it.isFinite() }?.coerceIn(MIN_ROLL_DEGREES, MAX_ROLL_DEGREES) ?: 0f

        /**
         * Rotate the Z-up camera basis around the forward view axis by [rollDegrees] (`-180..+180`).
         * Returns exact `Vec3(0f, 0f, 1f)` when roll is effectively zero.
         */
        fun computeRolledUp(eye: Vec3, center: Vec3, rollDegrees: Float): Vec3 {
            val safeRoll = clampRollDegrees(rollDegrees)
            if (abs(safeRoll) < 1e-4f) return Vec3(0f, 0f, 1f)
            val fwd = normalize(center - eye)
            val worldUp = if (abs(fwd.z) > 0.999f) Vec3(0f, 1f, 0f) else Vec3(0f, 0f, 1f)
            val right = normalize(cross(fwd, worldUp))
            val baseUp = normalize(cross(right, fwd))
            val rad = Math.toRadians(safeRoll.toDouble()).toFloat()
            val c = cos(rad)
            val s = sin(rad)
            return normalize(
                Vec3(
                    baseUp.x * c + right.x * s,
                    baseUp.y * c + right.y * s,
                    baseUp.z * c + right.z * s,
                ),
            )
        }

        /** Wrap an angle in radians into `(-PI, PI]`. */
        fun wrapAngle(radians: Float): Float {
            if (!radians.isFinite()) return 0f
            val pi = PI.toFloat()
            if (radians > -pi && radians <= pi) return radians
            val twoPi = (2.0 * PI).toFloat()
            var a = (radians + pi) % twoPi
            if (a < 0f) a += twoPi
            return a - pi
        }

        /**
         * Pure movement-dispatch decision for one control tick.
         *
         * Guarantees:
         * 1. In coupled movement modes ([CameraMode.ORBIT], [CameraMode.MOUSELOOK]), turning the
         *    camera rotates the avatar's [avatarYaw] and emits a turn flag (`+1` / `-1`) while
         *    the heading is changing so Second Life / OpenSim simulators immediately rotate the
         *    avatar body even when standing still.
         * 2. In camera-only modes ([CameraMode.FOCUS], [CameraMode.FREE_PAN]), camera panning or
         *    orbiting NEVER alters [avatarYaw] and NEVER dispatches movement/turn updates unless
         *    explicit locomotion controls ([hasMovementInput]) are pressed.
         */
        fun resolveMovementStep(
            mode: CameraMode,
            cameraYaw: Float,
            lockedYawOffset: Float,
            currentAvatarYaw: Float,
            lastDispatchedAvatarYaw: Float,
            hasMovementInput: Boolean,
            explicitTurn: Int,
            stateChanged: Boolean,
            moveRefreshDue: Boolean,
            autoPilotIdle: Boolean,
            cameraTurnPulseActive: Boolean,
        ): CameraMovementStep {
            val coupled = mode.couplesAvatarHeading
            val targetAvatarYaw = if (coupled) {
                wrapAngle(cameraYaw - lockedYawOffset)
            } else {
                wrapAngle(currentAvatarYaw)
            }
            val yawDelta = wrapAngle(targetAvatarYaw - lastDispatchedAvatarYaw)
            val yawThreshold = if (hasMovementInput) 0.02f else 0.03f
            val avatarYawChanged = coupled && abs(yawDelta) > yawThreshold

            val effectiveTurn = when {
                explicitTurn != 0 -> explicitTurn
                avatarYawChanged && autoPilotIdle -> if (yawDelta > 0f) 1 else -1
                else -> 0
            }

            // When a camera-driven turn pulse finishes, dispatch one clean turn=0 frame so the
            // simulator stops spinning the avatar and locks onto the final bodyYaw.
            val turnSettled = !avatarYawChanged && !hasMovementInput && cameraTurnPulseActive
            val shouldDispatch = stateChanged ||
                (hasMovementInput && (moveRefreshDue || avatarYawChanged)) ||
                (avatarYawChanged && autoPilotIdle) ||
                turnSettled

            return CameraMovementStep(
                shouldDispatch = shouldDispatch,
                avatarYaw = targetAvatarYaw,
                effectiveTurn = effectiveTurn,
            )
        }

        private fun cross(a: Vec3, b: Vec3) = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
        private fun normalize(v: Vec3): Vec3 {
            val l = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (l > 1e-6f) Vec3(v.x / l, v.y / l, v.z / l) else Vec3(1f, 0f, 0f)
        }
    }
}
