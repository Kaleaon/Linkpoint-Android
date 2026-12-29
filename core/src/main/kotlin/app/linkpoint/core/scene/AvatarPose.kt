package app.linkpoint.core.scene

import kotlin.math.abs

/**
 * Reusable flat primitive workspace for zero-allocation skeletal pose evaluation on the render
 * thread. Each active avatar or Animesh entity owns its own workspace; do not share one instance
 * across threads.
 */
class AvatarPoseWorkspace {
    private val jointCount = AvatarRig.JOINTS.size

    internal val worldPos = FloatArray(jointCount * 3)
    internal val worldRot = FloatArray(jointCount * 4)
    internal val worldScale = FloatArray(jointCount * 3) { 1f }
    internal val worldMat = FloatArray(jointCount * 16)
    internal val localOffsets = FloatArray(jointCount * 3)
    internal val localRot = FloatArray(jointCount * 4)
    internal val extraPos = FloatArray(jointCount * 3)
    internal var hasExtraPos: Boolean = false

    // Pre-allocated dynamic physics offsets & scale multipliers for LEFT_PEC, RIGHT_PEC, BELLY, BUTT.
    var hasPhysicsOffsets: Boolean = false
        internal set
    internal val physicsOffsets = FloatArray(PHYSICS_SLOT_COUNT * 3)
    internal val physicsScales = FloatArray(PHYSICS_SLOT_COUNT * 3) { 1f }

    fun clearPhysicsOffsets() {
        if (!hasPhysicsOffsets) return
        hasPhysicsOffsets = false
        physicsOffsets.fill(0f)
        physicsScales.fill(1f)
    }

    // Scratch tables used only when a caller supplies an un-indexed Map<String, Vec3>.
    internal val overridePresent = BooleanArray(jointCount)
    internal val overridePos = FloatArray(jointCount * 3)

    // Fixed scratch buffers for AnimConstraints.applyInPlace (MAX_APPLIED_CHAIN_LENGTH == 3).
    internal val chainIndices = IntArray(AnimConstraints.MAX_APPLIED_CHAIN_LENGTH + 1)
    internal val jointLengths = FloatArray(AnimConstraints.MAX_APPLIED_CHAIN_LENGTH)
    internal val fractions = FloatArray(AnimConstraints.MAX_APPLIED_CHAIN_LENGTH)
    internal val solvePos = FloatArray((AnimConstraints.MAX_APPLIED_CHAIN_LENGTH + 1) * 3)
    internal val solveVel = FloatArray(AnimConstraints.MAX_APPLIED_CHAIN_LENGTH * 3)

    // Flat animation position, ownership, and constraint scratch buffers populated by AnimationPlayer.evaluateInto.
    internal val animPosJointIndices = IntArray(jointCount)
    internal var animPosCount: Int = 0
    internal val animPos = FloatArray(jointCount * 3)
    internal val animPosWeights = FloatArray(jointCount)
    internal val animJointPriority = IntArray(jointCount) { Int.MIN_VALUE }
    internal val animJointWeight = FloatArray(jointCount)
    internal val constraintJointPriority = IntArray(jointCount) { Int.MIN_VALUE }
    internal val constraintJointSeq = IntArray(jointCount) { Int.MIN_VALUE }
    internal val constraintJointWeight = FloatArray(jointCount)
    internal val animConstraints = ArrayList<KeyframeAnim.AnimConstraint>(INITIAL_ANIM_CONSTRAINT_CAPACITY)
    internal var animConstraintSampleTimes = FloatArray(INITIAL_ANIM_CONSTRAINT_CAPACITY)
    internal var animConstraintPriorities = IntArray(INITIAL_ANIM_CONSTRAINT_CAPACITY)
    internal var animConstraintSequenceIds = IntArray(INITIAL_ANIM_CONSTRAINT_CAPACITY)
    internal var animConstraintTrackWeights = FloatArray(INITIAL_ANIM_CONSTRAINT_CAPACITY)
    internal var constraintOrder = IntArray(INITIAL_ANIM_CONSTRAINT_CAPACITY)

    // Preallocated per-constraint smoothed reachability state (zero per-frame allocations).
    internal val constraintKeys = LongArray(AnimConstraints.MAX_TRACKED_CONSTRAINTS)
    internal val constraintReachWeights = FloatArray(AnimConstraints.MAX_TRACKED_CONSTRAINTS)
    internal val constraintLastFrame = IntArray(AnimConstraints.MAX_TRACKED_CONSTRAINTS)
    internal var constraintStateCount: Int = 0
    internal var constraintFrameStamp: Int = 0

    internal fun clearAnimWorkspace() {
        animPosCount = 0
        animConstraints.clear()
        animJointPriority.fill(Int.MIN_VALUE)
        animJointWeight.fill(0f)
    }

    internal fun recordAnimJointOwnership(jointIdx: Int, priority: Int, weight: Float) {
        val clamped = weight.coerceIn(0f, 1f)
        if (clamped <= 0f) return
        val curW = animJointWeight[jointIdx]
        val curPri = animJointPriority[jointIdx]
        if (curW <= 0f || priority > curPri) {
            animJointPriority[jointIdx] = priority
            animJointWeight[jointIdx] = clamped
        } else if (priority == curPri && clamped > curW) {
            animJointWeight[jointIdx] = clamped
        }
    }

    internal fun appendAnimConstraint(
        constraint: KeyframeAnim.AnimConstraint,
        sampleTimeSec: Float,
        priority: Int = 0,
        sequenceId: Int = 0,
        trackWeight: Float = 1f,
    ) {
        val idx = animConstraints.size
        if (idx >= animConstraintSampleTimes.size) {
            val newCap = maxOf(animConstraintSampleTimes.size * 2, idx + 1)
            animConstraintSampleTimes = animConstraintSampleTimes.copyOf(newCap)
            animConstraintPriorities = animConstraintPriorities.copyOf(newCap)
            animConstraintSequenceIds = animConstraintSequenceIds.copyOf(newCap)
            animConstraintTrackWeights = animConstraintTrackWeights.copyOf(newCap)
        }
        val _ = animConstraints.add(constraint)
        animConstraintSampleTimes[idx] = sampleTimeSec
        animConstraintPriorities[idx] = priority
        animConstraintSequenceIds[idx] = sequenceId
        animConstraintTrackWeights[idx] = trackWeight
    }

    /** Stable in-place sort of [animConstraints] and parallel buffers by descending `(priority, sequenceId)`. */
    internal fun sortAnimConstraints() {
        val count = animConstraints.size
        if (count <= 1) return
        for (i in 1 until count) {
            val c = animConstraints[i]
            val t = animConstraintSampleTimes[i]
            val p = animConstraintPriorities[i]
            val s = animConstraintSequenceIds[i]
            val w = animConstraintTrackWeights[i]
            var j = i - 1
            while (j >= 0 && (animConstraintPriorities[j] < p || (animConstraintPriorities[j] == p && animConstraintSequenceIds[j] < s))) {
                animConstraints[j + 1] = animConstraints[j]
                animConstraintSampleTimes[j + 1] = animConstraintSampleTimes[j]
                animConstraintPriorities[j + 1] = animConstraintPriorities[j]
                animConstraintSequenceIds[j + 1] = animConstraintSequenceIds[j]
                animConstraintTrackWeights[j + 1] = animConstraintTrackWeights[j]
                j--
            }
            animConstraints[j + 1] = c
            animConstraintSampleTimes[j + 1] = t
            animConstraintPriorities[j + 1] = p
            animConstraintSequenceIds[j + 1] = s
            animConstraintTrackWeights[j + 1] = w
        }
    }

    internal fun ensureConstraintOrderCapacity(needed: Int) {
        if (needed <= constraintOrder.size) return
        constraintOrder = constraintOrder.copyOf(maxOf(constraintOrder.size * 2, needed))
    }

    internal companion object {
        private const val INITIAL_ANIM_CONSTRAINT_CAPACITY = 8
        internal const val PHYSICS_SLOT_LEFT_PEC = 0
        internal const val PHYSICS_SLOT_RIGHT_PEC = 1
        internal const val PHYSICS_SLOT_BELLY = 2
        internal const val PHYSICS_SLOT_BUTT = 3
        internal const val PHYSICS_SLOT_COUNT = 4
    }

    /** Reusable [AvatarPose] backed directly by this workspace's flat primitive buffers. */
    val pose: AvatarPose = AvatarPose(
        heightScale = 1f,
        pelvisZ = 0f,
        worldPos = worldPos,
        worldRot = worldRot,
        matricesFlat = worldMat,
        worldScale = worldScale,
    )
}

/** Posed joint transforms for one avatar in avatar-root space. */
class AvatarPose internal constructor(
    heightScale: Float,
    pelvisZ: Float,
    private val worldPos: FloatArray,
    private val worldRot: FloatArray,
    internal val matricesFlat: FloatArray,
    private val worldScale: FloatArray,
) {
    var heightScale: Float = heightScale
        internal set
    var pelvisZ: Float = pelvisZ
        internal set

    fun jointMatrix(name: String): FloatArray? = AvatarRig.JOINT_INDEX[name]?.let { idx ->
        val base = idx * 16
        matricesFlat.copyOfRange(base, base + 16)
    }

    fun pelvisMatrix(): FloatArray = matricesFlat.copyOfRange(0, 16)

    fun jointPosition(name: String): Vec3 {
        val i3 = (AvatarRig.JOINT_INDEX[name] ?: 0) * 3
        return Vec3(worldPos[i3], worldPos[i3 + 1], worldPos[i3 + 2])
    }

    fun jointRotation(name: String): Quat {
        val i4 = (AvatarRig.JOINT_INDEX[name] ?: 0) * 4
        return Quat(worldRot[i4], worldRot[i4 + 1], worldRot[i4 + 2], worldRot[i4 + 3])
    }

    fun jointScale(name: String): Vec3 {
        val i3 = (AvatarRig.JOINT_INDEX[name] ?: 0) * 3
        return Vec3(worldScale[i3], worldScale[i3 + 1], worldScale[i3 + 2])
    }

    fun jointPosX(jointIndex: Int): Float = worldPos[jointIndex * 3]
    fun jointPosY(jointIndex: Int): Float = worldPos[jointIndex * 3 + 1]
    fun jointPosZ(jointIndex: Int): Float = worldPos[jointIndex * 3 + 2]
    fun jointRotX(jointIndex: Int): Float = worldRot[jointIndex * 4]
    fun jointRotY(jointIndex: Int): Float = worldRot[jointIndex * 4 + 1]
    fun jointRotZ(jointIndex: Int): Float = worldRot[jointIndex * 4 + 2]
    fun jointRotW(jointIndex: Int): Float = worldRot[jointIndex * 4 + 3]
    fun jointScaleX(jointIndex: Int): Float = worldScale[jointIndex * 3]
    fun jointScaleY(jointIndex: Int): Float = worldScale[jointIndex * 3 + 1]
    fun jointScaleZ(jointIndex: Int): Float = worldScale[jointIndex * 3 + 2]

    /**
     * Local (avatar-root space) position and rotation of a body attachment point
     * ([AttachmentPoint] ids 1..30, 39..55). Unknown ids fall back to Avatar Center (avatar root).
     */
    fun attachmentTransform(pointId: Int): Pair<Vec3, Quat> {
        val anchor = AvatarRig.ATTACHMENT_ANCHORS[pointId] ?: AvatarRig.ATTACHMENT_ANCHORS.getValue(40)
        val boneName = anchor.bone ?: return anchor.offset to anchor.rotation
        val idx = AvatarRig.JOINT_INDEX[boneName] ?: 0
        val i3 = idx * 3
        val i4 = idx * 4
        val bonePos = Vec3(worldPos[i3], worldPos[i3 + 1], worldPos[i3 + 2])
        val boneRot = Quat(worldRot[i4], worldRot[i4 + 1], worldRot[i4 + 2], worldRot[i4 + 3])
        val scaledOff = Vec3(
            anchor.offset.x * worldScale[i3],
            anchor.offset.y * worldScale[i3 + 1],
            anchor.offset.z * worldScale[i3 + 2],
        )
        return (bonePos + boneRot.rotate(scaledOff)) to (boneRot * anchor.rotation)
    }

    /**
     * Allocation-free variant of [attachmentTransform] writing `[px, py, pz, qx, qy, qz, qw]`
     * into [out] (length >= 7) using scalar quaternion rotation and multiplication.
     */
    fun attachmentTransformInto(pointId: Int, out: FloatArray) {
        val anchor = AvatarRig.ATTACHMENT_ANCHORS[pointId] ?: AvatarRig.ATTACHMENT_ANCHORS.getValue(40)
        val boneName = anchor.bone
        if (boneName == null) {
            out[0] = anchor.offset.x
            out[1] = anchor.offset.y
            out[2] = anchor.offset.z
            out[3] = anchor.rotation.x
            out[4] = anchor.rotation.y
            out[5] = anchor.rotation.z
            out[6] = anchor.rotation.w
            return
        }
        val idx = AvatarRig.JOINT_INDEX[boneName] ?: 0
        val i3 = idx * 3
        val i4 = idx * 4
        val bx = worldPos[i3]
        val by = worldPos[i3 + 1]
        val bz = worldPos[i3 + 2]
        val qx = worldRot[i4]
        val qy = worldRot[i4 + 1]
        val qz = worldRot[i4 + 2]
        val qw = worldRot[i4 + 3]
        val sx = anchor.offset.x * worldScale[i3]
        val sy = anchor.offset.y * worldScale[i3 + 1]
        val sz = anchor.offset.z * worldScale[i3 + 2]
        val tx = 2f * (qy * sz - qz * sy)
        val ty = 2f * (qz * sx - qx * sz)
        val tz = 2f * (qx * sy - qy * sx)
        out[0] = bx + sx + qw * tx + (qy * tz - qz * ty)
        out[1] = by + sy + qw * ty + (qz * tx - qx * tz)
        out[2] = bz + sz + qw * tz + (qx * ty - qy * tx)
        val rx = anchor.rotation.x
        val ry = anchor.rotation.y
        val rz = anchor.rotation.z
        val rw = anchor.rotation.w
        out[3] = qw * rx + qx * rw + qy * rz - qz * ry
        out[4] = qw * ry - qx * rz + qy * rw + qz * rx
        out[5] = qw * rz + qx * ry - qy * rx + qz * rw
        out[6] = qw * rw - qx * rx - qy * ry - qz * rz
    }

    /**
     * Compute symmetric local-space half-extents `(max |x|, max |y|, max |z|)` across all finite
     * posed joint positions plus [limbMarginMeters], clamped to a safe range.
     *
     * Evaluated lazily on demand (for example during ray picking) so pose stepping incurs no
     * extra per-frame work.
     */
    fun jointHalfExtents(limbMarginMeters: Float = 0.6f): Vec3 {
        var maxX = 0f
        var maxY = 0f
        var maxZ = 0f
        var i = 0
        val len = worldPos.size
        while (i + 2 < len) {
            val x = abs(worldPos[i])
            val y = abs(worldPos[i + 1])
            val z = abs(worldPos[i + 2])
            if (x.isFinite() && x > maxX) maxX = x
            if (y.isFinite() && y > maxY) maxY = y
            if (z.isFinite() && z > maxZ) maxZ = z
            i += 3
        }
        val margin = if (limbMarginMeters.isFinite() && limbMarginMeters > 0f) limbMarginMeters else 0f
        return Vec3(
            (maxX + margin).coerceIn(0.25f, 256f),
            (maxY + margin).coerceIn(0.25f, 256f),
            (maxZ + margin).coerceIn(0.25f, 256f),
        )
    }
}
