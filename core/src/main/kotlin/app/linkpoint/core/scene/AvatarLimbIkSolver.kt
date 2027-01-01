package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two-bone kinematic limb chains supported by [AvatarLimbIkSolver], grounded in the
 * Second Life skeleton hierarchy defined in [AvatarRig.JOINTS].
 */
enum class IkLimb(
    val upperBone: String,
    val midBone: String,
    val effectorBone: String,
    val parentBone: String,
    val isLeg: Boolean,
    val displayName: String,
) {
    LEFT_ARM(
        upperBone = "mShoulderLeft",
        midBone = "mElbowLeft",
        effectorBone = "mWristLeft",
        parentBone = "mCollarLeft",
        isLeg = false,
        displayName = "Left Hand",
    ),
    RIGHT_ARM(
        upperBone = "mShoulderRight",
        midBone = "mElbowRight",
        effectorBone = "mWristRight",
        parentBone = "mCollarRight",
        isLeg = false,
        displayName = "Right Hand",
    ),
    LEFT_LEG(
        upperBone = "mHipLeft",
        midBone = "mKneeLeft",
        effectorBone = "mAnkleLeft",
        parentBone = "mPelvis",
        isLeg = true,
        displayName = "Left Foot",
    ),
    RIGHT_LEG(
        upperBone = "mHipRight",
        midBone = "mKneeRight",
        effectorBone = "mAnkleRight",
        parentBone = "mPelvis",
        isLeg = true,
        displayName = "Right Foot",
    ),
    ;

    companion object {
        fun forEffectorBone(boneName: String): IkLimb? = entries.firstOrNull { it.effectorBone == boneName }

        fun forAnyLimbBone(boneName: String): IkLimb? = entries.firstOrNull {
            it.upperBone == boneName || it.midBone == boneName || it.effectorBone == boneName
        }
    }
}

/** Result of solving a 2-bone limb IK chain into standard [BoneRotationDeg] overrides. */
data class LimbIkSolution(
    val limb: IkLimb,
    val upperRotation: BoneRotationDeg,
    val midRotation: BoneRotationDeg,
    val clampedTargetLocal: Vec3,
    val reachedWithinTolerance: Boolean,
) {
    fun toRotationMap(): Map<String, BoneRotationDeg> = mapOf(
        limb.upperBone to upperRotation,
        limb.midBone to midRotation,
    )
}

/**
 * Pure-Kotlin analytic 2-bone inverse kinematics solver using the rest-pose joint chains
 * from [AvatarRig.JOINTS] (`+X` forward, `+Y` left, `+Z` up).
 *
 * Outputs standard [BoneRotationDeg] maps clamped to `-120f..120f` degrees so solved poses
 * remain 100% backward compatible with [PosePreset], [GroupPosePreset], timeline keyframes,
 * and `EditHistoryStack` undo snapshots.
 */
object AvatarLimbIkSolver {
    private const val MIN_REACH_MARGIN_METERS = 0.02f
    private const val MAX_REACH_RATIO = 0.995f
    private const val EPSILON = 1e-5f
    private const val REACH_TOLERANCE_METERS = 0.025f

    /**
     * Solve 2-bone IK for [limb] given the current [avatarPose] (in avatar-root space)
     * and the desired end-effector target [targetAvatarLocal] (also in avatar-root space).
     */
    fun solveLimb(
        limb: IkLimb,
        targetAvatarLocal: Vec3,
        avatarPose: AvatarPose,
        poleDirectionOverride: Vec3? = null,
        currentPoseState: AvatarPoseState? = null,
    ): LimbIkSolution {
        val safeTarget = sanitizeVec3(targetAvatarLocal)
        val upperPos = avatarPose.jointPosition(limb.upperBone)
        val parentRot = avatarPose.jointRotation(limb.parentBone).normalized()
        val upperWorldRot = avatarPose.jointRotation(limb.upperBone).normalized()
        val midWorldRot = avatarPose.jointRotation(limb.midBone).normalized()
        val zScale = avatarPose.heightScale.takeIf { it.isFinite() && it > 0.2f } ?: 1f

        val existingOverrides = currentPoseState?.let { AvatarPoser.toQuaternionMap(it) }.orEmpty()
        val existingUpperOverride = existingOverrides[limb.upperBone]?.normalized() ?: Quat.IDENTITY
        val existingMidOverride = existingOverrides[limb.midBone]?.normalized() ?: Quat.IDENTITY

        // AvatarRig applies `localRot = baseLocalRot * poserOverride`. Recover `baseLocalRot` so
        // the returned poserOverride deltas produce the exact desired world limb orientation even
        // on top of non-identity procedural STAND/WALK or playing `.anim` rotations.
        val baseUpperLocal = (parentRot.inverse() * upperWorldRot * existingUpperOverride.inverse()).normalized()
        val baseMidLocal = (upperWorldRot.inverse() * midWorldRot * existingMidOverride.inverse()).normalized()

        val upperToMidRest = scaledRestOffset(limb.midBone, zScale)
        val midToEndRest = scaledRestOffset(limb.effectorBone, zScale)

        return solveTwoBoneAnalytic(
            limb = limb,
            upperJointPos = upperPos,
            parentWorldRot = parentRot,
            targetPos = safeTarget,
            upperBoneRest = upperToMidRest,
            lowerBoneRest = midToEndRest,
            poleDirectionLocal = poleDirectionOverride ?: defaultPoleDirectionLocal(limb),
            baseUpperLocalRot = baseUpperLocal,
            baseMidLocalRot = baseMidLocal,
        )
    }

    /**
     * Re-solve leg IK for a grounded foot ([IkLimb.LEFT_LEG] or [IkLimb.RIGHT_LEG]) so the ankle
     * remains planted at [ankleAnchorAvatarLocal] after pelvis/torso changes.
     */
    fun solveGroundedLeg(
        limb: IkLimb,
        ankleAnchorAvatarLocal: Vec3,
        poseState: AvatarPoseState,
        avatarHeightMeters: Float = AvatarRig.REST_HEIGHT,
    ): LimbIkSolution {
        require(limb.isLeg) { "Foot grounding only applies to leg limbs (got $limb)" }
        val basePose = computePoseWithoutLimb(poseState, limb, avatarHeightMeters)
        return solveLimb(
            limb = limb,
            targetAvatarLocal = ankleAnchorAvatarLocal,
            avatarPose = basePose,
        )
    }

    /**
     * Compute the current avatar-root-space position of [limb]'s end-effector (`mWrist*` / `mAnkle*`)
     * under [poseState]. Used to capture foot-grounding anchors.
     */
    fun computeEffectorPosition(
        limb: IkLimb,
        poseState: AvatarPoseState,
        avatarHeightMeters: Float = AvatarRig.REST_HEIGHT,
    ): Vec3 {
        val pose = AvatarRig.computePose(
            avatarScaleZ = avatarHeightMeters,
            poserOverrides = AvatarPoser.toQuaternionMap(poseState),
            poserPositionOverrides = AvatarPoser.toPositionOffsetMap(poseState),
        )
        return pose.jointPosition(limb.effectorBone)
    }

    /**
     * Core analytic 2-bone solver operating in the parent joint's local coordinate frame.
     */
    internal fun solveTwoBoneAnalytic(
        limb: IkLimb,
        upperJointPos: Vec3,
        parentWorldRot: Quat,
        targetPos: Vec3,
        upperBoneRest: Vec3,
        lowerBoneRest: Vec3,
        poleDirectionLocal: Vec3,
        baseUpperLocalRot: Quat = Quat.IDENTITY,
        baseMidLocalRot: Quat = Quat.IDENTITY,
    ): LimbIkSolution {
        val len1 = upperBoneRest.length()
        val len2 = lowerBoneRest.length()
        if (len1 < EPSILON || len2 < EPSILON) {
            return LimbIkSolution(
                limb = limb,
                upperRotation = BoneRotationDeg.ZERO,
                midRotation = BoneRotationDeg.ZERO,
                clampedTargetLocal = upperJointPos,
                reachedWithinTolerance = false,
            )
        }

        val invParent = parentWorldRot.normalized().inverse()
        val rawDelta = invParent.rotate(targetPos - upperJointPos)
        val rawDist = rawDelta.length()

        val minDist = abs(len1 - len2) + MIN_REACH_MARGIN_METERS
        val maxDist = (len1 + len2) * MAX_REACH_RATIO
        val clampedDist = rawDist.coerceIn(minDist, maxDist)

        val restUpperDir = upperBoneRest.normalized(EPSILON, Vec3(0f, 0f, -1f))
        val restLowerDir = lowerBoneRest.normalized(EPSILON, restUpperDir)
        val targetDir = if (rawDist > EPSILON) {
            rawDelta * (1f / rawDist)
        } else {
            restUpperDir
        }

        // Law of cosines for the triangle (len1, len2, clampedDist).
        val cosAlpha = ((len1 * len1 + clampedDist * clampedDist - len2 * len2) / (2f * len1 * clampedDist))
            .coerceIn(-1f, 1f)
        val alpha = acos(cosAlpha.toDouble()).toFloat()

        // Project anatomical pole vector perpendicular to targetDir to form a stable bend plane.
        val bendDir = computeBendDirection(targetDir, poleDirectionLocal, restUpperDir)

        // Desired upper-bone direction and mid-joint position in parent-local space.
        val desiredUpperDir = (targetDir * cos(alpha) + bendDir * sin(alpha)).normalized(EPSILON, targetDir)
        val clampedTargetInParent = targetDir * clampedDist
        val midPosInParent = desiredUpperDir * len1
        val desiredLowerDir = (clampedTargetInParent - midPosInParent).normalized(EPSILON, desiredUpperDir)

        // Compute upper-bone total local rotation: shortest-arc from restUpperDir -> desiredUpperDir.
        val qUpperTotal = rotationBetweenUnitVectors(restUpperDir, desiredUpperDir)

        // Compute mid-bone total local rotation in upper-bone's rotated frame:
        // restLowerDir (in upper-bone local space) -> qUpperTotal^-1 * desiredLowerDir.
        val desiredLowerInUpper = qUpperTotal.inverse().rotate(desiredLowerDir).normalized(EPSILON, restLowerDir)
        val qMidTotal = rotationBetweenUnitVectors(restLowerDir, desiredLowerInUpper)

        // Convert total local rotations into poserOverride deltas relative to baseLocalRot
        // (since AvatarRig composes `finalLocal = baseLocal * poserOverride`).
        val qUpperDelta = (baseUpperLocalRot.normalized().inverse() * qUpperTotal).normalized()
        val qMidDelta = (baseMidLocalRot.normalized().inverse() * qMidTotal).normalized()

        val upperDeg = sanitizeBoneRotation(AvatarPoseTimelineEvaluator.quatToBoneRotationDeg(qUpperDelta))
        val midDeg = sanitizeBoneRotation(AvatarPoseTimelineEvaluator.quatToBoneRotationDeg(qMidDelta))

        val clampedTargetAvatarLocal = upperJointPos + parentWorldRot.rotate(clampedTargetInParent)
        val reachError = abs(rawDist - clampedDist)
        return LimbIkSolution(
            limb = limb,
            upperRotation = upperDeg,
            midRotation = midDeg,
            clampedTargetLocal = clampedTargetAvatarLocal,
            reachedWithinTolerance = reachError <= REACH_TOLERANCE_METERS,
        )
    }

    /**
     * Anatomical bend-plane pole directions in SL avatar space (`+X` forward, `+Y` left, `+Z` up):
     * - Legs bend with knees pointing forward (`+X`).
     * - Arms bend with elbows pointing backward and slightly downward (`-X, -Z`).
     */
    fun defaultPoleDirectionLocal(limb: IkLimb): Vec3 = when (limb) {
        IkLimb.LEFT_LEG, IkLimb.RIGHT_LEG -> Vec3(1f, 0f, 0f)
        IkLimb.LEFT_ARM -> Vec3(-0.92f, 0f, -0.39f)
        IkLimb.RIGHT_ARM -> Vec3(-0.92f, 0f, -0.39f)
    }

    private fun computePoseWithoutLimb(
        poseState: AvatarPoseState,
        limb: IkLimb,
        avatarHeightMeters: Float,
    ): AvatarPose {
        val filteredRotations = poseState.rotations.filterKeys {
            it != limb.upperBone && it != limb.midBone
        }
        val strippedState = poseState.copy(rotations = filteredRotations)
        return AvatarRig.computePose(
            avatarScaleZ = avatarHeightMeters,
            poserOverrides = AvatarPoser.toQuaternionMap(strippedState),
            poserPositionOverrides = AvatarPoser.toPositionOffsetMap(strippedState),
        )
    }

    private fun scaledRestOffset(boneName: String, zScale: Float): Vec3 {
        val idx = AvatarRig.JOINT_INDEX[boneName] ?: return Vec3.ZERO
        val p = AvatarRig.JOINTS[idx].pos
        return Vec3(p.x, p.y, p.z * zScale)
    }

    private fun computeBendDirection(
        targetDir: Vec3,
        poleDir: Vec3,
        fallbackDir: Vec3,
    ): Vec3 {
        val safePole = poleDir.normalized(EPSILON, Vec3(1f, 0f, 0f))
        val proj = safePole - targetDir * safePole.dot(targetDir)
        if (proj.length() > 1e-3f) {
            return proj.normalized(EPSILON, safePole)
        }
        // Fallback when targetDir is collinear with poleDir: pick an orthogonal axis.
        val alt = if (abs(targetDir.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 0f, 1f)
        val altProj = alt - targetDir * alt.dot(targetDir)
        return altProj.normalized(EPSILON, fallbackDir)
    }

    internal fun rotationBetweenUnitVectors(from: Vec3, to: Vec3): Quat {
        val f = from.normalized(EPSILON, Vec3(0f, 0f, 1f))
        val t = to.normalized(EPSILON, f)
        val dot = f.dot(t).coerceIn(-1f, 1f)
        if (dot > 0.99995f) return Quat.IDENTITY
        if (dot < -0.99995f) {
            val ortho = if (abs(f.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 1f, 0f)
            val axis = f.cross(ortho).normalized(EPSILON, Vec3(0f, 1f, 0f))
            return axisAngleQuat(axis, PI.toFloat())
        }
        val cross = f.cross(t)
        val w = 1f + dot
        val len = sqrt(cross.x * cross.x + cross.y * cross.y + cross.z * cross.z + w * w)
        return if (len > EPSILON) {
            Quat(cross.x / len, cross.y / len, cross.z / len, w / len)
        } else {
            Quat.IDENTITY
        }
    }

    private fun axisAngleQuat(axis: Vec3, radians: Float): Quat {
        val half = radians * 0.5f
        val s = sin(half)
        val c = cos(half)
        return Quat(axis.x * s, axis.y * s, axis.z * s, c).normalized()
    }

    private fun sanitizeVec3(v: Vec3): Vec3 = Vec3(
        x = if (v.x.isFinite()) v.x else 0f,
        y = if (v.y.isFinite()) v.y else 0f,
        z = if (v.z.isFinite()) v.z else 0f,
    )

    private fun sanitizeBoneRotation(rot: BoneRotationDeg): BoneRotationDeg = BoneRotationDeg(
        pitchDeg = if (rot.pitchDeg.isFinite()) rot.pitchDeg else 0f,
        yawDeg = if (rot.yawDeg.isFinite()) rot.yawDeg else 0f,
        rollDeg = if (rot.rollDeg.isFinite()) rot.rollDeg else 0f,
    ).clamped()
}
