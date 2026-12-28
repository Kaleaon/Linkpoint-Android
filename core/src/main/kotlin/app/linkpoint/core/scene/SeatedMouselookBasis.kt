package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class SeatedRotationSource { NONE, SEAT, AVATAR }

internal data class SeatedLocalAngles(
    val yaw: Float,
    val pitch: Float,
)

/**
 * Encapsulates seat-frame local mouselook angles and transition helpers so [CameraRig]
 * stays concise while keeping world-space `(yaw, pitch)` synchronized.
 */
internal class SeatedMouselookState {
    var rotationSource: SeatedRotationSource = SeatedRotationSource.NONE
    var active: Boolean = false
    var localYaw: Float = 0f
    var localPitch: Float = 0f

    fun clear() {
        rotationSource = SeatedRotationSource.NONE
        active = false
    }

    fun copyFrom(other: SeatedMouselookState) {
        rotationSource = other.rotationSource
        active = other.active
        localYaw = other.localYaw
        localPitch = other.localPitch
    }

    fun enterFromOrbitPitch(
        worldYaw: Float,
        orbitPitch: Float,
        refRot: Quat?,
        writeWorldAngles: (Float, Float) -> Unit,
        writeStandingPitch: (Float) -> Unit,
    ) {
        val worldMouselookPitch = (-orbitPitch).coerceIn(-1.2f, 1.2f)
        if (refRot != null) {
            val local = SeatedMouselookBasis.worldToLocal(worldYaw, worldMouselookPitch, refRot, 0f)
            localYaw = local.yaw
            localPitch = local.pitch
            active = true
            writeWorldAngles(worldYaw, worldMouselookPitch)
        } else {
            active = false
            writeStandingPitch(worldMouselookPitch)
        }
    }

    fun exitToOrbitPitch(
        worldYaw: Float,
        worldPitch: Float,
        refRot: Quat?,
        writeWorldAngles: (Float, Float) -> Unit,
        writeStandingPitch: (Float) -> Unit,
    ) {
        if (!active) {
            writeStandingPitch((-worldPitch).coerceIn(-0.45f, 1.42f))
            return
        }
        active = false
        if (refRot != null) {
            val world = SeatedMouselookBasis.localToWorld(localYaw, localPitch, refRot, worldYaw)
            writeWorldAngles(world.yaw, (-world.pitch).coerceIn(-0.45f, 1.42f))
        } else {
            writeStandingPitch((-worldPitch).coerceIn(-0.45f, 1.42f))
        }
    }

    fun syncLocalFromWorld(worldYaw: Float, worldPitch: Float, refRot: Quat?) {
        if (refRot == null) return
        val local = SeatedMouselookBasis.worldToLocal(worldYaw, worldPitch, refRot, localYaw)
        localYaw = local.yaw
        localPitch = local.pitch
    }

    fun syncWorldFromLocal(
        fallbackWorldYaw: Float,
        refRot: Quat?,
        writeWorldAngles: (Float, Float) -> Unit,
    ) {
        if (refRot == null) return
        val world = SeatedMouselookBasis.localToWorld(localYaw, localPitch, refRot, fallbackWorldYaw)
        writeWorldAngles(world.yaw, world.pitch.coerceIn(-1.42f, 1.42f))
    }

    fun onRotationUpdated(
        isMouselook: Boolean,
        oldRot: Quat?,
        oldSource: SeatedRotationSource,
        newRot: Quat?,
        newSource: SeatedRotationSource,
        worldYaw: Float,
        worldPitch: Float,
        writeWorldAngles: (Float, Float) -> Unit,
    ) {
        rotationSource = newSource
        if (!isMouselook) {
            active = false
            return
        }
        if (newSource == SeatedRotationSource.NONE || newRot == null) {
            if (active && oldRot != null) {
                val world = SeatedMouselookBasis.localToWorld(localYaw, localPitch, oldRot, worldYaw)
                active = false
                writeWorldAngles(world.yaw, world.pitch.coerceIn(-1.42f, 1.42f))
            } else {
                active = false
            }
            return
        }
        if (!active || oldSource == SeatedRotationSource.NONE) {
            val local = SeatedMouselookBasis.worldToLocal(worldYaw, worldPitch, newRot, 0f)
            localYaw = local.yaw
            localPitch = local.pitch
            active = true
        } else if (oldSource != newSource && oldRot != null) {
            val worldDir = SeatedMouselookBasis.localToWorldDir(localYaw, localPitch, oldRot)
            val local = SeatedMouselookBasis.worldDirToLocal(worldDir, newRot, localYaw)
            localYaw = local.yaw
            localPitch = local.pitch
            syncWorldFromLocal(worldYaw, newRot, writeWorldAngles)
        } else {
            syncWorldFromLocal(worldYaw, newRot, writeWorldAngles)
        }
    }
}

/**
 * Pure quaternion basis and angle-conversion helpers for seat-frame local mouselook,
 * rotated seated eye placement, and pose-up-relative camera roll.
 */
internal object SeatedMouselookBasis {

    /**
     * Validate and normalize [q], returning null for non-finite or near-zero quaternions and
     * returning [q] without allocation when already unit-length.
     */
    fun sanitizeRotation(q: Quat?): Quat? {
        if (q == null) return null
        if (!q.x.isFinite() || !q.y.isFinite() || !q.z.isFinite() || !q.w.isFinite()) return null
        val lenSq = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w
        if (!lenSq.isFinite() || lenSq <= 1e-12f) return null
        if (abs(lenSq - 1f) <= 1e-5f) return q
        val invLen = 1f / sqrt(lenSq)
        return Quat(q.x * invLen, q.y * invLen, q.z * invLen, q.w * invLen)
    }

    /** Compute the world-space head anchor by rotating `(0, 0, avatarEyeHeight)` when seated. */
    fun resolveHeadAnchor(avatarPos: Vec3, avatarEyeHeight: Float, seatedRot: Quat?): Vec3 {
        if (seatedRot == null) {
            return Vec3(avatarPos.x, avatarPos.y, avatarPos.z + avatarEyeHeight)
        }
        val eyeOffset = seatedRot.rotate(Vec3(0f, 0f, avatarEyeHeight))
        return Vec3(avatarPos.x + eyeOffset.x, avatarPos.y + eyeOffset.y, avatarPos.z + eyeOffset.z)
    }

    /** Compose seat-local `(localYaw, localPitch)` inside [seatedRot] to produce lookDir and tilted up. */
    fun resolveMouselookPose(
        eye: Vec3,
        localYaw: Float,
        localPitch: Float,
        seatedRot: Quat,
        fovYDegrees: Float,
    ): CameraPose {
        val cp = cos(localPitch)
        val sp = sin(localPitch)
        val cy = cos(localYaw)
        val sy = sin(localYaw)
        val localLook = Vec3(cy * cp, sy * cp, sp)
        val localUp = Vec3(-cy * sp, -sy * sp, cp)
        val lookDir = seatedRot.rotate(localLook).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val upDir = seatedRot.rotate(localUp).normalized(1e-6f, Vec3(0f, 0f, 1f))
        return CameraPose(eye = eye, center = eye + lookDir, up = upDir, fovYDegrees = fovYDegrees)
    }

    /** Project a world-space unit look direction into seat-local `(yaw, pitch)` angles. */
    fun worldDirToLocal(
        worldDir: Vec3,
        refRot: Quat,
        fallbackLocalYaw: Float,
    ): SeatedLocalAngles {
        val localDir = refRot.inverse().rotate(worldDir).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val localPitch = asin(localDir.z.coerceIn(-1f, 1f)).coerceIn(-1.42f, 1.42f)
        val horizSq = localDir.x * localDir.x + localDir.y * localDir.y
        val localYaw = if (horizSq.isFinite() && horizSq > 1e-8f) {
            CameraRig.wrapAngle(atan2(localDir.y, localDir.x))
        } else {
            CameraRig.wrapAngle(fallbackLocalYaw)
        }
        return SeatedLocalAngles(yaw = localYaw, pitch = localPitch)
    }

    /** Convert world-space mouselook `(worldYaw, worldMouselookPitch)` into seat-local angles. */
    fun worldToLocal(
        worldYaw: Float,
        worldMouselookPitch: Float,
        refRot: Quat,
        fallbackLocalYaw: Float,
    ): SeatedLocalAngles {
        val safeYaw = if (worldYaw.isFinite()) worldYaw else 0f
        val safePitch = if (worldMouselookPitch.isFinite()) worldMouselookPitch.coerceIn(-1.42f, 1.42f) else 0f
        val cp = cos(safePitch)
        val worldDir = Vec3(cos(safeYaw) * cp, sin(safeYaw) * cp, sin(safePitch))
        return worldDirToLocal(worldDir, refRot, fallbackLocalYaw)
    }

    /** Convert seat-local `(localYaw, localPitch)` into a world-space unit look direction. */
    fun localToWorldDir(
        localYaw: Float,
        localPitch: Float,
        refRot: Quat,
    ): Vec3 {
        val safeLocalYaw = if (localYaw.isFinite()) localYaw else 0f
        val safeLocalPitch = if (localPitch.isFinite()) localPitch.coerceIn(-1.42f, 1.42f) else 0f
        val cp = cos(safeLocalPitch)
        val localDir = Vec3(cos(safeLocalYaw) * cp, sin(safeLocalYaw) * cp, sin(safeLocalPitch))
        return refRot.rotate(localDir).normalized(1e-6f, Vec3(1f, 0f, 0f))
    }

    /** Convert seat-local `(localYaw, localPitch)` into world-space mouselook `(yaw, pitch)`. */
    fun localToWorld(
        localYaw: Float,
        localPitch: Float,
        refRot: Quat,
        fallbackYaw: Float,
    ): SeatedLocalAngles {
        val worldDir = localToWorldDir(localYaw, localPitch, refRot)
        val worldPitch = asin(worldDir.z.coerceIn(-1f, 1f))
        val horizSq = worldDir.x * worldDir.x + worldDir.y * worldDir.y
        val worldYaw = if (horizSq.isFinite() && horizSq > 1e-8f) {
            CameraRig.wrapAngle(atan2(worldDir.y, worldDir.x))
        } else {
            CameraRig.wrapAngle(fallbackYaw)
        }
        return SeatedLocalAngles(yaw = worldYaw, pitch = worldPitch)
    }

    /** Rotate [pose]'s `up` vector around its forward axis by [rollDegrees], relative to `pose.up`. */
    fun applyRollRelativeToUp(pose: CameraPose, rollDegrees: Float): CameraPose {
        if (!rollDegrees.isFinite() || rollDegrees == 0f) return pose
        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val rawRight = fwd.cross(pose.up)
        val right = if (rawRight.length() > 1e-6f) {
            rawRight.normalized(1e-6f, Vec3(0f, -1f, 0f))
        } else {
            val altUp = if (abs(fwd.z) < 0.9f) Vec3(0f, 0f, 1f) else Vec3(1f, 0f, 0f)
            fwd.cross(altUp).normalized(1e-6f, Vec3(0f, -1f, 0f))
        }
        val up0 = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
        val rad = rollDegrees * (PI.toFloat() / 180f)
        val c = cos(rad)
        val s = sin(rad)
        return pose.copy(
            up = Vec3(
                up0.x * c + right.x * s,
                up0.y * c + right.y * s,
                up0.z * c + right.z * s,
            ).normalized(1e-6f, up0),
        )
    }
}
