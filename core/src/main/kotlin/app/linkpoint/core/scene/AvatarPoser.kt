package app.linkpoint.core.scene

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Euler joint rotation override in degrees for the Black Dragon–inspired Avatar Poser Studio. */
@Serializable
data class BoneRotationDeg(
    val pitchDeg: Float = 0f,
    val yawDeg: Float = 0f,
    val rollDeg: Float = 0f,
) {
    val isZero: Boolean
        get() = kotlin.math.abs(pitchDeg) < 0.1f &&
            kotlin.math.abs(yawDeg) < 0.1f &&
            kotlin.math.abs(rollDeg) < 0.1f

    fun clamped(): BoneRotationDeg = BoneRotationDeg(
        pitchDeg = pitchDeg.coerceIn(-120f, 120f),
        yawDeg = yawDeg.coerceIn(-120f, 120f),
        rollDeg = rollDeg.coerceIn(-120f, 120f),
    )

    fun toQuat(): Quat {
        val degToHalfRad = (PI / 360.0).toFloat()
        val hp = pitchDeg * degToHalfRad
        val hy = yawDeg * degToHalfRad
        val hr = rollDeg * degToHalfRad
        val qPitch = Quat(0f, sin(hp), 0f, cos(hp))
        val qYaw = Quat(0f, 0f, sin(hy), cos(hy))
        val qRoll = Quat(sin(hr), 0f, 0f, cos(hr))
        val q = qYaw * qPitch * qRoll
        val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (len > 1e-6f) Quat(q.x / len, q.y / len, q.z / len, q.w / len) else Quat.IDENTITY
    }

    companion object {
        val ZERO = BoneRotationDeg()
    }
}

/** Local-space joint position offset in meters (+X forward, +Y left, +Z up) for Bento poser tracks. */
@Serializable
data class BonePositionOffset(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
) {
    val isZero: Boolean
        get() = kotlin.math.abs(x) < ZERO_THRESHOLD_METERS &&
            kotlin.math.abs(y) < ZERO_THRESHOLD_METERS &&
            kotlin.math.abs(z) < ZERO_THRESHOLD_METERS

    fun clamped(maxMeters: Float = MAX_OFFSET_METERS): BonePositionOffset {
        val limit = maxMeters.coerceAtLeast(0f)
        return BonePositionOffset(
            x = (if (x.isFinite()) x else 0f).coerceIn(-limit, limit),
            y = (if (y.isFinite()) y else 0f).coerceIn(-limit, limit),
            z = (if (z.isFinite()) z else 0f).coerceIn(-limit, limit),
        )
    }

    fun toVec3(): Vec3 = Vec3(x, y, z)

    companion object {
        const val ZERO_THRESHOLD_METERS = 1e-4f
        const val MAX_OFFSET_METERS = 0.05f
        val ZERO = BonePositionOffset()
    }
}

/** Curated skeleton joint selectable inside the Avatar Poser Studio. */
data class PoseJointSpec(
    val boneName: String,
    val displayName: String,
    val mirrorBoneName: String? = null,
)

/** Grouped body regions for ergonomic mobile posing without scrolling through 100+ Bento bones. */
enum class PoseBoneGroup(
    val label: String,
    val joints: List<PoseJointSpec>,
) {
    HEAD_SPINE(
        label = "Head & Spine",
        joints = listOf(
            PoseJointSpec("mHead", "Head"),
            PoseJointSpec("mNeck", "Neck"),
            PoseJointSpec("mChest", "Chest"),
            PoseJointSpec("mTorso", "Torso"),
            PoseJointSpec("mPelvis", "Pelvis"),
        ),
    ),
    FACE(
        label = "Bento Face",
        joints = listOf(
            PoseJointSpec("mFaceJaw", "Jaw"),
            PoseJointSpec("mFaceLipCornerLeft", "L Lip Corner", "mFaceLipCornerRight"),
            PoseJointSpec("mFaceLipCornerRight", "R Lip Corner", "mFaceLipCornerLeft"),
            PoseJointSpec("mFaceLipUpperCenter", "Upper Lip"),
            PoseJointSpec("mFaceLipLowerCenter", "Lower Lip"),
            PoseJointSpec("mFaceEyeLidUpperLeft", "L Upper Eyelid", "mFaceEyeLidUpperRight"),
            PoseJointSpec("mFaceEyeLidUpperRight", "R Upper Eyelid", "mFaceEyeLidUpperLeft"),
            PoseJointSpec("mFaceEyeLidLowerLeft", "L Lower Eyelid", "mFaceEyeLidLowerRight"),
            PoseJointSpec("mFaceEyeLidLowerRight", "R Lower Eyelid", "mFaceEyeLidLowerLeft"),
            PoseJointSpec("mFaceEyebrowInnerLeft", "L Inner Brow", "mFaceEyebrowInnerRight"),
            PoseJointSpec("mFaceEyebrowInnerRight", "R Inner Brow", "mFaceEyebrowInnerLeft"),
            PoseJointSpec("mFaceEyebrowCenterLeft", "L Center Brow", "mFaceEyebrowCenterRight"),
            PoseJointSpec("mFaceEyebrowCenterRight", "R Center Brow", "mFaceEyebrowCenterLeft"),
            PoseJointSpec("mFaceEyebrowOuterLeft", "L Outer Brow", "mFaceEyebrowOuterRight"),
            PoseJointSpec("mFaceEyebrowOuterRight", "R Outer Brow", "mFaceEyebrowOuterLeft"),
            PoseJointSpec("mFaceCheekUpperLeft", "L Upper Cheek", "mFaceCheekUpperRight"),
            PoseJointSpec("mFaceCheekUpperRight", "R Upper Cheek", "mFaceCheekUpperLeft"),
            PoseJointSpec("mFaceCheekLowerLeft", "L Lower Cheek", "mFaceCheekLowerRight"),
            PoseJointSpec("mFaceCheekLowerRight", "R Lower Cheek", "mFaceCheekLowerLeft"),
        ),
    ),
    LEFT_ARM(
        label = "Left Arm",
        joints = listOf(
            PoseJointSpec("mCollarLeft", "Left Collar", "mCollarRight"),
            PoseJointSpec("mShoulderLeft", "Left Shoulder", "mShoulderRight"),
            PoseJointSpec("mElbowLeft", "Left Elbow", "mElbowRight"),
            PoseJointSpec("mWristLeft", "Left Wrist", "mWristRight"),
        ),
    ),
    RIGHT_ARM(
        label = "Right Arm",
        joints = listOf(
            PoseJointSpec("mCollarRight", "Right Collar", "mCollarLeft"),
            PoseJointSpec("mShoulderRight", "Right Shoulder", "mShoulderLeft"),
            PoseJointSpec("mElbowRight", "Right Elbow", "mElbowLeft"),
            PoseJointSpec("mWristRight", "Right Wrist", "mWristLeft"),
        ),
    ),
    LEGS(
        label = "Legs",
        joints = listOf(
            PoseJointSpec("mHipLeft", "Left Hip", "mHipRight"),
            PoseJointSpec("mKneeLeft", "Left Knee", "mKneeRight"),
            PoseJointSpec("mAnkleLeft", "Left Ankle", "mAnkleRight"),
            PoseJointSpec("mHipRight", "Right Hip", "mHipLeft"),
            PoseJointSpec("mKneeRight", "Right Knee", "mKneeLeft"),
            PoseJointSpec("mAnkleRight", "Right Ankle", "mAnkleLeft"),
        ),
    ),
    HANDS(
        label = "Bento Hands",
        joints = listOf(
            PoseJointSpec("mHandThumb1Left", "L Thumb Base", "mHandThumb1Right"),
            PoseJointSpec("mHandThumb2Left", "L Thumb Mid", "mHandThumb2Right"),
            PoseJointSpec("mHandThumb3Left", "L Thumb Tip", "mHandThumb3Right"),
            PoseJointSpec("mHandIndex1Left", "L Index Base", "mHandIndex1Right"),
            PoseJointSpec("mHandIndex2Left", "L Index Mid", "mHandIndex2Right"),
            PoseJointSpec("mHandIndex3Left", "L Index Tip", "mHandIndex3Right"),
            PoseJointSpec("mHandMiddle1Left", "L Middle Base", "mHandMiddle1Right"),
            PoseJointSpec("mHandMiddle2Left", "L Middle Mid", "mHandMiddle2Right"),
            PoseJointSpec("mHandMiddle3Left", "L Middle Tip", "mHandMiddle3Right"),
            PoseJointSpec("mHandRing1Left", "L Ring Base", "mHandRing1Right"),
            PoseJointSpec("mHandRing2Left", "L Ring Mid", "mHandRing2Right"),
            PoseJointSpec("mHandRing3Left", "L Ring Tip", "mHandRing3Right"),
            PoseJointSpec("mHandPinky1Left", "L Pinky Base", "mHandPinky1Right"),
            PoseJointSpec("mHandPinky2Left", "L Pinky Mid", "mHandPinky2Right"),
            PoseJointSpec("mHandPinky3Left", "L Pinky Tip", "mHandPinky3Right"),
            PoseJointSpec("mHandThumb1Right", "R Thumb Base", "mHandThumb1Left"),
            PoseJointSpec("mHandThumb2Right", "R Thumb Mid", "mHandThumb2Left"),
            PoseJointSpec("mHandThumb3Right", "R Thumb Tip", "mHandThumb3Left"),
            PoseJointSpec("mHandIndex1Right", "R Index Base", "mHandIndex1Left"),
            PoseJointSpec("mHandIndex2Right", "R Index Mid", "mHandIndex2Left"),
            PoseJointSpec("mHandIndex3Right", "R Index Tip", "mHandIndex3Left"),
            PoseJointSpec("mHandMiddle1Right", "R Middle Base", "mHandMiddle1Left"),
            PoseJointSpec("mHandMiddle2Right", "R Middle Mid", "mHandMiddle2Left"),
            PoseJointSpec("mHandMiddle3Right", "R Middle Tip", "mHandMiddle3Left"),
            PoseJointSpec("mHandRing1Right", "R Ring Base", "mHandRing1Left"),
            PoseJointSpec("mHandRing2Right", "R Ring Mid", "mHandRing2Left"),
            PoseJointSpec("mHandRing3Right", "R Ring Tip", "mHandRing3Left"),
            PoseJointSpec("mHandPinky1Right", "R Pinky Base", "mHandPinky1Left"),
            PoseJointSpec("mHandPinky2Right", "R Pinky Mid", "mHandPinky2Left"),
            PoseJointSpec("mHandPinky3Right", "R Pinky Tip", "mHandPinky3Left"),
        ),
    ),
    ;

    companion object {
        private val groupByBone: Map<String, PoseBoneGroup> = entries
            .flatMap { group -> group.joints.map { it.boneName to group } }
            .toMap()

        private val specByBone: Map<String, PoseJointSpec> = entries
            .flatMap { group -> group.joints.map { it.boneName to it } }
            .toMap()

        fun findGroupForBone(boneName: String): PoseBoneGroup? = groupByBone[boneName]

        fun findJointSpec(boneName: String): PoseJointSpec? = specByBone[boneName]
    }
}

/** Named Avatar Poser preset persisted locally or bundled out of the box. */
@Serializable
data class PosePreset(
    val id: String,
    val name: String,
    val rotations: Map<String, BoneRotationDeg>,
    val positions: Map<String, BonePositionOffset> = emptyMap(),
    val builtIn: Boolean = false,
)

/** Live local pose override state applied in [AvatarRig.computePose]. */
data class AvatarPoseState(
    val enabled: Boolean = false,
    val mirrorSymmetry: Boolean = false,
    val rotations: Map<String, BoneRotationDeg> = emptyMap(),
    val positions: Map<String, BonePositionOffset> = emptyMap(),
    val activePresetName: String? = null,
) {
    val activeBoneCount: Int
        get() {
            if (rotations.isEmpty() && positions.isEmpty()) return 0
            val active = HashSet<String>(rotations.size + positions.size)
            for ((bone, rot) in rotations) {
                if (!rot.isZero) active.add(bone)
            }
            for ((bone, pos) in positions) {
                if (!pos.isZero) active.add(bone)
            }
            return active.size
        }

    companion object {
        val INACTIVE = AvatarPoseState()
    }
}

/**
 * Local-only root spatial alignment offset applied to a staged avatar in the renderer
 * (meters along world X/Y/Z clamped to a safe local radius, plus yaw rotation in degrees).
 * Strictly local; never transmitted via `AgentUpdate` or simulator movement packets.
 */
@Serializable
data class AvatarSpatialOffset(
    val deltaX: Float = 0f,
    val deltaY: Float = 0f,
    val deltaZ: Float = 0f,
    val yawDeg: Float = 0f,
) {
    val isZero: Boolean
        get() = abs(deltaX) < ZERO_TRANSLATION_EPSILON &&
            abs(deltaY) < ZERO_TRANSLATION_EPSILON &&
            abs(deltaZ) < ZERO_TRANSLATION_EPSILON &&
            abs(yawDeg) < ZERO_YAW_EPSILON_DEG

    fun clamped(maxMeters: Float = MAX_TRANSLATION_METERS): AvatarSpatialOffset {
        val limit = maxMeters.coerceAtLeast(0f)
        val rawYaw = if (yawDeg.isFinite()) yawDeg else 0f
        var normalizedYaw = ((rawYaw + 180f) % 360f + 360f) % 360f - 180f
        if (normalizedYaw <= -180f) normalizedYaw += 360f
        return AvatarSpatialOffset(
            deltaX = (if (deltaX.isFinite()) deltaX else 0f).coerceIn(-limit, limit),
            deltaY = (if (deltaY.isFinite()) deltaY else 0f).coerceIn(-limit, limit),
            deltaZ = (if (deltaZ.isFinite()) deltaZ else 0f).coerceIn(-limit, limit),
            yawDeg = normalizedYaw,
        )
    }

    fun translationVec3(): Vec3 = Vec3(deltaX, deltaY, deltaZ)

    /** World-Z yaw rotation quaternion corresponding to [yawDeg]. */
    fun yawQuat(): Quat {
        if (abs(yawDeg) < ZERO_YAW_EPSILON_DEG) return Quat.IDENTITY
        val halfRad = (yawDeg * PI / 360.0).toFloat()
        return Quat(0f, 0f, sin(halfRad), cos(halfRad))
    }

    companion object {
        const val MAX_TRANSLATION_METERS = 5.0f
        const val ZERO_TRANSLATION_EPSILON = 1e-4f
        const val ZERO_YAW_EPSILON_DEG = 0.05f
        val ZERO = AvatarSpatialOffset()
    }
}

/**
 * Multi-avatar local poser state storing per-UUID [AvatarPoseState] overrides,
 * per-UUID [AvatarSpatialOffset] alignments, and the active target avatar UUID.
 */
data class MultiAvatarPoseState(
    val poses: Map<UUID, AvatarPoseState> = emptyMap(),
    val spatialOffsets: Map<UUID, AvatarSpatialOffset> = emptyMap(),
    val activeTargetAvatarId: UUID? = null,
) {
    fun poseFor(avatarId: UUID): AvatarPoseState = poses[avatarId] ?: AvatarPoseState.INACTIVE

    fun spatialOffsetFor(avatarId: UUID): AvatarSpatialOffset = spatialOffsets[avatarId] ?: AvatarSpatialOffset.ZERO

    val stagedAvatarIds: Set<UUID>
        get() {
            if (poses.isEmpty() && spatialOffsets.isEmpty()) return emptySet()
            val out = LinkedHashSet<UUID>(poses.size + spatialOffsets.size)
            for ((id, pose) in poses) {
                if (pose.enabled && pose.activeBoneCount > 0) {
                    val _ = out.add(id)
                }
            }
            for ((id, offset) in spatialOffsets) {
                if (!offset.isZero) {
                    val _ = out.add(id)
                }
            }
            return out
        }

    val stagedAvatarCount: Int
        get() = stagedAvatarIds.size

    /** The self draft can outlive scene-scoped multi-avatar state. Count it exactly once. */
    fun stagedAvatarCountIncludingSelf(selfAvatarId: UUID?, selfPose: AvatarPoseState): Int {
        val selfKey = selfAvatarId ?: AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
        val ids = stagedAvatarIds.map { if (it == AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID) selfKey else it }.toMutableSet()
        if (selfPose.enabled && selfPose.activeBoneCount > 0) {
            val _ = ids.add(selfKey)
        }
        return ids.size
    }

    val hasAnyActiveOverrides: Boolean
        get() = stagedAvatarCount > 0

    fun toQuaternionOverrideMap(): Map<UUID, Map<String, Quat>> {
        if (poses.isEmpty()) return emptyMap()
        val out = HashMap<UUID, Map<String, Quat>>(poses.size)
        for ((id, pose) in poses) {
            val map = AvatarPoser.toQuaternionMap(pose)
            if (map.isNotEmpty()) {
                out[id] = map
            }
        }
        return out
    }

    fun toPositionOverrideMap(): Map<UUID, Map<String, Vec3>> {
        if (poses.isEmpty()) return emptyMap()
        val out = HashMap<UUID, Map<String, Vec3>>(poses.size)
        for ((id, pose) in poses) {
            val map = AvatarPoser.toPositionOffsetMap(pose)
            if (map.isNotEmpty()) {
                out[id] = map
            }
        }
        return out
    }

    fun toSpatialOffsetMap(): Map<UUID, AvatarSpatialOffset> {
        if (spatialOffsets.isEmpty()) return emptyMap()
        val out = HashMap<UUID, AvatarSpatialOffset>(spatialOffsets.size)
        for ((id, offset) in spatialOffsets) {
            val clamped = offset.clamped()
            if (!clamped.isZero) {
                out[id] = clamped
            }
        }
        return out
    }

    companion object {
        val EMPTY = MultiAvatarPoseState()
    }
}

/** Role-based participant slot inside a [GroupPosePreset]. */
@Serializable
data class GroupPoseSlotPreset(
    val slotIndex: Int,
    val roleLabel: String,
    val rotations: Map<String, BoneRotationDeg> = emptyMap(),
    val positions: Map<String, BonePositionOffset> = emptyMap(),
    val spatialOffset: AvatarSpatialOffset = AvatarSpatialOffset.ZERO,
)

/** Reusable role-based multi-avatar scene preset (e.g. couple or trio portrait formation). */
@Serializable
data class GroupPosePreset(
    val id: String,
    val name: String,
    val slots: List<GroupPoseSlotPreset>,
    val builtIn: Boolean = false,
)

/** Pure-Kotlin Black Dragon–inspired Avatar Poser solver, mirroring, and preset serializer. */
object AvatarPoser {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private val mirrorPairs: Map<String, String> = PoseBoneGroup.entries
        .flatMap { it.joints }
        .mapNotNull { j -> j.mirrorBoneName?.let { j.boneName to it } }
        .toMap()

    val BUILT_IN_PRESETS: List<PosePreset> = listOf(
        PosePreset(
            id = "relaxed",
            name = "Relaxed Portrait",
            builtIn = true,
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = 10f, rollDeg = 6f),
                "mTorso" to BoneRotationDeg(pitchDeg = 2f, yawDeg = -8f, rollDeg = 2f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 6f, yawDeg = 4f, rollDeg = 16f),
                "mShoulderRight" to BoneRotationDeg(pitchDeg = 4f, yawDeg = -6f, rollDeg = -18f),
                "mElbowRight" to BoneRotationDeg(pitchDeg = -14f, yawDeg = 0f, rollDeg = -8f),
            ),
        ),
        PosePreset(
            id = "wave",
            name = "Friendly Wave",
            builtIn = true,
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = -5f, yawDeg = -8f, rollDeg = -5f),
                "mShoulderRight" to BoneRotationDeg(pitchDeg = -22f, yawDeg = 18f, rollDeg = 72f),
                "mElbowRight" to BoneRotationDeg(pitchDeg = -15f, yawDeg = 55f, rollDeg = 28f),
                "mWristRight" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = 15f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 4f, yawDeg = 0f, rollDeg = 12f),
            ),
        ),
        PosePreset(
            id = "heroic",
            name = "Heroic Stance",
            builtIn = true,
            rotations = mapOf(
                "mChest" to BoneRotationDeg(pitchDeg = -8f, yawDeg = 6f, rollDeg = 0f),
                "mHead" to BoneRotationDeg(pitchDeg = -6f, yawDeg = -6f, rollDeg = 0f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 8f, yawDeg = -14f, rollDeg = 32f),
                "mElbowLeft" to BoneRotationDeg(pitchDeg = -28f, yawDeg = -42f, rollDeg = -12f),
                "mShoulderRight" to BoneRotationDeg(pitchDeg = 8f, yawDeg = 14f, rollDeg = -32f),
                "mElbowRight" to BoneRotationDeg(pitchDeg = -28f, yawDeg = 42f, rollDeg = 12f),
                "mHipLeft" to BoneRotationDeg(pitchDeg = -6f, yawDeg = 0f, rollDeg = 8f),
                "mHipRight" to BoneRotationDeg(pitchDeg = 6f, yawDeg = 0f, rollDeg = -8f),
            ),
        ),
        PosePreset(
            id = "editorial",
            name = "Editorial Runway",
            builtIn = true,
            rotations = mapOf(
                "mPelvis" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 18f, rollDeg = -6f),
                "mChest" to BoneRotationDeg(pitchDeg = -4f, yawDeg = -14f, rollDeg = 4f),
                "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = -6f, rollDeg = -4f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 12f, yawDeg = -10f, rollDeg = 26f),
                "mElbowLeft" to BoneRotationDeg(pitchDeg = -20f, yawDeg = -55f, rollDeg = -10f),
                "mHipRight" to BoneRotationDeg(pitchDeg = -14f, yawDeg = 6f, rollDeg = -4f),
                "mKneeRight" to BoneRotationDeg(pitchDeg = 18f, yawDeg = 0f, rollDeg = 0f),
            ),
        ),
    )

    fun withBoneRotation(
        state: AvatarPoseState,
        boneName: String,
        rotation: BoneRotationDeg,
    ): AvatarPoseState {
        val clamped = rotation.clamped()
        val next = HashMap(state.rotations)
        if (clamped.isZero) next.remove(boneName) else next[boneName] = clamped
        if (state.mirrorSymmetry) {
            mirrorPairs[boneName]?.let { twin ->
                val mirrored = BoneRotationDeg(
                    pitchDeg = clamped.pitchDeg,
                    yawDeg = -clamped.yawDeg,
                    rollDeg = -clamped.rollDeg,
                )
                if (mirrored.isZero) next.remove(twin) else next[twin] = mirrored
            }
        }
        return state.copy(enabled = true, rotations = next, activePresetName = null)
    }

    fun withBoneRotations(
        state: AvatarPoseState,
        rotations: Map<String, BoneRotationDeg>,
        applyMirror: Boolean = state.mirrorSymmetry,
    ): AvatarPoseState {
        if (rotations.isEmpty()) return state
        val next = HashMap(state.rotations)
        for ((boneName, rotation) in rotations) {
            val clamped = rotation.clamped()
            if (clamped.isZero) {
                val _ = next.remove(boneName)
            } else {
                next[boneName] = clamped
            }
            if (applyMirror) {
                mirrorPairs[boneName]?.let { twin ->
                    if (twin !in rotations) {
                        val mirrored = BoneRotationDeg(
                            pitchDeg = clamped.pitchDeg,
                            yawDeg = -clamped.yawDeg,
                            rollDeg = -clamped.rollDeg,
                        )
                        if (mirrored.isZero) {
                            val _ = next.remove(twin)
                        } else {
                            next[twin] = mirrored
                        }
                    }
                }
            }
        }
        return state.copy(enabled = true, rotations = next, activePresetName = null)
    }

    fun withBonePosition(
        state: AvatarPoseState,
        boneName: String,
        offset: BonePositionOffset,
    ): AvatarPoseState {
        val clamped = offset.clamped()
        val next = HashMap(state.positions)
        if (clamped.isZero) next.remove(boneName) else next[boneName] = clamped
        if (state.mirrorSymmetry) {
            mirrorPairs[boneName]?.let { twin ->
                val mirrored = BonePositionOffset(
                    x = clamped.x,
                    y = -clamped.y,
                    z = clamped.z,
                )
                if (mirrored.isZero) next.remove(twin) else next[twin] = mirrored
            }
        }
        return state.copy(enabled = true, positions = next, activePresetName = null)
    }

    fun resetBone(state: AvatarPoseState, boneName: String): AvatarPoseState {
        val rotCleared = withBoneRotation(state, boneName, BoneRotationDeg.ZERO)
        return withBonePosition(rotCleared, boneName, BonePositionOffset.ZERO)
    }

    fun applyPreset(preset: PosePreset, mirrorSymmetry: Boolean = false): AvatarPoseState = AvatarPoseState(
        enabled = true,
        mirrorSymmetry = mirrorSymmetry,
        rotations = preset.rotations.mapValues { it.value.clamped() },
        positions = preset.positions.mapValues { it.value.clamped() },
        activePresetName = preset.name,
    )

    fun toQuaternionMap(state: AvatarPoseState): Map<String, Quat> {
        if (!state.enabled || state.rotations.isEmpty()) return emptyMap()
        val out = HashMap<String, Quat>(state.rotations.size)
        for ((bone, deg) in state.rotations) {
            if (!deg.isZero) {
                out[bone] = deg.toQuat()
            }
        }
        return out
    }

    fun toPositionOffsetMap(state: AvatarPoseState): Map<String, Vec3> {
        if (!state.enabled || state.positions.isEmpty()) return emptyMap()
        val out = HashMap<String, Vec3>(state.positions.size)
        for ((bone, pos) in state.positions) {
            if (!pos.isZero) {
                out[bone] = pos.clamped().toVec3()
            }
        }
        return out
    }

    /** Fallback key used for local self spatial offsets when agent UUID is not yet bound. */
    val LOCAL_SELF_PLACEHOLDER_ID: UUID = UUID(0L, 0L)

    val BUILT_IN_GROUP_PRESETS: List<GroupPosePreset> = listOf(
        GroupPosePreset(
            id = "couple_portrait",
            name = "Couple Portrait",
            builtIn = true,
            slots = listOf(
                GroupPoseSlotPreset(
                    slotIndex = 0,
                    roleLabel = "Slot 1",
                    rotations = mapOf(
                        "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = 12f, rollDeg = 4f),
                        "mTorso" to BoneRotationDeg(pitchDeg = 0f, yawDeg = -10f, rollDeg = 0f),
                        "mShoulderLeft" to BoneRotationDeg(pitchDeg = 6f, yawDeg = 4f, rollDeg = 16f),
                    ),
                    spatialOffset = AvatarSpatialOffset(deltaX = 0f, deltaY = 0f, deltaZ = 0f, yawDeg = 0f),
                ),
                GroupPoseSlotPreset(
                    slotIndex = 1,
                    roleLabel = "Slot 2",
                    rotations = mapOf(
                        "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = -12f, rollDeg = -4f),
                        "mTorso" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 10f, rollDeg = 0f),
                        "mShoulderRight" to BoneRotationDeg(pitchDeg = 6f, yawDeg = -4f, rollDeg = -16f),
                    ),
                    spatialOffset = AvatarSpatialOffset(deltaX = 0.85f, deltaY = 0f, deltaZ = 0f, yawDeg = 180f),
                ),
            ),
        ),
        GroupPosePreset(
            id = "trio_formation",
            name = "Trio V-Formation",
            builtIn = true,
            slots = listOf(
                GroupPoseSlotPreset(
                    slotIndex = 0,
                    roleLabel = "Slot 1",
                    rotations = mapOf(
                        "mChest" to BoneRotationDeg(pitchDeg = -6f, yawDeg = 0f, rollDeg = 0f),
                        "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = 0f, rollDeg = 0f),
                    ),
                    spatialOffset = AvatarSpatialOffset(deltaX = 0f, deltaY = 0f, deltaZ = 0f, yawDeg = 0f),
                ),
                GroupPoseSlotPreset(
                    slotIndex = 1,
                    roleLabel = "Slot 2",
                    rotations = mapOf(
                        "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = 14f, rollDeg = 4f),
                        "mTorso" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 12f, rollDeg = 0f),
                    ),
                    spatialOffset = AvatarSpatialOffset(deltaX = -0.6f, deltaY = 0.9f, deltaZ = 0f, yawDeg = -18f),
                ),
                GroupPoseSlotPreset(
                    slotIndex = 2,
                    roleLabel = "Slot 3",
                    rotations = mapOf(
                        "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = -14f, rollDeg = -4f),
                        "mTorso" to BoneRotationDeg(pitchDeg = 0f, yawDeg = -12f, rollDeg = 0f),
                    ),
                    spatialOffset = AvatarSpatialOffset(deltaX = -0.6f, deltaY = -0.9f, deltaZ = 0f, yawDeg = 18f),
                ),
            ),
        ),
    )

    fun computeFaceTargetYawDeg(
        sourcePos: Vec3,
        sourceBaseRot: Quat,
        targetPos: Vec3,
    ): Float {
        val dx = targetPos.x - sourcePos.x
        val dy = targetPos.y - sourcePos.y
        if (dx * dx + dy * dy < 1e-6f) return 0f
        val desiredYawRad = atan2(dy.toDouble(), dx.toDouble())
        val forward = sourceBaseRot.rotate(Vec3(1f, 0f, 0f))
        val currentYawRad = atan2(forward.y.toDouble(), forward.x.toDouble())
        var deltaDeg = ((desiredYawRad - currentYawRad) * 180.0 / PI).toFloat()
        deltaDeg = ((deltaDeg + 180f) % 360f + 360f) % 360f - 180f
        if (deltaDeg <= -180f) deltaDeg += 360f
        return deltaDeg
    }

    fun computeMatchHeightDeltaZ(
        sourcePos: Vec3,
        targetPos: Vec3,
        maxMeters: Float = AvatarSpatialOffset.MAX_TRANSLATION_METERS,
    ): Float {
        val diff = targetPos.z - sourcePos.z
        val safeDiff = if (diff.isFinite()) diff else 0f
        val limit = maxMeters.coerceAtLeast(0f)
        return safeDiff.coerceIn(-limit, limit)
    }

    fun serializePresets(presets: List<PosePreset>): String = runCatching { json.encodeToString(presets.filter { !it.builtIn }) }.getOrDefault("[]")

    fun parsePresets(raw: String): List<PosePreset> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PosePreset>>(raw) }.getOrDefault(emptyList())
    }

    fun serializeGroupPresets(presets: List<GroupPosePreset>): String = runCatching { json.encodeToString(presets.filter { !it.builtIn }) }.getOrDefault("[]")

    fun parseGroupPresets(raw: String): List<GroupPosePreset> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<GroupPosePreset>>(raw) }.getOrDefault(emptyList())
    }
}
