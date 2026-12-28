package app.linkpoint.viewer

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.WishlistDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class ShoppingWishlistControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val accountScope = "secondlife_agni_${"a".repeat(64)}"

    private fun createControllers(): Pair<ShoppingWishlistController, HopItineraryController> {
        val hopStore = HopItineraryStore(tempFolder.newFolder("hop_${UUID.randomUUID()}"))
        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
        )
        val wishlistStore = ShoppingWishlistStore(tempFolder.newFolder("wishlist_${UUID.randomUUID()}"))
        val wishlistController = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
        )
        hopController.bindAccount(accountScope)
        wishlistController.bindAccount(accountScope)
        return wishlistController to hopController
    }

    @Test
    fun `launchBuyTour populates HopItineraryController with all BUY item SLURLs in order`() {
        val (wishlistController, hopController) = createControllers()

        val first = wishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            x = 128,
            y = 144,
            z = 25,
            gridScope = "secondlife_agni",
            category = "Hair",
        )
        val skipped = wishlistController.pinVendor(
            title = "Solstice Bob Hair",
            creatorName = "Nyx Studio",
            priceLinden = 420,
            storeSlurl = "secondlife://Uber/84/210/25",
            regionName = "Uber",
            x = 84,
            y = 210,
            z = 25,
            gridScope = "secondlife_agni",
            category = "Hair",
        )
        val second = wishlistController.pinVendor(
            title = "Combat Lace Boots",
            creatorName = "Ironcraft",
            priceLinden = 300,
            storeSlurl = "secondlife://Collabor88/64/190/22",
            regionName = "Collabor88",
            x = 64,
            y = 190,
            z = 22,
            gridScope = "secondlife_agni",
            category = "Boots",
        )

        wishlistController.setDecision(first.id, WishlistDecision.BUY)
        wishlistController.setDecision(skipped.id, WishlistDecision.SKIPPED)
        wishlistController.setDecision(second.id, WishlistDecision.BUY)

        val tour = wishlistController.launchBuyTour()
        assertNotNull(tour)
        assertEquals(2, tour!!.stops.size)
        // Newest pinned is first in list
        assertEquals("Combat Lace Boots", tour.stops[0].title)
        assertEquals("secondlife://Collabor88/64/190/22", tour.stops[0].slurl)
        assertEquals("Velvet Wave Hair", tour.stops[1].title)
        assertEquals("secondlife://Fameshed/128/144/25", tour.stops[1].slurl)
        assertEquals(tour.id, hopController.state.value.activeItineraryId)
    }

    @Test
    fun `planSkippedDemoTrash delegates to planBulkDemoTrash and skips worn, library, and protected demos`() {
        val (wishlistController, _) = createControllers()

        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val currentOutfitId = UUID.randomUUID()
        val protectedSystemFolderId = UUID.randomUUID()

        val safeSkippedDemoFolderId = UUID.randomUUID()
        val wornDemoFolderId = UUID.randomUUID()
        val wornDemoItemId = UUID.randomUUID()
        val purchasedDemoFolderId = UUID.randomUUID()
        val buyDemoFolderId = UUID.randomUUID()
        val libraryDemoFolderId = UUID.randomUUID()

        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
            currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            protectedSystemFolderId to InventoryFolder(protectedSystemFolderId, rootId, "Objects DEMO", typeDefault = 6, version = 1),
            safeSkippedDemoFolderId to InventoryFolder(safeSkippedDemoFolderId, rootId, "Solstice Bob [DEMO]", typeDefault = -1, version = 1),
            wornDemoFolderId to InventoryFolder(wornDemoFolderId, rootId, "Worn Hair [DEMO]", typeDefault = -1, version = 1),
            purchasedDemoFolderId to InventoryFolder(purchasedDemoFolderId, rootId, "Bought Boots [DEMO]", typeDefault = -1, version = 1),
            buyDemoFolderId to InventoryFolder(buyDemoFolderId, rootId, "Winner Hair [DEMO]", typeDefault = -1, version = 1),
            libraryDemoFolderId to InventoryFolder(libraryDemoFolderId, libraryRootId, "Library [DEMO]", typeDefault = -1, version = 1),
        )
        val items = linkedMapOf(
            wornDemoFolderId to listOf(
                InventoryItem(
                    id = wornDemoItemId,
                    parentId = wornDemoFolderId,
                    name = "Worn Hair Demo Attachment",
                    assetType = 6,
                    invType = 6,
                    description = "demo",
                    assetId = UUID.randomUUID(),
                ),
            ),
        )
        val inventoryState = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = items,
        )

        val skippedSafe = wishlistController.pinVendor("Solstice Bob", "Nyx", 420, "secondlife://Uber/84/210/25", "Uber")
        wishlistController.setDecision(skippedSafe.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedSafe.id, safeSkippedDemoFolderId.toString(), true, "Solstice Bob [DEMO]")

        val skippedWorn = wishlistController.pinVendor("Worn Hair", "Aurelia", 350, "secondlife://Fameshed/128/144/25", "Fameshed")
        wishlistController.setDecision(skippedWorn.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedWorn.id, wornDemoFolderId.toString(), true, "Worn Hair [DEMO]")

        val purchased = wishlistController.pinVendor("Bought Boots", "Ironcraft", 300, "secondlife://C88/64/64/22", "C88")
        wishlistController.setDecision(purchased.id, WishlistDecision.PURCHASED)
        wishlistController.linkDemo(purchased.id, purchasedDemoFolderId.toString(), true, "Bought Boots [DEMO]")

        val buyWinner = wishlistController.pinVendor("Winner Hair", "Aurelia", 350, "secondlife://Fameshed/128/144/25", "Fameshed")
        wishlistController.setDecision(buyWinner.id, WishlistDecision.BUY)
        wishlistController.linkDemo(buyWinner.id, buyDemoFolderId.toString(), true, "Winner Hair [DEMO]")

        val skippedProtected = wishlistController.pinVendor("Protected", "Sys", 10, "secondlife://Test/1/1/1", "Test")
        wishlistController.setDecision(skippedProtected.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedProtected.id, protectedSystemFolderId.toString(), true, "Objects DEMO")

        val skippedLibrary = wishlistController.pinVendor("Lib Demo", "Linden", 0, "secondlife://Test/2/2/2", "Test")
        wishlistController.setDecision(skippedLibrary.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedLibrary.id, libraryDemoFolderId.toString(), true, "Library [DEMO]")

        val plan = wishlistController.planSkippedDemoTrash(
            inventoryState = inventoryState,
            activeWornItemIds = setOf(wornDemoItemId),
        )

        assertEquals(setOf(safeSkippedDemoFolderId, purchasedDemoFolderId), plan.folderIds.toSet())
        assertTrue(plan.itemIds.isEmpty())
        assertFalse(wornDemoFolderId in plan.folderIds)
        assertFalse(buyDemoFolderId in plan.folderIds)
        assertFalse(protectedSystemFolderId in plan.folderIds)
        assertFalse(libraryDemoFolderId in plan.folderIds)
        assertEquals(1, plan.skippedWornCount)
        assertEquals(3, plan.skippedCount)
    }

    @Test
    fun `suggestDemoCandidates ranks matching demo folders and onVendorPurchased confirms purchase`() {
        val (wishlistController, _) = createControllers()

        val rootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val matchingDemoFolderId = UUID.randomUUID()
        val unrelatedDemoFolderId = UUID.randomUUID()
        val inventoryState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                matchingDemoFolderId to InventoryFolder(matchingDemoFolderId, rootId, "Aurelia - Velvet Wave Hair DEMO", typeDefault = -1, version = 1),
                unrelatedDemoFolderId to InventoryFolder(unrelatedDemoFolderId, rootId, "Random Sofa DEMO", typeDefault = -1, version = 1),
            ),
        )

        val item = wishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            vendorObjectId = "vendor-hair-1",
        )

        val suggestions = wishlistController.suggestDemoCandidates(item, inventoryState)
        assertEquals(1, suggestions.size)
        assertEquals(matchingDemoFolderId, suggestions.first().id)
        assertTrue(suggestions.first().isFolder)

        val matched = wishlistController.onVendorPurchased("vendor-hair-1", "Velvet Wave Hair", 350)
        assertNotNull(matched)
        assertEquals(item.id, wishlistController.state.value.pendingPurchaseConfirmation?.id)

        wishlistController.confirmMarkPurchased(item.id)
        assertNull(wishlistController.state.value.pendingPurchaseConfirmation)
        assertEquals(
            WishlistDecision.PURCHASED,
            wishlistController.state.value.items.first { it.id == item.id }.decision,
        )
    }
}
