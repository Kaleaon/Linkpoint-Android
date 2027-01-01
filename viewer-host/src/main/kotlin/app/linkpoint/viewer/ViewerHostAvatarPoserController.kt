package app.linkpoint.viewer

import app.linkpoint.core.scene.AvatarLimbIkSolver
import app.linkpoint.core.scene.AvatarPoseAnimCompiler
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineEvaluator
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.AvatarSpatialOffset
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
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.core.scene.GroupPoseSlotPreset
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.MocapClipProcessor
import app.linkpoint.core.scene.MocapProcessOptions
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.MocapRawSample
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PoseLandmarkRetargeter
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.core.scene.PoseRetargetResult
import app.linkpoint.core.scene.PoseTimelineKeyframe
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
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
class ViewerHostAvatarPoserController(
    private val poseState: MutableStateFlow<AvatarPoseState>,
    override val customPosePresets: MutableStateFlow<List<PosePreset>>,
    private val saveCustomPresetsJson: (String) -> Unit,
    private val timelineStateFlow: MutableStateFlow<AvatarPoseTimelineState> = MutableStateFlow(AvatarPoseTimelineState.EMPTY),
    private val multiPoseState: MutableStateFlow<MultiAvatarPoseState> = MutableStateFlow(MultiAvatarPoseState.EMPTY),
    override val customGroupPosePresets: MutableStateFlow<List<GroupPosePreset>> = MutableStateFlow(emptyList()),
    private val saveCustomGroupPresetsJson: (String) -> Unit = {},
    private val selfAvatarIdProvider: () -> UUID? = { null },
    private val onPlayPublishedAnimation: (UUID) -> Unit = {},
) : AvatarPoserFacade {
    constructor(host: ViewerHost) : this(
        poseState = host.avatarPoseState,
        customPosePresets = host.customPosePresets,
        saveCustomPresetsJson = { host.prefs.savedPosePresetsJson = it },
        timelineStateFlow = host.avatarPoseTimelineState,
        multiPoseState = host.multiAvatarPoseState,
        customGroupPosePresets = host.customGroupPosePresets,
        saveCustomGroupPresetsJson = { host.prefs.savedGroupPosePresetsJson = it },
        selfAvatarIdProvider = { host.session.selfId },
        onPlayPublishedAnimation = { id -> host.session.sendAnimations(listOf(id to true)) },
    )

    private data class PoserStudioSnapshot(
        val pose: AvatarPoseState,
        val multiPose: MultiAvatarPoseState,
        val timeline: AvatarPoseTimelineState,
    )

    private val history = EditHistoryStack<PoserStudioSnapshot>()
    private var pendingDragBaseline: PoserStudioSnapshot? = null

    override val avatarPoseState: StateFlow<AvatarPoseState> = poseState.asStateFlow()
    override val avatarPoseTimelineState: StateFlow<AvatarPoseTimelineState> = timelineStateFlow.asStateFlow()
    override val multiAvatarPoseState: StateFlow<MultiAvatarPoseState> = multiPoseState.asStateFlow()
    val timelineState: StateFlow<AvatarPoseTimelineState> = avatarPoseTimelineState

    private val _canUndo = MutableStateFlow(false)
    override val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    override val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private data class FootGroundAnchor(
        val ankleLocalPos: Vec3,
        val avatarHeightMeters: Float,
    )

    private val footGroundAnchorsByTarget = HashMap<UUID, MutableMap<IkLimb, FootGroundAnchor>>()
    private val _groundedFeet = MutableStateFlow<Set<IkLimb>>(emptySet())
    override val groundedFeet: StateFlow<Set<IkLimb>> = _groundedFeet.asStateFlow()

    private fun syncGroundedFeetForActiveTarget() {
        val activeId = resolvedTargetId()
        _groundedFeet.value = footGroundAnchorsByTarget[activeId]?.keys?.toSet() ?: emptySet()
    }

    private fun isPelvisOrTorsoBone(boneName: String): Boolean = boneName == "mPelvis" ||
        boneName == "mTorso" ||
        boneName == "mSpine1" ||
        boneName == "mSpine2" ||
        boneName == "mSpine3" ||
        boneName == "mSpine4"

    private fun applyGroundedFeetIfNeeded(
        targetId: UUID,
        pose: AvatarPoseState,
    ): AvatarPoseState {
        val anchors = footGroundAnchorsByTarget[targetId]
        if (anchors.isNullOrEmpty()) return pose
        var solved = pose
        for ((limb, anchor) in anchors) {
            if (!limb.isLeg) continue
            val solution = AvatarLimbIkSolver.solveGroundedLeg(
                limb = limb,
                ankleAnchorAvatarLocal = anchor.ankleLocalPos,
                poseState = solved,
                avatarHeightMeters = anchor.avatarHeightMeters,
            )
            solved = AvatarPoser.withBoneRotations(
                state = solved,
                rotations = solution.toRotationMap(),
                applyMirror = false,
            )
        }
        return solved
    }

    private fun currentSnapshot(): PoserStudioSnapshot = PoserStudioSnapshot(
        pose = poseState.value,
        multiPose = multiPoseState.value,
        timeline = timelineStateFlow.value.copy(isPlaying = false),
    )

    private fun selfKey(): UUID = selfAvatarIdProvider() ?: AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID

    private fun isSelfTarget(avatarId: UUID?): Boolean {
        val selfId = selfAvatarIdProvider()
        return avatarId == null ||
            avatarId == AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID ||
            (selfId != null && avatarId == selfId)
    }

    private fun resolvedTargetId(explicitAvatarId: UUID? = null): UUID {
        val candidate = explicitAvatarId ?: multiPoseState.value.activeTargetAvatarId
        return if (isSelfTarget(candidate)) selfKey() else candidate!!
    }

    private fun poseForTarget(targetId: UUID): AvatarPoseState = if (isSelfTarget(targetId)) {
        poseState.value
    } else {
        multiPoseState.value.poseFor(targetId)
    }

    private fun writePoseForTarget(targetId: UUID, updatedPose: AvatarPoseState) {
        if (isSelfTarget(targetId)) {
            poseState.value = updatedPose
        }
        multiPoseState.update { current ->
            val nextPoses = HashMap(current.poses)
            if (!updatedPose.enabled && updatedPose.activeBoneCount == 0 && !updatedPose.mirrorSymmetry) {
                val _ = nextPoses.remove(targetId)
            } else {
                nextPoses[targetId] = updatedPose
            }
            current.copy(poses = nextPoses)
        }
    }

    private fun writeSelfPose(updatedPose: AvatarPoseState) = writePoseForTarget(selfKey(), updatedPose)

    override fun selectTargetAvatar(avatarId: UUID?) {
        commitAvatarPoseEdit()
        val normalized = if (isSelfTarget(avatarId)) null else avatarId
        multiPoseState.update { it.copy(activeTargetAvatarId = normalized) }
        syncGroundedFeetForActiveTarget()
    }

    override fun activeTargetPoseState(): AvatarPoseState = poseForTarget(resolvedTargetId())

    override fun activeTargetSpatialOffset(): AvatarSpatialOffset = multiPoseState.value.spatialOffsetFor(resolvedTargetId())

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

    override fun setAvatarPoserEnabled(enabled: Boolean, avatarId: UUID?) {
        val targetId = resolvedTargetId(avatarId)
        val updated = poseForTarget(targetId).copy(enabled = enabled)
        writePoseForTarget(targetId, updated)
        if (isSelfTarget(targetId) && !enabled && timelineStateFlow.value.isPlaying) {
            timelineStateFlow.update { it.copy(isPlaying = false) }
        }
    }

    override fun setAvatarPoserMirror(mirror: Boolean, avatarId: UUID?) {
        val targetId = resolvedTargetId(avatarId)
        val updated = poseForTarget(targetId).copy(mirrorSymmetry = mirror)
        writePoseForTarget(targetId, updated)
    }

    override fun setAvatarPoseBone(boneName: String, rotation: BoneRotationDeg, avatarId: UUID?) {
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val targetId = resolvedTargetId(avatarId)
        val rawNext = AvatarPoser.withBoneRotation(poseForTarget(targetId), boneName, rotation)
        val next = if (isPelvisOrTorsoBone(boneName)) {
            applyGroundedFeetIfNeeded(targetId, rawNext)
        } else {
            rawNext
        }
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
    }

    override fun setAvatarPoseBones(
        rotations: Map<String, BoneRotationDeg>,
        avatarId: UUID?,
        applyMirror: Boolean?,
    ) {
        if (rotations.isEmpty()) return
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val targetId = resolvedTargetId(avatarId)
        val currentPose = poseForTarget(targetId)
        val rawNext = AvatarPoser.withBoneRotations(
            state = currentPose,
            rotations = rotations,
            applyMirror = applyMirror ?: currentPose.mirrorSymmetry,
        )
        val next = if (rotations.keys.any(::isPelvisOrTorsoBone)) {
            applyGroundedFeetIfNeeded(targetId, rawNext)
        } else {
            rawNext
        }
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
    }

    override fun setAvatarPoseBonePosition(boneName: String, offset: BonePositionOffset, avatarId: UUID?) {
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val targetId = resolvedTargetId(avatarId)
        val rawNext = AvatarPoser.withBonePosition(poseForTarget(targetId), boneName, offset)
        val next = if (isPelvisOrTorsoBone(boneName)) {
            applyGroundedFeetIfNeeded(targetId, rawNext)
        } else {
            rawNext
        }
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
    }

    override fun setFootGrounded(
        limb: IkLimb,
        grounded: Boolean,
        avatarHeightMeters: Float,
        avatarId: UUID?,
    ) {
        if (!limb.isLeg) return
        val targetId = resolvedTargetId(avatarId)
        if (grounded) {
            val safeHeight = if (avatarHeightMeters.isFinite() && avatarHeightMeters > 0.2f) {
                avatarHeightMeters
            } else {
                AvatarRig.REST_HEIGHT
            }
            val currentPose = poseForTarget(targetId)
            val anchorPos = AvatarLimbIkSolver.computeEffectorPosition(
                limb = limb,
                poseState = currentPose,
                avatarHeightMeters = safeHeight,
            )
            val map = footGroundAnchorsByTarget.getOrPut(targetId) { HashMap(2) }
            map[limb] = FootGroundAnchor(ankleLocalPos = anchorPos, avatarHeightMeters = safeHeight)
        } else {
            footGroundAnchorsByTarget[targetId]?.let { map ->
                val _ = map.remove(limb)
                if (map.isEmpty()) {
                    val _ = footGroundAnchorsByTarget.remove(targetId)
                }
            }
        }
        syncGroundedFeetForActiveTarget()
    }

    /**
     * Set local-only root spatial alignment offset for [avatarId] (or active target when null).
     * Clamped to ±5.0m per axis and [-180°, 180°] yaw.
     */
    override fun setAvatarSpatialOffset(offset: AvatarSpatialOffset, avatarId: UUID?) {
        if (pendingDragBaseline == null) {
            pendingDragBaseline = currentSnapshot()
        }
        val targetId = resolvedTargetId(avatarId)
        val clamped = offset.clamped()
        multiPoseState.update { current ->
            val nextOffsets = HashMap(current.spatialOffsets)
            if (clamped.isZero) {
                val _ = nextOffsets.remove(targetId)
            } else {
                nextOffsets[targetId] = clamped
            }
            current.copy(spatialOffsets = nextOffsets)
        }
    }

    /**
     * Nudge local-only spatial offset for [avatarId] (or active target when null) as a single
     * undoable edit step.
     */
    override fun nudgeAvatarSpatialOffset(
        deltaX: Float,
        deltaY: Float,
        deltaZ: Float,
        deltaYawDeg: Float,
        avatarId: UUID?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val existing = multiPoseState.value.spatialOffsetFor(targetId)
        val next = AvatarSpatialOffset(
            deltaX = existing.deltaX + deltaX,
            deltaY = existing.deltaY + deltaY,
            deltaZ = existing.deltaZ + deltaZ,
            yawDeg = existing.yawDeg + deltaYawDeg,
        ).clamped()
        multiPoseState.update { current ->
            val nextOffsets = HashMap(current.spatialOffsets)
            if (next.isZero) {
                val _ = nextOffsets.remove(targetId)
            } else {
                nextOffsets[targetId] = next
            }
            current.copy(spatialOffsets = nextOffsets)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /**
     * Rotate [avatarId] (or active target) locally in yaw so it faces [targetPos].
     */
    override fun faceTargetAvatar(
        sourcePos: Vec3,
        sourceBaseRot: Quat,
        targetPos: Vec3,
        avatarId: UUID?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val existing = multiPoseState.value.spatialOffsetFor(targetId)
        val effectiveSourcePos = Vec3(
            sourcePos.x + existing.deltaX,
            sourcePos.y + existing.deltaY,
            sourcePos.z + existing.deltaZ,
        )
        val yawDeg = AvatarPoser.computeFaceTargetYawDeg(effectiveSourcePos, sourceBaseRot, targetPos)
        val updated = existing.copy(yawDeg = yawDeg).clamped()
        multiPoseState.update { current ->
            val nextOffsets = HashMap(current.spatialOffsets)
            if (updated.isZero) {
                val _ = nextOffsets.remove(targetId)
            } else {
                nextOffsets[targetId] = updated
            }
            current.copy(spatialOffsets = nextOffsets)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /**
     * Adjust [avatarId] (or active target)'s local Z offset to match [targetPos]'s height.
     */
    override fun matchTargetHeight(
        sourcePos: Vec3,
        targetPos: Vec3,
        avatarId: UUID?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val existing = multiPoseState.value.spatialOffsetFor(targetId)
        val deltaZ = AvatarPoser.computeMatchHeightDeltaZ(sourcePos, targetPos)
        val updated = existing.copy(deltaZ = deltaZ).clamped()
        multiPoseState.update { current ->
            val nextOffsets = HashMap(current.spatialOffsets)
            if (updated.isZero) {
                val _ = nextOffsets.remove(targetId)
            } else {
                nextOffsets[targetId] = updated
            }
            current.copy(spatialOffsets = nextOffsets)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /**
     * Records a single history entry for the completed bone slider gesture or stepper tap.
     * Intermediate drag frames from [setAvatarPoseBone] are coalesced into one undo step.
     */
    override fun commitAvatarPoseEdit() {
        val baseline = pendingDragBaseline ?: return
        pendingDragBaseline = null
        val current = currentSnapshot()
        if (current != baseline) {
            history.recordTransition(baseline, current)
            syncHistoryFlags()
        }
    }

    override fun flipAvatarPose(avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val next = AvatarPoser.flipPose(poseForTarget(targetId))
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun flipAvatarPoseBone(boneName: String, avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val next = AvatarPoser.flipBone(poseForTarget(targetId), boneName)
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun symmetrizeAvatarPose(leftToRight: Boolean, avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val next = AvatarPoser.symmetrizeLimbs(poseForTarget(targetId), leftToRight = leftToRight)
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun importAvatarPose(
        rotations: Map<String, BoneRotationDeg>,
        positions: Map<String, BonePositionOffset>,
        presetName: String?,
        avatarId: UUID?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val sanitizedRotations = rotations
            .mapValues { it.value.clamped() }
            .filterValues { !it.isZero }
        val sanitizedPositions = positions
            .mapValues { (bone, pos) -> pos.clamped(BonePositionOffset.maxOffsetMetersForBone(bone)) }
            .filterValues { !it.isZero }
        val next = AvatarPoseState(
            enabled = true,
            mirrorSymmetry = poseForTarget(targetId).mirrorSymmetry,
            rotations = sanitizedRotations,
            positions = sanitizedPositions,
            activePresetName = presetName?.trim()?.take(32)?.takeIf { it.isNotEmpty() },
        )
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            val currentTimeline = timelineStateFlow.value
            if (currentTimeline.selectedKeyframeId != null) {
                timelineStateFlow.value = currentTimeline.copy(selectedKeyframeId = null, isPlaying = false)
            }
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun resetAvatarPoseBone(boneName: String, avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val next = AvatarPoser.resetBone(poseForTarget(targetId), boneName)
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            syncSelectedKeyframeWithPose(next)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun applyPosePreset(preset: PosePreset, avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val next = AvatarPoser.applyPreset(
            preset,
            mirrorSymmetry = poseForTarget(targetId).mirrorSymmetry,
        )
        writePoseForTarget(targetId, next)
        if (isSelfTarget(targetId)) {
            val currentTimeline = timelineStateFlow.value
            if (currentTimeline.selectedKeyframeId != null) {
                timelineStateFlow.value = currentTimeline.copy(selectedKeyframeId = null, isPlaying = false)
            }
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /** Reset bone pose and spatial offset for only [avatarId] (or the currently active target). */
    override fun resetTargetAvatar(avatarId: UUID?) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val targetId = resolvedTargetId(avatarId)
        val _ = footGroundAnchorsByTarget.remove(targetId)
        syncGroundedFeetForActiveTarget()
        if (isSelfTarget(targetId)) {
            poseState.value = AvatarPoseState.INACTIVE
            timelineStateFlow.value = AvatarPoseTimelineState.EMPTY
        }
        multiPoseState.update { current ->
            current.copy(
                poses = current.poses - targetId,
                spatialOffsets = current.spatialOffsets - targetId,
            )
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /** Reset all staged avatars (self and all nearby avatars) and clear spatial offsets. */
    override fun resetAllAvatars() {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        footGroundAnchorsByTarget.clear()
        syncGroundedFeetForActiveTarget()
        poseState.value = AvatarPoseState.INACTIVE
        timelineStateFlow.value = AvatarPoseTimelineState.EMPTY
        multiPoseState.value = MultiAvatarPoseState.EMPTY
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun resetAvatarPose() {
        resetAllAvatars()
    }

    override fun restoreAvatarPose(
        state: AvatarPoseState,
        timelineState: AvatarPoseTimelineState?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        writePoseForTarget(selfKey(), state)
        if (timelineState != null) {
            timelineStateFlow.value = timelineState.copy(isPlaying = false)
        } else {
            syncSelectedKeyframeWithPose(state)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun restoreMultiAvatarPoseState(
        multiState: MultiAvatarPoseState,
        selfPose: AvatarPoseState,
        timelineState: AvatarPoseTimelineState?,
    ) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        poseState.value = selfPose
        multiPoseState.value = multiState
        if (timelineState != null) {
            timelineStateFlow.value = timelineState.copy(isPlaying = false)
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun undoAvatarPose(): Boolean {
        pendingDragBaseline = null
        val restored = history.undo() ?: return false
        poseState.value = restored.pose
        multiPoseState.value = restored.multiPose
        timelineStateFlow.value = restored.timeline.copy(isPlaying = false)
        syncHistoryFlags()
        return true
    }

    override fun redoAvatarPose(): Boolean {
        pendingDragBaseline = null
        val restored = history.redo() ?: return false
        poseState.value = restored.pose
        multiPoseState.value = restored.multiPose
        timelineStateFlow.value = restored.timeline.copy(isPlaying = false)
        syncHistoryFlags()
        return true
    }

    /** Save all currently staged avatars as a reusable role-based [GroupPosePreset]. */
    override fun saveCurrentGroupPosePreset(
        name: String,
        participantOrder: List<UUID>?,
    ): GroupPosePreset? {
        val clean = name.trim().take(32)
        if (clean.isEmpty()) return null
        val currentMulti = multiPoseState.value
        val selfId = selfKey()
        val stagedIds = LinkedHashSet<UUID>()
        if (participantOrder != null) {
            for (id in participantOrder) {
                val pose = poseForTarget(id)
                val offset = currentMulti.spatialOffsetFor(id)
                if ((pose.enabled && pose.activeBoneCount > 0) || !offset.isZero) {
                    val _ = stagedIds.add(id)
                }
            }
        }
        if (poseState.value.enabled && poseState.value.activeBoneCount > 0) {
            val _ = stagedIds.add(selfId)
        }
        val _ = stagedIds.addAll(currentMulti.stagedAvatarIds)
        if (stagedIds.isEmpty()) return null

        val ordered = stagedIds.toList()
        val anchorOffset = currentMulti.spatialOffsetFor(ordered.first())
        val slots = ordered.mapIndexed { idx, id ->
            val pose = poseForTarget(id)
            val rawOffset = currentMulti.spatialOffsetFor(id)
            val relativeOffset = if (idx == 0) {
                AvatarSpatialOffset(yawDeg = rawOffset.yawDeg).clamped()
            } else {
                AvatarSpatialOffset(
                    deltaX = rawOffset.deltaX - anchorOffset.deltaX,
                    deltaY = rawOffset.deltaY - anchorOffset.deltaY,
                    deltaZ = rawOffset.deltaZ - anchorOffset.deltaZ,
                    yawDeg = rawOffset.yawDeg,
                ).clamped()
            }
            GroupPoseSlotPreset(
                slotIndex = idx,
                roleLabel = "Slot ${idx + 1}",
                rotations = pose.rotations,
                positions = pose.positions,
                spatialOffset = relativeOffset,
            )
        }
        val newPreset = GroupPosePreset(
            id = UUID.randomUUID().toString().take(8),
            name = clean,
            slots = slots,
            builtIn = false,
        )
        val updated = (
            customGroupPosePresets.value.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset
            ).takeLast(16)
        customGroupPosePresets.value = updated
        saveCustomGroupPresetsJson(AvatarPoser.serializeGroupPresets(updated))
        return newPreset
    }

    /**
     * Apply a role-based [GroupPosePreset] to [slotAssignments] (ordered avatar UUIDs for Slot 1..N)
     * as a single undoable edit.
     */
    override fun applyGroupPosePreset(
        preset: GroupPosePreset,
        slotAssignments: List<UUID>,
    ) {
        if (preset.slots.isEmpty() || slotAssignments.isEmpty()) return
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val currentMulti = multiPoseState.value
        val nextPoses = HashMap(currentMulti.poses)
        val nextOffsets = HashMap(currentMulti.spatialOffsets)
        val count = minOf(preset.slots.size, slotAssignments.size)
        for (i in 0 until count) {
            val slot = preset.slots[i]
            val targetId = if (isSelfTarget(slotAssignments[i])) selfKey() else slotAssignments[i]
            val slotPose = AvatarPoseState(
                enabled = slot.rotations.isNotEmpty() || slot.positions.isNotEmpty(),
                mirrorSymmetry = poseForTarget(targetId).mirrorSymmetry,
                rotations = slot.rotations.mapValues { it.value.clamped() },
                positions = slot.positions.mapValues { (bone, pos) ->
                    pos.clamped(BonePositionOffset.maxOffsetMetersForBone(bone))
                },
                activePresetName = preset.name,
            )
            if (isSelfTarget(targetId)) {
                poseState.value = slotPose
            }
            if (slotPose.enabled && slotPose.activeBoneCount > 0) {
                nextPoses[targetId] = slotPose
            } else {
                val _ = nextPoses.remove(targetId)
            }
            val clampedOffset = slot.spatialOffset.clamped()
            if (clampedOffset.isZero) {
                val _ = nextOffsets.remove(targetId)
            } else {
                nextOffsets[targetId] = clampedOffset
            }
        }
        multiPoseState.value = currentMulti.copy(
            poses = nextPoses,
            spatialOffsets = nextOffsets,
        )
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun deleteCustomGroupPosePreset(id: String) {
        val updated = customGroupPosePresets.value.filterNot { it.id == id }
        customGroupPosePresets.value = updated
        saveCustomGroupPresetsJson(AvatarPoser.serializeGroupPresets(updated))
    }

    /**
     * End current live alignment scope. Saved presets and the legacy self pose/timeline remain
     * local drafts, but resident-keyed overrides, foot ground anchors, grounded-foot indicators,
     * and history must not follow another scene.
     */
    fun clearLiveAlignmentScope() {
        multiPoseState.value = MultiAvatarPoseState.EMPTY
        footGroundAnchorsByTarget.clear()
        syncGroundedFeetForActiveTarget()
        clearAvatarPoseHistory()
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
    override fun addTimelineKeyframe(
        timeSec: Float?,
        label: String?,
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

        writeSelfPose(currentPose)
        timelineStateFlow.value = updatedTimeline
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
        return newKf
    }

    /** Duplicate the currently selected (or last) keyframe at `timeSec + offsetSec` (clamped to 60s). */
    override fun duplicateSelectedTimelineKeyframe(
        offsetSec: Float,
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

        writeSelfPose(copyKf.pose)
        timelineStateFlow.value = updatedTimeline
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
        return copyKf
    }

    /** Move keyframe [keyframeId] to [newTimeSec] (clamped to `[0, 60]`) as one undoable edit. */
    override fun moveTimelineKeyframe(keyframeId: String, newTimeSec: Float) {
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
    override fun deleteTimelineKeyframe(keyframeId: String) {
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
            writeSelfPose(
                nextSelected.pose.copy(
                    enabled = true,
                    mirrorSymmetry = poseState.value.mirrorSymmetry,
                ),
            )
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    /** Select keyframe [keyframeId], move playhead to it, and load its pose for live editing. */
    override fun selectTimelineKeyframe(keyframeId: String) {
        val kf = timelineStateFlow.value.keyframes.firstOrNull { it.id == keyframeId } ?: return
        timelineStateFlow.update {
            it.copy(
                playheadSec = kf.timeSec,
                selectedKeyframeId = kf.id,
                isPlaying = false,
            )
        }
        writeSelfPose(
            kf.pose.copy(
                enabled = true,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
            ),
        )
    }

    /** Scrub the timeline playhead to [timeSec] and preview the SLERP-interpolated pose live. */
    override fun scrubTimeline(timeSec: Float) {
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
        writeSelfPose(
            AvatarPoseTimelineEvaluator.samplePoseAt(
                timeline = updatedTimeline,
                timeSec = clamped,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
                enabled = true,
            ),
        )
    }

    /** Start or pause live timeline playback on the local avatar. */
    override fun setTimelinePlaying(playing: Boolean) {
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
            writeSelfPose(
                AvatarPoseTimelineEvaluator.samplePoseAt(
                    timeline = updated,
                    timeSec = nextPlayhead,
                    mirrorSymmetry = poseState.value.mirrorSymmetry,
                    enabled = true,
                ),
            )
        }
    }

    /** Advance active timeline playback by [deltaSec] and update the live avatar pose via SLERP. */
    override fun stepTimelinePlayback(deltaSec: Float) {
        val currentTimeline = timelineStateFlow.value
        if (!currentTimeline.isPlaying || !currentTimeline.hasMultiKeyframeTrack) return
        val (nextTime, stillPlaying) = AvatarPoseTimelineEvaluator.advancePlayhead(currentTimeline, deltaSec)
        val updated = currentTimeline.copy(
            playheadSec = nextTime,
            isPlaying = stillPlaying,
        )
        timelineStateFlow.value = updated
        writeSelfPose(
            AvatarPoseTimelineEvaluator.samplePoseAt(
                timeline = updated,
                timeSec = nextTime,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
                enabled = true,
            ),
        )
    }

    override fun setTimelineLoopEnabled(enabled: Boolean) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        timelineStateFlow.update { it.copy(loopEnabled = enabled).normalized() }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun setTimelineSeamlessLoopBlend(enabled: Boolean) {
        val before = pendingDragBaseline ?: currentSnapshot()
        pendingDragBaseline = null
        val updated = timelineStateFlow.value.copy(seamlessLoopBlend = enabled).normalized()
        timelineStateFlow.value = updated
        if (updated.hasMultiKeyframeTrack) {
            writeSelfPose(
                AvatarPoseTimelineEvaluator.samplePoseAt(
                    timeline = updated,
                    timeSec = updated.playheadSec,
                    mirrorSymmetry = poseState.value.mirrorSymmetry,
                    enabled = poseState.value.enabled,
                ),
            )
        }
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun setTimelineLoopBounds(loopInSec: Float, loopOutSec: Float) {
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

    override fun clearTimeline() {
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
    override fun applyProcessedMocapClip(result: MocapProcessResult) {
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
        writeSelfPose(
            firstKf.pose.copy(
                enabled = true,
                mirrorSymmetry = poseState.value.mirrorSymmetry,
                activePresetName = null,
            ),
        )
        val after = currentSnapshot()
        if (after != before) {
            history.recordTransition(before, after)
            syncHistoryFlags()
        }
    }

    override fun saveCurrentPosePreset(name: String) {
        val clean = name.trim().take(32)
        val current = activeTargetPoseState()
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

    override fun deleteCustomPosePreset(id: String) {
        val updated = customPosePresets.value.filterNot { it.id == id }
        customPosePresets.value = updated
        saveCustomPresetsJson(AvatarPoser.serializePresets(updated))
    }

    /**
     * Compile the active multi-keyframe timeline when 2+ keyframes exist, or the current static
     * [AvatarPoseState] when 0 or 1 keyframes exist, into validated Second Life binary `.anim`
     * v1.0 bytes ready for grid upload or local SAF export.
     */
    override fun compileCurrentPoseAnim(
        options: PoseAnimExportOptions,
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
    override fun applyCapturedPoseLandmarks(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        options: PoseRetargetOptions,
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
            writeSelfPose(nextPose)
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
    override fun applyCapturedFaceFrame(
        frame: FaceCaptureFrame,
        options: FaceRetargetOptions,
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
            writeSelfPose(nextPose)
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
    override fun finishPublishedPoseUpload(assetId: UUID, playInWorld: Boolean) {
        completePublishedPoseUpload(
            assetId = assetId,
            playInWorld = playInWorld,
            onPlayAnimation = onPlayPublishedAnimation,
        )
    }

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
