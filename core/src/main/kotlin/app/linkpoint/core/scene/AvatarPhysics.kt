package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Second Life `LLPhysicsMotion` spring-mass-damper parameters for a single avatar body physics channel,
 * decoded from `WearableType.PHYSICS` visual parameters (`10000`–`10032`, wire indices `214`–`246`).
 */
data class AvatarPhysicsChannelParams(
    /** Effective mass (`0.1f..1.0f`, default `0.1f`). */
    val mass: Float = 0.1f,
    /** Downward gravity pull (`0.0f..30.0f`, default `0.0f`). */
    val gravity: Float = 0.0f,
    /** Air drag damping against joint velocity (`0.0f..10.0f`, default `1.0f`). */
    val drag: Float = 1.0f,
    /** Maximum displacement scale (`0.0f..3.0f`, default `0.0f`; `0f` disables this channel). */
    val maxEffect: Float = 0.0f,
    /** Restoring spring stiffness (`0.0f..100.0f`, default `10.0f`). */
    val spring: Float = 10.0f,
    /** Acceleration input gain (`1.0f..100.0f`, default `10.0f`). */
    val gain: Float = 10.0f,
    /** Spring damping ratio (`0.0f..1.0f`, default `0.2f`). */
    val damping: Float = 0.2f,
) {
    val isActive: Boolean
        get() = maxEffect > 1e-4f

    companion object {
        val INACTIVE = AvatarPhysicsChannelParams()
    }
}

/**
 * Decoded 6-channel Second Life avatar body physics profile matching `indra/newview/llphysicsmotion.cpp`:
 * - `mChest`: [breastBounce] (Up/Down), [breastCleavage] (In/Out), [breastSway] (Left/Right)
 * - `mPelvis`: [bellyBounce] (Up/Down), [buttBounce] (Up/Down), [buttSway] (Left/Right)
 */
data class AvatarPhysicsProfile(
    val breastBounce: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
    val breastCleavage: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
    val breastSway: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
    val bellyBounce: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
    val buttBounce: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
    val buttSway: AvatarPhysicsChannelParams = AvatarPhysicsChannelParams.INACTIVE,
) {
    /** True when at least one of the 6 channels has a non-zero `maxEffect`. */
    val isActive: Boolean =
        breastBounce.isActive ||
            breastCleavage.isActive ||
            breastSway.isActive ||
            bellyBounce.isActive ||
            buttBounce.isActive ||
            buttSway.isActive

    companion object {
        val INACTIVE = AvatarPhysicsProfile()
    }
}

/**
 * Allocation-free, per-avatar 6-channel spring-mass-damper solver matching Second Life Viewer's
 * `LLPhysicsMotionController` (`indra/newview/llphysicsmotion.cpp`).
 *
 * Drives dynamic local position offsets and scale multipliers for the four fitted-mesh collision
 * volume joints (`LEFT_PEC`, `RIGHT_PEC`, `BELLY`, and `BUTT`) inside [AvatarPoseWorkspace]
 * without allocating any objects on the render thread.
 */
class AvatarPhysicsSolver {
    // Per-channel normalized spring displacement [-1..1], velocity, rest equilibrium, and scaled output.
    private val pos = FloatArray(CHANNEL_COUNT)
    private val vel = FloatArray(CHANNEL_COUNT)
    private val restPos = FloatArray(CHANNEL_COUNT)
    private val out = FloatArray(CHANNEL_COUNT)
    private val prevOut = FloatArray(CHANNEL_COUNT)

    // Previous world-space position & velocity for the two driving joints (0 = mChest, 1 = mPelvis).
    private val prevJointPos = FloatArray(DRIVER_COUNT * 3)
    private val prevJointVel = FloatArray(DRIVER_COUNT * 3)
    private val jointInitialized = BooleanArray(DRIVER_COUNT)

    /** True when the most recent [stepInto] call changed any channel output beyond [OUTPUT_EPSILON] or toggled workspace offsets. */
    var lastStepChangedOutputs: Boolean = false
        private set

    /** Reset all spring displacements, velocities, outputs, and joint motion history to neutral. */
    fun reset() {
        pos.fill(0f)
        vel.fill(0f)
        restPos.fill(0f)
        out.fill(0f)
        prevOut.fill(0f)
        prevJointPos.fill(0f)
        prevJointVel.fill(0f)
        jointInitialized.fill(false)
        lastStepChangedOutputs = false
    }

    /** Current scaled displacement output for [channelIndex] (`0..5`). */
    fun channelOutput(channelIndex: Int): Float = out[channelIndex]

    /** Current normalized spring displacement (`-1f..1f`) for [channelIndex] (`0..5`). */
    fun channelPosition(channelIndex: Int): Float = pos[channelIndex]

    /** Current spring velocity for [channelIndex] (`0..5`). */
    fun channelVelocity(channelIndex: Int): Float = vel[channelIndex]

    /**
     * True while any channel still has noticeable displacement relative to its static gravity
     * equilibrium or non-zero velocity so callers can distinguish active oscillation from rest.
     */
    fun hasActiveMotion(): Boolean {
        for (i in 0 until CHANNEL_COUNT) {
            if (abs(pos[i] - restPos[i]) > SETTLE_POS_EPSILON || abs(vel[i]) > SETTLE_VEL_EPSILON) {
                return true
            }
        }
        return false
    }

    /**
     * Advance all 6 physics channels by [dtSeconds] using the current world-space transforms of
     * `mChest` and `mPelvis`, and write the resulting collision-volume offsets and scales directly
     * into [workspace] (or clear them if disabled/inactive).
     */
    fun stepInto(
        profile: AvatarPhysicsProfile,
        dtSeconds: Float,
        effectiveDetail: Float,
        chestPosX: Float,
        chestPosY: Float,
        chestPosZ: Float,
        chestRotX: Float,
        chestRotY: Float,
        chestRotZ: Float,
        chestRotW: Float,
        pelvisPosX: Float,
        pelvisPosY: Float,
        pelvisPosZ: Float,
        pelvisRotX: Float,
        pelvisRotY: Float,
        pelvisRotZ: Float,
        pelvisRotW: Float,
        workspace: AvatarPoseWorkspace,
    ): Boolean {
        val clampedDetail = if (effectiveDetail.isFinite()) effectiveDetail.coerceIn(0f, 1f) else 0f
        if (clampedDetail <= 1e-4f || !profile.isActive) {
            val changed = workspace.hasPhysicsOffsets || hasNonZeroPrevOutputs()
            reset()
            workspace.clearPhysicsOffsets()
            lastStepChangedOutputs = changed
            return false
        }
        if (!dtSeconds.isFinite() || dtSeconds <= 1e-5f) {
            lastStepChangedOutputs = writeOutputsToWorkspace(workspace)
            return workspace.hasPhysicsOffsets
        }
        val clampedDt = dtSeconds.coerceAtMost(MAX_FRAME_DT)

        // Check teleport / large discontinuity on either driving joint before integrating.
        if (isTeleportJump(DRIVER_CHEST, chestPosX, chestPosY, chestPosZ) ||
            isTeleportJump(DRIVER_PELVIS, pelvisPosX, pelvisPosY, pelvisPosZ)
        ) {
            val changed = workspace.hasPhysicsOffsets || hasNonZeroPrevOutputs()
            reset()
            recordInitialJoint(DRIVER_CHEST, chestPosX, chestPosY, chestPosZ)
            recordInitialJoint(DRIVER_PELVIS, pelvisPosX, pelvisPosY, pelvisPosZ)
            workspace.clearPhysicsOffsets()
            lastStepChangedOutputs = changed
            return false
        }

        // Compute world velocity & acceleration for mChest and mPelvis.
        val chestVelX: Float
        val chestVelY: Float
        val chestVelZ: Float
        val chestAccX: Float
        val chestAccY: Float
        val chestAccZ: Float
        if (!jointInitialized[DRIVER_CHEST]) {
            recordInitialJoint(DRIVER_CHEST, chestPosX, chestPosY, chestPosZ)
            chestVelX = 0f
            chestVelY = 0f
            chestVelZ = 0f
            chestAccX = 0f
            chestAccY = 0f
            chestAccZ = 0f
        } else {
            val c3 = DRIVER_CHEST * 3
            val invDt = 1f / clampedDt
            chestVelX = ((chestPosX - prevJointPos[c3]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            chestVelY = ((chestPosY - prevJointPos[c3 + 1]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            chestVelZ = ((chestPosZ - prevJointPos[c3 + 2]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            chestAccX = ((chestVelX - prevJointVel[c3]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            chestAccY = ((chestVelY - prevJointVel[c3 + 1]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            chestAccZ = ((chestVelZ - prevJointVel[c3 + 2]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            prevJointPos[c3] = chestPosX
            prevJointPos[c3 + 1] = chestPosY
            prevJointPos[c3 + 2] = chestPosZ
            prevJointVel[c3] = chestVelX
            prevJointVel[c3 + 1] = chestVelY
            prevJointVel[c3 + 2] = chestVelZ
        }

        val pelvisVelX: Float
        val pelvisVelY: Float
        val pelvisVelZ: Float
        val pelvisAccX: Float
        val pelvisAccY: Float
        val pelvisAccZ: Float
        if (!jointInitialized[DRIVER_PELVIS]) {
            recordInitialJoint(DRIVER_PELVIS, pelvisPosX, pelvisPosY, pelvisPosZ)
            pelvisVelX = 0f
            pelvisVelY = 0f
            pelvisVelZ = 0f
            pelvisAccX = 0f
            pelvisAccY = 0f
            pelvisAccZ = 0f
        } else {
            val p3 = DRIVER_PELVIS * 3
            val invDt = 1f / clampedDt
            pelvisVelX = ((pelvisPosX - prevJointPos[p3]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            pelvisVelY = ((pelvisPosY - prevJointPos[p3 + 1]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            pelvisVelZ = ((pelvisPosZ - prevJointPos[p3 + 2]) * invDt).coerceIn(-MAX_JOINT_VEL, MAX_JOINT_VEL)
            pelvisAccX = ((pelvisVelX - prevJointVel[p3]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            pelvisAccY = ((pelvisVelY - prevJointVel[p3 + 1]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            pelvisAccZ = ((pelvisVelZ - prevJointVel[p3 + 2]) * invDt).coerceIn(-MAX_JOINT_ACCEL, MAX_JOINT_ACCEL)
            prevJointPos[p3] = pelvisPosX
            prevJointPos[p3 + 1] = pelvisPosY
            prevJointPos[p3 + 2] = pelvisPosZ
            prevJointVel[p3] = pelvisVelX
            prevJointVel[p3 + 1] = pelvisVelY
            prevJointVel[p3 + 2] = pelvisVelZ
        }

        val substeps = ceil(clampedDt / MAX_SUBSTEP_DT).toInt().coerceIn(1, MAX_SUBSTEPS)
        val subDt = clampedDt / substeps

        // mChest channels: Breast Bounce (+Z), Breast Cleavage (+X), Breast Sway (+Y)
        integrateChannel(
            ch = CHANNEL_BREAST_BOUNCE,
            params = profile.breastBounce,
            localAxis = AXIS_Z,
            rotX = chestRotX,
            rotY = chestRotY,
            rotZ = chestRotZ,
            rotW = chestRotW,
            velX = chestVelX,
            velY = chestVelY,
            velZ = chestVelZ,
            accX = chestAccX,
            accY = chestAccY,
            accZ = chestAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )
        integrateChannel(
            ch = CHANNEL_BREAST_CLEAVAGE,
            params = profile.breastCleavage,
            localAxis = AXIS_X,
            rotX = chestRotX,
            rotY = chestRotY,
            rotZ = chestRotZ,
            rotW = chestRotW,
            velX = chestVelX,
            velY = chestVelY,
            velZ = chestVelZ,
            accX = chestAccX,
            accY = chestAccY,
            accZ = chestAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )
        integrateChannel(
            ch = CHANNEL_BREAST_SWAY,
            params = profile.breastSway,
            localAxis = AXIS_Y,
            rotX = chestRotX,
            rotY = chestRotY,
            rotZ = chestRotZ,
            rotW = chestRotW,
            velX = chestVelX,
            velY = chestVelY,
            velZ = chestVelZ,
            accX = chestAccX,
            accY = chestAccY,
            accZ = chestAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )

        // mPelvis channels: Belly Bounce (+Z), Butt Bounce (+Z), Butt Sway (+Y)
        integrateChannel(
            ch = CHANNEL_BELLY_BOUNCE,
            params = profile.bellyBounce,
            localAxis = AXIS_Z,
            rotX = pelvisRotX,
            rotY = pelvisRotY,
            rotZ = pelvisRotZ,
            rotW = pelvisRotW,
            velX = pelvisVelX,
            velY = pelvisVelY,
            velZ = pelvisVelZ,
            accX = pelvisAccX,
            accY = pelvisAccY,
            accZ = pelvisAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )
        integrateChannel(
            ch = CHANNEL_BUTT_BOUNCE,
            params = profile.buttBounce,
            localAxis = AXIS_Z,
            rotX = pelvisRotX,
            rotY = pelvisRotY,
            rotZ = pelvisRotZ,
            rotW = pelvisRotW,
            velX = pelvisVelX,
            velY = pelvisVelY,
            velZ = pelvisVelZ,
            accX = pelvisAccX,
            accY = pelvisAccY,
            accZ = pelvisAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )
        integrateChannel(
            ch = CHANNEL_BUTT_SWAY,
            params = profile.buttSway,
            localAxis = AXIS_Y,
            rotX = pelvisRotX,
            rotY = pelvisRotY,
            rotZ = pelvisRotZ,
            rotW = pelvisRotW,
            velX = pelvisVelX,
            velY = pelvisVelY,
            velZ = pelvisVelZ,
            accX = pelvisAccX,
            accY = pelvisAccY,
            accZ = pelvisAccZ,
            substeps = substeps,
            subDt = subDt,
            detail = clampedDetail,
        )

        lastStepChangedOutputs = writeOutputsToWorkspace(workspace)
        return workspace.hasPhysicsOffsets
    }

    private fun isTeleportJump(driver: Int, x: Float, y: Float, z: Float): Boolean {
        if (!jointInitialized[driver]) return false
        val i3 = driver * 3
        val dx = x - prevJointPos[i3]
        val dy = y - prevJointPos[i3 + 1]
        val dz = z - prevJointPos[i3 + 2]
        return dx * dx + dy * dy + dz * dz > TELEPORT_JUMP_DIST_SQ
    }

    private fun recordInitialJoint(driver: Int, x: Float, y: Float, z: Float) {
        val i3 = driver * 3
        prevJointPos[i3] = x
        prevJointPos[i3 + 1] = y
        prevJointPos[i3 + 2] = z
        prevJointVel[i3] = 0f
        prevJointVel[i3 + 1] = 0f
        prevJointVel[i3 + 2] = 0f
        jointInitialized[driver] = true
    }

    private fun integrateChannel(
        ch: Int,
        params: AvatarPhysicsChannelParams,
        localAxis: Int,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        velX: Float,
        velY: Float,
        velZ: Float,
        accX: Float,
        accY: Float,
        accZ: Float,
        substeps: Int,
        subDt: Float,
        detail: Float,
    ) {
        if (!params.isActive) {
            pos[ch] = 0f
            vel[ch] = 0f
            restPos[ch] = 0f
            out[ch] = 0f
            return
        }

        // Rotate the channel's local unit axis by the driving joint's world quaternion.
        val dirX: Float
        val dirY: Float
        val dirZ: Float
        when (localAxis) {
            AXIS_X -> {
                dirX = 1f - 2f * (rotY * rotY + rotZ * rotZ)
                dirY = 2f * (rotX * rotY + rotZ * rotW)
                dirZ = 2f * (rotX * rotZ - rotY * rotW)
            }

            AXIS_Y -> {
                dirX = 2f * (rotX * rotY - rotZ * rotW)
                dirY = 1f - 2f * (rotX * rotX + rotZ * rotZ)
                dirZ = 2f * (rotY * rotZ + rotX * rotW)
            }

            else -> {
                dirX = 2f * (rotX * rotZ + rotY * rotW)
                dirY = 2f * (rotY * rotZ - rotX * rotW)
                dirZ = 1f - 2f * (rotX * rotX + rotY * rotY)
            }
        }

        val accLocal = accX * dirX + accY * dirY + accZ * dirZ
        val velLocal = velX * dirX + velY * dirY + velZ * dirZ
        // World gravity points along -Z; dot((0, 0, -1), dir) == -dirZ.
        val gravityDot = -dirZ

        val mass = params.mass.coerceIn(0.1f, 1.0f)
        val spring = params.spring.coerceIn(0f, 100f)
        val gain = params.gain.coerceIn(1f, 100f)
        val damping = params.damping.coerceIn(0f, 1f)
        val drag = params.drag.coerceIn(0f, 10f)
        val gravity = params.gravity.coerceIn(0f, 30f)

        // External driving force (inertia + gravity + air drag) held constant across substeps.
        // Scaled to match SL LLPhysicsMotion normalized spring space [-1, +1].
        val forceAccel = -accLocal * gain * ACCEL_GAIN_SCALE * mass
        val forceGravity = gravity * GRAVITY_FORCE_SCALE * mass * gravityDot
        val forceDrag = -drag * DRAG_FORCE_SCALE * velLocal
        val externalForce = forceAccel + forceGravity + forceDrag

        // Critical-damping coefficient ensures damping=1.0 is critically damped for any (spring, mass).
        val effectiveSpring = if (spring > 1e-3f) spring else 0f
        val dampingCoeff = damping * 2f * sqrt(maxOf(effectiveSpring, 1f) * mass)
        val invMass = 1f / mass
        val eqPos = when {
            effectiveSpring > 0f -> (forceGravity / effectiveSpring).coerceIn(-1f, 1f)
            forceGravity > SNAP_ZERO_EPSILON -> 1f
            forceGravity < -SNAP_ZERO_EPSILON -> -1f
            else -> 0f
        }
        restPos[ch] = eqPos

        var x = pos[ch]
        var v = vel[ch]
        for (s in 0 until substeps) {
            val forceSpring = -effectiveSpring * x
            val forceDamp = -dampingCoeff * v
            val a = (forceSpring + forceDamp + externalForce) * invMass
            v += a * subDt
            x += v * subDt
            if (x > 1f) {
                x = 1f
                if (v > 0f) v = 0f
            } else if (x < -1f) {
                x = -1f
                if (v < 0f) v = 0f
            }
        }

        if (!x.isFinite() || !v.isFinite()) {
            x = 0f
            v = 0f
        }
        val dynamicForceNegligible = abs(forceAccel) < SNAP_ZERO_EPSILON && abs(forceDrag) < SNAP_ZERO_EPSILON
        if (dynamicForceNegligible && abs(x - eqPos) < SETTLE_POS_EPSILON && abs(v) < SETTLE_VEL_EPSILON) {
            x = eqPos
            v = 0f
        }

        pos[ch] = x
        vel[ch] = v
        out[ch] = (x * params.maxEffect * detail).coerceIn(-params.maxEffect, params.maxEffect)
    }

    private fun hasNonZeroPrevOutputs(): Boolean {
        for (i in 0 until CHANNEL_COUNT) {
            if (abs(prevOut[i]) > OUTPUT_EPSILON) return true
        }
        return false
    }

    private fun writeOutputsToWorkspace(workspace: AvatarPoseWorkspace): Boolean {
        val breastBounce = out[CHANNEL_BREAST_BOUNCE]
        val breastCleavage = out[CHANNEL_BREAST_CLEAVAGE]
        val breastSway = out[CHANNEL_BREAST_SWAY]
        val bellyBounce = out[CHANNEL_BELLY_BOUNCE]
        val buttBounce = out[CHANNEL_BUTT_BOUNCE]
        val buttSway = out[CHANNEL_BUTT_SWAY]

        val anyNonZero =
            abs(breastBounce) > OUTPUT_EPSILON ||
                abs(breastCleavage) > OUTPUT_EPSILON ||
                abs(breastSway) > OUTPUT_EPSILON ||
                abs(bellyBounce) > OUTPUT_EPSILON ||
                abs(buttBounce) > OUTPUT_EPSILON ||
                abs(buttSway) > OUTPUT_EPSILON

        if (!anyNonZero) {
            val changed = workspace.hasPhysicsOffsets || hasNonZeroPrevOutputs()
            prevOut.fill(0f)
            workspace.clearPhysicsOffsets()
            return changed
        }

        var changed = !workspace.hasPhysicsOffsets
        if (!changed) {
            for (i in 0 until CHANNEL_COUNT) {
                if (abs(out[i] - prevOut[i]) > OUTPUT_EPSILON) {
                    changed = true
                    break
                }
            }
        }
        if (!changed) {
            return false
        }

        for (i in 0 until CHANNEL_COUNT) {
            prevOut[i] = out[i]
        }

        val offsets = workspace.physicsOffsets
        val scales = workspace.physicsScales

        // LEFT_PEC (slot 0): +Y is avatar left; cleavage pulls inward (-Y), sway shifts (+Y), bounce shifts (+Z).
        val lp = AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3
        offsets[lp] = 0f
        offsets[lp + 1] = -breastCleavage * CLEAVAGE_OFFSET_METERS + breastSway * SWAY_OFFSET_METERS
        offsets[lp + 2] = breastBounce * BOUNCE_OFFSET_METERS
        scales[lp] = 1f
        scales[lp + 1] = (1f + breastCleavage * CLEAVAGE_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)
        scales[lp + 2] = (1f + breastBounce * BOUNCE_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)

        // RIGHT_PEC (slot 1): -Y is avatar right; cleavage pulls inward (+Y), sway shifts (+Y), bounce shifts (+Z).
        val rp = AvatarPoseWorkspace.PHYSICS_SLOT_RIGHT_PEC * 3
        offsets[rp] = 0f
        offsets[rp + 1] = breastCleavage * CLEAVAGE_OFFSET_METERS + breastSway * SWAY_OFFSET_METERS
        offsets[rp + 2] = breastBounce * BOUNCE_OFFSET_METERS
        scales[rp] = 1f
        scales[rp + 1] = (1f + breastCleavage * CLEAVAGE_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)
        scales[rp + 2] = (1f + breastBounce * BOUNCE_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)

        // BELLY (slot 2): vertical bounce (+Z)
        val be = AvatarPoseWorkspace.PHYSICS_SLOT_BELLY * 3
        offsets[be] = 0f
        offsets[be + 1] = 0f
        offsets[be + 2] = bellyBounce * BOUNCE_OFFSET_METERS
        scales[be] = 1f
        scales[be + 1] = 1f
        scales[be + 2] = (1f + bellyBounce * BELLY_BUTT_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)

        // BUTT (slot 3): vertical bounce (+Z) and lateral sway (+Y)
        val bu = AvatarPoseWorkspace.PHYSICS_SLOT_BUTT * 3
        offsets[bu] = 0f
        offsets[bu + 1] = buttSway * SWAY_OFFSET_METERS
        offsets[bu + 2] = buttBounce * BOUNCE_OFFSET_METERS
        scales[bu] = 1f
        scales[bu + 1] = (1f + buttSway * SWAY_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)
        scales[bu + 2] = (1f + buttBounce * BELLY_BUTT_SCALE_FACTOR).coerceIn(MIN_SCALE_MULT, MAX_SCALE_MULT)

        workspace.hasPhysicsOffsets = true
        return true
    }

    companion object {
        const val CHANNEL_BREAST_BOUNCE = 0
        const val CHANNEL_BREAST_CLEAVAGE = 1
        const val CHANNEL_BREAST_SWAY = 2
        const val CHANNEL_BELLY_BOUNCE = 3
        const val CHANNEL_BUTT_BOUNCE = 4
        const val CHANNEL_BUTT_SWAY = 5
        const val CHANNEL_COUNT = 6

        private const val DRIVER_CHEST = 0
        private const val DRIVER_PELVIS = 1
        private const val DRIVER_COUNT = 2

        private const val AXIS_X = 0
        private const val AXIS_Y = 1
        private const val AXIS_Z = 2

        /** Clamp incoming frame delta time to prevent instability after frame hitches. */
        const val MAX_FRAME_DT = 0.1f

        /** Substep interval keeping symplectic Euler unconditionally stable even at spring=100, mass=0.1. */
        private const val MAX_SUBSTEP_DT = 1f / 90f
        private const val MAX_SUBSTEPS = 10

        /** Teleport / large discontinuity threshold (2.0m single-frame jump squared). */
        const val TELEPORT_JUMP_DIST_SQ = 4.0f

        private const val MAX_JOINT_VEL = 15f
        private const val MAX_JOINT_ACCEL = 40f

        // Scaling constants calibrated to match SL LLPhysicsMotion visual displacement range.
        private const val ACCEL_GAIN_SCALE = 0.12f
        private const val GRAVITY_FORCE_SCALE = 0.25f
        private const val DRAG_FORCE_SCALE = 0.15f

        private const val BOUNCE_OFFSET_METERS = 0.015f
        private const val CLEAVAGE_OFFSET_METERS = 0.010f
        private const val SWAY_OFFSET_METERS = 0.012f
        private const val BOUNCE_SCALE_FACTOR = 0.06f
        private const val CLEAVAGE_SCALE_FACTOR = 0.05f
        private const val BELLY_BUTT_SCALE_FACTOR = 0.05f
        private const val SWAY_SCALE_FACTOR = 0.04f
        private const val MIN_SCALE_MULT = 0.75f
        private const val MAX_SCALE_MULT = 1.35f

        private const val SETTLE_POS_EPSILON = 1e-3f
        private const val SETTLE_VEL_EPSILON = 1e-3f
        private const val SNAP_ZERO_EPSILON = 1e-5f
        private const val OUTPUT_EPSILON = 1e-5f
    }
}
