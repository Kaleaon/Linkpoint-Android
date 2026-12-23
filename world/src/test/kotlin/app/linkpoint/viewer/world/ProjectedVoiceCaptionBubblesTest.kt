package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProjectedVoiceCaptionBubblesTest {

    @Test
    fun projectsOnScreenVoiceCaptionBubblesAndCapsAtFourPrioritizedByLiveAndIntensity() {
        val selfId = UUID.randomUUID()
        val store = SceneStore()
        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2f)))

        val speakerIds = List(6) { UUID.randomUUID() }
        // Place 5 speakers in front of camera, 1 behind camera (index 5).
        for (i in 0 until 5) {
            store.putForTest(
                SimObject(
                    localId = 10L + i,
                    fullId = speakerIds[i],
                    pcode = PCode.AVATAR,
                    position = Vec3(10f, -2f + i * 1f, 2f),
                ),
            )
        }
        store.putForTest(
            SimObject(
                localId = 15L,
                fullId = speakerIds[5],
                pcode = PCode.AVATAR,
                position = Vec3(-10f, 0f, 2f),
            ),
        )

        val nowMs = 10_000L
        val inputs = mapOf(
            speakerIds[0] to ProjectedVoiceCaptionInput(speakerIds[0], "Final quiet", nowMs - 2_000L, isFinal = true, intensity = 0.2f),
            speakerIds[1] to ProjectedVoiceCaptionInput(speakerIds[1], "Live loud", nowMs - 100L, isFinal = false, intensity = 0.95f),
            speakerIds[2] to ProjectedVoiceCaptionInput(speakerIds[2], "Live medium", nowMs - 200L, isFinal = false, intensity = 0.7f),
            speakerIds[3] to ProjectedVoiceCaptionInput(speakerIds[3], "Final recent", nowMs - 500L, isFinal = true, intensity = 0.6f),
            speakerIds[4] to ProjectedVoiceCaptionInput(speakerIds[4], "Final older", nowMs - 4_000L, isFinal = true, intensity = 0.1f),
            speakerIds[5] to ProjectedVoiceCaptionInput(speakerIds[5], "Behind camera", nowMs, isFinal = false, intensity = 1.0f),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { "Resident" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            showVoiceCaptionBubbles = true,
            allowVoiceCaptionBubbles = true,
            voiceCaptionInputs = inputs,
            nowMs = nowMs,
        )

        val voiceBubbles = labels.filter { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE }
        assertEquals(WorldLabelProjector.MAX_VISIBLE_VOICE_CAPTION_BUBBLES, voiceBubbles.size)
        val emittedIds = voiceBubbles.mapNotNull { it.avatarFullId }.toSet()
        // Behind-camera speaker and lowest-priority finalized speaker must be excluded.
        assertFalse(speakerIds[5] in emittedIds)
        assertFalse(speakerIds[4] in emittedIds)
        assertTrue(speakerIds[1] in emittedIds)
        assertTrue(speakerIds[2] in emittedIds)
        assertTrue(voiceBubbles.first { it.avatarFullId == speakerIds[1] }.isLiveVoice)
        assertFalse(voiceBubbles.first { it.avatarFullId == speakerIds[3] }.isLiveVoice)
    }

    @Test
    fun coordinatorGatesVoiceBubblesAndPrunesImmediatelyWhenDisallowed() {
        val selfId = UUID.randomUUID()
        val speakerId = UUID.randomUUID()
        val store = SceneStore()
        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = speakerId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))
        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(8f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))

        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = false
        coordinator.showVoiceCaptionBubbles = true
        coordinator.allowVoiceCaptionBubbles = true
        coordinator.voiceCaptionInputs = mapOf(
            speakerId to ProjectedVoiceCaptionInput(
                speakerId = speakerId,
                text = "Hello world",
                timestampMs = System.currentTimeMillis(),
                isFinal = false,
                intensity = 0.8f,
            ),
        )

        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { "Aria" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 2_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertEquals(
            1,
            coordinator.projectedWorldLabels.value.count { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE },
        )

        // Privacy Shield / @recvchat toggle prunes voice bubbles immediately without waiting for next frame.
        coordinator.allowVoiceCaptionBubbles = false
        assertTrue(
            coordinator.projectedWorldLabels.value.none { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE },
        )
    }
}
