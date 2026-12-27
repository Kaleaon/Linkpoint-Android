package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RezAndDeRezUiContractTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relativePath: String): String = listOf(
        java.io.File(relativePath),
        java.io.File("app/$relativePath"),
        java.io.File("app/src/main/kotlin/$relativePath"),
        java.io.File("src/main/kotlin/$relativePath"),
        java.io.File("../app/src/main/kotlin/$relativePath"),
    ).firstOrNull { it.exists() }?.readText()
        ?: error("readAppSource: cannot resolve $relativePath from ${java.io.File(".").absolutePath}")

    @Test
    fun effectiveAssetTypeUnwrapsObjectLinksForInventoryRezEligibility() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000077")

        val realObject = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000010"),
            parentId = objectsId,
            name = "Group Chair",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000010"),
        )
        val loadedObjectLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
            parentId = outfitId,
            name = "Group Chair Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = realObject.id,
        )
        val unloadedObjectLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000012"),
            parentId = outfitId,
            name = "Unloaded Object Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000099"),
        )

        val state = InventoryState(
            rootId = rootId,
            folders = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                InventoryFolder(outfitId, rootId, "Outfit", -1, 1),
            ).associateBy { it.id },
            items = mapOf(
                objectsId to listOf(realObject),
                outfitId to listOf(loadedObjectLink, unloadedObjectLink),
            ),
            loaded = setOf(rootId, objectsId, outfitId),
        )

        assertEquals(InventoryActionLogic.ASSET_OBJECT, state.effectiveAssetType(realObject))
        assertEquals(InventoryActionLogic.ASSET_OBJECT, state.effectiveAssetType(loadedObjectLink))
        assertEquals(InventoryActionLogic.ASSET_OBJECT, state.effectiveAssetType(unloadedObjectLink))
    }

    @Test
    fun inventoryActionBottomSheetExposesRezInWorldForObjectsAndLinks() {
        val infoSrc = listOf(
            "app/linkpoint/viewer/ui/InfoScreens.kt",
            "app/linkpoint/viewer/ui/InventoryActionBottomSheet.kt",
            "app/linkpoint/viewer/ui/InventoryContextualActionSheetHost.kt",
            "app/linkpoint/viewer/ui/InventoryItemActionController.kt",
        ).joinToString("\n", transform = ::readAppSource)

        assertTrue(
            "InventoryActionBottomSheet must unwrap AT_LINK via inv.effectiveAssetType(item)",
            "when (inv.effectiveAssetType(item))" in infoSrc,
        )
        assertTrue(
            "InventoryActionBottomSheet must expose inventory_sheet_rez_item test tag",
            infoSrc.contains("testTag(\"inventory_sheet_rez_item\")"),
        )
        assertTrue(
            "InventoryScreen must wire onRezItem through InventoryItemActionController to " +
                "host.session.rezInventoryItemResult(item)",
            "onRezItem = { item ->" in infoSrc &&
                "host.session.rezInventoryItemResult(item)" in infoSrc,
        )
        assertEquals(
            "InventoryActionBottomSheet must render exactly one inventory_sheet_rez_item action",
            1,
            Regex("""testTag\("inventory_sheet_rez_item"\)""").findAll(infoSrc).count(),
        )
    }

    @Test
    fun inventoryItemActionControllerRezItemDelegatesToGatewayAndSurfacesResult() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000077")

        val realObject = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000010"),
            parentId = objectsId,
            name = "Group Chair",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000010"),
        )
        val loadedObjectLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
            parentId = outfitId,
            name = "Group Chair Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = realObject.id,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                InventoryFolder(outfitId, rootId, "Outfit", -1, 1),
            ).associateBy { it.id },
            items = mapOf(
                objectsId to listOf(realObject),
                outfitId to listOf(loadedObjectLink),
            ),
            loaded = setOf(rootId, objectsId, outfitId),
        )

        var connected = true
        var rlvaRezAllowed = true
        var nextResult: OutfitActionResult = OutfitActionResult.Success(itemCount = 1)
        val delegatedItems = mutableListOf<InventoryItem>()

        val gateway = object : InventoryItemActionGateway {
            override fun currentInventory(): InventoryState = state

            override fun currentWornWearables(): Map<WearableType, List<WornWearable>> = emptyMap()

            override fun currentWornAttachmentIds(): Set<UUID> = emptySet()

            override fun isConnected(): Boolean = connected

            override fun isOutfitMutationBusy(): Boolean = false

            override fun isInventoryLockedByRlva(): Boolean = false

            override fun rlvaAllowsRez(): Boolean = rlvaRezAllowed

            override fun rlvaAllowsShare(): Boolean = true

            override fun isSecondLifeGrid(): Boolean = true

            override fun allowNoCopyRestoreToWorld(): Boolean = false

            override fun wearItemResult(item: InventoryItem, replace: Boolean): OutfitActionResult = OutfitActionResult.Success(itemCount = 1)

            override fun rezInventoryItemResult(item: InventoryItem): OutfitActionResult {
                delegatedItems.add(item)
                return nextResult
            }

            override suspend fun renameItem(itemId: UUID, newName: String) = Unit

            override suspend fun trashItem(itemId: UUID) = Unit

            override fun pruneClipboardOnItemDeleted(itemId: UUID) = Unit

            override fun undoExecutor(): InventoryUndoExecutor = throw UnsupportedOperationException("Not used in rezItem test")
        }

        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        // Eligible object delegates to gateway.rezInventoryItemResult(item) and surfaces Success
        assertEquals(OutfitActionResult.Success(itemCount = 1), controller.rezItem(realObject))
        assertEquals(listOf(realObject), delegatedItems)

        // Eligible object link also delegates to gateway.rezInventoryItemResult(item) and surfaces Failed result
        val parcelFull = OutfitActionResult.Failed("Parcel full")
        nextResult = parcelFull
        assertEquals(parcelFull, controller.rezItem(loadedObjectLink))
        assertEquals(listOf(realObject, loadedObjectLink), delegatedItems)

        // Busy state blocks delegation
        assertTrue(controller.rezItem(realObject, isBusy = true) is OutfitActionResult.Failed)
        assertEquals(2, delegatedItems.size)

        // RLVa @rez=n blocks delegation
        rlvaRezAllowed = false
        assertTrue(controller.rezItem(realObject) is OutfitActionResult.Failed)
        assertEquals(2, delegatedItems.size)

        // Disconnected state returns NotConnected without delegating
        rlvaRezAllowed = true
        connected = false
        assertEquals(OutfitActionResult.NotConnected, controller.rezItem(realObject))
        assertEquals(2, delegatedItems.size)
    }

    @Test
    fun worldActionSheetExposesTakeCopyReturnAndConfirmedDeleteDrawer() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        // World derez, delete, and attach actions must pass the resolved linkset root ID
        assertTrue(
            "WorldActionSheet must expose world_action_attach chip calling attachWorldObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_action_attach\")") && "session.attachWorldObject(worldActionRoot.localId" in worldSrc,
        )
        assertTrue(
            "WorldActionSheet must expose world_action_take chip calling takeObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_action_take\")") && "session.takeObject(worldActionRoot.localId)" in worldSrc,
        )
        assertTrue(
            "WorldActionSheet must expose world_action_take_copy chip calling takeCopyObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_action_take_copy\")") && "session.takeCopyObject(worldActionRoot.localId)" in worldSrc,
        )
        assertTrue(
            "WorldActionSheet must expose world_action_return chip calling returnObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_action_return\")") && "session.returnObject(worldActionRoot.localId)" in worldSrc,
        )

        // Delete chip must toggle inline confirmation drawer instead of calling deleteObject immediately
        val deleteChipStart = worldSrc.indexOf("label = stringResource(R.string.world_places_action_delete)")
        assertTrue("Delete chip must exist in WorldActionSheet", deleteChipStart >= 0)
        val deleteChipEnd = worldSrc.indexOf("testTag(\"world_action_delete\")", deleteChipStart)
        assertTrue("world_action_delete tag must exist", deleteChipEnd > deleteChipStart)
        val deleteChipSnippet = worldSrc.substring(deleteChipStart, deleteChipEnd)
        assertTrue(
            "Delete chip must toggle showDeleteConfirm",
            "showDeleteConfirm = !showDeleteConfirm" in deleteChipSnippet,
        )
        assertFalse(
            "Delete chip must never call session.deleteObject on first tap",
            "session.deleteObject" in deleteChipSnippet,
        )
        assertFalse(
            "Delete chip must never dismiss WorldActionSheet on first tap",
            "onDismiss()" in deleteChipSnippet,
        )

        // Confirmation drawer actions
        assertTrue(
            "WorldActionSheet must render inline delete confirmation drawer",
            worldSrc.contains("testTag(\"world_delete_confirm_drawer\")"),
        )
        assertTrue(
            "Delete confirmation drawer must offer Move to Trash calling session.trashObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_delete_move_to_trash\")") && "session.trashObject(worldActionRoot.localId)" in worldSrc,
        )
        assertTrue(
            "Delete confirmation drawer must offer Delete Permanently calling session.deleteObject with resolved linkset root",
            worldSrc.contains("testTag(\"world_delete_permanently\")") && "session.deleteObject(worldActionRoot.localId)" in worldSrc,
        )
        assertTrue(
            "Delete confirmation drawer must offer Cancel",
            worldSrc.contains("testTag(\"world_delete_cancel\")"),
        )
    }
}
