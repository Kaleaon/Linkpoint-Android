package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProjectedWorldLabelsTypingTest {

    @Test
    fun avatarNameplateAppendsTypingCueWhenResidentIsTypingAndUpdatesCoordinator() {
        val selfId = UUID.randomUUID()
        val typingId = UUID.randomUUID()
        val idleId = UUID.randomUUID()
        val store = SceneStore()
        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = typingId, pcode = PCode.AVATAR, position = Vec3(10f, -1f, 2f)))
        store.putForTest(SimObject(localId = 3L, fullId = idleId, pcode = PCode.AVATAR, position = Vec3(10f, 1f, 2f)))

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(typingId to "Aria Vance", idleId to "Kai Lin")

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            localTypingPeerIds = setOf(typingId),
        )
        val typingLabel = labels.first { it.localId == 2L }
        val idleLabel = labels.first { it.localId == 3L }
        assertEquals("Aria Vance", typingLabel.text)
        assertTrue(
            "Typing avatar nameplate secondaryText should end with typing cue, got: ${typingLabel.secondaryText}",
            typingLabel.secondaryText?.endsWith(" · typing…") == true,
        )
        assertEquals("Kai Lin", idleLabel.text)
        assertFalse(
            "Idle avatar nameplate secondaryText should not end with typing cue",
            idleLabel.secondaryText?.endsWith(" · typing…") == true,
        )

        // When allowAvatarNames is false (RLVa @shownames=n / Privacy Shield) with X-Ray enabled,
        // typing cue must not appear on the anonymous pill.
        val reports = mapOf(
            2L to AvatarComplexityReport(typingId, 2L, score = 40_000, attachmentCount = 2, triangleEstimate = 10_000, isJellyDoll = false),
        )
        val hiddenLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = false,
            showComplexityXRay = true,
            avatarComplexityProvider = reports::get,
            localTypingPeerIds = setOf(typingId),
        )
        val hiddenTypingLabel = hiddenLabels.first { it.localId == 2L }
        assertFalse(hiddenTypingLabel.secondaryText?.endsWith(" · typing…") == true)

        // Coordinator detects typing start and stop transitions without camera/avatar movement.
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = true
        coordinator.allowAvatarNameplateLabels = true
        val t0 = 2_000_000_000L
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = t0,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            localTypingPeerIds = emptySet(),
        )
        assertFalse(
            coordinator.projectedWorldLabels.value.first { it.localId == 2L }.secondaryText?.endsWith(" · typing…") == true,
        )

        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = t0 + 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            localTypingPeerIds = setOf(typingId),
        )
        assertTrue(
            coordinator.projectedWorldLabels.value.first { it.localId == 2L }.secondaryText?.endsWith(" · typing…") == true,
        )
    }
}
