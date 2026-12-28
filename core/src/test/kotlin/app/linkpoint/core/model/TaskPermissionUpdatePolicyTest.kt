package app.linkpoint.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TaskPermissionUpdatePolicyTest {
    private val owner = UUID.randomUUID()
    private val box = UUID.randomUUID()
    private val item = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = box,
        assetId = UUID.randomUUID(),
        name = "Box Contents",
        description = "",
        assetType = 6,
        invType = 6,
        ownerMask = ObjectPermissionsLogic.PERM_ALL,
        baseMask = ObjectPermissionsLogic.PERM_ALL,
        nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS or ObjectPermissionsLogic.PERM_MOVE,
        ownerId = owner,
        creatorId = UUID.randomUUID(),
    )
    private val inspect = ObjectInspectInfo(objectId = box, ownerId = owner, ownerMask = ObjectPermissionsLogic.PERM_ALL)

    @Test
    fun recycledLocalIdStaleInventoryAndDuplicateItemIdsFailClosed() {
        val loaded = TaskInventoryLoadState.Loaded(listOf(item))
        assertEquals(item, TaskPermissionUpdatePolicy.currentItem(box, box, loaded, item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(UUID.randomUUID(), box, loaded, item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(null, box, loaded, item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, TaskInventoryLoadState.Loading, item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, TaskInventoryLoadState.Failed("failed"), item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, null, item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, TaskInventoryLoadState.Loaded(emptyList()), item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, TaskInventoryLoadState.Loaded(listOf(item, item)), item))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, loaded, item.copy(salePrice = 99)))
        assertNull(TaskPermissionUpdatePolicy.currentItem(box, box, loaded, item.copy(ownerMask = 0L)))
    }

    @Test
    fun unknownOrForeignPermissionMetadataCannotAuthorizeOwnerMaskEdit() {
        assertTrue(TaskPermissionUpdatePolicy.canEdit(inspect, item, owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(null, item, owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(ownerId = null), owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(creatorId = null), owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(assetId = null), owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(baseMask = 0L), owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(ownerMask = 0L), owner, null))
        assertFalse(TaskPermissionUpdatePolicy.canEdit(inspect, item.copy(groupOwned = true), owner, null))
        assertFalse(
            TaskPermissionUpdatePolicy.canEdit(
                inspect,
                item.copy(ownerId = UUID.randomUUID(), everyoneMask = ObjectPermissionsLogic.PERM_MODIFY),
                owner,
                null,
            ),
        )
    }

    @Test
    fun exactMaskPreservesNonMctBitsAndRejectsImpossibleOrUnboundedMetadata() {
        val expected = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE
        assertEquals(expected, TaskPermissionUpdatePolicy.exactNextOwnerMask(item, expected))
        assertNull(TaskPermissionUpdatePolicy.exactNextOwnerMask(item, ObjectPermissionsLogic.PERM_COPY))
        assertNull(TaskPermissionUpdatePolicy.exactNextOwnerMask(item.copy(ownerMask = 0L), expected))
        val noTransfer = item.copy(ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE)
        assertNull(TaskPermissionUpdatePolicy.exactNextOwnerMask(noTransfer, ObjectPermissionsLogic.PERM_TRANSFER or ObjectPermissionsLogic.PERM_MOVE))
    }
}
