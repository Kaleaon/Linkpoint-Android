package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventoryTagParityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000101")
    private val outfitsFolderId = UUID.fromString("00000000-0000-0000-0000-000000000102")
    private val targetItemId = UUID.fromString("00000000-0000-0000-0000-000000000103")
    private val linkItemId = UUID.fromString("00000000-0000-0000-0000-000000000104")

    private fun testUiState(
        layoutMode: InventoryLayoutMode,
        itemTags: Map<UUID, InventoryItemTagEntry>,
    ): InventoryUiState = InventoryUiState(
        initialLayoutMode = layoutMode,
        onPersistLayoutMode = {},
        initialRecentsStripCollapsed = false,
        onPersistRecentsStripCollapsed = {},
        getLastFailedRefreshFolderId = { null },
        setLastFailedRefreshFolderId = {},
        getNotecardEditorMode = { null },
        setNotecardEditorMode = {},
        getLinkManagerRequest = { null },
        setLinkManagerRequest = {},
    ).apply {
        this.itemTags = itemTags
    }

    private fun sampleState(): Triple<InventoryState, InventoryFolder, InventoryItem> {
        val outfitsFolder = InventoryFolder(
            id = outfitsFolderId,
            parentId = rootId,
            name = "Gala Outfits",
            typeDefault = -1,
            version = 1,
        )
        val targetItem = InventoryItem(
            id = targetItemId,
            parentId = rootId,
            name = "Evening Gown",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = InventoryActionLogic.ASSET_CLOTHING,
            description = "",
            assetId = UUID.fromString("00000000-0000-0000-0000-000000000199"),
        )
        val linkItem = InventoryItem(
            id = linkItemId,
            parentId = rootId,
            name = "Evening Gown Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = InventoryActionLogic.ASSET_LINK,
            description = "",
            assetId = targetItemId,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to outfitsFolder,
            ),
            items = mapOf(rootId to listOf(targetItem, linkItem)),
            loaded = setOf(rootId, outfitsFolderId),
        )
        return Triple(state, outfitsFolder, linkItem)
    }

    @Test
    fun gridView_rendersFolderAndResolvedLinkTagAndColorBadgesWithCompactOverflow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (inv, outfitsFolder, linkItem) = sampleState()
        val tags = mapOf(
            outfitsFolderId to InventoryItemTagEntry(
                tags = listOf("Outfits", "Formal", "Evening"),
                colorLabel = InventoryColorLabel.BLUE,
            ),
            targetItemId to InventoryItemTagEntry(
                tags = listOf("Gala", "Silk", "Couture"),
                colorLabel = InventoryColorLabel.PURPLE,
            ),
            linkItemId to InventoryItemTagEntry(
                tags = listOf("Favorite"),
                colorLabel = InventoryColorLabel.RED,
            ),
        )
        val uiState = testUiState(InventoryLayoutMode.GRID, tags)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(outfitsFolder),
            items = listOf(linkItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Column(modifier = Modifier.requiredSize(width = 360.dp, height = 640.dp)) {
                    InventoryContentListSection(
                        host = host,
                        uiState = uiState,
                        enableCrossPaneDrag = false,
                        inv = inv,
                        wornWearables = emptyMap(),
                        wornAttachmentIds = emptySet(),
                        isOutfitMutationBusy = false,
                        listState = rememberLazyListState(),
                        gridState = rememberLazyGridState(),
                        path = listOf(rootId),
                        libraryPath = emptyList(),
                        onPathChange = {},
                        onLibraryPathChange = {},
                        filterQuery = "",
                        onFilterQueryChange = {},
                        nowEpochSec = 0L,
                        isLibraryTab = false,
                        filterState = InventoryFilterState(tab = InventoryTab.ALL),
                        libraryRoot = null,
                        clearActiveSelection = {},
                        clearSearchAndFilters = {},
                        onRetryInventoryLoad = {},
                        selectedTargets = emptyList(),
                        bulkCaps = InventoryBulkCapabilities(),
                        runBulkOperation = { _, _, _ -> },
                        visible = visible,
                        folders = listOf(outfitsFolder),
                        items = listOf(linkItem),
                        handlePrimaryItemTap = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Both Grid View cards render their tag badge rows
        val _ = composeRule.onAllNodesWithTag("inventory_item_tag_badges", useUnmergedTree = true).assertCountEquals(2)

        // FolderGridCard shows BLUE color label, 2 compact tags, and +1 overflow
        val _ = composeRule.onNodeWithTag("inventory_color_label_badge_blue", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Outfits", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Formal", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("inventory_tag_badge_Evening", useUnmergedTree = true).assertCountEquals(0)

        // ItemGridCard on AT_LINK prefers direct RED color label, merges direct + target tags, caps at 2 + "+2" overflow
        val _ = composeRule.onNodeWithTag("inventory_color_label_badge_red", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("inventory_color_label_badge_purple", useUnmergedTree = true).assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Favorite", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Gala", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+2", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("inventory_tag_badge_Silk", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun listView_rendersResolvedTargetAndDirectTagsOnInventoryLinks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (inv, _, linkItem) = sampleState()
        val tags = mapOf(
            targetItemId to InventoryItemTagEntry(
                tags = listOf("Gala", "Silk"),
                colorLabel = InventoryColorLabel.PURPLE,
            ),
            linkItemId to InventoryItemTagEntry(
                tags = listOf("Favorite"),
                colorLabel = null,
            ),
        )
        val uiState = testUiState(InventoryLayoutMode.LIST, tags)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = emptyList(),
            items = listOf(linkItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Column(modifier = Modifier.requiredSize(width = 360.dp, height = 400.dp)) {
                    InventoryContentListSection(
                        host = host,
                        uiState = uiState,
                        enableCrossPaneDrag = false,
                        inv = inv,
                        wornWearables = emptyMap(),
                        wornAttachmentIds = emptySet(),
                        isOutfitMutationBusy = false,
                        listState = rememberLazyListState(),
                        gridState = rememberLazyGridState(),
                        path = listOf(rootId),
                        libraryPath = emptyList(),
                        onPathChange = {},
                        onLibraryPathChange = {},
                        filterQuery = "",
                        onFilterQueryChange = {},
                        nowEpochSec = 0L,
                        isLibraryTab = false,
                        filterState = InventoryFilterState(tab = InventoryTab.ALL),
                        libraryRoot = null,
                        clearActiveSelection = {},
                        clearSearchAndFilters = {},
                        onRetryInventoryLoad = {},
                        selectedTargets = emptyList(),
                        bulkCaps = InventoryBulkCapabilities(),
                        runBulkOperation = { _, _, _ -> },
                        visible = visible,
                        folders = emptyList(),
                        items = listOf(linkItem),
                        handlePrimaryItemTap = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // List View ItemRow renders inherited PURPLE color label and all 3 merged tags (direct + target)
        val _ = composeRule.onNodeWithTag("inventory_item_tag_badges", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_color_label_badge_purple", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Favorite", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Gala", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_badge_Silk", useUnmergedTree = true).assertIsDisplayed()
    }
}
