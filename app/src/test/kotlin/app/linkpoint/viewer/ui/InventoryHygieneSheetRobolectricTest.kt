package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.viewer.data.InventoryHygieneScanLimits
import app.linkpoint.viewer.data.InventoryHygieneScanner
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
class InventoryHygieneSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun collectDescendants(node: SemanticsNode): List<SemanticsNode> {
        val result = ArrayList<SemanticsNode>()
        fun visit(current: SemanticsNode) {
            for (child in current.children) {
                val _ = result.add(child)
                visit(child)
            }
        }
        visit(node)
        return result
    }

    private fun countToggleableNodes(root: SemanticsNode): Int {
        val all = listOf(root) + collectDescendants(root)
        return all.count { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
    }

    @Test
    fun mergedCheckboxRowsExposeSingleToggleableNodeAndHeading() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val emptyFolderId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Streetwear", typeDefault = 47, version = 1)
        folders[emptyFolderId] = InventoryFolder(emptyFolderId, objectsId, "Old Empty Box", typeDefault = -1, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepJacket = item(parentId = jacketsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val surplusJacket = item(parentId = receivedId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val noCopyJacket = item(parentId = objectsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = false)
        val keepOutfitLink1 = item(
            parentId = outfitId,
            name = "Cyber Jacket",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val keepOutfitLink2 = item(
            parentId = outfitId,
            name = "Cyber Jacket Alt",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val surplusOutfitLink = item(
            parentId = outfitId,
            name = "Cyber Jacket Surplus Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusJacket.id,
        )
        val demoItem = item(parentId = objectsId, name = "Neon Boots DEMO")
        val wornDemoItem = item(parentId = clothingId, name = "Worn Boots DEMO")

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                receivedId to listOf(surplusJacket),
                objectsId to listOf(noCopyJacket, demoItem),
                clothingId to listOf(wornDemoItem),
                outfitId to listOf(keepOutfitLink1, keepOutfitLink2, surplusOutfitLink),
            ),
            loaded = folders.keys.toSet(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    activeWornItemIds = setOf(wornDemoItem.id),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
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

        // DuplicateAssetGroupCard title exposes Heading semantics.
        composeRule.onNodeWithText("Cyber Jacket", substring = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // DuplicateCopyRow exposes Role.Checkbox + ToggleableState on one node with no separate checkbox child.
        val dupTag = "inventory_hygiene_dup_copy_${surplusJacket.id}"
        composeRule.onNodeWithTag(dupTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        assertEquals(1, countToggleableNodes(composeRule.onNodeWithTag(dupTag, useUnmergedTree = true).fetchSemanticsNode()))

        composeRule.onNodeWithTag(dupTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(dupTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Re-select surplusJacket so TrashDuplicates confirmation dialog shows retarget links checkbox row.
        composeRule.onNodeWithTag(dupTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(dupTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Locked duplicate copy stays non-toggleable.
        val lockedDupNode = composeRule
            .onNodeWithTag("inventory_hygiene_dup_copy_locked_${noCopyJacket.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals(0, countToggleableNodes(lockedDupNode))

        // Retarget links checkbox row in TrashDuplicates confirmation dialog is a single merged toggleable node.
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        assertEquals(
            1,
            countToggleableNodes(
                composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row", useUnmergedTree = true)
                    .fetchSemanticsNode(),
            ),
        )
        composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        composeRule.onNodeWithTag("inventory_hygiene_confirm_cancel").performClick()
        composeRule.waitForIdle()

        // EmptyFolderHygieneRow exposes a single merged Role.Checkbox toggleable node.
        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performClick()
        composeRule.waitForIdle()
        val emptyCardTag = "inventory_hygiene_empty_row_$emptyFolderId"
        val emptyCardUnmerged = composeRule.onNodeWithTag(emptyCardTag, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(1, countToggleableNodes(emptyCardUnmerged))
        val emptyToggleNode = (listOf(emptyCardUnmerged) + collectDescendants(emptyCardUnmerged))
            .single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        assertEquals(Role.Checkbox, emptyToggleNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.On, emptyToggleNode.config.getOrNull(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Old Empty Box", substring = true).performClick()
        composeRule.waitForIdle()
        val emptyToggleAfter = (
            listOf(composeRule.onNodeWithTag(emptyCardTag, useUnmergedTree = true).fetchSemanticsNode()) +
                collectDescendants(composeRule.onNodeWithTag(emptyCardTag, useUnmergedTree = true).fetchSemanticsNode())
            ).single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        assertEquals(ToggleableState.Off, emptyToggleAfter.config.getOrNull(SemanticsProperties.ToggleableState))

        // DemoHygieneRow exposes a single merged Role.Checkbox toggleable node; locked demo stays non-toggleable.
        composeRule.onNodeWithTag("inventory_hygiene_tab_demos").performClick()
        composeRule.waitForIdle()
        val demoCardTag = "inventory_hygiene_demo_row_${demoItem.id}"
        val demoCardUnmerged = composeRule.onNodeWithTag(demoCardTag, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(1, countToggleableNodes(demoCardUnmerged))
        val demoToggleNode = (listOf(demoCardUnmerged) + collectDescendants(demoCardUnmerged))
            .single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        assertEquals(Role.Checkbox, demoToggleNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, demoToggleNode.config.getOrNull(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Neon Boots DEMO", substring = true).performClick()
        composeRule.waitForIdle()
        val demoToggleAfter = (
            listOf(composeRule.onNodeWithTag(demoCardTag, useUnmergedTree = true).fetchSemanticsNode()) +
                collectDescendants(composeRule.onNodeWithTag(demoCardTag, useUnmergedTree = true).fetchSemanticsNode())
            ).single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        assertEquals(ToggleableState.On, demoToggleAfter.config.getOrNull(SemanticsProperties.ToggleableState))

        val lockedDemoUnmerged = composeRule
            .onNodeWithTag("inventory_hygiene_demo_row_${wornDemoItem.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals(0, countToggleableNodes(lockedDemoUnmerged))
    }

    @Test
    fun brokenLinkRowExposesEntityScopedCheckboxAndJumpLabels() {
        val folders = baseFolders()
        val namedBrokenLink = item(
            parentId = objectsId,
            name = "Broken Dress Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val blankNameBrokenLink = item(
            parentId = objectsId,
            name = "",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val cofBrokenLink = item(
            parentId = cofId,
            name = "Protected COF Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                objectsId to listOf(namedBrokenLink, blankNameBrokenLink),
                cofId to listOf(cofBrokenLink),
            ),
            loaded = folders.keys.toSet(),
        )

        var jumpedItem: InventoryItem? = null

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
                    onJumpToItem = { jumpedItem = it },
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performClick()
        composeRule.waitForIdle()

        // Named broken link checkbox has entity-scoped label and toggles independently.
        val namedCheckbox = composeRule.onNodeWithContentDescription("Select, Broken Dress Link")
        namedCheckbox
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .performClick()
        composeRule.waitForIdle()
        namedCheckbox.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Blank-name broken link checkbox falls back to folderBreadcrumb.
        val blankRowNode = composeRule
            .onNodeWithTag("inventory_hygiene_broken_row_${blankNameBrokenLink.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        val blankCheckboxNode = collectDescendants(blankRowNode)
            .single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        val blankCheckboxLabel = blankCheckboxNode.config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected fallback Select label containing Objects, got: $blankCheckboxLabel", blankCheckboxLabel.startsWith("Select, ") && blankCheckboxLabel.contains("Objects"))

        // Jump buttons expose entity-scoped labels.
        composeRule.onNodeWithTag("inventory_hygiene_broken_jump_${namedBrokenLink.id}")
            .assertContentDescriptionEquals("Jump to item in inventory, Broken Dress Link")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(namedBrokenLink.id, jumpedItem?.id)

        val blankJumpNode = composeRule
            .onNodeWithTag("inventory_hygiene_broken_jump_${blankNameBrokenLink.id}")
            .fetchSemanticsNode()
        val blankJumpLabel = blankJumpNode.config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected fallback jump label containing Objects, got: $blankJumpLabel",
            blankJumpLabel.startsWith("Jump to item in inventory, ") && blankJumpLabel.contains("Objects"),
        )

        // Protected COF broken link stays non-toggleable.
        val cofRowNode = composeRule
            .onNodeWithTag("inventory_hygiene_broken_row_${cofBrokenLink.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals(0, countToggleableNodes(cofRowNode))
    }

    @Test
    fun actionStatusBannerSwitchesBetweenAssertiveErrorAndPoliteSuccess() {
        val folders = baseFolders()
        val brokenLink = item(
            parentId = objectsId,
            name = "Broken Hat Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(objectsId to listOf(brokenLink)),
            loaded = folders.keys.toSet(),
        )

        var deleteOutcome: () -> LinkBulkOperationResult = {
            LinkBulkOperationResult(succeededCount = 0, failedCount = 1, skippedCount = 0, cancelled = false, affectedFolderIds = emptySet())
        }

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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { deleteOutcome() },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Select, Broken Hat Link").performClick()
        composeRule.waitForIdle()

        // Failure with failedCount > 0 uses LiveRegionMode.Assertive.
        composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        // Success uses LiveRegionMode.Polite.
        deleteOutcome = {
            LinkBulkOperationResult(succeededCount = 1, failedCount = 0, skippedCount = 0, cancelled = false, affectedFolderIds = emptySet())
        }
        composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Exception failure switches back to LiveRegionMode.Assertive.
        deleteOutcome = { throw IllegalStateException("network failure") }
        composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun initialScanningRowExposesPoliteLiveRegion() {
        val folders = baseFolders()
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys.toSet(),
        )
        val pausedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                // Intentionally hold scan in pending state to inspect the initial scanning indicator.
            }
        }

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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = pausedDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Scanning inventory…")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun crawlBannersExposePoliteLiveRegionsAndBlockedHeading() {
        val folders = baseFolders()
        val unloadedFolderId = UUID.randomUUID()
        folders[unloadedFolderId] = InventoryFolder(unloadedFolderId, objectsId, "Unloaded Box", typeDefault = -1, version = 1)
        val incompleteState = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys - unloadedFolderId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = incompleteState,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = 7, totalFolders = 8),
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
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

        val incompleteBanner = composeRule
            .onNodeWithTag("inventory_hygiene_crawl_banner", useUnmergedTree = true)
            .fetchSemanticsNode()
        val politeNodes = collectDescendants(incompleteBanner)
            .filter { it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite }
        assertTrue("Expected polite live region inside incomplete crawl banner", politeNodes.isNotEmpty())

        // Scan remaining button must NOT be merged into a live region.
        val scanBtnNode = composeRule.onNodeWithTag("inventory_hygiene_scan_remaining_btn").fetchSemanticsNode()
        assertNull(scanBtnNode.config.getOrNull(SemanticsProperties.LiveRegion))

        // HygieneCrawlBlockedCard title exposes Heading semantics.
        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Empty-folder sweep paused")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun completeCrawlBannerIsPoliteAndFolderBloatRowOmitsDuplicateChevronSpeech() {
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        val completeBanner = composeRule
            .onNodeWithTag("inventory_hygiene_crawl_banner", useUnmergedTree = true)
            .fetchSemanticsNode()
        val politeNodes = collectDescendants(completeBanner)
            .filter { it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite }
        assertTrue("Expected polite live region inside complete crawl banner", politeNodes.isNotEmpty())

        composeRule.onNodeWithTag("inventory_hygiene_tab_bloat").performClick()
        composeRule.waitForIdle()

        val bloatNode = composeRule
            .onNodeWithTag("inventory_hygiene_bloat_row_$megaId", useUnmergedTree = true)
            .fetchSemanticsNode()
        val allContentDescriptions = (listOf(bloatNode) + collectDescendants(bloatNode))
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        assertFalse(
            "FolderBloatRow must not include duplicate chevron contentDescription, got: $allContentDescriptions",
            allContentDescriptions.any { it.contains("Open folder in inventory", ignoreCase = true) },
        )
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

    @Test
    fun duplicatesTabBlocksSelectingLastUnselectedCopyAndAllowsSwappingKeepCopy() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepJacket = item(parentId = jacketsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val surplusJacket = item(parentId = receivedId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                receivedId to listOf(surplusJacket),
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

        val keepTag = "inventory_hygiene_dup_copy_${keepJacket.id}"
        val surplusTag = "inventory_hygiene_dup_copy_${surplusJacket.id}"

        // Surplus is auto-selected; keep is the last unselected copy and cannot be selected.
        composeRule.onNodeWithTag(surplusTag)
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        composeRule.onNodeWithTag(keepTag)
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Attempting to click the disabled last unselected copy keeps it unchecked.
        composeRule.onNodeWithTag(keepTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(keepTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Unselecting surplus unlocks keep so the user can swap which copy survives.
        composeRule.onNodeWithTag(surplusTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(surplusTag)
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        composeRule.onNodeWithTag(keepTag)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(keepTag)
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        composeRule.onNodeWithTag(surplusTag)
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Confirming trash only trashes the selected copy, keeping surplusJacket alive.
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(keepJacket.id), trashedItems)
    }

    @Test
    fun sanitizeDuplicateSelectionAndSurvivingCopyFilterAlwaysKeepOneCopy() {
        val sharedAssetA = UUID.randomUUID()
        val copyA1 = item(parentId = clothingId, name = "Jacket A1", assetId = sharedAssetA)
        val copyA2 = item(parentId = receivedId, name = "Jacket A2", assetId = sharedAssetA)
        val groupA = DuplicateAssetGroup(
            assetId = sharedAssetA,
            displayName = "Jacket A",
            assetType = copyA1.assetType,
            copies = listOf(
                DuplicateAssetCopy(
                    item = copyA1,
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
                    item = copyA2,
                    folderBreadcrumb = "Received Items",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 0,
                    outfitLinkCount = 0,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                ),
            ),
            recommendedKeepItemId = copyA1.id,
            defaultSurplusItemIds = listOf(copyA2.id),
        )

        val sharedAssetB = UUID.randomUUID()
        val copyB1 = item(parentId = clothingId, name = "Boots B1", assetId = sharedAssetB)
        val copyB2 = item(parentId = receivedId, name = "Boots B2", assetId = sharedAssetB)
        val groupB = DuplicateAssetGroup(
            assetId = sharedAssetB,
            displayName = "Boots B",
            assetType = copyB1.assetType,
            copies = listOf(
                DuplicateAssetCopy(
                    item = copyB1,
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
                    item = copyB2,
                    folderBreadcrumb = "Received Items",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 0,
                    outfitLinkCount = 0,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                ),
            ),
            recommendedKeepItemId = copyB1.id,
            defaultSurplusItemIds = listOf(copyB2.id),
        )

        // When every copy in groupA is selected, sanitizeDuplicateSelection unselects recommendedKeepItemId.
        val sanitized = sanitizeDuplicateSelection(
            groups = listOf(groupA, groupB),
            selectedIds = setOf(copyA1.id, copyA2.id, copyB1.id),
        )
        assertEquals(setOf(copyA2.id, copyB1.id), sanitized)

        // filterDuplicateSelectionWithSurvivingCopies drops groupA (no surviving copy) and retains groupB.
        val filtered = filterDuplicateSelectionWithSurvivingCopies(
            groups = listOf(groupA, groupB),
            selectedIds = setOf(copyA1.id, copyA2.id, copyB2.id),
        )
        assertEquals(setOf(copyB2.id), filtered)
    }

    @Test
    fun buildDuplicateRetargetBatchesSkipsGroupWhenAllCopiesSelectedAndPrefersRecommendedKeep() {
        val folders = baseFolders()
        val outfitId = UUID.randomUUID()
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Cyber", typeDefault = 47, version = 1)

        val sharedAsset = UUID.randomUUID()
        val copyA = item(parentId = receivedId, name = "Visor A", assetId = sharedAsset)
        val keepCopy = item(parentId = clothingId, name = "Visor Keep", assetId = sharedAsset)
        val copyB = item(parentId = objectsId, name = "Visor B", assetId = sharedAsset)

        val linkToA = item(
            parentId = outfitId,
            name = "Visor Link A",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = copyA.id,
        )
        val linkToB = item(
            parentId = outfitId,
            name = "Visor Link B",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = copyB.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                receivedId to listOf(copyA),
                clothingId to listOf(keepCopy),
                objectsId to listOf(copyB),
                outfitId to listOf(linkToA, linkToB),
            ),
            loaded = folders.keys.toSet(),
        )

        // Put copyA before keepCopy to verify recommendedKeepItemId preference when both are unselected.
        val group = DuplicateAssetGroup(
            assetId = sharedAsset,
            displayName = "Visor",
            assetType = keepCopy.assetType,
            copies = listOf(
                DuplicateAssetCopy(
                    item = copyA,
                    folderBreadcrumb = "Received Items",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 1,
                    outfitLinkCount = 1,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                    retargetableLinks = listOf(linkToA),
                ),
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
                    item = copyB,
                    folderBreadcrumb = "Objects",
                    canCopy = true,
                    isWorn = false,
                    isInUserProtectedFolder = false,
                    reverseLinkCount = 1,
                    outfitLinkCount = 1,
                    isRecommendedKeep = false,
                    isLockedFromTrash = false,
                    isAutoSelectedForTrash = true,
                    retargetableLinks = listOf(linkToB),
                ),
            ),
            recommendedKeepItemId = keepCopy.id,
            defaultSurplusItemIds = listOf(copyA.id, copyB.id),
        )

        // When all copies are selected, no surviving copy exists so no retarget batch is created.
        val allSelectedBatches = buildDuplicateRetargetBatches(
            inv = state,
            groups = listOf(group),
            selectedIds = setOf(copyA.id, keepCopy.id, copyB.id),
        )
        assertTrue("Expected empty retarget batches when all copies are selected", allSelectedBatches.isEmpty())

        // When both copyA and keepCopy are unselected and copyB is selected, prefer recommendedKeepItemId.
        val preferredKeepBatches = buildDuplicateRetargetBatches(
            inv = state,
            groups = listOf(group),
            selectedIds = setOf(copyB.id),
        )
        assertEquals(1, preferredKeepBatches.size)
        assertEquals(keepCopy.id, preferredKeepBatches.single().replacementTarget.id)
        assertEquals(listOf(linkToB.id), preferredKeepBatches.single().links.map { it.id })

        // When recommendedKeepItemId is selected and copyA is unselected, retarget onto unselected copyA.
        val fallbackUnselectedBatches = buildDuplicateRetargetBatches(
            inv = state,
            groups = listOf(group),
            selectedIds = setOf(keepCopy.id, copyB.id),
        )
        assertEquals(1, fallbackUnselectedBatches.size)
        assertEquals(copyA.id, fallbackUnselectedBatches.single().replacementTarget.id)
        assertEquals(listOf(linkToB.id), fallbackUnselectedBatches.single().links.map { it.id })
    }

    @Test
    fun retargetFailureAndCancellationAbortTrashAndShowErrorBanner() {
        val folders = baseFolders()
        val jacketsId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Streetwear", typeDefault = 47, version = 1)

        val sharedAsset = UUID.randomUUID()
        val keepJacket = item(parentId = jacketsId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val surplusJacket = item(parentId = receivedId, name = "Cyber Jacket", assetId = sharedAsset, canCopy = true)
        val keepLink1 = item(
            parentId = outfitId,
            name = "Cyber Jacket Keep 1",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val keepLink2 = item(
            parentId = outfitId,
            name = "Cyber Jacket Keep 2",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = keepJacket.id,
        )
        val surplusLink = item(
            parentId = outfitId,
            name = "Cyber Jacket Surplus",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = surplusJacket.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                receivedId to listOf(surplusJacket),
                outfitId to listOf(keepLink1, keepLink2, surplusLink),
            ),
            loaded = folders.keys.toSet(),
        )

        val trashedItems = mutableListOf<UUID>()
        var replaceCalls = 0
        var replaceOutcome = LinkBulkOperationResult(
            succeededCount = 0,
            skippedCount = 0,
            failedCount = 1,
            cancelled = false,
            affectedFolderIds = emptySet(),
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
                    onTrashTargetsWithUndo = { _, itemIds -> trashedItems += itemIds },
                    onReplaceLinkBatches = {
                        replaceCalls += 1
                        replaceOutcome
                    },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        // Failure (failedCount > 0) aborts trashing and surfaces an assertive error banner.
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(1, replaceCalls)
        assertTrue("Expected trashing to be aborted on retarget failure", trashedItems.isEmpty())
        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
            .assertTextEquals("Some hygiene actions failed. Try again after inventory syncs.")

        // Cancellation (cancelled = true) also aborts trashing and shows the error banner.
        replaceOutcome = LinkBulkOperationResult(
            succeededCount = 0,
            skippedCount = 0,
            failedCount = 0,
            cancelled = true,
            affectedFolderIds = emptySet(),
        )
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(2, replaceCalls)
        assertTrue("Expected trashing to be aborted on retarget cancellation", trashedItems.isEmpty())
        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        // Unchecking retargetLinksOnTrash skips retargeting and trashes only the selected surplus copy.
        composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_retarget_links_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        assertEquals(2, replaceCalls)
        assertEquals(listOf(surplusJacket.id), trashedItems)
    }

    @Test
    fun deleteBrokenLinksSubsetReportsActualDeletedCountAndHandlesCancellation() {
        val folders = baseFolders()
        val brokenLinkA = item(
            parentId = objectsId,
            name = "Broken Hat Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val brokenLinkB = item(
            parentId = objectsId,
            name = "Broken Coat Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val brokenLinkC = item(
            parentId = objectsId,
            name = "Broken Ring Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(objectsId to listOf(brokenLinkA, brokenLinkB, brokenLinkC)),
            loaded = folders.keys.toSet(),
        )

        var deleteOutcome = LinkBulkOperationResult(
            succeededCount = 1,
            skippedCount = 0,
            failedCount = 0,
            cancelled = false,
            affectedFolderIds = emptySet(),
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { deleteOutcome },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Select, Broken Hat Link").performClick()
        composeRule.waitForIdle()

        // Deleting 1 of 3 broken links reports "Removed 1 broken link." (not 3).
        composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertTextEquals("Removed 1 broken link.")

        // Cancelled delete reports failure with LiveRegionMode.Assertive.
        deleteOutcome = LinkBulkOperationResult(
            succeededCount = 0,
            skippedCount = 0,
            failedCount = 0,
            cancelled = true,
            affectedFolderIds = emptySet(),
        )
        composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_status_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
            .assertTextEquals("Some hygiene actions failed. Try again after inventory syncs.")
    }

    @Test
    fun rapidCrawlWavesDebounceIntoFewerScansAndRunFinalScanOnCompletion() {
        val folders = baseFolders()
        val pendingFolderId = UUID.randomUUID()
        val emptyFolderId = UUID.randomUUID()
        folders[pendingFolderId] = InventoryFolder(pendingFolderId, objectsId, "Pending", typeDefault = -1, version = 1)
        folders[emptyFolderId] = InventoryFolder(emptyFolderId, objectsId, "Empty Wave Folder", typeDefault = -1, version = 1)

        var currentInv by mutableStateOf(
            InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = folders,
                items = emptyMap(),
                loaded = folders.keys - setOf(pendingFolderId, emptyFolderId),
            ),
        )
        var currentCrawl by mutableStateOf(
            InventoryCrawlProgress(isCrawling = true, loadedFolders = 6, totalFolders = 8),
        )

        val scanDispatchCount = AtomicInteger(0)
        val countingDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                scanDispatchCount.incrementAndGet()
                block.run()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                InventoryHygieneSheetContent(
                    inv = currentInv,
                    crawlProgress = currentCrawl,
                    activeWornItemIds = emptySet(),
                    isConnected = true,
                    isMutationBusy = false,
                    onScanRemainingFolders = {},
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = countingDispatcher,
                    crawlScanDebounceMs = 500L,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals("Initial sheet open should run an immediate scan", 1, scanDispatchCount.get())

        // Emit 4 rapid crawl waves spaced 100ms apart (< 500ms debounce) while isCrawling = true.
        repeat(4) { wave ->
            val waveItem = item(parentId = objectsId, name = "Wave Item $wave")
            currentInv = currentInv.copy(
                items = mapOf(objectsId to listOf(waveItem)),
            )
            currentCrawl = InventoryCrawlProgress(isCrawling = true, loadedFolders = 6 + (wave % 2), totalFolders = 8)
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.waitForIdle()
        }
        assertEquals(
            "Rapid crawl waves within debounce window must not trigger extra scans",
            1,
            scanDispatchCount.get(),
        )

        // Completing the crawl runs the final scan immediately without waiting for debounce.
        currentInv = currentInv.copy(
            items = mapOf(pendingFolderId to listOf(item(parentId = pendingFolderId, name = "Loaded Item"))),
            loaded = folders.keys.toSet(),
        )
        currentCrawl = InventoryCrawlProgress(isCrawling = false, loadedFolders = 8, totalFolders = 8)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals("Crawl completion should run one final scan immediately", 2, scanDispatchCount.get())

        composeRule.onNodeWithTag("inventory_hygiene_tab_empty").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_empty_row_$emptyFolderId").assertIsDisplayed()
    }

    @Test
    fun initializedDuplicateGroupAssetsPrunesRemovedGroupsOnSubsequentScans() {
        val folders = baseFolders()
        val sharedAsset = UUID.randomUUID()
        val keepCopy = item(parentId = clothingId, name = "Jacket", assetId = sharedAsset)
        val surplusCopy = item(parentId = objectsId, name = "Jacket Copy", assetId = sharedAsset)

        val stateWithGroup = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(keepCopy),
                objectsId to listOf(surplusCopy),
            ),
            loaded = folders.keys.toSet(),
        )
        val stateWithoutGroup = stateWithGroup.copy(
            items = mapOf(clothingId to listOf(keepCopy)),
        )

        var currentInv by mutableStateOf(stateWithGroup)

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
                    onTrashTargetsWithUndo = { _, _ -> },
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        val surplusTag = "inventory_hygiene_dup_copy_${surplusCopy.id}"
        composeRule.onNodeWithTag(surplusTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Manually uncheck the surplus copy.
        composeRule.onNodeWithTag(surplusTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(surplusTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Group disappears -> its assetId must be pruned from initializedDuplicateGroupAssets.
        currentInv = stateWithoutGroup
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_duplicates_empty").assertIsDisplayed()

        // Group reappears -> since its assetId was pruned, surplus copy is auto-selected again.
        currentInv = stateWithGroup
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(surplusTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    @Test
    fun stateRestorationPreservesActiveTabWithoutSavingUuidSelections() {
        val folders = baseFolders()
        val brokenLink = item(
            parentId = objectsId,
            name = "Broken Hat Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.randomUUID(),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(objectsId to listOf(brokenLink)),
            loaded = folders.keys.toSet(),
        )

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to Broken Links tab and select the broken link.
        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Select, Broken Hat Link")
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Select, Broken Hat Link")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Simulate configuration change / savedInstanceState restoration.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // Active tab is preserved via rememberSaveable, while UUID selection stays in-memory only.
        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").assertIsSelected()
        composeRule.onNodeWithContentDescription("Select, Broken Hat Link")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
    }

    @Test
    fun boundedScanShowsTruncationNoticeAndReportsExactTotalFindingsCount() {
        val folders = baseFolders()
        val itemsList = ArrayList<InventoryItem>()
        repeat(3) { idx ->
            val asset = UUID.randomUUID()
            itemsList += item(parentId = objectsId, name = "Jacket $idx A", assetId = asset)
            itemsList += item(parentId = objectsId, name = "Jacket $idx B", assetId = asset)
        }
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(objectsId to itemsList),
            loaded = folders.keys.toSet(),
        )

        var reportedTotalFindings = -1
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
                    onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                    scanLimits = InventoryHygieneScanLimits(duplicateGroupLimit = 1),
                    onFindingsCountChange = { reportedTotalFindings = it },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(3, reportedTotalFindings)
        composeRule.onNodeWithTag("inventory_hygiene_truncation_notice")
            .assertIsDisplayed()
            .assertTextEquals("Showing top 1 of 3 — clean this batch to surface remaining findings.")
    }

    @Test
    fun hygieneSheetBlocksDismissalWhileMutationBusyAndAllowsOnceIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folders = baseFolders()
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys.toSet(),
        )
        val softKeyHost = SoftKeyHost()
        var isMutationBusy by mutableStateOf(true)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    InventoryHygieneSheet(
                        host = app.host,
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false),
                        isConnected = true,
                        isMutationBusy = isMutationBusy,
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onDismiss = { dismissed = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertNull(
            "Expected no Close right soft key while isMutationBusy is true",
            softKeyHost.activeEntry.value?.right,
        )
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        assertFalse("Close button must not dismiss while isMutationBusy is true", dismissed)

        isMutationBusy = false
        composeRule.waitForIdle()

        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Close button must dismiss once isMutationBusy clears", dismissed)
    }

    @Test
    fun hygieneSheetBlocksDismissalWhileExecutingBulkLinkDeletion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folders = baseFolders()
        val missingTargetId = UUID.randomUUID()
        val brokenLink = item(
            parentId = objectsId,
            name = "Broken Hat Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = missingTargetId,
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(objectsId to listOf(brokenLink)),
            loaded = folders.keys.toSet(),
        )
        val softKeyHost = SoftKeyHost()
        val deleteStarted = CompletableDeferred<Unit>()
        val releaseDelete = CompletableDeferred<LinkBulkOperationResult>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    InventoryHygieneSheet(
                        host = app.host,
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onDismiss = { dismissed = true },
                        onDeleteLinksOverride = {
                            val _ = deleteStarted.complete(Unit)
                            releaseDelete.await()
                        },
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("inventory_hygiene_tab_broken"))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("inventory_hygiene_delete_broken_btn"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithContentDescription("Select, Broken Hat Link").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { deleteStarted.isCompleted }
        composeRule.waitForIdle()

        assertNull(
            "Expected no Close right soft key while bulk link deletion is executing",
            softKeyHost.activeEntry.value?.right,
        )
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        assertFalse("Close button must not dismiss while isExecutingAction is true", dismissed)

        val _ = releaseDelete.complete(LinkBulkOperationResult(1, 1, 0, false, emptySet()))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            softKeyHost.activeEntry.value?.right?.label == "Close"
        }
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Close button must dismiss after bulk link deletion completes", dismissed)
    }
}
