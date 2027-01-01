package app.linkpoint.viewer

import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AvatarLimbIkSolver
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.MocapProcessOptions
import app.linkpoint.core.scene.MocapRawSample
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerHostAvatarPoserControllerTest {

    private fun newController(): Pair<ViewerHostAvatarPoserController, MutableStateFlow<AvatarPoseState>> {
        val state = MutableStateFlow(AvatarPoseState.INACTIVE)
        val presets = MutableStateFlow<List<PosePreset>>(emptyList())
        val controller = ViewerHostAvatarPoserController(
            poseState = state,
            customPosePresets = presets,
            saveCustomPresetsJson = {},
        )
        return controller to state
    }

    @Test
    fun capturedPoseLandmarksRecordSingleUndoableTransition() {
        val (controller, state) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = -10f, yawDeg = 12f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val beforeCapture = state.value

        val raisedArmLandmarks = mapOf(
            BodyLandmarkType.LEFT_HIP to BodyLandmark3D(0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_HIP to BodyLandmark3D(-0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(-0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_ELBOW to BodyLandmark3D(0.18f, -0.78f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_WRIST to BodyLandmark3D(0.18f, -1.03f, 0.0f, 0.95f),
        )

        val result = controller.applyCapturedPoseLandmarks(raisedArmLandmarks)
        assertTrue(result.updatedBones.isNotEmpty())
        assertTrue(state.value.enabled)
        assertTrue(controller.canUndo.value)
        assertTrue(
            "Expected mShoulderLeft roll to reflect raised arm",
            (state.value.rotations["mShoulderLeft"]?.rollDeg ?: 0f) > 60f,
        )

        // Single undo reverts the entire multi-joint capture in one tap
        assertTrue(controller.undoAvatarPose())
        assertEquals(beforeCapture, state.value)
        assertTrue(controller.canRedo.value)

        // Redo restores the captured pose
        assertTrue(controller.redoAvatarPose())
        assertTrue((state.value.rotations["mShoulderLeft"]?.rollDeg ?: 0f) > 60f)
    }

    @Test
    fun compileCurrentPoseAnimProducesValidDecodableAnimV1() {
        val (controller, _) = newController()
        controller.applyPosePreset(AvatarPoser.BUILT_IN_PRESETS.first())

        val compiled = controller.compileCurrentPoseAnim(
            PoseAnimExportOptions(priority = 5, loop = true, easeInSec = 0.25f, easeOutSec = 0.25f),
        )
        assertTrue(compiled.animBytes.isNotEmpty())
        val decoded = AnimDecoder.decode(compiled.animBytes)
        assertEquals(5, decoded.basePriority)
        assertTrue(decoded.loop)
        assertEquals(compiled.jointCount, decoded.joints.size)
    }

    @Test
    fun completePublishedPoseUploadDisablesLocalPreviewAndPlaysInWorld() {
        val (controller, state) = newController()
        controller.applyPosePreset(AvatarPoser.BUILT_IN_PRESETS.first())
        assertTrue(state.value.enabled)

        val uploadedId = UUID.randomUUID()
        val playedIds = ArrayList<UUID>()

        controller.completePublishedPoseUpload(
            assetId = uploadedId,
            playInWorld = true,
            onPlayAnimation = { playedIds += it },
        )

        assertFalse("Local selfPoserOverrides must be disabled when playing uploaded animation", state.value.enabled)
        assertEquals(listOf(uploadedId), playedIds)
    }

    @Test
    fun localJsonPresetsRemainBackwardCompatible() {
        val state = MutableStateFlow(AvatarPoseState.INACTIVE)
        val presets = MutableStateFlow<List<PosePreset>>(emptyList())
        var savedJson = ""
        val controller = ViewerHostAvatarPoserController(
            poseState = state,
            customPosePresets = presets,
            saveCustomPresetsJson = { savedJson = it },
        )

        controller.applyPosePreset(AvatarPoser.BUILT_IN_PRESETS.first())
        controller.saveCurrentPosePreset("Studio Portrait")
        assertEquals(1, presets.value.size)
        val parsed = AvatarPoser.parsePresets(savedJson)
        assertEquals(1, parsed.size)
        assertEquals("Studio Portrait", parsed.first().name)
    }

    @Test
    fun capturedFaceFrameMergesOntoBodyPoseAndSupportsUndoRedo() {
        val (controller, state) = newController()
        controller.applyPosePreset(AvatarPoser.BUILT_IN_PRESETS.first())
        val beforeFace = state.value
        val existingShoulder = beforeFace.rotations["mShoulderRight"]

        val faceFrame = FaceCaptureFrame(
            blendshapes = mapOf(
                "mouthSmileLeft" to 0.9f,
                "mouthSmileRight" to 0.9f,
                "jawOpen" to 0.5f,
                "eyeBlinkLeft" to 0.95f,
            ),
            headEulerDeg = FaceHeadEulerDeg(pitchDeg = -6f, yawDeg = 10f, rollDeg = 4f),
        )
        val result = controller.applyCapturedFaceFrame(
            frame = faceFrame,
            options = FaceRetargetOptions(mirrorCamera = true),
        )

        assertTrue(result.updatedBones.isNotEmpty())
        assertTrue(state.value.enabled)
        assertEquals("Body limb rotation must be preserved", existingShoulder, state.value.rotations["mShoulderRight"])
        assertTrue("Mirrored left blink should close right eyelid", (state.value.rotations["mFaceEyeLidUpperRight"]?.pitchDeg ?: 0f) > 15f)
        assertTrue("Smile should populate Bento lip corner position offset", (state.value.positions["mFaceLipCornerLeft"]?.z ?: 0f) > 0.004f)
        assertTrue(controller.canUndo.value)

        // Single undo reverts face capture back to body preset
        assertTrue(controller.undoAvatarPose())
        assertEquals(beforeFace, state.value)
        assertTrue(state.value.positions.isEmpty())
        assertTrue(controller.canRedo.value)

        // Redo restores both facial rotations and position offsets
        assertTrue(controller.redoAvatarPose())
        assertTrue((state.value.positions["mFaceLipCornerLeft"]?.z ?: 0f) > 0.004f)
        assertEquals(existingShoulder, state.value.rotations["mShoulderRight"])
    }

    @Test
    fun undoBoneEditPreservesMirrorSymmetryToggledBetweenEdits() {
        val (controller, state) = newController()
        val firstRot = BoneRotationDeg(pitchDeg = 10f, yawDeg = 0f, rollDeg = 0f)
        val secondRot = BoneRotationDeg(pitchDeg = 5f, yawDeg = 15f, rollDeg = 25f)

        controller.setAvatarPoseBone("mHead", firstRot)
        controller.commitAvatarPoseEdit()
        assertFalse(state.value.mirrorSymmetry)
        assertEquals(firstRot, state.value.rotations["mHead"])

        // Toggle mirror symmetry outside history, then edit a mirrored bone.
        controller.setAvatarPoserMirror(true)
        assertTrue(state.value.mirrorSymmetry)

        controller.setAvatarPoseBone("mShoulderLeft", secondRot)
        controller.commitAvatarPoseEdit()
        assertEquals(secondRot, state.value.rotations["mShoulderLeft"])
        assertEquals(
            BoneRotationDeg(pitchDeg = 5f, yawDeg = -15f, rollDeg = -25f),
            state.value.rotations["mShoulderRight"],
        )

        // Undo reverts only the second bone edit and keeps mirrorSymmetry enabled.
        assertTrue(controller.undoAvatarPose())
        assertTrue("Undo must preserve mirrorSymmetry toggled before the second edit", state.value.mirrorSymmetry)
        assertEquals(firstRot, state.value.rotations["mHead"])
        assertFalse("Second bone edit should be reverted", "mShoulderLeft" in state.value.rotations)
        assertFalse("Mirrored twin bone edit should be reverted", "mShoulderRight" in state.value.rotations)

        // Second undo restores the snapshot prior to toggling mirrorSymmetry.
        assertTrue(controller.undoAvatarPose())
        assertFalse(state.value.mirrorSymmetry)
        assertEquals(firstRot, state.value.rotations["mHead"])

        // Redo walks forward through both states.
        assertTrue(controller.redoAvatarPose())
        assertTrue(state.value.mirrorSymmetry)
        assertFalse("mShoulderLeft" in state.value.rotations)
        assertTrue(controller.redoAvatarPose())
        assertTrue(state.value.mirrorSymmetry)
        assertEquals(secondRot, state.value.rotations["mShoulderLeft"])
    }

    @Test
    fun undoBoneEditPreservesPoserEnabledToggledBetweenEdits() {
        val (controller, state) = newController()
        val firstRot = BoneRotationDeg(pitchDeg = 12f, yawDeg = 0f, rollDeg = 0f)
        val secondRot = BoneRotationDeg(pitchDeg = 0f, yawDeg = 18f, rollDeg = 0f)

        controller.setAvatarPoseBone("mHead", firstRot)
        controller.commitAvatarPoseEdit()
        assertTrue(state.value.enabled)

        // Disable poser outside history, then perform a second bone edit (which re-enables poser).
        controller.setAvatarPoserEnabled(false)
        assertFalse(state.value.enabled)

        controller.setAvatarPoseBone("mNeck", secondRot)
        controller.commitAvatarPoseEdit()
        assertTrue(state.value.enabled)
        assertEquals(secondRot, state.value.rotations["mNeck"])

        // Undo reverts only the second bone edit and restores the disabled state from before it.
        assertTrue(controller.undoAvatarPose())
        assertFalse("Undo must restore enabled=false state from before the second edit", state.value.enabled)
        assertEquals(firstRot, state.value.rotations["mHead"])
        assertFalse("Second bone edit should be reverted", "mNeck" in state.value.rotations)

        // Second undo restores the prior snapshot where enabled was true.
        assertTrue(controller.undoAvatarPose())
        assertTrue(state.value.enabled)
        assertEquals(firstRot, state.value.rotations["mHead"])
    }

    @Test
    fun timelineKeyframesCrudScrubPlaybackAndUndoRedo() {
        val (controller, state) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val kf0 = controller.addTimelineKeyframe(timeSec = 0f)
        assertEquals(1, controller.timelineState.value.keyframes.size)

        val kf1 = controller.addTimelineKeyframe(timeSec = 1.0f)
        assertEquals(2, controller.timelineState.value.keyframes.size)
        assertEquals(kf1.id, controller.timelineState.value.selectedKeyframeId)
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 0f, yawDeg = 40f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()

        // Scrubbing midway interpolates yaw to ~20 deg without mutating keyframes
        controller.scrubTimeline(0.5f)
        assertEquals(20f, state.value.rotations["mHead"]?.yawDeg ?: 0f, 1.0f)
        assertEquals(0.5f, controller.timelineState.value.playheadSec, 1e-4f)

        // Selecting kf1 and editing a bone syncs the edit into kf1
        controller.selectTimelineKeyframe(kf1.id)
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 0f, yawDeg = 60f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        assertEquals(
            60f,
            controller.timelineState.value.keyframes.last().pose.rotations["mHead"]?.yawDeg ?: 0f,
            1e-3f,
        )

        // Duplicate, move, and delete
        val dup = controller.duplicateSelectedTimelineKeyframe(offsetSec = 0.5f)
        assertTrue(dup != null)
        assertEquals(3, controller.timelineState.value.keyframes.size)
        controller.moveTimelineKeyframe(dup!!.id, 2.0f)
        assertEquals(2.0f, controller.timelineState.value.durationSec, 1e-3f)

        // Loop playback advances and wraps
        controller.setTimelineLoopEnabled(true)
        controller.setTimelineLoopBounds(0.0f, 2.0f)
        controller.setTimelineSeamlessLoopBlend(true)
        controller.setTimelinePlaying(true)
        controller.scrubTimeline(1.8f)
        controller.setTimelinePlaying(true)
        controller.stepTimelinePlayback(0.5f)
        assertTrue(controller.timelineState.value.isPlaying)
        assertEquals(0.3f, controller.timelineState.value.playheadSec, 0.02f)

        // Non-loop playback stops at duration
        controller.setTimelineLoopEnabled(false)
        controller.scrubTimeline(1.9f)
        controller.setTimelinePlaying(true)
        controller.stepTimelinePlayback(0.5f)
        assertFalse(controller.timelineState.value.isPlaying)
        assertEquals(2.0f, controller.timelineState.value.playheadSec, 1e-3f)

        // Delete keyframe and undo restores it
        controller.deleteTimelineKeyframe(dup.id)
        assertEquals(2, controller.timelineState.value.keyframes.size)
        assertTrue(controller.undoAvatarPose())
        assertEquals(3, controller.timelineState.value.keyframes.size)
        assertTrue(controller.timelineState.value.keyframes.any { it.id == kf0.id })
    }

    @Test
    fun compileCurrentPoseAnimCompilesMultiKeyframeTimeline() {
        val (controller, _) = newController()
        controller.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(timeSec = 0f)

        controller.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = 45f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(timeSec = 1.0f)

        controller.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = 10f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(timeSec = 2.0f)

        val compiled = controller.compileCurrentPoseAnim(
            PoseAnimExportOptions(priority = 5, loop = true, easeInSec = 0.2f, easeOutSec = 0.2f),
        )
        assertEquals(2.0f, compiled.durationSec, 1e-3f)
        val decoded = AnimDecoder.decode(compiled.animBytes)
        assertEquals(5, decoded.basePriority)
        assertTrue(decoded.loop)
        val shoulderJoint = decoded.joints.first { it.name == "mShoulderLeft" }
        assertTrue(
            "Expected multi-keyframe animation for mShoulderLeft, got ${shoulderJoint.rotations.size}",
            shoulderJoint.rotations.size >= 3,
        )
    }

    @Test
    fun applyRecordedMocapClipSmoothsDecimatesAndRevertsInSingleUndo() {
        val (controller, state) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 5f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val poseBefore = state.value

        val samples = (0..30).map { idx ->
            val t = idx * 0.05f
            val angle = kotlin.math.sin(t * 2.0).toFloat() * 35f
            MocapRawSample(
                timeSec = t,
                pose = AvatarPoseState(
                    enabled = true,
                    rotations = mapOf("mShoulderLeft" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = angle)),
                ),
            )
        }

        val processed = controller.applyRecordedMocapClip(
            samples = samples,
            options = MocapProcessOptions(seamlessLoopBlend = true),
        )
        assertTrue(processed.keyframes.size >= 2)
        assertTrue(processed.keyframes.size < samples.size)
        assertEquals(processed.keyframes.size, controller.timelineState.value.keyframes.size)
        assertTrue(state.value.enabled)
        assertTrue(controller.canUndo.value)

        // Single undo reverts the entire imported mocap clip
        assertTrue(controller.undoAvatarPose())
        assertEquals(poseBefore, state.value)
        assertTrue(controller.timelineState.value.keyframes.isEmpty())
    }

    @Test
    fun multiAvatarTargetingSupportsPerAvatarBoneAndSpatialOffsetsWithUndoRedo() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val presets = MutableStateFlow<List<PosePreset>>(emptyList())
        val groupPresets = MutableStateFlow<List<GroupPosePreset>>(emptyList())
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = presets,
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            customGroupPosePresets = groupPresets,
            saveCustomGroupPresetsJson = {},
            selfAvatarIdProvider = { selfId },
        )

        // Pose self first
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 10f, yawDeg = 5f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        assertEquals(10f, selfState.value.rotations["mHead"]?.pitchDeg ?: 0f, 1e-3f)

        // Switch to partner and pose + nudge spatial offset (clamped to ±5.0m)
        controller.selectTargetAvatar(partnerId)
        controller.setAvatarPoseBone("mChest", BoneRotationDeg(pitchDeg = 0f, yawDeg = 25f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        controller.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 9.0f, deltaY = -7.0f, deltaZ = 0.5f, yawDeg = 45f))
        controller.commitAvatarPoseEdit()

        assertEquals(AvatarSpatialOffset.MAX_TRANSLATION_METERS, multiState.value.spatialOffsetFor(partnerId).deltaX, 1e-3f)
        assertEquals(-AvatarSpatialOffset.MAX_TRANSLATION_METERS, multiState.value.spatialOffsetFor(partnerId).deltaY, 1e-3f)
        assertEquals(25f, multiState.value.poseFor(partnerId).rotations["mChest"]?.yawDeg ?: 0f, 1e-3f)
        assertEquals(2, multiState.value.stagedAvatarCount)
        // Self pose remains untouched
        assertEquals(10f, selfState.value.rotations["mHead"]?.pitchDeg ?: 0f, 1e-3f)

        // Undo reverts partner spatial offset
        assertTrue(controller.undoAvatarPose())
        assertTrue(multiState.value.spatialOffsetFor(partnerId).isZero)
        assertEquals(25f, multiState.value.poseFor(partnerId).rotations["mChest"]?.yawDeg ?: 0f, 1e-3f)

        // Redo restores partner spatial offset
        assertTrue(controller.redoAvatarPose())
        assertEquals(AvatarSpatialOffset.MAX_TRANSLATION_METERS, multiState.value.spatialOffsetFor(partnerId).deltaX, 1e-3f)

        // Reset target clears partner only; Reset All clears everyone
        controller.resetTargetAvatar()
        assertFalse(multiState.value.poses.containsKey(partnerId))
        assertTrue(multiState.value.spatialOffsetFor(partnerId).isZero)
        assertEquals(10f, selfState.value.rotations["mHead"]?.pitchDeg ?: 0f, 1e-3f)

        controller.resetAllAvatars()
        assertEquals(0, multiState.value.stagedAvatarCount)
        assertFalse(selfState.value.enabled)
    }

    @Test
    fun selfTimelineScrubUpdatesMirroredPoseWithoutChangingSpatialOffset() {
        val selfId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            selfAvatarIdProvider = { selfId },
        )
        controller.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 1f))
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 10f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val first = controller.addTimelineKeyframe(0f)
        val _ = controller.addTimelineKeyframe(2f)
        controller.resetAvatarPoseBone("mHead")
        controller.setAvatarPoseBone("mChest", BoneRotationDeg(pitchDeg = 20f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        controller.selectTimelineKeyframe(first.id)
        assertEquals(selfState.value, multiState.value.poseFor(selfId))
        assertTrue(multiState.value.poseFor(selfId).rotations.containsKey("mHead"))
        controller.scrubTimeline(2f)
        assertEquals(selfState.value, multiState.value.poseFor(selfId))
        assertFalse(multiState.value.poseFor(selfId).rotations.containsKey("mHead"))
        assertEquals(1f, multiState.value.spatialOffsetFor(selfId).deltaX, 0f)
    }

    @Test
    fun liveAlignmentScopeResetClearsRemoteStateAndHistoryButKeepsSelfDraft() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            selfAvatarIdProvider = { selfId },
        )
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 10f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(0f)
        val selfDraft = selfState.value
        val timelineDraft = controller.timelineState.value
        controller.selectTargetAvatar(partnerId)
        controller.setAvatarPoseBone("mChest", BoneRotationDeg(pitchDeg = 10f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        controller.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 1f))
        controller.commitAvatarPoseEdit()
        controller.clearLiveAlignmentScope()
        assertEquals(MultiAvatarPoseState.EMPTY, multiState.value)
        assertEquals(selfDraft, selfState.value)
        assertEquals(timelineDraft, controller.timelineState.value)
        assertFalse(controller.undoAvatarPose())
        assertFalse(controller.redoAvatarPose())
        assertEquals(1, multiState.value.stagedAvatarCountIncludingSelf(selfId, selfDraft))
        controller.selectTargetAvatar(partnerId)
        controller.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 1f))
        assertEquals(2, multiState.value.stagedAvatarCountIncludingSelf(selfId, selfDraft))
    }

    @Test
    fun quickAlignFaceTargetAndMatchHeightComputeLocalOffsets() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            selfAvatarIdProvider = { selfId },
        )

        controller.selectTargetAvatar(partnerId)
        controller.faceTargetAvatar(
            sourcePos = Vec3(10f, 10f, 25f),
            sourceBaseRot = Quat.IDENTITY,
            targetPos = Vec3(10f, 12f, 25f),
        )
        assertEquals(90f, multiState.value.spatialOffsetFor(partnerId).yawDeg, 1e-2f)

        controller.matchTargetHeight(
            sourcePos = Vec3(10f, 10f, 24.4f),
            targetPos = Vec3(10f, 12f, 25.0f),
        )
        assertEquals(0.6f, multiState.value.spatialOffsetFor(partnerId).deltaZ, 1e-3f)
    }

    @Test
    fun groupScenePresetsSerializeParseAndApplyToSlotAssignments() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val groupPresets = MutableStateFlow<List<GroupPosePreset>>(emptyList())
        var savedGroupJson = ""
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            customGroupPosePresets = groupPresets,
            saveCustomGroupPresetsJson = { savedGroupJson = it },
            selfAvatarIdProvider = { selfId },
        )

        // Apply built-in Couple Portrait to [selfId, partnerId]
        val couplePreset = AvatarPoser.BUILT_IN_GROUP_PRESETS.first { it.id == "couple_portrait" }
        controller.applyGroupPosePreset(couplePreset, listOf(selfId, partnerId))
        assertEquals(2, multiState.value.stagedAvatarCount)
        assertTrue(selfState.value.enabled)
        assertTrue(multiState.value.poseFor(partnerId).enabled)
        assertTrue(multiState.value.spatialOffsetFor(selfId).isZero)
        assertFalse(multiState.value.spatialOffsetFor(partnerId).isZero)

        // Save as custom group preset and verify JSON round-trip
        val saved = controller.saveCurrentGroupPosePreset("Sunset Duo", listOf(selfId, partnerId))
        assertTrue(saved != null)
        assertEquals(1, groupPresets.value.size)
        val parsed = AvatarPoser.parseGroupPresets(savedGroupJson)
        assertEquals(1, parsed.size)
        assertEquals("Sunset Duo", parsed.first().name)
        assertEquals(2, parsed.first().slots.size)

        // Delete custom group preset
        controller.deleteCustomGroupPosePreset(saved!!.id)
        assertTrue(groupPresets.value.isEmpty())
    }

    @Test
    fun restoreAvatarPoseRestoresClearedTimelineKeyframesPaused() {
        val (controller, poseState) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 18f, yawDeg = 6f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(0f)
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 32f, yawDeg = -8f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(1.5f)
        controller.setTimelinePlaying(true)
        assertTrue(controller.timelineState.value.isPlaying)

        val savedPose = poseState.value
        val savedTimeline = controller.timelineState.value
        assertEquals(2, savedTimeline.keyframes.size)

        controller.resetAvatarPose()
        assertTrue(controller.timelineState.value.keyframes.isEmpty())
        assertEquals(0, poseState.value.activeBoneCount)

        controller.restoreAvatarPose(savedPose, savedTimeline)
        assertEquals(savedPose, poseState.value)
        assertEquals(savedTimeline.keyframes, controller.timelineState.value.keyframes)
        assertEquals(savedTimeline.selectedKeyframeId, controller.timelineState.value.selectedKeyframeId)
        assertFalse("Restored timeline must not resume playback unexpectedly", controller.timelineState.value.isPlaying)
    }

    @Test
    fun restoreMultiAvatarPoseStateRestoresClearedTimelineKeyframesPaused() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            selfAvatarIdProvider = { selfId },
        )

        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 12f, yawDeg = 4f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(0f)
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 24f, yawDeg = 8f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val _ = controller.addTimelineKeyframe(1.0f)
        controller.setTimelinePlaying(true)

        controller.selectTargetAvatar(partnerId)
        controller.setAvatarPoseBone("mChest", BoneRotationDeg(pitchDeg = 10f, yawDeg = 0f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        controller.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 0.5f))

        val savedMulti = multiState.value
        val savedSelf = selfState.value
        val savedTimeline = controller.timelineState.value
        assertTrue(savedTimeline.isPlaying)
        assertEquals(2, savedTimeline.keyframes.size)

        controller.resetAllAvatars()
        assertTrue(controller.timelineState.value.keyframes.isEmpty())
        assertEquals(MultiAvatarPoseState.EMPTY, multiState.value)

        controller.restoreMultiAvatarPoseState(savedMulti, savedSelf, savedTimeline)
        assertEquals(savedMulti, multiState.value)
        assertEquals(savedSelf, selfState.value)
        assertEquals(savedTimeline.keyframes, controller.timelineState.value.keyframes)
        assertFalse("Restored multi-avatar timeline must not resume playback", controller.timelineState.value.isPlaying)
    }

    @Test
    fun setAvatarPoseBonesRecordsSingleUndoableTransactionForIkDrag() {
        val (controller, state) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = -8f, yawDeg = 5f, rollDeg = 0f))
        controller.commitAvatarPoseEdit()
        val beforeIk = state.value

        // Simulate multiple live IK drag frames followed by a single commit.
        controller.setAvatarPoseBones(
            mapOf(
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 12f, yawDeg = -10f, rollDeg = 20f),
                "mElbowLeft" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -25f),
            ),
        )
        controller.setAvatarPoseBones(
            mapOf(
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 18f, yawDeg = -15f, rollDeg = 35f),
                "mElbowLeft" to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -45f),
            ),
        )
        controller.commitAvatarPoseEdit()

        assertTrue(state.value.enabled)
        assertEquals(BoneRotationDeg(pitchDeg = 18f, yawDeg = -15f, rollDeg = 35f), state.value.rotations["mShoulderLeft"])
        assertEquals(BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -45f), state.value.rotations["mElbowLeft"])

        // Single undo reverts both shoulder and elbow back to pre-IK state.
        assertTrue(controller.undoAvatarPose())
        assertEquals(beforeIk, state.value)
        assertFalse("mShoulderLeft" in state.value.rotations)
        assertFalse("mElbowLeft" in state.value.rotations)

        // Single redo restores both shoulder and elbow atomically.
        assertTrue(controller.redoAvatarPose())
        assertEquals(BoneRotationDeg(pitchDeg = 18f, yawDeg = -15f, rollDeg = 35f), state.value.rotations["mShoulderLeft"])
        assertEquals(BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -45f), state.value.rotations["mElbowLeft"])
    }

    @Test
    fun footGroundingReSolvesLegsOnPelvisCrouchAndClearsOnReset() {
        val (controller, state) = newController()
        val initialLeftAnkle = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.LEFT_LEG, state.value)
        val initialRightAnkle = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.RIGHT_LEG, state.value)

        controller.setFootGrounded(IkLimb.LEFT_LEG, true)
        controller.setFootGrounded(IkLimb.RIGHT_LEG, true)
        assertEquals(setOf(IkLimb.LEFT_LEG, IkLimb.RIGHT_LEG), controller.groundedFeet.value)

        // Lower pelvis by 4.5cm (crouch within ±5cm bone offset bound); grounded legs should bend knees to keep ankles planted.
        controller.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(z = -0.045f))
        controller.commitAvatarPoseEdit()

        assertTrue("Left hip should be updated by grounding solver", "mHipLeft" in state.value.rotations)
        assertTrue("Left knee should be updated by grounding solver", "mKneeLeft" in state.value.rotations)
        assertTrue("Right hip should be updated by grounding solver", "mHipRight" in state.value.rotations)
        assertTrue("Right knee should be updated by grounding solver", "mKneeRight" in state.value.rotations)

        val crouchedLeftAnkle = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.LEFT_LEG, state.value)
        val crouchedRightAnkle = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.RIGHT_LEG, state.value)
        assertTrue(
            "Grounded left ankle should remain near anchor (drift=${(crouchedLeftAnkle - initialLeftAnkle).length()})",
            (crouchedLeftAnkle - initialLeftAnkle).length() < 0.04f,
        )
        assertTrue(
            "Grounded right ankle should remain near anchor (drift=${(crouchedRightAnkle - initialRightAnkle).length()})",
            (crouchedRightAnkle - initialRightAnkle).length() < 0.04f,
        )

        // Reset clears grounding locks and pose overrides.
        controller.resetAvatarPose()
        assertTrue(controller.groundedFeet.value.isEmpty())
        assertTrue(state.value.rotations.isEmpty())
        assertTrue(state.value.positions.isEmpty())
    }

    @Test
    fun liveAlignmentScopeResetClearsFootAnchorsAndStopsStaleLegIk() {
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        var currentSelfId: UUID? = selfId
        val selfState = MutableStateFlow(AvatarPoseState.INACTIVE)
        val multiState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
        val controller = ViewerHostAvatarPoserController(
            poseState = selfState,
            customPosePresets = MutableStateFlow(emptyList()),
            saveCustomPresetsJson = {},
            multiPoseState = multiState,
            selfAvatarIdProvider = { currentSelfId },
        )

        // Ground both feet on self, then ground a foot on a remote partner.
        controller.setFootGrounded(IkLimb.LEFT_LEG, true)
        controller.setFootGrounded(IkLimb.RIGHT_LEG, true)
        assertEquals(setOf(IkLimb.LEFT_LEG, IkLimb.RIGHT_LEG), controller.groundedFeet.value)

        controller.selectTargetAvatar(partnerId)
        controller.setFootGrounded(IkLimb.LEFT_LEG, true)
        assertEquals(setOf(IkLimb.LEFT_LEG), controller.groundedFeet.value)

        // Simulate logout / grid switch where selfAvatarIdProvider may return null during scope reset.
        currentSelfId = null
        controller.clearLiveAlignmentScope()
        assertTrue(
            "groundedFeet must be empty after clearLiveAlignmentScope",
            controller.groundedFeet.value.isEmpty(),
        )

        // Restore self identity (e.g. next session) and verify pelvis edits do not re-trigger stale leg IK.
        currentSelfId = selfId
        controller.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(z = -0.045f))
        controller.commitAvatarPoseEdit()
        assertTrue(controller.groundedFeet.value.isEmpty())
        assertFalse("Stale left hip IK must not apply after scope reset", "mHipLeft" in selfState.value.rotations)
        assertFalse("Stale left knee IK must not apply after scope reset", "mKneeLeft" in selfState.value.rotations)
        assertFalse("Stale right hip IK must not apply after scope reset", "mHipRight" in selfState.value.rotations)
        assertFalse("Stale right knee IK must not apply after scope reset", "mKneeRight" in selfState.value.rotations)

        // Re-selecting the previous remote avatar must also have no leaked foot anchors or leg IK.
        controller.selectTargetAvatar(partnerId)
        assertTrue(controller.groundedFeet.value.isEmpty())
        controller.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(z = -0.045f))
        controller.commitAvatarPoseEdit()
        val partnerPose = multiState.value.poseFor(partnerId)
        assertFalse("Stale partner left hip IK must not apply after scope reset", "mHipLeft" in partnerPose.rotations)
        assertFalse("Stale partner left knee IK must not apply after scope reset", "mKneeLeft" in partnerPose.rotations)

        // Re-grounding a foot after scope reset works cleanly with fresh anchors.
        controller.selectTargetAvatar(null)
        controller.setFootGrounded(IkLimb.LEFT_LEG, true)
        assertEquals(setOf(IkLimb.LEFT_LEG), controller.groundedFeet.value)
    }

    @Test
    fun flipAndSymmetrizeAndImportPoseRecordSingleUndoableTransitions() {
        val (controller, state) = newController()
        controller.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = -4f, yawDeg = 12f, rollDeg = 6f))
        controller.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 10f, yawDeg = 16f, rollDeg = 28f))
        controller.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(x = 0.02f, y = 0.08f, z = -0.25f))
        controller.commitAvatarPoseEdit()
        val baseline = state.value

        // Flip full pose
        controller.flipAvatarPose()
        assertEquals(BoneRotationDeg(pitchDeg = -4f, yawDeg = -12f, rollDeg = -6f), state.value.rotations["mHead"])
        assertEquals(BoneRotationDeg(pitchDeg = 10f, yawDeg = -16f, rollDeg = -28f), state.value.rotations["mShoulderRight"])
        assertFalse("mShoulderLeft" in state.value.rotations)
        assertEquals(BonePositionOffset(x = 0.02f, y = -0.08f, z = -0.25f), state.value.positions["mPelvis"])
        assertTrue(controller.undoAvatarPose())
        assertEquals(baseline, state.value)

        // Flip single joint
        controller.flipAvatarPoseBone("mShoulderLeft")
        assertEquals(BoneRotationDeg(pitchDeg = 10f, yawDeg = -16f, rollDeg = -28f), state.value.rotations["mShoulderRight"])
        assertEquals(baseline.rotations["mHead"], state.value.rotations["mHead"])
        assertTrue(controller.undoAvatarPose())
        assertEquals(baseline, state.value)

        // Symmetrize L -> R
        controller.symmetrizeAvatarPose(leftToRight = true)
        assertEquals(baseline.rotations["mShoulderLeft"], state.value.rotations["mShoulderLeft"])
        assertEquals(BoneRotationDeg(pitchDeg = 10f, yawDeg = -16f, rollDeg = -28f), state.value.rotations["mShoulderRight"])
        assertTrue(controller.undoAvatarPose())
        assertEquals(baseline, state.value)

        // Import pose
        val importedRot = mapOf("mChest" to BoneRotationDeg(pitchDeg = -12f, yawDeg = 5f, rollDeg = 0f))
        val importedPos = mapOf("mPelvis" to BonePositionOffset(x = 0f, y = 0f, z = -0.35f))
        controller.importAvatarPose(importedRot, importedPos, presetName = "Imported Chair")
        assertEquals("Imported Chair", state.value.activePresetName)
        assertEquals(importedRot, state.value.rotations)
        assertEquals(importedPos, state.value.positions)
        assertTrue(controller.undoAvatarPose())
        assertEquals(baseline, state.value)
        assertTrue(controller.redoAvatarPose())
        assertEquals(importedPos, state.value.positions)
    }
}
