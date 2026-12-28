package app.linkpoint.core.model

import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TaskInventoryItemPermissionsTest {

    private fun itemWithOwnerMask(ownerMask: Long): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
        parentId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
        assetId = UUID.fromString("33333333-3333-4333-8333-333333333333"),
        name = "door_controller.lsl",
        description = "",
        assetType = 10,
        invType = 10,
        ownerMask = ownerMask,
    )

    @Test
    fun canCopyReflectsOwnerCopyPermissionBit() {
        assertFalse(itemWithOwnerMask(0L).canCopy)
        assertFalse(itemWithOwnerMask(InventoryPermissions.PERM_MODIFY).canCopy)
        assertFalse(itemWithOwnerMask(InventoryPermissions.PERM_TRANSFER).canCopy)
        assertTrue(itemWithOwnerMask(InventoryPermissions.PERM_COPY).canCopy)
        assertTrue(itemWithOwnerMask(InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY).canCopy)
    }

    @Test
    fun canModifyAndCanCopyAreIndependent() {
        val modNoCopy = itemWithOwnerMask(InventoryPermissions.PERM_MODIFY)
        assertTrue(modNoCopy.canModify)
        assertFalse(modNoCopy.canCopy)

        val copyNoMod = itemWithOwnerMask(InventoryPermissions.PERM_COPY)
        assertFalse(copyNoMod.canModify)
        assertTrue(copyNoMod.canCopy)
    }

    @Test
    fun taskInventoryParserRetainsProvenanceSaleAndGroupOwnershipFields() {
        val itemId1 = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val itemId2 = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val parentId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val creatorId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")
        val ownerId = UUID.fromString("dddddddd-4444-4444-8444-444444444444")
        val lastOwnerId = UUID.fromString("eeeeeeee-5555-4555-8555-555555555555")
        val groupId = UUID.fromString("ffffffff-6666-4666-8666-666666666666")
        val assetId = UUID.fromString("12345678-1234-4123-8123-1234567890ab")

        val raw = """
            inv_object	0
            {
            	obj_id	$parentId
            }
            inv_item	0
            {
            	item_id	$itemId1
            	parent_id	$parentId
            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	0008e000
            		group_mask	00008000
            		everyone_mask	00000000
            		next_owner_mask	0000c000
            		creator_id	$creatorId
            		owner_id	$ownerId
            		last_owner_id	$lastOwnerId
            		group_id	$groupId
            	}
            	asset_id	$assetId
            	type	lsltext
            	inv_type	lsl
            	flags	00000002
            	sale_info	0
            	{
            		sale_type	copy
            		sale_price	250
            	}
            	name	VendorScript|
            	desc	Handles delivery|
            	creation_date	1710000123
            }
            inv_item	0
            {
            	item_id	$itemId2
            	parent_id	$parentId
            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	0008e000
            		group_mask	00008000
            		everyone_mask	00000000
            		next_owner_mask	00008000
            		creator_id	$creatorId
            		owner_id	00000000-0000-0000-0000-000000000000
            		last_owner_id	$ownerId
            		group_id	$groupId
            	}
            	asset_id	$assetId
            	type	landmark
            	inv_type	landmark
            	flags	00000000
            	sale_info	0
            	{
            		sale_type	not
            		sale_price	0
            	}
            	name	Mainstore LM|
            	desc	Visit us|
            	creation_date	1710000456
            }
        """.trimIndent()

        val parsed = TaskInventoryParser.parse(raw).associateBy { it.itemId }
        val script = parsed.getValue(itemId1)
        assertEquals(creatorId, script.creatorId)
        assertEquals(ownerId, script.ownerId)
        assertEquals(lastOwnerId, script.lastOwnerId)
        assertEquals(groupId, script.groupId)
        assertEquals(2, script.saleType)
        assertEquals(250, script.salePrice)
        assertEquals(1710000123, script.creationDate)
        assertFalse(script.groupOwned)

        val landmark = parsed.getValue(itemId2)
        assertTrue(landmark.isLandmark)
        assertEquals(creatorId, landmark.creatorId)
        assertNull(landmark.ownerId)
        assertEquals(ownerId, landmark.lastOwnerId)
        assertEquals(groupId, landmark.groupId)
        assertEquals(0, landmark.saleType)
        assertEquals(0, landmark.salePrice)
        assertEquals(1710000456, landmark.creationDate)
        assertTrue(landmark.groupOwned)
    }

    @Test
    fun updateTaskInventoryPreservesProvenanceFieldsAndComputesValidCrc32() {
        val agentId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val sessionId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val itemId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val parentId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val creatorId = UUID.fromString("20000000-0000-4000-8000-000000000003")
        val ownerId = UUID.fromString("20000000-0000-4000-8000-000000000004")
        val lastOwnerId = UUID.fromString("20000000-0000-4000-8000-000000000005")
        val groupId = UUID.fromString("20000000-0000-4000-8000-000000000006")
        val assetId = UUID.fromString("20000000-0000-4000-8000-000000000007")

        val item = TaskInventoryItem(
            itemId = itemId,
            parentId = parentId,
            assetId = assetId,
            name = "Unpacker.lsl",
            description = "Box unpacker",
            assetType = 10,
            invType = 10,
            flags = 0x04L,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            groupMask = ObjectPermissionsLogic.PERM_COPY,
            everyoneMask = 0L,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
            ownerId = ownerId,
            groupId = groupId,
            creatorId = creatorId,
            lastOwnerId = lastOwnerId,
            saleType = 2,
            salePrice = 100,
            creationDate = 1712345678,
            groupOwned = false,
        )

        val updatedNextOwnerMask = ObjectPermissionsLogic.PERM_COPY
        val packet = Messages.updateTaskInventory(
            agentId = agentId,
            sessionId = sessionId,
            localId = 4242L,
            item = item,
            nextOwnerMask = updatedNextOwnerMask,
        )

        assertEquals(Msg.UpdateTaskInventory, packet.id)
        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(4242L, r.u32())
        assertEquals(0, r.u8())
        assertEquals(itemId, r.uuid())
        assertEquals(parentId, r.uuid())
        assertEquals(creatorId, r.uuid())
        assertEquals(ownerId, r.uuid())
        assertEquals(groupId, r.uuid())
        assertEquals(ObjectPermissionsLogic.PERM_ALL, r.u32())
        assertEquals(ObjectPermissionsLogic.PERM_ALL, r.u32())
        assertEquals(ObjectPermissionsLogic.PERM_COPY, r.u32())
        assertEquals(0L, r.u32())
        assertEquals(updatedNextOwnerMask, r.u32())
        assertFalse(r.bool())
        assertEquals(Messages.NULL_UUID, r.uuid())
        assertEquals(10, r.u8())
        assertEquals(10, r.u8())
        assertEquals(0x04L, r.u32())
        assertEquals(2, r.u8())
        assertEquals(100, r.s32())
        assertEquals("Unpacker.lsl", r.str1())
        assertEquals("Box unpacker", r.str1())
        assertEquals(1712345678, r.s32())

        val expectedCrc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = parentId,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = lastOwnerId,
            groupId = groupId,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            everyoneMask = 0L,
            groupMask = ObjectPermissionsLogic.PERM_COPY,
            nextOwnerMask = updatedNextOwnerMask,
            assetId = assetId,
            assetType = 10,
            invType = 10,
            flags = 0x04,
            salePrice = 100,
            saleType = 2,
            creationDate = 1712345678,
        )
        assertEquals(expectedCrc, r.u32())
    }

    @Test
    fun updateTaskInventoryWithCustomGroupAndEveryoneMasksSerializesAndComputesValidCrc32() {
        val agentId = UUID.fromString("10000000-0000-4000-8000-000000000011")
        val sessionId = UUID.fromString("10000000-0000-4000-8000-000000000012")
        val itemId = UUID.fromString("20000000-0000-4000-8000-000000000011")
        val parentId = UUID.fromString("20000000-0000-4000-8000-000000000012")
        val creatorId = UUID.fromString("20000000-0000-4000-8000-000000000013")
        val ownerId = UUID.fromString("20000000-0000-4000-8000-000000000014")
        val lastOwnerId = UUID.fromString("20000000-0000-4000-8000-000000000015")
        val groupId = UUID.fromString("20000000-0000-4000-8000-000000000016")
        val assetId = UUID.fromString("20000000-0000-4000-8000-000000000017")

        val item = TaskInventoryItem(
            itemId = itemId,
            parentId = parentId,
            assetId = assetId,
            name = "Instructions",
            description = "Read me",
            assetType = 7,
            invType = 7,
            flags = 0L,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            groupMask = 0L,
            everyoneMask = 0L,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
            ownerId = ownerId,
            groupId = groupId,
            creatorId = creatorId,
            lastOwnerId = lastOwnerId,
            saleType = 0,
            salePrice = 0,
            creationDate = 1712349999,
            groupOwned = false,
        )

        val customGroupMask = ObjectPermissionsLogic.GROUP_SHARE_MASK
        val customEveryoneMask = ObjectPermissionsLogic.PERM_COPY
        val customNextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY
        val packet = Messages.updateTaskInventory(
            agentId = agentId,
            sessionId = sessionId,
            localId = 5150L,
            item = item,
            nextOwnerMask = customNextOwnerMask,
            groupMask = customGroupMask,
            everyoneMask = customEveryoneMask,
        )

        assertEquals(Msg.UpdateTaskInventory, packet.id)
        assertTrue(packet.reliable)
        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(5150L, r.u32())
        assertEquals(0, r.u8())
        assertEquals(itemId, r.uuid())
        assertEquals(parentId, r.uuid())
        assertEquals(creatorId, r.uuid())
        assertEquals(ownerId, r.uuid())
        assertEquals(groupId, r.uuid())
        assertEquals(ObjectPermissionsLogic.PERM_ALL, r.u32())
        assertEquals(ObjectPermissionsLogic.PERM_ALL, r.u32())
        assertEquals(customGroupMask, r.u32())
        assertEquals(customEveryoneMask, r.u32())
        assertEquals(customNextOwnerMask, r.u32())
        assertFalse(r.bool())
        assertEquals(Messages.NULL_UUID, r.uuid())
        assertEquals(7, r.u8())
        assertEquals(7, r.u8())
        assertEquals(0L, r.u32())
        assertEquals(0, r.u8())
        assertEquals(0, r.s32())
        assertEquals("Instructions", r.str1())
        assertEquals("Read me", r.str1())
        assertEquals(1712349999, r.s32())

        val expectedCrc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = parentId,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = lastOwnerId,
            groupId = groupId,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            everyoneMask = customEveryoneMask,
            groupMask = customGroupMask,
            nextOwnerMask = customNextOwnerMask,
            assetId = assetId,
            assetType = 7,
            invType = 7,
            flags = 0,
            salePrice = 0,
            saleType = 0,
            creationDate = 1712349999,
        )
        assertEquals(expectedCrc, r.u32())
    }

    @Test
    fun sanitizeNextOwnerMaskEnforcesCopyOnSettingsAssetTypeWhenOwnerCanCopy() {
        val ownerFull = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS
        val sanitizedFull = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = ownerFull,
            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            assetType = ObjectPermissionsLogic.ASSET_TYPE_SETTINGS,
        )
        assertTrue((sanitizedFull and ObjectPermissionsLogic.PERM_COPY) != 0L)
        assertTrue((sanitizedFull and ObjectPermissionsLogic.PERM_TRANSFER) != 0L)

        // When owner does NOT hold PERM_COPY, never grant PERM_COPY even for AT_SETTINGS
        val ownerNoCopy = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_TRANSFER
        val sanitizedNoCopy = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = ownerNoCopy,
            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            assetType = ObjectPermissionsLogic.ASSET_TYPE_SETTINGS,
        )
        assertEquals(0L, sanitizedNoCopy and ObjectPermissionsLogic.PERM_COPY)
        assertTrue((sanitizedNoCopy and ObjectPermissionsLogic.PERM_TRANSFER) != 0L)
    }

    @Test
    fun sanitizeTaskItemGroupAndEveryoneMasksClampStrictlyToOwnerMask() {
        val ownerModOnly = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_TRANSFER
        val groupMask = ObjectPermissionsLogic.sanitizeTaskItemGroupMask(ownerModOnly, shareWithGroup = true)
        assertEquals(ObjectPermissionsLogic.PERM_MODIFY, groupMask)
        assertEquals(0L, groupMask and ownerModOnly.inv())

        val everyoneMask = ObjectPermissionsLogic.sanitizeTaskItemEveryoneMask(ownerModOnly, allowCopy = true)
        assertEquals(0L, everyoneMask)

        val ownerCopy = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY
        val everyoneCopy = ObjectPermissionsLogic.sanitizeTaskItemEveryoneMask(ownerCopy, allowCopy = true)
        assertEquals(ObjectPermissionsLogic.PERM_COPY, everyoneCopy)
    }
}
