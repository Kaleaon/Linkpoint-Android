package app.linkpoint.core.model

import app.linkpoint.core.net.GridPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ObjectPermissionsExportTest {
    private val creatorAgent = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherAgent = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val objectId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val groupId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    @Test
    fun `second life permits creator and owner with full permissions`() {
        val props = ObjectInspectInfo(
            objectId = objectId,
            creatorId = creatorAgent,
            ownerId = creatorAgent,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        val result = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = props,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertTrue(result.allowed)
        assertNull(result.denyReason)
        assertFalse(result.grantedViaOpenSimExportFlag)
    }

    @Test
    fun `second life blocks third-party created object even with full perms`() {
        val props = ObjectInspectInfo(
            objectId = objectId,
            creatorId = otherAgent,
            ownerId = creatorAgent,
            baseMask = ObjectPermissionsLogic.PERM_ALL,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            everyoneMask = ObjectPermissionsLogic.PERM_EXPORT,
        )
        val result = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = props,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(result.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR, result.denyReason)
    }

    @Test
    fun `second life blocks creator object missing transfer permission`() {
        val props = ObjectInspectInfo(
            objectId = objectId,
            creatorId = creatorAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val result = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = props,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(result.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS, result.denyReason)
    }

    @Test
    fun `opensim permits third-party object with PERM_EXPORT on ownerMask or everyoneMask`() {
        val ownerExportProps = ObjectInspectInfo(
            objectId = objectId,
            creatorId = otherAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
        )
        val ownerResult = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = ownerExportProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.OPENSIM,
        )
        assertTrue(ownerResult.allowed)
        assertTrue(ownerResult.grantedViaOpenSimExportFlag)

        val everyoneExportProps = ObjectInspectInfo(
            objectId = objectId,
            creatorId = otherAgent,
            ownerId = otherAgent,
            everyoneMask = ObjectPermissionsLogic.PERM_EXPORT,
        )
        val everyoneResult = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = everyoneExportProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.OPENSIM,
        )
        assertTrue(everyoneResult.allowed)
        assertTrue(everyoneResult.grantedViaOpenSimExportFlag)
    }

    @Test
    fun `opensim blocks third-party object without PERM_EXPORT`() {
        val props = ObjectInspectInfo(
            objectId = objectId,
            creatorId = otherAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val result = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = props,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.OPENSIM,
        )
        assertFalse(result.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_EXPORT_PERMISSION, result.denyReason)
    }

    @Test
    fun `group owned object is denied on second life`() {
        val props = ObjectInspectInfo(
            objectId = objectId,
            creatorId = creatorAgent,
            ownerId = UUID(0L, 0L),
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val result = ObjectPermissionsLogic.evaluateObjectExportEligibility(
            inspectInfo = props,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(result.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.NOT_OWNER, result.denyReason)
    }

    @Test
    fun `task inventory item checks creator and full perms and rejects unsupported asset types`() {
        val parentProps = ObjectInspectInfo(
            objectId = objectId,
            creatorId = creatorAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val noTransferScript = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objectId,
            assetId = UUID.randomUUID(),
            name = "Locked Script",
            description = "",
            assetType = 10,
            invType = 10,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val deniedScript = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
            item = noTransferScript,
            parentObjectProperties = parentProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
            itemCreatorId = creatorAgent,
        )
        assertFalse(deniedScript.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS, deniedScript.denyReason)

        val meshItem = noTransferScript.copy(
            name = "Mesh Asset",
            assetType = 49,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val deniedMesh = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
            item = meshItem,
            parentObjectProperties = parentProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
            itemCreatorId = creatorAgent,
        )
        assertFalse(deniedMesh.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.UNSUPPORTED_ASSET_TYPE, deniedMesh.denyReason)
    }

    @Test
    fun `referenced texture checked against inventory item blocks restricted third-party texture`() {
        val primPermitted = ObjectPermissionsLogic.ExportEligibility.permitted()
        val restrictedTexItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Commercial Wood",
            assetType = 0,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
            creatorId = otherAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY,
        )
        val result = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
            primEligibility = primPermitted,
            matchingInventoryItem = restrictedTexItem,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(result.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR, result.denyReason)
    }

    @Test
    fun `second life fails closed with MISSING_METADATA when referenced asset inventory metadata or creator is missing`() {
        val primPermitted = ObjectPermissionsLogic.ExportEligibility.permitted()
        val missingItemResult = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
            primEligibility = primPermitted,
            matchingInventoryItem = null,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(missingItemResult.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA, missingItemResult.denyReason)

        val zeroCreatorItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Unknown Creator Texture",
            assetType = 0,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
            creatorId = UUID(0L, 0L),
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val zeroCreatorResult = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
            primEligibility = primPermitted,
            matchingInventoryItem = zeroCreatorItem,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(zeroCreatorResult.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA, zeroCreatorResult.denyReason)
    }

    @Test
    fun `second life fails closed with MISSING_METADATA when task item creator is missing even if parent prim is self-created`() {
        val parentProps = ObjectInspectInfo(
            objectId = objectId,
            creatorId = creatorAgent,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objectId,
            assetId = UUID.randomUUID(),
            name = "UnloadedCreator.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )

        val missingCreatorResult = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
            item = scriptItem,
            parentObjectProperties = parentProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
            itemCreatorId = null,
        )
        assertFalse(missingCreatorResult.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA, missingCreatorResult.denyReason)

        val zeroCreatorResult = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
            item = scriptItem,
            parentObjectProperties = parentProps,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.SECOND_LIFE,
            itemCreatorId = UUID(0L, 0L),
        )
        assertFalse(zeroCreatorResult.allowed)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA, zeroCreatorResult.denyReason)
    }

    @Test
    fun `opensim preserves PERM_EXPORT rules for referenced assets and task items when creator metadata is absent`() {
        val primViaExport = ObjectPermissionsLogic.ExportEligibility.permitted(viaOpenSimExportFlag = true)
        val referencedResult = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
            primEligibility = primViaExport,
            matchingInventoryItem = null,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.OPENSIM,
        )
        assertTrue(referencedResult.allowed)
        assertTrue(referencedResult.grantedViaOpenSimExportFlag)

        val openSimTaskItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objectId,
            assetId = UUID.randomUUID(),
            name = "OpenSimExportable.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerId = creatorAgent,
            ownerMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
        )
        val taskResult = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
            item = openSimTaskItem,
            parentObjectProperties = null,
            agentId = creatorAgent,
            gridPlatform = GridPlatform.OPENSIM,
            itemCreatorId = null,
        )
        assertTrue(taskResult.allowed)
        assertTrue(taskResult.grantedViaOpenSimExportFlag)
    }

    @Test
    fun `permission bits and field selectors match llpermissionsflags wire table`() {
        // Every consumer references these symbolically; pin the U32
        // permission bits and U8 ObjectPermissions Field selectors.
        val perms = listOf(
            ObjectPermissionsLogic.PERM_EXPORT to 11,
            ObjectPermissionsLogic.PERM_TRANSFER to 13,
            ObjectPermissionsLogic.PERM_MODIFY to 14,
            ObjectPermissionsLogic.PERM_COPY to 15,
            ObjectPermissionsLogic.PERM_MOVE to 19,
        )
        assertEquals(perms.size, perms.map { it.first }.toSet().size)
        for ((value, bit) in perms) {
            assertEquals("perm bit $bit", 1L shl bit, value)
        }
        assertEquals(0x7FFFFFFFL, ObjectPermissionsLogic.PERM_ALL)
        assertEquals(0x0000E000L, ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS)
        assertEquals(0x00084000L, ObjectPermissionsLogic.LOCK_MASK)
        assertEquals(0x0008C000L, ObjectPermissionsLogic.GROUP_SHARE_MASK)

        val fields = listOf(
            ObjectPermissionsLogic.FIELD_BASE to 0,
            ObjectPermissionsLogic.FIELD_OWNER to 1,
            ObjectPermissionsLogic.FIELD_GROUP to 2,
            ObjectPermissionsLogic.FIELD_EVERYONE to 3,
            ObjectPermissionsLogic.FIELD_NEXT_OWNER to 4,
        )
        assertEquals(fields.size, fields.map { it.first }.toSet().size)
        for ((value, bit) in fields) {
            assertEquals("field bit $bit", 1 shl bit, value)
        }
        assertEquals(0x1FL, fields.fold(0L) { acc: Long, (value, _) -> acc or value.toLong() })
    }
}
