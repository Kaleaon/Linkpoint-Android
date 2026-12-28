package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkReplacementBatch
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DuplicateAssetCopy
import app.linkpoint.viewer.data.DuplicateAssetGroup
import app.linkpoint.viewer.data.InventoryHygieneScanner
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.system.measureNanoTime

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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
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
    fun trashDuplicatesWithMultipleRetargetGroupsCallsOnReplaceLinkBatchesOnceBeforeTrash() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        val bootsId = UUID.randomUUID()
        val outfitAId = UUID.randomUUID()
        val outfitBId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        folders[bootsId] = InventoryFolder(bootsId, clothingId, "Boots", typeDefault = -1, version = 1)
        folders[outfitAId] = InventoryFolder(outfitAId, myOutfitsId, "Streetwear", typeDefault = 47, version = 1)
        folders[outfitBId] = InventoryFolder(outfitBId, myOutfitsId, "Nightlife", typeDefault = 47, version = 1)

        val jacketAsset = UUID.randomUUID()
        val keepJacket = item(parentId = jacketsId, name = "Cyber Jacket", assetId = jacketAsset, canCopy = true)
        val surplusJacket = item(parentId = receivedId, name = "Cyber Jacket", assetId = jacketAsset, canCopy = true)
        val keepJacketLinkA = item(
            parentId = outfitAId,
            name = "Cyber Jacket",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val keepJacketLinkB = item(
            parentId = outfitBId,
            name = "Cyber Jacket",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val surplusJacketLink = item(
            parentId = outfitAId,
            name = "Cyber Jacket",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusJacket.id,
        )

        val bootsAsset = UUID.randomUUID()
        val keepBoots = item(parentId = bootsId, name = "Neon Boots", assetId = bootsAsset, canCopy = true)
        val surplusBoots = item(parentId = receivedId, name = "Neon Boots", assetId = bootsAsset, canCopy = true)
        val keepBootsLinkA = item(
            parentId = outfitAId,
            name = "Neon Boots",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepBoots.id,
        )
        val keepBootsLinkB = item(
            parentId = outfitBId,
            name = "Neon Boots",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepBoots.id,
        )
        val surplusBootsLink = item(
            parentId = outfitAId,
            name = "Neon Boots",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusBoots.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                bootsId to listOf(keepBoots),
                receivedId to listOf(surplusJacket, surplusBoots),
                outfitAId to listOf(keepJacketLinkA, surplusJacketLink, keepBootsLinkA, surplusBootsLink),
                outfitBId to listOf(keepJacketLinkB, keepBootsLinkB),
            ),
            loaded = folders.keys.toSet(),
        )

        val callOrder = mutableListOf<String>()
        val capturedBatchCalls = mutableListOf<List<LinkReplacementBatch>>()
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
                    onTrashTargetsWithUndo = { _, itemIds ->
                        callOrder += "trash"
                        trashedItems += itemIds
                    },
                    onReplaceLinkBatches = { batches ->
                        callOrder += "replaceBatches:${batches.size}"
                        capturedBatchCalls += batches
                        LinkBulkOperationResult(
                            succeededCount = batches.sumOf { it.links.size },
                            skippedCount = 0,
                            failedCount = 0,
                            cancelled = false,
                            affectedFolderIds = setOf(outfitAId),
                        )
                    },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("replaceBatches:2", "trash"), callOrder)
        assertEquals(1, capturedBatchCalls.size)
        val batches = capturedBatchCalls.single()
        assertEquals(2, batches.size)
        assertEquals(
            mapOf(
                keepJacket.id to listOf(surplusJacketLink.id),
                keepBoots.id to listOf(surplusBootsLink.id),
            ),
            batches.associate { batch -> batch.replacementTarget.id to batch.links.map { it.id } },
        )
        assertEquals(setOf(surplusJacket.id, surplusBoots.id), trashedItems.toSet())
    }

    @Test
    fun hygieneSheetInLcarsRendersTitledChromeBadgesAndSegmentedTabsWithTabSwitchAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val folders = baseFolders()
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys.toSet(),
        )
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = lcarsLayout,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    InventoryHygieneSheet(
                        host = host,
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onDismiss = { dismissed = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // Titled sheet chrome preserves root tag, findings badge in headerActions, and close button.
        composeRule.onNodeWithTag("inventory_hygiene_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_findings_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_close_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // All 5 tabs expose Role.Tab, >= 48dp touch targets, and selection semantics.
        composeRule.onNodeWithTag("inventory_hygiene_tab_row").assertIsDisplayed()
        for (tab in InventoryHygieneTab.entries) {
            val node = composeRule.onNodeWithTag(tab.testTag)
            node.performScrollTo()
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            node.assertHeightIsAtLeast(48.dp)
        }
        composeRule.onNodeWithTag("inventory_hygiene_tab_duplicates").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performScrollTo().assertIsNotSelected()

        // Switching tabs updates selection semantics and plays UiInteractionSound.TAB_SWITCH.
        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").assertIsSelected()
        composeRule.onNodeWithTag("inventory_hygiene_tab_duplicates").assertIsNotSelected()
        assertTrue(
            "Expected UiInteractionSound.TAB_SWITCH on tab change, got $capturedSounds",
            UiInteractionSound.TAB_SWITCH in capturedSounds,
        )

        // Close button invokes onDismiss.
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun hygieneSheetAdaptsToPipBoyThemeAndKeepsTabsAccessible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val folders = baseFolders()
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys.toSet(),
        )
        val pipBoyLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.PIP_BOY }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = pipBoyLayout,
            ) {
                InventoryHygieneSheet(
                    host = host,
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    isConnected = true,
                    isMutationBusy = false,
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_tab_demos")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_tab_demos").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopPostureUsesBottomSheetAndPreservesVirtualizedListViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folders = baseFolders()
        val itemsByFolder = linkedMapOf<UUID, MutableList<InventoryItem>>()
        repeat(8) { idx ->
            val assetId = UUID.randomUUID()
            val first = item(parentId = clothingId, name = "Duplicate Jacket $idx", assetId = assetId)
            val second = item(parentId = receivedId, name = "Duplicate Jacket $idx", assetId = assetId)
            itemsByFolder.getOrPut(clothingId) { mutableListOf() }.add(first)
            itemsByFolder.getOrPut(receivedId) { mutableListOf() }.add(second)
        }
        val unloadedFolderId = UUID.randomUUID()
        folders[unloadedFolderId] = InventoryFolder(unloadedFolderId, objectsId, "Pending Box", typeDefault = -1, version = 1)
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = itemsByFolder,
            loaded = folders.keys - unloadedFolderId,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 400, right = 600, bottom = 420),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    InventoryHygieneSheet(
                        host = app.host,
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = 8, totalFolders = 9),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("inventory_hygiene_list")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // Lower safe pane is 380dp (< 480dp), so CONTENT_READER falls back to full-width BOTTOM_SHEET
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertDoesNotExist()

        // Virtualized findings list gets generous height (>= 180dp) with only header + tabs pinned
        val listBounds = composeRule.onNodeWithTag("inventory_hygiene_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected virtualized findings list to have >= 180dp visible height in tabletop posture, got ${listBounds.height}",
            listBounds.height.value >= 180f,
        )

        // Crawl banner is at the top of the LazyColumn and action footer is reachable by scrolling
        val _ = composeRule.onNodeWithTag("inventory_hygiene_scan_remaining_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_hygiene_list")
            .performScrollToNode(hasTestTag("inventory_hygiene_trash_duplicates_btn"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsDisplayed()
    }

    @Test
    fun buildDuplicateRetargetBatchesMatchesFindAllLinksAndDeduplicatesChainedLinks() {
        val folders = baseFolders()
        val outfitId = UUID.randomUUID()
        val libSubId = UUID.randomUUID()
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Cyber", typeDefault = 47, version = 1)
        folders[libSubId] = InventoryFolder(libSubId, libraryRootId, "Starter", typeDefault = -1, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepCopy = item(parentId = clothingId, name = "Visor", assetId = sharedAsset)
        val surplusCopyA = item(parentId = receivedId, name = "Visor A", assetId = sharedAsset)
        val surplusCopyB = item(parentId = objectsId, name = "Visor B", assetId = sharedAsset)

        val directLinkA = item(
            parentId = outfitId,
            name = "Visor Direct A",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopyA.id,
        )
        val chainedLinkA = item(
            parentId = objectsId,
            name = "Visor Chained A",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = directLinkA.id,
        )
        val directLinkB = item(
            parentId = outfitId,
            name = "Visor Direct B",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopyB.id,
        )
        val cofLink = item(
            parentId = cofId,
            name = "Visor COF",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopyA.id,
        )
        val libLink = item(
            parentId = libSubId,
            name = "Visor Lib",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopyA.id,
        )
        val trashLink = item(
            parentId = trashId,
            name = "Visor Trash",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusCopyA.id,
        )
        val folderLink = item(
            parentId = outfitId,
            name = "Visor Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
            assetId = surplusCopyA.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(keepCopy),
                receivedId to listOf(surplusCopyA),
                objectsId to listOf(surplusCopyB, chainedLinkA),
                outfitId to listOf(directLinkA, directLinkB, folderLink),
                cofId to listOf(cofLink),
                libSubId to listOf(libLink),
                trashId to listOf(trashLink),
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
        val selectedIds = setOf(surplusCopyA.id, surplusCopyB.id)
        val actualBatches = buildDuplicateRetargetBatches(
            inv = state,
            groups = report.duplicateGroups,
            selectedIds = selectedIds,
        )

        // Compare against reference InventoryLinkScanner.findAllLinks semantics.
        val expectedLinkIds = selectedIds.flatMap { targetId ->
            InventoryLinkScanner.findAllLinks(state, targetId)
                .filter { it.isMutableInBulk && it.linkItem.assetType == InventoryLinkScanner.ASSET_LINK }
                .map { it.linkItem.id }
        }.toSet()

        assertEquals(1, actualBatches.size)
        val batch = actualBatches.single()
        assertEquals(keepCopy.id, batch.replacementTarget.id)
        assertEquals(expectedLinkIds, batch.links.map { it.id }.toSet())
        assertEquals(setOf(directLinkA.id, chainedLinkA.id, directLinkB.id), batch.links.map { it.id }.toSet())

        // Verify cross-copy deduplication when the same link appears on multiple selected copies in a group.
        val sharedGroup = DuplicateAssetGroup(
            assetId = sharedAsset,
            displayName = keepCopy.name,
            assetType = keepCopy.assetType,
            copies = listOf(
                DuplicateAssetCopy(
                    item = keepCopy,
                    folderBreadcrumb = "Clothing",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 0,
                    outfitLinkCount = 0,
                    isRecommendedKeep = true,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = false,
                ),
                DuplicateAssetCopy(
                    item = surplusCopyA,
                    folderBreadcrumb = "Received Items",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 2,
                    outfitLinkCount = 1,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                    retargetableLinks = listOf(directLinkA, chainedLinkA),
                ),
                DuplicateAssetCopy(
                    item = surplusCopyB,
                    folderBreadcrumb = "Objects",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 2,
                    outfitLinkCount = 1,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                    retargetableLinks = listOf(chainedLinkA, directLinkB),
                ),
            ),
            recommendedKeepItemId = keepCopy.id,
            defaultSurplusItemIds = listOf(surplusCopyA.id, surplusCopyB.id),
        )
        val dedupedBatches = buildDuplicateRetargetBatches(
            inv = state,
            groups = listOf(sharedGroup),
            selectedIds = selectedIds,
        )
        assertEquals(1, dedupedBatches.size)
        assertEquals(
            listOf(directLinkA.id, chainedLinkA.id, directLinkB.id),
            dedupedBatches.single().links.map { it.id },
        )
    }

    @Test
    fun buildDuplicateRetargetBatchesScalesLinearlyOnLargeInventory() {
        val folders = baseFolders()
        val outfitId = UUID.randomUUID()
        val bulkFolderId = UUID.randomUUID()
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Bulk Outfits", typeDefault = 47, version = 1)
        folders[bulkFolderId] = InventoryFolder(bulkFolderId, objectsId, "Bulk Storage", typeDefault = -1, version = 1)

        val duplicateGroupCount = 100
        val totalItemTarget = 50_000
        val clothingItems = ArrayList<InventoryItem>(duplicateGroupCount)
        val receivedItems = ArrayList<InventoryItem>(duplicateGroupCount)
        val outfitLinks = ArrayList<InventoryItem>(duplicateGroupCount)
        val selectedSurplusIds = HashSet<UUID>(duplicateGroupCount)

        for (i in 0 until duplicateGroupCount) {
            val sharedAsset = UUID.randomUUID()
            val keepCopy = item(parentId = clothingId, name = "Jacket $i", assetId = sharedAsset)
            val surplusCopy = item(parentId = receivedId, name = "Jacket $i Copy", assetId = sharedAsset)
            val linkToSurplus = item(
                parentId = outfitId,
                name = "Jacket $i Link",
                assetType = InventoryLinkScanner.ASSET_LINK,
                assetId = surplusCopy.id,
            )
            // Keep copy gets 2 links so surplusCopy is auto-selected for trash while still having a link.
            val keepLink1 = item(
                parentId = outfitId,
                name = "Jacket $i Keep Link 1",
                assetType = InventoryLinkScanner.ASSET_LINK,
                assetId = keepCopy.id,
            )
            val keepLink2 = item(
                parentId = outfitId,
                name = "Jacket $i Keep Link 2",
                assetType = InventoryLinkScanner.ASSET_LINK,
                assetId = keepCopy.id,
            )
            val _ = clothingItems.add(keepCopy)
            val _ = receivedItems.add(surplusCopy)
            val _ = outfitLinks.add(linkToSurplus)
            val _ = outfitLinks.add(keepLink1)
            val _ = outfitLinks.add(keepLink2)
            val _ = selectedSurplusIds.add(surplusCopy.id)
        }

        val fillerCount = totalItemTarget - clothingItems.size - receivedItems.size - outfitLinks.size
        val fillerItems = ArrayList<InventoryItem>(fillerCount)
        for (i in 0 until fillerCount) {
            val _ = fillerItems.add(item(parentId = bulkFolderId, name = "Filler $i"))
        }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to clothingItems,
                receivedId to receivedItems,
                outfitId to outfitLinks,
                bulkFolderId to fillerItems,
            ),
            loaded = folders.keys.toSet(),
        )

        val report = InventoryHygieneScanner.scan(state = state, isCrawlComplete = true)
        assertEquals(duplicateGroupCount, report.duplicateGroups.size)

        // Warmup call to exclude JIT overhead.
        val warmup = buildDuplicateRetargetBatches(
            inv = state,
            groups = report.duplicateGroups,
            selectedIds = selectedSurplusIds,
        )
        assertEquals(duplicateGroupCount, warmup.size)

        var batches: List<DuplicateLinkRetargetBatch> = emptyList()
        val elapsedNs = measureNanoTime {
            batches = buildDuplicateRetargetBatches(
                inv = state,
                groups = report.duplicateGroups,
                selectedIds = selectedSurplusIds,
            )
        }
        val elapsedMs = elapsedNs / 1_000_000.0

        assertEquals(duplicateGroupCount, batches.size)
        assertEquals(duplicateGroupCount, batches.sumOf { it.links.size })
        assertTrue(
            "Expected O(G + M) retarget batch build on 50k inventory to finish well under 250ms, took ${elapsedMs}ms",
            elapsedMs < 250.0,
        )
    }
}
