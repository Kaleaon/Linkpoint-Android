package app.linkpoint.viewer.world

import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class ProjectedWorldLabelsRiggedAnchorTest {

    @Test
    fun riggedNonAnimeshAttachmentHoverTextAndChatBubblesAnchorToAvatarAndPosedBounds() {
        val store = SceneStore()
        val avPos = Vec3(12f, 2f, 4f)
        val av = SimObject(
            localId = 10L,
            fullId = UUID(11L, 10L),
            pcode = PCode.AVATAR,
            position = avPos,
            scale = Vec3(0.5f, 0.5f, 2.0f),
        )
        // Rigged mesh worn on Right Hand (slot 6) with large local offset and tiny raw scale.z.
        val riggedAttachId = UUID(11L, 20L)
        val riggedAttach = SimObject(
            localId = 20L,
            fullId = riggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.5f, -1.8f),
            scale = Vec3(0.1f, 0.1f, 0.1f),
            text = "Rigged Jacket",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Unrigged attachment on the same slot with the same offset must still follow bone + offset + raw scale.
        val unriggedAttachId = UUID(11L, 21L)
        val unriggedAttach = SimObject(
            localId = 21L,
            fullId = unriggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.5f, -1.8f),
            scale = Vec3(0.4f, 0.4f, 0.8f),
            text = "Unrigged Prop",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(av)
        store.putForTest(riggedAttach)
        store.putForTest(unriggedAttach)

        val ownerPose = AvatarRig.computePose(av.scale.z)
        val cameraPose = CameraPose(eye = Vec3(0f, 2f, 5f), center = Vec3(12f, 2f, 5f), up = Vec3(0f, 0f, 1f))
        val nowMs = 1_700_000_020_000L
        val utterances = mapOf(
            riggedAttachId to listOf(
                OverheadChatUtterance(1L, riggedAttachId, "Rigged Jacket", null, true, "Rigged says hi", ChatType.NORMAL, nowMs - 500L),
            ),
            unriggedAttachId to listOf(
                OverheadChatUtterance(2L, unriggedAttachId, "Unrigged Prop", null, true, "Unrigged says hi", ChatType.NORMAL, nowMs - 500L),
            ),
        )
        val posedHalfExtents = Vec3(0.45f, 0.35f, 1.15f)

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            nowNanos = 1_000_000_000L,
            avatarPoseProvider = { ownerPose },
            showChatBubbles = true,
            allowChatBubbles = true,
            showObjectChatBubbles = true,
            nowMs = nowMs,
            overheadChatUtterances = utterances,
            isRiggedProvider = { it.localId == riggedAttach.localId },
            riggedHalfExtentsProvider = { if (it.localId == riggedAttach.localId) posedHalfExtents else null },
        )

        val expectedRiggedHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + posedHalfExtents.z + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val expectedRiggedBubble = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + posedHalfExtents.z + 0.25f + 0.20f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!

        val riggedHover = labels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        val riggedBubble = labels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
        assertEquals(expectedRiggedHover.x, riggedHover.screenX, 0.5f)
        assertEquals(expectedRiggedHover.y, riggedHover.screenY, 0.5f)
        assertEquals(expectedRiggedBubble.x, riggedBubble.screenX, 0.5f)
        assertEquals(expectedRiggedBubble.y, riggedBubble.screenY, 0.5f)

        val (bonePos, boneRot) = ownerPose.attachmentTransform(unriggedAttach.attachmentPoint)
        val unriggedWorldPos = avPos + (bonePos + boneRot.rotate(unriggedAttach.position))
        val expectedUnriggedHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(unriggedWorldPos.x, unriggedWorldPos.y, unriggedWorldPos.z + 0.4f + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val unriggedHover = labels.first { it.localId == unriggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        assertEquals(expectedUnriggedHover.x, unriggedHover.screenX, 0.5f)
        assertEquals(expectedUnriggedHover.y, unriggedHover.screenY, 0.5f)

        // Null posed-extents fallback uses ownerAv.scale.z * 0.5f (1.0f), not raw obj.scale.z * 0.5f (0.05f).
        val fallbackLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            nowNanos = 1_000_000_000L,
            avatarPoseProvider = { ownerPose },
            isRiggedProvider = { it.localId == riggedAttach.localId },
            riggedHalfExtentsProvider = { null },
        )
        val expectedFallbackHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + (av.scale.z * 0.5f) + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val fallbackHover = fallbackLabels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        assertEquals(expectedFallbackHover.x, fallbackHover.screenX, 0.5f)
        assertEquals(expectedFallbackHover.y, fallbackHover.screenY, 0.5f)
    }

    @Test
    fun riggedWornAndRezzedAnimeshChildrenAnchorToAnimeshRootTransformAndPosedBoundsViaCoordinator() {
        val store = SceneStore()
        val avPos = Vec3(12f, -1f, 4f)
        val av = SimObject(
            localId = 100L,
            fullId = UUID(12L, 100L),
            pcode = PCode.AVATAR,
            position = avPos,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val wornAnimeshRoot = SimObject(
            localId = 101L,
            fullId = UUID(12L, 101L),
            parentId = av.localId,
            attachmentPoint = 2, // Skull
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(0f, 0.3f, 0.2f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        // Rigged worn Animesh child prim with a large local offset that must be ignored in favor of attachRoot.position.
        val wornAnimeshChild = SimObject(
            localId = 102L,
            fullId = UUID(12L, 102L),
            parentId = wornAnimeshRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 4.0f, -2.5f),
            scale = Vec3(0.6f, 0.6f, 0.6f),
            text = "Worn Animesh Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val rezzedAnimeshRootPos = Vec3(14f, 2f, 4f)
        val rezzedAnimeshRoot = SimObject(
            localId = 103L,
            fullId = UUID(12L, 103L),
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = rezzedAnimeshRootPos,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val rezzedAnimeshChild = SimObject(
            localId = 104L,
            fullId = UUID(12L, 104L),
            parentId = rezzedAnimeshRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0f, -3.0f, -1.5f),
            scale = Vec3(0.6f, 0.6f, 1.2f),
            text = "Rezzed Animesh Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(av)
        store.putForTest(wornAnimeshRoot)
        store.putForTest(wornAnimeshChild)
        store.putForTest(rezzedAnimeshRoot)
        store.putForTest(rezzedAnimeshChild)

        val ownerPose = AvatarRig.computePose(av.scale.z)
        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 5f), center = Vec3(12f, 0f, 5f), up = Vec3(0f, 0f, 1f))
        val wornExtents = Vec3(0.3f, 0.3f, 0.75f)
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = true
            showAvatarNameplateLabels = false
        }

        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 2_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { ownerPose },
            isRiggedProvider = { it.localId == wornAnimeshChild.localId || it.localId == rezzedAnimeshChild.localId },
            riggedHalfExtentsProvider = {
                when (it.localId) {
                    wornAnimeshChild.localId -> wornExtents
                    else -> null
                }
            },
        )

        val (bonePos, boneRot) = ownerPose.attachmentTransform(wornAnimeshRoot.attachmentPoint)
        val expectedWornWorldPos = avPos + (bonePos + boneRot.rotate(wornAnimeshRoot.position))
        val expectedWornPoint = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(expectedWornWorldPos.x, expectedWornWorldPos.y, expectedWornWorldPos.z + wornExtents.z + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val wornLabel = coordinator.projectedWorldLabels.value.first { it.localId == wornAnimeshChild.localId }
        assertEquals(expectedWornPoint.x, wornLabel.screenX, 0.5f)
        assertEquals(expectedWornPoint.y, wornLabel.screenY, 0.5f)

        // Rezzed rigged Animesh child with null posed extents anchors to animeshRoot worldPos + obj.scale.z * 0.5f.
        val expectedRezzedPoint = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(
                rezzedAnimeshRootPos.x,
                rezzedAnimeshRootPos.y,
                rezzedAnimeshRootPos.z + (rezzedAnimeshChild.scale.z * 0.5f) + 0.25f,
            ),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val rezzedLabel = coordinator.projectedWorldLabels.value.first { it.localId == rezzedAnimeshChild.localId }
        assertEquals(expectedRezzedPoint.x, rezzedLabel.screenX, 0.5f)
        assertEquals(expectedRezzedPoint.y, rezzedLabel.screenY, 0.5f)
    }
}
