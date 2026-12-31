package app.linkpoint.viewer.data

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class InventoryHygieneScannerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val libraryRootId = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val clothingId = UUID.fromString("00000000-0000-0000-0000-000000000010")
    private val objectsId = UUID.fromString("00000000-0000-0000-0000-000000000011")
    private val receivedId = UUID.fromString("00000000-0000-0000-0000-000000000012")
    private val myOutfitsId = UUID.fromString("00000000-0000-0000-0000-000000000013")
    private val cofId = UUID.fromString("00000000-0000-0000-0000-000000000014")
    private val trashId = UUID.fromString("00000000-0000-0000-0000-000000000015")
    private val lostAndFoundId = UUID.fromString("00000000-0000-0000-0000-000000000016")

    private fun baseFolders(): LinkedHashMap<UUID, InventoryFolder> = linkedMapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
        libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
        clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
        objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
        receivedId to InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 52, version = 1),
        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", typeDefault = 48, version = 1),
        cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
        trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
        lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", typeDefault = 16, version = 1),
    )

    private fun item(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        assetType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        canCopy: Boolean = true,
        description: String = "",
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = description,
        assetId = assetId,
        ownerMask = if (canCopy) InventoryItem.PERM_ALL else (InventoryItem.PERM_ALL and InventoryItem.PERM_COPY.inv()),
    )

    @Test
    fun duplicateGroupingPrefersHighestLinkedCopyAndExcludesLibraryTrashCofAndInvalidAssets() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        val outfitAId = UUID.randomUUID()
        val outfitBId = UUID.randomUUID()
        val libSubId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        folders[outfitAId] = InventoryFolder(outfitAId, myOutfitsId, "Cyber Look", typeDefault = 47, version = 1)
        folders[outfitBId] = InventoryFolder(outfitBId, myOutfitsId, "Club Look", typeDefault = 47, version = 1)
        folders[libSubId] = InventoryFolder(libSubId, libraryRootId, "Starter", typeDefault = -1, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepCopy = item(parentId = jacketsId, name = "Cyber Jacket", assetId = sharedAsset)
        val surplusCopy1 = item(parentId = receivedId, name = "Cyber Jacket", assetId = sharedAsset)
        val surplusCopy2 = item(parentId = objectsId, name = "Cyber Jacket Backup", assetId = sharedAsset)
        val trashCopy = item(parentId = trashId, name = "Cyber Jacket Trashed", assetId = sharedAsset)
        val libCopy = item(parentId = libSubId, name = "Cyber Jacket Lib", assetId = sharedAsset)
        val cofCopy = item(parentId = cofId, name = "Cyber Jacket COF", assetId = sharedAsset)

        val linkA = item(parentId = outfitAId, name = "Cyber Jacket", assetType = InventoryLinkScanner.ASSET_LINK, assetId = keepCopy.id)
        val linkB = item(parentId = outfitBId, name = "Cyber Jacket", assetType = InventoryLinkScanner.ASSET_LINK, assetId = keepCopy.id)

        // Null and zero assetId items must never be grouped as duplicates.
        val nullAsset1 = item(parentId = objectsId, name = "Empty Notecard A", assetId = null)
        val nullAsset2 = item(parentId = objectsId, name = "Empty Notecard B", assetId = null)
        val zeroAsset1 = item(parentId = objectsId, name = "Zero A", assetId = UUID(0L, 0L))
        val zeroAsset2 = item(parentId = objectsId, name = "Zero B", assetId = UUID(0L, 0L))

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepCopy),
                receivedId to listOf(surplusCopy1),
                objectsId to listOf(surplusCopy2, nullAsset1, nullAsset2, zeroAsset1, zeroAsset2),
                trashId to listOf(trashCopy),
                libSubId to listOf(libCopy),
                cofId to listOf(cofCopy),
                outfitAId to listOf(linkA),
                outfitBId to listOf(linkB),
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)

        assertEquals(1, report.duplicateGroups.size)
        val group = report.duplicateGroups.single()
        assertEquals(sharedAsset, group.assetId)
        assertEquals(3, group.copies.size)
        assertEquals(keepCopy.id, group.recommendedKeepItemId)
        assertEquals(setOf(surplusCopy1.id, surplusCopy2.id), group.defaultSurplusItemIds.toSet())

        val keepEntry = group.copies.first { it.item.id == keepCopy.id }
        assertTrue(keepEntry.isRecommendedKeep)
        assertFalse(keepEntry.isAutoSelectedForTrash)
        assertEquals(2, keepEntry.reverseLinkCount)
        assertEquals(2, keepEntry.outfitLinkCount)
    }

    @Test
    fun duplicateGuardsLockNoCopyWornAndUserProtectedFolderItems() {
        val folders = baseFolders()
        val protectedUserFolderId = UUID.randomUUID()
        folders[protectedUserFolderId] = InventoryFolder(protectedUserFolderId, clothingId, "Vault", typeDefault = -1, version = 1)

        val assetId = UUID.randomUUID()
        val noCopyItem = item(parentId = clothingId, name = "Rare Hair", assetId = assetId, canCopy = false)
        val wornItem = item(parentId = objectsId, name = "Rare Hair Worn", assetId = assetId, canCopy = true)
        val protectedFolderItem = item(parentId = protectedUserFolderId, name = "Rare Hair Vault", assetId = assetId, canCopy = true)
        val surplusCopyable = item(parentId = receivedId, name = "Rare Hair Extra", assetId = assetId, canCopy = true)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(noCopyItem),
                objectsId to listOf(wornItem),
                protectedUserFolderId to listOf(protectedFolderItem),
                receivedId to listOf(surplusCopyable),
            ),
            loaded = folders.keys.toSet(),
            userProtectedFolderIds = setOf(protectedUserFolderId),
        )

        val report = InventoryHygieneScanner.scan(
            state = state,
            isCrawlComplete = true,
            activeWornItemIds = setOf(wornItem.id),
        )

        val group = report.duplicateGroups.single()
        // Worn copy is prioritized as Keep.
        assertEquals(wornItem.id, group.recommendedKeepItemId)
        // Only the copyable, unworn, unprotected surplus copy is auto-selected.
        assertEquals(listOf(surplusCopyable.id), group.defaultSurplusItemIds)

        val byId = group.copies.associateBy { it.item.id }
        assertTrue(byId.getValue(noCopyItem.id).isLockedFromTrash)
        assertFalse(byId.getValue(noCopyItem.id).isAutoSelectedForTrash)
        assertTrue(byId.getValue(wornItem.id).isLockedFromTrash)
        assertTrue(byId.getValue(protectedFolderItem.id).isLockedFromTrash)
        assertFalse(byId.getValue(surplusCopyable.id).isLockedFromTrash)
        assertTrue(byId.getValue(surplusCopyable.id).isAutoSelectedForTrash)
    }

    @Test
    fun emptyFolderSweeperFindsNestedEmptyUserFoldersAndSkipsProtectedAndUnloaded() {
        val folders = baseFolders()
        val parentEmptyId = UUID.randomUUID()
        val childEmptyId = UUID.randomUUID()
        val leafEmptyId = UUID.randomUUID()
        val userProtectedEmptyId = UUID.randomUUID()
        val parentWithProtectedEmptyId = UUID.randomUUID()
        val nonEmptyFolderId = UUID.randomUUID()
        val trashSubEmptyId = UUID.randomUUID()
        val libSubEmptyId = UUID.randomUUID()

        folders[parentEmptyId] = InventoryFolder(parentEmptyId, objectsId, "Old Project", typeDefault = -1, version = 1)
        folders[childEmptyId] = InventoryFolder(childEmptyId, parentEmptyId, "Nested Empty", typeDefault = -1, version = 1)
        folders[leafEmptyId] = InventoryFolder(leafEmptyId, clothingId, "Empty Leaf", typeDefault = -1, version = 1)
        folders[parentWithProtectedEmptyId] = InventoryFolder(parentWithProtectedEmptyId, objectsId, "Keep Wrapper", typeDefault = -1, version = 1)
        folders[userProtectedEmptyId] = InventoryFolder(userProtectedEmptyId, parentWithProtectedEmptyId, "Protected Empty", typeDefault = -1, version = 1)
        folders[nonEmptyFolderId] = InventoryFolder(nonEmptyFolderId, objectsId, "Has Item", typeDefault = -1, version = 1)
        folders[trashSubEmptyId] = InventoryFolder(trashSubEmptyId, trashId, "Trashed Empty", typeDefault = -1, version = 1)
        folders[libSubEmptyId] = InventoryFolder(libSubEmptyId, libraryRootId, "Lib Empty", typeDefault = -1, version = 1)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                nonEmptyFolderId to listOf(item(parentId = nonEmptyFolderId, name = "Chair")),
            ),
            loaded = folders.keys.toSet(),
            userProtectedFolderIds = setOf(userProtectedEmptyId),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
        val emptyIds = report.emptyFolders.map { it.folder.id }.toSet()

        assertEquals(setOf(parentEmptyId, childEmptyId, leafEmptyId), emptyIds)
        assertFalse(userProtectedEmptyId in emptyIds)
        assertFalse(parentWithProtectedEmptyId in emptyIds)
        assertFalse(clothingId in emptyIds)
        assertFalse(trashSubEmptyId in emptyIds)
        assertFalse(libSubEmptyId in emptyIds)

        val parentEntry = report.emptyFolders.first { it.folder.id == parentEmptyId }
        val childEntry = report.emptyFolders.first { it.folder.id == childEmptyId }
        assertFalse(parentEntry.isNestedUnderEmptyParent)
        assertEquals(1, parentEntry.nestedEmptyChildCount)
        assertTrue(childEntry.isNestedUnderEmptyParent)

        // Deduplicating roots yields only parentEmptyId and leafEmptyId.
        val roots = InventoryHygieneScanner.deduplicateFolderRoots(state, emptyIds)
        assertEquals(setOf(parentEmptyId, leafEmptyId), roots.toSet())
    }

    @Test
    fun incompleteCrawlSuppressesEmptyFolderSweepsAndTargetMissingBrokenLinks() {
        val folders = baseFolders()
        val unloadedEmptyId = UUID.randomUUID()
        val loadedEmptyId = UUID.randomUUID()
        folders[unloadedEmptyId] = InventoryFolder(unloadedEmptyId, objectsId, "Unloaded", typeDefault = -1, version = 1)
        folders[loadedEmptyId] = InventoryFolder(loadedEmptyId, objectsId, "Loaded Empty", typeDefault = -1, version = 1)

        val danglingLink = item(
            parentId = myOutfitsId,
            name = "Missing Target Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val nullLink = item(
            parentId = myOutfitsId,
            name = "Null Target Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = null,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(myOutfitsId to listOf(danglingLink, nullLink)),
            loaded = folders.keys - unloadedEmptyId,
        )

        val incompleteReport = InventoryHygieneScanner.scan(state = state, isCrawlComplete = false)
        assertFalse(incompleteReport.isCrawlComplete)
        assertTrue(incompleteReport.emptyFolders.isEmpty())
        assertEquals(1, incompleteReport.brokenLinks.size)
        assertEquals(BrokenLinkReason.NULL_OR_ZERO_TARGET, incompleteReport.brokenLinks.single().reason)
        assertTrue(incompleteReport.loadedPersonalFolderCount < incompleteReport.totalPersonalFolderCount)

        val completeState = state.copy(loaded = folders.keys.toSet())
        val completeReport = InventoryHygieneScanner.scan(state = completeState, isCrawlComplete = true)
        assertTrue(completeReport.isCrawlComplete)
        assertEquals(setOf(unloadedEmptyId, loadedEmptyId), completeReport.emptyFolders.map { it.folder.id }.toSet())
        assertEquals(2, completeReport.brokenLinks.size)
    }

    @Test
    fun folderBloatRanksPersonalFoldersByRecursiveDescendantItemCount() {
        val folders = baseFolders()
        val bigParentId = UUID.randomUUID()
        val bigChildId = UUID.randomUUID()
        val smallFolderId = UUID.randomUUID()
        folders[bigParentId] = InventoryFolder(bigParentId, objectsId, "Mega Pack", typeDefault = -1, version = 1)
        folders[bigChildId] = InventoryFolder(bigChildId, bigParentId, "Textures", typeDefault = -1, version = 1)
        folders[smallFolderId] = InventoryFolder(smallFolderId, clothingId, "Small", typeDefault = -1, version = 1)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                bigParentId to listOf(item(parentId = bigParentId, name = "A")),
                bigChildId to listOf(
                    item(parentId = bigChildId, name = "B1"),
                    item(parentId = bigChildId, name = "B2"),
                    item(parentId = bigChildId, name = "B3"),
                ),
                smallFolderId to listOf(item(parentId = smallFolderId, name = "S1")),
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
        // Top ranked is Objects (4 items across 2 subfolders), then Mega Pack (4 items across 1 subfolder), then Textures (3), then Clothing/Small (1).
        val topTwoIds = report.bloatFolders.take(2).map { it.folder.id }
        assertEquals(listOf(objectsId, bigParentId), topTwoIds)
        val mega = report.bloatFolders.first { it.folder.id == bigParentId }
        assertEquals(1, mega.directItemCount)
        assertEquals(4, mega.totalDescendantItemCount)
        assertEquals(1, mega.totalDescendantFolderCount)
    }

    @Test
    fun demoDetectionCollectsDemoFoldersAndStandaloneDemoItemsWithWornLock() {
        val folders = baseFolders()
        val demoFolderId = UUID.randomUUID()
        folders[demoFolderId] = InventoryFolder(demoFolderId, clothingId, "Summer Dress (DEMO)", typeDefault = -1, version = 1)

        val childInsideDemo = item(parentId = demoFolderId, name = "Dress Mesh DEMO")
        val standaloneDemo = item(parentId = receivedId, name = "Sneakers [Try Me]")
        val wornDemo = item(parentId = objectsId, name = "HUD DEMO")
        val nonDemo = item(parentId = objectsId, name = "Demon Wings")

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                demoFolderId to listOf(childInsideDemo),
                receivedId to listOf(standaloneDemo),
                objectsId to listOf(wornDemo, nonDemo),
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(
            state = state,
            isCrawlComplete = true,
            activeWornItemIds = setOf(wornDemo.id),
        )

        val demoIds = report.demoEntries.map { it.id }.toSet()
        // Child inside demo folder is covered by demoFolderId; "Demon Wings" is not a demo.
        assertEquals(setOf(demoFolderId, standaloneDemo.id, wornDemo.id), demoIds)
        val wornEntry = report.demoEntries.first { it.id == wornDemo.id }
        assertTrue(wornEntry.isWornOrHasWornDescendant)
        assertTrue(wornEntry.isLockedFromTrash)
    }

    @Test
    fun duplicateCopiesRetainBulkMutableDirectAndChainedLinksWhileExcludingProtectedAndFolderLinks() {
        val folders = baseFolders()
        val outfitId = UUID.randomUUID()
        val libSubId = UUID.randomUUID()
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Everyday", typeDefault = 47, version = 1)
        folders[libSubId] = InventoryFolder(libSubId, libraryRootId, "Starter", typeDefault = -1, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepCopy = item(parentId = clothingId, name = "Neon Boots", assetId = sharedAsset)
        val surplusCopy = item(parentId = receivedId, name = "Neon Boots Copy", assetId = sharedAsset)

        // Links pointing to keepCopy live in COF and Library: they must still increment reverseLinkCount
        // for Keep ranking while remaining excluded from retargetableLinks.
        val keepCofLink1 = item(
            parentId = cofId,
            name = "Neon Boots COF 1",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepCopy.id,
        )
        val keepCofLink2 = item(
            parentId = cofId,
            name = "Neon Boots COF 2",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepCopy.id,
        )
        val keepLibLink1 = item(
            parentId = libSubId,
            name = "Neon Boots Lib 1",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepCopy.id,
        )
        val keepLibLink2 = item(
            parentId = libSubId,
            name = "Neon Boots Lib 2",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepCopy.id,
        )
        val keepLibLink3 = item(
            parentId = libSubId,
            name = "Neon Boots Lib 3",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepCopy.id,
        )

        // Links pointing to surplusCopy: direct personal link + chained personal link (retargetable),
        // plus COF, Library, Trash, and ASSET_LINK_FOLDER links (all excluded from retargetableLinks).
        val directPersonalLink = item(
            parentId = outfitId,
            name = "Neon Boots Direct",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopy.id,
        )
        val chainedPersonalLink = item(
            parentId = objectsId,
            name = "Neon Boots Chained",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = directPersonalLink.id,
        )
        val surplusCofLink = item(
            parentId = cofId,
            name = "Neon Boots Surplus COF",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopy.id,
        )
        val surplusLibLink = item(
            parentId = libSubId,
            name = "Neon Boots Surplus Lib",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopy.id,
        )
        val surplusTrashLink = item(
            parentId = trashId,
            name = "Neon Boots Surplus Trash",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopy.id,
        )
        val surplusFolderLink = item(
            parentId = outfitId,
            name = "Neon Boots Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
            assetId = surplusCopy.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(keepCopy),
                receivedId to listOf(surplusCopy),
                outfitId to listOf(directPersonalLink, surplusFolderLink),
                objectsId to listOf(chainedPersonalLink),
                cofId to listOf(keepCofLink1, keepCofLink2, surplusCofLink),
                libSubId to listOf(keepLibLink1, keepLibLink2, keepLibLink3, surplusLibLink),
                trashId to listOf(surplusTrashLink),
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
        val group = report.duplicateGroups.single()

        // keepCopy has 5 reverse links (2 COF + 3 Library) vs surplusCopy's 4 (2 personal + 1 COF + 1 Library).
        assertEquals(keepCopy.id, group.recommendedKeepItemId)

        val keepEntry = group.copies.first { it.item.id == keepCopy.id }
        assertEquals(5, keepEntry.reverseLinkCount)
        assertTrue(keepEntry.retargetableLinks.isEmpty())

        val surplusEntry = group.copies.first { it.item.id == surplusCopy.id }
        assertEquals(4, surplusEntry.reverseLinkCount)
        assertEquals(
            setOf(directPersonalLink.id, chainedPersonalLink.id),
            surplusEntry.retargetableLinks.map { it.id }.toSet(),
        )
        assertEquals(2, surplusEntry.retargetableLinks.size)
    }

    @Test
    fun ancestorProtectionLocksNestedDemoFoldersAndExcludesNestedEmptyFolders() {
        val folders = baseFolders()
        val vaultId = UUID.randomUUID()
        val nestedEmptyId = UUID.randomUUID()
        val nestedDemoFolderId = UUID.randomUUID()
        val nestedSubId = UUID.randomUUID()
        val unprotectedEmptyId = UUID.randomUUID()
        val unprotectedDemoFolderId = UUID.randomUUID()

        folders[vaultId] = InventoryFolder(vaultId, clothingId, "Wardrobe Vault", typeDefault = -1, version = 1)
        folders[nestedEmptyId] = InventoryFolder(nestedEmptyId, vaultId, "Empty Inside Vault", typeDefault = -1, version = 1)
        folders[nestedDemoFolderId] = InventoryFolder(nestedDemoFolderId, vaultId, "Gown (DEMO)", typeDefault = -1, version = 1)
        folders[nestedSubId] = InventoryFolder(nestedSubId, vaultId, "Shoes", typeDefault = -1, version = 1)
        folders[unprotectedEmptyId] = InventoryFolder(unprotectedEmptyId, objectsId, "Empty Outside", typeDefault = -1, version = 1)
        folders[unprotectedDemoFolderId] = InventoryFolder(unprotectedDemoFolderId, objectsId, "Jacket (DEMO)", typeDefault = -1, version = 1)

        val nestedDemoItem = item(parentId = nestedSubId, name = "Heels DEMO")
        val unprotectedDemoItem = item(parentId = receivedId, name = "Hat DEMO")

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                nestedSubId to listOf(nestedDemoItem),
                receivedId to listOf(unprotectedDemoItem),
            ),
            loaded = folders.keys.toSet(),
            userProtectedFolderIds = setOf(vaultId),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)

        val emptyIds = report.emptyFolders.map { it.folder.id }.toSet()
        assertFalse(nestedEmptyId in emptyIds)
        assertTrue(unprotectedEmptyId in emptyIds)

        val demoById = report.demoEntries.associateBy { it.id }
        val nestedDemoFolderEntry = demoById.getValue(nestedDemoFolderId)
        assertTrue(nestedDemoFolderEntry.isFolder)
        assertTrue(nestedDemoFolderEntry.isProtected)
        assertTrue(nestedDemoFolderEntry.isLockedFromTrash)

        val nestedDemoItemEntry = demoById.getValue(nestedDemoItem.id)
        assertTrue(nestedDemoItemEntry.isProtected)
        assertTrue(nestedDemoItemEntry.isLockedFromTrash)

        val unprotectedDemoFolderEntry = demoById.getValue(unprotectedDemoFolderId)
        assertFalse(unprotectedDemoFolderEntry.isProtected)
        assertFalse(unprotectedDemoFolderEntry.isLockedFromTrash)

        val unprotectedDemoItemEntry = demoById.getValue(unprotectedDemoItem.id)
        assertFalse(unprotectedDemoItemEntry.isProtected)
        assertFalse(unprotectedDemoItemEntry.isLockedFromTrash)
    }

    @Test
    fun emptyFolderSortingUsesLocaleCollationForAccentedNames() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val folders = baseFolders()
            val zebraId = UUID.randomUUID()
            val birneId = UUID.randomUUID()
            val aepfelId = UUID.randomUUID()
            folders[zebraId] = InventoryFolder(zebraId, objectsId, "Zebra", typeDefault = -1, version = 1)
            folders[birneId] = InventoryFolder(birneId, objectsId, "Birne", typeDefault = -1, version = 1)
            folders[aepfelId] = InventoryFolder(aepfelId, objectsId, "Äpfel", typeDefault = -1, version = 1)

            val state = InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = folders,
                items = emptyMap(),
                loaded = folders.keys.toSet(),
            )
            val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
            val names = report.emptyFolders.map { it.folder.name }
            assertEquals(listOf("Äpfel", "Birne", "Zebra"), names)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun deviceTierLimitsScaleFromConstrainedToHighEnd() {
        val constrained = InventoryHygieneScanLimits.forDeviceTier(DeviceTier.CONSTRAINED)
        val standard = InventoryHygieneScanLimits.forDeviceTier(DeviceTier.STANDARD)
        val highEnd = InventoryHygieneScanLimits.forDeviceTier(DeviceTier.HIGH_END)

        assertTrue(constrained.duplicateGroupLimit < standard.duplicateGroupLimit)
        assertTrue(standard.duplicateGroupLimit < highEnd.duplicateGroupLimit)
        assertTrue(constrained.emptyFolderLimit < standard.emptyFolderLimit)
        assertTrue(standard.emptyFolderLimit < highEnd.emptyFolderLimit)
        assertTrue(constrained.bloatLimit < standard.bloatLimit)
        assertTrue(standard.bloatLimit < highEnd.bloatLimit)
        assertTrue(constrained.brokenLinkLimit < standard.brokenLinkLimit)
        assertTrue(standard.brokenLinkLimit < highEnd.brokenLinkLimit)
        assertTrue(constrained.demoLimit < standard.demoLimit)
        assertTrue(standard.demoLimit < highEnd.demoLimit)
    }

    @Test
    fun categoryLimitsCapResultListsWhilePreservingExactTotalCounts() {
        val folders = baseFolders()
        val itemsByFolder = LinkedHashMap<UUID, MutableList<InventoryItem>>()

        // 4 duplicate groups, each with 3 copies (2 surplus each -> 8 total surplus duplicates).
        repeat(4) { idx ->
            val sharedAsset = UUID.randomUUID()
            itemsByFolder.getOrPut(objectsId) { ArrayList() } += listOf(
                item(parentId = objectsId, name = "Dup $idx A", assetId = sharedAsset),
                item(parentId = objectsId, name = "Dup $idx B", assetId = sharedAsset),
                item(parentId = objectsId, name = "Dup $idx C", assetId = sharedAsset),
            )
        }

        // 5 empty folders under Objects.
        repeat(5) { idx ->
            val emptyId = UUID.randomUUID()
            folders[emptyId] = InventoryFolder(emptyId, objectsId, "Empty $idx", typeDefault = -1, version = 1)
        }

        // 4 populated folders under Clothing so bloatFolders has >= 5 entries (Objects + Clothing + 4 subfolders).
        repeat(4) { idx ->
            val populatedId = UUID.randomUUID()
            folders[populatedId] = InventoryFolder(populatedId, clothingId, "Populated $idx", typeDefault = -1, version = 1)
            itemsByFolder[populatedId] = mutableListOf(
                item(parentId = populatedId, name = "Item $idx"),
            )
        }

        // 4 broken links in My Outfits.
        repeat(4) { idx ->
            itemsByFolder.getOrPut(myOutfitsId) { ArrayList() } += item(
                parentId = myOutfitsId,
                name = "Broken $idx",
                assetType = InventoryLinkScanner.ASSET_LINK,
                assetId = UUID.randomUUID(),
            )
        }

        // 4 standalone demo items in Received Items.
        repeat(4) { idx ->
            itemsByFolder.getOrPut(receivedId) { ArrayList() } += item(
                parentId = receivedId,
                name = "Sneakers $idx DEMO",
            )
        }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = itemsByFolder,
            loaded = folders.keys.toSet(),
        )

        val limits = InventoryHygieneScanLimits(
            duplicateGroupLimit = 2,
            emptyFolderLimit = 3,
            bloatLimit = 2,
            brokenLinkLimit = 2,
            demoLimit = 2,
        )
        val report = InventoryHygieneScanner.scan(
            state = state,
            isCrawlComplete = true,
            limits = limits,
        )

        assertEquals(2, report.duplicateGroups.size)
        assertEquals(4, report.totalDuplicateGroupCount)
        assertEquals(8, report.totalDuplicateSurplusCount)
        assertTrue(report.hasMoreDuplicateGroups)

        assertEquals(3, report.emptyFolders.size)
        assertEquals(5, report.totalEmptyFolderCount)
        assertTrue(report.hasMoreEmptyFolders)

        assertEquals(2, report.bloatFolders.size)
        assertTrue(report.totalBloatFolderCount >= 6)
        assertTrue(report.hasMoreBloatFolders)

        assertEquals(2, report.brokenLinks.size)
        assertEquals(4, report.totalBrokenLinkCount)
        assertTrue(report.hasMoreBrokenLinks)

        assertEquals(2, report.demoEntries.size)
        assertEquals(4, report.totalDemoEntryCount)
        assertTrue(report.hasMoreDemoEntries)

        // Exact totalFindingsCount = 8 surplus duplicates + 5 empty folders + 4 broken links + 4 demos = 21.
        assertEquals(21, report.totalFindingsCount)
    }

    @Test
    fun cancellingCoroutineDuringScanThrowsCancellationExceptionPromptly() = runBlocking {
        val folders = baseFolders()
        val itemsByFolder = LinkedHashMap<UUID, List<InventoryItem>>()
        repeat(300) { idx ->
            val folderId = UUID.randomUUID()
            folders[folderId] = InventoryFolder(folderId, objectsId, "Batch $idx", typeDefault = -1, version = 1)
            itemsByFolder[folderId] = List(4) { itemIdx ->
                item(
                    parentId = folderId,
                    name = "Item $idx-$itemIdx",
                    assetType = InventoryLinkScanner.ASSET_LINK,
                    assetId = UUID.randomUUID(),
                )
            }
        }
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = itemsByFolder,
            loaded = folders.keys.toSet(),
        )

        var checkCount = 0
        var caughtCancellation = false
        val job = launch {
            try {
                val _ = InventoryHygieneScanner.scan(
                    state = state,
                    isCrawlComplete = true,
                    checkCancelled = {
                        checkCount++
                        if (checkCount >= 5) {
                            cancel("Superseded hygiene scan")
                        }
                        coroutineContext.ensureActive()
                    },
                )
                fail("Expected scan to throw CancellationException when coroutine is cancelled")
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }
        job.join()

        assertTrue("Expected CancellationException to be caught", caughtCancellation)
        assertEquals("Expected scan to abort on the 5th cancellation check", 5, checkCount)
    }

    @Test
    fun cancellationDuringBrokenLinkPhasePropagatesCancellationException() {
        val folders = baseFolders()
        val itemsByFolder = LinkedHashMap<UUID, List<InventoryItem>>()
        repeat(80) { idx ->
            val folderId = UUID.randomUUID()
            folders[folderId] = InventoryFolder(folderId, objectsId, "Links $idx", typeDefault = -1, version = 1)
            itemsByFolder[folderId] = listOf(
                item(
                    parentId = folderId,
                    name = "Broken Link $idx",
                    assetType = InventoryLinkScanner.ASSET_LINK,
                    assetId = UUID.randomUUID(),
                ),
            )
        }
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = itemsByFolder,
            loaded = folders.keys.toSet(),
        )

        // Let the scan pass the initial passes and cancel midway through InventoryLinkScanner.findBrokenLinks.
        var checks = 0
        val cancelAtCheck = 95
        try {
            val _ = InventoryHygieneScanner.scan(
                state = state,
                isCrawlComplete = true,
                checkCancelled = {
                    checks++
                    if (checks >= cancelAtCheck) {
                        throw CancellationException("Cancelled during broken link pass")
                    }
                },
            )
            fail("Expected CancellationException during broken link scan")
        } catch (_: CancellationException) {
            assertEquals(cancelAtCheck, checks)
        }
    }
}
