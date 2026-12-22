package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sqrt

/** A single timestamped raw mocap sample buffered from live camera body or face tracking. */
data class MocapRawSample(
    val timeSec: Float,
    val pose: AvatarPoseState,
)

/** Configuration for temporal smoothing, quaternion RDP decimation, and loop closure. */
data class MocapProcessOptions(
    val smoothingAlpha: Float = DEFAULT_SMOOTHING_ALPHA,
    val rotationErrorThresholdDeg: Float = DEFAULT_ROTATION_ERROR_THRESHOLD_DEG,
    val positionErrorThresholdMeters: Float = DEFAULT_POSITION_ERROR_THRESHOLD_METERS,
    val maxOutputKeyframes: Int = DEFAULT_MAX_OUTPUT_KEYFRAMES,
    val seamlessLoopBlend: Boolean = false,
    val loopBlendWindowSec: Float = AvatarPoseTimelineState.DEFAULT_LOOP_BLEND_WINDOW_SEC,
) {
    init {
        require(smoothingAlpha.isFinite() && smoothingAlpha > 0f && smoothingAlpha <= 1f) {
            "smoothingAlpha must be in (0, 1] (was $smoothingAlpha)"
        }
        require(rotationErrorThresholdDeg.isFinite() && rotationErrorThresholdDeg >= 0f) {
            "rotationErrorThresholdDeg must be finite and non-negative (was $rotationErrorThresholdDeg)"
        }
        require(positionErrorThresholdMeters.isFinite() && positionErrorThresholdMeters >= 0f) {
            "positionErrorThresholdMeters must be finite and non-negative (was $positionErrorThresholdMeters)"
        }
        require(maxOutputKeyframes >= 2) {
            "maxOutputKeyframes must be at least 2 (was $maxOutputKeyframes)"
        }
    }

    companion object {
        const val DEFAULT_SMOOTHING_ALPHA = 0.45f
        const val DEFAULT_ROTATION_ERROR_THRESHOLD_DEG = 2.5f
        const val DEFAULT_POSITION_ERROR_THRESHOLD_METERS = 0.002f
        const val DEFAULT_MAX_OUTPUT_KEYFRAMES = 180
    }
}

/** Result of smoothing and decimating a recorded camera mocap clip into timeline keyframes. */
data class MocapProcessResult(
    val keyframes: List<PoseTimelineKeyframe>,
    val rawFrameCount: Int,
    val decimatedKeyframeCount: Int,
    val durationSec: Float,
    val animatedBoneCount: Int,
    val seamlessLoopApplied: Boolean,
)

/**
 * Pure-Kotlin motion capture post-processor:
 * 1. Normalizes timestamps to `[0, 60.0s]` (`BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC`).
 * 2. Applies zero-phase (forward + backward) spherical exponential smoothing for rotations and
 *    linear smoothing for position offsets to eliminate camera tracking jitter without phase lag.
 * 3. Optionally cross-fades the clip tail into the loop-in pose for seamless loop closure.
 * 4. Runs iterative quaternion-space Ramer-Douglas-Peucker (RDP) decimation with SLERP angular
 *    error thresholds to emit compact, jitter-free keyframes.
 */
object MocapClipProcessor {

    private const val RAD_TO_DEG = (180.0 / PI).toFloat()
    private const val MIN_TIME_DELTA_SEC = 1e-4f
    private const val MAX_LOOP_BLEND_FRACTION = 0.35f

    /** Angular distance in degrees (`0..180`) between two unit quaternions (antipodal-invariant). */
    fun angularErrorDeg(a: Quat, b: Quat): Float {
        val na = a.normalized()
        val nb = b.normalized()
        val dot = abs(na.dot(nb)).coerceIn(0f, 1f)
        return 2f * acos(dot) * RAD_TO_DEG
    }

    /** Euclidean distance in meters between two [Vec3] positions. */
    fun positionErrorMeters(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * Smooth and decimate raw camera mocap [samples] into sparse editable [PoseTimelineKeyframe]s.
     */
    fun process(
        samples: List<MocapRawSample>,
        options: MocapProcessOptions = MocapProcessOptions(),
    ): MocapProcessResult {
        val normalized = normalizeSamples(samples)
        if (normalized.isEmpty()) {
            return MocapProcessResult(
                keyframes = emptyList(),
                rawFrameCount = samples.size,
                decimatedKeyframeCount = 0,
                durationSec = 0f,
                animatedBoneCount = 0,
                seamlessLoopApplied = false,
            )
        }
        if (normalized.size == 1) {
            val only = normalized.first()
            val kf = PoseTimelineKeyframe(
                id = UUID.randomUUID().toString().take(8),
                timeSec = 0f,
                pose = only.pose.copy(enabled = true),
            )
            return MocapProcessResult(
                keyframes = listOf(kf),
                rawFrameCount = samples.size,
                decimatedKeyframeCount = 1,
                durationSec = 0f,
                animatedBoneCount = only.pose.activeBoneCount,
                seamlessLoopApplied = false,
            )
        }

        val smoothed = smoothSamples(normalized, options.smoothingAlpha)
        val durationSec = smoothed.last().timeSec.coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
        val rawKeyframes = smoothed.map { sample ->
            PoseTimelineKeyframe(
                id = UUID.randomUUID().toString().take(8),
                timeSec = sample.timeSec,
                pose = sample.pose.copy(enabled = true),
            )
        }
        val loopAdjusted = if (options.seamlessLoopBlend && durationSec > MIN_TIME_DELTA_SEC) {
            applySeamlessLoopBlend(
                keyframes = rawKeyframes,
                loopInSec = 0f,
                loopOutSec = durationSec,
                blendWindowSec = options.loopBlendWindowSec,
            )
        } else {
            rawKeyframes
        }

        var decimated = decimateKeyframes(
            keyframes = loopAdjusted,
            rotationErrorThresholdDeg = options.rotationErrorThresholdDeg,
            positionErrorThresholdMeters = options.positionErrorThresholdMeters,
        )

        // If a very long / highly dynamic clip still exceeds maxOutputKeyframes, progressively
        // relax thresholds so timeline editing remains responsive.
        var relaxScale = 1.5f
        while (decimated.size > options.maxOutputKeyframes && relaxScale <= 16f) {
            decimated = decimateKeyframes(
                keyframes = loopAdjusted,
                rotationErrorThresholdDeg = (options.rotationErrorThresholdDeg * relaxScale).coerceAtLeast(0.5f),
                positionErrorThresholdMeters = (options.positionErrorThresholdMeters * relaxScale).coerceAtLeast(0.001f),
            )
            relaxScale *= 1.5f
        }
        if (decimated.size > options.maxOutputKeyframes) {
            decimated = uniformSubsamplePreservingEndpoints(decimated, options.maxOutputKeyframes)
        }

        val activeBones = HashSet<String>()
        for (kf in decimated) {
            for ((bone, rot) in kf.pose.rotations) {
                if (!rot.isZero) {
                    val _ = activeBones.add(bone)
                }
            }
            for ((bone, pos) in kf.pose.positions) {
                if (!pos.isZero) {
                    val _ = activeBones.add(bone)
                }
            }
        }

        return MocapProcessResult(
            keyframes = decimated,
            rawFrameCount = samples.size,
            decimatedKeyframeCount = decimated.size,
            durationSec = decimated.lastOrNull()?.timeSec ?: 0f,
            animatedBoneCount = activeBones.size,
            seamlessLoopApplied = options.seamlessLoopBlend && durationSec > MIN_TIME_DELTA_SEC,
        )
    }

    /**
     * Apply seamless loop closure across `[loopInSec, loopOutSec]` by smoothly cross-fading the
     * tail of the loop window into the pose sampled at [loopInSec]. Guarantees that the pose at
     * [loopOutSec] matches [loopInSec] cleanly without a pop on wrap-around.
     */
    fun applySeamlessLoopBlend(
        keyframes: List<PoseTimelineKeyframe>,
        loopInSec: Float,
        loopOutSec: Float,
        blendWindowSec: Float = AvatarPoseTimelineState.DEFAULT_LOOP_BLEND_WINDOW_SEC,
    ): List<PoseTimelineKeyframe> {
        if (keyframes.size < 2) return keyframes
        val sorted = keyframes.sortedBy { it.timeSec }
        val duration = sorted.last().timeSec
        val safeIn = loopInSec.coerceIn(0f, duration)
        val safeOut = loopOutSec.coerceIn(safeIn, duration)
        val loopSpan = safeOut - safeIn
        if (loopSpan <= MIN_TIME_DELTA_SEC) return sorted

        val effectiveWindow = min(
            blendWindowSec.coerceAtLeast(MIN_TIME_DELTA_SEC),
            loopSpan * MAX_LOOP_BLEND_FRACTION,
        )
        val blendStart = (safeOut - effectiveWindow).coerceAtLeast(safeIn)
        val targetLoopInPose = AvatarPoseTimelineEvaluator.sampleKeyframesAt(
            keyframes = sorted,
            timeSec = safeIn,
            mirrorSymmetry = sorted.first().pose.mirrorSymmetry,
            enabled = true,
        )

        val blended = ArrayList<PoseTimelineKeyframe>(sorted.size + 1)
        var hasExactLoopOut = false
        for (kf in sorted) {
            val t = kf.timeSec
            if (abs(t - safeOut) <= MIN_TIME_DELTA_SEC) {
                hasExactLoopOut = true
                blended += kf.copy(
                    pose = targetLoopInPose.copy(
                        enabled = kf.pose.enabled,
                        mirrorSymmetry = kf.pose.mirrorSymmetry,
                    ),
                )
            } else if (t > blendStart && t < safeOut) {
                val u = ((t - blendStart) / (safeOut - blendStart)).coerceIn(0f, 1f)
                val smoothWeight = u * u * (3f - 2f * u)
                val mixedPose = AvatarPoseTimelineEvaluator.blendPoses(
                    a = kf.pose,
                    b = targetLoopInPose,
                    alpha = smoothWeight,
                    mirrorSymmetry = kf.pose.mirrorSymmetry,
                    enabled = kf.pose.enabled,
                )
                blended += kf.copy(pose = mixedPose)
            } else {
                blended += kf
            }
        }
        if (!hasExactLoopOut) {
            blended += PoseTimelineKeyframe(
                id = UUID.randomUUID().toString().take(8),
                timeSec = safeOut,
                pose = targetLoopInPose,
            )
            blended.sortBy { it.timeSec }
        }
        return blended
    }

    /**
     * Iterative quaternion-space Ramer-Douglas-Peucker (RDP) decimation for a single joint's
     * [KeyframeAnim.RotKey] track using SLERP angular error in degrees.
     */
    fun decimateRotationTrack(
        keys: List<KeyframeAnim.RotKey>,
        maxAngleErrorDeg: Float,
    ): List<KeyframeAnim.RotKey> {
        if (keys.size <= 2 || maxAngleErrorDeg <= 0f) return keys
        val keep = BooleanArray(keys.size)
        keep[0] = true
        keep[keys.lastIndex] = true

        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, keys.lastIndex))
        while (stack.isNotEmpty()) {
            val seg = stack.removeLast()
            val start = seg[0]
            val end = seg[1]
            if (end - start <= 1) continue

            val a = keys[start]
            val b = keys[end]
            val span = b.time - a.time
            var maxErr = -1f
            var maxIdx = -1

            for (i in (start + 1) until end) {
                val k = keys[i]
                val alpha = if (span > 1e-6f) ((k.time - a.time) / span).coerceIn(0f, 1f) else 0f
                val interp = KeyframeAnim.slerpQuat(a.rotation, b.rotation, alpha)
                val err = angularErrorDeg(k.rotation, interp)
                if (err > maxErr) {
                    maxErr = err
                    maxIdx = i
                }
            }
            if (maxIdx != -1 && maxErr > maxAngleErrorDeg) {
                keep[maxIdx] = true
                stack.addLast(intArrayOf(start, maxIdx))
                stack.addLast(intArrayOf(maxIdx, end))
            }
        }

        val out = ArrayList<KeyframeAnim.RotKey>(keys.size)
        for (i in keys.indices) {
            if (keep[i]) out += keys[i]
        }
        return out
    }

    /**
     * Iterative Ramer-Douglas-Peucker (RDP) decimation for a single joint's [KeyframeAnim.PosKey]
     * track using Euclidean distance error in meters.
     */
    fun decimatePositionTrack(
        keys: List<KeyframeAnim.PosKey>,
        maxPosErrorMeters: Float,
    ): List<KeyframeAnim.PosKey> {
        if (keys.size <= 2 || maxPosErrorMeters <= 0f) return keys
        val keep = BooleanArray(keys.size)
        keep[0] = true
        keep[keys.lastIndex] = true

        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, keys.lastIndex))
        while (stack.isNotEmpty()) {
            val seg = stack.removeLast()
            val start = seg[0]
            val end = seg[1]
            if (end - start <= 1) continue

            val a = keys[start]
            val b = keys[end]
            val span = b.time - a.time
            var maxErr = -1f
            var maxIdx = -1

            for (i in (start + 1) until end) {
                val k = keys[i]
                val alpha = if (span > 1e-6f) ((k.time - a.time) / span).coerceIn(0f, 1f) else 0f
                val interp = Vec3(
                    x = a.position.x + (b.position.x - a.position.x) * alpha,
                    y = a.position.y + (b.position.y - a.position.y) * alpha,
                    z = a.position.z + (b.position.z - a.position.z) * alpha,
                )
                val err = positionErrorMeters(k.position, interp)
                if (err > maxErr) {
                    maxErr = err
                    maxIdx = i
                }
            }
            if (maxIdx != -1 && maxErr > maxPosErrorMeters) {
                keep[maxIdx] = true
                stack.addLast(intArrayOf(start, maxIdx))
                stack.addLast(intArrayOf(maxIdx, end))
            }
        }

        val out = ArrayList<KeyframeAnim.PosKey>(keys.size)
        for (i in keys.indices) {
            if (keep[i]) out += keys[i]
        }
        return out
    }

    /**
     * Iterative whole-pose quaternion-space RDP decimation across a list of
     * [PoseTimelineKeyframe]s. Retains any frame whose max normalized rotation or position error
     * across all active joints exceeds `1.0`.
     */
    fun decimateKeyframes(
        keyframes: List<PoseTimelineKeyframe>,
        rotationErrorThresholdDeg: Float = MocapProcessOptions.DEFAULT_ROTATION_ERROR_THRESHOLD_DEG,
        positionErrorThresholdMeters: Float = MocapProcessOptions.DEFAULT_POSITION_ERROR_THRESHOLD_METERS,
    ): List<PoseTimelineKeyframe> {
        if (keyframes.size <= 2) return keyframes
        val rotThresh = rotationErrorThresholdDeg.coerceAtLeast(1e-4f)
        val posThresh = positionErrorThresholdMeters.coerceAtLeast(1e-6f)

        // Precompute quaternion maps per frame for fast inner-loop SLERP comparisons.
        val frameQuats = Array(keyframes.size) { idx ->
            keyframes[idx].pose.rotations.mapValues { it.value.toQuat() }
        }
        val allRotBones = HashSet<String>()
        val allPosBones = HashSet<String>()
        for (kf in keyframes) {
            val _ = allRotBones.addAll(kf.pose.rotations.keys)
            val _ = allPosBones.addAll(kf.pose.positions.keys)
        }

        val keep = BooleanArray(keyframes.size)
        keep[0] = true
        keep[keyframes.lastIndex] = true

        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, keyframes.lastIndex))
        while (stack.isNotEmpty()) {
            val seg = stack.removeLast()
            val start = seg[0]
            val end = seg[1]
            if (end - start <= 1) continue

            val tStart = keyframes[start].timeSec
            val tEnd = keyframes[end].timeSec
            val span = tEnd - tStart
            val qStartMap = frameQuats[start]
            val qEndMap = frameQuats[end]
            val pStartMap = keyframes[start].pose.positions
            val pEndMap = keyframes[end].pose.positions

            var maxNormalizedErr = -1f
            var maxIdx = -1

            for (i in (start + 1) until end) {
                val alpha = if (span > 1e-6f) ((keyframes[i].timeSec - tStart) / span).coerceIn(0f, 1f) else 0f
                var frameErr = 0f

                val qCurMap = frameQuats[i]
                for (bone in allRotBones) {
                    val qa = qStartMap[bone] ?: Quat.IDENTITY
                    val qb = qEndMap[bone] ?: Quat.IDENTITY
                    val qc = qCurMap[bone] ?: Quat.IDENTITY
                    val qInterp = KeyframeAnim.slerpQuat(qa, qb, alpha)
                    val normRotErr = angularErrorDeg(qc, qInterp) / rotThresh
                    if (normRotErr > frameErr) frameErr = normRotErr
                }

                val pCurMap = keyframes[i].pose.positions
                for (bone in allPosBones) {
                    val pa = pStartMap[bone]?.toVec3() ?: Vec3.ZERO
                    val pb = pEndMap[bone]?.toVec3() ?: Vec3.ZERO
                    val pc = pCurMap[bone]?.toVec3() ?: Vec3.ZERO
                    val pInterp = Vec3(
                        x = pa.x + (pb.x - pa.x) * alpha,
                        y = pa.y + (pb.y - pa.y) * alpha,
                        z = pa.z + (pb.z - pa.z) * alpha,
                    )
                    val normPosErr = positionErrorMeters(pc, pInterp) / posThresh
                    if (normPosErr > frameErr) frameErr = normPosErr
                }

                if (frameErr > maxNormalizedErr) {
                    maxNormalizedErr = frameErr
                    maxIdx = i
                }
            }

            if (maxIdx != -1 && maxNormalizedErr > 1.0f) {
                keep[maxIdx] = true
                stack.addLast(intArrayOf(start, maxIdx))
                stack.addLast(intArrayOf(maxIdx, end))
            }
        }

        val out = ArrayList<PoseTimelineKeyframe>(keyframes.size)
        for (i in keyframes.indices) {
            if (keep[i]) out += keyframes[i]
        }
        return out
    }

    private fun normalizeSamples(samples: List<MocapRawSample>): List<MocapRawSample> {
        val valid = samples
            .filter { it.timeSec.isFinite() && it.timeSec >= 0f }
            .sortedBy { it.timeSec }
        if (valid.isEmpty()) return emptyList()
        val t0 = valid.first().timeSec
        val out = ArrayList<MocapRawSample>(valid.size)
        for (sample in valid) {
            val relTime = (sample.timeSec - t0).coerceAtLeast(0f)
            if (relTime > BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
                // Clamp final sample at exact 60.0s boundary and stop.
                if (out.isNotEmpty() && BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC - out.last().timeSec > MIN_TIME_DELTA_SEC) {
                    out += sample.copy(timeSec = BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
                }
                break
            }
            if (out.isEmpty() || relTime - out.last().timeSec >= MIN_TIME_DELTA_SEC) {
                out += sample.copy(timeSec = relTime)
            }
        }
        return out
    }

    /**
     * Zero-phase (forward + backward) spherical exponential smoothing for rotations and linear
     * exponential smoothing for positions. Preserves first and last poses accurately.
     */
    private fun smoothSamples(
        samples: List<MocapRawSample>,
        alpha: Float,
    ): List<MocapRawSample> {
        if (samples.size <= 2 || alpha >= 0.999f) return samples
        val n = samples.size
        val rotBones = HashSet<String>()
        val posBones = HashSet<String>()
        for (s in samples) {
            val _ = rotBones.addAll(s.pose.rotations.keys)
            val _ = posBones.addAll(s.pose.positions.keys)
        }

        val smoothedRots = HashMap<String, Array<Quat>>(rotBones.size)
        for (bone in rotBones) {
            val fwd = Array(n) { i -> samples[i].pose.rotations[bone]?.toQuat() ?: Quat.IDENTITY }
            for (i in 1 until n) {
                fwd[i] = KeyframeAnim.slerpQuat(fwd[i - 1], fwd[i], alpha)
            }
            val bwd = fwd.copyOf()
            for (i in (n - 2) downTo 0) {
                bwd[i] = KeyframeAnim.slerpQuat(bwd[i + 1], bwd[i], alpha)
            }
            smoothedRots[bone] = bwd
        }

        val smoothedPos = HashMap<String, Array<Vec3>>(posBones.size)
        for (bone in posBones) {
            val fwd = Array(n) { i -> samples[i].pose.positions[bone]?.toVec3() ?: Vec3.ZERO }
            for (i in 1 until n) {
                val p = fwd[i - 1]
                val c = fwd[i]
                fwd[i] = Vec3(
                    x = p.x + (c.x - p.x) * alpha,
                    y = p.y + (c.y - p.y) * alpha,
                    z = p.z + (c.z - p.z) * alpha,
                )
            }
            val bwd = fwd.copyOf()
            for (i in (n - 2) downTo 0) {
                val p = bwd[i + 1]
                val c = bwd[i]
                bwd[i] = Vec3(
                    x = p.x + (c.x - p.x) * alpha,
                    y = p.y + (c.y - p.y) * alpha,
                    z = p.z + (c.z - p.z) * alpha,
                )
            }
            smoothedPos[bone] = bwd
        }

        return List(n) { i ->
            val rotMap = HashMap<String, BoneRotationDeg>(rotBones.size)
            for ((bone, arr) in smoothedRots) {
                val deg = AvatarPoseTimelineEvaluator.quatToBoneRotationDeg(arr[i])
                if (!deg.isZero) rotMap[bone] = deg
            }
            val posMap = HashMap<String, BonePositionOffset>(posBones.size)
            for ((bone, arr) in smoothedPos) {
                val v = arr[i]
                val off = BonePositionOffset(v.x, v.y, v.z).clamped()
                if (!off.isZero) posMap[bone] = off
            }
            samples[i].copy(
                pose = samples[i].pose.copy(
                    enabled = true,
                    rotations = rotMap,
                    positions = posMap,
                    activePresetName = null,
                ),
            )
        }
    }

    private fun uniformSubsamplePreservingEndpoints(
        keyframes: List<PoseTimelineKeyframe>,
        maxCount: Int,
    ): List<PoseTimelineKeyframe> {
        if (keyframes.size <= maxCount) return keyframes
        val out = ArrayList<PoseTimelineKeyframe>(maxCount)
        val step = (keyframes.size - 1).toFloat() / (maxCount - 1).toFloat()
        for (i in 0 until maxCount) {
            val idx = if (i == maxCount - 1) keyframes.lastIndex else (i * step).toInt().coerceIn(0, keyframes.lastIndex)
            out += keyframes[idx]
        }
        return out
    }
}
