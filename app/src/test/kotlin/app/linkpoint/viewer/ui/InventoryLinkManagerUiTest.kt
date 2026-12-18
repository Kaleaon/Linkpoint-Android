package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1200dp", application = TestLinkpointApp::class)
class InventoryLinkManagerUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val summerOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000049")
    private val clubOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000050")

    private val bodyV53 = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000010"),
        parentId = clothingId,
        name = "Maitreya LaraX Body v5.3",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 18,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000010"),
        flags = 4,
    )

    private val summerLink = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
        parentId = summerOutfitId,
        name = "Maitreya LaraX Body v5.3",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "@401",
        assetId = bodyV53.id,
    )

    private val clubLink = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
        parentId = clubOutfitId,
        name = "Maitreya LaraX Body v5.3",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "@402",
        assetId = bodyV53.id,
    )

    private val cofLink = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
        parentId = cofId,
        name = "Maitreya LaraX Body v5.3",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "@400",
        assetId = bodyV53.id,
    )

    private val brokenOutfitLink = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000090"),
        parentId = summerOutfitId,
        name = "Purged Dress Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "",
        assetId = UUID.fromString("99999999-0000-4000-8000-000000000099"),
    )

    private val brokenClothingLink = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000091"),
        parentId = clothingId,
        name = "Purged Hat Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        description = "",
        assetId = UUID.fromString("99999999-0000-4000-8000-000000000098"),
    )

    private fun sampleState(loadedFolders: Set<UUID>? = null): InventoryState {
        val folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            summerOutfitId to InventoryFolder(summerOutfitId, myOutfitsId, "Summer Casual Outfit", 47, 1),
            clubOutfitId to InventoryFolder(clubOutfitId, myOutfitsId, "Club Neon Outfit", 47, 1),
        )
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(bodyV53, brokenClothingLink),
                summerOutfitId to listOf(summerLink, brokenOutfitLink),
                clubOutfitId to listOf(clubLink),
                cofId to listOf(cofLink),
            ),
            loaded = loadedFolders ?: folders.keys,
        )
    }

    @Test
    fun capabilitiesForExposesLinkManagerActionsAppropriately() {
        val state = sampleState()
        val itemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(bodyV53))
        assertTrue(itemCaps.canFindAllLinks)
        assertTrue(itemCaps.canReplaceLinks)
        assertFalse(itemCaps.canCleanupBrokenLinks)

        val linkCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(summerLink))
        assertTrue(linkCaps.canFindAllLinks)
        assertTrue(linkCaps.canReplaceLinks)

        val outfitsCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(myOutfitsId)))
        assertTrue(outfitsCaps.canFindAllLinks)
        assertFalse(outfitsCaps.canReplaceLinks)
        assertTrue(outfitsCaps.canCleanupBrokenLinks)

        val trashCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(trashId)))
        assertFalse(trashCaps.canFindAllLinks)
        assertFalse(trashCaps.canCleanupBrokenLinks)
    }

    @Test
    fun findLinksTabListsLinksAndTriggersJumpCallbackWith48dpTargets() {
        val state = sampleState()
        val jumped = mutableListOf<InventoryItem>()

        composeRule.setContent {
            MaterialTheme {
                InventoryLinkManagerSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(),
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.FIND_LINKS,
                        source = linkManagerSourceForItem(state, bodyV53),
                    ),
                    onScanRemainingFolders = {},
                    onJumpToLink = { jumped += it },
                    onReplaceLinks = { _, _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("link_manager_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("link_manager_tab_find").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("link_manager_find_row_${summerLink.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_manager_jump_${summerLink.id}")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(listOf(summerLink.id), jumped.map { it.id })
    }

    @Test
    fun replaceTabDeleteLinksOnlyRequiresConfirmationAndDeletesSelectedLinks() {
        val state = sampleState()
        val deletedBatches = mutableListOf<List<UUID>>()

        composeRule.setContent {
            MaterialTheme {
                InventoryLinkManagerSheetContent(
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(),
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.REPLACE,
                        source = linkManagerSourceForItem(state, bodyV53),
                    ),
                    onScanRemainingFolders = {},
                    onJumpToLink = {},
                    onReplaceLinks = { _, _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { links, _ ->
                        deletedBatches += links.map { it.id }
                        LinkBulkOperationResult(
                            succeededCount = links.size,
                            skippedCount = 1,
                            failedCount = 0,
                            cancelled = false,
                            affectedFolderIds = setOf(summerOutfitId, clubOutfitId),
                        )
                    },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }

        // Toggle Delete links only (FIRE-17695 mode)
        val _ = composeRule.onNodeWithTag("link_manager_delete_only_row").performClick()

        // Primary CTA should now be enabled even without a replacement item and say "Delete 2 Links"
        val _ = composeRule.onNodeWithTag("link_manager_primary_cta")
            .assertIsEnabled()
            .assertTextContains("Delete 2 Links")
            .performClick()

        // Must require explicit confirmation before deleting
        assertTrue(deletedBatches.isEmpty())
        val _ = composeRule.onNodeWithTag("link_manager_confirm_delete_ok").assertIsDisplayed().performClick()

        assertEquals(1, deletedBatches.size)
        assertEquals(setOf(summerLink.id, clubLink.id), deletedBatches[0].toSet())
        val _ = composeRule.onNodeWithTag("link_manager_result_banner")
            .assertIsDisplayed()
            .assertTextContains("Done: 2 succeeded, 1 skipped, 0 failed.")
    }

    @Test
    fun brokenLinksTabShowsUnloadedWarningFiltersScopeAndHandsOffReplaceSource() {
        val partialState = sampleState(loadedFolders = setOf(rootId, summerOutfitId))
        var scanClicks = 0

        composeRule.setContent {
            MaterialTheme {
                InventoryLinkManagerSheetContent(
                    inv = partialState,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.BROKEN_LINKS,
                        source = null,
                        initialBrokenScope = BrokenLinkScope.MY_OUTFITS,
                    ),
                    onScanRemainingFolders = { scanClicks++ },
                    onJumpToLink = {},
                    onReplaceLinks = { _, _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }

        // Unloaded warning banner with Scan Remaining Folders action must be displayed
        val _ = composeRule.onNodeWithTag("link_manager_unloaded_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_manager_scan_remaining")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, scanClicks)
    }

    @Test
    fun brokenLinksTabReplaceSourceSwitchesToReplaceTabWithBrokenSource() {
        val completeState = sampleState()

        composeRule.setContent {
            MaterialTheme {
                InventoryLinkManagerSheetContent(
                    inv = completeState,
                    crawlProgress = InventoryCrawlProgress(isCrawling = false),
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.BROKEN_LINKS,
                        source = null,
                        initialBrokenScope = BrokenLinkScope.MY_OUTFITS,
                    ),
                    onScanRemainingFolders = {},
                    onJumpToLink = {},
                    onReplaceLinks = { _, _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDeleteLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                    onDismiss = {},
                    scanDispatcher = Dispatchers.Unconfined,
                )
            }
        }

        // My Outfits scope shows brokenOutfitLink, not brokenClothingLink
        val _ = composeRule.onNodeWithTag("link_manager_broken_row_${brokenOutfitLink.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_manager_scope_all_inventory").performClick()
        val _ = composeRule.onNodeWithTag("link_manager_broken_row_${brokenClothingLink.id}").assertIsDisplayed()

        // Tap Replace Source on brokenOutfitLink -> switches to Replace tab with source populated
        val _ = composeRule.onNodeWithTag("link_manager_replace_source_${brokenOutfitLink.id}").performClick()
        val _ = composeRule.onNodeWithTag("link_manager_source_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Purged Dress Link", substring = true).assertIsDisplayed()
    }
}
