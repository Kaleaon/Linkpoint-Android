package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AttachmentConflictCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000001001")
    private val folderId = UUID.fromString("00000000-0000-4000-8000-000000001002")

    private val objectItemId = UUID.fromString("00000000-0000-4000-8000-000000001011")
    private val objectLinkId = UUID.fromString("00000000-0000-4000-8000-000000001012")
    private val meshItemId = UUID.fromString("00000000-0000-4000-8000-000000001013")
    private val jacketItemId = UUID.fromString("00000000-0000-4000-8000-000000001014")
    private val jacketLinkId = UUID.fromString("00000000-0000-4000-8000-000000001015")

    private val objectItem = InventoryItem(
        id = objectItemId,
        parentId = folderId,
        name = "Cyber Visor",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("00000000-0000-4000-8000-000000001021"),
    )
    private val objectLink = InventoryItem(
        id = objectLinkId,
        parentId = folderId,
        name = "Cyber Visor Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 6,
        description = "",
        assetId = objectItemId,
    )
    private val meshItem = InventoryItem(
        id = meshItemId,
        parentId = folderId,
        name = "Mesh Boots",
        assetType = 49,
        invType = 6,
        description = "",
        assetId = UUID.fromString("00000000-0000-4000-8000-000000001022"),
    )
    private val jacketItem = InventoryItem(
        id = jacketItemId,
        parentId = folderId,
        name = "Denim Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 18,
        description = "",
        assetId = UUID.fromString("00000000-0000-4000-8000-000000001023"),
        flags = WearableType.JACKET.code,
    )
    private val jacketLink = InventoryItem(
        id = jacketLinkId,
        parentId = folderId,
        name = "Denim Jacket Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "",
        assetId = jacketItemId,
    )

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            folderId to InventoryFolder(folderId, rootId, "Outfits", 47, 1),
        ),
        items = mapOf(
            folderId to listOf(objectItem, objectLink, meshItem, jacketItem, jacketLink),
        ),
        loaded = setOf(rootId, folderId),
    )

    private fun noConflictPreview(item: InventoryItem, add: Boolean): AttachConflictPreview = AttachConflictPreview(
        item = item,
        resolvedTargetId = item.id,
        targetPointId = 6,
        targetPointName = "Right Hand",
        add = add,
        currentWornCount = 4,
        maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        projectedWornCount = 5,
        alreadyWorn = false,
        displacedItems = emptyList(),
        exceedsAttachmentCap = false,
    )

    private fun slotConflictPreview(item: InventoryItem): AttachConflictPreview = AttachConflictPreview(
        item = item,
        resolvedTargetId = item.id,
        targetPointId = 6,
        targetPointName = "Right Hand",
        add = false,
        currentWornCount = 4,
        maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        projectedWornCount = 4,
        alreadyWorn = false,
        displacedItems = listOf(
            OccupiedAttachmentEntry(
                itemId = UUID.fromString("00000000-0000-4000-8000-000000001099"),
                name = "Gold Watch",
            ),
        ),
        exceedsAttachmentCap = false,
    )

    private fun capConflictPreview(item: InventoryItem, add: Boolean): AttachConflictPreview = AttachConflictPreview(
        item = item,
        resolvedTargetId = item.id,
        targetPointId = 6,
        targetPointName = "Right Hand",
        add = add,
        currentWornCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        projectedWornCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS + 1,
        alreadyWorn = false,
        displacedItems = emptyList(),
        exceedsAttachmentCap = true,
    )

    @Test
    fun attachItemOpensConflictSheetBeforeMutationWhenReplacementConflictDetected() {
        var attachCalls = 0
        var conflictOpenedCalls = 0
        val statuses = mutableListOf<OutfitStatusMessage>()
        val conflict = slotConflictPreview(objectItem)

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { _, _, _ -> conflict },
            attachItemExecutor = { _, _, _ ->
                attachCalls++
                OutfitActionResult.Success()
            },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, add, _ ->
                OutfitStatusMessage(text = if (add) "Added $name" else "Wearing $name", isError = !res.isSuccess)
            },
            onStatus = statuses::add,
        )

        coordinator.attachItem(
            item = objectItem,
            add = false,
            onConflictOpened = { conflictOpenedCalls++ },
        )

        assertEquals(conflict, coordinator.pendingAttachConflict)
        assertEquals(0, attachCalls)
        assertEquals(1, conflictOpenedCalls)
        assertTrue(statuses.isEmpty())
    }

    @Test
    fun attachItemPassesAddFlagToFormatterForAddedVsWearingFeedback() {
        val statuses = mutableListOf<OutfitStatusMessage>()
        val observedFormatCalls = mutableListOf<Pair<String, Boolean>>()

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add -> noConflictPreview(item, add) },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, add, _ ->
                observedFormatCalls += name to add
                OutfitStatusMessage(text = if (add) "Added $name" else "Wearing $name", isError = !res.isSuccess)
            },
            onStatus = statuses::add,
        )

        coordinator.attachItem(item = objectItem, add = true)
        coordinator.attachItem(item = objectItem, add = false)

        assertNull(coordinator.pendingAttachConflict)
        assertEquals(listOf("Cyber Visor" to true, "Cyber Visor" to false), observedFormatCalls)
        assertEquals(listOf("Added Cyber Visor", "Wearing Cyber Visor"), statuses.map { it.text })
        assertTrue(statuses.none { it.isError })
    }

    @Test
    fun attachItemRecoversFromAttachmentLimitReachedByRecheckingPreview() {
        var previewCalls = 0
        val statuses = mutableListOf<OutfitStatusMessage>()
        val refreshedCapPreview = capConflictPreview(meshItem, add = true)

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add ->
                previewCalls++
                if (previewCalls == 1) noConflictPreview(item, add) else refreshedCapPreview
            },
            attachItemExecutor = { _, _, _ ->
                OutfitActionResult.AttachmentLimitReached(currentCount = 38, maxCount = 38)
            },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = "$name: $res", isError = !res.isSuccess) },
            onStatus = statuses::add,
        )

        coordinator.attachItem(item = meshItem, add = true)

        assertEquals(2, previewCalls)
        assertEquals(refreshedCapPreview, coordinator.pendingAttachConflict)
        assertTrue(statuses.isEmpty())
    }

    @Test
    fun attachItemEmitsCapErrorStatusWhenRefreshedPreviewDoesNotRequireResolution() {
        var previewCalls = 0
        val statuses = mutableListOf<OutfitStatusMessage>()

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add ->
                previewCalls++
                noConflictPreview(item, add)
            },
            attachItemExecutor = { _, _, _ ->
                OutfitActionResult.AttachmentLimitReached(currentCount = 38, maxCount = 38)
            },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, _, _, _ ->
                val text = (res as OutfitActionResult.AttachmentLimitReached).toUserMessage()
                OutfitStatusMessage(text = text, isError = true)
            },
            onStatus = statuses::add,
        )

        coordinator.attachItem(item = meshItem, add = true)

        assertEquals(2, previewCalls)
        assertNull(coordinator.pendingAttachConflict)
        assertEquals(1, statuses.size)
        assertTrue(statuses.single().isError)
    }

    @Test
    fun wearOrAttachItemResolvesInventoryLinksAndOpensConflictSheetForAttachableTarget() {
        var wearCalls = 0
        val previewedArgs = mutableListOf<Triple<UUID, Int, Boolean>>()
        val capConflict = capConflictPreview(objectLink, add = true)

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, pt, add ->
                previewedArgs += Triple(item.id, pt, add)
                capConflict
            },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ ->
                wearCalls++
                OutfitActionResult.Success()
            },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = name, isError = !res.isSuccess) },
            onStatus = {},
        )

        coordinator.wearOrAttachItem(item = objectLink, replace = false)

        assertEquals(listOf(Triple(objectLinkId, 0, true)), previewedArgs)
        assertEquals(capConflict, coordinator.pendingAttachConflict)
        assertEquals(0, wearCalls)
    }

    @Test
    fun wearOrAttachItemRecoversFromAttachmentLimitReachedForAttachableLink() {
        var previewCalls = 0
        var wearCalls = 0
        val statuses = mutableListOf<OutfitStatusMessage>()
        val refreshedCap = capConflictPreview(objectLink, add = false)

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add ->
                previewCalls++
                if (previewCalls == 1) noConflictPreview(item, add) else refreshedCap
            },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ ->
                wearCalls++
                OutfitActionResult.AttachmentLimitReached(currentCount = 38, maxCount = 38)
            },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = "$name: $res", isError = !res.isSuccess) },
            onStatus = statuses::add,
        )

        coordinator.wearOrAttachItem(item = objectLink, replace = true)

        assertEquals(1, wearCalls)
        assertEquals(2, previewCalls)
        assertEquals(refreshedCap, coordinator.pendingAttachConflict)
        assertTrue(statuses.isEmpty())
    }

    @Test
    fun wearOrAttachItemBypassesConflictPreviewForNonAttachableWearables() {
        var previewCalls = 0
        var wearCalls = 0
        val statuses = mutableListOf<OutfitStatusMessage>()

        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add ->
                previewCalls++
                capConflictPreview(item, add)
            },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ ->
                wearCalls++
                OutfitActionResult.Success()
            },
            formatStatus = { res, name, add, _ ->
                OutfitStatusMessage(text = if (add) "Added $name" else "Wearing $name", isError = !res.isSuccess)
            },
            onStatus = statuses::add,
        )

        coordinator.wearOrAttachItem(item = jacketLink, replace = true)

        assertEquals(0, previewCalls)
        assertEquals(1, wearCalls)
        assertNull(coordinator.pendingAttachConflict)
        assertEquals(1, statuses.size)
        assertEquals("Wearing Denim Jacket", statuses.single().text)
        assertFalse(statuses.single().isError)
    }

    @Test
    fun pickerAndConflictStateHelpersManageModalTransitions() {
        val coordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add -> noConflictPreview(item, add) },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = name, isError = !res.isSuccess) },
            onStatus = {},
        )

        assertNull(coordinator.attachPickerItem)
        assertEquals(AttachmentPointFilter.ALL, coordinator.attachPickerInitialFilter)

        coordinator.showAttachPickerForFreeSlot(objectItem)
        assertEquals(objectItem, coordinator.attachPickerItem)
        assertEquals(AttachmentPointFilter.FREE_ONLY, coordinator.attachPickerInitialFilter)

        coordinator.dismissAttachPicker()
        assertNull(coordinator.attachPickerItem)

        val preview = slotConflictPreview(objectItem)
        coordinator.updatePendingAttachConflict(preview)
        assertNotNull(coordinator.pendingAttachConflict)

        coordinator.dismissPendingAttachConflict()
        assertNull(coordinator.pendingAttachConflict)
    }

    @Test
    fun attachItemInvokesOnAttachResultOnDirectCompletionAndSkipsWhenConflictOpens() {
        val attachResults = mutableListOf<Pair<UUID, OutfitActionResult>>()
        var previewCalls = 0
        val capConflict = capConflictPreview(objectItem, add = true)

        val directSuccessCoordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add -> noConflictPreview(item, add) },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = name, isError = !res.isSuccess) },
            onStatus = {},
            onAttachResult = { item, res -> attachResults += item.id to res },
        )

        directSuccessCoordinator.attachItem(item = objectItem, add = true)

        assertEquals(1, attachResults.size)
        assertEquals(objectItemId, attachResults.single().first)
        assertTrue(attachResults.single().second is OutfitActionResult.Success)

        attachResults.clear()

        val preflightConflictCoordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { _, _, _ -> capConflict },
            attachItemExecutor = { _, _, _ -> OutfitActionResult.Success() },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = name, isError = !res.isSuccess) },
            onStatus = {},
            onAttachResult = { item, res -> attachResults += item.id to res },
        )

        preflightConflictCoordinator.attachItem(item = objectItem, add = true)

        assertEquals(capConflict, preflightConflictCoordinator.pendingAttachConflict)
        assertTrue(attachResults.isEmpty())

        val recoveryConflictCoordinator = AttachmentConflictCoordinator(
            inventoryProvider = ::sampleInventory,
            previewConflict = { item, _, add ->
                previewCalls++
                if (previewCalls == 1) noConflictPreview(item, add) else capConflict
            },
            attachItemExecutor = { _, _, _ ->
                OutfitActionResult.AttachmentLimitReached(currentCount = 38, maxCount = 38)
            },
            wearItemExecutor = { _, _ -> OutfitActionResult.Success() },
            formatStatus = { res, name, _, _ -> OutfitStatusMessage(text = name, isError = !res.isSuccess) },
            onStatus = {},
            onAttachResult = { item, res -> attachResults += item.id to res },
        )

        recoveryConflictCoordinator.attachItem(item = objectItem, add = true)

        assertEquals(capConflict, recoveryConflictCoordinator.pendingAttachConflict)
        assertTrue(attachResults.isEmpty())
    }
}
