package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AttachmentPickResolverTest {

    private companion object {
        const val SELF_AVATAR_LOCAL_ID = 10L
        const val OTHER_AVATAR_LOCAL_ID = 20L
        const val ATTACH_ROOT_LOCAL_ID = 21L
        const val ATTACH_CHILD_LOCAL_ID = 22L
        const val SELF_ATTACH_LOCAL_ID = 11L
        const val HUD_ATTACH_LOCAL_ID = 23L
        const val WORLD_PRIM_LOCAL_ID = 30L

        val SELF_AVATAR_ID: UUID = UUID(0x1001L, SELF_AVATAR_LOCAL_ID)
        val OTHER_AVATAR_ID: UUID = UUID(0x2001L, OTHER_AVATAR_LOCAL_ID)
        val ATTACH_ROOT_ID: UUID = UUID(0x2002L, ATTACH_ROOT_LOCAL_ID)
        val ATTACH_CHILD_ID: UUID = UUID(0x2003L, ATTACH_CHILD_LOCAL_ID)
        val SELF_ATTACH_ID: UUID = UUID(0x1002L, SELF_ATTACH_LOCAL_ID)
        val HUD_ATTACH_ID: UUID = UUID(0x2004L, HUD_ATTACH_LOCAL_ID)
        val WORLD_PRIM_ID: UUID = UUID(0x3001L, WORLD_PRIM_LOCAL_ID)
    }

    private fun buildScene(
        rootUpdateFlags: Long = 0L,
        rootClickAction: Int = ClickAction.TOUCH,
        childUpdateFlags: Long = 0L,
        childClickAction: Int = ClickAction.TOUCH,
    ): SceneStore {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = SELF_AVATAR_LOCAL_ID,
                fullId = SELF_AVATAR_ID,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 10f, 20f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = SELF_ATTACH_LOCAL_ID,
                fullId = SELF_ATTACH_ID,
                pcode = PCode.PRIM,
                parentId = SELF_AVATAR_LOCAL_ID,
                attachmentPoint = 1,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = OTHER_AVATAR_LOCAL_ID,
                fullId = OTHER_AVATAR_ID,
                pcode = PCode.AVATAR,
                position = Vec3(15f, 10f, 20f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = ATTACH_ROOT_LOCAL_ID,
                fullId = ATTACH_ROOT_ID,
                pcode = PCode.PRIM,
                parentId = OTHER_AVATAR_LOCAL_ID,
                attachmentPoint = 1,
                updateFlags = rootUpdateFlags,
                clickAction = rootClickAction,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = ATTACH_CHILD_LOCAL_ID,
                fullId = ATTACH_CHILD_ID,
                pcode = PCode.PRIM,
                parentId = ATTACH_ROOT_LOCAL_ID,
                attachmentPoint = 0,
                updateFlags = childUpdateFlags,
                clickAction = childClickAction,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = HUD_ATTACH_LOCAL_ID,
                fullId = HUD_ATTACH_ID,
                pcode = PCode.PRIM,
                parentId = OTHER_AVATAR_LOCAL_ID,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = WORLD_PRIM_LOCAL_ID,
                fullId = WORLD_PRIM_ID,
                pcode = PCode.PRIM,
                position = Vec3(20f, 10f, 20f),
            ),
        )
        return scene
    }

    private fun rawHit(obj: SimObject, faceIndex: Int = 2): PickHit = PickHit(
        obj = obj,
        distance = 4.2f,
        worldPoint = Vec3(15f, 10f, 21f),
        localPoint = Vec3(0.1f, 0.2f, 0.3f),
        faceIndex = faceIndex,
        uv = Vec3(0.4f, 0.6f, 0f),
        isAvatar = obj.isAvatar,
        fullId = obj.fullId,
        st = Vec3(0.25f, 0.75f, 0f),
        normal = Vec3(0f, -1f, 0f),
        binormal = Vec3(0f, 0f, 1f),
        screenX = 320f,
        screenY = 480f,
    )

    @Test
    fun wearingAvatarResolvesRootAndChildAttachmentPrimsAndIgnoresWorldAndAvatars() {
        val scene = buildScene()
        val otherAvatar = scene.get(OTHER_AVATAR_LOCAL_ID)!!
        val attachRoot = scene.get(ATTACH_ROOT_LOCAL_ID)!!
        val attachChild = scene.get(ATTACH_CHILD_LOCAL_ID)!!
        val worldPrim = scene.get(WORLD_PRIM_LOCAL_ID)!!

        assertEquals(otherAvatar, scene.wearingAvatar(attachRoot))
        assertEquals(otherAvatar, scene.wearingAvatar(attachChild))
        assertNull(scene.wearingAvatar(otherAvatar))
        assertNull(scene.wearingAvatar(worldPrim))
    }

    @Test
    fun recycledLocalIdCannotPromoteStaleAttachmentToResident() {
        val scene = buildScene()
        val old = scene.get(ATTACH_ROOT_LOCAL_ID)!!
        val stale = rawHit(old)
        scene.putForTest(old.copy(fullId = UUID(0x9999L, ATTACH_ROOT_LOCAL_ID)))

        assertNull(AttachmentPickResolver.liveObjectForHit(stale, scene))
        assertEquals(stale, AttachmentPickResolver.resolvePickHit(stale, scene))
    }

    @Test
    fun liveDetachedObjectDoesNotUseStaleAttachmentParent() {
        val scene = buildScene()
        val old = scene.get(ATTACH_ROOT_LOCAL_ID)!!
        val stale = rawHit(old)
        val detached = old.copy(parentId = 0L, attachmentPoint = 0)
        scene.putForTest(detached)

        assertEquals(detached, AttachmentPickResolver.liveObjectForHit(stale, scene))
        assertEquals(stale, AttachmentPickResolver.resolvePickHit(stale, scene))
    }

    @Test
    fun unscriptedNonSelfAttachmentRootPromotesToWearingAvatarAndRetainsSourceHit() {
        val scene = buildScene()
        val attachRoot = scene.get(ATTACH_ROOT_LOCAL_ID)!!
        val hit = rawHit(attachRoot)

        val resolved = AttachmentPickResolver.resolvePickHit(
            hit = hit,
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )

        assertTrue(resolved.isAvatar)
        assertEquals(OTHER_AVATAR_LOCAL_ID, resolved.obj.localId)
        assertEquals(OTHER_AVATAR_ID, resolved.fullId)
        assertEquals(hit.distance, resolved.distance)
        assertEquals(hit.worldPoint, resolved.worldPoint)
        assertEquals(320f, resolved.screenX)
        assertEquals(480f, resolved.screenY)
        assertNull(resolved.wearingAvatar)

        val source = resolved.sourceAttachmentHit
        assertNotNull(source)
        assertFalse(source!!.isAvatar)
        assertEquals(ATTACH_ROOT_LOCAL_ID, source.obj.localId)
        assertEquals(OTHER_AVATAR_LOCAL_ID, source.wearingAvatar?.localId)
        assertEquals(320f, source.screenX)
        assertEquals(480f, source.screenY)
    }

    @Test
    fun unscriptedNonSelfChildPrimAttachmentPromotesToWearingAvatar() {
        val scene = buildScene()
        val attachChild = scene.get(ATTACH_CHILD_LOCAL_ID)!!
        val hit = rawHit(attachChild)

        val resolved = AttachmentPickResolver.resolvePickHit(
            hit = hit,
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )

        assertTrue(resolved.isAvatar)
        assertEquals(OTHER_AVATAR_LOCAL_ID, resolved.obj.localId)
        assertEquals(ATTACH_CHILD_LOCAL_ID, resolved.sourceAttachmentHit?.obj?.localId)
    }

    @Test
    fun handleTouchFlagOnPrimOrAttachmentRootPreservesObjectTargetWithWearingAvatar() {
        val sceneWithRootFlag = buildScene(rootUpdateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        val childUnderRootFlag = sceneWithRootFlag.get(ATTACH_CHILD_LOCAL_ID)!!
        val resolvedFromRootFlag = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(childUnderRootFlag),
            scene = sceneWithRootFlag,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )
        assertFalse(resolvedFromRootFlag.isAvatar)
        assertEquals(ATTACH_CHILD_LOCAL_ID, resolvedFromRootFlag.obj.localId)
        assertEquals(OTHER_AVATAR_LOCAL_ID, resolvedFromRootFlag.wearingAvatar?.localId)
        assertNull(resolvedFromRootFlag.sourceAttachmentHit)

        val sceneWithChildFlag = buildScene(childUpdateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        val childWithFlag = sceneWithChildFlag.get(ATTACH_CHILD_LOCAL_ID)!!
        val resolvedFromChildFlag = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(childWithFlag),
            scene = sceneWithChildFlag,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )
        assertFalse(resolvedFromChildFlag.isAvatar)
        assertEquals(ATTACH_CHILD_LOCAL_ID, resolvedFromChildFlag.obj.localId)
        assertEquals(OTHER_AVATAR_LOCAL_ID, resolvedFromChildFlag.wearingAvatar?.localId)
    }

    @Test
    fun actionableClickActionsPreserveObjectTargetWhileNonActionablePromoteToAvatar() {
        val actionable = listOf(
            ClickAction.PAY,
            ClickAction.BUY,
            ClickAction.OPEN,
            ClickAction.PLAY,
            ClickAction.OPEN_MEDIA,
            ClickAction.ZOOM,
        )
        for (action in actionable) {
            val scene = buildScene(rootClickAction = action)
            val child = scene.get(ATTACH_CHILD_LOCAL_ID)!!
            val resolved = AttachmentPickResolver.resolvePickHit(
                hit = rawHit(child),
                scene = scene,
                selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
                selfAvatarId = SELF_AVATAR_ID,
            )
            assertFalse("Expected clickAction=$action to stay interactive", resolved.isAvatar)
            assertEquals(ATTACH_CHILD_LOCAL_ID, resolved.obj.localId)
            assertEquals(OTHER_AVATAR_LOCAL_ID, resolved.wearingAvatar?.localId)
        }

        val nonActionable = listOf(
            ClickAction.TOUCH,
            ClickAction.SIT,
            ClickAction.DISABLED,
            ClickAction.IGNORE,
        )
        for (action in nonActionable) {
            val scene = buildScene(rootClickAction = action, childClickAction = action)
            val child = scene.get(ATTACH_CHILD_LOCAL_ID)!!
            val resolved = AttachmentPickResolver.resolvePickHit(
                hit = rawHit(child),
                scene = scene,
                selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
                selfAvatarId = SELF_AVATAR_ID,
            )
            assertTrue("Expected clickAction=$action without FLAG_HANDLE_TOUCH to promote", resolved.isAvatar)
            assertEquals(OTHER_AVATAR_LOCAL_ID, resolved.obj.localId)
        }
    }

    @Test
    fun sharedMediaFirstClickPreservesAttachmentTargetWithWearingAvatar() {
        val scene = buildScene()
        val attachRoot = scene.get(ATTACH_ROOT_LOCAL_ID)!!

        val resolved = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(attachRoot, faceIndex = 1),
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
            hasInteractiveSharedMedia = { hit, _ -> hit.faceIndex == 1 },
        )

        assertFalse(resolved.isAvatar)
        assertEquals(ATTACH_ROOT_LOCAL_ID, resolved.obj.localId)
        assertEquals(OTHER_AVATAR_LOCAL_ID, resolved.wearingAvatar?.localId)
    }

    @Test
    fun selfAttachmentsAndHudAttachmentsBypassPromotion() {
        val scene = buildScene()
        val selfAttach = scene.get(SELF_ATTACH_LOCAL_ID)!!
        val hudAttach = scene.get(HUD_ATTACH_LOCAL_ID)!!

        val selfByLocalId = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(selfAttach),
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = null,
        )
        assertFalse(selfByLocalId.isAvatar)
        assertEquals(SELF_ATTACH_LOCAL_ID, selfByLocalId.obj.localId)
        assertNull(selfByLocalId.wearingAvatar)

        val selfByUuid = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(selfAttach),
            scene = scene,
            selfAvatarLocalId = null,
            selfAvatarId = SELF_AVATAR_ID,
        )
        assertFalse(selfByUuid.isAvatar)
        assertEquals(SELF_ATTACH_LOCAL_ID, selfByUuid.obj.localId)
        assertNull(selfByUuid.wearingAvatar)

        val hudResolved = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(hudAttach),
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )
        assertFalse(hudResolved.isAvatar)
        assertEquals(HUD_ATTACH_LOCAL_ID, hudResolved.obj.localId)
        assertNull(hudResolved.wearingAvatar)
    }

    @Test
    fun toWearingAvatarHitRoundTripsBetweenInteractiveAttachmentAndResident() {
        val scene = buildScene(rootUpdateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        val attachRoot = scene.get(ATTACH_ROOT_LOCAL_ID)!!
        val interactiveHit = AttachmentPickResolver.resolvePickHit(
            hit = rawHit(attachRoot),
            scene = scene,
            selfAvatarLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_ID,
        )

        val residentHit = AttachmentPickResolver.toWearingAvatarHit(interactiveHit)
        assertNotNull(residentHit)
        assertTrue(residentHit!!.isAvatar)
        assertEquals(OTHER_AVATAR_LOCAL_ID, residentHit.obj.localId)
        assertEquals(ATTACH_ROOT_LOCAL_ID, residentHit.sourceAttachmentHit?.obj?.localId)
        assertEquals(OTHER_AVATAR_LOCAL_ID, residentHit.sourceAttachmentHit?.wearingAvatar?.localId)
    }
}
