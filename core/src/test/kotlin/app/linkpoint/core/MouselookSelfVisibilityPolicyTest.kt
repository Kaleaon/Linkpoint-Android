package app.linkpoint.core

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MouselookSelfVisibilityPolicyTest {
    private val selfLocalId = 100L
    private val selfUuid = UUID(0xA001L, selfLocalId)
    private val headMeshId = UUID(0xB001L, 1L)
    private val bodyMeshId = UUID(0xB001L, 2L)

    private fun buildScene(includeChest: Boolean = true): SceneStore {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = selfLocalId,
                fullId = selfUuid,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.6f, 0.6f, 2.0f),
            ),
        )
        // Rigged head linkset worn on Avatar Center (non-head slot 40) with an unrigged child prim.
        scene.putForTest(
            SimObject(
                localId = 110L,
                fullId = UUID(0xA002L, 110L),
                pcode = PCode.PRIM,
                parentId = selfLocalId,
                attachmentPoint = 40,
                position = Vec3(0f, -1.2f, 0f),
                scale = Vec3(1.2f, 1.2f, 1.2f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 111L,
                fullId = UUID(0xA002L, 111L),
                pcode = PCode.PRIM,
                parentId = 110L,
                attachmentPoint = 0,
                position = Vec3(0f, -0.2f, 0f),
                scale = Vec3(1.0f, 1.0f, 1.0f),
                params = PrimParams(),
            ),
        )
        if (includeChest) {
            // Visible body attachment worn on Chest (slot 1).
            scene.putForTest(
                SimObject(
                    localId = 120L,
                    fullId = UUID(0xA002L, 120L),
                    pcode = PCode.PRIM,
                    parentId = selfLocalId,
                    attachmentPoint = 1,
                    position = Vec3(0f, -0.8f, 0f),
                    scale = Vec3(1.0f, 1.0f, 1.0f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = bodyMeshId, type = 5),
                ),
            )
        }
        // Background world prim directly behind the self avatar.
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID(0xC001L, 200L),
                pcode = PCode.PRIM,
                position = Vec3(70f, 74f, 27f),
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(),
            ),
        )
        return scene
    }

    @Test
    fun resolveReturnsZeroAllocationSingletonsAndReusesUnchangedSnapshot() {
        val scene = buildScene()
        var headMeshLookups = 0
        val lookup: (UUID) -> Boolean = {
            headMeshLookups++
            it == headMeshId
        }

        val inactive = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = false,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
        )
        assertSame(MouselookSelfVisibilitySnapshot.INACTIVE, inactive)
        assertEquals(0, headMeshLookups)

        val showAllFallback = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = null,
            selfAvatarId = null,
            isHeadRiggedMesh = lookup,
        )
        assertSame(MouselookSelfVisibilitySnapshot.SHOW_ALL, showAllFallback)
        assertEquals(0, headMeshLookups)

        val showAll1 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
        )
        assertTrue(showAll1.isMouselook)
        assertEquals(MouselookSelfVisibility.SHOW_ALL, showAll1.visibility)
        assertEquals(selfLocalId, showAll1.selfLocalId)
        assertEquals(selfUuid, showAll1.selfAvatarId)
        assertTrue(showAll1.headRiggedAttachmentRootIds.isEmpty())
        assertFalse(showAll1.shouldHideSelfAvatarForRender())
        assertTrue(showAll1.shouldSkipSelfAvatarInPick())
        assertFalse(showAll1.shouldHideSelfAttachment(attachmentPoint = 2, attachRootLocalId = 999L))
        assertEquals(0, headMeshLookups)

        val showAll2 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
            previous = showAll1,
        )
        assertSame("Unchanged SHOW_ALL snapshot must be reused without allocating a new wrapper", showAll1, showAll2)
        assertEquals(0, headMeshLookups)

        val hideHead1 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
        )
        assertEquals(setOf(110L), hideHead1.headRiggedAttachmentRootIds)
        assertTrue(hideHead1.shouldHideSelfAttachment(attachmentPoint = 40, attachRootLocalId = 110L))
        assertTrue(hideHead1.shouldHideSelfAttachment(attachmentPoint = 2, attachRootLocalId = 999L))
        assertFalse(hideHead1.shouldHideSelfAttachment(attachmentPoint = 1, attachRootLocalId = 120L))
        assertFalse(hideHead1.shouldHideSelfAvatarForRender())
        assertTrue(hideHead1.shouldSkipSelfAvatarInPick())

        val hideHead2 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
            previous = hideHead1,
        )
        assertSame("Unchanged snapshot must be reused without allocating a new wrapper", hideHead1, hideHead2)
    }

    @Test
    fun worldPickerSelectivelyFiltersSelfAvatarAndHiddenHeadAttachmentsInHideHeadOnlyMouselook() {
        val scene = buildScene()
        val ray = Ray3(origin = Vec3(70f, 65f, 27f), dir = Vec3(0f, 1f, 0f))
        val hideHeadSnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )

        // Rigged head (110) and its unrigged child (111) are closer than Chest (120),
        // but must be skipped so Chest (120) is picked cleanly.
        val chestHit = WorldPicker.pick(
            ray = ray,
            scene = scene,
            mouselookSelfVisibility = hideHeadSnapshot,
        )
        assertNotNull(chestHit)
        assertEquals(120L, chestHit?.obj?.localId)

        // Without the Chest attachment, only the hidden rigged head linkset, the self avatar box,
        // and the background prim remain: ray must skip both rigged head and self avatar box and hit background (200).
        val sceneWithoutChest = buildScene(includeChest = false)
        val hideHeadWithoutChest = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithoutChest,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )
        val backgroundHit = WorldPicker.pick(
            ray = ray,
            scene = sceneWithoutChest,
            mouselookSelfVisibility = hideHeadWithoutChest,
        )
        assertNotNull(backgroundHit)
        assertEquals(200L, backgroundHit?.obj?.localId)

        // In SHOW_ALL mouselook, the closest rigged-head child (111) is pickable again.
        val showAllHit = WorldPicker.pick(
            ray = ray,
            scene = sceneWithoutChest,
            mouselookSelfVisibility = MouselookSelfVisibilitySnapshot.SHOW_ALL,
        )
        assertNotNull(showAllHit)
        assertEquals(111L, showAllHit?.obj?.localId)
    }

    @Test
    fun headRiggedAttachmentRootIdsExcludesWornAnimeshOnNonHeadSlotsWhileKeepingHeadSlotAnimeshHidden() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = selfLocalId,
                fullId = selfUuid,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.6f, 0.6f, 2.0f),
            ),
        )
        // Multi-prim Animesh companion on Right Shoulder (slot 9): only root carries isAnimesh = true,
        // while a child prim carries a head-weighted mesh.
        scene.putForTest(
            SimObject(
                localId = 130L,
                fullId = UUID(0xA002L, 130L),
                pcode = PCode.PRIM,
                parentId = selfLocalId,
                attachmentPoint = 9,
                position = Vec3(0f, -0.9f, 0f),
                scale = Vec3(1.0f, 1.0f, 1.0f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
                isAnimesh = true,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 131L,
                fullId = UUID(0xA002L, 131L),
                pcode = PCode.PRIM,
                parentId = 130L,
                attachmentPoint = 0,
                position = Vec3(0f, -0.1f, 0f),
                scale = Vec3(1.0f, 1.0f, 1.0f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
                isAnimesh = false,
            ),
        )
        // Animesh worn directly on Skull (head-region slot 2) must still be hidden by AttachmentPoint.isHeadRegion.
        scene.putForTest(
            SimObject(
                localId = 140L,
                fullId = UUID(0xA002L, 140L),
                pcode = PCode.PRIM,
                parentId = selfLocalId,
                attachmentPoint = 2,
                position = Vec3(0f, -1.6f, 0f),
                scale = Vec3(1.0f, 1.0f, 1.0f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
                isAnimesh = true,
            ),
        )

        var meshLookupCalls = 0
        val lookup: (UUID) -> Boolean = {
            meshLookupCalls++
            it == headMeshId
        }

        val snapshot1 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
        )
        assertEquals(
            "Animesh linksets must not invoke isHeadRiggedMesh or populate headRiggedAttachmentRootIds",
            0,
            meshLookupCalls,
        )
        assertTrue(snapshot1.headRiggedAttachmentRootIds.isEmpty())
        assertFalse(snapshot1.shouldHideSelfAttachment(attachmentPoint = 9, attachRootLocalId = 130L))
        assertTrue(snapshot1.shouldHideSelfAttachment(attachmentPoint = 2, attachRootLocalId = 140L))

        val snapshot2 = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = lookup,
            previous = snapshot1,
        )
        assertSame("Unchanged snapshot with Animesh attachments must be reused", snapshot1, snapshot2)

        // Add an avatar-bound rigged head closer than the Animesh companion and verify WorldPicker
        // skips the head-slot Animesh (140), the avatar-bound rigged head (110), and the self avatar box,
        // and picks the non-head Animesh companion (131).
        scene.putForTest(
            SimObject(
                localId = 110L,
                fullId = UUID(0xA002L, 110L),
                pcode = PCode.PRIM,
                parentId = selfLocalId,
                attachmentPoint = 40,
                position = Vec3(0f, -1.3f, 0f),
                scale = Vec3(1.2f, 1.2f, 1.2f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID(0xC001L, 200L),
                pcode = PCode.PRIM,
                position = Vec3(70f, 74f, 27f),
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(),
            ),
        )

        val mixedSnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )
        assertEquals(setOf(110L), mixedSnapshot.headRiggedAttachmentRootIds)

        val ray = Ray3(origin = Vec3(70f, 65f, 27f), dir = Vec3(0f, 1f, 0f))
        val animeshHit = WorldPicker.pick(
            ray = ray,
            scene = scene,
            mouselookSelfVisibility = mixedSnapshot,
        )
        assertNotNull(animeshHit)
        assertEquals(131L, animeshHit?.obj?.localId)

        // HIDE_ALL still hides even non-head Animesh attachments and hits the background prim.
        val hideAllSnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_ALL,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )
        val hideAllHit = WorldPicker.pick(
            ray = ray,
            scene = scene,
            mouselookSelfVisibility = hideAllSnapshot,
        )
        assertNotNull(hideAllHit)
        assertEquals(200L, hideAllHit?.obj?.localId)
    }

    @Test
    fun mouselookShowAllSkipsSelfAvatarBoxFromMouselookEyeWhileKeepingWornAttachmentsPickable() {
        assertTrue(MouselookSelfVisibilitySnapshot.shouldSkipSelfAvatarInPick(true, MouselookSelfVisibility.SHOW_ALL))
        assertTrue(MouselookSelfVisibilitySnapshot.shouldSkipSelfAvatarInPick(true, MouselookSelfVisibility.HIDE_HEAD_ONLY))
        assertTrue(MouselookSelfVisibilitySnapshot.shouldSkipSelfAvatarInPick(true, MouselookSelfVisibility.HIDE_ALL))
        assertFalse(MouselookSelfVisibilitySnapshot.shouldSkipSelfAvatarInPick(false, MouselookSelfVisibility.SHOW_ALL))

        // True mouselook eye pose at avatarPos.z + 0.835f, strictly inside the 1.0m half-height avatar OBB.
        val mouselookEyeRay = Ray3(origin = Vec3(70f, 70f, 27.835f), dir = Vec3(0f, 1f, 0f))

        // 1. With no attachment in front of the mouselook eye, SHOW_ALL skips the self avatar OBB
        //    and picks the distant background world prim at (70, 74, 27).
        val sceneWithoutForwardAttachment = SceneStore().apply {
            putForTest(
                SimObject(
                    localId = selfLocalId,
                    fullId = selfUuid,
                    pcode = PCode.AVATAR,
                    position = Vec3(70f, 70f, 27f),
                    scale = Vec3(0.6f, 0.6f, 2.0f),
                ),
            )
            putForTest(
                SimObject(
                    localId = 200L,
                    fullId = UUID(0xC001L, 200L),
                    pcode = PCode.PRIM,
                    position = Vec3(70f, 74f, 27.835f),
                    scale = Vec3(2f, 2f, 2f),
                    params = PrimParams(),
                ),
            )
        }
        val showAllSnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithoutForwardAttachment,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = selfLocalId,
            selfAvatarId = selfUuid,
        )
        val backgroundHit = WorldPicker.pick(
            ray = mouselookEyeRay,
            scene = sceneWithoutForwardAttachment,
            mouselookSelfVisibility = showAllSnapshot,
        )
        assertNotNull("SHOW_ALL mouselook must hit distant world prim past self avatar OBB", backgroundHit)
        assertEquals(200L, backgroundHit?.obj?.localId)

        // 2. With a visible worn attachment placed along the mouselook ray (e.g., hand tool held in front),
        //    SHOW_ALL skips the self avatar OBB and picks the visible worn attachment directly.
        val forwardAttachmentId = 150L
        sceneWithoutForwardAttachment.putForTest(
            SimObject(
                localId = forwardAttachmentId,
                fullId = UUID(0xA002L, forwardAttachmentId),
                pcode = PCode.PRIM,
                parentId = selfLocalId,
                attachmentPoint = 6, // Right Hand
                position = Vec3(0f, 1.0f, 0.835f),
                scale = Vec3(0.4f, 0.4f, 0.4f),
                params = PrimParams(),
            ),
        )
        val attachmentHit = WorldPicker.pick(
            ray = mouselookEyeRay,
            scene = sceneWithoutForwardAttachment,
            mouselookSelfVisibility = showAllSnapshot,
        )
        assertNotNull("SHOW_ALL mouselook must still pick visible worn attachments", attachmentHit)
        assertEquals(forwardAttachmentId, attachmentHit?.obj?.localId)

        // 3. Outside mouselook (INACTIVE), the self avatar OBB remains pickable from a third-person ray.
        val thirdPersonRay = Ray3(origin = Vec3(70f, 65f, 27f), dir = Vec3(0f, 1f, 0f))
        val thirdPersonSelfHit = WorldPicker.pick(
            ray = thirdPersonRay,
            scene = sceneWithoutForwardAttachment,
            mouselookSelfVisibility = MouselookSelfVisibilitySnapshot.INACTIVE,
        )
        assertNotNull(thirdPersonSelfHit)
        assertEquals(selfLocalId, thirdPersonSelfHit?.obj?.localId)
    }
}
