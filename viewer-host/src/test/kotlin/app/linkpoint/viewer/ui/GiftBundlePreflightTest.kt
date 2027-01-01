package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class GiftBundlePreflightTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val giftSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val noCopyFolderId = UUID.fromString("00000000-0000-4000-8000-000000000011")
    private val unloadedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000012")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    private val copyableItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = objectsId,
        name = "Mesh Tea Set",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Copy + Transfer",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000001"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
    )

    private val noCopyItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = objectsId,
        name = "Rare Collector Key",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Transfer only",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000002"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_TRANSFER,
    )

    private val noTransferItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = objectsId,
        name = "Personal HUD",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "No Transfer",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000003"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_COPY,
    )

    private val wornNoCopyItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000004"),
        parentId = objectsId,
        name = "Worn Locket",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Worn no-copy",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000004"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_TRANSFER,
    )

    private val linkItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000005"),
        parentId = objectsId,
        name = "Linked Lamp",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 6,
        description = "Link",
        assetId = copyableItem.id,
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
    )

    private val nestedCopyItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000006"),
        parentId = giftSubfolderId,
        name = "Gift Ribbon",
        assetType = InventoryActionLogic.ASSET_TEXTURE,
        invType = 0,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000006"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
    )

    private val nestedNoCopyItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000007"),
        parentId = noCopyFolderId,
        name = "Heirloom Token",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000007"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_TRANSFER,
    )

    private val giftSubfolder = InventoryFolder(giftSubfolderId, objectsId, "Tea Accessories", -1, 1)
    private val noCopyFolder = InventoryFolder(noCopyFolderId, objectsId, "Heirlooms", -1, 1)
    private val unloadedFolder = InventoryFolder(unloadedFolderId, objectsId, "Mystery Box", -1, 1)

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            giftSubfolderId to giftSubfolder,
            noCopyFolderId to noCopyFolder,
            unloadedFolderId to unloadedFolder,
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        ),
        items = linkedMapOf(
            objectsId to listOf(copyableItem, noCopyItem, noTransferItem, wornNoCopyItem, linkItem),
            giftSubfolderId to listOf(nestedCopyItem),
            noCopyFolderId to listOf(nestedNoCopyItem),
        ),
        loaded = setOf(rootId, objectsId, giftSubfolderId, noCopyFolderId, trashId, currentOutfitId),
    )

    @Test
    fun resolveGiftBundlePreflightPartitionsCopyableNoCopyAndBlockedTargets() {
        val state = sampleState()
        val targets = listOf(
            InventoryTarget.Item(copyableItem),
            InventoryTarget.Item(noCopyItem),
            InventoryTarget.Item(noTransferItem),
            InventoryTarget.Item(wornNoCopyItem),
            InventoryTarget.Item(linkItem),
            InventoryTarget.Folder(giftSubfolder),
            InventoryTarget.Folder(noCopyFolder),
        )

        val result = InventoryActionLogic.resolveGiftBundlePreflight(
            state = state,
            targets = targets,
            activeWornItemIds = setOf(wornNoCopyItem.id),
        )

        assertFalse(result.rlvaRestricted)
        assertEquals(7, result.entries.size)
        assertEquals(
            setOf(copyableItem.id, giftSubfolderId),
            result.copyableEntries.map { it.target.id }.toSet(),
        )
        assertEquals(
            setOf(noCopyItem.id, noCopyFolderId),
            result.noCopyEntries.map { it.target.id }.toSet(),
        )
        assertEquals(
            mapOf(
                noTransferItem.id to InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM,
                wornNoCopyItem.id to InventoryShareBlockedReason.WORN_NO_COPY_ITEM,
                linkItem.id to InventoryShareBlockedReason.LINK_ITEM,
            ),
            result.blockedEntries.associate { it.target.id to it.blockedReason },
        )
        assertTrue(result.shareableEntries.all { it.blockedReason == null })
    }

    @Test
    fun resolveGiftBundlePreflightFlagsUnloadedFoldersAndRlvaRestriction() {
        val state = sampleState()
        val targets = listOf(
            InventoryTarget.Item(copyableItem),
            InventoryTarget.Folder(unloadedFolder),
        )

        val unloadedResult = InventoryActionLogic.resolveGiftBundlePreflight(
            state = state,
            targets = targets,
        )
        assertTrue(unloadedResult.hasUnloadedSubtree)
        assertEquals(listOf(unloadedFolderId), unloadedResult.unloadedFolderIds)

        val rlvaResult = InventoryActionLogic.resolveGiftBundlePreflight(
            state = state,
            targets = targets,
            rlvaAllowsShare = false,
        )
        assertTrue(rlvaResult.rlvaRestricted)
        assertTrue(rlvaResult.shareableEntries.isEmpty())
        assertTrue(rlvaResult.blockedEntries.all { it.blockedReason == InventoryShareBlockedReason.RLVA_RESTRICTED })
    }

    @Test
    fun bulkCapabilitiesSetsCanShareAnyForMixedSelectionWhilePreservingCanShare() {
        val state = sampleState()
        val mixedTargets = listOf(
            InventoryTarget.Item(copyableItem),
            InventoryTarget.Item(noTransferItem),
        )

        val mixedCaps = InventoryActionLogic.bulkCapabilitiesFor(state, mixedTargets)
        assertFalse("canShare remains strict all-target intersection", mixedCaps.canShare)
        assertTrue("canShareAny opens Gift Bundle Composer when at least one item is shareable", mixedCaps.canShareAny)

        val allBlockedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state,
            listOf(InventoryTarget.Item(noTransferItem), InventoryTarget.Item(linkItem)),
        )
        assertFalse(allBlockedCaps.canShare)
        assertFalse(allBlockedCaps.canShareAny)

        val rlvaBlockedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state,
            mixedTargets,
            rlvaAllowsShare = false,
        )
        assertFalse(rlvaBlockedCaps.canShare)
        assertFalse(rlvaBlockedCaps.canShareAny)
        assertNull(
            InventoryActionLogic.resolveGiftBundlePreflight(state, listOf(InventoryTarget.Item(copyableItem)))
                .entries.single().blockedReason,
        )
    }
}
