package app.linkpoint.core.scene

import java.util.UUID

/**
 * A single timestamped pose keyframe on the Avatar Poser Studio timeline.
 */
data class PoseTimelineKeyframe(
    val id: String = UUID.randomUUID().toString().take(8),
    val timeSec: Float,
    val pose: AvatarPoseState,
    val label: String? = null,
) {
    init {
        require(timeSec.isFinite() && timeSec >= 0f) {
            "Keyframe timeSec must be finite and non-negative (was $timeSec)"
        }
        require(timeSec <= BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
            "Keyframe timeSec ($timeSec) exceeds Second Life's ${BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC}s limit"
        }
    }
}

/**
 * Immutable multi-keyframe timeline state for Avatar Poser Studio.
 *
 * Stores ordered timestamped [AvatarPoseState] keyframes, active playhead time, playback state,
 * loop bounds (`loopInSec`..`loopOutSec`), and seamless loop closure configuration.
 */
data class AvatarPoseTimelineState(
    val keyframes: List<PoseTimelineKeyframe> = emptyList(),
    val playheadSec: Float = 0f,
    val selectedKeyframeId: String? = null,
    val isPlaying: Boolean = false,
    val loopEnabled: Boolean = true,
    val loopInSec: Float = 0f,
    val loopOutSec: Float = 0f,
    val seamlessLoopBlend: Boolean = false,
    val loopBlendWindowSec: Float = DEFAULT_LOOP_BLEND_WINDOW_SEC,
) {
    /** True when at least two keyframes exist and the timeline represents a multi-frame animation. */
    val hasMultiKeyframeTrack: Boolean
        get() = keyframes.size >= 2

    /** Total duration of the timeline in seconds, clamped to Second Life's 60-second limit. */
    val durationSec: Float
        get() = (keyframes.lastOrNull()?.timeSec ?: 0f)
            .coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)

    /** Selected keyframe, if [selectedKeyframeId] matches an entry in [keyframes]. */
    val selectedKeyframe: PoseTimelineKeyframe?
        get() = selectedKeyframeId?.let { id -> keyframes.firstOrNull { it.id == id } }

    /** Number of distinct bones with non-zero rotation or position offsets across all keyframes. */
    val activeBoneCount: Int
        get() {
            if (keyframes.isEmpty()) return 0
            val active = HashSet<String>()
            for (kf in keyframes) {
                for ((bone, rot) in kf.pose.rotations) {
                    if (!rot.isZero) {
                        val _ = active.add(bone)
                    }
                }
                for ((bone, pos) in kf.pose.positions) {
                    if (!pos.isZero) {
                        val _ = active.add(bone)
                    }
                }
            }
            return active.size
        }

    /** True when at least one keyframe has an active bone rotation or position offset. */
    val hasAnyActiveBones: Boolean
        get() = keyframes.any { it.pose.activeBoneCount > 0 }

    /** Returns a normalized copy with keyframes sorted by timestamp and bounds clamped to `[0, 60]`. */
    fun normalized(): AvatarPoseTimelineState {
        val sorted = keyframes
            .map { kf ->
                val clampedTime = kf.timeSec.coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
                if (clampedTime == kf.timeSec) kf else kf.copy(timeSec = clampedTime)
            }
            .sortedBy { it.timeSec }
        val dur = (sorted.lastOrNull()?.timeSec ?: 0f)
            .coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
        val clampedPlayhead = playheadSec.takeIf { it.isFinite() }?.coerceIn(0f, dur) ?: 0f
        val clampedLoopIn = loopInSec.takeIf { it.isFinite() }?.coerceIn(0f, dur) ?: 0f
        val rawLoopOut = loopOutSec.takeIf { it.isFinite() } ?: dur
        val clampedLoopOut = if (dur <= 0f) {
            0f
        } else if (rawLoopOut <= clampedLoopIn && sorted.size >= 2) {
            dur
        } else {
            rawLoopOut.coerceIn(clampedLoopIn, dur)
        }
        val validSelection = selectedKeyframeId?.takeIf { id -> sorted.any { it.id == id } }
        val validPlaying = isPlaying && sorted.size >= 2 && dur > 0f
        val clampedBlendWindow = loopBlendWindowSec
            .takeIf { it.isFinite() }
            ?.coerceIn(MIN_LOOP_BLEND_WINDOW_SEC, MAX_LOOP_BLEND_WINDOW_SEC)
            ?: DEFAULT_LOOP_BLEND_WINDOW_SEC

        return copy(
            keyframes = sorted,
            playheadSec = clampedPlayhead,
            selectedKeyframeId = validSelection,
            isPlaying = validPlaying,
            loopInSec = clampedLoopIn,
            loopOutSec = clampedLoopOut,
            loopBlendWindowSec = clampedBlendWindow,
        )
    }

    companion object {
        const val DEFAULT_KEYFRAME_STEP_SEC = 0.5f
        const val DEFAULT_LOOP_BLEND_WINDOW_SEC = 0.25f
        const val MIN_LOOP_BLEND_WINDOW_SEC = 0.05f
        const val MAX_LOOP_BLEND_WINDOW_SEC = 2.0f
        val EMPTY = AvatarPoseTimelineState()
    }
}

/**
 * Pure-Kotlin evaluator for sampling and stepping an [AvatarPoseTimelineState] using shortest-arc
 * quaternion SLERP for joint rotations and linear interpolation for joint position offsets.
 */
object AvatarPoseTimelineEvaluator {

    /** Convert a unit [Quat] back to [BoneRotationDeg] matching [BoneRotationDeg.toQuat] ZYX order. */
    fun quatToBoneRotationDeg(q: Quat): BoneRotationDeg {
        val euler = q.normalized().toEulerDegrees()
        return BoneRotationDeg(
            pitchDeg = euler.y,
            yawDeg = euler.z,
            rollDeg = euler.x,
        ).clamped()
    }

    /**
     * Evaluate the interpolated [AvatarPoseState] at [timeSec] on [timeline].
     *
     * Uses quaternion SLERP for all animated bone rotations and linear interpolation for bone
     * position offsets. When [AvatarPoseTimelineState.seamlessLoopBlend] and
     * [AvatarPoseTimelineState.loopEnabled] are active, applies smooth loop-tail cross-fading so
     * live preview matches compiled `.anim` loop closure.
     */
    fun samplePoseAt(
        timeline: AvatarPoseTimelineState,
        timeSec: Float,
        mirrorSymmetry: Boolean = false,
        enabled: Boolean = true,
    ): AvatarPoseState {
        val keys = timeline.keyframes
        if (keys.isEmpty()) return AvatarPoseState.INACTIVE
        val effectiveKeys = if (timeline.loopEnabled && timeline.seamlessLoopBlend && keys.size >= 2) {
            MocapClipProcessor.applySeamlessLoopBlend(
                keyframes = keys,
                loopInSec = timeline.loopInSec,
                loopOutSec = timeline.loopOutSec.takeIf { it > timeline.loopInSec } ?: timeline.durationSec,
                blendWindowSec = timeline.loopBlendWindowSec,
            )
        } else {
            keys
        }
        return sampleKeyframesAt(
            keyframes = effectiveKeys,
            timeSec = timeSec,
            mirrorSymmetry = mirrorSymmetry,
            enabled = enabled,
        )
    }

    /**
     * Interpolate directly across an ordered list of [PoseTimelineKeyframe]s at [timeSec] using
     * shortest-arc quaternion SLERP and linear position interpolation.
     */
    fun sampleKeyframesAt(
        keyframes: List<PoseTimelineKeyframe>,
        timeSec: Float,
        mirrorSymmetry: Boolean = false,
        enabled: Boolean = true,
    ): AvatarPoseState {
        if (keyframes.isEmpty()) return AvatarPoseState.INACTIVE
        if (keyframes.size == 1 || timeSec <= keyframes.first().timeSec) {
            val first = keyframes.first().pose
            return first.copy(enabled = enabled, mirrorSymmetry = mirrorSymmetry)
        }
        val last = keyframes.last()
        if (timeSec >= last.timeSec) {
            return last.pose.copy(enabled = enabled, mirrorSymmetry = mirrorSymmetry)
        }

        var lo = 0
        var hi = keyframes.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (keyframes[mid].timeSec <= timeSec) lo = mid else hi = mid
        }
        val a = keyframes[lo]
        val b = keyframes[hi]
        val span = b.timeSec - a.timeSec
        if (span <= 1e-6f) {
            return b.pose.copy(enabled = enabled, mirrorSymmetry = mirrorSymmetry)
        }
        val alpha = ((timeSec - a.timeSec) / span).coerceIn(0f, 1f)
        return blendPoses(
            a = a.pose,
            b = b.pose,
            alpha = alpha,
            mirrorSymmetry = mirrorSymmetry,
            enabled = enabled,
        )
    }

    /**
     * Blend two [AvatarPoseState] snapshots at weight [alpha] (`0f` = [a], `1f` = [b]) using
     * quaternion SLERP for joint rotations and linear interpolation for position offsets.
     */
    fun blendPoses(
        a: AvatarPoseState,
        b: AvatarPoseState,
        alpha: Float,
        mirrorSymmetry: Boolean = a.mirrorSymmetry,
        enabled: Boolean = true,
    ): AvatarPoseState {
        val w = alpha.coerceIn(0f, 1f)
        if (w <= 1e-6f) return a.copy(enabled = enabled, mirrorSymmetry = mirrorSymmetry)
        if (w >= 1f - 1e-6f) return b.copy(enabled = enabled, mirrorSymmetry = mirrorSymmetry)

        val rotBones = HashSet<String>(a.rotations.size + b.rotations.size)
        val _ = rotBones.addAll(a.rotations.keys)
        val _ = rotBones.addAll(b.rotations.keys)
        val outRotations = HashMap<String, BoneRotationDeg>(rotBones.size)
        for (bone in rotBones) {
            val qa = a.rotations[bone]?.toQuat() ?: Quat.IDENTITY
            val qb = b.rotations[bone]?.toQuat() ?: Quat.IDENTITY
            val qInterp = KeyframeAnim.slerpQuat(qa, qb, w)
            val deg = quatToBoneRotationDeg(qInterp)
            if (!deg.isZero) {
                outRotations[bone] = deg
            }
        }

        val posBones = HashSet<String>(a.positions.size + b.positions.size)
        val _ = posBones.addAll(a.positions.keys)
        val _ = posBones.addAll(b.positions.keys)
        val outPositions = HashMap<String, BonePositionOffset>(posBones.size)
        for (bone in posBones) {
            val pa = a.positions[bone] ?: BonePositionOffset.ZERO
            val pb = b.positions[bone] ?: BonePositionOffset.ZERO
            val lerped = BonePositionOffset(
                x = pa.x + (pb.x - pa.x) * w,
                y = pa.y + (pb.y - pa.y) * w,
                z = pa.z + (pb.z - pa.z) * w,
            ).clamped()
            if (!lerped.isZero) {
                outPositions[bone] = lerped
            }
        }

        return AvatarPoseState(
            enabled = enabled,
            mirrorSymmetry = mirrorSymmetry,
            rotations = outRotations,
            positions = outPositions,
            activePresetName = null,
        )
    }

    /**
     * Advance [AvatarPoseTimelineState.playheadSec] by [deltaSec], respecting loop bounds when
     * looping is enabled or stopping at [AvatarPoseTimelineState.durationSec] when one-shot.
     */
    fun advancePlayhead(
        timeline: AvatarPoseTimelineState,
        deltaSec: Float,
    ): Pair<Float, Boolean> {
        val dur = timeline.durationSec
        if (!timeline.hasMultiKeyframeTrack || dur <= 1e-5f || !deltaSec.isFinite() || deltaSec <= 0f) {
            return timeline.playheadSec.coerceIn(0f, dur) to timeline.isPlaying
        }
        val next = timeline.playheadSec + deltaSec
        if (!timeline.loopEnabled) {
            return if (next >= dur) {
                dur to false
            } else {
                next.coerceIn(0f, dur) to true
            }
        }
        val inPt = timeline.loopInSec.coerceIn(0f, dur)
        val outPt = timeline.loopOutSec.takeIf { it > inPt }?.coerceIn(inPt, dur) ?: dur
        val loopSpan = outPt - inPt
        if (loopSpan <= 1e-5f) {
            return inPt to true
        }
        val wrapped = if (next < outPt) {
            next
        } else {
            inPt + ((next - inPt) % loopSpan)
        }
        return wrapped.coerceIn(0f, dur) to true
    }
}
