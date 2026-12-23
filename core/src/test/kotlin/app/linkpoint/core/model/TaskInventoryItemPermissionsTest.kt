package app.linkpoint.core.model

import org.junit.Assert.assertFalse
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
}
