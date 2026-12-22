package app.linkpoint.core.scene

/**
 * Configuration for compiling a static [AvatarPoseState] or multi-keyframe [AvatarPoseTimelineState]
 * into a Second Life binary `.anim` v1.0 asset (`LLKeyframeMotion`).
 */
data class PoseAnimExportOptions(
    val priority: Int = 4,
    val loop: Boolean = true,
    val durationSec: Float = DEFAULT_STATIC_DURATION_SEC,
    val easeInSec: Float = 0.3f,
    val easeOutSec: Float = 0.3f,
    val handPose: Int = AvatarExpressionPoses.HAND_POSE_RELAXED,
    val emoteName: String = "",
    val loopInSec: Float? = null,
    val loopOutSec: Float? = null,
    val seamlessLoopBlend: Boolean = false,
    val loopBlendWindowSec: Float = AvatarPoseTimelineState.DEFAULT_LOOP_BLEND_WINDOW_SEC,
    val decimationAngleThresholdDeg: Float = DEFAULT_TRACK_DECIMATION_ANGLE_DEG,
    val decimationPosThresholdMeters: Float = DEFAULT_TRACK_DECIMATION_POS_METERS,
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
        require(loopInSec == null || (loopInSec.isFinite() && loopInSec >= 0f)) {
            "Loop-in point must be finite and non-negative (was $loopInSec)"
        }
        require(loopOutSec == null || (loopOutSec.isFinite() && loopOutSec >= 0f)) {
            "Loop-out point must be finite and non-negative (was $loopOutSec)"
        }
        require(loopBlendWindowSec.isFinite() && loopBlendWindowSec >= 0f) {
            "Loop blend window must be finite and non-negative (was $loopBlendWindowSec)"
        }
        require(decimationAngleThresholdDeg.isFinite() && decimationAngleThresholdDeg >= 0f) {
            "Decimation angle threshold must be finite and non-negative (was $decimationAngleThresholdDeg)"
        }
        require(decimationPosThresholdMeters.isFinite() && decimationPosThresholdMeters >= 0f) {
            "Decimation position threshold must be finite and non-negative (was $decimationPosThresholdMeters)"
        }
    }

    companion object {
        const val MIN_STATIC_DURATION_SEC = 0.1f
        const val DEFAULT_STATIC_DURATION_SEC = 2.0f
        const val DEFAULT_TRACK_DECIMATION_ANGLE_DEG = 0.5f
        const val DEFAULT_TRACK_DECIMATION_POS_METERS = 0.0005f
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
     * Build a static [KeyframeAnim] from all non-zero bone rotations and position offsets in [state].
     *
     * @throws IllegalArgumentException if [state] contains no non-zero bone rotations or position
     * offsets, a non-finite rotation or position offset, or a rotation/position for a name that is
     * not an animatable skeleton joint (unknown names and attachment points would upload as tracks
     * the grid cannot play).
     */
    fun toKeyframeAnim(
        state: AvatarPoseState,
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): KeyframeAnim {
        val nonFiniteRotations = state.rotations.entries
            .filter { (_, rot) -> !rot.pitchDeg.isFinite() || !rot.yawDeg.isFinite() || !rot.rollDeg.isFinite() }
            .map { it.key }
        require(nonFiniteRotations.isEmpty()) {
            "Cannot compile animation: non-finite rotation for ${nonFiniteRotations.joinToString()}"
        }
        val nonFinitePositions = state.positions.entries
            .filter { (_, pos) -> !pos.x.isFinite() || !pos.y.isFinite() || !pos.z.isFinite() }
            .map { it.key }
        require(nonFinitePositions.isEmpty()) {
            "Cannot compile animation: non-finite position offset for ${nonFinitePositions.joinToString()}"
        }

        val activeRots = state.rotations.entries
            .mapNotNull { (bone, rot) -> rot.clamped().takeIf { !it.isZero }?.let { bone to it } }
            .toMap()
        val activePos = state.positions.entries
            .mapNotNull { (bone, pos) -> pos.clamped().takeIf { !it.isZero }?.let { bone to it } }
            .toMap()
        val activeBones = (activeRots.keys + activePos.keys)
            .sortedWith(
                compareBy<String> { AvatarRig.JOINT_INDEX[it] ?: Int.MAX_VALUE }
                    .thenBy { it },
            )
        require(activeBones.isNotEmpty()) {
            "Cannot compile animation: at least one posed bone rotation or position offset is required."
        }

        val unanimatable = activeBones
            .filter { it !in AvatarRig.JOINT_INDEX || !it.startsWith("m") }
        require(unanimatable.isEmpty()) {
            "Cannot compile animation: not animatable skeleton joints: ${unanimatable.joinToString()}"
        }

        val duration = options.durationSec
        val tracks = activeBones.map { boneName ->
            val rotKeys = activeRots[boneName]?.let { rotDeg ->
                val q = canonicalizeQuat(rotDeg.toQuat())
                listOf(
                    KeyframeAnim.RotKey(time = 0f, rotation = q),
                    KeyframeAnim.RotKey(time = duration, rotation = q),
                )
            } ?: emptyList()
            val posKeys = activePos[boneName]?.let { posOff ->
                val v = posOff.toVec3()
                listOf(
                    KeyframeAnim.PosKey(time = 0f, position = v),
                    KeyframeAnim.PosKey(time = duration, position = v),
                )
            } ?: emptyList()
            KeyframeAnim.JointTrack(
                name = boneName,
                priority = options.priority,
                rotations = rotKeys,
                positions = posKeys,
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
     * Build a multi-keyframe [KeyframeAnim] from an [AvatarPoseTimelineState], supporting custom
     * `loopInPoint`/`loopOutPoint`, optional seamless loop closure, and per-joint RDP decimation.
     *
     * When [timeline] contains 0 or 1 keyframes, delegates directly to single-pose [toKeyframeAnim]
     * so single-pose export behavior remains identical.
     */
    fun toKeyframeAnim(
        timeline: AvatarPoseTimelineState,
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): KeyframeAnim {
        val normalized = timeline.normalized()
        if (normalized.keyframes.size <= 1) {
            return toKeyframeAnim(
                state = normalized.keyframes.firstOrNull()?.pose ?: AvatarPoseState.INACTIVE,
                options = options,
            )
        }

        // Validate every keyframe's rotations and positions strictly before compiling.
        val activeRotBones = HashSet<String>()
        val activePosBones = HashSet<String>()
        for (kf in normalized.keyframes) {
            val nonFiniteRots = kf.pose.rotations.entries
                .filter { (_, rot) -> !rot.pitchDeg.isFinite() || !rot.yawDeg.isFinite() || !rot.rollDeg.isFinite() }
                .map { it.key }
            require(nonFiniteRots.isEmpty()) {
                "Cannot compile animation: non-finite rotation for ${nonFiniteRots.joinToString()}"
            }
            val nonFinitePos = kf.pose.positions.entries
                .filter { (_, pos) -> !pos.x.isFinite() || !pos.y.isFinite() || !pos.z.isFinite() }
                .map { it.key }
            require(nonFinitePos.isEmpty()) {
                "Cannot compile animation: non-finite position offset for ${nonFinitePos.joinToString()}"
            }
            for ((bone, rot) in kf.pose.rotations) {
                if (!rot.clamped().isZero) {
                    val _ = activeRotBones.add(bone)
                }
            }
            for ((bone, pos) in kf.pose.positions) {
                if (!pos.clamped().isZero) {
                    val _ = activePosBones.add(bone)
                }
            }
        }

        val activeBones = (activeRotBones + activePosBones)
            .sortedWith(
                compareBy<String> { AvatarRig.JOINT_INDEX[it] ?: Int.MAX_VALUE }
                    .thenBy { it },
            )
        require(activeBones.isNotEmpty()) {
            "Cannot compile animation: at least one posed bone rotation or position offset is required."
        }

        val unanimatable = activeBones
            .filter { it !in AvatarRig.JOINT_INDEX || !it.startsWith("m") }
        require(unanimatable.isEmpty()) {
            "Cannot compile animation: not animatable skeleton joints: ${unanimatable.joinToString()}"
        }

        val rawKeys = normalized.keyframes
        val startOffset = rawKeys.first().timeSec
        val rebasedKeys = if (startOffset > 1e-4f) {
            rawKeys.map { it.copy(timeSec = (it.timeSec - startOffset).coerceAtLeast(0f)) }
        } else {
            rawKeys
        }
        val duration = rebasedKeys.last().timeSec.coerceIn(
            PoseAnimExportOptions.MIN_STATIC_DURATION_SEC,
            BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC,
        )
        require(duration <= BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
            "Animation duration exceeds Second Life's ${BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC}s limit"
        }

        val loopIn = ((options.loopInSec ?: (normalized.loopInSec - startOffset).coerceAtLeast(0f)))
            .coerceIn(0f, duration)
        val defaultLoopOut = if (normalized.loopOutSec > normalized.loopInSec) {
            (normalized.loopOutSec - startOffset).coerceIn(loopIn, duration)
        } else {
            duration
        }
        val loopOut = (options.loopOutSec ?: defaultLoopOut).coerceIn(loopIn, duration)

        val effectiveBlend = options.loop && (options.seamlessLoopBlend || normalized.seamlessLoopBlend) && (loopOut - loopIn) > 1e-4f
        val finalKeys = if (effectiveBlend) {
            MocapClipProcessor.applySeamlessLoopBlend(
                keyframes = rebasedKeys,
                loopInSec = loopIn,
                loopOutSec = loopOut,
                blendWindowSec = options.loopBlendWindowSec,
            )
        } else {
            rebasedKeys
        }

        val tracks = activeBones.mapNotNull { boneName ->
            val rotKeys = if (boneName in activeRotBones) {
                val rawRotKeys = finalKeys.map { kf ->
                    val q = canonicalizeQuat(kf.pose.rotations[boneName]?.clamped()?.toQuat() ?: Quat.IDENTITY)
                    KeyframeAnim.RotKey(
                        time = kf.timeSec.coerceIn(0f, duration),
                        rotation = q,
                    )
                }
                val decimated = MocapClipProcessor.decimateRotationTrack(
                    keys = rawRotKeys,
                    maxAngleErrorDeg = options.decimationAngleThresholdDeg,
                )
                ensureEndpointRotKeys(decimated, duration)
            } else {
                emptyList()
            }

            val posKeys = if (boneName in activePosBones) {
                val rawPosKeys = finalKeys.map { kf ->
                    val v = kf.pose.positions[boneName]?.clamped()?.toVec3() ?: Vec3.ZERO
                    KeyframeAnim.PosKey(
                        time = kf.timeSec.coerceIn(0f, duration),
                        position = v,
                    )
                }
                val decimated = MocapClipProcessor.decimatePositionTrack(
                    keys = rawPosKeys,
                    maxPosErrorMeters = options.decimationPosThresholdMeters,
                )
                ensureEndpointPosKeys(decimated, duration)
            } else {
                emptyList()
            }

            if (rotKeys.isEmpty() && posKeys.isEmpty()) {
                null
            } else {
                KeyframeAnim.JointTrack(
                    name = boneName,
                    priority = options.priority,
                    rotations = rotKeys,
                    positions = posKeys,
                )
            }
        }

        require(tracks.isNotEmpty()) {
            "Cannot compile animation: no animated joint tracks produced."
        }

        return KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = options.priority,
            duration = duration,
            emoteName = options.emoteName,
            loopInPoint = loopIn,
            loopOutPoint = loopOut,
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
    ): CompiledPoseAnim = encodeAndValidate(toKeyframeAnim(state, options))

    /**
     * Compile a multi-keyframe [timeline] into validated Second Life binary `.anim` v1.0 bytes
     * ready for grid upload (`NewFileAgentInventory`) or local `.anim` file export.
     */
    fun compileTimeline(
        timeline: AvatarPoseTimelineState,
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): CompiledPoseAnim = encodeAndValidate(toKeyframeAnim(timeline, options))

    private fun encodeAndValidate(anim: KeyframeAnim): CompiledPoseAnim {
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

    private fun ensureEndpointRotKeys(
        keys: List<KeyframeAnim.RotKey>,
        duration: Float,
    ): List<KeyframeAnim.RotKey> {
        if (keys.isEmpty()) return emptyList()
        if (keys.size == 1) {
            val only = keys.first()
            return listOf(
                KeyframeAnim.RotKey(time = 0f, rotation = only.rotation),
                KeyframeAnim.RotKey(time = duration, rotation = only.rotation),
            )
        }
        val out = ArrayList<KeyframeAnim.RotKey>(keys.size + 1)
        if (keys.first().time > 1e-4f) {
            out += KeyframeAnim.RotKey(time = 0f, rotation = keys.first().rotation)
        }
        out += keys
        if (duration - out.last().time > 1e-4f) {
            out += KeyframeAnim.RotKey(time = duration, rotation = out.last().rotation)
        }
        return out
    }

    private fun ensureEndpointPosKeys(
        keys: List<KeyframeAnim.PosKey>,
        duration: Float,
    ): List<KeyframeAnim.PosKey> {
        if (keys.isEmpty()) return emptyList()
        if (keys.size == 1) {
            val only = keys.first()
            return listOf(
                KeyframeAnim.PosKey(time = 0f, position = only.position),
                KeyframeAnim.PosKey(time = duration, position = only.position),
            )
        }
        val out = ArrayList<KeyframeAnim.PosKey>(keys.size + 1)
        if (keys.first().time > 1e-4f) {
            out += KeyframeAnim.PosKey(time = 0f, position = keys.first().position)
        }
        out += keys
        if (duration - out.last().time > 1e-4f) {
            out += KeyframeAnim.PosKey(time = duration, position = out.last().position)
        }
        return out
    }

    private fun canonicalizeQuat(q: Quat): Quat {
        val n = q.normalized()
        return if (n.w < 0f) Quat(-n.x, -n.y, -n.z, -n.w) else n
    }
}
