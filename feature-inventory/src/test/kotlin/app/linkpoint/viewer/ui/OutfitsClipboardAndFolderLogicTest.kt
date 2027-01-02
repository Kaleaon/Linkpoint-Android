package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OutfitsClipboardAndFolderLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun formatWornOutfitClipboardListSortsBodyPartsThenClothingThenAttachments() {
        val wearables = listOf(
            WornWearable(
                wearableType = WearableType.JACKET,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Cyber Moto Jacket",
            ),
            WornWearable(
                wearableType = WearableType.SKIN,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Porcelain Skin",
            ),
            WornWearable(
                wearableType = WearableType.SHIRT,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Mesh Crop Top",
            ),
            WornWearable(
                wearableType = WearableType.SHAPE,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Athletic Shape",
            ),
            WornWearable(
                wearableType = WearableType.HAIR,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "",
            ),
        )
        val attachments = listOf(
            MergedWornAttachment(
                key = "a1",
                name = "Visor Shades",
                inventoryItem = null,
                detachItemId = UUID.randomUUID(),
                localId = 101L,
                attachmentPoint = 2,
                testTagId = "a1",
                isTemporary = false,
            ),
            MergedWornAttachment(
                key = "a2",
                name = "Combat Boots",
                inventoryItem = null,
                detachItemId = UUID.randomUUID(),
                localId = 102L,
                attachmentPoint = 7,
                testTagId = "a2",
                isTemporary = false,
            ),
        )

        val result = formatWornOutfitClipboardList(
            wearables = wearables,
            attachments = attachments,
            wearableFallbackLabel = { it.label },
        )

        assertEquals(7, result.itemCount)
        assertEquals(
            listOf(
                "Athletic Shape",
                "Porcelain Skin",
                "Hair",
                "Mesh Crop Top",
                "Cyber Moto Jacket",
                "Combat Boots",
                "Visor Shades",
            ).joinToString("\n"),
            result.text,
        )
    }

    @Test
    fun formatSavedOutfitClipboardListResolvesLinksExcludesFolderLinksAndSortsByCategory() {
        val outfitFolderId = UUID.randomUUID()
        val clothingFolderId = UUID.randomUUID()
        val bodyFolderId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()

        val skinTarget = InventoryItem(
            id = UUID.randomUUID(),
            parentId = bodyFolderId,
            name = "Velvet Skin",
            description = "",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            assetId = UUID.randomUUID(),
            flags = WearableType.SKIN.code,
        )
        val shapeTarget = InventoryItem(
            id = UUID.randomUUID(),
            parentId = bodyFolderId,
            name = "Tall Shape",
            description = "",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            assetId = UUID.randomUUID(),
            flags = WearableType.SHAPE.code,
        )
        val pantsTarget = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingFolderId,
            name = "Leather Pants",
            description = "",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            assetId = UUID.randomUUID(),
            flags = WearableType.PANTS.code,
        )
        val bootsTarget = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsFolderId,
            name = "Neon Boots",
            description = "",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            assetId = UUID.randomUUID(),
        )

        val outfitItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitFolderId,
                name = "Link to Boots",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 6,
                assetId = bootsTarget.id,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitFolderId,
                name = "Base Outfit Folder Link",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                invType = 8,
                assetId = outfitFolderId,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitFolderId,
                name = "Link to Pants",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                assetId = pantsTarget.id,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitFolderId,
                name = "Link to Skin",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                assetId = skinTarget.id,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitFolderId,
                name = "Link to Shape",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                assetId = shapeTarget.id,
            ),
        )

        val inv = InventoryState(
            items = mapOf(
                bodyFolderId to listOf(skinTarget, shapeTarget),
                clothingFolderId to listOf(pantsTarget),
                objectsFolderId to listOf(bootsTarget),
                outfitFolderId to outfitItems,
            ),
            loaded = setOf(bodyFolderId, clothingFolderId, objectsFolderId, outfitFolderId),
        )

        val result = formatSavedOutfitClipboardList(inv, outfitItems)
        assertEquals(4, result.itemCount)
        assertEquals(
            listOf(
                "Tall Shape",
                "Velvet Skin",
                "Leather Pants",
                "Neon Boots",
            ).joinToString("\n"),
            result.text,
        )
    }

    @Test
    fun sanitizeAndValidateOutfitFolderNameRejectsBlankAndCapsLength() {
        assertEquals(OutfitFolderNameValidation.BLANK, validateOutfitFolderName(""))
        assertEquals(OutfitFolderNameValidation.BLANK, validateOutfitFolderName("   \t\n  "))
        assertEquals(OutfitFolderNameValidation.VALID, validateOutfitFolderName("  Evening Wear  "))
        assertEquals("Evening Wear", sanitizeOutfitFolderName("  Evening Wear  "))

        val longName = "a".repeat(80)
        assertEquals(MAX_OUTFIT_FOLDER_NAME_LENGTH, sanitizeOutfitFolderName(longName).length)
    }

    @Test
    fun moveDestinationsExcludeSelfDescendantsTrashAndLibrary() {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val trashChildId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val formalCatId = UUID.randomUUID()
        val eveningCatId = UUID.randomUUID()
        val casualCatId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val nestedChildUnderOutfitId = UUID.randomUUID()

        val folders = mapOf(
            rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            trashChildId to InventoryFolder(trashChildId, trashId, "Old Outfits", -1, 1),
            libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
            myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            formalCatId to InventoryFolder(formalCatId, myOutfitsId, "Formal", -1, 1),
            eveningCatId to InventoryFolder(eveningCatId, formalCatId, "Evening", -1, 1),
            casualCatId to InventoryFolder(casualCatId, myOutfitsId, "Casual", -1, 1),
            outfitId to InventoryFolder(outfitId, formalCatId, "Gala Gown", 47, 1),
            nestedChildUnderOutfitId to InventoryFolder(nestedChildUnderOutfitId, outfitId, "Nested Sub", -1, 1),
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = folders,
        )

        // Direct validation checks
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, outfitId))
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, nestedChildUnderOutfitId))
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, trashId))
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, trashChildId))
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, libRootId))
        assertFalse(isValidOutfitMoveDestination(inv, outfitId, cofId))
        assertTrue(isValidOutfitMoveDestination(inv, outfitId, myOutfitsId))
        assertTrue(isValidOutfitMoveDestination(inv, outfitId, casualCatId))
        assertTrue(isValidOutfitMoveDestination(inv, outfitId, eveningCatId))

        // Destination builder excludes self/descendant/trash while marking current parent
        val snapshot = OutfitsInventorySnapshot(
            cofId = cofId,
            myOutfitsId = myOutfitsId,
            outfitCategoryFolders = listOf(
                OutfitCategoryFolderNode(folders[formalCatId]!!, myOutfitsId, "Formal"),
                OutfitCategoryFolderNode(folders[eveningCatId]!!, formalCatId, "Formal / Evening"),
                OutfitCategoryFolderNode(folders[casualCatId]!!, myOutfitsId, "Casual"),
                OutfitCategoryFolderNode(folders[nestedChildUnderOutfitId]!!, outfitId, "Gala Gown / Nested Sub"),
                OutfitCategoryFolderNode(folders[trashChildId]!!, trashId, "Trash / Old Outfits"),
            ),
        )

        val destinations = buildOutfitMoveDestinations(
            inv = inv,
            snapshot = snapshot,
            folderToMove = folders[outfitId]!!,
            rootLabel = "My Outfits",
        )
        val destIds = destinations.map { it.folderId }
        assertEquals(listOf(myOutfitsId, formalCatId, eveningCatId, casualCatId), destIds)
        assertTrue(destinations.first { it.folderId == formalCatId }.isCurrentParent)
        assertFalse(destinations.first { it.folderId == casualCatId }.isCurrentParent)
        assertFalse(destinations.first { it.folderId == myOutfitsId }.isCurrentParent)
    }
}
