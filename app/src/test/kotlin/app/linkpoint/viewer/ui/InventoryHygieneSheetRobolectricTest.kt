package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.InventoryHygieneScanLimits
import app.linkpoint.viewer.data.InventoryHygieneScanner
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class InventoryHygieneSheetRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val libraryRootId = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val clothingId = UUID.fromString("00000000-0000-0000-0000-000000000010")
    private val objectsId = UUID.fromString("00000000-0000-0000-0000-000000000011")
    private val receivedId = UUID.fromString("00000000-0000-0000-0000-000000000012")
    private val myOutfitsId = UUID.fromString("00000000-0000-0000-0000-000000000013")
    private val cofId = UUID.fromString("00000000-0000-0000-0000-000000000014")
    private val trashId = UUID.fromString("00000000-0000-0000-0000-000000000015")

    private fun baseFolders(): LinkedHashMap<UUID, InventoryFolder> = linkedMapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
        libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
        clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
        objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
        receivedId to InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 52, version = 1),
        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", typeDefault = 48, version = 1),
        cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
        trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
    )

    private fun item(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        assetType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        canCopy: Boolean = true,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = assetId,
        ownerMask = if (canCopy) InventoryItem.PERM_ALL else (InventoryItem.PERM_ALL and InventoryItem.PERM_COPY.inv()),
    )

    @Test
    fun duplicatesTabShowsKeepAndNoCopyGuardsAndConfirmsTrash() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Streetwear", typeDefault = 47, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepJacket = item(parentId = jacketsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val surplusJacket = item(parentId = receivedId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val noCopyJacket = item(parentId = objectsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = false)
        val outfitLink = item(
            parentId = outfitId,
            name = "Cyber Jacket",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                receivedId to listOf(surplusJacket),
                objectsId to listOf(noCopyJacket),
                outfitId to listOf(outfitLink),
            ),
            loaded = folders.keys.toSet(),
        )

        val trashedItems = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, itemIds -> trashedItems += itemIds },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_dup_group_$sharedAsset").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_dup_copy_locked_${noCopyJacket.id}").assertIsDisplayed()
        composeRule.onNodeWithText("No Copy · Protected").assertIsDisplayed()
        composeRule.onNodeWithText("Keep · 1 outfit link").assertIsDisplayed()

        // Only surplusJacket is auto-selected; confirm trash moves it.
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(surplusJacket.id), trashedItems)
    }

    @Test
    fun incompleteCrawlBannerTriggersScanAndBlocksEmptyFolderSweep() {
        val folders = baseFolders()
        val unloadedFolderId = UUID.randomUUID()
        folders[unloadedFolderId] = InventoryFolder(unloadedFolderId, objectsId, "Unloaded Box", typeDefault = -1, version = 1)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys - unloadedFolderId,
        )

        var crawlTriggered = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = 7, totalFolders = 8),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = { crawlTriggered = true },
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_scan_remaining_btn").assertIsDisplayed().performClick()
        assertTrue(crawlTriggered)

        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_empty_blocked_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_trash_empty_btn").assertDoesNotExist()
    }

    @Test
    fun folderBloatTabJumpsToSelectedFolderOnTap() {
        val folders = baseFolders()
        val megaId = UUID.randomUUID()
        folders[megaId] = InventoryFolder(megaId, objectsId, "Mega Props", typeDefault = -1, version = 1)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                megaId to listOf(
                    item(parentId = megaId, name = "Chair 1"),
                    item(parentId = megaId, name = "Chair 2"),
                ),
            ),
            loaded = folders.keys.toSet(),
        )

        var jumpedFolder: InventoryFolder? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = { jumpedFolder = it },
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_tab_bloat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_bloat_row_$megaId").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(megaId, jumpedFolder?.id)
    }

    @Test
    fun rapidCrawlEmissionsDebounceAndTriggerFinalScanOnCompletion() {
        val folders = baseFolders()
        val waveFolder1 = UUID.randomUUID()
        val waveFolder2 = UUID.randomUUID()
        val waveFolder3 = UUID.randomUUID()
        folders[waveFolder1] = InventoryFolder(waveFolder1, objectsId, "Wave 1", typeDefault = -1, version = 1)
        folders[waveFolder2] = InventoryFolder(waveFolder2, objectsId, "Wave 2", typeDefault = -1, version = 1)
        folders[waveFolder3] = InventoryFolder(waveFolder3, objectsId, "Wave 3", typeDefault = -1, version = 1)

        val baseLoaded = baseFolders().keys.toSet()
        var currentInv by mutableStateOf(
            InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = folders,
                items = emptyMap(),
                loaded = baseLoaded,
            ),
        )
        var currentProgress by mutableStateOf(
            InventoryCrawlProgress(isCrawling = true, loadedFolders = baseLoaded.size, totalFolders = folders.size),
        )

        val scanCalls = AtomicInteger(0)
        val completedScans = mutableListOf<Boolean>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = currentInv,
                    crawlProgress = currentProgress,
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                    crawlScanDebounceMs = 500L,
                    scanner = { state, isCrawlComplete, wornIds, limits, checkCancelled ->
                        val _ = scanCalls.incrementAndGet()
                        completedScans += isCrawlComplete
                        InventoryHygieneScanner.scan(
                            state = state,
                            isCrawlComplete = isCrawlComplete,
                            activeWornItemIds = wornIds,
                            limits = limits,
                            checkCancelled = checkCancelled,
                        )
                    },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        // Initial sheet open runs immediately even while crawl is active.
        assertEquals(1, scanCalls.get())

        // Rapid wave emissions within the 500 ms debounce window must not start extra scans.
        currentInv = currentInv.copy(loaded = baseLoaded + waveFolder1)
        currentProgress = InventoryCrawlProgress(isCrawling = true, loadedFolders = baseLoaded.size + 1, totalFolders = folders.size)
        composeRule.mainClock.advanceTimeBy(100L)

        currentInv = currentInv.copy(loaded = baseLoaded + waveFolder1 + waveFolder2)
        currentProgress = InventoryCrawlProgress(isCrawling = true, loadedFolders = baseLoaded.size + 2, totalFolders = folders.size)
        composeRule.mainClock.advanceTimeBy(100L)

        currentInv = currentInv.copy(
            items = mapOf(waveFolder1 to listOf(item(parentId = waveFolder1, name = "Wave Prop"))),
            loaded = baseLoaded + waveFolder1 + waveFolder2,
        )
        composeRule.mainClock.advanceTimeBy(100L)
        assertEquals("Rapid waves during active crawl should debounce without invoking scan", 1, scanCalls.get())

        // When the crawl completes, the final scan runs immediately without waiting for debounce.
        currentInv = currentInv.copy(loaded = folders.keys.toSet())
        currentProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = folders.size, totalFolders = folders.size)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        assertEquals(2, scanCalls.get())
        assertEquals(listOf(false, true), completedScans)
    }

    @Test
    fun removingDuplicateGroupPrunesInitializedAssetHistory() {
        val folders = baseFolders()
        val sharedAsset = UUID.randomUUID()
        val copy1 = item(parentId = clothingId, name = "Neon Boots", assetId = sharedAsset)
        val copy2 = item(parentId = receivedId, name = "Neon Boots", assetId = sharedAsset)

        val stateWithDup = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(copy1),
                receivedId to listOf(copy2),
            ),
            loaded = folders.keys.toSet(),
        )
        val stateWithoutDup = stateWithDup.copy(
            items = mapOf(clothingId to listOf(copy1)),
        )

        var currentInv by mutableStateOf(stateWithDup)
        val trashedItems = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = currentInv,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, itemIds -> trashedItems += itemIds },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        // Uncheck the auto-selected surplus copy while the group is present.
        composeRule.onNodeWithTag("inventory_hygiene_dup_copy_${copy2.id}").performClick()
        composeRule.waitForIdle()

        // Remove the duplicate group so its asset ID is pruned from initializedDuplicateGroupAssets.
        currentInv = stateWithoutDup
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_duplicates_empty").assertIsDisplayed()

        // Reintroduce the same duplicate asset: since it was pruned, its surplus copy is auto-selected again.
        currentInv = stateWithDup
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(copy2.id), trashedItems)
    }

    @Test
    fun truncatedResultsShowNoticeAndExactTotalFindingsBadge() {
        val folders = baseFolders()
        val dupItems = ArrayList<InventoryItem>()
        repeat(4) { idx ->
            val assetId = UUID.randomUUID()
            dupItems += item(parentId = clothingId, name = "Shirt $idx A", assetId = assetId)
            dupItems += item(parentId = receivedId, name = "Shirt $idx B", assetId = assetId)
        }
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(clothingId to dupItems),
            loaded = folders.keys.toSet(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                    scanLimits = InventoryHygieneScanLimits(duplicateGroupsLimit = 2),
                )
            }
        }
        composeRule.waitForIdle()

        // Header badge reflects all 4 surplus duplicates, while the list shows the truncation notice for 2 of 4 groups.
        composeRule.onNodeWithTag("inventory_hygiene_findings_badge").assertTextContains("4", substring = true)
        composeRule.onNodeWithTag("inventory_hygiene_duplicates_truncated_notice").assertIsDisplayed()
        composeRule.onNodeWithText("Showing top 2 of 4 findings").assertIsDisplayed()
    }
}
