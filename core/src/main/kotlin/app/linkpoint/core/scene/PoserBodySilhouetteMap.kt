package app.linkpoint.core.scene

import kotlin.math.hypot

/** Which hand side is shown in the zoomable Bento hand diagram. */
enum class BentoHandSide {
    LEFT,
    RIGHT,
}

/** Finger grouping inside the 30-bone Bento hand rig. */
enum class BentoFinger(
    val leftBones: List<String>,
    val rightBones: List<String>,
) {
    THUMB(
        leftBones = listOf("mHandThumb1Left", "mHandThumb2Left", "mHandThumb3Left"),
        rightBones = listOf("mHandThumb1Right", "mHandThumb2Right", "mHandThumb3Right"),
    ),
    INDEX(
        leftBones = listOf("mHandIndex1Left", "mHandIndex2Left", "mHandIndex3Left"),
        rightBones = listOf("mHandIndex1Right", "mHandIndex2Right", "mHandIndex3Right"),
    ),
    MIDDLE(
        leftBones = listOf("mHandMiddle1Left", "mHandMiddle2Left", "mHandMiddle3Left"),
        rightBones = listOf("mHandMiddle1Right", "mHandMiddle2Right", "mHandMiddle3Right"),
    ),
    RING(
        leftBones = listOf("mHandRing1Left", "mHandRing2Left", "mHandRing3Left"),
        rightBones = listOf("mHandRing1Right", "mHandRing2Right", "mHandRing3Right"),
    ),
    PINKY(
        leftBones = listOf("mHandPinky1Left", "mHandPinky2Left", "mHandPinky3Left"),
        rightBones = listOf("mHandPinky1Right", "mHandPinky2Right", "mHandPinky3Right"),
    ),
    ;

    fun bonesFor(side: BentoHandSide): List<String> = when (side) {
        BentoHandSide.LEFT -> leftBones
        BentoHandSide.RIGHT -> rightBones
    }

    companion object {
        fun findForBone(boneName: String): Pair<BentoHandSide, BentoFinger>? {
            for (finger in entries) {
                if (boneName in finger.leftBones) return BentoHandSide.LEFT to finger
                if (boneName in finger.rightBones) return BentoHandSide.RIGHT to finger
            }
            return null
        }
    }
}

/** Normalized `(u, v)` coordinate in `0f..1f` for a 2D silhouette or hand diagram. */
data class SilhouettePoint2D(
    val u: Float,
    val v: Float,
)

/** Tappable joint node on the 2D anatomical body silhouette or Bento hand diagram. */
data class SilhouetteJointNode(
    val boneName: String,
    val group: PoseBoneGroup,
    val u: Float,
    val v: Float,
    val ikLimb: IkLimb? = null,
    val handSide: BentoHandSide? = null,
    val finger: BentoFinger? = null,
)

/** Skeleton connector segment drawn between two joints on the 2D silhouette or hand diagram. */
data class SilhouetteBoneLink(
    val fromBone: String,
    val toBone: String,
)

/**
 * Pure-Kotlin 2D geometry, joint target layout, hit-testing, D-pad directional navigation,
 * and finger-curl math for the Avatar Poser body silhouette and 30-bone Bento hand diagrams.
 */
object PoserBodySilhouetteMap {
    const val BODY_ASPECT_RATIO: Float = 0.72f
    const val HAND_ASPECT_RATIO: Float = 0.92f
    const val DEFAULT_BODY_HIT_RADIUS_NORM: Float = 0.105f
    const val DEFAULT_HAND_HIT_RADIUS_NORM: Float = 0.095f

    /**
     * Normalized 2D body joint targets (viewer-facing front view: avatar's right is screen-left,
     * avatar's left is screen-right, matching anatomical mirror convention).
     */
    val BODY_JOINTS: List<SilhouetteJointNode> = listOf(
        // Head & Spine
        SilhouetteJointNode("mHead", PoseBoneGroup.HEAD_SPINE, u = 0.50f, v = 0.10f),
        SilhouetteJointNode("mNeck", PoseBoneGroup.HEAD_SPINE, u = 0.50f, v = 0.19f),
        SilhouetteJointNode("mChest", PoseBoneGroup.HEAD_SPINE, u = 0.50f, v = 0.30f),
        SilhouetteJointNode("mTorso", PoseBoneGroup.HEAD_SPINE, u = 0.50f, v = 0.41f),
        SilhouetteJointNode("mPelvis", PoseBoneGroup.HEAD_SPINE, u = 0.50f, v = 0.51f),

        // Right arm (screen-left in front-facing view)
        SilhouetteJointNode("mCollarRight", PoseBoneGroup.RIGHT_ARM, u = 0.39f, v = 0.24f),
        SilhouetteJointNode("mShoulderRight", PoseBoneGroup.RIGHT_ARM, u = 0.29f, v = 0.27f),
        SilhouetteJointNode("mElbowRight", PoseBoneGroup.RIGHT_ARM, u = 0.20f, v = 0.41f),
        SilhouetteJointNode("mWristRight", PoseBoneGroup.RIGHT_ARM, u = 0.13f, v = 0.54f, ikLimb = IkLimb.RIGHT_ARM),

        // Left arm (screen-right in front-facing view)
        SilhouetteJointNode("mCollarLeft", PoseBoneGroup.LEFT_ARM, u = 0.61f, v = 0.24f),
        SilhouetteJointNode("mShoulderLeft", PoseBoneGroup.LEFT_ARM, u = 0.71f, v = 0.27f),
        SilhouetteJointNode("mElbowLeft", PoseBoneGroup.LEFT_ARM, u = 0.80f, v = 0.41f),
        SilhouetteJointNode("mWristLeft", PoseBoneGroup.LEFT_ARM, u = 0.87f, v = 0.54f, ikLimb = IkLimb.LEFT_ARM),

        // Right leg (screen-left)
        SilhouetteJointNode("mHipRight", PoseBoneGroup.LEGS, u = 0.40f, v = 0.56f),
        SilhouetteJointNode("mKneeRight", PoseBoneGroup.LEGS, u = 0.38f, v = 0.74f),
        SilhouetteJointNode("mAnkleRight", PoseBoneGroup.LEGS, u = 0.37f, v = 0.91f, ikLimb = IkLimb.RIGHT_LEG),

        // Left leg (screen-right)
        SilhouetteJointNode("mHipLeft", PoseBoneGroup.LEGS, u = 0.60f, v = 0.56f),
        SilhouetteJointNode("mKneeLeft", PoseBoneGroup.LEGS, u = 0.62f, v = 0.74f),
        SilhouetteJointNode("mAnkleLeft", PoseBoneGroup.LEGS, u = 0.63f, v = 0.91f, ikLimb = IkLimb.LEFT_LEG),
    )

    val BODY_LINKS: List<SilhouetteBoneLink> = listOf(
        SilhouetteBoneLink("mHead", "mNeck"),
        SilhouetteBoneLink("mNeck", "mChest"),
        SilhouetteBoneLink("mChest", "mTorso"),
        SilhouetteBoneLink("mTorso", "mPelvis"),
        SilhouetteBoneLink("mChest", "mCollarRight"),
        SilhouetteBoneLink("mCollarRight", "mShoulderRight"),
        SilhouetteBoneLink("mShoulderRight", "mElbowRight"),
        SilhouetteBoneLink("mElbowRight", "mWristRight"),
        SilhouetteBoneLink("mChest", "mCollarLeft"),
        SilhouetteBoneLink("mCollarLeft", "mShoulderLeft"),
        SilhouetteBoneLink("mShoulderLeft", "mElbowLeft"),
        SilhouetteBoneLink("mElbowLeft", "mWristLeft"),
        SilhouetteBoneLink("mPelvis", "mHipRight"),
        SilhouetteBoneLink("mHipRight", "mKneeRight"),
        SilhouetteBoneLink("mKneeRight", "mAnkleRight"),
        SilhouetteBoneLink("mPelvis", "mHipLeft"),
        SilhouetteBoneLink("mHipLeft", "mKneeLeft"),
        SilhouetteBoneLink("mKneeLeft", "mAnkleLeft"),
    )

    /** Closed anatomical torso + head + limbs silhouette polygon for visual grounding. */
    val BODY_OUTLINE_TORSO: List<SilhouettePoint2D> = listOf(
        SilhouettePoint2D(0.36f, 0.22f),
        SilhouettePoint2D(0.64f, 0.22f),
        SilhouettePoint2D(0.68f, 0.34f),
        SilhouettePoint2D(0.62f, 0.45f),
        SilhouettePoint2D(0.65f, 0.56f),
        SilhouettePoint2D(0.35f, 0.56f),
        SilhouettePoint2D(0.38f, 0.45f),
        SilhouettePoint2D(0.32f, 0.34f),
    )

    /** 15 Bento finger joints for the Left hand (palm-facing diagram: thumb on left). */
    val LEFT_HAND_JOINTS: List<SilhouetteJointNode> = buildHandJoints(BentoHandSide.LEFT)

    /** 15 Bento finger joints for the Right hand (mirrored palm-facing diagram: thumb on right). */
    val RIGHT_HAND_JOINTS: List<SilhouetteJointNode> = buildHandJoints(BentoHandSide.RIGHT)

    fun handJointsFor(side: BentoHandSide): List<SilhouetteJointNode> = when (side) {
        BentoHandSide.LEFT -> LEFT_HAND_JOINTS
        BentoHandSide.RIGHT -> RIGHT_HAND_JOINTS
    }

    fun handLinksFor(side: BentoHandSide): List<SilhouetteBoneLink> = buildList {
        for (finger in BentoFinger.entries) {
            val bones = finger.bonesFor(side)
            add(SilhouetteBoneLink(bones[0], bones[1]))
            add(SilhouetteBoneLink(bones[1], bones[2]))
        }
    }

    /** Normalized palm outline polygon for the given [side]. */
    fun palmOutlineFor(side: BentoHandSide): List<SilhouettePoint2D> {
        val base = listOf(
            SilhouettePoint2D(0.28f, 0.88f),
            SilhouettePoint2D(0.22f, 0.64f),
            SilhouettePoint2D(0.34f, 0.46f),
            SilhouettePoint2D(0.50f, 0.44f),
            SilhouettePoint2D(0.66f, 0.47f),
            SilhouettePoint2D(0.79f, 0.54f),
            SilhouettePoint2D(0.74f, 0.88f),
        )
        return if (side == BentoHandSide.LEFT) {
            base
        } else {
            base.map { SilhouettePoint2D(1f - it.u, it.v) }
        }
    }

    /**
     * Hit-test a normalized touch coordinate `(normX, normY)` against the 2D body silhouette joints.
     */
    fun hitTestBodyJoint(
        normX: Float,
        normY: Float,
        maxRadiusNorm: Float = DEFAULT_BODY_HIT_RADIUS_NORM,
    ): SilhouetteJointNode? = hitTestNodes(BODY_JOINTS, normX, normY, maxRadiusNorm)

    /**
     * Hit-test a normalized touch coordinate `(normX, normY)` against the 15 joints of [side]'s hand.
     */
    fun hitTestHandJoint(
        side: BentoHandSide,
        normX: Float,
        normY: Float,
        maxRadiusNorm: Float = DEFAULT_HAND_HIT_RADIUS_NORM,
    ): SilhouetteJointNode? = hitTestNodes(handJointsFor(side), normX, normY, maxRadiusNorm)

    /** D-pad directional navigation across the 2D body silhouette joints. */
    fun nextBodyJointInDirection(
        currentBone: String,
        dx: Int,
        dy: Int,
    ): SilhouetteJointNode = nextNodeInDirection(BODY_JOINTS, currentBone, dx, dy)

    /** D-pad directional navigation across the 15 joints of [side]'s Bento hand diagram. */
    fun nextHandJointInDirection(
        side: BentoHandSide,
        currentBone: String,
        dx: Int,
        dy: Int,
    ): SilhouetteJointNode = nextNodeInDirection(handJointsFor(side), currentBone, dx, dy)

    /**
     * Computes coordinated phalanx curl rotations for all 3 joints of [finger] on [side] from a
     * normalized curl value in `-0.35f..1.0f` (`0f` = relaxed flat, `1f` = full clenched curl,
     * negative = slight hyper-extension).
     */
    fun computeFingerCurlRotations(
        side: BentoHandSide,
        finger: BentoFinger,
        curlNormalized: Float,
    ): Map<String, BoneRotationDeg> {
        val c = (if (curlNormalized.isFinite()) curlNormalized else 0f).coerceIn(-0.35f, 1f)
        val bones = finger.bonesFor(side)
        val sign = if (side == BentoHandSide.LEFT) 1f else -1f
        return if (finger == BentoFinger.THUMB) {
            mapOf(
                bones[0] to BoneRotationDeg(pitchDeg = 0f, yawDeg = sign * (c * 32f), rollDeg = sign * (c * 24f)).clamped(),
                bones[1] to BoneRotationDeg(pitchDeg = 0f, yawDeg = sign * (c * 45f), rollDeg = 0f).clamped(),
                bones[2] to BoneRotationDeg(pitchDeg = 0f, yawDeg = sign * (c * 58f), rollDeg = 0f).clamped(),
            )
        } else {
            mapOf(
                bones[0] to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = sign * (c * 72f)).clamped(),
                bones[1] to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = sign * (c * 88f)).clamped(),
                bones[2] to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = sign * (c * 64f)).clamped(),
            )
        }
    }

    /** Estimates the current normalized curl value (`-0.35f..1.0f`) for [finger] on [side]. */
    fun estimateFingerCurl(
        side: BentoHandSide,
        finger: BentoFinger,
        poseState: AvatarPoseState,
    ): Float {
        val bones = finger.bonesFor(side)
        val sign = if (side == BentoHandSide.LEFT) 1f else -1f
        val midRot = poseState.rotations[bones[1]] ?: return 0f
        val raw = if (finger == BentoFinger.THUMB) {
            (midRot.yawDeg * sign) / 45f
        } else {
            (midRot.rollDeg * sign) / 88f
        }
        return (if (raw.isFinite()) raw else 0f).coerceIn(-0.35f, 1f)
    }

    /** Returns the set of all bones with a non-zero rotation or position override in [poseState]. */
    fun modifiedBones(poseState: AvatarPoseState): Set<String> {
        if (poseState.rotations.isEmpty() && poseState.positions.isEmpty()) return emptySet()
        val out = HashSet<String>(poseState.rotations.size + poseState.positions.size)
        for ((bone, rot) in poseState.rotations) {
            if (!rot.isZero) {
                val _ = out.add(bone)
            }
        }
        for ((bone, pos) in poseState.positions) {
            if (!pos.isZero) {
                val _ = out.add(bone)
            }
        }
        return out
    }

    private fun buildHandJoints(side: BentoHandSide): List<SilhouetteJointNode> {
        // Base coordinates laid out for Left hand (thumb on screen-left, pinky on screen-right).
        val leftCoords: List<Triple<BentoFinger, Int, SilhouettePoint2D>> = listOf(
            // Thumb
            Triple(BentoFinger.THUMB, 0, SilhouettePoint2D(0.24f, 0.72f)),
            Triple(BentoFinger.THUMB, 1, SilhouettePoint2D(0.15f, 0.58f)),
            Triple(BentoFinger.THUMB, 2, SilhouettePoint2D(0.10f, 0.43f)),
            // Index
            Triple(BentoFinger.INDEX, 0, SilhouettePoint2D(0.36f, 0.47f)),
            Triple(BentoFinger.INDEX, 1, SilhouettePoint2D(0.33f, 0.30f)),
            Triple(BentoFinger.INDEX, 2, SilhouettePoint2D(0.31f, 0.15f)),
            // Middle
            Triple(BentoFinger.MIDDLE, 0, SilhouettePoint2D(0.51f, 0.44f)),
            Triple(BentoFinger.MIDDLE, 1, SilhouettePoint2D(0.51f, 0.25f)),
            Triple(BentoFinger.MIDDLE, 2, SilhouettePoint2D(0.51f, 0.09f)),
            // Ring
            Triple(BentoFinger.RING, 0, SilhouettePoint2D(0.65f, 0.47f)),
            Triple(BentoFinger.RING, 1, SilhouettePoint2D(0.67f, 0.30f)),
            Triple(BentoFinger.RING, 2, SilhouettePoint2D(0.69f, 0.15f)),
            // Pinky
            Triple(BentoFinger.PINKY, 0, SilhouettePoint2D(0.79f, 0.55f)),
            Triple(BentoFinger.PINKY, 1, SilhouettePoint2D(0.83f, 0.41f)),
            Triple(BentoFinger.PINKY, 2, SilhouettePoint2D(0.87f, 0.28f)),
        )
        return leftCoords.map { (finger, index, pt) ->
            val u = if (side == BentoHandSide.LEFT) pt.u else 1f - pt.u
            SilhouetteJointNode(
                boneName = finger.bonesFor(side)[index],
                group = PoseBoneGroup.HANDS,
                u = u,
                v = pt.v,
                handSide = side,
                finger = finger,
            )
        }
    }

    private fun hitTestNodes(
        nodes: List<SilhouetteJointNode>,
        normX: Float,
        normY: Float,
        maxRadiusNorm: Float,
    ): SilhouetteJointNode? {
        if (!normX.isFinite() || !normY.isFinite() || maxRadiusNorm <= 0f) return null
        var best: SilhouetteJointNode? = null
        var bestDist = maxRadiusNorm
        for (node in nodes) {
            val d = hypot((normX - node.u).toDouble(), (normY - node.v).toDouble()).toFloat()
            if (d <= bestDist) {
                bestDist = d
                best = node
            }
        }
        return best
    }

    private fun nextNodeInDirection(
        nodes: List<SilhouetteJointNode>,
        currentBone: String,
        dx: Int,
        dy: Int,
    ): SilhouetteJointNode {
        val current = nodes.firstOrNull { it.boneName == currentBone } ?: return nodes.first()
        if (dx == 0 && dy == 0) return current
        var best: SilhouetteJointNode? = null
        var bestScore = Float.MAX_VALUE
        for (candidate in nodes) {
            if (candidate.boneName == current.boneName) continue
            val vx = candidate.u - current.u
            val vy = candidate.v - current.v
            val primary = vx * dx + vy * dy
            if (primary <= 0.01f) continue
            val perpendicular = kotlin.math.abs(vx * dy - vy * dx)
            val score = primary + perpendicular * 2.2f
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best ?: current
    }
}
