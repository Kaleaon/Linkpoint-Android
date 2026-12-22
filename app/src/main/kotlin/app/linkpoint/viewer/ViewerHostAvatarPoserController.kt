package app.linkpoint.viewer

import app.linkpoint.core.scene.AvatarPoseAnimCompiler
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineEvaluator
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.BvhToAnimEncoder
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceBlendshapeRetargeter
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.FaceRetargetResult
import app.linkpoint.core.scene.MocapClipProcessor
import app.linkpoint.core.scene.MocapProcessOptions
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.MocapRawSample
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PoseLandmarkRetargeter
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.core.scene.PoseRetargetResult
import app.linkpoint.core.scene.PoseTimelineKeyframe
import app.linkpoint.viewer.ui.components.EditHistoryStack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs

/**
 * Cohesive feature controller for the Black Dragon–inspired Avatar Poser Studio,
 * delegated from [ViewerHost].
 */
internal class ViewerHostAvatarPoserController(
    private val poseState: MutableStateFlow<AvatarPoseState>,
    private val customPosePresets: MutableStateFlow<List<PosePreset>>,
    private val saveCustomPresetsJson: (String) -> Unit,
    private val timelineStateFlow: MutableStateFlow<AvatarPoseTimelineState> = MutableStateFlow(AvatarPoseTimelineState.EMPTY),
) {
    constructor(host: ViewerHost) : this(
        poseState = host.avatarPoseState,
        customPosePresets = host.customPosePresets,
        saveCustomPresetsJson = { host.prefs.savedPosePresetsJson = it },
        timelineStateFlow = host.avatarPoseTimelineState,
    )

    private data class PoserStudioSnapshot(
        val pose: AvatarPoseState,
        val timeline: AvatarPoseTimelineState,
    )

    private val history = EditHistoryStack<PoserStudioSnapshot>()
    private var pendingDragBaseline: PoserStudioSnapshot? = null

    val timelineState: StateFlow<AvatarPoseTimelineState> = timelineStateFlow.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private fun currentSnapshot(): PoserStudioSnapshot = PoserStudioSnapshot(
        pose = poseState.value,
        timeline = timelineStateFlow.value.copy(isPlaying = false),
    )

    private fun syncHistoryFlags() {
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
    }

    private fun syncSelectedKeyframeWithPose(updatedPose: AvatarPoseState) {
        val selectedId = timelineStateFlow.value.selectedKeyframeId ?: return
        timelineStateFlow.update { current ->
            if (current.keyframes.none { it.id == selectedId }) {
                current
            } else {
                current.copy(
                    isPlaying = false,
                    keyframes = current.keyframes.map { kf ->
                        if (kf.id == selectedId) kf.copy(pose = updatedPose) else kf
                    },
                )
            }
        }
    }

    fun setAvatarPoserEnabled(enabled: Boolean) {
        poseState.update { it.copy(enabled = enabled) }
        if (!enabled && timelineStateFlow.value.isPlaying) {
            timelineStateFlow.update { it.copy(isPlaying = false) }
        }
    }

    fun setAvatarPoserMirror(mirror: Boolean) {
        poseState.update { it.copy(mirrorSymmetry = mirror) }
    }

    fun setAvatarPoseBone(boneName: String, rotation: BoneRotationDeg) {
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val next = AvatarPoser.withBoneRotation(poseState.value, boneName, rotation)
        poseState.value = next
        syncSelectedKeyframeWithPose(next)
    }

    fun setAvatarPoseBonePosition(boneName: String, offset: BonePositionOffset) {
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val next = AvatarPoser.withBonePosition(poseState.value, boneName, offset)
        poseState.value = next
        syncSelectedKeyframeWithPose(next)
    }

    /**
     * Records a single history entry for the completed bone slider gesture or stepper tap.
     * Intermediate drag frames from [setAvatarPoseBone] are coalesced into one undo step.
     */
    fun commitAvatarPoseEdit() {
        val baseline = pendingDragBaseline ?: return
        pendingDragBaseline = null
        val current = currentSnapshot()
        if (current != baseline) {
            history.recordTransition(baseline, current)
            syncHistoryFlags()
        }
    }

    fun resetAvatarPoseBone(boneName: String) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val next = AvatarPoser.resetBone(poseState.value, boneName)
        poseState.value = next
        syncSelectedKeyframeWithPose(next)
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun applyPosePreset(preset: PosePreset) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val next = AvatarPoser.applyPreset(
            preset,
            mirrorSymmetry = poseState.value.mirrorSymmetry,
        )
        poseState.value = next
        val currentTimeline = timelineStateFlow.value
        if (currentTimeline.selectedKeyframeId != null) {
            timelineStateFlow.value = currentTimeline.copy(selectedKeyframeId = null, isPlaying = false)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun resetAvatarPose() {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        poseState.value = AvatarPoseState.INACTIVE
        timelineStateFlow.value = AvatarPoseTimelineState.EMPTY
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun restoreAvatarPose(state: AvatarPoseState) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        poseState.value = state
        syncSelectedKeyframeWithPose(state)
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun undoAvatarPose(): Boolean {
        pendingDragBaseline = null
        val restored = history.undo() ?: return false
        poseState.value = restored.pose
        timelineStateFlow.value = restored.timeline.copy(isPlaying = false)
        syncHistoryFlags()
        return true
    }

    fun redoAvatarPose(): Boolean {
        pendingDragBaseline = null
        val restored = history.redo() ?: return false
        poseState.value = restored.pose
        timelineStateFlow.value = restored.timeline.copy(isPlaying = false)
        syncHistoryFlags()
        return true
    }

    fun clearAvatarPoseHistory() {
        pendingDragBaseline = null
        history.clear()
        syncHistoryFlags()
    }

    // ---- Multi-keyframe timeline authoring & playback ----

    /**
     * Add the current [AvatarPoseState] as a timestamped keyframe on the timeline.
     * Enforces Second Life's 60.0-second limit and records one clean undo step.
     */
    fun addTimelineKeyframe(
        timeSec: Float? = null,
        label: String? = null,
    ): PoseTimelineKeyframe {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val currentTimeline = timelineStateFlow.value
        val resolvedTime = (
            timeSec ?: if (currentTimeline.keyframes.isEmpty()) {
                0f
            } else {
                (currentTimeline.durationSec + AvatarPoseTimelineState.DEFAULT_KEYFRAME_STEP_SEC)
                    .coerceAtMost(BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
            }
            ).coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)

        val currentPose = poseState.value.copy(enabled = true)
        val newKf = PoseTimelineKeyframe(
            id = UUID.randomUUID().toString().take(8),
            timeSec = resolvedTime,
            pose = currentPose,
            label = label,
        )
        val oldDur = currentTimeline.durationSec
        val wasLoopOutAtEnd = currentTimeline.keyframes.size < 2 || abs(currentTimeline.loopOutSec - oldDur) <= 0.02f
        val nextKeyframes = (currentTimeline.keyframes + newKf).sortedBy { it.timeSec }
        val newDur = nextKeyframes.last().timeSec
        val nextLoopOut = if (wasLoopOutAtEnd) newDur else currentTimeline.loopOutSec.coerceIn(0f, newDur)
        val updatedTimeline = currentTimeline.copy(
            keyframes = nextKeyframes,
            playheadSec = newKf.timeSec,
            selectedKeyframeId = newKf.id,
            isPlaying = false,
            loopOutSec = nextLoopOut,
        ).normalized()

        poseState.value = currentPose
        timelineStateFlow.value = updatedTimeline
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
        return newKf
    }

    /** Duplicate the currently selected (or last) keyframe at `timeSec + offsetSec` (clamped to 60s). */
    fun duplicateSelectedTimelineKeyframe(
        offsetSec: Float = AvatarPoseTimelineState.DEFAULT_KEYFRAME_STEP_SEC,
    ): PoseTimelineKeyframe? {
        val currentTimeline = timelineStateFlow.value
        val source = currentTimeline.selectedKeyframe ?: currentTimeline.keyframes.lastOrNull() ?: return null
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetTime = (source.timeSec + offsetSec.coerceAtLeast(0.05f))
            .coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
        val copyKf = PoseTimelineKeyframe(
            id = UUID.randomUUID().toString().take(8),
            timeSec = targetTime,
            pose = source.pose.copy(enabled = true),
            label = source.label,
        )
        val oldDur = currentTimeline.durationSec
        val wasLoopOutAtEnd = currentTimeline.keyframes.size < 2 || abs(currentTimeline.loopOutSec - oldDur) <= 0.02f
        val nextKeyframes = (currentTimeline.keyframes + copyKf).sortedBy { it.timeSec }
        val newDur = nextKeyframes.last().timeSec
        val updatedTimeline = currentTimeline.copy(
            keyframes = nextKeyframes,
            playheadSec = copyKf.timeSec,
            selectedKeyframeId = copyKf.id,
            isPlaying = false,
            loopOutSec = if (wasLoopOutAtEnd) newDur else currentTimeline.loopOutSec.coerceIn(0f, newDur),
        ).normalized()

        poseState.value = copyKf.pose
        timelineStateFlow.value = updatedTimeline
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
        return copyKf
    }

    /** Move keyframe [keyframeId] to [newTimeSec] (clamped to `[0, 60]`) as one undoable edit. */
    fun moveTimelineKeyframe(keyframeId: String, newTimeSec: Float) {
        val currentTimeline = timelineStateFlow.value
        if (currentTimeline.keyframes.none { it.id == keyframeId }) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val clampedTime = newTimeSec.coerceIn(0f, BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
        val oldDur = currentTimeline.durationSec
        val wasLoopOutAtEnd = abs(currentTimeline.loopOutSec - oldDur) <= 0.02f
        val nextKeyframes = currentTimeline.keyframes
            .map { kf -> if (kf.id == keyframeId) kf.copy(timeSec = clampedTime) else kf }
            .sortedBy { it.timeSec }
        val newDur = nextKeyframes.last().timeSec
        val updatedTimeline = currentTimeline.copy(
            keyframes = nextKeyframes,
            playheadSec = clampedTime,
            selectedKeyframeId = keyframeId,
            isPlaying = false,
            loopOutSec = if (wasLoopOutAtEnd) newDur else currentTimeline.loopOutSec.coerceIn(0f, newDur),
        ).normalized()
        timelineStateFlow.value = updatedTimeline
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /** Delete keyframe [keyframeId] from the timeline and select the nearest remaining keyframe. */
    fun deleteTimelineKeyframe(keyframeId: String) {
        val currentTimeline = timelineStateFlow.value
        val removedIdx = currentTimeline.keyframes.indexOfFirst { it.id == keyframeId }
        if (removedIdx < 0) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val remaining = currentTimeline.keyframes.filterNot { it.id == keyframeId }
        val nextSelected = if (remaining.isEmpty()) {
            null
        } else {
            remaining[removedIdx.coerceAtMost(remaining.lastIndex)]
        }
        val updatedTimeline = currentTimeline.copy(
            keyframes = remaining,
            playheadSec = nextSelected?.timeSec ?: 0f,
            selectedKeyframeId = nextSelected?.id,
            isPlaying = false,
            loopOutSec = remaining.lastOrNull()?.timeSec ?: 0f,
        ).normalized()
        timelineStateFlow.value = updatedTimeline
        if (nextSelected != null) {
            poseState.value = nextSelected.pose.copy(
                enabled = true,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
            )
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /** Select keyframe [keyframeId], move playhead to it, and load its pose for live editing. */
    fun selectTimelineKeyframe(keyframeId: String) {
        val kf = timelineStateFlow.value.keyframes.firstOrNull { it.id == keyframeId } ?: return
        timelineStateFlow.update {
            it.copy(
                playheadSec = kf.timeSec,
                selectedKeyframeId = kf.id,
                isPlaying = false,
            )
        }
        poseState.value = kf.pose.copy(
            enabled = true,
            mirrorSymmetry = poseState.value.mirrorSymmetry,
        )
    }

    /** Scrub the timeline playhead to [timeSec] and preview the SLERP-interpolated pose live. */
    fun scrubTimeline(timeSec: Float) {
        val currentTimeline = timelineStateFlow.value
        if (currentTimeline.keyframes.isEmpty()) return
        val clamped = timeSec.coerceIn(0f, currentTimeline.durationSec)
        val snappedKf = currentTimeline.keyframes.minByOrNull { abs(it.timeSec - clamped) }
            ?.takeIf { abs(it.timeSec - clamped) <= KEYFRAME_SNAP_EPSILON_SEC }
        val updatedTimeline = currentTimeline.copy(
            playheadSec = clamped,
            selectedKeyframeId = snappedKf?.id,
            isPlaying = false,
        )
        timelineStateFlow.value = updatedTimeline
        poseState.value = AvatarPoseTimelineEvaluator.samplePoseAt(
            timeline = updatedTimeline,
            timeSec = clamped,
            mirrorSymmetry = poseState.value.mirrorSymmetry,
            enabled = true,
        )
    }

    /** Start or pause live timeline playback on the local avatar. */
    fun setTimelinePlaying(playing: Boolean) {
        val currentTimeline = timelineStateFlow.value
        if (!currentTimeline.hasMultiKeyframeTrack || currentTimeline.durationSec <= 1e-4f) {
            timelineStateFlow.update { it.copy(isPlaying = false) }
            return
        }
        val restartFromZero = playing && !currentTimeline.loopEnabled && currentTimeline.playheadSec >= currentTimeline.durationSec - 1e-3f
        val nextPlayhead = if (restartFromZero) 0f else currentTimeline.playheadSec
        val updated = currentTimeline.copy(
            isPlaying = playing,
            playheadSec = nextPlayhead,
            selectedKeyframeId = if (playing) null else currentTimeline.selectedKeyframeId,
        )
        timelineStateFlow.value = updated
        if (playing) {
            poseState.value = AvatarPoseTimelineEvaluator.samplePoseAt(
                timeline = updated,
                timeSec = nextPlayhead,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
                enabled = true,
            )
        }
    }

    /** Advance active timeline playback by [deltaSec] and update the live avatar pose via SLERP. */
    fun stepTimelinePlayback(deltaSec: Float) {
        val currentTimeline = timelineStateFlow.value
        if (!currentTimeline.isPlaying || !currentTimeline.hasMultiKeyframeTrack) return
        val (nextTime, stillPlaying) = AvatarPoseTimelineEvaluator.advancePlayhead(currentTimeline, deltaSec)
        val updated = currentTimeline.copy(
            playheadSec = nextTime,
            isPlaying = stillPlaying,
        )
        timelineStateFlow.value = updated
        poseState.value = AvatarPoseTimelineEvaluator.samplePoseAt(
            timeline = updated,
            timeSec = nextTime,
            mirrorSymmetry = poseState.value.mirrorSymmetry,
            enabled = true,
        )
    }

    fun setTimelineLoopEnabled(enabled: Boolean) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        timelineStateFlow.update { it.copy(loopEnabled = enabled).normalized() }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun setTimelineSeamlessLoopBlend(enabled: Boolean) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val updated = timelineStateFlow.value.copy(seamlessLoopBlend = enabled).normalized()
        timelineStateFlow.value = updated
        if (updated.hasMultiKeyframeTrack) {
            poseState.value = AvatarPoseTimelineEvaluator.samplePoseAt(
                timeline = updated,
                timeSec = updated.playheadSec,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
                enabled = poseState.value.enabled,
            )
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun setTimelineLoopBounds(loopInSec: Float, loopOutSec: Float) {
        val currentTimeline = timelineStateFlow.value
        if (!currentTimeline.hasMultiKeyframeTrack) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val dur = currentTimeline.durationSec
        val clampedIn = loopInSec.coerceIn(0f, dur)
        val clampedOut = loopOutSec.coerceIn(clampedIn, dur)
        timelineStateFlow.value = currentTimeline.copy(
            loopInSec = clampedIn,
            loopOutSec = clampedOut,
        ).normalized()
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun clearTimeline() {
        if (timelineStateFlow.value.keyframes.isEmpty()) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        timelineStateFlow.value = AvatarPoseTimelineState.EMPTY
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /**
     * Smooth and decimate raw camera mocap [samples] and populate the timeline as one undoable step.
     */
    fun applyRecordedMocapClip(
        samples: List<MocapRawSample>,
        options: MocapProcessOptions = MocapProcessOptions(),
    ): MocapProcessResult {
        val result = MocapClipProcessor.process(samples, options)
        applyProcessedMocapClip(result)
        return result
    }

    /**
     * Populate the timeline from a pre-processed [MocapProcessResult] (from `PoseCaptureDialog`)
     * as a single clean undoable/redoable history entry.
     */
    fun applyProcessedMocapClip(result: MocapProcessResult) {
        if (result.keyframes.isEmpty()) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val firstKf = result.keyframes.first()
        val updatedTimeline = AvatarPoseTimelineState(
            keyframes = result.keyframes,
            playheadSec = firstKf.timeSec,
            selectedKeyframeId = firstKf.id,
            isPlaying = false,
            loopEnabled = true,
            loopInSec = 0f,
            loopOutSec = result.durationSec,
            seamlessLoopBlend = result.seamlessLoopApplied,
        ).normalized()
        timelineStateFlow.value = updatedTimeline
        poseState.value = firstKf.pose.copy(
            enabled = true,
            mirrorSymmetry = poseState.value.mirrorSymmetry,
            activePresetName = null,
        )
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    fun saveCurrentPosePreset(name: String) {
        val clean = name.trim().take(32)
        val current = poseState.value
        if (clean.isEmpty() || current.activeBoneCount == 0) return
        val newPreset = PosePreset(
            id = UUID.randomUUID().toString().take(8),
            name = clean,
            rotations = current.rotations,
            positions = current.positions,
            builtIn = false,
        )
        val updated = (
            customPosePresets.value.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset
            ).takeLast(16)
        customPosePresets.value = updated
        saveCustomPresetsJson(AvatarPoser.serializePresets(updated))
    }

    fun deleteCustomPosePreset(id: String) {
        val updated = customPosePresets.value.filterNot { it.id == id }
        customPosePresets.value = updated
        saveCustomPresetsJson(AvatarPoser.serializePresets(updated))
    }

    /**
     * Compile the active multi-keyframe timeline when 2+ keyframes exist, or the current static
     * [AvatarPoseState] when 0 or 1 keyframes exist, into validated Second Life binary `.anim`
     * v1.0 bytes ready for grid upload or local SAF export.
     */
    fun compileCurrentPoseAnim(
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): CompiledPoseAnim {
        val timeline = timelineStateFlow.value
        if (!timeline.hasMultiKeyframeTrack) {
            return AvatarPoseAnimCompiler.compile(poseState.value, options)
        }
        val resolvedOptions = options.copy(
            loopInSec = options.loopInSec ?: timeline.loopInSec,
            loopOutSec = options.loopOutSec ?: timeline.loopOutSec.takeIf { it > timeline.loopInSec },
            seamlessLoopBlend = options.seamlessLoopBlend || timeline.seamlessLoopBlend,
            loopBlendWindowSec = timeline.loopBlendWindowSec,
        )
        return AvatarPoseAnimCompiler.compileTimeline(timeline, resolvedOptions)
    }

    /**
     * Retarget on-device 3D body landmarks onto [AvatarPoseState] while keeping existing rotations
     * for low-confidence/occluded joints, recording the entire capture as a single undoable step.
     */
    fun applyCapturedPoseLandmarks(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        options: PoseRetargetOptions = PoseRetargetOptions(),
    ): PoseRetargetResult {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val result = PoseLandmarkRetargeter.retarget(
            landmarks = landmarks,
            currentRotations = before.pose.rotations,
            options = options,
        )
        if (result.updatedBones.isNotEmpty()) {
            val nextPose = before.pose.copy(
                enabled = true,
                rotations = result.rotations,
                activePresetName = null,
            )
            poseState.value = nextPose
            syncSelectedKeyframeWithPose(nextPose)
            val after = currentSnapshot()
            if (after != before) {
                history.recordTransition(before, after)
                syncHistoryFlags()
            }
        }
        return result
    }

    /**
     * Retarget on-device MediaPipe 52-blendshape facial capture onto `mHead` and Bento `mFace*`
     * joints while preserving existing non-facial body joints, recording the capture as a single
     * undoable/redoable history entry.
     */
    fun applyCapturedFaceFrame(
        frame: FaceCaptureFrame,
        options: FaceRetargetOptions = FaceRetargetOptions(),
    ): FaceRetargetResult {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val result = FaceBlendshapeRetargeter.retarget(
            frame = frame,
            currentRotations = before.pose.rotations,
            currentPositions = before.pose.positions,
            options = options,
        )
        if (result.updatedBones.isNotEmpty()) {
            val nextPose = before.pose.copy(
                enabled = true,
                rotations = result.rotations,
                positions = result.positions,
                activePresetName = null,
            )
            poseState.value = nextPose
            syncSelectedKeyframeWithPose(nextPose)
            val after = currentSnapshot()
            if (after != before) {
                history.recordTransition(before, after)
                syncHistoryFlags()
            }
        }
        return result
    }

    /**
     * Complete post-upload playback of a published pose animation. When [playInWorld] is true,
     * disables local `selfPoserOverrides` first to prevent double-applied joint rotations, then
     * invokes [onPlayAnimation] with the uploaded [assetId].
     */
    fun completePublishedPoseUpload(
        assetId: UUID,
        playInWorld: Boolean,
        onPlayAnimation: (UUID) -> Unit,
    ) {
        if (!playInWorld) return
        setAvatarPoserEnabled(false)
        onPlayAnimation(assetId)
    }

    companion object {
        private const val KEYFRAME_SNAP_EPSILON_SEC = 0.02f
    }
}
