package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.UUID

class OutfitsAttachmentLookupScopeTest {

    @Test
    fun attachmentLookupsScopeByOwnerLocalIdToAvoidCrossAvatarCollisions() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val sharedAttachItemId = UUID.randomUUID()
        val selfLocalId = 10L
        val otherAvatarLocalId = 99L
        val scene = SceneStore()
        scene.putObject(
            SimObject(
                localId = 801L,
                fullId = UUID.randomUUID(),
                parentId = otherAvatarLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = sharedAttachItemId,
            ),
        )
        scene.putObject(
            SimObject(
                localId = 802L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2, // Skull
                attachItemId = sharedAttachItemId,
            ),
        )

        val item = InventoryItem(
            id = sharedAttachItemId,
            parentId = cofId,
            name = "Shared Mesh Hair",
            description = "",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            assetId = UUID.randomUUID(),
        )
        val mergedEntry = MergedWornAttachment(
            key = "worn_$sharedAttachItemId",
            name = "Shared Mesh Hair",
            inventoryItem = item,
            detachItemId = sharedAttachItemId,
            localId = null,
            attachmentPoint = 0,
            testTagId = sharedAttachItemId.toString(),
        )

        assertEquals(
            "Skull",
            resolveWornAttachmentLabel(item, scene, "Attachment", ownerLocalId = selfLocalId),
        )
        assertEquals(
            802L,
            resolveLiveWornAttachmentLocalId(mergedEntry, scene, ownerLocalId = selfLocalId),
        )
        assertEquals(
            "Skull",
            resolveMergedWornAttachmentLabel(mergedEntry, scene, "Attachment", ownerLocalId = selfLocalId),
        )
        assertEquals(
            2,
            resolveWornAttachmentPointId(mergedEntry, scene = scene, ownerLocalId = selfLocalId),
        )
        assertFalse(
            isWornHudAttachment(mergedEntry, scene = scene, ownerLocalId = selfLocalId),
        )
        assertEquals(
            0,
            countWornHudAttachments(listOf(mergedEntry), scene = scene, ownerLocalId = selfLocalId),
        )
    }
}
