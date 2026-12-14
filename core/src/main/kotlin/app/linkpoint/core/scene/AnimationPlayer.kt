package app.linkpoint.core.scene

import java.util.UUID

/**
 * Blended per-joint local overrides produced by [AnimationPlayer] from all concurrently
 * playing `.anim` assets for one avatar or animesh object.
 */
data class BlendedPose(
    /** Per-joint local rotation overrides (combined by priority and ease weights). */
    val rotations: Map<String, Quat> = emptyMap(),
    /** Per-joint local position offset overrides in meters (avatar-root rest scale). */
    val positions: Map<String, Vec3> = emptyMap(),
    /** True when at least one real `.anim` track contributed to this pose. */
    val hasActiveKeyframeTracks: Boolean = false,
    /**
     * Live `.anim` joint constraints with the animation-sample time each
     * applies at, for [AnimConstraints] to solve after forward kinematics in
     * [AvatarRig.computePose]. Empty when no live animation carries one.
     */
    val constraints: List<AnimConstraints.ConstraintApplication> = emptyList(),
)

/**
 * Multi-track priority and ease-in / ease-out animation player for a single avatar or Animesh.
 *
 * Mirrors Second Life's `LLMotionController` blending rules:
 * - Newly activated animations ramp smoothly from weight 0 → 1 over `easeInDuration`.
 * - Stopped animations remain active while ramping 1 → 0 over `easeOutDuration`, then expire.
 * - For each joint, higher-priority tracks dominate; equal-priority tracks blend smoothly
 *   according to their ease weights, and partial ease (< 1) cross-fades onto lower-priority
 *   tracks or the underlying procedural locomotion pose.
 */
class AnimationPlayer {
    internal class ActiveTrack(
        val id: UUID,
        var sequenceId: Int,
        var startTimeSec: Float? = null,
        var assetResolved: Boolean = false,
        var stopTimeSec: Float? = null,
    )

    private val tracks = LinkedHashMap<UUID, ActiveTrack>()
    private var nextSyntheticSeq = 0

    /** Sync the player's track set against the simulator's currently active animation UUID list. */
    fun syncActive(activeIds: List<UUID>, nowSec: Float) {
        val pairs = ArrayList<Pair<UUID, Int>>(activeIds.size)
        for (id in activeIds) {
            val existing = tracks[id]
            val seq = existing?.sequenceId ?: ++nextSyntheticSeq
            pairs += id to seq
        }
        syncActiveSequenced(pairs, nowSec)
    }

    /**
     * Sync the player's track set against `(UUID, AnimSequenceID)` pairs from `AvatarAnimation`.
     *
     * When an already-active UUID arrives with a strictly higher `sequenceId`, its playback timer
     * resets so the re-triggered animation plays from `t = 0`. Tracks removed before their `.anim`
     * asset ever resolves are pruned immediately instead of entering ease-out.
     */
    fun syncActiveSequenced(activeAnims: List<Pair<UUID, Int>>, nowSec: Float) {
        val incoming = LinkedHashMap<UUID, Int>(activeAnims.size)
        for ((id, seqId) in activeAnims) {
            val prev = incoming[id]
            if (prev == null || seqId > prev) {
                incoming[id] = seqId
            }
        }
        for ((id, seqId) in incoming) {
            val existing = tracks[id]
            if (existing == null) {
                tracks[id] = ActiveTrack(id = id, sequenceId = seqId, startTimeSec = nowSec)
            } else if (seqId > existing.sequenceId) {
                existing.sequenceId = seqId
                existing.startTimeSec = nowSec
                existing.assetResolved = false
                existing.stopTimeSec = null
            } else if (existing.stopTimeSec != null) {
                // Re-triggered before ease-out finished: resume cleanly.
                existing.stopTimeSec = null
            }
        }
        val it = tracks.entries.iterator()
        while (it.hasNext()) {
            val (id, track) = it.next()
            if (id !in incoming) {
                if (!track.assetResolved) {
                    it.remove()
                } else if (track.stopTimeSec == null) {
                    track.stopTimeSec = nowSec
                }
            }
        }
    }

    /** Currently active + easing-out animation UUIDs. */
    fun trackIds(): Set<UUID> = tracks.keys.toSet()

    /**
     * Evaluate all loaded animations at [nowSec] using [resolve] to look up decoded [KeyframeAnim]s,
     * pruning finished non-looping / fully-eased-out tracks.
     *
     * [baseRotations] is the underlying procedural pose (see
     * [AvatarRig.proceduralLocalRotations]): animation tracks accumulate strictly in descending
     * `(jointPriority, sequenceId)` order, and only the leftover `remaining` weight after all
     * active tracks is blended from [baseRotations] (falling back to [Quat.IDENTITY]).
     */
    fun evaluate(
        nowSec: Float,
        baseRotations: Map<String, Quat> = emptyMap(),
        resolve: (UUID) -> KeyframeAnim?,
    ): BlendedPose {
        if (tracks.isEmpty()) return BlendedPose()

        data class Sample(
            val anim: KeyframeAnim,
            val sequenceId: Int,
            val sampleTime: Float,
            val weight: Float,
        )

        val live = ArrayList<Sample>(tracks.size)
        val it = tracks.entries.iterator()
        while (it.hasNext()) {
            val (_, track) = it.next()
            val anim = resolve(track.id)
            if (anim == null) {
                // Asset is still downloading/decoding: clear any tentative start timestamp so
                // playback starts from t = 0 on the first frame the decoded clip resolves.
                if (!track.assetResolved) {
                    track.startTimeSec = null
                }
                continue
            }
            track.assetResolved = true
            val startAt = track.startTimeSec ?: nowSec.also { track.startTimeSec = it }
            val elapsed = (nowSec - startAt).coerceAtLeast(0f)

            // Non-looping animations auto-stop once they reach their end.
            if (!anim.loop && anim.duration > 0f && elapsed >= anim.duration && track.stopTimeSec == null) {
                track.stopTimeSec = startAt + anim.duration
            }

            val easeInW = if (anim.easeInDuration > 1e-4f) {
                (elapsed / anim.easeInDuration).coerceIn(0f, 1f)
            } else {
                1f
            }

            val stopAt = track.stopTimeSec
            val easeOutW = if (stopAt != null) {
                val sinceStop = (nowSec - stopAt).coerceAtLeast(0f)
                if (anim.easeOutDuration <= 1e-4f || sinceStop >= anim.easeOutDuration) {
                    it.remove()
                    continue
                }
                (1f - sinceStop / anim.easeOutDuration).coerceIn(0f, 1f)
            } else {
                1f
            }

            val weight = (easeInW * easeOutW).coerceIn(0f, 1f)
            if (weight <= 1e-4f) continue
            live += Sample(anim, track.sequenceId, anim.sampleTime(elapsed), weight)
        }

        if (live.isEmpty()) return BlendedPose()

        // Sort highest joint priority first, then highest AnimSequenceID so newer overrides older.
        data class JointRotContrib(val priority: Int, val sequenceId: Int, val weight: Float, val rot: Quat)
        data class JointPosContrib(val priority: Int, val sequenceId: Int, val weight: Float, val pos: Vec3)

        val rotContribs = HashMap<String, ArrayList<JointRotContrib>>()
        val posContribs = HashMap<String, ArrayList<JointPosContrib>>()

        for (s in live) {
            for (jt in s.anim.joints) {
                val pri = if (jt.priority >= 0) jt.priority else s.anim.basePriority
                s.anim.sampleRotation(jt, s.sampleTime)?.let { q ->
                    rotContribs.getOrPut(jt.name) { ArrayList(2) }
                        .add(JointRotContrib(pri, s.sequenceId, s.weight, q))
                }
                s.anim.samplePosition(jt, s.sampleTime)?.let { p ->
                    posContribs.getOrPut(jt.name) { ArrayList(2) }
                        .add(JointPosContrib(pri, s.sequenceId, s.weight, p))
                }
            }
        }

        val finalRots = HashMap<String, Quat>(rotContribs.size)
        for ((joint, list) in rotContribs) {
            list.sortWith(compareByDescending<JointRotContrib> { it.priority }.thenByDescending { it.sequenceId })
            var acc = Quat.IDENTITY
            var remaining = 1f
            var totalApplied = 0f
            for (c in list) {
                if (remaining <= 1e-4f) break
                val take = (c.weight * remaining).coerceIn(0f, remaining)
                if (take <= 1e-6f) continue
                if (totalApplied <= 1e-4f) {
                    acc = c.rot
                } else {
                    val ratio = take / (totalApplied + take)
                    acc = KeyframeAnim.slerpQuat(acc, c.rot, ratio)
                }
                totalApplied += take
                remaining -= take
            }
            if (totalApplied > 1e-4f) {
                if (remaining > 1e-4f) {
                    val base = baseRotations[joint] ?: Quat.IDENTITY
                    acc = KeyframeAnim.slerpQuat(base, acc, totalApplied.coerceIn(0f, 1f))
                }
                finalRots[joint] = acc
            }
        }

        val finalPos = HashMap<String, Vec3>(posContribs.size)
        for ((joint, list) in posContribs) {
            list.sortWith(compareByDescending<JointPosContrib> { it.priority }.thenByDescending { it.sequenceId })
            var rx = 0f
            var ry = 0f
            var rz = 0f
            var remaining = 1f
            var totalApplied = 0f
            for (c in list) {
                if (remaining <= 1e-4f) break
                val take = (c.weight * remaining).coerceIn(0f, remaining)
                rx += c.pos.x * take
                ry += c.pos.y * take
                rz += c.pos.z * take
                totalApplied += take
                remaining -= take
            }
            if (totalApplied > 1e-4f) {
                finalPos[joint] = Vec3(rx, ry, rz)
            }
        }

        return BlendedPose(
            rotations = finalRots,
            positions = finalPos,
            hasActiveKeyframeTracks = finalRots.isNotEmpty() || finalPos.isNotEmpty(),
            constraints = live.flatMap { s ->
                s.anim.constraints.map { AnimConstraints.ConstraintApplication(it, s.sampleTime) }
            },
        )
    }

    fun clear() {
        tracks.clear()
        nextSyntheticSeq = 0
    }
}
