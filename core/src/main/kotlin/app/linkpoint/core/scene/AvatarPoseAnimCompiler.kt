package app.linkpoint.core.scene

/**
 * Configuration for compiling a static [AvatarPoseState] into a Second Life binary `.anim` v1.0
 * asset (`LLKeyframeMotion`).
 */
data class PoseAnimExportOptions(
    val priority: Int = 4,
    val loop: Boolean = true,
    val durationSec: Float = DEFAULT_STATIC_DURATION_SEC,
    val easeInSec: Float = 0.3f,
    val easeOutSec: Float = 0.3f,
    val handPose: Int = AvatarExpressionPoses.HAND_POSE_RELAXED,
    val emoteName: String = "",
) {
    init {
        require(priority in 0..6) { "Animation priority must be in 0..6 (was $priority)" }
        require(durationSec.isFinite() && durationSec >= MIN_STATIC_DURATION_SEC) {
            "Animation duration must be at least ${MIN_STATIC_DURATION_SEC}s (was $durationSec)"
        }
        require(durationSec <= BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
            "Animation duration exceeds Second Life's ${BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC}s limit"
        }
        require(easeInSec.isFinite() && easeInSec >= 0f) { "Ease-in duration must be non-negative (was $easeInSec)" }
        require(easeOutSec.isFinite() && easeOutSec >= 0f) { "Ease-out duration must be non-negative (was $easeOutSec)" }
        require(handPose in 0 until AvatarExpressionPoses.NUM_HAND_POSES) {
            "Hand pose ID must be in 0..${AvatarExpressionPoses.NUM_HAND_POSES - 1} (was $handPose)"
        }
        require('\u0000' !in emoteName) { "Emote name must not contain NUL characters" }
    }

    companion object {
        const val MIN_STATIC_DURATION_SEC = 0.1f
        const val DEFAULT_STATIC_DURATION_SEC = 2.0f
    }
}

/**
 * Result of compiling an [AvatarPoseState] into a validated Second Life `.anim` v1.0 binary asset.
 */
data class CompiledPoseAnim(
    val animBytes: ByteArray,
    val keyframeAnim: KeyframeAnim,
    val jointCount: Int,
    val priority: Int,
    val loop: Boolean,
    val durationSec: Float,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CompiledPoseAnim) return false
        return animBytes.contentEquals(other.animBytes) &&
            keyframeAnim == other.keyframeAnim &&
            jointCount == other.jointCount &&
            priority == other.priority &&
            loop == other.loop &&
            durationSec == other.durationSec
    }

    override fun hashCode(): Int {
        var result = animBytes.contentHashCode()
        result = 31 * result + keyframeAnim.hashCode()
        result = 31 * result + jointCount
        result = 31 * result + priority
        result = 31 * result + loop.hashCode()
        result = 31 * result + durationSec.hashCode()
        return result
    }
}

/**
 * Pure-Kotlin compiler that converts [AvatarPoseState] joint rotations into a static [KeyframeAnim],
 * serializes Second Life `.anim` v1.0 bytes via [BvhToAnimEncoder.encodeKeyframeAnim], and validates
 * the output through [BvhToAnimCompiler.prepareForUpload] and [AnimDecoder.decode].
 */
object AvatarPoseAnimCompiler {

    /**
     * Build a static [KeyframeAnim] from all non-zero bone rotations in [state].
     *
     * @throws IllegalArgumentException if [state] contains no non-zero bone rotations, a
     * non-finite rotation, or a rotation for a name that is not an animatable skeleton joint
     * (unknown names and attachment points would upload as tracks the grid cannot play).
     */
    fun toKeyframeAnim(
        state: AvatarPoseState,
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): KeyframeAnim {
        val activeEntries = state.rotations.entries
            .map { (bone, rot) -> bone to rot.clamped() }
            .filter { (_, rot) -> !rot.isZero }
            .sortedWith(
                compareBy<Pair<String, BoneRotationDeg>> { AvatarRig.JOINT_INDEX[it.first] ?: Int.MAX_VALUE }
                    .thenBy { it.first },
            )
        require(activeEntries.isNotEmpty()) {
            "Cannot compile animation: at least one posed bone rotation is required."
        }

        val nonFinite = state.rotations.entries
            .filter { (_, rot) -> !rot.pitchDeg.isFinite() || !rot.yawDeg.isFinite() || !rot.rollDeg.isFinite() }
            .map { it.key }
        require(nonFinite.isEmpty()) {
            "Cannot compile animation: non-finite rotation for ${nonFinite.joinToString()}"
        }
        val unanimatable = activeEntries
            .map { it.first }
            .filter { it !in AvatarRig.JOINT_INDEX || !it.startsWith("m") }
        require(unanimatable.isEmpty()) {
            "Cannot compile animation: not animatable skeleton joints: ${unanimatable.joinToString()}"
        }

        val duration = options.durationSec
        val tracks = activeEntries.map { (boneName, rotDeg) ->
            val q = canonicalizeQuat(rotDeg.toQuat())
            KeyframeAnim.JointTrack(
                name = boneName,
                priority = options.priority,
                rotations = listOf(
                    KeyframeAnim.RotKey(time = 0f, rotation = q),
                    KeyframeAnim.RotKey(time = duration, rotation = q),
                ),
                positions = emptyList(),
            )
        }

        return KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = options.priority,
            duration = duration,
            emoteName = options.emoteName,
            loopInPoint = 0f,
            loopOutPoint = duration,
            loop = options.loop,
            easeInDuration = options.easeInSec.coerceIn(0f, duration),
            easeOutDuration = options.easeOutSec.coerceIn(0f, duration),
            handPose = options.handPose,
            joints = tracks,
        )
    }

    /**
     * Compile [state] into validated Second Life binary `.anim` v1.0 bytes ready for grid upload
     * (`NewFileAgentInventory`) or local `.anim` file export.
     */
    fun compile(
        state: AvatarPoseState,
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): CompiledPoseAnim {
        val anim = toKeyframeAnim(state, options)
        val rawBytes = BvhToAnimEncoder.encodeKeyframeAnim(anim)
        val preparedBytes = BvhToAnimCompiler.prepareForUpload(rawBytes)
        val decoded = AnimDecoder.decode(preparedBytes)
        return CompiledPoseAnim(
            animBytes = preparedBytes,
            keyframeAnim = decoded,
            jointCount = decoded.joints.size,
            priority = decoded.basePriority,
            loop = decoded.loop,
            durationSec = decoded.duration,
        )
    }

    private fun canonicalizeQuat(q: Quat): Quat {
        val n = q.normalized()
        return if (n.w < 0f) Quat(-n.x, -n.y, -n.z, -n.w) else n
    }
}
