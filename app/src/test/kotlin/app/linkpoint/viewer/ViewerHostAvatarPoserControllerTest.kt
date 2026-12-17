package app.linkpoint.viewer

import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PosePreset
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
}
