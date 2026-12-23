package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryDemoAndOutfitTagsTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000900")
    private val libraryDemoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val demoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val demoNestedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val regularFolderId = UUID.fromString("00000000-0000-4000-8000-000000000103")
    private val trashedDemoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000104")

    private fun makeItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        description: String = "",
        assetType: Int = InventoryActionLogic.ASSET_OBJECT,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        description = description,
        assetId = UUID.randomUUID(),
        assetType = assetType,
        invType = assetType,
    )

    @Test
    fun isDemoTextMatchesStandardDemoMarkersAndRejectsFalsePositives() {
        val positives = listOf(
            "Maitreya Dress DEMO",
            "[DEMO] Summer Jacket",
            "Boots (demo)",
            "Hairstyle - Try Me!",
            "try-me HUD",
            "try_me_shoes",
            "demo",
            "TRY ME",
        )
        for (sample in positives) {
            assertTrue("Expected '$sample' to match demo marker", InventoryActionLogic.isDemoText(sample))
        }

        val negatives = listOf(
            "",
            "   ",
            "Demon Wings",
            "Demolition Hammer",
            "Pandemonium Club",
            "Countrymen Coat",
            "Everyday Jeans",
            "Geometry HUD",
        )
        for (sample in negatives) {
            assertFalse("Expected '$sample' NOT to match demo marker", InventoryActionLogic.isDemoText(sample))
        }
    }

    @Test
    fun demoFilterStateTracksActiveCountAndToggle() {
        val initial = InventoryChipFilterSelection()
        assertFalse(initial.filterState.demosOnly)
        assertEquals(0, initial.activeFilterCount)
        assertFalse(initial.filterState.hasActiveItemFilter)

        val toggledOn = initial.toggleDemosOnly()
        assertTrue(toggledOn.filterState.demosOnly)
        assertEquals(1, toggledOn.activeFilterCount)
        assertTrue(toggledOn.filterState.hasActiveItemFilter)

        val toggledOff = toggledOn.toggleDemosOnly()
        assertFalse(toggledOff.filterState.demosOnly)
        assertEquals(0, toggledOff.activeFilterCount)
    }

    @Test
    fun demoFilterResolvesDemoItemsAndFoldersWhileExcludingCurrentOutfitAndLibrary() {
        val directDemoItem = makeItem(parentId = clothingId, name = "Silk Top [DEMO]")
        val descDemoItem = makeItem(
            parentId = regularFolderId,
            name = "Velvet Boots",
            description = "Try me before buying full version",
        )
        val nestedChildInDemoFolder = makeItem(parentId = demoNestedFolderId, name = "HUD")
        val regularItem = makeItem(parentId = regularFolderId, name = "Demon Horns", description = "Full perm")
        val cofDemoItem = makeItem(parentId = currentOutfitId, name = "Worn Jacket (demo)")
        val libraryDemoItem = makeItem(parentId = libraryDemoFolderId, name = "Library Shirt DEMO")

        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(demoFolderId, clothingId, "Store Jacket [DEMO]", -1, 1),
            InventoryFolder(demoNestedFolderId, demoFolderId, "Sizes", -1, 1),
            InventoryFolder(regularFolderId, clothingId, "Favorites", -1, 1),
            InventoryFolder(libraryRootId, null, "Library", 8, 1),
            InventoryFolder(libraryDemoFolderId, libraryRootId, "Library [DEMO]", -1, 1),
        ).associateBy { it.id }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(directDemoItem),
                regularFolderId to listOf(descDemoItem, regularItem),
                demoNestedFolderId to listOf(nestedChildInDemoFolder),
                currentOutfitId to listOf(cofDemoItem),
                libraryDemoFolderId to listOf(libraryDemoItem),
            ),
            loaded = folders.keys,
        )

        val filter = InventoryFilterState(tab = InventoryTab.ALL, demosOnly = true)
        val result = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = filter,
        )

        val visibleFolderIds = result.folders.map { it.id }.toSet()
        val visibleItemIds = result.items.map { it.id }.toSet()

        assertTrue("Demo folder should be visible", demoFolderId in visibleFolderIds)
        assertFalse("Library demo folder must be excluded", libraryDemoFolderId in visibleFolderIds)
        assertFalse("Current Outfit folder must be excluded", currentOutfitId in visibleFolderIds)
        assertFalse("Regular folder must be excluded", regularFolderId in visibleFolderIds)

        assertTrue("Direct demo item should be visible", directDemoItem.id in visibleItemIds)
        assertTrue("Description demo item should be visible", descDemoItem.id in visibleItemIds)
        assertTrue("Item inside demo folder should be visible", nestedChildInDemoFolder.id in visibleItemIds)
        assertFalse("Non-demo 'Demon Horns' must be excluded", regularItem.id in visibleItemIds)
        assertFalse("Current Outfit demo item must be excluded", cofDemoItem.id in visibleItemIds)
        assertFalse("Library demo item must be excluded", libraryDemoItem.id in visibleItemIds)
    }

    @Test
    fun planBulkDemoTrashSkipsProtectedContainersAlreadyTrashedAndDeduplicatesDescendants() {
        val standaloneDemoItem = makeItem(parentId = clothingId, name = "Standalone Shoes DEMO")
        val childInsideDemoFolder = makeItem(parentId = demoNestedFolderId, name = "Alpha Layer DEMO")
        val cofDemoItem = makeItem(parentId = currentOutfitId, name = "Worn Dress [DEMO]")
        val libraryDemoItem = makeItem(parentId = libraryDemoFolderId, name = "Library Hat (demo)")
        val trashedDemoItem = makeItem(parentId = trashedDemoFolderId, name = "Already Trashed DEMO")

        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(clothingId, rootId, "Clothing DEMO", 5, 1), // protected system folder even if named DEMO
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(demoFolderId, clothingId, "Boutique [DEMO]", -1, 1),
            InventoryFolder(demoNestedFolderId, demoFolderId, "Nested DEMO", -1, 1),
            InventoryFolder(trashedDemoFolderId, trashId, "Old DEMO", -1, 1),
            InventoryFolder(libraryRootId, null, "Library", 8, 1),
            InventoryFolder(libraryDemoFolderId, libraryRootId, "Library DEMO", -1, 1),
        ).associateBy { it.id }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(standaloneDemoItem),
                demoNestedFolderId to listOf(childInsideDemoFolder),
                currentOutfitId to listOf(cofDemoItem),
                libraryDemoFolderId to listOf(libraryDemoItem),
                trashedDemoFolderId to listOf(trashedDemoItem),
            ),
            loaded = folders.keys,
        )

        val targets = listOf(
            InventoryTarget.Folder(folders.getValue(clothingId)),
            InventoryTarget.Folder(folders.getValue(demoFolderId)),
            InventoryTarget.Folder(folders.getValue(demoNestedFolderId)),
            InventoryTarget.Folder(folders.getValue(trashedDemoFolderId)),
            InventoryTarget.Folder(folders.getValue(libraryDemoFolderId)),
            InventoryTarget.Item(standaloneDemoItem),
            InventoryTarget.Item(childInsideDemoFolder),
            InventoryTarget.Item(cofDemoItem),
            InventoryTarget.Item(libraryDemoItem),
            InventoryTarget.Item(trashedDemoItem),
        )

        val plan = InventoryActionLogic.planBulkDemoTrash(
            state = state,
            targets = targets,
        )

        assertEquals(listOf(demoFolderId), plan.folderIds)
        assertEquals(listOf(standaloneDemoItem.id), plan.itemIds)
        assertEquals(2, plan.totalTrashableCount)
        assertFalse(plan.isEmpty)
        assertTrue("Protected and already-trashed targets must be counted as skipped", plan.skippedCount >= 5)
    }

    @Test
    fun filterSavedOutfitsMatchesTagQueriesAndSelectedTagFacet() {
        val galaId = UUID.randomUUID()
        val streetId = UUID.randomUUID()
        val casualId = UUID.randomUUID()
        val outfits = listOf(
            InventoryFolder(galaId, myOutfitsId, "Evening Gala", 47, 1),
            InventoryFolder(streetId, myOutfitsId, "Downtown Look", 47, 1),
            InventoryFolder(casualId, myOutfitsId, "Weekend Basics", 47, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = (
                listOf(
                    InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                ) + outfits
                ).associateBy { it.id },
            items = emptyMap(),
            loaded = setOf(rootId, myOutfitsId, galaId, streetId, casualId),
        )

        val maitreyaBody = OutfitTag(OutfitTagFacet.BODY, "Maitreya")
        val lelutkaHead = OutfitTag(OutfitTagFacet.HEAD, "Lelutka EvoX")
        val legacyBody = OutfitTag(OutfitTagFacet.BODY, "Legacy")
        val streetStyle = OutfitTag(OutfitTagFacet.STYLE, "Streetwear")
        val blueberryBrand = OutfitTag(OutfitTagFacet.BRAND, "Blueberry")

        val tagsByFolder = mapOf(
            galaId to listOf(maitreyaBody, lelutkaHead),
            streetId to listOf(legacyBody, streetStyle, blueberryBrand),
            casualId to listOf(maitreyaBody, blueberryBrand),
        )

        // Query matches tag value ("evox")
        val byHeadQuery = InventoryActionLogic.filterSavedOutfits(
            folders = outfits,
            state = state,
            query = "evox",
            tagsByFolderId = tagsByFolder,
        )
        assertEquals(listOf(galaId), byHeadQuery.map { it.id })

        // Query matches facet:value format ("brand:blueberry")
        val byFacetQuery = InventoryActionLogic.filterSavedOutfits(
            folders = outfits,
            state = state,
            query = "brand:blueberry",
            tagsByFolderId = tagsByFolder,
        )
        assertEquals(listOf(streetId, casualId), byFacetQuery.map { it.id })

        // Selected tag filters by exact facet + value
        val bySelectedBody = InventoryActionLogic.filterSavedOutfits(
            folders = outfits,
            state = state,
            query = "",
            tagsByFolderId = tagsByFolder,
            selectedTag = maitreyaBody,
        )
        assertEquals(listOf(galaId, casualId), bySelectedBody.map { it.id })

        // Combined selected tag + query
        val bySelectedAndQuery = InventoryActionLogic.filterSavedOutfits(
            folders = outfits,
            state = state,
            query = "weekend",
            tagsByFolderId = tagsByFolder,
            selectedTag = maitreyaBody,
        )
        assertEquals(listOf(casualId), bySelectedAndQuery.map { it.id })
    }

    @Test
    fun planBulkDemoTrashSkipsWornWearablesAttachmentsCofTargetsAndAncestorFolders() {
        val wornWearableItem = makeItem(
            parentId = demoNestedFolderId,
            name = "Mesh Shirt DEMO",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
        )
        val unwornSiblingInWornFolder = makeItem(
            parentId = demoNestedFolderId,
            name = "Unused HUD DEMO",
        )
        val wornAttachmentItem = makeItem(
            parentId = clothingId,
            name = "Demo Hair Attachment",
        )
        val cofTargetOriginal = makeItem(
            parentId = regularFolderId,
            name = "Demo Boots Original",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
        )
        val cofLinkToBoots = makeItem(
            parentId = currentOutfitId,
            name = "Demo Boots Original",
            assetType = InventoryActionLogic.ASSET_LINK,
        ).copy(assetId = cofTargetOriginal.id)
        val safeDemoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val safeDemoItem = makeItem(parentId = clothingId, name = "Unworn Dress DEMO")

        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(demoFolderId, clothingId, "Worn Outfit [DEMO]", -1, 1),
            InventoryFolder(demoNestedFolderId, demoFolderId, "Nested Sizes DEMO", -1, 1),
            InventoryFolder(regularFolderId, clothingId, "Boots [DEMO]", -1, 1),
            InventoryFolder(safeDemoFolderId, clothingId, "Safe Box [DEMO]", -1, 1),
        ).associateBy { it.id }

        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(wornAttachmentItem, safeDemoItem),
                demoNestedFolderId to listOf(wornWearableItem, unwornSiblingInWornFolder),
                regularFolderId to listOf(cofTargetOriginal),
                currentOutfitId to listOf(cofLinkToBoots),
            ),
            loaded = folders.keys,
        )

        val wornWearables = mapOf(
            WearableType.SHIRT to listOf(
                WornWearable(
                    wearableType = WearableType.SHIRT,
                    itemId = wornWearableItem.id,
                    assetId = wornWearableItem.assetId ?: UUID.randomUUID(),
                ),
            ),
        )
        val activeWorn = state.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = setOf(wornAttachmentItem.id),
        )

        assertTrue(wornWearableItem.id in activeWorn)
        assertTrue(wornAttachmentItem.id in activeWorn)
        assertTrue(cofTargetOriginal.id in activeWorn)
        assertFalse(safeDemoItem.id in activeWorn)

        val targets = listOf(
            InventoryTarget.Folder(folders.getValue(demoFolderId)),
            InventoryTarget.Folder(folders.getValue(demoNestedFolderId)),
            InventoryTarget.Folder(folders.getValue(regularFolderId)),
            InventoryTarget.Folder(folders.getValue(safeDemoFolderId)),
            InventoryTarget.Item(wornWearableItem),
            InventoryTarget.Item(unwornSiblingInWornFolder),
            InventoryTarget.Item(wornAttachmentItem),
            InventoryTarget.Item(cofTargetOriginal),
            InventoryTarget.Item(safeDemoItem),
        )

        val plan = InventoryActionLogic.planBulkDemoTrash(
            state = state,
            targets = targets,
            activeWornItemIds = activeWorn,
        )

        assertEquals(listOf(safeDemoFolderId), plan.folderIds)
        assertEquals(
            setOf(unwornSiblingInWornFolder.id, safeDemoItem.id),
            plan.itemIds.toSet(),
        )
        assertEquals(3, plan.totalTrashableCount)
        assertEquals(6, plan.skippedCount)
        assertEquals(6, plan.skippedWornCount)
    }

    @Test
    fun shouldShowBulkDemoTrashActionHidesChipOnWornAndLibraryTabs() {
        assertFalse(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.WORN, demosOnly = true),
                isConnected = true,
            ),
        )
        assertFalse(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.LIBRARY, demosOnly = true),
                isConnected = true,
            ),
        )
        assertFalse(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.ALL, demosOnly = false),
                isConnected = true,
            ),
        )
        assertFalse(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.ALL, demosOnly = true),
                isConnected = false,
            ),
        )
        assertTrue(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.ALL, demosOnly = true),
                isConnected = true,
            ),
        )
        assertTrue(
            InventoryActionLogic.shouldShowBulkDemoTrashAction(
                filterState = InventoryFilterState(tab = InventoryTab.RECENT, demosOnly = true),
                isConnected = true,
            ),
        )
    }

    @Test
    fun wornTabDemoFilterStillDisplaysWornDemoItemsForInspection() {
        val wornDemoShirt = makeItem(
            parentId = clothingId,
            name = "Summer Top [DEMO]",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
        )
        val wornFullShirt = makeItem(
            parentId = clothingId,
            name = "Full Perm Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
        )
        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        ).associateBy { it.id }
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(clothingId to listOf(wornDemoShirt, wornFullShirt)),
            loaded = folders.keys,
        )

        val entries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN, demosOnly = true),
            wornAttachmentIds = setOf(wornDemoShirt.id, wornFullShirt.id),
        )

        assertEquals(listOf(wornDemoShirt.id), entries.items.map { it.id })
    }
}
