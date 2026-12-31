package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Result of one damped 6DoF [FlycamState.step] integration tick. */
internal data class FlycamStepResult(
    val yaw: Float,
    val pitch: Float,
    val rollDegrees: Float,
    val fovDegrees: Float,
)

/**
 * Pure-Kotlin 6DoF Flycam kinematics integrator owned by [CameraRig].
 *
 * Tracks world-space [eyePosition], linear and angular velocities, flight speed,
 * exponential damping ([feathering]), and optional roll [autoLeveling].
 */
class FlycamState {
    var eyePosition: Vec3 = Vec3.ZERO
        internal set

    var linearVelocity: Vec3 = Vec3.ZERO
        internal set

    var angularVelocityYaw: Float = 0f
        internal set

    var angularVelocityPitch: Float = 0f
        internal set

    var angularVelocityRoll: Float = 0f
        internal set

    var fovVelocityDegPerSec: Float = 0f
        internal set

    var speedMetersPerSec: Float = DEFAULT_SPEED_METERS_PER_SEC
        set(value) {
            field = if (value.isFinite()) {
                value.coerceIn(MIN_SPEED_METERS_PER_SEC, MAX_SPEED_METERS_PER_SEC)
            } else {
                DEFAULT_SPEED_METERS_PER_SEC
            }
        }

    /** Damping factor in `[0.0, 1.0]`: `0.0` is instant response, `1.0` is heavy cinematic feathering. */
    var feathering: Float = DEFAULT_FEATHERING
        set(value) {
            field = if (value.isFinite()) {
                value.coerceIn(MIN_FEATHERING, MAX_FEATHERING)
            } else {
                DEFAULT_FEATHERING
            }
        }

    /** When true, smoothly returns camera roll toward `0°` whenever no roll input is active. */
    var autoLeveling: Boolean = true

    internal var seeded: Boolean = false

    /**
     * Seed [eyePosition] from [pose] with zero initial velocities and return the matching
     * `(yaw, pitch)` look angles (positive pitch looks upward) so entering [CameraMode.FLYCAM]
     * produces zero visual jump.
     */
    fun seedFromPose(pose: CameraPose, fallbackYaw: Float = 0f): Pair<Float, Float> {
        eyePosition = pose.eye
        resetVelocities()
        seeded = true
        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(cos(fallbackYaw), sin(fallbackYaw), 0f))
        val horizSq = fwd.x * fwd.x + fwd.y * fwd.y
        val yaw = if (horizSq.isFinite() && horizSq > 1e-8f) {
            CameraRig.wrapAngle(atan2(fwd.y, fwd.x))
        } else {
            CameraRig.wrapAngle(fallbackYaw)
        }
        val pitch = asin(fwd.z.coerceIn(-1f, 1f)).coerceIn(MIN_PITCH_RAD, MAX_PITCH_RAD)
        return yaw to pitch
    }

    /** Seed [eyePosition] directly (e.g., from a persisted [CameraBookmark]) with zero velocity. */
    fun seedAt(position: Vec3) {
        if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) return
        eyePosition = position
        resetVelocities()
        seeded = true
    }

    /** Zero all linear, angular, and FOV velocities without changing [eyePosition] or preferences. */
    fun resetVelocities() {
        linearVelocity = Vec3.ZERO
        angularVelocityYaw = 0f
        angularVelocityPitch = 0f
        angularVelocityRoll = 0f
        fovVelocityDegPerSec = 0f
    }

    fun copyFrom(other: FlycamState) {
        eyePosition = other.eyePosition
        linearVelocity = other.linearVelocity
        angularVelocityYaw = other.angularVelocityYaw
        angularVelocityPitch = other.angularVelocityPitch
        angularVelocityRoll = other.angularVelocityRoll
        fovVelocityDegPerSec = other.fovVelocityDegPerSec
        speedMetersPerSec = other.speedMetersPerSec
        feathering = other.feathering
        autoLeveling = other.autoLeveling
        seeded = other.seeded
    }

    /**
     * Advance 6DoF Flycam kinematics by [dtSeconds] using local camera-basis translation
     * (`forwardInput` = dolly, `strafeRightInput` = truck right, `verticalInput` = boom up),
     * angular look/roll rates, FOV zoom, exponential [feathering] damping, and [autoLeveling].
     */
    internal fun step(
        dtSeconds: Float,
        currentYaw: Float,
        currentPitch: Float,
        currentRollDegrees: Float,
        currentFovDegrees: Float,
        forwardInput: Float = 0f,
        strafeRightInput: Float = 0f,
        verticalInput: Float = 0f,
        yawInput: Float = 0f,
        pitchInput: Float = 0f,
        rollInput: Float = 0f,
        zoomInput: Float = 0f,
        clampFov: (Float) -> Float = CameraRig::clampFovDegrees,
    ): FlycamStepResult {
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) {
            return FlycamStepResult(currentYaw, currentPitch, currentRollDegrees, currentFovDegrees)
        }
        val dt = dtSeconds.coerceAtMost(MAX_STEP_DT_SECONDS)
        val fwdIn = sanitizeAxis(forwardInput)
        val rightIn = sanitizeAxis(strafeRightInput)
        val upIn = sanitizeAxis(verticalInput)
        val yawIn = sanitizeAxis(yawInput, maxAbs = 3f)
        val pitchIn = sanitizeAxis(pitchInput, maxAbs = 3f)
        val rollIn = sanitizeAxis(rollInput)
        val zoomIn = sanitizeAxis(zoomInput)

        val alpha = computeDampingAlpha(dt, feathering)

        // Build orthonormal camera-local basis matching SeatedMouselookBasis.applyRollRelativeToUp.
        val cp = cos(currentPitch)
        val sp = sin(currentPitch)
        val cy = cos(currentYaw)
        val sy = sin(currentYaw)
        val forward = Vec3(cy * cp, sy * cp, sp).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val rawRight = forward.cross(Vec3(0f, 0f, 1f))
        val baseRight = if (rawRight.length() > 1e-6f) {
            rawRight.normalized(1e-6f, Vec3(sy, -cy, 0f))
        } else {
            Vec3(sy, -cy, 0f)
        }
        val baseUp = baseRight.cross(forward).normalized(1e-6f, Vec3(0f, 0f, 1f))

        val rollRad = if (currentRollDegrees.isFinite()) currentRollDegrees * (PI.toFloat() / 180f) else 0f
        val cr = cos(rollRad)
        val sr = sin(rollRad)
        val localUp = (baseUp * cr + baseRight * sr).normalized(1e-6f, baseUp)
        val localRight = (baseRight * cr - baseUp * sr).normalized(1e-6f, baseRight)

        // Normalize diagonal translation input magnitude to <= 1.0 so diagonal flight matches speedMetersPerSec.
        val inputLen = sqrt(fwdIn * fwdIn + rightIn * rightIn + upIn * upIn)
        val invScale = if (inputLen > 1f) 1f / inputLen else 1f
        val targetLinearVel = (
            forward * (fwdIn * invScale) +
                localRight * (rightIn * invScale) +
                localUp * (upIn * invScale)
            ) * speedMetersPerSec

        val nextLinearVel = linearVelocity + (targetLinearVel - linearVelocity) * alpha
        linearVelocity = if (inputLen == 0f && nextLinearVel.length() < VELOCITY_EPSILON) {
            Vec3.ZERO
        } else {
            nextLinearVel
        }
        eyePosition = eyePosition + linearVelocity * dt

        val targetYawVel = yawIn * DEFAULT_YAW_RATE_RAD_PER_SEC
        val targetPitchVel = pitchIn * DEFAULT_PITCH_RATE_RAD_PER_SEC
        angularVelocityYaw = dampScalar(angularVelocityYaw, targetYawVel, alpha)
        angularVelocityPitch = dampScalar(angularVelocityPitch, targetPitchVel, alpha)

        val nextYaw = CameraRig.wrapAngle(currentYaw + angularVelocityYaw * dt)
        val nextPitch = (currentPitch + angularVelocityPitch * dt).coerceIn(MIN_PITCH_RAD, MAX_PITCH_RAD)

        val nextRoll: Float
        if (abs(rollIn) > INPUT_EPSILON) {
            val targetRollVel = rollIn * DEFAULT_ROLL_RATE_DEG_PER_SEC
            angularVelocityRoll = dampScalar(angularVelocityRoll, targetRollVel, alpha)
            nextRoll = (currentRollDegrees + angularVelocityRoll * dt)
                .coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
        } else if (autoLeveling && abs(currentRollDegrees) > ROLL_LEVEL_EPSILON) {
            angularVelocityRoll = dampScalar(angularVelocityRoll, 0f, alpha)
            val levelAlpha = 1f - exp(-dt * AUTO_LEVEL_RATE_PER_SEC)
            val leveled = currentRollDegrees * (1f - levelAlpha)
            nextRoll = if (abs(leveled) < ROLL_SNAP_EPSILON) 0f else leveled
        } else {
            angularVelocityRoll = dampScalar(angularVelocityRoll, 0f, alpha)
            val rawRoll = currentRollDegrees + angularVelocityRoll * dt
            nextRoll = if (autoLeveling && abs(rawRoll) < ROLL_SNAP_EPSILON) {
                0f
            } else {
                rawRoll.coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
            }
        }

        // Positive zoomInput zooms in (decreases FOV); negative zoomInput zooms out (increases FOV).
        val targetFovVel = -zoomIn * DEFAULT_ZOOM_RATE_DEG_PER_SEC
        fovVelocityDegPerSec = dampScalar(fovVelocityDegPerSec, targetFovVel, alpha)
        val nextFov = clampFov(currentFovDegrees + fovVelocityDegPerSec * dt)

        return FlycamStepResult(
            yaw = nextYaw,
            pitch = nextPitch,
            rollDegrees = nextRoll,
            fovDegrees = nextFov,
        )
    }

    /** Translate [eyePosition] directly along the current camera-local right/up vectors (e.g., two-finger pan). */
    internal fun nudgeLocalPan(
        currentYaw: Float,
        currentPitch: Float,
        currentRollDegrees: Float,
        deltaRight: Float,
        deltaUp: Float,
    ) {
        if (!deltaRight.isFinite() || !deltaUp.isFinite()) return
        val cp = cos(currentPitch)
        val sp = sin(currentPitch)
        val cy = cos(currentYaw)
        val sy = sin(currentYaw)
        val forward = Vec3(cy * cp, sy * cp, sp).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val rawRight = forward.cross(Vec3(0f, 0f, 1f))
        val baseRight = if (rawRight.length() > 1e-6f) {
            rawRight.normalized(1e-6f, Vec3(sy, -cy, 0f))
        } else {
            Vec3(sy, -cy, 0f)
        }
        val baseUp = baseRight.cross(forward).normalized(1e-6f, Vec3(0f, 0f, 1f))
        val rollRad = if (currentRollDegrees.isFinite()) currentRollDegrees * (PI.toFloat() / 180f) else 0f
        val cr = cos(rollRad)
        val sr = sin(rollRad)
        val localUp = (baseUp * cr + baseRight * sr).normalized(1e-6f, baseUp)
        val localRight = (baseRight * cr - baseUp * sr).normalized(1e-6f, baseRight)
        eyePosition = eyePosition + localRight * deltaRight + localUp * deltaUp
    }

    companion object {
        const val DEFAULT_SPEED_METERS_PER_SEC: Float = 8f
        const val MIN_SPEED_METERS_PER_SEC: Float = 0.5f
        const val MAX_SPEED_METERS_PER_SEC: Float = 50f
        const val DEFAULT_FEATHERING: Float = 0.5f
        const val MIN_FEATHERING: Float = 0f
        const val MAX_FEATHERING: Float = 1f
        const val MIN_PITCH_RAD: Float = -1.48f
        const val MAX_PITCH_RAD: Float = 1.48f
        const val DEFAULT_YAW_RATE_RAD_PER_SEC: Float = 2.2f
        const val DEFAULT_PITCH_RATE_RAD_PER_SEC: Float = 1.8f
        const val DEFAULT_ROLL_RATE_DEG_PER_SEC: Float = 60f
        const val DEFAULT_ZOOM_RATE_DEG_PER_SEC: Float = 35f
        const val AUTO_LEVEL_RATE_PER_SEC: Float = 4.0f

        private const val MAX_FEATHER_TAU_SECONDS: Float = 0.45f
        private const val MAX_STEP_DT_SECONDS: Float = 0.1f
        private const val INPUT_EPSILON: Float = 1e-3f
        private const val VELOCITY_EPSILON: Float = 1e-4f
        private const val ROLL_LEVEL_EPSILON: Float = 1e-3f
        private const val ROLL_SNAP_EPSILON: Float = 0.05f

        internal fun computeDampingAlpha(dtSeconds: Float, feathering: Float): Float {
            val f = feathering.coerceIn(MIN_FEATHERING, MAX_FEATHERING)
            if (f <= 1e-3f) return 1f
            val tau = f * MAX_FEATHER_TAU_SECONDS
            return (1f - exp(-dtSeconds / tau)).coerceIn(0f, 1f)
        }

        private fun sanitizeAxis(value: Float, maxAbs: Float = 1f): Float = if (value.isFinite()) {
            val clamped = value.coerceIn(-maxAbs, maxAbs)
            if (abs(clamped) < INPUT_EPSILON) 0f else clamped
        } else {
            0f
        }

        private fun dampScalar(current: Float, target: Float, alpha: Float): Float {
            val next = current + (target - current) * alpha
            return if (target == 0f && abs(next) < VELOCITY_EPSILON) 0f else next
        }
    }
}
