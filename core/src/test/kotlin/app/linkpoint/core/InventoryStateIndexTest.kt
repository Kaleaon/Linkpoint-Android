package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class InventoryStateIndexTest {

    @Test
    fun `copy invalidates lazy itemById, childrenByParent, and trashFolderId caches while preserving data class equality`() {
        val rootId = UUID(0, 1)
        val folderAId = UUID(0, 2)
        val folderBId = UUID(0, 3)
        val trashId = UUID(0, 4)
        val item1Id = UUID(1, 1)
        val item2Id = UUID(1, 2)

        val folderRoot = InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1)
        val folderA = InventoryFolder(folderAId, rootId, "zeta", typeDefault = -1, version = 1)
        val folderB = InventoryFolder(folderBId, rootId, "Alpha", typeDefault = -1, version = 1)
        val trashFolder = InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1)

        val item1 = InventoryItem(item1Id, folderAId, "Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = 4)
        val item2 = InventoryItem(item2Id, folderBId, "Jacket", assetType = 5, invType = 18, description = "", assetId = UUID(2, 2), flags = 8)

        val initial = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to folderRoot, folderAId to folderA),
            items = mapOf(folderAId to listOf(item1)),
            loaded = setOf(folderAId),
        )

        // Force initialization of all lazy indexes on `initial`.
        assertEquals(listOf(folderA), initial.children(rootId))
        assertEquals(item1, initial.findItem(item1Id))
        assertNull(initial.findItem(item2Id))
        assertNull(initial.trashFolderId())
        assertEquals(setOf(rootId, folderAId), initial.subtreeFolderIds(rootId))

        // Identical snapshot with untouched lazy indexes must still be equal with identical hashCode.
        val untouchedEqual = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to folderRoot, folderAId to folderA),
            items = mapOf(folderAId to listOf(item1)),
            loaded = setOf(folderAId),
        )
        assertEquals(initial, untouchedEqual)
        assertEquals(initial.hashCode(), untouchedEqual.hashCode())

        // Copy adding a folder, Trash folder, and new item must build fresh indexes.
        val updated = initial.copy(
            folders = initial.folders + (folderBId to folderB) + (trashId to trashFolder),
            items = initial.items + (folderBId to listOf(item2)),
            loaded = initial.loaded + folderBId,
        )

        // Case-insensitive alphabetical ordering: Alpha < Trash < zeta
        assertEquals(listOf(folderB, trashFolder, folderA), updated.children(rootId))
        assertEquals(item2, updated.findItem(item2Id))
        assertEquals(trashId, updated.trashFolderId())
        assertEquals(setOf(rootId, folderAId, folderBId, trashId), updated.subtreeFolderIds(rootId))

        // Original snapshot remains completely unchanged.
        assertEquals(listOf(folderA), initial.children(rootId))
        assertNull(initial.findItem(item2Id))
        assertNull(initial.trashFolderId())

        // Copy removing Trash and item1 must reflect removals.
        val pruned = updated.copy(
            folders = updated.folders - trashId - folderAId,
            items = updated.items - folderAId,
            loaded = updated.loaded - folderAId,
        )
        assertEquals(listOf(folderB), pruned.children(rootId))
        assertNull(pruned.findItem(item1Id))
        assertEquals(item2, pruned.findItem(item2Id))
        assertNull(pruned.trashFolderId())
        assertEquals(setOf(rootId, folderBId), pruned.subtreeFolderIds(rootId))
    }

    @Test
    fun `resolveItem, linkTargetId, effectiveAssetType, and resolveWearableType handle cycles, chains, and fallbacks`() {
        val folderId = UUID(0, 10)
        val selfLinkId = UUID(1, 10)
        val cycleAId = UUID(1, 11)
        val cycleBId = UUID(1, 12)
        val chain1Id = UUID(1, 13)
        val chain2Id = UUID(1, 14)
        val targetJacketId = UUID(1, 15)
        val unresolvedLinkId = UUID(1, 16)
        val missingTargetId = UUID(1, 99)

        val selfLink = InventoryItem(
            id = selfLinkId,
            parentId = folderId,
            name = "Self Link",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = selfLinkId,
            flags = WearableType.SHIRT.code,
        )
        val cycleA = InventoryItem(
            id = cycleAId,
            parentId = folderId,
            name = "Cycle A",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = cycleBId,
        )
        val cycleB = InventoryItem(
            id = cycleBId,
            parentId = folderId,
            name = "Cycle B",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = cycleAId,
        )
        val targetJacket = InventoryItem(
            id = targetJacketId,
            parentId = folderId,
            name = "Leather Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID(2, 15),
            flags = WearableType.JACKET.code,
        )
        val chain2 = InventoryItem(
            id = chain2Id,
            parentId = folderId,
            name = "Link 2",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = targetJacketId,
        )
        val chain1 = InventoryItem(
            id = chain1Id,
            parentId = folderId,
            name = "Link 1",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = chain2Id,
        )
        val unresolvedLink = InventoryItem(
            id = unresolvedLinkId,
            parentId = folderId,
            name = "Unresolved Skin Link",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = missingTargetId,
            flags = WearableType.SKIN.code,
        )

        val inv = InventoryState(
            rootId = folderId,
            folders = mapOf(folderId to InventoryFolder(folderId, UUID(0, 0), "Root", typeDefault = 8, version = 1)),
            items = mapOf(folderId to listOf(selfLink, cycleA, cycleB, targetJacket, chain2, chain1, unresolvedLink)),
            loaded = setOf(folderId),
        )

        // Self-cycle terminates cleanly and falls back to invType/flags.
        assertEquals(selfLink, inv.resolveItem(selfLink))
        assertEquals(selfLinkId, inv.linkTargetId(selfLink))
        assertEquals(5, inv.effectiveAssetType(selfLink))
        assertEquals(WearableType.SHIRT, inv.resolveWearableType(selfLink))

        // 2-node cycle terminates cleanly without infinite loop.
        assertEquals(cycleA, inv.resolveItem(cycleA))
        assertEquals(cycleAId, inv.linkTargetId(cycleA))
        assertEquals(6, inv.effectiveAssetType(cycleA))
        assertNull(inv.resolveWearableType(cycleA))

        // Multi-hop link chain resolves all the way to the real target item.
        assertEquals(targetJacket, inv.resolveItem(chain1))
        assertEquals(targetJacketId, inv.linkTargetId(chain1))
        assertEquals(5, inv.effectiveAssetType(chain1))
        assertEquals(WearableType.JACKET, inv.resolveWearableType(chain1))

        // Unresolved link target returns missingTargetId and falls back to body-part assetType (13) and SKIN wearable.
        assertEquals(unresolvedLink, inv.resolveItem(unresolvedLink))
        assertEquals(missingTargetId, inv.linkTargetId(unresolvedLink))
        assertEquals(13, inv.effectiveAssetType(unresolvedLink))
        assertEquals(WearableType.SKIN, inv.resolveWearableType(unresolvedLink))
    }

    @Test
    fun `landmark link resolves through landmark index without initializing itemById`() {
        val landmarksId = UUID(0, 3)
        val favoritesId = UUID(0, 23)
        val landmarkId = UUID(1, 3)
        val landmarkAssetId = UUID(2, 3)
        val landmark = InventoryItem(
            id = landmarkId,
            parentId = landmarksId,
            name = "Alpha Plaza",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = landmarkAssetId,
        )
        val favoriteLink = InventoryItem(
            id = UUID(1, 23),
            parentId = favoritesId,
            name = "Alpha Plaza",
            assetType = 24,
            invType = 3,
            description = "",
            assetId = landmarkId,
        )
        val inv = InventoryState(
            rootId = UUID(0, 1),
            folders = mapOf(
                landmarksId to InventoryFolder(landmarksId, UUID(0, 1), "Landmarks", typeDefault = 3, version = 1),
                favoritesId to InventoryFolder(favoritesId, UUID(0, 1), "Favorites", typeDefault = 23, version = 1),
            ),
            items = mapOf(landmarksId to listOf(landmark), favoritesId to listOf(favoriteLink)),
            loaded = setOf(landmarksId, favoritesId),
        )

        assertEquals(landmark, inv.resolveItem(favoriteLink))
        assertEquals(landmarkId, inv.linkTargetId(favoriteLink))
        assertFalse(
            "tracked landmark link resolution must not initialize itemById",
            inv.isItemByIdInitialized(),
        )
    }

    @Test
    fun `subtreeFolderIds handles cyclic parent pointers without looping`() {
        val a = UUID(0, 100)
        val b = UUID(0, 101)
        val c = UUID(0, 102)
        val inv = InventoryState(
            rootId = a,
            folders = mapOf(
                a to InventoryFolder(a, c, "A", typeDefault = -1, version = 1),
                b to InventoryFolder(b, a, "B", typeDefault = -1, version = 1),
                c to InventoryFolder(c, b, "C", typeDefault = -1, version = 1),
            ),
        )
        assertEquals(setOf(a, b, c), inv.subtreeFolderIds(a))
    }

    @Test
    fun `concurrent readers safely initialize lazy indexes on the same snapshot`() {
        val rootId = UUID(0, 1)
        val folders = LinkedHashMap<UUID, InventoryFolder>()
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        folders[rootId] = InventoryFolder(rootId, UUID(0, 0), "Root", typeDefault = 8, version = 1)
        val trashId = UUID(0, 2)
        folders[trashId] = InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1)
        val targetIds = ArrayList<UUID>()
        for (i in 0 until 200) {
            val fid = UUID(1, i.toLong())
            folders[fid] = InventoryFolder(fid, rootId, "Folder_${200 - i}", typeDefault = -1, version = 1)
            val iid = UUID(2, i.toLong())
            targetIds.add(iid)
            items[fid] = listOf(InventoryItem(iid, fid, "Item_$i", assetType = 5, invType = 18, description = "", assetId = UUID(3, i.toLong())))
        }

        val inv = InventoryState(rootId = rootId, folders = folders, items = items, loaded = folders.keys)
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val startGate = CountDownLatch(1)
        try {
            val tasks = (0 until threads).map { t ->
                pool.submit(
                    Callable {
                        startGate.await(5, TimeUnit.SECONDS)
                        assertEquals(trashId, inv.trashFolderId())
                        assertEquals(201, inv.children(rootId).size)
                        assertEquals(202, inv.subtreeFolderIds(rootId).size)
                        val found = inv.findItem(targetIds[t * 10])
                        assertNotNull(found)
                        found!!.id
                    },
                )
            }
            startGate.countDown()
            tasks.forEachIndexed { idx, future ->
                assertEquals(targetIds[idx * 10], future.get(10, TimeUnit.SECONDS))
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `large inventory queries avoid linear scans across 20000 items and 3000 folders`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val subtreeRootId = UUID(0, 3)
        val folders = LinkedHashMap<UUID, InventoryFolder>(3100)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(3100)

        folders[rootId] = InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1)
        folders[rlvRootId] = InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1)
        folders[subtreeRootId] = InventoryFolder(subtreeRootId, rootId, "PurgeTarget", typeDefault = -1, version = 1)

        // Build a 100-folder subtree under PurgeTarget.
        val subtreeFolderIds = ArrayList<UUID>(101)
        subtreeFolderIds.add(subtreeRootId)
        for (i in 0 until 100) {
            val parent = subtreeFolderIds[i / 4]
            val fid = UUID(10, i.toLong())
            folders[fid] = InventoryFolder(fid, parent, "Sub_$i", typeDefault = -1, version = 1)
            subtreeFolderIds.add(fid)
        }

        // Build 2,850 background folders with 20,000 real items.
        val realItemIds = ArrayList<UUID>(20_000)
        var itemSeq = 0L
        for (f in 0 until 2850) {
            val fid = UUID(20, f.toLong())
            folders[fid] = InventoryFolder(fid, rootId, "BgFolder_$f", typeDefault = -1, version = 1)
            val perFolder = if (f < 2849) 7 else (20_000 - itemSeq.toInt())
            val list = ArrayList<InventoryItem>(perFolder)
            for (k in 0 until perFolder) {
                val iid = UUID(30, itemSeq)
                realItemIds.add(iid)
                list.add(
                    InventoryItem(
                        id = iid,
                        parentId = fid,
                        name = "Wearable_$itemSeq",
                        assetType = 5,
                        invType = 18,
                        description = "",
                        assetId = UUID(31, itemSeq),
                        flags = WearableType.SHIRT.code,
                    ),
                )
                itemSeq++
            }
            items[fid] = list
        }

        // Build a #RLV tree with 10 child folders x 3 grandchildren, each holding 5 AT_LINK items to the tail of realItemIds.
        val linkItems = ArrayList<InventoryItem>(200)
        var linkSeq = 0L
        for (c in 0 until 10) {
            val childId = UUID(40, c.toLong())
            folders[childId] = InventoryFolder(childId, rlvRootId, "Outfit_$c", typeDefault = -1, version = 1)
            for (g in 0 until 3) {
                val grandId = UUID(41, (c * 10 + g).toLong())
                folders[grandId] = InventoryFolder(grandId, childId, "Layer_$g", typeDefault = -1, version = 1)
                val links = ArrayList<InventoryItem>(5)
                for (k in 0 until 5) {
                    val targetId = realItemIds[realItemIds.size - 1 - (linkSeq.toInt() % 500)]
                    val link = InventoryItem(
                        id = UUID(50, linkSeq),
                        parentId = grandId,
                        name = "Link_$linkSeq",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = targetId,
                        flags = WearableType.SHIRT.code,
                    )
                    links.add(link)
                    linkItems.add(link)
                    linkSeq++
                }
                items[grandId] = links
            }
        }

        val inv = InventoryState(rootId = rootId, folders = folders, items = items, loaded = folders.keys)
        val rlva = RlvaEngine()
        val wornIds = setOf(realItemIds.last())

        assertFalse("itemById index must stay lazy before link resolution", inv.isItemByIdInitialized())

        // Warm lazy indexes once.
        assertEquals(realItemIds.last(), inv.resolveItem(linkItems.first()).id)
        assertTrue("Resolving AT_LINK items must initialize the lazy itemById index", inv.isItemByIdInitialized())
        val expectedSubtree = inv.subtreeFolderIds(subtreeRootId)
        assertEquals(101, expectedSubtree.size)
        val reply = rlva.querySharedFolderReply(inv, "", includeWornState = true, wornItemIds = wornIds)
        assertTrue(reply.startsWith("|0"))

        // Verify repeated indexed operations remain consistent on the warmed snapshot.
        repeat(10) {
            val r = rlva.querySharedFolderReply(inv, "", includeWornState = true, wornItemIds = wornIds)
            assertEquals(reply, r)
        }
        repeat(100) { idx ->
            val link = linkItems[idx % linkItems.size]
            val resolved = inv.resolveItem(link)
            assertEquals(link.assetId, resolved.id)
            assertEquals(5, resolved.assetType)
        }
        repeat(10) {
            assertEquals(expectedSubtree, inv.subtreeFolderIds(subtreeRootId))
        }
        assertTrue(inv.isItemByIdInitialized())
    }

    @Test
    fun `destinationValidationError and eligibleMoveTargets reject Current Outfit, Trash, missing folders, and self subtrees`() {
        val rootId = UUID(0, 1)
        val userFolderId = UUID(0, 2)
        val userSubfolderId = UUID(0, 3)
        val trashId = UUID(0, 14)
        val trashSubfolderId = UUID(0, 114)
        val cofId = UUID(0, 46)
        val cofSubfolderId = UUID(0, 146)
        val missingFolderId = UUID(0, 999)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                userFolderId to InventoryFolder(userFolderId, rootId, "Projects", typeDefault = -1, version = 1),
                userSubfolderId to InventoryFolder(userSubfolderId, userFolderId, "Drafts", typeDefault = -1, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Old", typeDefault = -1, version = 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
                cofSubfolderId to InventoryFolder(cofSubfolderId, cofId, "Nested COF", typeDefault = -1, version = 1),
            ),
        )

        assertTrue(inv.isInCurrentOutfit(cofId))
        assertTrue(inv.isInCurrentOutfit(cofSubfolderId))
        assertFalse(inv.isInCurrentOutfit(rootId))
        assertFalse(inv.isInCurrentOutfit(userFolderId))
        assertFalse(inv.isInCurrentOutfit(missingFolderId))

        // Valid destinations pass
        assertNull(inv.destinationValidationError(rootId))
        assertTrue(inv.isValidDestinationFolder(userFolderId))
        assertTrue(inv.isValidDestinationFolder(userSubfolderId))

        // Unknown / missing folder ID is rejected
        assertNotNull(inv.destinationValidationError(missingFolderId))
        assertFalse(inv.isValidDestinationFolder(missingFolderId))

        // Current Outfit and its descendants are always rejected, even when allowTrash = true
        assertNotNull(inv.destinationValidationError(cofId))
        assertNotNull(inv.destinationValidationError(cofSubfolderId))
        assertFalse(inv.isValidDestinationFolder(cofId, allowTrash = true))
        assertFalse(inv.isValidDestinationFolder(cofSubfolderId, allowTrash = true))

        // Trash and its descendants are rejected by default, allowed only when allowTrash = true
        assertNotNull(inv.destinationValidationError(trashId))
        assertNotNull(inv.destinationValidationError(trashSubfolderId))
        assertTrue(inv.isValidDestinationFolder(trashId, allowTrash = true))
        assertTrue(inv.isValidDestinationFolder(trashSubfolderId, allowTrash = true))

        // Moving a folder into itself or its descendant is rejected
        assertNotNull(inv.destinationValidationError(userFolderId, movingFolderId = userFolderId))
        assertNotNull(inv.destinationValidationError(userSubfolderId, movingFolderId = userFolderId))
        assertTrue(inv.isValidDestinationFolder(rootId, movingFolderId = userFolderId))

        // eligibleMoveTargets excludes Current Outfit, Current Outfit subtree, Trash, Trash subtree, and movingFolderId subtree
        val targetsForItem = inv.eligibleMoveTargets().map { it.id }.toSet()
        assertEquals(setOf(rootId, userFolderId, userSubfolderId), targetsForItem)

        val targetsForProjects = inv.eligibleMoveTargets(movingFolderId = userFolderId).map { it.id }.toSet()
        assertEquals(setOf(rootId), targetsForProjects)
    }

    @Test
    fun `lostAndFoundFolderId resolves personal Lost And Found and excludes library folders`() {
        val rootId = UUID(0, 1)
        val libRootId = UUID(0, 2)
        val libLostAndFoundId = UUID(0, 3)
        val personalLostAndFoundId = UUID(0, 4)

        val libraryOnly = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", typeDefault = 8, version = 1),
                libLostAndFoundId to InventoryFolder(libLostAndFoundId, libRootId, "Lost And Found", typeDefault = 16, version = 1),
            ),
        )
        assertNull(libraryOnly.lostAndFoundFolderId())

        val withPersonal = libraryOnly.copy(
            folders = libraryOnly.folders + (
                personalLostAndFoundId to InventoryFolder(
                    personalLostAndFoundId,
                    rootId,
                    "Lost And Found",
                    typeDefault = 16,
                    version = 1,
                )
                ),
        )
        assertEquals(personalLostAndFoundId, withPersonal.lostAndFoundFolderId())
        assertNull(libraryOnly.lostAndFoundFolderId())

        val removed = withPersonal.copy(folders = withPersonal.folders - personalLostAndFoundId)
        assertNull(removed.lostAndFoundFolderId())
    }

    @Test
    fun `isItemOrTargetInTrash checks direct items, trash subfolders, resolved links, and pre-resolved targets`() {
        val rootId = UUID(0, 1)
        val clothingId = UUID(0, 2)
        val outfitId = UUID(0, 3)
        val trashId = UUID(0, 4)
        val trashSubfolderId = UUID(0, 5)

        val liveShirt = InventoryItem(UUID(1, 1), clothingId, "Live Shirt", 5, 18, "", UUID(2, 1), flags = WearableType.SHIRT.code)
        val trashedJacket = InventoryItem(UUID(1, 2), trashId, "Trashed Jacket", 5, 18, "", UUID(2, 2), flags = WearableType.JACKET.code)
        val nestedTrashedBoots = InventoryItem(UUID(1, 3), trashSubfolderId, "Nested Trashed Boots", 5, 18, "", UUID(2, 3), flags = WearableType.SHOES.code)
        val linkToLive = InventoryItem(UUID(1, 4), outfitId, "Link to Live", 24, 18, "", liveShirt.id, flags = WearableType.SHIRT.code)
        val linkToTrashed = InventoryItem(UUID(1, 5), outfitId, "Link to Trashed", 24, 18, "", trashedJacket.id, flags = WearableType.JACKET.code)
        val chainedLinkToNestedTrash = InventoryItem(UUID(1, 6), outfitId, "Chained Link", 24, 18, "", UUID(1, 7), flags = WearableType.SHOES.code)
        val intermediateLink = InventoryItem(UUID(1, 7), clothingId, "Intermediate Link", 24, 18, "", nestedTrashedBoots.id, flags = WearableType.SHOES.code)
        val trashedLinkToLive = InventoryItem(UUID(1, 8), trashId, "Trashed Link to Live", 24, 18, "", liveShirt.id, flags = WearableType.SHIRT.code)
        val brokenLink = InventoryItem(UUID(1, 9), outfitId, "Broken Link", 24, 18, "", UUID(9, 9), flags = WearableType.SHIRT.code)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
                outfitId to InventoryFolder(outfitId, rootId, "Night Out", typeDefault = 47, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Old Box", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                clothingId to listOf(liveShirt, intermediateLink),
                outfitId to listOf(linkToLive, linkToTrashed, chainedLinkToNestedTrash, brokenLink),
                trashId to listOf(trashedJacket, trashedLinkToLive),
                trashSubfolderId to listOf(nestedTrashedBoots),
            ),
            loaded = setOf(rootId, clothingId, outfitId, trashId, trashSubfolderId),
        )

        assertFalse(inv.isItemOrTargetInTrash(liveShirt))
        assertFalse(inv.isItemOrTargetInTrash(linkToLive))
        assertFalse(inv.isItemOrTargetInTrash(linkToLive, liveShirt))
        assertFalse(inv.isItemOrTargetInTrash(brokenLink))

        assertTrue(inv.isItemOrTargetInTrash(trashedJacket))
        assertTrue(inv.isItemOrTargetInTrash(nestedTrashedBoots))
        assertTrue(inv.isItemOrTargetInTrash(linkToTrashed))
        assertTrue(inv.isItemOrTargetInTrash(linkToTrashed, trashedJacket))
        assertTrue(inv.isItemOrTargetInTrash(chainedLinkToNestedTrash))
        assertTrue(inv.isItemOrTargetInTrash(trashedLinkToLive))
        assertTrue(inv.isItemOrTargetInTrash(trashedLinkToLive, liveShirt))

        // Without a Trash folder in InventoryState, fast path returns false for all items and links.
        val withoutTrash = inv.copy(folders = inv.folders - trashId - trashSubfolderId)
        assertFalse(withoutTrash.isItemOrTargetInTrash(trashedJacket))
        assertFalse(withoutTrash.isItemOrTargetInTrash(linkToTrashed))
    }

    @Test
    fun `trashDescendantCount counts non-system subfolders and items while excluding Trash root and system folders`() {
        val rootId = UUID(0, 1)
        val trashId = UUID(0, 14)
        val subFolderId = UUID(0, 15)
        val nestedSubFolderId = UUID(0, 16)
        val outfitSubFolderId = UUID(0, 17)
        val systemInTrashId = UUID(0, 18)
        val outsideFolderId = UUID(0, 19)

        val directItem = InventoryItem(UUID(1, 1), trashId, "Direct Trash Item", 6, 6, "", UUID(2, 1))
        val subItem = InventoryItem(UUID(1, 2), subFolderId, "Subfolder Trash Item", 6, 6, "", UUID(2, 2))
        val nestedItem = InventoryItem(UUID(1, 3), nestedSubFolderId, "Nested Trash Item", 6, 6, "", UUID(2, 3))
        val outsideItem = InventoryItem(UUID(1, 4), outsideFolderId, "Active Item", 6, 6, "", UUID(2, 4))

        // No Trash folder at all -> 0.
        val noTrash = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                outsideFolderId to InventoryFolder(outsideFolderId, rootId, "Objects", typeDefault = 6, version = 1),
            ),
            items = mapOf(outsideFolderId to listOf(outsideItem)),
            loaded = setOf(rootId, outsideFolderId),
        )
        assertEquals(0, noTrash.trashDescendantCount())

        // Empty Trash folder -> Trash root itself is excluded, count is 0.
        val emptyTrash = noTrash.copy(
            folders = noTrash.folders + (trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1)),
            loaded = noTrash.loaded + trashId,
        )
        assertEquals(0, emptyTrash.trashDescendantCount())

        // Populated Trash: 3 non-system subfolders (subFolderId, nestedSubFolderId, outfitSubFolderId) + 3 items = 6.
        // systemInTrashId (typeDefault = 6) is a protected system folder and must be excluded.
        val populatedTrash = emptyTrash.copy(
            folders = emptyTrash.folders + mapOf(
                subFolderId to InventoryFolder(subFolderId, trashId, "Old Box", typeDefault = -1, version = 1),
                nestedSubFolderId to InventoryFolder(nestedSubFolderId, subFolderId, "Deep Box", typeDefault = -1, version = 1),
                outfitSubFolderId to InventoryFolder(outfitSubFolderId, trashId, "Old Outfit", typeDefault = 47, version = 1),
                systemInTrashId to InventoryFolder(systemInTrashId, trashId, "System Child", typeDefault = 6, version = 1),
            ),
            items = emptyTrash.items + mapOf(
                trashId to listOf(directItem),
                subFolderId to listOf(subItem),
                nestedSubFolderId to listOf(nestedItem),
            ),
            loaded = emptyTrash.loaded + setOf(subFolderId, nestedSubFolderId, outfitSubFolderId, systemInTrashId),
        )
        assertEquals(6, populatedTrash.trashDescendantCount())

        // Copying back to an empty Trash invalidates the cached count.
        val purged = populatedTrash.copy(
            folders = emptyTrash.folders,
            items = emptyTrash.items,
        )
        assertEquals(0, purged.trashDescendantCount())
        assertEquals(6, populatedTrash.trashDescendantCount())
    }

    @Test
    fun `incremental folder index carries structural maps on metadata-only and loaded-only updates and tracks deltas accurately`() {
        val rootId = UUID(0, 1)
        val libRootId = UUID(0, 2)
        val trashId = UUID(0, 14)
        val lostAndFoundId = UUID(0, 16)
        val favoritesId = UUID(0, 23)
        val folderAId = UUID(0, 100)
        val folderBId = UUID(0, 101)
        val libChildId = UUID(0, 200)
        val addedPersonalId = UUID(0, 102)
        val addedLibId = UUID(0, 201)

        val initialFolders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
            lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", typeDefault = 16, version = 1),
            favoritesId to InventoryFolder(favoritesId, rootId, "Favorites", typeDefault = 23, version = 1),
            folderAId to InventoryFolder(folderAId, rootId, "Zeta", typeDefault = -1, version = 1),
            folderBId to InventoryFolder(folderBId, rootId, "Alpha", typeDefault = -1, version = 1),
            libRootId to InventoryFolder(libRootId, null, "Library", typeDefault = 8, version = 1),
            libChildId to InventoryFolder(libChildId, libRootId, "Library Gestures", typeDefault = -1, version = 1),
        )
        val initial = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = initialFolders,
            loaded = setOf(rootId),
        )

        // Warm folder index.
        val idx0 = initial.folderIndex
        assertEquals(5, initial.unloadedFolderCount)
        assertEquals(2, initial.unloadedLibraryFolderCount)
        assertEquals(trashId, initial.firstUnloadedPersonalFolderId())
        assertEquals(libRootId, initial.firstUnloadedLibraryFolderId())
        assertEquals(6, initial.personalFolderCount())
        assertTrue(initial.isLibraryFolder(libRootId))
        assertTrue(initial.isLibraryFolder(libChildId))
        assertFalse(initial.isLibraryFolder(folderAId))

        // 1. Metadata-only update (version/descendents) + loading trashId reuses all structural sub-indexes.
        val metaUpdatedFolders = LinkedHashMap(initial.folders).apply {
            this[folderAId] = this[folderAId]!!.copy(version = 2, descendents = 3)
        }
        val afterMeta = initial.copyWithFolderItemsDelta(
            folders = metaUpdatedFolders,
            loaded = initial.loaded + trashId,
            removedTreeFolderIds = emptySet(),
            updatedTreeFolderIds = listOf(folderAId),
            addedLoadedIds = listOf(trashId),
        )
        val idxMeta = afterMeta.folderIndexIfInitialized()
        assertNotNull(idxMeta)
        assertTrue(idxMeta!!.childIdsByParent === idx0.childIdsByParent)
        assertTrue(idxMeta.librarySubtreeIds === idx0.librarySubtreeIds)
        assertTrue(idxMeta.personalFolderIdsByTypeDefault === idx0.personalFolderIdsByTypeDefault)
        assertTrue(idxMeta.trashSubtreeIds === idx0.trashSubtreeIds)
        assertEquals(4, afterMeta.unloadedFolderCount)
        assertEquals(lostAndFoundId, afterMeta.firstUnloadedPersonalFolderId())
        assertEquals(2, afterMeta.children(rootId).first { it.id == folderAId }.version)

        // 2. Adding a personal folder updates only affected parent bucket; preserves library/system/trash sub-indexes.
        val addedPersonal = InventoryFolder(addedPersonalId, rootId, "Beta", typeDefault = -1, version = 1)
        val afterAdd = afterMeta.copyWithFolderItemsDelta(
            folders = LinkedHashMap(afterMeta.folders).apply { this[addedPersonalId] = addedPersonal },
            loaded = afterMeta.loaded,
            removedTreeFolderIds = emptySet(),
            updatedTreeFolderIds = listOf(addedPersonalId),
            addedLoadedIds = emptyList(),
        )
        val idxAdd = afterAdd.folderIndexIfInitialized()!!
        assertTrue(idxAdd.librarySubtreeIds === idxMeta.librarySubtreeIds)
        assertTrue(idxAdd.personalFolderIdsByTypeDefault === idxMeta.personalFolderIdsByTypeDefault)
        assertTrue(idxAdd.trashSubtreeIds === idxMeta.trashSubtreeIds)
        assertEquals(
            listOf("Alpha", "Beta", "Favorites", "Lost And Found", "Trash", "Zeta"),
            afterAdd.children(rootId).map { it.name },
        )
        assertEquals(7, afterAdd.personalFolderCount())
        assertEquals(5, afterAdd.unloadedFolderCount)

        // 3. Adding a Library folder + loading libRootId updates library subtree and unloaded library metadata.
        val addedLib = InventoryFolder(addedLibId, libRootId, "Library Clothing", typeDefault = -1, version = 1)
        val afterLibAdd = afterAdd.copyWithFolderItemsDelta(
            folders = LinkedHashMap(afterAdd.folders).apply { this[addedLibId] = addedLib },
            loaded = afterAdd.loaded + libRootId,
            removedTreeFolderIds = emptySet(),
            updatedTreeFolderIds = listOf(addedLibId),
            addedLoadedIds = listOf(libRootId),
        )
        assertTrue(afterLibAdd.isLibraryFolder(addedLibId))
        assertEquals(2, afterLibAdd.unloadedLibraryFolderCount)
        assertEquals(libChildId, afterLibAdd.firstUnloadedLibraryFolderId())
        assertEquals(7, afterLibAdd.personalFolderCount())

        // 4. Reparenting folderBId into Trash updates Trash subtree and parent children.
        val reparentedB = afterLibAdd.folders[folderBId]!!.copy(parentId = trashId)
        val afterReparent = afterLibAdd.copyWithFolderItemsDelta(
            folders = LinkedHashMap(afterLibAdd.folders).apply { this[folderBId] = reparentedB },
            loaded = afterLibAdd.loaded,
            removedTreeFolderIds = emptySet(),
            updatedTreeFolderIds = listOf(folderBId),
            addedLoadedIds = emptyList(),
        )
        assertTrue(afterReparent.isFolderInTrash(folderBId))
        assertEquals(listOf(reparentedB), afterReparent.children(trashId))
        assertFalse(afterReparent.children(rootId).any { it.id == folderBId })

        // 5. Removing reparented folderBId removes it from Trash subtree and decrements counts.
        val afterRemove = afterReparent.copyWithFolderItemsDelta(
            folders = LinkedHashMap(afterReparent.folders).apply { val _ = remove(folderBId) },
            loaded = afterReparent.loaded - folderBId,
            removedTreeFolderIds = setOf(folderBId),
            updatedTreeFolderIds = emptyList(),
            addedLoadedIds = emptyList(),
        )
        assertFalse(afterRemove.isFolderInTrash(folderBId))
        assertEquals(6, afterRemove.personalFolderCount())
        assertEquals(4, afterRemove.unloadedFolderCount)

        // 6. Direct copy() fallback matches incremental index and preserves data class equality/hashCode.
        val freshCopy = afterRemove.copy()
        assertEquals(afterRemove, freshCopy)
        assertEquals(afterRemove.hashCode(), freshCopy.hashCode())
        assertEquals(freshCopy.children(rootId), afterRemove.children(rootId))
        assertEquals(freshCopy.unloadedFolderCount, afterRemove.unloadedFolderCount)
        assertEquals(freshCopy.unloadedLibraryFolderCount, afterRemove.unloadedLibraryFolderCount)
        assertEquals(freshCopy.firstUnloadedPersonalFolderId(), afterRemove.firstUnloadedPersonalFolderId())
        assertEquals(freshCopy.firstUnloadedLibraryFolderId(), afterRemove.firstUnloadedLibraryFolderId())
        assertEquals(freshCopy.trashFolderId(), afterRemove.trashFolderId())
        assertEquals(freshCopy.lostAndFoundFolderId(), afterRemove.lostAndFoundFolderId())
        assertEquals(freshCopy.favoritesFolderId(), afterRemove.favoritesFolderId())
    }

    @Test
    fun `item lookup index stays lazy until accessed then carries forward and applies incremental deltas`() {
        val rootId = UUID(0, 1)
        val folderA = UUID(0, 2)
        val folderB = UUID(0, 3)
        val item1 = InventoryItem(UUID(1, 1), folderA, "Shirt", 5, 18, "", UUID(2, 1))
        val item2 = InventoryItem(UUID(1, 2), folderB, "Pants", 5, 18, "", UUID(2, 2))
        val item2Renamed = item2.copy(name = "Renamed Pants")
        val item3 = InventoryItem(UUID(1, 3), folderB, "Hat", 6, 6, "", UUID(2, 3))

        val initial = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderA to InventoryFolder(folderA, rootId, "Folder A", -1, 1),
                folderB to InventoryFolder(folderB, rootId, "Folder B", -1, 1),
            ),
            items = mapOf(folderA to listOf(item1)),
            loaded = setOf(rootId, folderA),
        )

        // Uninitialized itemIndex stays lazy across delta copies.
        val lazyNext = initial.copyWithFolderItemsDelta(
            items = initial.items + (folderB to listOf(item2)),
            loaded = initial.loaded + folderB,
            updatedFolders = mapOf(folderB to listOf(item2)),
        )
        assertFalse(lazyNext.isItemByIdInitialized())

        // Once initialized, findItem carries forward when items is unchanged and updates incrementally on deltas.
        assertEquals(item2, lazyNext.findItem(item2.id))
        assertTrue(lazyNext.isItemByIdInitialized())
        val baseIndex = lazyNext.itemIndexIfInitialized()
        assertNotNull(baseIndex)

        val unchangedItemsNext = lazyNext.copyWithFolderItemsDelta(
            loaded = lazyNext.loaded,
        )
        assertTrue(unchangedItemsNext.itemIndexIfInitialized() === baseIndex)

        val deltaNext = lazyNext.copyWithFolderItemsDelta(
            items = mapOf(folderB to listOf(item2Renamed, item3)),
            removedFolderIds = listOf(folderA),
            updatedFolders = mapOf(folderB to listOf(item2Renamed, item3)),
        )
        assertTrue(deltaNext.isItemByIdInitialized())
        assertNull(deltaNext.findItem(item1.id))
        assertEquals(item2Renamed, deltaNext.findItem(item2.id))
        assertEquals(item3, deltaNext.findItem(item3.id))

        // Original snapshot remains immutable.
        assertEquals(item1, lazyNext.findItem(item1.id))
        assertEquals(item2, lazyNext.findItem(item2.id))
        assertNull(lazyNext.findItem(item3.id))
    }

    @Test
    fun `current outfit subtree cache handles nested folders, cycles, and invalidates on copy while preserving equality`() {
        val rootId = UUID(0, 1)
        val cofId = UUID(0, 46)
        val cofChildId = UUID(0, 47)
        val cofGrandchildId = UUID(0, 48)
        val extraCofId = UUID(0, 49)
        val extraCofChildId = UUID(0, 50)
        val regularFolderId = UUID(0, 51)
        val cofItem = InventoryItem(UUID(1, 48), cofGrandchildId, "COF Link", 24, 18, "", UUID(2, 48))
        val regularItem = InventoryItem(UUID(1, 51), regularFolderId, "Regular Shirt", 5, 18, "", UUID(2, 51))

        val initial = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                cofChildId to InventoryFolder(cofChildId, cofId, "Subfolder", -1, 1),
                regularFolderId to InventoryFolder(regularFolderId, rootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                regularFolderId to listOf(regularItem),
            ),
            loaded = setOf(rootId, cofId, cofChildId, regularFolderId),
        )

        assertTrue(initial.isInCurrentOutfit(cofId))
        assertTrue(initial.isCurrentOutfitFolder(cofId))
        assertTrue(initial.isInCurrentOutfit(cofChildId))
        assertTrue(initial.isCurrentOutfitFolder(cofChildId))
        assertFalse(initial.isInCurrentOutfit(cofGrandchildId))
        assertFalse(initial.isCurrentOutfitFolder(regularFolderId))
        assertFalse(initial.isItemInCurrentOutfit(regularItem))
        assertFalse(initial.isCurrentOutfitFolder(UUID(9, 9)))

        // Equality and hashCode must stay identical to an untouched equal snapshot.
        val untouchedEqual = InventoryState(
            rootId = rootId,
            folders = initial.folders,
            items = initial.items,
            loaded = initial.loaded,
        )
        assertEquals(initial, untouchedEqual)
        assertEquals(initial.hashCode(), untouchedEqual.hashCode())

        // copy() adding a grandchild under COF and a secondary typeDefault==46 folder must invalidate the cache.
        val updated = initial.copy(
            folders = initial.folders + mapOf(
                cofGrandchildId to InventoryFolder(cofGrandchildId, cofChildId, "Grandchild", -1, 1),
                extraCofId to InventoryFolder(extraCofId, regularFolderId, "Alt COF", 46, 1),
                extraCofChildId to InventoryFolder(extraCofChildId, extraCofId, "Alt COF Child", -1, 1),
            ),
            items = initial.items + (cofGrandchildId to listOf(cofItem)),
        )
        assertTrue(updated.isInCurrentOutfit(cofGrandchildId))
        assertTrue(updated.isCurrentOutfitFolder(cofGrandchildId))
        assertTrue(updated.isItemInCurrentOutfit(cofItem))
        assertTrue(updated.isInCurrentOutfit(extraCofId))
        assertTrue(updated.isCurrentOutfitFolder(extraCofChildId))
        assertFalse(updated.isCurrentOutfitFolder(regularFolderId))

        // Original snapshot remains unaffected.
        assertFalse(initial.isCurrentOutfitFolder(cofGrandchildId))
        assertFalse(initial.isCurrentOutfitFolder(extraCofId))

        // copy() removing COF folders invalidates membership.
        val removed = updated.copy(
            folders = updated.folders - cofId - cofChildId - cofGrandchildId - extraCofId - extraCofChildId,
        )
        assertFalse(removed.isCurrentOutfitFolder(cofId))
        assertFalse(removed.isCurrentOutfitFolder(cofGrandchildId))
        assertFalse(removed.isItemInCurrentOutfit(cofItem))

        // Cyclic parent pointers inside COF subtree must terminate cleanly.
        val cycA = UUID(0, 60)
        val cycB = UUID(0, 61)
        val cyclic = InventoryState(
            rootId = rootId,
            folders = mapOf(
                cycA to InventoryFolder(cycA, cycB, "Cyclic COF", 46, 1),
                cycB to InventoryFolder(cycB, cycA, "Cyclic Child", -1, 1),
            ),
        )
        assertTrue(cyclic.isCurrentOutfitFolder(cycA))
        assertTrue(cyclic.isCurrentOutfitFolder(cycB))
    }

    @Test
    fun `cached current outfit checks stay fast across 20000 items in deep folder hierarchy`() {
        val rootId = UUID(0, 1)
        val cofId = UUID(0, 46)
        val folders = LinkedHashMap<UUID, InventoryFolder>(2500)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(2500)
        folders[rootId] = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        folders[cofId] = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)

        // Build deep chains of non-COF folders so uncached parent walks would be expensive.
        val allItems = ArrayList<InventoryItem>(20_000)
        var itemSeq = 0L
        for (branch in 0 until 200) {
            var parent = rootId
            for (depth in 0 until 10) {
                val fid = UUID(70, (branch * 10 + depth).toLong())
                folders[fid] = InventoryFolder(fid, parent, "Folder_${branch}_$depth", -1, 1)
                parent = fid
            }
            val leafItems = ArrayList<InventoryItem>(100)
            for (k in 0 until 100) {
                val item = InventoryItem(
                    id = UUID(71, itemSeq),
                    parentId = parent,
                    name = "Item_$itemSeq",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID(72, itemSeq),
                )
                val _ = leafItems.add(item)
                val _ = allItems.add(item)
                itemSeq++
            }
            items[parent] = leafItems
        }

        val inv = InventoryState(rootId = rootId, folders = folders, items = items, loaded = folders.keys)
        // Warm cache once, then measure 20,000 O(1) membership checks.
        assertTrue(inv.isCurrentOutfitFolder(cofId))
        val startNs = System.nanoTime()
        var inCofCount = 0
        for (item in allItems) {
            if (inv.isItemInCurrentOutfit(item)) {
                inCofCount++
            }
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
        assertEquals(0, inCofCount)
        assertTrue("20,000 cached COF checks should complete quickly (took ${elapsedMs}ms)", elapsedMs < 500L)
    }

    @Test
    fun `asset lookup index stays lazy, updates incrementally across deltas, handles collisions, and preserves equality`() {
        val rootId = UUID(0, 1)
        val folderA = UUID(0, 2)
        val folderB = UUID(0, 3)
        val folderC = UUID(0, 4)

        val sharedAssetId = UUID(2, 10)
        val soundAssetId = UUID(2, 20)
        val updatedAssetId = UUID(2, 30)

        val blankTexture = InventoryItem(UUID(1, 1), folderA, "   ", assetType = 0, invType = 0, description = "", assetId = sharedAssetId)
        val namedTexture = InventoryItem(UUID(1, 2), folderB, "Wood Planks", assetType = 0, invType = 0, description = "", assetId = sharedAssetId)
        val soundSameAsset = InventoryItem(UUID(1, 3), folderB, "Wood Knock", assetType = 1, invType = 1, description = "", assetId = sharedAssetId)
        val chimeSound = InventoryItem(UUID(1, 4), folderA, "Bell Chime", assetType = 1, invType = 1, description = "", assetId = soundAssetId)
        val nullAssetItem = InventoryItem(UUID(1, 5), folderA, "No Asset", assetType = 0, invType = 0, description = "", assetId = null)

        val initial = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderA to InventoryFolder(folderA, rootId, "Folder A", -1, 1),
                folderB to InventoryFolder(folderB, rootId, "Folder B", -1, 1),
                folderC to InventoryFolder(folderC, rootId, "Folder C", -1, 1),
            ),
            items = mapOf(folderA to listOf(blankTexture, chimeSound, nullAssetItem)),
            loaded = setOf(rootId, folderA),
        )

        // Uninitialized asset index stays lazy across delta copies.
        val lazyDelta = initial.copyWithFolderItemsDelta(
            items = initial.items + (folderB to listOf(namedTexture, soundSameAsset)),
            loaded = initial.loaded + folderB,
            updatedFolders = mapOf(folderB to listOf(namedTexture, soundSameAsset)),
        )
        assertFalse(initial.isAssetIndexInitialized())
        assertFalse(lazyDelta.isAssetIndexInitialized())

        // First asset lookup initializes the index and resolves assetType + non-blank filtering accurately.
        assertEquals("Wood Planks", lazyDelta.findItemNameByAssetId(sharedAssetId, assetType = 0, requireNonBlankName = true))
        assertEquals("Wood Knock", lazyDelta.findItemNameByAssetId(sharedAssetId, assetType = 1, requireNonBlankName = true))
        assertEquals("Bell Chime", lazyDelta.findItemNameByAssetId(soundAssetId, assetType = 1, requireNonBlankName = true))
        assertNull(lazyDelta.findItemNameByAssetId(soundAssetId, assetType = 0, requireNonBlankName = true))
        assertEquals(blankTexture, lazyDelta.findItemByAssetId(sharedAssetId, assetType = 0, requireNonBlankName = false))
        assertTrue(lazyDelta.isAssetIndexInitialized())

        // Equality and hashCode remain identical to an untouched equal snapshot.
        val untouchedEqual = InventoryState(
            rootId = rootId,
            folders = lazyDelta.folders,
            items = lazyDelta.items,
            loaded = lazyDelta.loaded,
        )
        assertFalse(untouchedEqual.isAssetIndexInitialized())
        assertEquals(lazyDelta, untouchedEqual)
        assertEquals(lazyDelta.hashCode(), untouchedEqual.hashCode())

        // Unchanged items reference carries the exact same asset index instance forward.
        val baseAssetIndex = lazyDelta.assetIndexIfInitialized()
        assertNotNull(baseAssetIndex)
        val metadataOnly = lazyDelta.copyWithFolderItemsDelta(loaded = lazyDelta.loaded + folderC)
        assertTrue(metadataOnly.assetIndexIfInitialized() === baseAssetIndex)

        // copyWithSingleFolderItems updates a single folder incrementally (rename + assetId change).
        val renamedChime = chimeSound.copy(name = "Crystal Chime", assetId = updatedAssetId)
        val afterSingle = lazyDelta.copyWithSingleFolderItems(
            folderId = folderA,
            folderItems = listOf(renamedChime),
        )
        assertTrue(afterSingle.isAssetIndexInitialized())
        assertNull(afterSingle.findItemNameByAssetId(soundAssetId, assetType = 1))
        assertEquals("Crystal Chime", afterSingle.findItemNameByAssetId(updatedAssetId, assetType = 1))
        // Colliding items in folderB remain intact after blankTexture in folderA was removed.
        assertEquals("Wood Planks", afterSingle.findItemNameByAssetId(sharedAssetId, assetType = 0))
        assertEquals("Wood Knock", afterSingle.findItemNameByAssetId(sharedAssetId, assetType = 1))

        // Removing folderB clears the remaining items for sharedAssetId.
        val afterRemoveB = afterSingle.copyWithFolderItemsDelta(
            items = afterSingle.items - folderB,
            removedFolderIds = listOf(folderB),
        )
        assertNull(afterRemoveB.findItemNameByAssetId(sharedAssetId))
        assertEquals("Crystal Chime", afterRemoveB.findItemNameByAssetId(updatedAssetId, assetType = 1))

        // Original snapshot remains immutable.
        assertEquals("Wood Planks", lazyDelta.findItemNameByAssetId(sharedAssetId, assetType = 0))
        assertEquals("Bell Chime", lazyDelta.findItemNameByAssetId(soundAssetId, assetType = 1))
        assertNull(lazyDelta.findItemNameByAssetId(updatedAssetId))

        // Direct copy() invalidates precomputed index and builds fresh index matching incremental state.
        val freshCopy = afterRemoveB.copy()
        assertFalse(freshCopy.isAssetIndexInitialized())
        assertEquals(afterRemoveB, freshCopy)
        assertEquals(afterRemoveB.hashCode(), freshCopy.hashCode())
        assertNull(freshCopy.findItemNameByAssetId(sharedAssetId))
        assertEquals("Crystal Chime", freshCopy.findItemNameByAssetId(updatedAssetId, assetType = 1))
    }

    @Test
    fun `asset lookup index compacts across overlay threshold and scales O(1) to 50000 items`() {
        val rootId = UUID(0, 1)
        val folders = LinkedHashMap<UUID, InventoryFolder>(2_600)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(2_600)
        folders[rootId] = InventoryFolder(rootId, null, "My Inventory", 8, 1)

        val totalItems = 50_000
        val folderCount = 2_500
        val perFolder = totalItems / folderCount
        val targetAssetIds = ArrayList<UUID>(100)
        var seq = 0L
        for (f in 0 until folderCount) {
            val fid = UUID(60, f.toLong())
            folders[fid] = InventoryFolder(fid, rootId, "Folder_$f", -1, 1)
            val list = ArrayList<InventoryItem>(perFolder)
            for (k in 0 until perFolder) {
                val assetId = UUID(61, seq)
                if (seq % 500L == 0L) {
                    val _ = targetAssetIds.add(assetId)
                }
                val _ = list.add(
                    InventoryItem(
                        id = UUID(62, seq),
                        parentId = fid,
                        name = "Asset_$seq",
                        assetType = if (seq % 2L == 0L) 0 else 1,
                        invType = 0,
                        description = "",
                        assetId = assetId,
                    ),
                )
                seq++
            }
            items[fid] = list
        }

        val largeState = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )
        assertFalse(largeState.isAssetIndexInitialized())

        // Warm once, then perform 5,000 indexed lookups (hits and misses) on 50,000 items.
        assertEquals("Asset_0", largeState.findItemNameByAssetId(targetAssetIds.first(), assetType = 0))
        assertTrue(largeState.isAssetIndexInitialized())

        val missingAssetId = UUID(99, 99)
        val startNs = System.nanoTime()
        repeat(5_000) { i ->
            val assetId = targetAssetIds[i % targetAssetIds.size]
            assertNotNull(largeState.findItemNameByAssetId(assetId))
            assertNull(largeState.findItemNameByAssetId(missingAssetId))
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("10,000 indexed asset lookups across 50,000 items should be fast (took ${elapsedMs}ms)", elapsedMs < 2_000L)

        // Verify incremental delta compaction past COMPACT_THRESHOLD (2,048 entries).
        var rolling = largeState
        val extraFolderId = UUID(70, 1)
        val extraItems = (0 until 2_100).map { idx ->
            InventoryItem(
                id = UUID(71, idx.toLong()),
                parentId = extraFolderId,
                name = "Compacted_$idx",
                assetType = 1,
                invType = 1,
                description = "",
                assetId = UUID(72, idx.toLong()),
            )
        }
        rolling = rolling.copyWithSingleFolderItems(
            folderId = extraFolderId,
            folderItems = extraItems,
        )
        assertEquals("Compacted_0", rolling.findItemNameByAssetId(UUID(72, 0), assetType = 1))
        assertEquals("Compacted_2099", rolling.findItemNameByAssetId(UUID(72, 2_099), assetType = 1))
        assertEquals("Asset_0", rolling.findItemNameByAssetId(targetAssetIds.first(), assetType = 0))
    }
}
