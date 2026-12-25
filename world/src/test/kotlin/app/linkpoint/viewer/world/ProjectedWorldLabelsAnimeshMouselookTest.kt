package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class ProjectedWorldLabelsAnimeshMouselookTest {

    @Test
    fun `mouselook HIDE_HEAD_ONLY keeps hover text, chat bubbles, and script error badges visible on non-head worn Animesh while hiding head-slot Animesh and avatar rigged heads`() {
        val store = SceneStore()
        val selfUuid = UUID(9L, 50L)
        val headMeshId = UUID(9L, 100L)
        val avatarRiggedHeadUuid = UUID(9L, 51L)
        val animeshRootUuid = UUID(9L, 52L)
        val animeshChildUuid = UUID(9L, 53L)
        val headSlotAnimeshUuid = UUID(9L, 54L)

        val selfAv = SimObject(
            localId = 1L,
            fullId = selfUuid,
            pcode = PCode.AVATAR,
            position = Vec3(8f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val avatarRiggedHead = SimObject(
            localId = 601L,
            fullId = avatarRiggedHeadUuid,
            parentId = selfAv.localId,
            attachmentPoint = 40,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.15f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Avatar Head Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val animeshRoot = SimObject(
            localId = 602L,
            fullId = animeshRootUuid,
            parentId = selfAv.localId,
            attachmentPoint = 9,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.12f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Animesh Pet Root Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
            isAnimesh = true,
        )
        val animeshChild = SimObject(
            localId = 603L,
            fullId = animeshChildUuid,
            parentId = animeshRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.05f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Animesh Pet Child Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
            isAnimesh = false,
        )
        val headSlotAnimesh = SimObject(
            localId = 604L,
            fullId = headSlotAnimeshUuid,
            parentId = selfAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Skull Animesh Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
            isAnimesh = true,
        )

        store.putForTest(selfAv)
        store.putForTest(avatarRiggedHead)
        store.putForTest(animeshRoot)
        store.putForTest(animeshChild)
        store.putForTest(headSlotAnimesh)

        val nowMs = 1_700_000_020_000L
        val utterances = mapOf(
            avatarRiggedHeadUuid to listOf(
                OverheadChatUtterance(1L, avatarRiggedHeadUuid, "Avatar Head", null, true, "Avatar head chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            animeshRootUuid to listOf(
                OverheadChatUtterance(2L, animeshRootUuid, "Animesh Root", null, true, "Pet root chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            animeshChildUuid to listOf(
                OverheadChatUtterance(3L, animeshChildUuid, "Animesh Child", null, true, "Pet child chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            headSlotAnimeshUuid to listOf(
                OverheadChatUtterance(4L, headSlotAnimeshUuid, "Skull Animesh", null, true, "Skull pet chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
        )

        fun errorGroup(objectId: UUID, name: String): ScriptDebugObjectGroup = ScriptDebugObjectGroup(
            objectId = objectId,
            objectName = name,
            ownerId = selfUuid,
            position = Vec3(8f, 0f, 2f),
            entries = listOf(
                ScriptDebugEntry(
                    id = 1L,
                    objectId = objectId,
                    objectName = name,
                    ownerId = selfUuid,
                    position = Vec3(8f, 0f, 2f),
                    message = "Script run-time error",
                    timestampMs = nowMs,
                ),
            ),
            unreadCount = 1,
            lastTimestampMs = nowMs,
        )

        val scriptErrorGroups = listOf(
            errorGroup(avatarRiggedHeadUuid, "Avatar Head"),
            errorGroup(animeshRootUuid, "Animesh Root"),
            errorGroup(animeshChildUuid, "Animesh Child"),
            errorGroup(headSlotAnimeshUuid, "Skull Animesh"),
        )

        val snapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = store,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfAv.localId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showAvatarNameplateLabels = false
        coordinator.showChatBubbleLabels = true
        coordinator.allowChatBubbleLabels = true
        coordinator.showObjectChatBubbleLabels = true

        coordinator.update(
            scene = store,
            selfAvatarId = selfUuid,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = 8_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            hideSelfAttachments = true,
            hideSelfHeadOnly = true,
            scriptDebugGroups = scriptErrorGroups,
            overheadChatUtterances = utterances,
            nowMs = nowMs,
            mouselookSelfVisibility = snapshot,
        )

        val hoverIds = coordinator.projectedWorldLabels.value
            .filter { it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
            .map { it.localId }
            .toSet()
        val bubbleIds = coordinator.projectedWorldLabels.value
            .filter { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
            .map { it.localId }
            .toSet()
        val badgeIds = coordinator.projectedScriptErrorBadges.value
            .map { it.objectId }
            .toSet()

        assertEquals(setOf(602L, 603L), hoverIds)
        assertEquals(setOf(602L, 603L), bubbleIds)
        assertEquals(setOf(animeshRootUuid, animeshChildUuid), badgeIds)
    }
}
