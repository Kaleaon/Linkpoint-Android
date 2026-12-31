package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class InventoryRezValidationTest {
    private val rootId = UUID(0L, 1L)
    private val objectsId = UUID(0L, 2L)
    private val trashId = UUID(0L, 3L)

    private fun baseInventory(
        items: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        items = items,
    )

    private fun sampleItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = objectsId,
        name: String = "Crate",
        assetType: Int = 6,
        invType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        ownerMask: Long = 0x7FFFFFFFL,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
    )

    @Test
    fun validateRezInventoryItemBlocksWhenRlvaForbidsRez() {
        val item = sampleItem()
        val result = validateRezInventoryItem(
            item = item,
            canRez = false,
            inventory = baseInventory(),
            isPendingNoCopyRez = {
                fail("pending check should not run when RLVa blocks rez")
                false
            },
        )
        val invalid = result as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.BlockedByRlva)
        assertEquals(SessionNoticeReason.RlvaRezRestricted, invalid.typedReason)
        assertTrue(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsTrashedItemAndLinkToTrash() {
        val trashedObject = sampleItem(parentId = trashId, name = "Old Box")
        val linkToTrash = sampleItem(
            parentId = objectsId,
            name = "Shortcut",
            assetType = AT_LINK,
            invType = 6,
            assetId = trashedObject.id,
        )
        val inv = baseInventory(
            items = mapOf(
                trashId to listOf(trashedObject),
                objectsId to listOf(linkToTrash),
            ),
        )

        val directInvalid = validateRezInventoryItem(trashedObject, true, inv) { false } as RezItemValidation.Invalid
        assertTrue(directInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInTrashBeforeAction("Old Box", TrashBlockedAction.REZ),
            directInvalid.typedReason,
        )
        assertTrue(directInvalid.emitNoticeInResult)

        val linkInvalid = validateRezInventoryItem(linkToTrash, true, inv) { false } as RezItemValidation.Invalid
        assertTrue(linkInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInTrashBeforeAction("Shortcut", TrashBlockedAction.REZ),
            linkInvalid.typedReason,
        )
        assertTrue(linkInvalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsUnsupportedAssetType() {
        val notecard = sampleItem(name = "Notes", assetType = 7, invType = 7)
        val invalid = validateRezInventoryItem(notecard, true, baseInventory()) { false } as RezItemValidation.Invalid
        assertEquals(
            OutfitActionResult.UnsupportedItem(assetType = 7, detail = "\"Notes\" cannot be rezzed in world."),
            invalid.result,
        )
        assertEquals(SessionNoticeReason.ItemCannotBeRezzed("Notes"), invalid.typedReason)
        assertFalse(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsUnloadedLink() {
        val unloadedLink = sampleItem(
            name = "Unloaded Link",
            assetType = AT_LINK,
            invType = 6,
            assetId = UUID.randomUUID(),
        )
        val invalid = validateRezInventoryItem(unloadedLink, true, baseInventory()) { false } as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.Failed)
        assertEquals(SessionNoticeReason.RezLinkOpenOriginalFolderFirst("Unloaded Link"), invalid.typedReason)
        assertFalse(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemBlocksDuplicatePendingNoCopyRezAndShortCircuitsForCopyable() {
        val noCopy = sampleItem(name = "Rare Chair", ownerMask = 0L)
        val pending = validateRezInventoryItem(noCopy, true, baseInventory()) { it == noCopy.id }
        val invalid = pending as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.Failed)
        assertEquals(SessionNoticeReason.ItemAlreadyBeingRezzed("Rare Chair"), invalid.typedReason)
        assertTrue(invalid.emitNoticeInResult)

        val copyable = sampleItem(name = "Copyable Mesh", assetType = 49, invType = 6)
        val valid = validateRezInventoryItem(copyable, true, baseInventory()) {
            fail("pending check should short-circuit for copyable items")
            true
        }
        assertEquals(RezItemValidation.Valid(copyable), valid)
    }

    @Test
    fun isNoCopyRestoreToWorldBlockedForPlatformRespectsPermissionsOverrideAndPlatform() {
        val copyable = sampleItem(ownerMask = 0x7FFFFFFFL)
        val noCopy = sampleItem(ownerMask = 0L)

        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(copyable, allowNoCopyOverride = false, platform = GridPlatform.SECOND_LIFE))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = true, platform = GridPlatform.SECOND_LIFE))
        assertTrue(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.SECOND_LIFE))
        assertTrue(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.UNKNOWN))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.OPENSIM))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.LOCAL))
    }

    @Test
    fun canRezItemAndValidateRezInventoryItemEnforceRlvaFolderLocksForNoCopyItems() {
        val rlvRootId = UUID(0L, 10L)
        val lockedFolderId = UUID(0L, 11L)
        val unlockedRlvFolderId = UUID(0L, 12L)
        val externalTargetFolderId = UUID(0L, 13L)

        val lockedNoCopy = sampleItem(
            id = UUID(1L, 1L),
            parentId = lockedFolderId,
            name = "Locked NoCopy Crate",
            ownerMask = 0L,
        )
        val lockedCopyable = sampleItem(
            id = UUID(1L, 2L),
            parentId = lockedFolderId,
            name = "Locked Copyable Crate",
            ownerMask = 0x7FFFFFFFL,
        )
        val unlockedRlvNoCopy = sampleItem(
            id = UUID(1L, 3L),
            parentId = unlockedRlvFolderId,
            name = "Unlocked RLV Crate",
            ownerMask = 0L,
        )
        val outsideNoCopy = sampleItem(
            id = UUID(1L, 4L),
            parentId = objectsId,
            name = "Outside Crate",
            ownerMask = 0L,
        )
        val symlinkedNoCopy = sampleItem(
            id = UUID(1L, 5L),
            parentId = externalTargetFolderId,
            name = "Symlinked NoCopy Crate",
            ownerMask = 0L,
        )
        val folderSymlink = sampleItem(
            id = UUID(1L, 6L),
            parentId = rlvRootId,
            name = "LinkedLocked",
            assetType = AT_LINK_FOLDER,
            invType = 0,
            assetId = externalTargetFolderId,
        )
        val shortcutToLockedNoCopy = sampleItem(
            id = UUID(1L, 7L),
            parentId = objectsId,
            name = "Shortcut To Locked Crate",
            assetType = AT_LINK,
            invType = 6,
            assetId = lockedNoCopy.id,
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                lockedFolderId to InventoryFolder(lockedFolderId, rlvRootId, "Locked", -1, 1),
                unlockedRlvFolderId to InventoryFolder(unlockedRlvFolderId, rlvRootId, "Unlocked", -1, 1),
                externalTargetFolderId to InventoryFolder(externalTargetFolderId, rootId, "ExternalTarget", -1, 1),
            ),
            items = mapOf(
                rlvRootId to listOf(folderSymlink),
                lockedFolderId to listOf(lockedNoCopy, lockedCopyable),
                unlockedRlvFolderId to listOf(unlockedRlvNoCopy),
                objectsId to listOf(outsideNoCopy, shortcutToLockedNoCopy),
                externalTargetFolderId to listOf(symlinkedNoCopy),
            ),
            loaded = setOf(rootId, objectsId, trashId, rlvRootId, lockedFolderId, unlockedRlvFolderId, externalTargetFolderId),
        )

        val rlva = RlvaEngine(enabled = true)
        val controllerId = UUID.randomUUID()
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Locked=n,detach:LinkedLocked=n")
        val guard = InventoryRlvaGuard(rlva)

        // Direct canRezItem checks
        val directDecision = guard.canRezItem(inv, lockedNoCopy.id, lockedNoCopy)
        assertTrue(directDecision is InventoryRlvaGuard.Decision.Blocked)
        assertTrue((directDecision as InventoryRlvaGuard.Decision.Blocked).reason.contains("rezzed"))
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, directDecision.typedReason)

        assertTrue(guard.canRezItem(inv, symlinkedNoCopy.id, symlinkedNoCopy) is InventoryRlvaGuard.Decision.Blocked)
        assertTrue(guard.canRezItem(inv, lockedCopyable.id, lockedCopyable).isAllowed)
        assertTrue(guard.canRezItem(inv, unlockedRlvNoCopy.id, unlockedRlvNoCopy).isAllowed)
        assertTrue(guard.canRezItem(inv, outsideNoCopy.id, outsideNoCopy).isAllowed)
        assertTrue(guard.canRezItem(inv, UUID.randomUUID(), null).isAllowed)

        // validateRezInventoryItem blocks direct locked no-copy item before isPendingNoCopyRez
        val directInvalid = validateRezInventoryItem(
            item = lockedNoCopy,
            canRez = true,
            inventory = inv,
            rlvaGuard = guard,
        ) {
            fail("pending check should not run when InventoryRlvaGuard blocks rez")
            true
        } as RezItemValidation.Invalid
        assertTrue(directInvalid.result is OutfitActionResult.BlockedByRlva)
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, directInvalid.typedReason)
        assertTrue(directInvalid.emitNoticeInResult)
        assertTrue(directInvalid.errorMessage.contains("rezzed"))

        // validateRezInventoryItem blocks AT_LINK_FOLDER-linked locked no-copy item
        val symlinkedInvalid = validateRezInventoryItem(
            item = symlinkedNoCopy,
            canRez = true,
            inventory = inv,
            rlvaGuard = guard,
        ) { false } as RezItemValidation.Invalid
        assertTrue(symlinkedInvalid.result is OutfitActionResult.BlockedByRlva)
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, symlinkedInvalid.typedReason)
        assertTrue(symlinkedInvalid.emitNoticeInResult)

        // validateRezInventoryItem blocks AT_LINK shortcut outside #RLV targeting locked no-copy item
        val shortcutInvalid = validateRezInventoryItem(
            item = shortcutToLockedNoCopy,
            canRez = true,
            inventory = inv,
            rlvaGuard = guard,
        ) { false } as RezItemValidation.Invalid
        assertTrue(shortcutInvalid.result is OutfitActionResult.BlockedByRlva)
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, shortcutInvalid.typedReason)
        assertTrue(shortcutInvalid.emitNoticeInResult)

        // Copyable item in locked folder, unlocked #RLV no-copy item, and outside no-copy item remain allowed
        assertEquals(
            RezItemValidation.Valid(lockedCopyable),
            validateRezInventoryItem(lockedCopyable, true, inv, guard) { false },
        )
        assertEquals(
            RezItemValidation.Valid(unlockedRlvNoCopy),
            validateRezInventoryItem(unlockedRlvNoCopy, true, inv, guard) { false },
        )
        assertEquals(
            RezItemValidation.Valid(outsideNoCopy),
            validateRezInventoryItem(outsideNoCopy, true, inv, guard) { false },
        )

        // Disabling RLVa makes canRezItem and validateRezInventoryItem allow locked no-copy items
        rlva.enabled = false
        assertTrue(guard.canRezItem(inv, lockedNoCopy.id, lockedNoCopy).isAllowed)
        assertEquals(
            RezItemValidation.Valid(lockedNoCopy),
            validateRezInventoryItem(lockedNoCopy, true, inv, guard) { false },
        )
        assertEquals(
            RezItemValidation.Valid(lockedNoCopy),
            validateRezInventoryItem(shortcutToLockedNoCopy, true, inv, guard) { false },
        )
    }

    @Test
    fun validateRezInventoryItemEnforcesProtectedFolderAndActivelyWornGuardsForNoCopyAndLinks() {
        val protectedVaultId = UUID(0L, 20L)
        val nestedProtectedId = UUID(0L, 21L)

        val protectedNoCopy = sampleItem(
            id = UUID(2L, 1L),
            parentId = nestedProtectedId,
            name = "Protected Vase",
            ownerMask = 0L,
        )
        val protectedCopyable = sampleItem(
            id = UUID(2L, 2L),
            parentId = nestedProtectedId,
            name = "Protected Copyable Vase",
            ownerMask = 0x7FFFFFFFL,
        )
        val linkToProtectedNoCopy = sampleItem(
            id = UUID(2L, 3L),
            parentId = objectsId,
            name = "Shortcut To Protected Vase",
            assetType = AT_LINK,
            invType = 6,
            assetId = protectedNoCopy.id,
            ownerMask = 0x7FFFFFFFL,
        )
        val wornNoCopy = sampleItem(
            id = UUID(2L, 4L),
            parentId = objectsId,
            name = "Worn NoCopy HUD",
            ownerMask = 0L,
        )
        val wornCopyable = sampleItem(
            id = UUID(2L, 5L),
            parentId = objectsId,
            name = "Worn Copyable HUD",
            ownerMask = 0x7FFFFFFFL,
        )
        val linkToWornNoCopy = sampleItem(
            id = UUID(2L, 6L),
            parentId = objectsId,
            name = "Shortcut To Worn HUD",
            assetType = AT_LINK,
            invType = 6,
            assetId = wornNoCopy.id,
            ownerMask = 0x7FFFFFFFL,
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                protectedVaultId to InventoryFolder(protectedVaultId, rootId, "Vault", -1, 1),
                nestedProtectedId to InventoryFolder(nestedProtectedId, protectedVaultId, "Heirlooms", -1, 1),
            ),
            items = mapOf(
                nestedProtectedId to listOf(protectedNoCopy, protectedCopyable),
                objectsId to listOf(linkToProtectedNoCopy, wornNoCopy, wornCopyable, linkToWornNoCopy),
            ),
            loaded = setOf(rootId, objectsId, trashId, protectedVaultId, nestedProtectedId),
            userProtectedFolderIds = setOf(protectedVaultId),
        )
        val activeWornIds = setOf(wornNoCopy.id, wornCopyable.id)

        // Direct protected no-copy item is blocked before isPendingNoCopyRez
        val protectedInvalid = validateRezInventoryItem(
            item = protectedNoCopy,
            canRez = true,
            inventory = inv,
            activeWornItemIds = activeWornIds,
        ) {
            fail("pending check should not run when protected-folder guard blocks rez")
            true
        } as RezItemValidation.Invalid
        assertTrue(protectedInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInsideProtectedFolder("Protected Vase", "Vault"),
            protectedInvalid.typedReason,
        )
        assertTrue(protectedInvalid.emitNoticeInResult)

        // AT_LINK targeting protected no-copy item is also blocked
        val linkProtectedInvalid = validateRezInventoryItem(
            item = linkToProtectedNoCopy,
            canRez = true,
            inventory = inv,
            activeWornItemIds = activeWornIds,
        ) { false } as RezItemValidation.Invalid
        assertTrue(linkProtectedInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInsideProtectedFolder("Protected Vase", "Vault"),
            linkProtectedInvalid.typedReason,
        )
        assertTrue(linkProtectedInvalid.emitNoticeInResult)

        // Direct actively worn no-copy item is blocked before isPendingNoCopyRez
        val wornInvalid = validateRezInventoryItem(
            item = wornNoCopy,
            canRez = true,
            inventory = inv,
            activeWornItemIds = activeWornIds,
        ) {
            fail("pending check should not run when actively-worn guard blocks rez")
            true
        } as RezItemValidation.Invalid
        assertTrue(wornInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.WornItemCannotRez("Worn NoCopy HUD"),
            wornInvalid.typedReason,
        )
        assertTrue(wornInvalid.emitNoticeInResult)

        // AT_LINK targeting actively worn no-copy item is also blocked
        val linkWornInvalid = validateRezInventoryItem(
            item = linkToWornNoCopy,
            canRez = true,
            inventory = inv,
            activeWornItemIds = activeWornIds,
        ) { false } as RezItemValidation.Invalid
        assertTrue(linkWornInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.WornItemCannotRez("Worn NoCopy HUD"),
            linkWornInvalid.typedReason,
        )
        assertTrue(linkWornInvalid.emitNoticeInResult)

        // Copyable items in protected folders or actively worn remain allowed
        assertEquals(
            RezItemValidation.Valid(protectedCopyable),
            validateRezInventoryItem(
                item = protectedCopyable,
                canRez = true,
                inventory = inv,
                activeWornItemIds = activeWornIds,
            ) { false },
        )
        assertEquals(
            RezItemValidation.Valid(wornCopyable),
            validateRezInventoryItem(
                item = wornCopyable,
                canRez = true,
                inventory = inv,
                activeWornItemIds = activeWornIds,
            ) { false },
        )
    }
}
