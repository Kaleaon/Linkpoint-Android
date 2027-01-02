package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.WishlistDecision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ShoppingWishlistControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    @Test
    fun `restoreItem reinserts removed item at its prior index and persists`() {
        val (wishlistController, _) = createControllers()

        val first = wishlistController.pinVendor("First Dress", "Atelier", 100, "secondlife://Sim/1/1/20", "Sim")
        val second = wishlistController.pinVendor("Second Dress", "Atelier", 200, "secondlife://Sim/2/2/20", "Sim")
        val third = wishlistController.pinVendor("Third Dress", "Atelier", 300, "secondlife://Sim/3/3/20", "Sim")
        // Newest pinned is first: [third, second, first]
        assertEquals(listOf(third.id, second.id, first.id), wishlistController.state.value.items.map { it.id })

        wishlistController.removeItem(second.id)
        assertEquals(listOf(third.id, first.id), wishlistController.state.value.items.map { it.id })

        wishlistController.restoreItem(second, index = 1)
        assertEquals(listOf(third.id, second.id, first.id), wishlistController.state.value.items.map { it.id })
    }

    @Test
    fun `planSkippedDemoTrash uses indexed findItem lookup for linked items and keeps itemById lazy for folder-only plans`() {
        val (wishlistController, _) = createControllers()
        val rootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val demoFolderId = UUID.randomUUID()
        val demoItemId = UUID.randomUUID()
        val fallbackItemId = UUID.randomUUID()

        val demoItem = InventoryItem(
            id = demoItemId,
            parentId = folderId,
            name = "Velvet Hair [DEMO]",
            assetType = 6,
            invType = 6,
            description = "demo",
            assetId = UUID.randomUUID(),
        )
        val fallbackItem = InventoryItem(
            id = fallbackItemId,
            parentId = folderId,
            name = "Boots [DEMO]",
            assetType = 6,
            invType = 6,
            description = "demo",
            assetId = UUID.randomUUID(),
        )

        val folderOnlyState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                folderId to InventoryFolder(folderId, rootId, "Objects", typeDefault = -1, version = 1),
                demoFolderId to InventoryFolder(demoFolderId, rootId, "Hair [DEMO]", typeDefault = -1, version = 1),
            ),
            items = linkedMapOf(folderId to listOf(demoItem, fallbackItem)),
        )

        val skippedFolder = wishlistController.pinVendor("Hair", "Aurelia", 350, "secondlife://Uber/1/1/1", "Uber")
        wishlistController.setDecision(skippedFolder.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedFolder.id, demoFolderId.toString(), isFolder = true, demoName = "Hair [DEMO]")

        val folderPlan = wishlistController.planSkippedDemoTrash(
            inventoryState = folderOnlyState,
            activeWornItemIds = emptySet(),
        )
        assertEquals(setOf(demoFolderId), folderPlan.folderIds.toSet())
        assertTrue(folderPlan.itemIds.isEmpty())
        assertFalse(
            "Folder-only planSkippedDemoTrash must not force itemById index initialization",
            folderOnlyState.isItemByIdInitialized(),
        )

        // Linking an item directly (and a folder-flagged fallback to an item ID) resolves via findItem().
        val skippedItem = wishlistController.pinVendor("Velvet Hair", "Aurelia", 350, "secondlife://Uber/2/2/2", "Uber")
        wishlistController.setDecision(skippedItem.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(skippedItem.id, demoItemId.toString(), isFolder = false, demoName = "Velvet Hair [DEMO]")

        val skippedFallback = wishlistController.pinVendor("Boots", "Ironcraft", 300, "secondlife://Uber/3/3/3", "Uber")
        wishlistController.setDecision(skippedFallback.id, WishlistDecision.PURCHASED)
        wishlistController.linkDemo(skippedFallback.id, fallbackItemId.toString(), isFolder = true, demoName = "Boots [DEMO]")

        val mixedPlan = wishlistController.planSkippedDemoTrash(
            inventoryState = folderOnlyState,
            activeWornItemIds = emptySet(),
        )
        assertEquals(setOf(demoFolderId), mixedPlan.folderIds.toSet())
        assertEquals(setOf(demoItemId, fallbackItemId), mixedPlan.itemIds.toSet())
        assertTrue(folderOnlyState.isItemByIdInitialized())
    }

    @Test
    fun `demo-first filtering preserves exact candidate exclusion and ranking parity`() {
        val (wishlistController, _) = createControllers()
        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val cofSubId = UUID.randomUUID()
        val protectedSystemId = UUID.randomUUID()
        val userProtectedId = UUID.randomUUID()
        val regularFolderId = UUID.randomUUID()

        val eligibleFolderHigh = UUID.randomUUID()
        val eligibleFolderLow = UUID.randomUUID()
        val trashedDemoFolder = UUID.randomUUID()
        val libraryDemoFolder = UUID.randomUUID()
        val cofDemoFolder = UUID.randomUUID()
        val nonDemoMatchingFolder = UUID.randomUUID()

        val eligibleDemoItemId = UUID.randomUUID()
        val cofDemoItemId = UUID.randomUUID()
        val trashedDemoItemId = UUID.randomUUID()
        val libraryDemoItemId = UUID.randomUUID()
        val nonDemoMatchingItemId = UUID.randomUUID()

        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            userProtectedFolderIds = setOf(userProtectedId),
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
                cofSubId to InventoryFolder(cofSubId, cofId, "Attached Demos", typeDefault = -1, version = 1),
                protectedSystemId to InventoryFolder(protectedSystemId, rootId, "Objects DEMO Velvet", typeDefault = 6, version = 1),
                userProtectedId to InventoryFolder(userProtectedId, rootId, "Pinned Velvet DEMO", typeDefault = -1, version = 1),
                regularFolderId to InventoryFolder(regularFolderId, rootId, "Unpacked", typeDefault = -1, version = 1),
                eligibleFolderHigh to InventoryFolder(eligibleFolderHigh, rootId, "Aurelia Velvet Wave Hair DEMO", typeDefault = -1, version = 1),
                eligibleFolderLow to InventoryFolder(eligibleFolderLow, rootId, "Velvet Jacket DEMO", typeDefault = -1, version = 1),
                trashedDemoFolder to InventoryFolder(trashedDemoFolder, trashId, "Aurelia Velvet DEMO", typeDefault = -1, version = 1),
                libraryDemoFolder to InventoryFolder(libraryDemoFolder, libraryRootId, "Aurelia Velvet DEMO", typeDefault = -1, version = 1),
                cofDemoFolder to InventoryFolder(cofDemoFolder, cofSubId, "Aurelia Velvet DEMO", typeDefault = -1, version = 1),
                nonDemoMatchingFolder to InventoryFolder(nonDemoMatchingFolder, rootId, "Aurelia Velvet Wave Hair Full", typeDefault = -1, version = 1),
            ),
            items = linkedMapOf(
                regularFolderId to listOf(
                    InventoryItem(eligibleDemoItemId, regularFolderId, "Aurelia Velvet Wave Hair [DEMO]", 6, 6, "", UUID.randomUUID()),
                    InventoryItem(nonDemoMatchingItemId, regularFolderId, "Aurelia Velvet Wave Hair Full", 6, 6, "", UUID.randomUUID()),
                ),
                cofSubId to listOf(
                    InventoryItem(cofDemoItemId, cofSubId, "Aurelia Velvet Wave Hair [DEMO]", 6, 6, "", UUID.randomUUID()),
                ),
                trashId to listOf(
                    InventoryItem(trashedDemoItemId, trashId, "Aurelia Velvet Wave Hair [DEMO]", 6, 6, "", UUID.randomUUID()),
                ),
                libraryRootId to listOf(
                    InventoryItem(libraryDemoItemId, libraryRootId, "Aurelia Velvet Wave Hair [DEMO]", 6, 6, "", UUID.randomUUID()),
                ),
            ),
        )

        val item = wishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
        )

        val suggestions = wishlistController.suggestDemoCandidates(item, inv)
        assertEquals(
            listOf(eligibleFolderHigh, eligibleDemoItemId, eligibleFolderLow),
            suggestions.map { it.id },
        )

        val allDemoFolders = wishlistController.listAllDemoFolders(inv)
        assertEquals(
            listOf(eligibleFolderHigh, eligibleFolderLow),
            allDemoFolders.map { it.id },
        )
    }

    @Test
    fun `large inventory demo scans and skipped trash planning stay fast across 20000 items`() {
        val (wishlistController, _) = createControllers()
        val rootId = UUID(0, 1)
        val trashId = UUID(0, 14)
        val cofId = UUID(0, 46)
        val folders = LinkedHashMap<UUID, InventoryFolder>(2200)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(2200)

        folders[rootId] = InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1)
        folders[trashId] = InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1)
        folders[cofId] = InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1)

        var itemSeq = 0L
        for (f in 0 until 2000) {
            val fid = UUID(100, f.toLong())
            folders[fid] = InventoryFolder(fid, rootId, "WardrobeFolder_$f", typeDefault = -1, version = 1)
            val folderItems = ArrayList<InventoryItem>(10)
            for (k in 0 until 10) {
                val iid = UUID(200, itemSeq)
                val _ = folderItems.add(
                    InventoryItem(
                        id = iid,
                        parentId = fid,
                        name = "RegularItem_$itemSeq",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID(201, itemSeq),
                    ),
                )
                itemSeq++
            }
            items[fid] = folderItems
        }

        val matchingDemoFolderId = UUID(300, 1)
        folders[matchingDemoFolderId] = InventoryFolder(
            matchingDemoFolderId,
            rootId,
            "Aurelia Velvet Wave Hair [DEMO]",
            typeDefault = -1,
            version = 1,
        )
        val skippedDemoItemId = UUID(300, 2)
        items[matchingDemoFolderId] = listOf(
            InventoryItem(
                id = skippedDemoItemId,
                parentId = matchingDemoFolderId,
                name = "Aurelia Velvet Wave Hair [DEMO] Attachment",
                assetType = 6,
                invType = 6,
                description = "demo",
                assetId = UUID(301, 2),
            ),
        )

        val inv = InventoryState(rootId = rootId, folders = folders, items = items, loaded = folders.keys)
        val wishItem = wishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
        )
        wishlistController.setDecision(wishItem.id, WishlistDecision.SKIPPED)
        wishlistController.linkDemo(wishItem.id, skippedDemoItemId.toString(), isFolder = false, demoName = "Aurelia Velvet Wave Hair [DEMO]")

        val startNs = System.nanoTime()
        val suggestions = wishlistController.suggestDemoCandidates(wishItem, inv)
        val allDemoFolders = wishlistController.listAllDemoFolders(inv)
        val trashPlan = wishlistController.planSkippedDemoTrash(inv, activeWornItemIds = emptySet())
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(2, suggestions.size)
        assertEquals(matchingDemoFolderId, suggestions.first().id)
        assertEquals(listOf(matchingDemoFolderId), allDemoFolders.map { it.id })
        assertEquals(setOf(skippedDemoItemId), trashPlan.itemIds.toSet())
        assertTrue(
            "Large-inventory demo scans + trash plan should stay fast (took ${elapsedMs}ms)",
            elapsedMs < 1_500L,
        )
    }

    @Test
    fun `async persistence runs off caller thread, coalesces rapid saves, and drops queued saves on clear`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_async_${UUID.randomUUID()}"))
        val wishlistStore = CountingShoppingWishlistStore(tempFolder.newFolder("wishlist_async_${UUID.randomUUID()}"))

        // Seed existing persisted item before binding asynchronously.
        val seedController = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = HopItineraryController(
                store = hopStore,
                activeGridScopeProvider = { "secondlife_agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
            ),
        )
        seedController.bindAccount(accountScope)
        val seeded = seedController.pinVendor(
            title = "Seeded Dress",
            creatorName = "Atelier",
            priceLinden = 250,
            storeSlurl = "secondlife://Fameshed/100/100/25",
            regionName = "Fameshed",
        )
        wishlistStore.resetCounts()

        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = this,
            ioDispatcher = dispatcher,
        )
        val wishlistController = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = this,
            ioDispatcher = dispatcher,
        )

        // bindAccount returns immediately without performing disk I/O on the caller thread.
        wishlistController.bindAccount(accountScope)
        advanceUntilIdle()
        assertEquals(0, wishlistStore.loadCount.get())
        assertTrue(wishlistController.state.value.items.isEmpty())

        // ensureHydrated loads persisted items asynchronously off the caller thread.
        wishlistController.ensureHydrated()
        assertEquals(0, wishlistStore.loadCount.get())
        advanceUntilIdle()
        assertEquals(1, wishlistStore.loadCount.get())
        assertEquals(listOf(seeded.id), wishlistController.state.value.items.map { it.id })

        // Rapid mutations update state immediately, perform zero caller-thread I/O, and coalesce into 1 save.
        val added = wishlistController.pinVendor(
            title = "Velvet Hair",
            creatorName = "Aurelia",
            priceLinden = 350,
            storeSlurl = "secondlife://Uber/80/90/25",
            regionName = "Uber",
        )
        wishlistController.setDecision(added.id, WishlistDecision.BUY)
        wishlistController.setCategory(added.id, "Hair")
        assertEquals(0, wishlistStore.saveCount.get())
        assertEquals(WishlistDecision.BUY, wishlistController.state.value.items.first { it.id == added.id }.decision)
        assertEquals("Hair", wishlistController.state.value.items.first { it.id == added.id }.category)

        advanceUntilIdle()
        assertEquals(1, wishlistStore.saveCount.get())
        assertEquals(2, wishlistStore.load(accountScope).items.size)

        // No-op mutation skips store.save completely.
        wishlistStore.resetCounts()
        wishlistController.removeItem("non-existent-id")
        advanceUntilIdle()
        assertEquals(0, wishlistStore.saveCount.get())

        // clearAccount drops queued saves before deleting on disk.
        wishlistController.setDecision(added.id, WishlistDecision.SKIPPED)
        wishlistController.clearAccount(accountScope)
        assertEquals(0, wishlistStore.saveCount.get())
        assertEquals(0, wishlistStore.clearAccountCount.get())
        assertFalse(wishlistController.isAccountBound)
        assertTrue(wishlistController.state.value.items.isEmpty())

        advanceUntilIdle()
        assertEquals(0, wishlistStore.saveCount.get())
        assertEquals(1, wishlistStore.clearAccountCount.get())
        assertTrue(wishlistStore.load(accountScope).items.isEmpty())

        // clearGrid drops queued saves for that grid before purging on disk.
        wishlistController.bindAccount(accountScope)
        advanceUntilIdle()
        wishlistStore.resetCounts()
        val _ = wishlistController.pinVendor(
            title = "Grid Clear Item",
            creatorName = "Maker",
            priceLinden = 100,
            storeSlurl = "secondlife://C88/64/64/22",
            regionName = "C88",
        )
        wishlistController.clearGrid("secondlife_agni")
        assertEquals(0, wishlistStore.saveCount.get())
        assertEquals(0, wishlistStore.clearGridCount.get())

        advanceUntilIdle()
        assertEquals(0, wishlistStore.saveCount.get())
        assertEquals(1, wishlistStore.clearGridCount.get())
        assertTrue(wishlistStore.load(accountScope).items.isEmpty())
    }

    @Test
    fun `async bindAccount ignores stale hydration after account switch and preserves newer local mutations`() {
        val accountA = "secondlife_agni_${"a".repeat(64)}"
        val accountB = "secondlife_agni_${"b".repeat(64)}"
        val loadAStarted = CountDownLatch(1)
        val allowLoadAFinish = CountDownLatch(1)
        val loadBStarted = CountDownLatch(1)
        val allowLoadBFinish = CountDownLatch(1)
        val loadBDone = CountDownLatch(1)
        val callerThread = Thread.currentThread().name

        val dir = tempFolder.newFolder("wishlist_stale_${UUID.randomUUID()}")
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_stale_${UUID.randomUUID()}"))

        // Seed account A and account B directly on disk without latches.
        val seeder = ShoppingWishlistController(
            store = ShoppingWishlistStore(dir),
            hopItineraryController = HopItineraryController(
                store = hopStore,
                activeGridScopeProvider = { "secondlife_agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
            ),
        )
        seeder.bindAccount(accountA)
        val _ = seeder.pinVendor("Account A Item", "Creator A", 100, "secondlife://SimA/10/10/25", "SimA")
        seeder.bindAccount(accountB)
        val seededB = seeder.pinVendor("Account B Disk Item", "Creator B", 200, "secondlife://SimB/20/20/25", "SimB")

        val gatedStore = CountingShoppingWishlistStore(
            storageDir = dir,
            onLoad = { scope ->
                if (scope == accountA) {
                    loadAStarted.countDown()
                    val _ = allowLoadAFinish.await(5, TimeUnit.SECONDS)
                } else if (scope == accountB) {
                    loadBStarted.countDown()
                    val _ = allowLoadBFinish.await(5, TimeUnit.SECONDS)
                }
            },
            onLoadFinished = { scope ->
                if (scope == accountB) {
                    loadBDone.countDown()
                }
            },
        )

        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "wishlist-io-test") }
        val dispatcher = executor.asCoroutineDispatcher()
        val ioScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val hopController = HopItineraryController(
                store = hopStore,
                activeGridScopeProvider = { "secondlife_agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
                scope = ioScope,
                ioDispatcher = dispatcher,
            )
            val controller = ShoppingWishlistController(
                store = gatedStore,
                hopItineraryController = hopController,
                scope = ioScope,
                ioDispatcher = dispatcher,
            )

            // Start hydrating account A, wait until load(A) is in flight on the background thread.
            controller.bindAccount(accountA)
            controller.ensureHydrated()
            assertTrue(loadAStarted.await(5, TimeUnit.SECONDS))

            // Switch to account B before account A finishes loading, then release account A.
            controller.bindAccount(accountB)
            controller.ensureHydrated()
            allowLoadAFinish.countDown()

            // Wait until load(B) begins, then apply a local mutation on account B before load(B) finishes.
            assertTrue(loadBStarted.await(5, TimeUnit.SECONDS))
            val localItem = controller.pinVendor("Local New Edit", "Creator Local", 500, "secondlife://Local/1/2/3", "Local")
            allowLoadBFinish.countDown()
            assertTrue(loadBDone.await(5, TimeUnit.SECONDS))

            // Drain hydration completion and the coalesced save coroutine on the serialized executor.
            val drainHydration = CountDownLatch(1)
            executor.execute { drainHydration.countDown() }
            assertTrue(drainHydration.await(5, TimeUnit.SECONDS))
            val drainSave = CountDownLatch(1)
            executor.execute { drainSave.countDown() }
            assertTrue(drainSave.await(5, TimeUnit.SECONDS))

            // Account A's stale load was ignored, and account B's finishing load merged with Local New Edit.
            assertEquals(listOf(localItem.id, seededB.id), controller.state.value.items.map { it.id })
            assertEquals(listOf(localItem.id, seededB.id), ShoppingWishlistStore(dir).load(accountB).items.map { it.id })
            assertTrue(gatedStore.ioThreads.isNotEmpty())
            assertTrue(gatedStore.ioThreads.all { it != callerThread })
        } finally {
            ioScope.cancel()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun `launchBuyTour with K buy items triggers exactly one HopItineraryStore save write`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_batch_${UUID.randomUUID()}"))
        val wishlistStore = CountingShoppingWishlistStore(tempFolder.newFolder("wishlist_batch_${UUID.randomUUID()}"))

        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = this,
            ioDispatcher = dispatcher,
        )
        val wishlistController = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = this,
            ioDispatcher = dispatcher,
        )
        hopController.bindAccount(accountScope)
        wishlistController.bindAccount(accountScope)
        advanceUntilIdle()

        // Seed an existing case-insensitive tour that should be replaced atomically.
        val oldTour = hopController.createItinerary("shopping buy tour")
        advanceUntilIdle()

        // Pin K = 5 BUY items plus 1 SKIPPED item.
        for (i in 1..5) {
            val item = wishlistController.pinVendor(
                title = "Buy Item $i",
                creatorName = "Creator $i",
                priceLinden = 100 * i,
                storeSlurl = "secondlife://Region$i/10/20/25",
                regionName = "Region$i",
                x = 10,
                y = 20,
                z = 25,
                gridScope = "secondlife_agni",
            )
            wishlistController.setDecision(item.id, WishlistDecision.BUY)
        }
        val skipped = wishlistController.pinVendor(
            title = "Skipped Item",
            creatorName = "Skipper",
            priceLinden = 999,
            storeSlurl = "secondlife://SkipSim/1/1/1",
            regionName = "SkipSim",
        )
        wishlistController.setDecision(skipped.id, WishlistDecision.SKIPPED)
        advanceUntilIdle()

        hopStore.resetCounts()
        val launched = wishlistController.launchBuyTour("Shopping Buy Tour")
        assertNotNull(launched)
        assertEquals(5, launched!!.stops.size)
        assertNotEquals(oldTour.id, launched.id)
        assertEquals(launched.id, hopController.state.value.activeItineraryId)
        assertFalse(hopController.state.value.activePaused)
        assertEquals(1, hopController.state.value.itineraries.size)
        // Zero caller-thread disk writes.
        assertEquals(0, hopStore.saveCount.get())

        advanceUntilIdle()
        // Exactly 1 disk write for K = 5 buy stops + delete + create + start (previously K + 3 = 8 writes).
        assertEquals(1, hopStore.saveCount.get())
        val persisted = hopStore.load(accountScope)
        assertEquals(launched.id, persisted.activeItineraryId)
        assertEquals(5, persisted.itineraries.single().stops.size)
    }

    @Test
    fun `unhydrated pinVendor and aggressive trim preserve seeded disk items in one coalesced save`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_unhydrated_${UUID.randomUUID()}"))
        val wishlistStore = CountingShoppingWishlistStore(tempFolder.newFolder("wishlist_unhydrated_${UUID.randomUUID()}"))

        val seeder = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = HopItineraryController(
                store = hopStore,
                activeGridScopeProvider = { "secondlife_agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
            ),
        )
        seeder.bindAccount(accountScope)
        val seededKeep = seeder.pinVendor(
            title = "Seeded Boots",
            creatorName = "Cobbler",
            priceLinden = 250,
            storeSlurl = "secondlife://Mall/10/10/25",
            regionName = "Mall",
        )
        val seededMatching = seeder.pinVendor(
            title = "Seeded Hair",
            creatorName = "Salon",
            priceLinden = 300,
            storeSlurl = "secondlife://HairSim/20/20/25",
            regionName = "HairSim",
            vendorObjectId = "vendor-existing",
        )
        seeder.setDecision(seededMatching.id, WishlistDecision.BUY)
        wishlistStore.resetCounts()

        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = this,
            ioDispatcher = dispatcher,
        )
        val controller = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = this,
            ioDispatcher = dispatcher,
        )

        // Bind lazily without opening drawer, then pin a new vendor and update an existing vendor.
        controller.bindAccount(accountScope)
        val freshPin = controller.pinVendor(
            title = "Fresh Coat",
            creatorName = "Tailor",
            priceLinden = 450,
            storeSlurl = "secondlife://EventSim/30/30/25",
            regionName = "EventSim",
        )
        val _ = controller.pinVendor(
            title = "Seeded Hair Updated",
            creatorName = "Salon",
            priceLinden = 275,
            storeSlurl = "secondlife://HairSim/20/20/25",
            regionName = "HairSim",
            vendorObjectId = "vendor-existing",
        )
        assertEquals(0, wishlistStore.loadCount.get())
        assertEquals(0, wishlistStore.saveCount.get())

        advanceUntilIdle()
        assertEquals(1, wishlistStore.loadCount.get())
        assertEquals(1, wishlistStore.saveCount.get())
        val mergedIds = controller.state.value.items.map { it.id }.toSet()
        assertEquals(setOf(freshPin.id, seededKeep.id, seededMatching.id), mergedIds)
        val updatedMatch = controller.state.value.items.first { it.id == seededMatching.id }
        assertEquals("Seeded Hair Updated", updatedMatch.title)
        assertEquals(275, updatedMatch.priceLinden)
        assertEquals(WishlistDecision.BUY, updatedMatch.decision)
        assertEquals(mergedIds, wishlistStore.load(accountScope).items.map { it.id }.toSet())

        // Aggressive memory trim dehydrates; pinning again without opening drawer still merges with disk.
        wishlistStore.resetCounts()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.items.isEmpty())
        val postTrimPin = controller.pinVendor(
            title = "Post-Trim Bag",
            creatorName = "Atelier",
            priceLinden = 180,
            storeSlurl = "secondlife://BagSim/40/40/25",
            regionName = "BagSim",
        )
        advanceUntilIdle()
        assertEquals(1, wishlistStore.loadCount.get())
        assertEquals(1, wishlistStore.saveCount.get())
        val expectedAfterTrim = setOf(postTrimPin.id, freshPin.id, seededKeep.id, seededMatching.id)
        assertEquals(expectedAfterTrim, controller.state.value.items.map { it.id }.toSet())
        assertEquals(expectedAfterTrim, wishlistStore.load(accountScope).items.map { it.id }.toSet())
    }

    @Test
    fun `onVendorPurchased before hydration stages prompt after hydration and drops on account switch`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val accountB = "secondlife_agni_${"9".repeat(64)}"
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_purchase_${UUID.randomUUID()}"))
        val wishlistStore = CountingShoppingWishlistStore(tempFolder.newFolder("wishlist_purchase_${UUID.randomUUID()}"))

        val seeder = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = HopItineraryController(
                store = hopStore,
                activeGridScopeProvider = { "secondlife_agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
            ),
        )
        seeder.bindAccount(accountScope)
        val seeded = seeder.pinVendor(
            title = "Velvet Gown",
            creatorName = "Couture",
            priceLinden = 400,
            storeSlurl = "secondlife://Couture/64/64/25",
            regionName = "Couture",
            vendorObjectId = "vendor-gown-1",
        )
        wishlistStore.resetCounts()

        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = this,
            ioDispatcher = dispatcher,
        )
        val controller = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = this,
            ioDispatcher = dispatcher,
        )

        // Purchase arrives before hydration completes: non-blocking null return, staged once hydrated.
        controller.bindAccount(accountScope)
        val immediate = controller.onVendorPurchased(
            vendorObjectId = "vendor-gown-1",
            objectName = "Velvet Gown",
            salePrice = 400,
        )
        assertNull(immediate)
        assertNull(controller.state.value.pendingPurchaseConfirmation)

        advanceUntilIdle()
        assertEquals(seeded.id, controller.state.value.pendingPurchaseConfirmation?.id)

        // Switching accounts before hydration completes drops the queued purchase check.
        controller.dismissPurchaseConfirmation()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        val _ = controller.onVendorPurchased(
            vendorObjectId = "vendor-gown-1",
            objectName = "Velvet Gown",
            salePrice = 400,
        )
        controller.bindAccount(accountB)
        advanceUntilIdle()
        assertNull(controller.state.value.pendingPurchaseConfirmation)
    }

    @Test
    fun `launchBuyTour before HopItineraryController hydration preserves unrelated disk tours in one write`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hopStore = CountingHopItineraryStore(tempFolder.newFolder("hop_unhydrated_buy_${UUID.randomUUID()}"))
        val wishlistStore = CountingShoppingWishlistStore(tempFolder.newFolder("wishlist_unhydrated_buy_${UUID.randomUUID()}"))

        // Seed unrelated tour + old Buy Tour on disk.
        val hopSeeder = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
        )
        hopSeeder.bindAccount(accountScope)
        val unrelated = hopSeeder.createItinerary("Gallery Walk")
        val oldBuyTour = hopSeeder.createItinerary("shopping buy tour")
        hopStore.resetCounts()

        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = this,
            ioDispatcher = dispatcher,
        )
        val wishlistController = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = this,
            ioDispatcher = dispatcher,
        )
        hopController.bindAccount(accountScope)
        wishlistController.bindAccount(accountScope)
        wishlistController.ensureHydrated()
        advanceUntilIdle()

        val buy1 = wishlistController.pinVendor(
            title = "Shop A",
            creatorName = "Maker A",
            priceLinden = 120,
            storeSlurl = "secondlife://SimA/10/20/25",
            regionName = "SimA",
        )
        wishlistController.setDecision(buy1.id, WishlistDecision.BUY)
        advanceUntilIdle()

        // HopItineraryController is still unhydrated when launchBuyTour runs.
        assertTrue(hopController.state.value.itineraries.isEmpty())
        hopStore.resetCounts()
        val launched = wishlistController.launchBuyTour("Shopping Buy Tour")
        assertNotNull(launched)
        assertEquals(0, hopStore.saveCount.get())

        advanceUntilIdle()
        assertEquals(1, hopStore.loadCount.get())
        assertEquals(1, hopStore.saveCount.get())
        val expectedIds = listOf(launched!!.id, unrelated.id)
        assertEquals(expectedIds, hopController.state.value.itineraries.map { it.id })
        assertFalse(hopController.state.value.itineraries.any { it.id == oldBuyTour.id })
        val persisted = hopStore.load(accountScope)
        assertEquals(expectedIds, persisted.itineraries.map { it.id })
        assertEquals(launched.id, persisted.activeItineraryId)
    }

    private class CountingHopItineraryStore(
        val rootDir: File,
    ) : HopItineraryStore(rootDir) {
        val loadCount = AtomicInteger(0)
        val saveCount = AtomicInteger(0)
        val clearAccountCount = AtomicInteger(0)
        val clearGridCount = AtomicInteger(0)

        fun resetCounts() {
            loadCount.set(0)
            saveCount.set(0)
            clearAccountCount.set(0)
            clearGridCount.set(0)
        }

        override fun load(accountScope: String): HopItinerarySnapshot {
            val _ = loadCount.incrementAndGet()
            return super.load(accountScope)
        }

        override fun save(accountScope: String, snapshot: HopItinerarySnapshot) {
            val _ = saveCount.incrementAndGet()
            super.save(accountScope, snapshot)
        }

        override fun clearAccount(accountScope: String) {
            val _ = clearAccountCount.incrementAndGet()
            super.clearAccount(accountScope)
        }

        override fun clearGrid(gridCacheKey: String) {
            val _ = clearGridCount.incrementAndGet()
            super.clearGrid(gridCacheKey)
        }
    }

    @Test
    fun `clearAccountAndAwait and clearGridAndAwait wait for in-flight saves and leave zero files on disk`() {
        val gridKey = "custom-grid-abcdef1234567890"
        val customScope = "${gridKey}_${"b".repeat(64)}"

        val saveStarted = CountDownLatch(1)
        val allowSaveFinish = CountDownLatch(1)
        val accountStore = CountingShoppingWishlistStore(
            storageDir = tempFolder.newFolder("wishlist_clear_account_await"),
            onSave = {
                saveStarted.countDown()
                val _ = allowSaveFinish.await(5, TimeUnit.SECONDS)
            },
        )
        val hopController = HopItineraryController(
            store = HopItineraryStore(tempFolder.newFolder("wishlist_hop_dummy")),
            activeGridScopeProvider = { gridKey },
            launchTeleport = {},
            cancelActiveTeleport = {},
        )

        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "wishlist-clear-await-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        val ioScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = ShoppingWishlistController(
                store = accountStore,
                hopItineraryController = hopController,
                scope = ioScope,
                ioDispatcher = dispatcher,
            )
            controller.bindAccount(customScope)
            val _ = controller.pinVendor("In-Flight Hair", "Studio", 250, "secondlife://Shop/10/20/30", "Shop")
            assertTrue(saveStarted.await(5, TimeUnit.SECONDS))

            runBlocking {
                val clearDeferred = async {
                    controller.clearAccountAndAwait(customScope)
                }
                allowSaveFinish.countDown()
                clearDeferred.await()
            }

            assertFalse(controller.isAccountBound)
            assertTrue(controller.state.value.items.isEmpty())
            assertEquals(1, accountStore.saveCount.get())
            assertEquals(1, accountStore.clearAccountCount.get())
            assertTrue(accountStore.load(customScope).items.isEmpty())

            val gridSaveStarted = CountDownLatch(1)
            val allowGridSaveFinish = CountDownLatch(1)
            val gridStore = CountingShoppingWishlistStore(
                storageDir = tempFolder.newFolder("wishlist_clear_grid_await"),
                onSave = {
                    gridSaveStarted.countDown()
                    val _ = allowGridSaveFinish.await(5, TimeUnit.SECONDS)
                },
            )
            val gridController = ShoppingWishlistController(
                store = gridStore,
                hopItineraryController = hopController,
                scope = ioScope,
                ioDispatcher = dispatcher,
            )
            gridController.bindAccount(customScope)
            val _ = gridController.pinVendor("In-Flight Boots", "Studio", 300, "secondlife://Shop/10/20/30", "Shop")
            assertTrue(gridSaveStarted.await(5, TimeUnit.SECONDS))

            runBlocking {
                val clearDeferred = async {
                    gridController.clearGridAndAwait(gridKey)
                }
                allowGridSaveFinish.countDown()
                clearDeferred.await()
            }

            assertFalse(gridController.isAccountBound)
            assertTrue(gridController.state.value.items.isEmpty())
            assertEquals(1, gridStore.saveCount.get())
            assertEquals(1, gridStore.clearGridCount.get())
            assertTrue(gridStore.load(customScope).items.isEmpty())
        } finally {
            ioScope.cancel()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    private class CountingShoppingWishlistStore(
        storageDir: File,
        private val onLoad: (String) -> Unit = {},
        private val onLoadFinished: (String) -> Unit = {},
        private val onSave: () -> Unit = {},
    ) : ShoppingWishlistStore(storageDir) {
        val loadCount = AtomicInteger(0)
        val saveCount = AtomicInteger(0)
        val clearAccountCount = AtomicInteger(0)
        val clearGridCount = AtomicInteger(0)
        val ioThreads = CopyOnWriteArrayList<String>()

        fun resetCounts() {
            loadCount.set(0)
            saveCount.set(0)
            clearAccountCount.set(0)
            clearGridCount.set(0)
            ioThreads.clear()
        }

        override fun load(accountScope: String): ShoppingWishlistSnapshot {
            val _ = loadCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            onLoad(accountScope)
            return try {
                super.load(accountScope)
            } finally {
                onLoadFinished(accountScope)
            }
        }

        override fun save(accountScope: String, snapshot: ShoppingWishlistSnapshot) {
            val _ = saveCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            onSave()
            super.save(accountScope, snapshot)
        }

        override fun clearAccount(accountScope: String) {
            val _ = clearAccountCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            super.clearAccount(accountScope)
        }

        override fun clearGrid(gridCacheKey: String) {
            val _ = clearGridCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            super.clearGrid(gridCacheKey)
        }
    }

    @Test
    fun `listAllDemoFolders sorts accented names with LocaleCollation`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val (wishlistController, _) = createControllers()
            val rootId = UUID.randomUUID()
            val libRootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val zId = UUID.randomUUID()
            val bId = UUID.randomUUID()
            val aId = UUID.randomUUID()
            val state = InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                    libRootId to InventoryFolder(libRootId, null, "Library", typeDefault = 8, version = 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
                    zId to InventoryFolder(zId, objectsId, "Zylinder DEMO", typeDefault = -1, version = 1),
                    bId to InventoryFolder(bId, objectsId, "Bein DEMO", typeDefault = -1, version = 1),
                    aId to InventoryFolder(aId, objectsId, "Ärmel DEMO", typeDefault = -1, version = 1),
                ),
            )
            val names = wishlistController.listAllDemoFolders(state).map { it.name }
            assertEquals(listOf("Ärmel DEMO", "Bein DEMO", "Zylinder DEMO"), names)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `confirmMarkPurchased marks linked hunt stop prize claimed`() {
        val (wishlistController, hopController) = createControllers()
        val tour = hopController.createItinerary("Weekend Hunt")
        val _ = hopController.addStop(
            tour.id,
            app.linkpoint.core.tools.HopItineraryStop(
                id = "hunt-stop-42",
                title = "Crystal Lantern Booth",
                regionName = "Moonlit",
                x = 128,
                y = 128,
                z = 25,
                primSearchKeyword = "Lantern #42",
                maxPriceLinden = 1,
            ),
        )
        hopController.startItinerary(tour.id)

        val item = wishlistController.pinVendor(
            title = "Lantern #42 Prize",
            creatorName = "Moonlit Shop",
            priceLinden = 1,
            storeSlurl = "secondlife://Moonlit/128/128/25",
            regionName = "Moonlit",
            vendorObjectId = "vendor-lantern-42",
            linkedHuntStopId = "hunt-stop-42",
        )
        val matched = wishlistController.onVendorPurchased("vendor-lantern-42", "Lantern #42 Prize", 1)
        assertNotNull(matched)

        wishlistController.confirmMarkPurchased(item.id)
        val stop = hopController.state.value.activeItinerary!!.stops.single()
        assertTrue(stop.prizeClaimed)
        assertEquals(1, hopController.state.value.activeItinerary!!.claimedPrizeCount)
    }

    @Test
    fun `post-shopping demo cleanup matches purchased and hunt demos while respecting isLockedFromTrash`() {
        val (wishlistController, hopController) = createControllers()

        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val currentOutfitId = UUID.randomUUID()
        val purchasedSafeDemoId = UUID.randomUUID()
        val purchasedWornDemoId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val huntDemoFolderId = UUID.randomUUID()
        val unrelatedDemoFolderId = UUID.randomUUID()

        val inventoryState = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
                currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", typeDefault = 46, version = 1),
                purchasedSafeDemoId to InventoryFolder(purchasedSafeDemoId, rootId, "Neon Jacket [DEMO]", typeDefault = -1, version = 1),
                purchasedWornDemoId to InventoryFolder(purchasedWornDemoId, rootId, "Neon Jacket Worn [DEMO]", typeDefault = -1, version = 1),
                huntDemoFolderId to InventoryFolder(huntDemoFolderId, rootId, "Pumpkin Lantern [DEMO]", typeDefault = -1, version = 1),
                unrelatedDemoFolderId to InventoryFolder(unrelatedDemoFolderId, rootId, "Unrelated Sofa [DEMO]", typeDefault = -1, version = 1),
            ),
            items = linkedMapOf(
                purchasedWornDemoId to listOf(
                    InventoryItem(
                        id = wornItemId,
                        parentId = purchasedWornDemoId,
                        name = "Neon Jacket Worn Demo Mesh",
                        assetType = 6,
                        invType = 6,
                        description = "demo",
                        assetId = UUID.randomUUID(),
                    ),
                ),
            ),
        )

        val bought = wishlistController.pinVendor(
            title = "Neon Jacket",
            creatorName = "Atelier",
            priceLinden = 250,
            storeSlurl = "secondlife://Uber/10/10/25",
            regionName = "Uber",
        )
        wishlistController.setDecision(bought.id, WishlistDecision.PURCHASED)

        val hunt = hopController.createItinerary("Pumpkin Hunt")
        val _ = hopController.addStop(
            hunt.id,
            app.linkpoint.core.tools.HopItineraryStop(
                id = "h1",
                title = "Pumpkin Lantern Booth",
                regionName = "Moonlit",
                primSearchKeyword = "Pumpkin Lantern",
                prizeClaimed = true,
            ),
        )

        val entries = wishlistController.findPostShoppingDemoCleanupEntries(
            inventoryState = inventoryState,
            activeWornItemIds = setOf(wornItemId),
        )
        val entryById = entries.associateBy { it.id }
        assertTrue(purchasedSafeDemoId in entryById)
        assertTrue(purchasedWornDemoId in entryById)
        assertTrue(huntDemoFolderId in entryById)
        assertFalse(unrelatedDemoFolderId in entryById)
        assertTrue(entryById.getValue(purchasedWornDemoId).isLockedFromTrash)
        assertFalse(entryById.getValue(purchasedSafeDemoId).isLockedFromTrash)

        val plan = wishlistController.planPostShoppingDemoTrash(
            inventoryState = inventoryState,
            activeWornItemIds = setOf(wornItemId),
        )
        assertEquals(setOf(purchasedSafeDemoId, huntDemoFolderId), plan.folderIds.toSet())
        assertFalse(purchasedWornDemoId in plan.folderIds)
        assertFalse(unrelatedDemoFolderId in plan.folderIds)
    }

    @Test
    fun `saleReminderScheduler honors notification permission and rejects expired deadlines`() {
        val nowMs = 1_750_000_000_000L
        val activeItem = app.linkpoint.viewer.data.ShoppingWishlistItem(
            id = "sale-1",
            title = "Cyber Boots",
            creatorName = "Nyx",
            priceLinden = 50,
            storeSlurl = "secondlife://Fifty/100/100/25",
            regionName = "Fifty",
            saleEndsAtMs = nowMs + 2L * 60L * 60L * 1000L,
            reminderLeadTimeMinutes = 30,
        )
        val expiredItem = activeItem.copy(id = "sale-2", saleEndsAtMs = nowMs - 1_000L)

        val dummyContext: android.content.Context = android.content.ContextWrapper(null)

        // Expired deadline returns INVALID_DEADLINE without calling schedule.
        var scheduleCalls = 0
        val expiredStatus = ShoppingWishlistSaleReminderScheduler.scheduleSaleReminder(
            context = dummyContext,
            item = expiredItem,
            nowMs = nowMs,
            hasPermission = { true },
            schedule = { _, _ ->
                scheduleCalls++
                true
            },
        )
        assertEquals(SaleReminderScheduleStatus.INVALID_DEADLINE, expiredStatus)
        assertEquals(0, scheduleCalls)

        // Denied notification permission returns PERMISSION_DENIED without scheduling.
        val deniedStatus = ShoppingWishlistSaleReminderScheduler.scheduleSaleReminder(
            context = dummyContext,
            item = activeItem,
            nowMs = nowMs,
            hasPermission = { false },
            schedule = { _, _ ->
                scheduleCalls++
                true
            },
        )
        assertEquals(SaleReminderScheduleStatus.PERMISSION_DENIED, deniedStatus)
        assertEquals(0, scheduleCalls)

        // Granted permission schedules with deterministic reminder ID and lead time.
        var capturedReminder: app.linkpoint.viewer.calendar.ScheduledEventReminder? = null
        val okStatus = ShoppingWishlistSaleReminderScheduler.scheduleSaleReminder(
            context = dummyContext,
            item = activeItem,
            nowMs = nowMs,
            hasPermission = { true },
            schedule = { _, reminder ->
                scheduleCalls++
                capturedReminder = reminder
                true
            },
        )
        assertEquals(SaleReminderScheduleStatus.SCHEDULED_EXACT, okStatus)
        assertEquals(1, scheduleCalls)
        val reminder = requireNotNull(capturedReminder)
        assertEquals("wishlist_sale_sale-1", reminder.id)
        assertEquals(30, reminder.leadTimeMinutes)
        assertEquals(activeItem.saleEndsAtMs!! - 30L * 60_000L, reminder.triggerAtUtcMs)
    }
}
