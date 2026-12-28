package app.linkpoint.core

import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryCopyBatchRequest
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaUnifiedFolderIndexAndGuardTest {

    @Test
    fun `AT_LINK and AT_LINK_FOLDER worn items enforce shared locks and avoid false unshared blocks`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val clothingId = UUID(0, 4)
        val objectsId = UUID(0, 5)
        val externalTargetFolderId = UUID(0, 6)
        val cofId = UUID(0, 7)

        val linkedShirtId = UUID(1, 1)
        val linkedShirtRlvLinkId = UUID(1, 2)
        val linkedShirtCofLinkId = UUID(1, 3)
        val symlinkedCuffId = UUID(1, 4)
        val symlinkedCuffCofLinkId = UUID(1, 5)
        val unsharedRingId = UUID(1, 6)
        val folderSymlinkItemId = UUID(1, 7)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
                externalTargetFolderId to InventoryFolder(externalTargetFolderId, rootId, "RestraintsRaw", typeDefault = -1, version = 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            ),
            items = mapOf(
                rlvRootId to listOf(
                    InventoryItem(folderSymlinkItemId, rlvRootId, "RestraintsAlias", assetType = 25, invType = 0, description = "", assetId = externalTargetFolderId),
                ),
                outfitsId to listOf(
                    InventoryItem(linkedShirtRlvLinkId, outfitsId, "Linked Shirt", assetType = 24, invType = 18, description = "", assetId = linkedShirtId),
                ),
                clothingId to listOf(
                    InventoryItem(linkedShirtId, clothingId, "Linked Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = WearableType.SHIRT.code),
                ),
                externalTargetFolderId to listOf(
                    InventoryItem(symlinkedCuffId, externalTargetFolderId, "Symlinked Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 4)),
                ),
                objectsId to listOf(
                    InventoryItem(unsharedRingId, objectsId, "Unshared Ring", assetType = 6, invType = 6, description = "", assetId = UUID(2, 6)),
                ),
                cofId to listOf(
                    InventoryItem(linkedShirtCofLinkId, cofId, "Linked Shirt", assetType = 24, invType = 18, description = "", assetId = linkedShirtId),
                    InventoryItem(symlinkedCuffCofLinkId, cofId, "Symlinked Cuff", assetType = 24, invType = 6, description = "", assetId = symlinkedCuffId),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, clothingId, objectsId, externalTargetFolderId, cofId),
        )

        val rlva = RlvaEngine(enabled = true)
        val controllerId = UUID.randomUUID()
        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfIdProvider = { null },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { setOf(symlinkedCuffId, unsharedRingId) },
        )

        // 1. @unsharedwear=n and @unsharedunwear=n must NOT block AT_LINK or AT_LINK_FOLDER items under #RLV,
        //    while still blocking genuinely unshared items outside #RLV.
        val _ = rlva.processCommand(controllerId, "Collar", "@unsharedwear=n,unsharedunwear=n")
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(linkedShirtCofLinkId, linkedShirtId)).isAllowed)
        assertTrue(gate.canRemoveWearable(WearableType.SHIRT, listOf(linkedShirtCofLinkId, linkedShirtId)).isAllowed)
        assertTrue(gate.canDetachInventoryItem(symlinkedCuffCofLinkId, symlinkedCuffId).isAllowed)
        assertFalse(gate.canAttachUnsharedItem(listOf(unsharedRingId)).isAllowed)
        assertFalse(gate.canDetachInventoryItem(unsharedRingId, unsharedRingId).isAllowed)

        // 2. @detach:<folder>=n blocks AT_LINK and AT_LINK_FOLDER items when passed via original or COF link UUIDs.
        val _ = rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits=n,detach:RestraintsAlias=n")
        val shirtDetach = gate.canRemoveWearable(WearableType.SHIRT, listOf(linkedShirtCofLinkId, linkedShirtId))
        assertFalse(shirtDetach.isAllowed)
        assertTrue((shirtDetach as AttachmentRlvaGate.Decision.Blocked).typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted)
        val cuffDetach = gate.canDetachInventoryItem(symlinkedCuffCofLinkId, symlinkedCuffId)
        assertFalse(cuffDetach.isAllowed)
        assertTrue((cuffDetach as AttachmentRlvaGate.Decision.Blocked).typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted)

        // 3. @sharedunwear=n blocks both AT_LINK and AT_LINK_FOLDER items.
        val _ = rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = rlva.processCommand(controllerId, "Collar", "@sharedunwear=n")
        assertFalse(gate.canRemoveWearable(WearableType.SHIRT, listOf(linkedShirtId)).isAllowed)
        assertFalse(gate.canDetachInventoryItem(symlinkedCuffCofLinkId, symlinkedCuffId).isAllowed)
    }

    @Test
    fun `AT_LINK_FOLDER symlinks work across queries and cycles terminate without looping`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val loopAId = UUID(0, 4)
        val loopBId = UUID(0, 5)
        val tildeHiddenId = UUID(0, 6)
        val dotHiddenId = UUID(0, 7)
        val externalOutfitId = UUID(0, 8)
        val externalNestedId = UUID(0, 9)

        val shirtInExternalId = UUID(1, 1)
        val hiddenShirtId = UUID(1, 2)
        val loopItemId = UUID(1, 3)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                loopAId to InventoryFolder(loopAId, rlvRootId, "LoopA", typeDefault = -1, version = 1),
                loopBId to InventoryFolder(loopBId, rootId, "LoopB", typeDefault = -1, version = 1),
                tildeHiddenId to InventoryFolder(tildeHiddenId, rlvRootId, "~SecretStuff", typeDefault = -1, version = 1),
                dotHiddenId to InventoryFolder(dotHiddenId, rlvRootId, ".PrivateStuff", typeDefault = -1, version = 1),
                externalOutfitId to InventoryFolder(externalOutfitId, rootId, "RealFormal", typeDefault = -1, version = 1),
                externalNestedId to InventoryFolder(externalNestedId, externalOutfitId, "Evening", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                rlvRootId to listOf(
                    // Symlink to external folder exposed under link name "FormalAlias"
                    InventoryItem(UUID(3, 1), rlvRootId, "FormalAlias", assetType = 25, invType = 0, description = "", assetId = externalOutfitId),
                    // Hidden tilde symlink should not be exposed
                    InventoryItem(UUID(3, 2), rlvRootId, "~HiddenAlias", assetType = 25, invType = 0, description = "", assetId = externalOutfitId),
                ),
                loopAId to listOf(
                    // Cycle: LoopA -> LoopB -> LoopA, plus self-link LoopA -> LoopA and link back to #RLV root
                    InventoryItem(UUID(3, 3), loopAId, "ToLoopB", assetType = 25, invType = 0, description = "", assetId = loopBId),
                    InventoryItem(UUID(3, 4), loopAId, "SelfLoop", assetType = 25, invType = 0, description = "", assetId = loopAId),
                    InventoryItem(UUID(3, 5), loopAId, "RootLoop", assetType = 25, invType = 0, description = "", assetId = rlvRootId),
                    InventoryItem(loopItemId, loopAId, "Loop Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(4, 3)),
                ),
                loopBId to listOf(
                    InventoryItem(UUID(3, 6), loopBId, "BackToLoopA", assetType = 25, invType = 0, description = "", assetId = loopAId),
                ),
                externalNestedId to listOf(
                    InventoryItem(shirtInExternalId, externalNestedId, "Evening Gown", assetType = 5, invType = 18, description = "", assetId = UUID(4, 1), flags = WearableType.SHIRT.code),
                ),
                tildeHiddenId to listOf(
                    InventoryItem(hiddenShirtId, tildeHiddenId, "Hidden Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(4, 2), flags = WearableType.SHIRT.code),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, loopAId, loopBId, tildeHiddenId, dotHiddenId, externalOutfitId, externalNestedId),
        )

        val rlva = RlvaEngine(enabled = true)

        // @getinv exposes FormalAlias, LoopA, Outfits and hides ~SecretStuff, ~HiddenAlias, .PrivateStuff
        assertEquals(
            "FormalAlias,LoopA,Outfits",
            rlva.querySharedFolderReply(inv, "", includeWornState = false, wornItemIds = emptySet()),
        )
        assertEquals(
            "Evening",
            rlva.querySharedFolderReply(inv, "FormalAlias", includeWornState = false, wornItemIds = emptySet()),
        )
        assertNull(rlva.resolveSharedFolder(inv, "~SecretStuff"))
        assertNull(rlva.resolveSharedFolder(inv, "~HiddenAlias"))
        assertNull(rlva.resolveSharedFolder(inv, ".PrivateStuff"))
        assertEquals(externalNestedId, rlva.resolveSharedFolder(inv, "FormalAlias/Evening")?.id)

        // @getinvworn includes symlinked descendant worn state and terminates cleanly on LoopA cycle
        val wornReply = rlva.querySharedFolderReply(
            inv = inv,
            subPath = "",
            includeWornState = true,
            wornItemIds = setOf(shirtInExternalId),
        )
        assertTrue("Expected FormalAlias|03 in @getinvworn reply: $wornReply", wornReply.contains("FormalAlias|03"))
        assertFalse("Must not expose ~SecretStuff in @getinvworn: $wornReply", wornReply.contains("~SecretStuff"))
        assertFalse("Must not expose ~HiddenAlias in @getinvworn: $wornReply", wornReply.contains("~HiddenAlias"))

        // @findfolder / @findfolders find symlinked paths and hide ~ folders
        assertEquals(listOf("FormalAlias/Evening"), rlva.findSharedFolderPaths(inv, "formalalias&&evening"))
        assertTrue(rlva.findSharedFolderPaths(inv, "secret").isEmpty())
        assertTrue(rlva.findSharedFolderPaths(inv, "hiddenalias").isEmpty())
        assertEquals(listOf("LoopA/ToLoopB"), rlva.findSharedFolderPaths(inv, "toloopb"))

        // Recursive collectSharedFolderItems traverses symlinks, skips ~ folders, and terminates on cycles
        val collected = rlva.collectSharedFolderItems(inv, "", recursive = true)
        val collectedIds = collected.map { it.second.id }.toSet()
        assertTrue(shirtInExternalId in collectedIds)
        assertTrue(loopItemId in collectedIds)
        assertFalse("~SecretStuff items must not be collected recursively", hiddenShirtId in collectedIds)

        // formatSharedFolderReply also strips ~-prefixed names
        assertEquals(
            "Formal,Outfits",
            rlva.formatSharedFolderReply(listOf("Outfits", "~Hidden", ".Dot", "Formal"), includeWornState = false),
        )
    }

    @Test
    fun `index automatically invalidates when InventoryState changes`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val folderId = UUID(0, 3)
        val itemId = UUID(1, 1)

        val inv1 = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                folderId to InventoryFolder(folderId, rlvRootId, "OldName", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                folderId to listOf(
                    InventoryItem(itemId, folderId, "Item", assetType = 6, invType = 6, description = "", assetId = UUID(2, 1)),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, folderId),
        )

        val rlva = RlvaEngine(enabled = true)
        assertEquals(listOf("OldName"), rlva.findSharedFolderPathsForItemIds(inv1, setOf(itemId)))

        val inv2 = inv1.copy(
            folders = inv1.folders + (folderId to inv1.folders.getValue(folderId).copy(name = "NewName")),
        )
        assertEquals(listOf("NewName"), rlva.findSharedFolderPathsForItemIds(inv2, setOf(itemId)))
        assertNull(rlva.resolveSharedFolder(inv2, "OldName"))
        assertNotNull(rlva.resolveSharedFolder(inv2, "NewName"))
    }

    @Test
    fun `all six non-force this lock commands emit effects and resolve to canonical locks with release and clear`() {
        val rlva = RlvaEngine(enabled = true)
        val issuerId = UUID.randomUUID()
        val otherObjectId = UUID.randomUUID()

        val effects = rlva.processCommand(
            issuerId,
            "Collar",
            "@attachthis=n,attachoverthis:chest=n,attachallthis=n,attachalloverthis:shirt=n,detachthis=n,detachallthis=n",
        )
        assertEquals(6, effects.size)
        assertTrue(effects.all { it is RlvaEffect.SharedFolderThisLock })
        // Raw *this keys must NOT be stored before effect resolution
        assertTrue(rlva.activeRestrictions().isEmpty())

        val expectedCanonical = listOf("attach", "attachover", "attachall", "attachallover", "detach", "detachall")
        assertEquals(expectedCanonical, effects.map { (it as RlvaEffect.SharedFolderThisLock).canonicalBehaviour })

        // Apply each resolved lock to distinct paths and verify enforcement
        val lockEffects = effects.map { it as RlvaEffect.SharedFolderThisLock }
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[0].behaviour, lockEffects[0].option, "attach", listOf("Outfits/F0"), "n")
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[1].behaviour, lockEffects[1].option, "attachover", listOf("Outfits/F1"), "n")
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[2].behaviour, lockEffects[2].option, "attachall", listOf("Outfits/F2"), "n")
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[3].behaviour, lockEffects[3].option, "attachallover", listOf("Outfits/F3"), "n")
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[4].behaviour, lockEffects[4].option, "detach", listOf("Outfits/F4"), "n")
        rlva.applyResolvedThisFolderLock(issuerId, lockEffects[5].behaviour, lockEffects[5].option, "detachall", listOf("Outfits/F5"), "n")

        assertFalse(rlva.canAttachSharedFolder("Outfits/F0"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/F1"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/F2/Sub"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/F3/Sub"))
        assertFalse(rlva.canDetachSharedFolder("Outfits/F4"))
        assertFalse(rlva.canDetachSharedFolder("Outfits/F5/Sub"))
        assertTrue(rlva.isFolderLocked("Outfits/F4"))

        // Self-exclusion for @detachme=force: issuer bypasses its own resolved lock, but not another object's lock
        assertTrue(rlva.canDetachSharedFolderExcluding("Outfits/F4", setOf(issuerId)))
        rlva.applyResolvedThisFolderLock(otherObjectId, "detachthis", "", "detach", listOf("Outfits/F4"), "n")
        assertFalse(rlva.canDetachSharedFolderExcluding("Outfits/F4", setOf(issuerId)))
        rlva.releaseObject(otherObjectId)
        assertTrue(rlva.canDetachSharedFolderExcluding("Outfits/F4", setOf(issuerId)))

        // Release via =y even when resolvedPaths is empty (uses recorded mapping)
        val releaseEffects = rlva.processCommand(issuerId, "Collar", "@detachthis=y,attachoverthis:chest=rem")
        assertEquals(2, releaseEffects.size)
        for (eff in releaseEffects.map { it as RlvaEffect.SharedFolderThisLock }) {
            rlva.applyResolvedThisFolderLock(issuerId, eff.behaviour, eff.option, eff.canonicalBehaviour, emptyList(), eff.param)
        }
        assertTrue(rlva.canDetachSharedFolder("Outfits/F4"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/F1"))

        // Filtered @clear:detachallthis clears the recorded canonical detachall lock
        val _ = rlva.processCommand(issuerId, "Collar", "@clear:detachallthis")
        assertTrue(rlva.canDetachSharedFolder("Outfits/F5/Sub"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/F0"))

        // Bare @clear releases remaining resolved locks
        val _ = rlva.processCommand(issuerId, "Collar", "@clear")
        assertTrue(rlva.canAttachSharedFolder("Outfits/F0"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/F2/Sub"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/F3/Sub"))
    }

    @Test
    fun `InventoryRlvaGuard blocks locked folders parents items and boundary crossings and is a no-op when disabled`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val parentFolderId = UUID(0, 3)
        val lockedFolderId = UUID(0, 4)
        val unlockedRlvFolderId = UUID(0, 5)
        val outsideFolderId = UUID(0, 6)
        val trashId = UUID(0, 7)

        val lockedItemId = UUID(1, 1)
        val unlockedRlvItemId = UUID(1, 2)
        val outsideItemId = UUID(1, 3)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                parentFolderId to InventoryFolder(parentFolderId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                lockedFolderId to InventoryFolder(lockedFolderId, parentFolderId, "LockedSet", typeDefault = -1, version = 1),
                unlockedRlvFolderId to InventoryFolder(unlockedRlvFolderId, rlvRootId, "FreeSet", typeDefault = -1, version = 1),
                outsideFolderId to InventoryFolder(outsideFolderId, rootId, "Objects", typeDefault = 6, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
            ),
            items = mapOf(
                lockedFolderId to listOf(
                    InventoryItem(lockedItemId, lockedFolderId, "Locked Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 1)),
                ),
                unlockedRlvFolderId to listOf(
                    InventoryItem(unlockedRlvItemId, unlockedRlvFolderId, "Free Hat", assetType = 6, invType = 6, description = "", assetId = UUID(2, 2)),
                ),
                outsideFolderId to listOf(
                    InventoryItem(outsideItemId, outsideFolderId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID(2, 3)),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, parentFolderId, lockedFolderId, unlockedRlvFolderId, outsideFolderId, trashId),
        )

        val rlva = RlvaEngine(enabled = false)
        val guard = InventoryRlvaGuard(rlva)
        val controllerId = UUID.randomUUID()

        // Disabled RLVa: strict no-op
        assertTrue(guard.canMutateFolder(inv, lockedFolderId, InventoryRlvaGuard.FolderMutationAction.RENAME).isAllowed)
        assertTrue(guard.canMutateItem(inv, lockedItemId, action = InventoryRlvaGuard.ItemMutationAction.DELETE).isAllowed)

        // Enable RLVa and lock Outfits/LockedSet
        rlva.enabled = true
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/LockedSet=n")

        // Locked folder itself cannot be renamed, moved, trashed, or deleted
        assertFalse(guard.canMutateFolder(inv, lockedFolderId, InventoryRlvaGuard.FolderMutationAction.RENAME).isAllowed)
        assertFalse(guard.canMutateFolder(inv, lockedFolderId, InventoryRlvaGuard.FolderMutationAction.MOVE, outsideFolderId).isAllowed)
        assertFalse(guard.canMutateFolder(inv, lockedFolderId, InventoryRlvaGuard.FolderMutationAction.TRASH, trashId).isAllowed)
        assertFalse(guard.canMutateFolder(inv, lockedFolderId, InventoryRlvaGuard.FolderMutationAction.DELETE).isAllowed)

        // Parent of locked folder and #RLV root cannot be renamed, moved, trashed, or deleted
        assertFalse(guard.canMutateFolder(inv, parentFolderId, InventoryRlvaGuard.FolderMutationAction.RENAME).isAllowed)
        assertFalse(guard.canMutateFolder(inv, parentFolderId, InventoryRlvaGuard.FolderMutationAction.MOVE, outsideFolderId).isAllowed)
        assertFalse(guard.canMutateFolder(inv, parentFolderId, InventoryRlvaGuard.FolderMutationAction.DELETE).isAllowed)
        assertFalse(guard.canMutateFolder(inv, rlvRootId, InventoryRlvaGuard.FolderMutationAction.RENAME).isAllowed)

        // Item inside locked folder cannot be renamed, moved, trashed, or deleted
        assertFalse(guard.canMutateItem(inv, lockedItemId, action = InventoryRlvaGuard.ItemMutationAction.RENAME).isAllowed)
        assertFalse(guard.canMutateItem(inv, lockedItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = outsideFolderId).isAllowed)
        assertFalse(guard.canMutateItem(inv, lockedItemId, action = InventoryRlvaGuard.ItemMutationAction.TRASH, destinationFolderId = trashId).isAllowed)
        assertFalse(guard.canMutateItem(inv, lockedItemId, action = InventoryRlvaGuard.ItemMutationAction.DELETE).isAllowed)

        // Moving an item into a locked #RLV folder is blocked
        assertFalse(guard.canMutateItem(inv, outsideItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = lockedFolderId).isAllowed)

        // Unlocked #RLV folder/item moves remain allowed when no unshared boundary lock is active
        assertTrue(guard.canMutateItem(inv, outsideItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canMutateItem(inv, unlockedRlvItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = outsideFolderId).isAllowed)

        // Boundary crossing blocked under @unsharedwear=n or @unsharedunwear=n
        val _ = rlva.processCommand(controllerId, "Collar", "@unsharedwear=n")
        assertFalse(guard.canMutateItem(inv, outsideItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canMutateItem(inv, unlockedRlvItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = outsideFolderId).isAllowed)
        val _ = rlva.processCommand(controllerId, "Collar", "@unsharedwear=y,unsharedunwear=n")
        assertFalse(guard.canMutateItem(inv, outsideItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canMutateItem(inv, unlockedRlvItemId, action = InventoryRlvaGuard.ItemMutationAction.MOVE, destinationFolderId = outsideFolderId).isAllowed)
    }

    @Test
    fun `session single and bulk mutation handlers block locked RLV edits locally without network traffic`() = runBlocking {
        val mutationPackets = MutableStateFlow<List<Int>>(emptyList())
        val trashId = UUID(0, 801)
        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(trashId, MockGrid.INV_ROOT, "Trash", typeDefault = 14),
            )
            onUdpPacket = { pkt ->
                if (
                    pkt.messageId == Msg.UpdateInventoryFolder ||
                    pkt.messageId == Msg.MoveInventoryFolder ||
                    pkt.messageId == Msg.RemoveInventoryFolder ||
                    pkt.messageId == Msg.MoveInventoryItem ||
                    pkt.messageId == Msg.RemoveInventoryItem ||
                    pkt.messageId == Msg.UpdateInventoryItem
                ) {
                    mutationPackets.update { it + pkt.messageId }
                }
            }
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-mutation-guard-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)

                val rootId = session.inventory.value.rootId!!
                val rlvRootId = UUID.randomUUID()
                val parentId = UUID.randomUUID()
                val lockedId = UUID.randomUUID()
                val freeId = UUID.randomUUID()
                val outsideId = UUID.randomUUID()
                val lockedItemId = UUID.randomUUID()
                val outsideItemId = UUID.randomUUID()

                session.updateInventoryState { st, _ ->
                    st.copy(
                        folders = st.folders + mapOf(
                            rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                            parentId to InventoryFolder(parentId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                            lockedId to InventoryFolder(lockedId, parentId, "Locked", typeDefault = -1, version = 1),
                            freeId to InventoryFolder(freeId, rlvRootId, "Free", typeDefault = -1, version = 1),
                            outsideId to InventoryFolder(outsideId, rootId, "Scratch", typeDefault = -1, version = 1),
                        ),
                        items = st.items + mapOf(
                            lockedId to listOf(
                                InventoryItem(lockedItemId, lockedId, "Locked Cuff", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                            outsideId to listOf(
                                InventoryItem(outsideItemId, outsideId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                        ),
                        loaded = st.loaded + setOf(rootId, rlvRootId, parentId, lockedId, freeId, outsideId, trashId),
                    )
                }

                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@detach:Outfits/Locked=n,unsharedwear=n")

                // 1. Single folder rename, move, trash, delete all throw InventoryGuardException with RlvaInventoryRestricted
                assertGuardBlocked { session.renameInventoryFolderAsync(lockedId, "Renamed") }
                assertGuardBlocked { session.renameInventoryFolderAsync(parentId, "RenamedParent") }
                assertGuardBlocked { session.moveInventoryFolderAsync(lockedId, outsideId) }
                assertGuardBlocked { session.trashInventoryFolderAsync(lockedId) }
                assertGuardBlocked { session.removeInventoryFolderAsync(lockedId) }

                // 2. Single item move, trash, delete, and boundary crossing all throw InventoryGuardException
                assertGuardBlocked { session.moveInventoryItemAsync(lockedItemId, outsideId) }
                assertGuardBlocked { session.trashInventoryItemAsync(lockedItemId) }
                assertGuardBlocked { session.removeInventoryItemAsync(lockedItemId) }
                assertGuardBlocked { session.moveInventoryItemAsync(outsideItemId, freeId) }

                // 3. Bulk move into locked destination throws upfront; bulk trash fails locked folder and item targets locally
                assertGuardBlocked {
                    val _ = session.moveInventoryTargetsBulkAsync(emptyList(), listOf(outsideItemId), lockedId)
                }
                val bulkTrashFolder = session.trashInventoryTargetsBulkAsync(listOf(lockedId), emptyList())
                assertEquals(0, bulkTrashFolder.succeeded)
                assertEquals(1, bulkTrashFolder.failed)
                assertEquals(setOf(lockedId), bulkTrashFolder.failedIds)

                val bulkTrashItem = session.trashInventoryTargetsBulkAsync(emptyList(), listOf(lockedItemId))
                assertEquals(0, bulkTrashItem.succeeded)
                assertEquals(1, bulkTrashItem.failed)
                assertEquals(setOf(lockedItemId), bulkTrashItem.failedIds)

                // Zero mutation packets sent to simulator
                assertTrue("Expected zero simulator mutation packets, saw ${mutationPackets.value}", mutationPackets.value.isEmpty())
                val gotNotices = awaitUntil(timeoutMs = 2_000L) {
                    notices.value.filterIsInstance<ViewerNotice.Error>()
                        .count { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted } >= 10
                }
                val rlvaErrorNotices = notices.value.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted }
                assertTrue("Expected RlvaInventoryRestricted notices, saw ${rlvaErrorNotices.size} (total ${notices.value.size})", gotNotices)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `session dispatches non-force detachthis lock effect through shared effects channel`() = runBlocking {
        val cofId = UUID(0, 802)
        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-this-lock-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)

                val rootId = session.inventory.value.rootId!!
                val rlvRootId = UUID.randomUUID()
                val collarFolderId = UUID.randomUUID()
                val collarItemId = UUID.randomUUID()
                val collarSceneFullId = UUID.randomUUID()
                val selfFullId = session.agentId

                session.scene.putForTest(SimObject(localId = 100L, fullId = selfFullId, parentId = 0L))
                session.scene.putForTest(
                    SimObject(
                        localId = 101L,
                        fullId = collarSceneFullId,
                        parentId = 100L,
                        attachItemId = collarItemId,
                        attachmentPoint = WornAttachmentTracker.pointIdForName("neck")!!,
                    ),
                )

                session.updateInventoryState { st, _ ->
                    st.copy(
                        folders = st.folders + mapOf(
                            rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                            collarFolderId to InventoryFolder(collarFolderId, rlvRootId, "CollarSet", typeDefault = -1, version = 1),
                        ),
                        items = st.items + mapOf(
                            collarFolderId to listOf(
                                InventoryItem(collarItemId, collarFolderId, "Gold Collar", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                        ),
                        loaded = st.loaded + setOf(rootId, cofId, rlvRootId, collarFolderId),
                    )
                }

                // Send @detachthis=n via dispatchRlvaEffects -> resolves CollarSet and applies canonical detach:collarset
                val lockEffects = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@detachthis=n")
                session.dispatchRlvaEffects(lockEffects)
                val locked = awaitUntil(timeoutMs = 5_000L) { !session.rlva.canDetachSharedFolder("CollarSet") }
                assertTrue("Expected @detachthis=n to lock #RLV/CollarSet", locked)
                assertTrue(session.rlva.isFolderLocked("CollarSet"))

                // @detachme=force from the collar itself bypasses its own resolved lock
                val selfDetachDecision = session.attachmentRlvaGate.canForceDetachSelf(
                    issuingObjectId = collarSceneFullId,
                    itemId = collarItemId,
                    targetId = collarItemId,
                )
                assertTrue("Issuing object must bypass its own @detachthis=n lock on @detachme=force", selfDetachDecision.isAllowed)

                // Release via @detachthis=y
                val unlockEffects = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@detachthis=y")
                session.dispatchRlvaEffects(unlockEffects)
                val unlocked = awaitUntil(timeoutMs = 5_000L) { session.rlva.canDetachSharedFolder("CollarSet") }
                assertTrue("Expected @detachthis=y to unlock #RLV/CollarSet", unlocked)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `hydrateSharedFolderPath follows AT_LINK_FOLDER symlinks skips tilde folders and stops on cycles`() = runBlocking {
        val rlvRootId = UUID(0, 701)
        val externalTargetId = UUID(0, 702)
        val externalChildId = UUID(0, 703)
        val tildeFolderId = UUID(0, 704)
        val cycleAId = UUID(0, 705)
        val cycleBId = UUID(0, 706)
        val nestedItemId = UUID(201, 701)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(externalTargetId, MockGrid.INV_ROOT, "ExternalTarget", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(externalChildId, externalTargetId, "DeepSub", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(tildeFolderId, rlvRootId, "~Private", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(cycleAId, rlvRootId, "CycleA", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(cycleBId, MockGrid.INV_ROOT, "CycleB", typeDefault = -1),
            )
            extraFolderItems[rlvRootId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = UUID(202, 1),
                    parentId = rlvRootId,
                    name = "LinkedOutfit",
                    assetType = 25,
                    invType = 0,
                    assetId = externalTargetId,
                ),
            )
            extraFolderItems[externalChildId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = nestedItemId,
                    parentId = externalChildId,
                    name = "Deep Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = UUID(203, 1),
                    flags = WearableType.SHIRT.code,
                ),
            )
            extraFolderItems[cycleAId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = UUID(202, 2),
                    parentId = cycleAId,
                    name = "ToB",
                    assetType = 25,
                    invType = 0,
                    assetId = cycleBId,
                ),
            )
            extraFolderItems[cycleBId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = UUID(202, 3),
                    parentId = cycleBId,
                    name = "BackToA",
                    assetType = 25,
                    invType = 0,
                    assetId = cycleAId,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-hydrate-symlink-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)

                // Hydrating a tilde-prefixed path must return null
                assertNull(session.hydrateSharedFolderPath("~Private", includeDescendants = true))

                // Hydrating through AT_LINK_FOLDER symlink fetches target descendant folder
                val resolved = session.hydrateSharedFolderPath("LinkedOutfit/DeepSub", includeDescendants = true)
                assertEquals(externalChildId, resolved?.id)
                assertTrue(externalChildId in session.inventory.value.loaded)
                assertNotNull(session.inventory.value.findItem(nestedItemId))

                // Hydrating entire #RLV with cyclic AT_LINK_FOLDER terminates cleanly and loads both cycle nodes once
                val rootHydrated = session.hydrateSharedFolderPath("", includeDescendants = true)
                assertEquals(rlvRootId, rootHydrated?.id)
                assertTrue(externalTargetId in session.inventory.value.loaded)
                assertTrue(cycleAId in session.inventory.value.loaded)
                assertTrue(cycleBId in session.inventory.value.loaded)
                assertFalse("~Private folder should not be hydrated", tildeFolderId in session.inventory.value.loaded)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `InventoryRlvaGuard canCreateFolder canCopyItem and canCreateLink enforce locks boundary and no-op rules`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val parentFolderId = UUID(0, 3)
        val lockedFolderId = UUID(0, 4)
        val unlockedRlvFolderId = UUID(0, 5)
        val outsideFolderId = UUID(0, 6)
        val otherOutsideFolderId = UUID(0, 7)

        val lockedItemId = UUID(1, 1)
        val unlockedRlvItemId = UUID(1, 2)
        val outsideItemId = UUID(1, 3)
        val unloadedItemId = UUID(1, 99)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                parentFolderId to InventoryFolder(parentFolderId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                lockedFolderId to InventoryFolder(lockedFolderId, parentFolderId, "LockedSet", typeDefault = -1, version = 1),
                unlockedRlvFolderId to InventoryFolder(unlockedRlvFolderId, rlvRootId, "FreeSet", typeDefault = -1, version = 1),
                outsideFolderId to InventoryFolder(outsideFolderId, rootId, "Objects", typeDefault = 6, version = 1),
                otherOutsideFolderId to InventoryFolder(otherOutsideFolderId, rootId, "Clothing", typeDefault = 5, version = 1),
            ),
            items = mapOf(
                lockedFolderId to listOf(
                    InventoryItem(lockedItemId, lockedFolderId, "Locked Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 1)),
                ),
                unlockedRlvFolderId to listOf(
                    InventoryItem(unlockedRlvItemId, unlockedRlvFolderId, "Free Hat", assetType = 6, invType = 6, description = "", assetId = UUID(2, 2)),
                ),
                outsideFolderId to listOf(
                    InventoryItem(outsideItemId, outsideFolderId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID(2, 3)),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, parentFolderId, lockedFolderId, unlockedRlvFolderId, outsideFolderId, otherOutsideFolderId),
        )

        val invWithoutRlv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                outsideFolderId to InventoryFolder(outsideFolderId, rootId, "Objects", typeDefault = 6, version = 1),
                otherOutsideFolderId to InventoryFolder(otherOutsideFolderId, rootId, "Clothing", typeDefault = 5, version = 1),
            ),
            items = mapOf(
                outsideFolderId to listOf(
                    InventoryItem(outsideItemId, outsideFolderId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID(2, 3)),
                ),
            ),
            loaded = setOf(rootId, outsideFolderId, otherOutsideFolderId),
        )

        val rlva = RlvaEngine(enabled = false)
        val guard = InventoryRlvaGuard(rlva)
        val controllerId = UUID.randomUUID()

        // 1. Disabled RLVa: strict no-op for all three new guard methods
        assertTrue(guard.canCreateFolder(inv, lockedFolderId).isAllowed)
        assertTrue(guard.canCopyItem(inv, outsideItemId, targetFolderId = lockedFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, outsideItemId, targetFolderId = lockedFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, unloadedItemId, source = null, targetFolderId = unlockedRlvFolderId).isAllowed)

        // 2. Enabled RLVa with no #RLV root folder: strict no-op
        rlva.enabled = true
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/LockedSet=n,unsharedwear=n")
        assertTrue(guard.canCreateFolder(invWithoutRlv, outsideFolderId).isAllowed)
        assertTrue(guard.canCopyItem(invWithoutRlv, outsideItemId, targetFolderId = otherOutsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(invWithoutRlv, outsideItemId, targetFolderId = otherOutsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(invWithoutRlv, unloadedItemId, source = null, targetFolderId = otherOutsideFolderId).isAllowed)

        // 3. canCreateFolder blocks locked #RLV parent (and includes locked path), allows unlocked #RLV and outside
        val createLocked = guard.canCreateFolder(inv, lockedFolderId)
        assertFalse(createLocked.isAllowed)
        assertTrue((createLocked as InventoryRlvaGuard.Decision.Blocked).reason.contains("#RLV/Outfits/LockedSet"))
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, createLocked.typedReason)
        assertTrue(guard.canCreateFolder(inv, unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canCreateFolder(inv, outsideFolderId).isAllowed)

        // 4. canCopyItem blocks locked #RLV destination and cross-#RLV boundary under @unsharedwear=n
        val copyToLocked = guard.canCopyItem(inv, unlockedRlvItemId, targetFolderId = lockedFolderId)
        assertFalse(copyToLocked.isAllowed)
        assertTrue((copyToLocked as InventoryRlvaGuard.Decision.Blocked).reason.contains("#RLV/Outfits/LockedSet"))
        assertFalse(guard.canCopyItem(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canCopyItem(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        // Same-side copies remain allowed when destination is unlocked
        assertTrue(guard.canCopyItem(inv, lockedItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canCopyItem(inv, outsideItemId, targetFolderId = otherOutsideFolderId).isAllowed)

        // 5. canCreateLink blocks locked #RLV destination, cross-#RLV boundary, and unloaded target into #RLV under @unsharedwear=n
        val linkToLocked = guard.canCreateLink(inv, unlockedRlvItemId, targetFolderId = lockedFolderId)
        assertFalse(linkToLocked.isAllowed)
        assertTrue((linkToLocked as InventoryRlvaGuard.Decision.Blocked).reason.contains("#RLV/Outfits/LockedSet"))
        assertFalse(guard.canCreateLink(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canCreateLink(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        assertFalse(guard.canCreateLink(inv, unloadedItemId, source = null, targetFolderId = unlockedRlvFolderId).isAllowed)
        // Unloaded target outside #RLV and same-side links into unlocked #RLV remain allowed
        assertTrue(guard.canCreateLink(inv, unloadedItemId, source = null, targetFolderId = outsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, lockedItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, outsideItemId, targetFolderId = otherOutsideFolderId).isAllowed)

        // 6. @unsharedunwear=n blocks cross-#RLV copies and loaded cross-#RLV links, while unloaded link into #RLV only fails closed under !canAttachUnshared()
        val _ = rlva.processCommand(controllerId, "Collar", "@unsharedwear=y,unsharedunwear=n")
        assertFalse(guard.canCopyItem(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canCopyItem(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        assertFalse(guard.canCreateLink(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertFalse(guard.canCreateLink(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, unloadedItemId, source = null, targetFolderId = unlockedRlvFolderId).isAllowed)

        // 7. Clearing unshared restrictions restores cross-boundary copy and link into unlocked #RLV
        val _ = rlva.processCommand(controllerId, "Collar", "@unsharedunwear=y")
        assertTrue(guard.canCopyItem(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canCopyItem(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, outsideItemId, targetFolderId = unlockedRlvFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, unlockedRlvItemId, targetFolderId = outsideFolderId).isAllowed)
        assertTrue(guard.canCreateLink(inv, unloadedItemId, source = null, targetFolderId = unlockedRlvFolderId).isAllowed)
        // Destination lock still enforced
        assertFalse(guard.canCreateFolder(inv, lockedFolderId).isAllowed)
        assertFalse(guard.canCopyItem(inv, outsideItemId, targetFolderId = lockedFolderId).isAllowed)
        assertFalse(guard.canCreateLink(inv, outsideItemId, targetFolderId = lockedFolderId).isAllowed)
    }

    @Test
    fun `session folder creation copy and link single and batch handlers enforce RLVa locks and boundary rules`() = runBlocking {
        val folderCalls = CopyOnWriteArrayList<Pair<UUID, String>>()
        val copyCalls = CopyOnWriteArrayList<Pair<UUID, UUID>>()
        val linkCalls = CopyOnWriteArrayList<Pair<UUID, UUID>>()
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
                folderCalls += parentId to name
            }
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun copyItem(itemId: UUID, targetFolderId: UUID, newName: String, oldAgentId: UUID?): String {
                copyCalls += itemId to targetFolderId
                return UUID.randomUUID().toString()
            }
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String {
                linkCalls += targetId to folderId
                return UUID.randomUUID().toString()
            }
        }

        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-copy-link-folder-guard-test"),
                )
                session.connect(login)
                val repo = InventoryRepository(
                    aisClient = null,
                    udpDataSource = UdpInventoryDataSource(packetSender = udpSender),
                )
                ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }.set(session, repo)
                ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }.set(session, null)
                session.setRlvaEnabled(true)

                val rootId = session.inventory.value.rootId!!
                val rlvRootId = UUID.randomUUID()
                val parentId = UUID.randomUUID()
                val lockedId = UUID.randomUUID()
                val freeId = UUID.randomUUID()
                val outsideId = UUID.randomUUID()
                val lockedItemId = UUID.randomUUID()
                val freeItemId = UUID.randomUUID()
                val outsideItemId = UUID.randomUUID()
                val unloadedTargetId = UUID.randomUUID()

                session.updateInventoryState { st, _ ->
                    st.copy(
                        folders = st.folders + mapOf(
                            rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                            parentId to InventoryFolder(parentId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                            lockedId to InventoryFolder(lockedId, parentId, "Locked", typeDefault = -1, version = 1),
                            freeId to InventoryFolder(freeId, rlvRootId, "Free", typeDefault = -1, version = 1),
                            outsideId to InventoryFolder(outsideId, rootId, "Scratch", typeDefault = -1, version = 1),
                        ),
                        items = st.items + mapOf(
                            lockedId to listOf(
                                InventoryItem(lockedItemId, lockedId, "Locked Cuff", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                            freeId to listOf(
                                InventoryItem(freeItemId, freeId, "Free Hat", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                            outsideId to listOf(
                                InventoryItem(outsideItemId, outsideId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                            ),
                        ),
                        loaded = st.loaded + setOf(rootId, rlvRootId, parentId, lockedId, freeId, outsideId),
                    )
                }

                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@detach:Outfits/Locked=n,unsharedwear=n")

                // 1. Folder creation blocked on locked #RLV parent in both async and fire-and-forget handlers
                assertGuardBlocked { val _ = session.createInventoryFolderAsync(lockedId, "BlockedSub") }
                assertGuardBlocked { val _ = session.createInventoryFolder(lockedId, "BlockedSubSync") }

                // 2. Single copy blocked on locked destination and cross-#RLV boundary
                assertGuardBlocked { val _ = session.copyInventoryItemAsync(freeItemId, lockedId) }
                assertGuardBlocked { val _ = session.copyInventoryItemAsync(outsideItemId, freeId) }
                assertGuardBlocked { val _ = session.copyInventoryItemAsync(freeItemId, outsideId) }

                // Fire-and-forget copyInventoryItem suppresses duplicate InventoryMutationFailed notice
                val rlvaNoticesBefore = notices.value.filterIsInstance<ViewerNotice.Error>()
                    .count { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted }
                session.copyInventoryItem(outsideItemId, freeId)
                val gotCopyNotice = awaitUntil(timeoutMs = 2_000L) {
                    notices.value.filterIsInstance<ViewerNotice.Error>()
                        .count { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted } > rlvaNoticesBefore
                }
                assertTrue("Expected RlvaInventoryRestricted notice from copyInventoryItem", gotCopyNotice)
                assertTrue(
                    "copyInventoryItem must not emit duplicate generic InventoryMutationFailed notice",
                    notices.value.filterIsInstance<ViewerNotice.Error>().none { it.typedReason is SessionNoticeReason.InventoryMutationFailed },
                )

                // 3. Single link creation blocked on locked destination, cross-#RLV boundary, and unloaded target into #RLV
                assertGuardBlocked { val _ = session.createInventoryLinkAsync(freeItemId, lockedId) }
                assertGuardBlocked { val _ = session.createInventoryLinkAsync(outsideItemId, freeId) }
                assertGuardBlocked {
                    val _ = session.createInventoryLinkWithMetadataAsync(
                        targetId = unloadedTargetId,
                        targetFolderId = freeId,
                        invType = 6,
                        name = "Unloaded Wearable",
                    )
                }

                // 4. Batch copy & batch link fail fast when destination is locked
                assertGuardBlocked {
                    val _ = session.copyInventoryItemsBatchAsync(
                        requests = listOf(InventoryCopyBatchRequest(freeItemId)),
                        targetFolderId = lockedId,
                    )
                }
                assertGuardBlocked {
                    val _ = session.createInventoryLinksBatchAsync(
                        requests = listOf(InventoryLinkBatchRequest(targetId = freeItemId, invType = 6, name = "Free Hat")),
                        targetFolderId = lockedId,
                    )
                }

                assertTrue("Expected zero folder creation calls for blocked checks", folderCalls.isEmpty())
                assertTrue("Expected zero copy calls for blocked checks", copyCalls.isEmpty())
                assertTrue("Expected zero link calls for blocked checks", linkCalls.isEmpty())

                // 5. Batch copy into unlocked #RLV rejects only cross-boundary item and completes allowed #RLV item
                val mixedCopy = session.copyInventoryItemsBatchAsync(
                    requests = listOf(
                        InventoryCopyBatchRequest(outsideItemId),
                        InventoryCopyBatchRequest(lockedItemId),
                    ),
                    targetFolderId = freeId,
                )
                assertEquals(1, mixedCopy.failedCount)
                assertEquals(1, mixedCopy.succeededCount)
                assertTrue(mixedCopy.outcomes[0].error is InventoryGuardException)
                assertEquals(
                    SessionNoticeReason.RlvaInventoryRestricted,
                    (mixedCopy.outcomes[0].error as InventoryGuardException).noticeReason,
                )
                assertNotNull(mixedCopy.outcomes[1].copiedItemId)
                assertEquals(listOf(lockedItemId to freeId), copyCalls.toList())

                // 6. Batch link into unlocked #RLV rejects unshared and unloaded items while completing allowed #RLV item
                val mixedLinks = session.createInventoryLinksBatchAsync(
                    requests = listOf(
                        InventoryLinkBatchRequest(targetId = outsideItemId, invType = 6, name = "Plain Ring"),
                        InventoryLinkBatchRequest(targetId = unloadedTargetId, invType = 6, name = "Unloaded Wearable"),
                        InventoryLinkBatchRequest(targetId = lockedItemId, invType = 6, name = "Locked Cuff"),
                    ),
                    targetFolderId = freeId,
                )
                assertEquals(2, mixedLinks.failedCount)
                assertEquals(1, mixedLinks.succeededCount)
                assertTrue(mixedLinks.outcomes[0].error is InventoryGuardException)
                assertTrue(mixedLinks.outcomes[1].error is InventoryGuardException)
                assertNotNull(mixedLinks.outcomes[2].linkId)
                assertEquals(listOf(lockedItemId to freeId), linkCalls.toList())

                // 7. Disabling RLVa allows folder creation, copy, and link into the previously locked folder
                session.setRlvaEnabled(false)
                val createdFolderId = session.createInventoryFolderAsync(lockedId, "AllowedWhenDisabled")
                assertNotNull(session.inventory.value.folders[createdFolderId])
                val copiedId = session.copyInventoryItemAsync(outsideItemId, lockedId)
                assertNotNull(session.inventory.value.findItem(copiedId))
                val linkedId = session.createInventoryLinkAsync(outsideItemId, lockedId)
                assertNotNull(session.inventory.value.findItem(linkedId))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private suspend fun assertGuardBlocked(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected InventoryGuardException with RlvaInventoryRestricted")
        } catch (e: InventoryGuardException) {
            assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            kotlinx.coroutines.delay(25L)
        }
        return predicate()
    }
}
