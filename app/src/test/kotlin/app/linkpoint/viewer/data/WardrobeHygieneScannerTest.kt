package app.linkpoint.viewer.data

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WardrobeHygieneScannerTest {

    @Test
    fun scanSuppressesBrokenLinksWhenCrawlIncompleteAndReportsEmptyDuplicatesUnworn() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000003")

        val outfitA = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val outfitADup = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val emptyOutfit = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val brokenOutfit = UUID.fromString("00000000-0000-4000-8000-000000000104")
        val unloadedOutfit = UUID.fromString("00000000-0000-4000-8000-000000000105")

        val realTarget1 = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val realTarget2 = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val missingTarget = UUID.fromString("10000000-0000-4000-8000-000000009999")

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                outfitA to InventoryFolder(outfitA, myOutfitsId, "Emerald Gala", 47, 1),
                outfitADup to InventoryFolder(outfitADup, myOutfitsId, "Emerald Gala Copy", 47, 1),
                emptyOutfit to InventoryFolder(emptyOutfit, myOutfitsId, "Empty Draft", 47, 1),
                brokenOutfit to InventoryFolder(brokenOutfit, myOutfitsId, "Broken Look", 47, 1),
                unloadedOutfit to InventoryFolder(unloadedOutfit, myOutfitsId, "Not Loaded Yet", 47, 1),
            ),
            items = mapOf(
                clothingId to listOf(
                    InventoryItem(id = realTarget1, parentId = clothingId, name = "Jacket", description = "", assetId = UUID.randomUUID(), invType = 18, assetType = 5, flags = 0),
                    InventoryItem(id = realTarget2, parentId = clothingId, name = "Boots", description = "", assetId = UUID.randomUUID(), invType = 18, assetType = 5, flags = 0),
                ),
                outfitA to listOf(
                    InventoryItem(id = UUID.randomUUID(), parentId = outfitA, name = "Jacket", description = "", assetId = realTarget1, invType = 24, assetType = 24, flags = 0),
                    InventoryItem(id = UUID.randomUUID(), parentId = outfitA, name = "Boots", description = "", assetId = realTarget2, invType = 24, assetType = 24, flags = 0),
                ),
                outfitADup to listOf(
                    InventoryItem(id = UUID.randomUUID(), parentId = outfitADup, name = "Boots", description = "", assetId = realTarget2, invType = 24, assetType = 24, flags = 0),
                    InventoryItem(id = UUID.randomUUID(), parentId = outfitADup, name = "Jacket", description = "", assetId = realTarget1, invType = 24, assetType = 24, flags = 0),
                ),
                emptyOutfit to emptyList(),
                brokenOutfit to listOf(
                    InventoryItem(id = UUID.randomUUID(), parentId = brokenOutfit, name = "Missing Hat", description = "", assetId = missingTarget, invType = 24, assetType = 24, flags = 0),
                ),
            ),
            loaded = setOf(rootId, myOutfitsId, clothingId, outfitA, outfitADup, emptyOutfit, brokenOutfit),
        )

        val nowMs = 200L * 24L * 60L * 60L * 1000L
        val wearHistory = mapOf(
            outfitA to OutfitWearHistory(wearCount = 3, lastWornAtMs = nowMs - 5L * 24L * 60L * 60L * 1000L),
            outfitADup to OutfitWearHistory(wearCount = 1, lastWornAtMs = nowMs - 120L * 24L * 60L * 60L * 1000L),
        )

        val incompleteReport = WardrobeHygieneScanner.scan(
            state = state,
            wearHistoryByFolder = wearHistory,
            activeBaseOutfitId = null,
            isCrawlComplete = false,
            nowMs = nowMs,
        )
        assertFalse(incompleteReport.isCrawlComplete)
        assertTrue("Broken links must not be reported while crawl is incomplete", incompleteReport.brokenLinks.isEmpty())
        assertEquals(listOf(emptyOutfit), incompleteReport.emptyFolders.map { it.id })
        assertEquals(1, incompleteReport.duplicateGroups.size)
        assertEquals(setOf(outfitA, outfitADup), incompleteReport.duplicateGroups.first().folders.map { it.id }.toSet())
        assertEquals(
            setOf(outfitADup, emptyOutfit, brokenOutfit, unloadedOutfit),
            incompleteReport.unwornOutfits.map { it.folder.id }.toSet(),
        )

        val completeReport = WardrobeHygieneScanner.scan(
            state = state,
            wearHistoryByFolder = wearHistory,
            activeBaseOutfitId = emptyOutfit,
            isCrawlComplete = true,
            nowMs = nowMs,
        )
        assertTrue(completeReport.isCrawlComplete)
        assertEquals(1, completeReport.brokenLinks.size)
        assertEquals(brokenOutfit, completeReport.brokenLinks.first().parentFolderId)
        assertEquals("Missing Hat", completeReport.brokenLinks.first().linkItem.name)
        assertTrue("Active outfit folder must never be flagged as an empty folder to delete", completeReport.emptyFolders.isEmpty())
    }

    @Test
    fun scanNeverFlagsValidLibraryTargetLinksOnceFullCrawlCompletes() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000203")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000000302")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val libJacketId = UUID.fromString("10000000-0000-4000-8000-000000000301")
        val deletedTargetId = UUID.fromString("10000000-0000-4000-8000-000000000399")

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                outfitId to InventoryFolder(outfitId, myOutfitsId, "Starter Mix", 47, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                libClothingId to listOf(
                    InventoryItem(
                        id = libJacketId,
                        parentId = libClothingId,
                        name = "Starter Jacket",
                        description = "",
                        assetId = UUID.fromString("20000000-0000-4000-8000-000000000301"),
                        invType = 18,
                        assetType = 5,
                        ownerId = libOwnerId,
                    ),
                ),
                outfitId to listOf(
                    InventoryItem(
                        id = UUID.fromString("30000000-0000-4000-8000-000000000301"),
                        parentId = outfitId,
                        name = "Starter Jacket",
                        description = "",
                        assetId = libJacketId,
                        invType = 24,
                        assetType = 24,
                    ),
                    InventoryItem(
                        id = UUID.fromString("30000000-0000-4000-8000-000000000302"),
                        parentId = outfitId,
                        name = "Deleted Boots",
                        description = "",
                        assetId = deletedTargetId,
                        invType = 24,
                        assetType = 24,
                    ),
                ),
            ),
            loaded = setOf(rootId, myOutfitsId, outfitId, libRootId, libClothingId),
        )

        val report = WardrobeHygieneScanner.scan(
            state = state,
            isCrawlComplete = true,
        )
        assertTrue(report.isCrawlComplete)
        assertEquals(1, report.brokenLinks.size)
        assertEquals("Deleted Boots", report.brokenLinks.single().linkItem.name)
    }

    @Test
    fun scanMatchesFullInventoryBrokenLinksAndScalesOnLargeSyntheticInventory() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000503")
        val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000504")
        val outfitBId = UUID.fromString("00000000-0000-4000-8000-000000000505")
        val realJacketId = UUID.fromString("10000000-0000-4000-8000-000000000501")
        val missingHatId = UUID.fromString("10000000-0000-4000-8000-000000000599")

        val folders = LinkedHashMap<UUID, InventoryFolder>().apply {
            put(rootId, InventoryFolder(rootId, null, "My Inventory", 8, 1))
            put(myOutfitsId, InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1))
            put(clothingId, InventoryFolder(clothingId, rootId, "Clothing", 5, 1))
            put(outfitAId, InventoryFolder(outfitAId, myOutfitsId, "Daily Street", 47, 1))
            put(outfitBId, InventoryFolder(outfitBId, myOutfitsId, "Broken Gala", 47, 1))
        }
        val items = LinkedHashMap<UUID, List<InventoryItem>>().apply {
            put(
                clothingId,
                listOf(
                    InventoryItem(
                        id = realJacketId,
                        parentId = clothingId,
                        name = "Leather Jacket",
                        description = "",
                        assetId = UUID.fromString("20000000-0000-4000-8000-000000000501"),
                        invType = 18,
                        assetType = 5,
                    ),
                ),
            )
            put(
                outfitAId,
                listOf(
                    InventoryItem(
                        id = UUID.fromString("30000000-0000-4000-8000-000000000501"),
                        parentId = outfitAId,
                        name = "Leather Jacket",
                        description = "",
                        assetId = realJacketId,
                        invType = 24,
                        assetType = 24,
                    ),
                ),
            )
            put(
                outfitBId,
                listOf(
                    InventoryItem(
                        id = UUID.fromString("30000000-0000-4000-8000-000000000502"),
                        parentId = outfitBId,
                        name = "Missing Gala Hat",
                        description = "",
                        assetId = missingHatId,
                        invType = 24,
                        assetType = 24,
                    ),
                ),
            )
        }

        val unrelatedFolders = 500
        val itemsPerFolder = 20 // 10,000 unrelated items
        for (f in 0 until unrelatedFolders) {
            val fid = UUID(0x0000000000040000L, f.toLong() + 1L)
            folders[fid] = InventoryFolder(fid, rootId, "Archive Folder $f", -1, 1)
            val list = ArrayList<InventoryItem>(itemsPerFolder)
            for (i in 0 until itemsPerFolder) {
                list += InventoryItem(
                    id = UUID(0x0000000000050000L + f.toLong(), i.toLong() + 1L),
                    parentId = fid,
                    name = "Archive Item $f-$i",
                    description = "",
                    assetId = UUID(0x0000000000060000L + f.toLong(), i.toLong() + 1L),
                    invType = 6,
                    assetType = 6,
                )
            }
            items[fid] = list
        }

        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        val fullReferenceBroken = app.linkpoint.core.inventory.InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = app.linkpoint.core.inventory.BrokenLinkScope.ALL_INVENTORY,
            isCrawlComplete = true,
        ).filter { it.isInMyOutfits }

        val report = WardrobeHygieneScanner.scan(
            state = state,
            isCrawlComplete = true,
        )
        assertEquals(fullReferenceBroken, report.brokenLinks)
        assertEquals(1, report.brokenLinks.size)
        assertEquals("Missing Gala Hat", report.brokenLinks.single().linkItem.name)

        val iterations = 40
        val fullStartNs = System.nanoTime()
        var fullCount = 0
        repeat(iterations) {
            fullCount += app.linkpoint.core.inventory.InventoryLinkScanner.findBrokenLinks(
                state = state,
                scope = app.linkpoint.core.inventory.BrokenLinkScope.ALL_INVENTORY,
                isCrawlComplete = true,
            ).size
        }
        val fullElapsedNs = System.nanoTime() - fullStartNs

        val hygieneStartNs = System.nanoTime()
        var hygieneCount = 0
        repeat(iterations) {
            hygieneCount += WardrobeHygieneScanner.scan(
                state = state,
                isCrawlComplete = true,
            ).brokenLinks.size
        }
        val hygieneElapsedNs = System.nanoTime() - hygieneStartNs

        assertEquals(iterations, fullCount)
        assertEquals(iterations, hygieneCount)
        println(
            "WardrobeHygieneScanner.scan (500 unrelated folders, 10,000 unrelated items, $iterations iters): " +
                "ALL_INVENTORY_brokenLinks=${fullElapsedNs / 1_000_000.0}ms, WardrobeHygieneScanner.scan=${hygieneElapsedNs / 1_000_000.0}ms",
        )
        assertTrue(
            "Expected WardrobeHygieneScanner.scan (${hygieneElapsedNs}ns) to be faster than full-inventory broken-link scan (${fullElapsedNs}ns)",
            hygieneElapsedNs < fullElapsedNs,
        )
    }
}
