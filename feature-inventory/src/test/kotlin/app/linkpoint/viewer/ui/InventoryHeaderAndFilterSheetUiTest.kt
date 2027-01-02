package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.PendingInventoryRevealRequest
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventoryItemTagSnapshot
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionSnapshot
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.inventoryItemTagStore
import app.linkpoint.viewer.inventoryOrganizationController
import app.linkpoint.viewer.inventorySmartCollectionStore
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveLinkpointInlineTextFieldBorder
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class InventoryHeaderAndFilterSheetUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")

    private val clothingItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = folderId,
        name = "Summer Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val scriptItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = folderId,
        name = "Door Controller Script",
        assetType = InventoryActionLogic.ASSET_SCRIPT,
        invType = 10,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )
    private val trashedScriptItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = trashId,
        name = "Deleted Utility Script",
        assetType = InventoryActionLogic.ASSET_SCRIPT,
        invType = 10,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        items = linkedMapOf(
            folderId to listOf(clothingItem, scriptItem),
            trashId to listOf(trashedScriptItem),
        ),
        loaded = setOf(rootId, folderId, trashId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Test
    fun portraitPersonalSubfolderConsolidatesHeaderActionsIntoOverflowMenuAndSingleUtilityRow() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Navigate into subfolder
        composeRule.onNodeWithText("My Favorite Outfits").performClick()
        composeRule.waitForIdle()

        // Sticky toolbar shows search input, direct New Folder, Layout toggle, and overflow menu.
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_layout_mode_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_toolbar_new_folder")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_multi_select_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_create_menu").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_new_folder").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_new_notecard").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_upload_asset").assertDoesNotExist()

        // Single utility row outside Recent shows Sort and Filters, no flat 15-chip strip.
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_filters_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_filters_clear").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_filter_chips").assertDoesNotExist()

        // Opening overflow menu reveals compact overflow actions: Create Menu, creation actions, Multi-Select, Protected Folders, Broken Links, and Refresh.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_create_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_new_folder").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_new_notecard").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_upload_asset").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_multi_select_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_menu_protected_folders").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_menu_broken_links").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_refresh").assertIsDisplayed()
    }

    @Test
    fun filterSheetUpdatesBadgeLiveResultsAndResetsCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open grouped filter sheet.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Folder sorting").assertIsDisplayed()
        composeRule.onNodeWithText("Category (single select)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("More types (multi-select)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Selecting an extra type clears the category filter.").performScrollTo().assertIsDisplayed()

        // Select Category: Clothing -> 1 active filter.
        composeRule.onNodeWithTag("inventory_filter_clothing").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_clothing").assertIsSelected()

        // Toggle extra type: Script -> clears Clothing category, still 1 active filter.
        composeRule.onNodeWithTag("inventory_type_chip_script").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_type_chip_script").assertIsSelected()
        composeRule.onNodeWithTag("inventory_filter_clothing").performScrollTo().assertIsNotSelected()

        // Scroll to lower sections and verify Permissions + Scope headings and toggles -> 3 active filters.
        composeRule.onNodeWithText("Permissions (multi-select)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_perm_copyable").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Scope").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_include_trash").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Dismiss sheet -> badge shows 3, Clear chip visible, both scripts (including Trash) appear.
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithText("3").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filters_clear").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("inventory_filters_badge")).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasText("Deleted Utility Script")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Door Controller Script").assertIsDisplayed()
        composeRule.onNodeWithText("Deleted Utility Script").assertIsDisplayed()
        composeRule.onNodeWithText("Summer Jacket").assertDoesNotExist()

        // Re-open sheet and tap Reset -> clears all filters; Done closes sheet with no badge.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_filters_clear").assertDoesNotExist()

        // Re-apply a filter and verify one-tap Clear in the utility row also removes it.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_clothing").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filters_clear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_filters_clear").assertDoesNotExist()
    }

    @Test
    fun recentTabRendersTimeWindowsInlineWithSortAndFilters() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "recent")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_recent_window_last_7d").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertExists()
        composeRule.onNodeWithTag("inventory_filters_button").assertExists()
    }

    @Test
    fun layoutModeToggleSwitchesBetweenListAndGridAndPersistsAcrossReopen() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var compositionKey by mutableIntStateOf(0)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                key(compositionKey) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_content_list").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_content_grid").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_layout_mode_toggle")
            .assertContentDescriptionEquals("Switch to grid view")
            .performClick()
        composeRule.waitForIdle()

        assertEquals(InventoryLayoutMode.GRID.prefValue, host.prefs.inventoryLayoutMode)
        composeRule.onNodeWithTag("inventory_content_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_content_list").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_layout_mode_toggle")
            .assertContentDescriptionEquals("Switch to list view")
        composeRule.onNodeWithTag("inventory_grid_folder_$folderId").assertIsDisplayed()

        // Re-open InventoryScreen from scratch and confirm saved GRID preference is restored.
        composeRule.runOnIdle { compositionKey++ }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_content_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_content_list").assertDoesNotExist()

        // Toggle back to LIST and confirm persistence.
        composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(InventoryLayoutMode.LIST.prefValue, host.prefs.inventoryLayoutMode)
        composeRule.onNodeWithTag("inventory_content_list").assertIsDisplayed()
    }

    @Test
    fun gridModeSupportsFolderNavigationAndMultiSelect() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Tap folder card in grid mode to navigate into subfolder.
        composeRule.onNodeWithTag("inventory_grid_folder_$folderId").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_grid_item_${clothingItem.id}").assertIsDisplayed()

        // Enter multi-select via compact overflow menu and toggle item card selection.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_multi_select_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_multi_select_toolbar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_grid_item_${clothingItem.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_action_bar").assertIsDisplayed()
    }

    @Test
    fun quickRecentsStripTapsWithoutLeavingFolderCollapsesAndHidesOnOtherTabs() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        host.prefs.inventoryRecentsStripCollapsed = false
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val recentClothingItem = clothingItem.copy(creationDate = nowSec - 60)
        val recentState = sampleState().copy(
            items = linkedMapOf(
                folderId to listOf(recentClothingItem, scriptItem),
                trashId to listOf(trashedScriptItem),
            ),
        )
        setSessionInventory(host.session, recentState)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Strip is visible on ALL tab with non-empty recent items.
        composeRule.onNodeWithTag("inventory_quick_recents_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_quick_recents_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_quick_recent_tile_${clothingItem.id}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(62.dp)

        // Navigate into subfolder, tap a recent tile, verify primary tap runs without leaving folder.
        composeRule.onNodeWithText("My Favorite Outfits").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_quick_recent_tile_${clothingItem.id}").performClick()
        composeRule.waitForIdle()
        // Clothing primary tap opens the item action sheet while keeping the current folder context.
        assertTrue(composeRule.onAllNodesWithText("My Favorite Outfits").fetchSemanticsNodes().isNotEmpty())

        // Collapse and expand the strip and verify preference persistence.
        composeRule.onNodeWithTag("inventory_quick_recents_toggle").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(host.prefs.inventoryRecentsStripCollapsed)
        composeRule.onNodeWithTag("inventory_quick_recents_row").assertDoesNotExist()

        composeRule.onNodeWithTag("inventory_quick_recents_toggle").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(host.prefs.inventoryRecentsStripCollapsed)
        composeRule.onNodeWithTag("inventory_quick_recents_row").assertIsDisplayed()

        // Strip is hidden on RECENT, WORN, INBOX, and LIBRARY tabs.
        for (subView in listOf("recent", "worn", "inbox", "library")) {
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, subView)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_quick_recents_strip").assertDoesNotExist()
        }
    }

    @Test
    fun directToolbarNewFolderOpensDialogDirectlyAndHidesInReadOnlyContexts() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        val previousState = host.session.state.value
        setSessionState(host.session, ConnectionState.CONNECTED)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            // Tap direct New Folder toolbar button -> opens New Folder dialog directly without create sheet.
            composeRule.onNodeWithTag("inventory_toolbar_new_folder")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_create_menu_sheet").assertDoesNotExist()
            composeRule.onNodeWithText("New Folder").assertIsDisplayed()
            composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()

            // Navigate to Trash -> direct New Folder button is hidden.
            composeRule.onNodeWithText("Trash").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_toolbar_new_folder").assertDoesNotExist()

            // Switch to Library -> direct New Folder button is hidden.
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_toolbar_new_folder").assertDoesNotExist()
        } finally {
            setSessionState(host.session, previousState)
        }
    }

    @Test
    fun stickyToolbarMeasuresAtMost56dpAndScrollsSecondaryChromeOffScreenInListMode() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        host.prefs.inventoryRecentsStripCollapsed = false
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val manyItems = (1..20).map { idx ->
            InventoryItem(
                id = UUID.fromString("20000000-0000-4000-8000-%012d".format(idx)),
                parentId = folderId,
                name = "Inventory Row %02d".format(idx),
                assetType = InventoryActionLogic.ASSET_SCRIPT,
                invType = 10,
                description = "",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY,
                creationDate = if (idx <= 3) nowSec - (idx * 60) else 0,
            )
        }
        val state = sampleState().copy(
            items = linkedMapOf(
                folderId to manyItems,
                trashId to listOf(trashedScriptItem),
            ),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("My Favorite Outfits").performClick()
        composeRule.waitForIdle()

        val toolbarBounds = composeRule.onNodeWithTag("inventory_sticky_toolbar").getUnclippedBoundsInRoot()
        assertTrue("Pinned sticky toolbar should measure <= 56dp, was ${toolbarBounds.height}", toolbarBounds.height <= 56.dp)
        val listBounds = composeRule.onNodeWithTag("inventory_content_list").getUnclippedBoundsInRoot()
        assertTrue("Pinned chrome above inventory_content_list should be <= 56dp, top was ${listBounds.top}", listBounds.top <= 56.dp)

        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_quick_recents_strip").assertIsDisplayed()

        // Scroll down to the bottom item -> secondary chrome scrolls off screen while search input stays pinned.
        composeRule.onNodeWithTag("inventory_content_list")
            .performScrollToNode(hasText("Inventory Row 20"))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithText("Inventory Row 20").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_quick_recents_strip").assertDoesNotExist()
    }

    @Test
    fun gridModeSpansHeadersFullWidthAndScrollsSecondaryChromeOffScreen() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.prefs.inventoryRecentsStripCollapsed = false
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val manyItems = (1..20).map { idx ->
            InventoryItem(
                id = UUID.fromString("30000000-0000-4000-8000-%012d".format(idx)),
                parentId = folderId,
                name = "Grid Item %02d".format(idx),
                assetType = InventoryActionLogic.ASSET_SCRIPT,
                invType = 10,
                description = "",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY,
                creationDate = if (idx <= 3) nowSec - (idx * 60) else 0,
            )
        }
        val state = sampleState().copy(
            items = linkedMapOf(
                folderId to manyItems,
                trashId to listOf(trashedScriptItem),
            ),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_grid_folder_$folderId").performClick()
        composeRule.waitForIdle()

        val breadcrumbBounds = composeRule.onNodeWithTag("inventory_breadcrumb_row").getUnclippedBoundsInRoot()
        val firstCardBounds = composeRule.onNodeWithTag("inventory_grid_item_${manyItems.first().id}").getUnclippedBoundsInRoot()
        assertTrue(
            "Breadcrumb header (${breadcrumbBounds.width}) should span full width beyond a single grid card (${firstCardBounds.width})",
            breadcrumbBounds.width > firstCardBounds.width * 1.5f,
        )
        assertTrue(
            "Breadcrumb header (${breadcrumbBounds.bottom}) should sit above the first grid card (${firstCardBounds.top})",
            breadcrumbBounds.bottom <= firstCardBounds.top,
        )

        composeRule.onNodeWithTag("inventory_content_grid")
            .performScrollToNode(hasText("Grid Item 20"))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithText("Grid Item 20").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_quick_recents_strip").assertDoesNotExist()
    }

    @Test
    fun emptyFolderKeepsScrollableHeaderReachableAboveEmptyState() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        host.prefs.inventoryEmptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW.prefValue
        val emptyFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                emptyFolderId to InventoryFolder(emptyFolderId, rootId, "Empty Closet", -1, 1),
            ),
            items = linkedMapOf(),
            loaded = setOf(rootId, emptyFolderId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Empty Closet").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithText("This folder is empty.").assertIsDisplayed()
    }

    @Test
    fun pendingScrollTargetOffsetsPastAllLeadingHeaderSections() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        host.prefs.inventoryRecentsStripCollapsed = false
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val outfitWearable = clothingItem.copy(creationDate = nowSec - 60)
        val extraItems = (1..20).map { idx ->
            InventoryItem(
                id = UUID.fromString("40000000-0000-4000-8000-%012d".format(idx)),
                parentId = folderId,
                name = "Zeta Target %02d".format(idx),
                assetType = InventoryActionLogic.ASSET_SCRIPT,
                invType = 10,
                description = "",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY,
            )
        }
        val targetItem = extraItems.last()
        val state = sampleState().copy(
            items = linkedMapOf(
                folderId to (listOf(outfitWearable) + extraItems),
                trashId to listOf(trashedScriptItem),
            ),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.pendingInventoryReveal.value = PendingInventoryRevealRequest(requestId = 1L, itemId = targetItem.id)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("inventory_highlighted_row") and hasText("Zeta Target 20"))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNode(hasTestTag("inventory_highlighted_row") and hasText("Zeta Target 20")).assertIsDisplayed()
    }

    @Test
    fun classicInventoryLeadingHeaderItemCountReflectsActiveSections() {
        assertEquals(2, classicInventoryLeadingHeaderItemCount(hasStatusBanners = false, hasQuickRecents = false))
        assertEquals(3, classicInventoryLeadingHeaderItemCount(hasStatusBanners = true, hasQuickRecents = false))
        assertEquals(3, classicInventoryLeadingHeaderItemCount(hasStatusBanners = false, hasQuickRecents = true))
        assertEquals(4, classicInventoryLeadingHeaderItemCount(hasStatusBanners = true, hasQuickRecents = true))
        assertEquals(
            1,
            classicInventoryLeadingHeaderItemCount(
                hasStatusBanners = false,
                hasQuickRecents = false,
                scrollStickyToolbarInsideList = true,
            ),
        )
        assertEquals(
            1,
            classicInventoryLeadingHeaderItemCount(
                hasStatusBanners = true,
                hasQuickRecents = true,
                scrollStickyToolbarInsideList = true,
            ),
        )
    }

    @Test
    fun filterSheetDateSectionSupportsSinceLogoffRelativeAgeFilteringAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val oldItem = clothingItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
            name = "Old Winter Coat",
            creationDate = nowSec - (5 * 86_400),
        )
        val freshItem = scriptItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000012"),
            name = "Fresh Arrival Script",
            creationDate = nowSec - 600,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
            ),
            items = linkedMapOf(
                folderId to listOf(oldItem, freshItem),
            ),
            loaded = setOf(rootId, folderId),
        )
        // Clear any persisted last logoff so fallback helper text is verified first.
        host.prefs.setLastLogoffEpochSec(host.activeAccountKey(), 0L)
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open filter sheet and verify Date controls and fallback helper note.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Date").assertIsDisplayed()
        composeRule.onNodeWithText("No prior logoff yet; using current login time.").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_date_newer_than").assertIsSelected().assertIsEnabled()
        composeRule.onNodeWithTag("inventory_filter_date_hours").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_filter_date_days").assertIsEnabled()

        // Enabling Since logoff disables Hours, Days, and direction chips.
        composeRule.onNodeWithTag("inventory_filter_since_logoff").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_date_hours").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_filter_date_days").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_filter_date_newer_than").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_filter_date_older_than").assertIsNotEnabled()

        // Turn Since logoff off, select Older than 1 day, and verify only Old Winter Coat matches.
        composeRule.onNodeWithTag("inventory_filter_since_logoff").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_date_older_than").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_date_days").performTextReplacement("1")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Old Winter Coat")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Old Winter Coat").assertIsDisplayed()
        composeRule.onNodeWithText("Fresh Arrival Script").assertDoesNotExist()

        // Re-open sheet and tap Reset -> clears date filter and badge.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
    }

    @Test
    fun openingInboxDemoFolderInListModeClearsDemosOnlyFilterAndEntersBrowseMode() {
        verifyOpeningInboxDemoFolderClearsFilters(InventoryLayoutMode.LIST)
    }

    @Test
    fun openingInboxDemoFolderInGridModeClearsDemosOnlyFilterAndEntersBrowseMode() {
        verifyOpeningInboxDemoFolderClearsFilters(InventoryLayoutMode.GRID)
    }

    private fun verifyOpeningInboxDemoFolderClearsFilters(layoutMode: InventoryLayoutMode) {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = layoutMode.prefValue
        val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val demoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000051")
        val nonDemoChildItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000051"),
            parentId = demoFolderId,
            name = "Full Coat Mesh",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val unrelatedDemoItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000052"),
            parentId = folderId,
            name = "Unrelated Demo Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
                inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                demoFolderId to InventoryFolder(demoFolderId, inboxId, "Demo Coat Pack", -1, 1),
            ),
            items = linkedMapOf(
                folderId to listOf(unrelatedDemoItem),
                demoFolderId to listOf(nonDemoChildItem),
            ),
            loaded = setOf(rootId, folderId, inboxId, demoFolderId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "inbox")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Enable demosOnly filter from the filter sheet while on Inbox tab.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_demos_only")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Demo Coat Pack").assertIsDisplayed()

        // Open the demo folder from Inbox -> switches to All tab, clears demosOnly, and browses folder contents.
        composeRule.onNodeWithText("Demo Coat Pack").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_filters_clear").assertDoesNotExist()
        composeRule.onNodeWithText("Full Coat Mesh").assertIsDisplayed()
        composeRule.onNodeWithText("Unrelated Demo Shirt").assertDoesNotExist()
    }

    @Test
    fun filterSheetFolderSortTogglesPersistReorderAndSurviveReset() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventorySortSystemFoldersToTop = true
        host.prefs.inventoryAlwaysSortFoldersByName = true
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue

        val alphaCustomId = UUID.fromString("00000000-0000-4000-8000-000000000110")
        val zebraCustomId = UUID.fromString("00000000-0000-4000-8000-000000000111")
        val texturesSystemId = UUID.fromString("00000000-0000-4000-8000-000000000112")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                alphaCustomId to InventoryFolder(alphaCustomId, rootId, "Alpha Custom", -1, 1),
                zebraCustomId to InventoryFolder(zebraCustomId, rootId, "Zebra Custom", -1, 1),
                texturesSystemId to InventoryFolder(texturesSystemId, rootId, "Textures", 0, 1),
            ),
            items = linkedMapOf(
                alphaCustomId to listOf(
                    clothingItem.copy(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000110"),
                        parentId = alphaCustomId,
                        name = "Older Jacket",
                        creationDate = 1_000,
                    ),
                ),
                zebraCustomId to listOf(
                    clothingItem.copy(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000111"),
                        parentId = zebraCustomId,
                        name = "Newer Jacket",
                        creationDate = 9_000,
                    ),
                ),
                texturesSystemId to listOf(
                    clothingItem.copy(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000112"),
                        parentId = texturesSystemId,
                        name = "Middle Texture",
                        creationDate = 5_000,
                    ),
                ),
            ),
            loaded = setOf(rootId, alphaCustomId, zebraCustomId, texturesSystemId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Default: System folders to top = true -> Textures (system) appears above Alpha Custom.
        val texturesTopDefault = composeRule.onNodeWithText("Textures").getUnclippedBoundsInRoot().top
        val alphaTopDefault = composeRule.onNodeWithText("Alpha Custom").getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected system folder Textures ($texturesTopDefault) above Alpha Custom ($alphaTopDefault)",
            texturesTopDefault < alphaTopDefault,
        )

        // Open filter sheet and verify Folder sorting section & both switches render.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Folder sorting").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_system_folders_to_top").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_always_sort_folders_by_name").assertIsDisplayed()

        // Disable both toggles and apply a transient Clothing filter, then tap Reset.
        composeRule.onNodeWithTag("inventory_filter_system_folders_to_top").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_always_sort_folders_by_name").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_clothing").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(host.prefs.inventorySortSystemFoldersToTop)
        assertFalse(host.prefs.inventoryAlwaysSortFoldersByName)

        composeRule.onNodeWithTag("inventory_filter_sheet_reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        // Reset clears transient filters only; persisted folder sort toggles remain false.
        assertFalse(host.prefs.inventorySortSystemFoldersToTop)
        assertFalse(host.prefs.inventoryAlwaysSortFoldersByName)

        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // With systemFoldersToTop = false and NAME_ASC, Alpha Custom now appears above Textures.
        val alphaTopAfterUnpin = composeRule.onNodeWithText("Alpha Custom").getUnclippedBoundsInRoot().top
        val texturesTopAfterUnpin = composeRule.onNodeWithText("Textures").getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected Alpha Custom ($alphaTopAfterUnpin) above Textures ($texturesTopAfterUnpin) when system folders to top is off",
            alphaTopAfterUnpin < texturesTopAfterUnpin,
        )

        // Switch sort to NEWEST_FIRST -> with alwaysSortFoldersByName = false, Zebra Custom (9000) precedes Alpha Custom (1000).
        composeRule.onNodeWithTag("inventory_sort_toggle").performClick()
        composeRule.waitForIdle()
        val zebraTopNewest = composeRule.onNodeWithText("Zebra Custom").getUnclippedBoundsInRoot().top
        val alphaTopNewest = composeRule.onNodeWithText("Alpha Custom").getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected Zebra Custom ($zebraTopNewest) above Alpha Custom ($alphaTopNewest) in newest-first folder sort",
            zebraTopNewest < alphaTopNewest,
        )
    }

    @Test
    fun filterSheetLinkVisibilityChipsFilterAllAndRecentTabsAndResetCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val outfitLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000099"),
            parentId = folderId,
            name = "Summer Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "Wardrobe link",
            assetId = clothingItem.id,
            ownerMask = InventoryItem.PERM_COPY,
            creationDate = nowSec - 60,
        )
        val regularItem = clothingItem.copy(creationDate = nowSec - 120)
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            ),
            items = linkedMapOf(
                folderId to listOf(regularItem, outfitLink),
            ),
            loaded = setOf(rootId, folderId, trashId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open filter sheet on ALL tab -> Links section renders with 48.dp+ chips and Show Links selected by default.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Links").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_link_show_links")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_filter_link_hide_links")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_filter_link_only_links")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)

        // Select Links Only on ALL -> badge becomes 1 and only the link appears.
        composeRule.onNodeWithTag("inventory_filter_link_only_links")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_link_only_links").assertIsSelected()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Summer Jacket Link")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Summer Jacket Link").assertIsDisplayed()
        composeRule.onNodeWithText("Summer Jacket").assertDoesNotExist()

        // Reset via filter sheet -> badge clears and Show Links is selected again.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_link_show_links").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()

        // Switch to RECENT tab -> hides links by default with no badge.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "recent")
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Summer Jacket")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("inventory_filters_badge").assertDoesNotExist()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Summer Jacket Link").assertDoesNotExist()

        // Open filter sheet on RECENT -> Hide Links is selected by default; switch to Show Links -> link appears and badge shows 1.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_link_hide_links").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("inventory_filter_link_show_links")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filters_badge").assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Summer Jacket Link")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Summer Jacket Link").assertIsDisplayed()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
    }

    @Test
    fun filterSheetEmptyFolderVisibilityChipsPersistPruneLiveBadgeAndResetToAlwaysShow() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryEmptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW.prefValue
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue

        val emptySystemId = UUID.fromString("00000000-0000-4000-8000-000000000210")
        val emptyCustomId = UUID.fromString("00000000-0000-4000-8000-000000000211")
        val unloadedCustomId = UUID.fromString("00000000-0000-4000-8000-000000000212")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                emptySystemId to InventoryFolder(emptySystemId, rootId, "Textures", 0, 1),
                emptyCustomId to InventoryFolder(emptyCustomId, rootId, "Empty Custom", -1, 1),
                folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
                unloadedCustomId to InventoryFolder(unloadedCustomId, rootId, "Pending Crawl", -1, 1),
            ),
            items = linkedMapOf(
                folderId to listOf(clothingItem),
            ),
            loaded = setOf(rootId, emptySystemId, emptyCustomId, folderId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Default ALWAYS_SHOW displays all folders and shows no active filter badge.
        composeRule.onNodeWithText("Textures").assertIsDisplayed()
        composeRule.onNodeWithText("Empty Custom").assertIsDisplayed()
        composeRule.onNodeWithText("My Favorite Outfits").assertIsDisplayed()
        composeRule.onNodeWithText("Pending Crawl").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filters_badge", useUnmergedTree = true).assertDoesNotExist()

        // Open filter sheet and verify Empty folders heading, helper copy, and 3 chips (>= 48dp).
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Empty folders").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Choose how empty folders appear while browsing or filtering.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filter_empty_folders_hide_empty")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_filter_empty_folders_show_empty_system")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_filter_empty_folders_always_show")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsSelected()

        // Select Hide empty -> persists in Prefs, prunes Textures and Empty Custom, and shows filter badge.
        composeRule.onNodeWithTag("inventory_filter_empty_folders_hide_empty")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(EmptyFolderVisibility.HIDE_EMPTY.prefValue, host.prefs.inventoryEmptyFolderVisibility)
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Textures").assertDoesNotExist()
        composeRule.onNodeWithText("Empty Custom").assertDoesNotExist()
        composeRule.onNodeWithText("My Favorite Outfits").assertIsDisplayed()
        composeRule.onNodeWithText("Pending Crawl").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_filters_badge", useUnmergedTree = true).assertIsDisplayed()

        // Tapping Clear in the inventory header restores ALWAYS_SHOW, updates Prefs, and clears the badge.
        composeRule.onNodeWithTag("inventory_filters_clear").performClick()
        composeRule.waitForIdle()
        assertEquals(EmptyFolderVisibility.ALWAYS_SHOW.prefValue, host.prefs.inventoryEmptyFolderVisibility)
        composeRule.onNodeWithTag("inventory_filters_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Textures").assertIsDisplayed()
        composeRule.onNodeWithText("Empty Custom").assertIsDisplayed()

        // Select Show empty system + Clothing filter, then tap Reset in filter sheet -> restores ALWAYS_SHOW and clears Prefs.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_empty_folders_show_empty_system")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_clothing")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(EmptyFolderVisibility.SHOW_EMPTY_SYSTEM.prefValue, host.prefs.inventoryEmptyFolderVisibility)

        composeRule.onNodeWithTag("inventory_filter_sheet_reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(EmptyFolderVisibility.ALWAYS_SHOW.prefValue, host.prefs.inventoryEmptyFolderVisibility)
        composeRule.onNodeWithTag("inventory_filter_empty_folders_always_show").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_filters_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Textures").assertIsDisplayed()
        composeRule.onNodeWithText("Empty Custom").assertIsDisplayed()
        composeRule.onNodeWithText("My Favorite Outfits").assertIsDisplayed()
        composeRule.onNodeWithText("Pending Crawl").assertIsDisplayed()
    }

    @Test
    fun zeroResultFilteredSearchShowsFilteredEmptyStateAndClearFiltersAcrossEmptyFolderVisibility() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.prefs.inventoryEmptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM.prefValue
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue

        val emptySystemId = UUID.fromString("00000000-0000-4000-8000-000000000220")
        val emptyCustomId = UUID.fromString("00000000-0000-4000-8000-000000000221")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                emptySystemId to InventoryFolder(emptySystemId, rootId, "Textures", 0, 1),
                emptyCustomId to InventoryFolder(emptyCustomId, rootId, "Empty Custom", -1, 1),
                folderId to InventoryFolder(folderId, rootId, "My Favorite Outfits", -1, 1),
            ),
            items = linkedMapOf(
                folderId to listOf(clothingItem),
            ),
            loaded = setOf(rootId, emptySystemId, emptyCustomId, folderId),
        )
        setSessionInventory(host.session, state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val emptyFilteredText = app.getString(FeatureInventoryR.string.inventory_empty_filtered)
        val clearFiltersText = app.getString(FeatureInventoryR.string.inventory_clear_filters)

        // Apply a zero-match filter (Animations) under default SHOW_EMPTY_SYSTEM.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_animations")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_sheet_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Textures").assertDoesNotExist()
        composeRule.onNodeWithText("Empty Custom").assertDoesNotExist()
        composeRule.onNodeWithText(emptyFilteredText).assertIsDisplayed()
        composeRule.onNodeWithText(clearFiltersText).assertIsDisplayed()

        // Switch Empty folders to ALWAYS_SHOW while the zero-match filter stays active: empty state remains visible.
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_filter_empty_folders_always_show")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_filter_sheet_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Textures").assertDoesNotExist()
        composeRule.onNodeWithText("Empty Custom").assertDoesNotExist()
        composeRule.onNodeWithText(emptyFilteredText).assertIsDisplayed()
        composeRule.onNodeWithText(clearFiltersText).assertIsDisplayed()

        // Tapping Clear filters restores unfiltered browsing with ALWAYS_SHOW folders visible.
        composeRule.onNodeWithText(clearFiltersText).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Textures").assertIsDisplayed()
        composeRule.onNodeWithText("Empty Custom").assertIsDisplayed()
        composeRule.onNodeWithText("My Favorite Outfits").assertIsDisplayed()
    }

    @Test
    fun inventoryHeaderAndBreadcrumbsExposesToolbarBackTagAndSharedDropdownTouchTargets() {
        val state = sampleState()
        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { null },
            setLastFailedRefreshFolderId = {},
            getNotecardEditorMode = { null },
            setNotecardEditorMode = {},
            getLinkManagerRequest = { null },
            setLinkManagerRequest = {},
        )
        val filterState = InventoryFilterState(tab = InventoryTab.ALL)
        val visible = InventoryActionLogic.resolveVisibleEntries(state, folderId, "", filterState)
        val tabContext = InventoryActionLogic.resolveTabFolderContext(state, InventoryTab.ALL, folderId, visible)
        var currentPath = listOf(folderId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryHeaderAndBreadcrumbs(
                    uiState = uiState,
                    inv = state,
                    crawlProgress = InventoryCrawlProgress(),
                    path = currentPath,
                    libraryPath = emptyList(),
                    onPathChange = { currentPath = it },
                    onLibraryPathChange = {},
                    filterQuery = "",
                    isLibraryTab = false,
                    filterState = filterState,
                    hasActiveSearch = false,
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    activePath = currentPath,
                    libraryMissing = false,
                    current = folderId,
                    currentFolder = state.folders[folderId],
                    visible = visible,
                    tabContext = tabContext,
                    folders = visible.folders,
                    items = visible.items,
                    totalCount = visible.items.size,
                    indexedCount = visible.items.size,
                    isLoaded = true,
                    triggerManualRefresh = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_toolbar_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(emptyList<UUID>(), currentPath)

        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_multi_select_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_layout_mode_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        listOf(
            "inventory_new_folder",
            "inventory_new_notecard",
            "inventory_upload_asset",
            "inventory_menu_protected_folders",
            "inventory_menu_hygiene",
            "inventory_menu_broken_links",
            "inventory_refresh",
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun wideInventoryToolbarSharesCanonicalTagsAnd48dpDropdownItemsWithCompactMode() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("My Favorite Outfits").performClick()
        composeRule.waitForIdle()

        listOf(
            "inventory_toolbar_back",
            "inventory_nav_back",
            "inventory_nav_forward",
            "inventory_undo_button",
            "inventory_redo_button",
            "inventory_protected_folders_button",
            "inventory_multi_select_toggle",
            "inventory_layout_mode_toggle",
            "inventory_toolbar_new_folder",
            "inventory_create_menu",
            "inventory_folder_actions_menu",
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()

        listOf(
            "inventory_new_folder",
            "inventory_new_notecard",
            "inventory_upload_asset",
            "inventory_menu_protected_folders",
            "inventory_menu_hygiene",
            "inventory_menu_broken_links",
            "inventory_refresh",
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun searchImeActionHidesKeyboardClearsFocusAndPreservesActiveQuery() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var hideCalls = 0
        val keyboardController = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hideCalls += 1
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboardController) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        searchInput.performTextReplacement("Jacket")
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(0, hideCalls)
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Door Controller Script").assertDoesNotExist()

        searchInput.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, hideCalls)
        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        val _ = searchInput.assertTextContains("Jacket")
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Door Controller Script").assertDoesNotExist()
    }

    @Test
    fun searchImeActionWithEmptyQueryHidesKeyboardWithoutAlteringFolderNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var hideCalls = 0
        val keyboardController = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hideCalls += 1
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboardController) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into a subfolder first to verify empty Search IME action preserves folder navigation.
        composeRule.onNodeWithText("My Favorite Outfits").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Door Controller Script").assertIsDisplayed()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)

        searchInput.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, hideCalls)
        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Door Controller Script").assertIsDisplayed()
    }

    @Test
    fun offlineGridSwitchRebindsSmartCollectionsAndItemTagsWithoutLeakage() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        host.selectActiveGrid(Grid.AGNI.key)
        val agniScope = host.activeAccountKey()
        host.inventorySmartCollectionStore.save(
            agniScope,
            InventorySmartCollectionSnapshot(
                userPresets = listOf(
                    InventorySmartCollection(
                        id = "agni_favs",
                        name = "Agni Favorites",
                        createdAtMs = 100L,
                        updatedAtMs = 100L,
                    ),
                ),
            ),
        )
        host.inventoryItemTagStore.save(
            agniScope,
            InventoryItemTagSnapshot(
                entries = mapOf(
                    clothingItem.id to InventoryItemTagEntry(
                        tags = listOf("agni-wear"),
                    ),
                ),
            ),
        )

        host.selectActiveGrid(Grid.ADITI.key)
        val aditiScope = host.activeAccountKey()
        host.inventorySmartCollectionStore.save(
            aditiScope,
            InventorySmartCollectionSnapshot(
                userPresets = listOf(
                    InventorySmartCollection(
                        id = "aditi_builds",
                        name = "Aditi Builds",
                        createdAtMs = 200L,
                        updatedAtMs = 200L,
                    ),
                ),
            ),
        )
        host.inventoryItemTagStore.save(
            aditiScope,
            InventoryItemTagSnapshot(
                entries = mapOf(
                    clothingItem.id to InventoryItemTagEntry(
                        tags = listOf("aditi-beta"),
                    ),
                ),
            ),
        )

        host.selectActiveGrid(Grid.AGNI.key)
        host.inventoryOrganizationController.reset()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Agni Favorites").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Agni Favorites").assertIsDisplayed()
        composeRule.onNodeWithText("Aditi Builds").assertDoesNotExist()
        assertEquals(
            listOf("agni-wear"),
            host.inventoryOrganizationController.itemTags.value[clothingItem.id]?.tags,
        )

        // Switch grids while still disconnected; InventoryScreen must rebind the controller
        // and replace Grid A's smart collections and tags with Grid B's state immediately.
        composeRule.runOnIdle {
            host.selectActiveGrid(Grid.ADITI.key)
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Aditi Builds").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Agni Favorites").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Aditi Builds").assertIsDisplayed()
        composeRule.onNodeWithText("Agni Favorites").assertDoesNotExist()
        assertEquals(
            listOf("aditi-beta"),
            host.inventoryOrganizationController.itemTags.value[clothingItem.id]?.tags,
        )
    }

    @Test
    fun swissGridSearchSurfaceKeepsNeutralFillAndFourSidedOutlineWithoutTopOnlyRule() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        lateinit var capturedLook: ResolvedLook
        lateinit var capturedCs: ColorScheme
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                capturedLook = LocalLinkpointLook.current
                capturedCs = MaterialTheme.colorScheme
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val searchSurface = composeRule.onNodeWithTag("inventory_search_surface")
        val _ = searchSurface.assertIsDisplayed()
        val idleNode = searchSurface.fetchSemanticsNode()
        val idleBackgrounds = idleNode.observedBackgroundColors()
        val idleBorders = idleNode.observedBorders()

        assertTrue(
            "Swiss Grid inventory search must keep non-transparent surfaceContainerLow fill (observed=$idleBackgrounds)",
            idleBackgrounds.contains(capturedCs.surfaceContainerLow),
        )
        val idleBorder = resolveLinkpointInlineTextFieldBorder(capturedLook, capturedCs.outlineVariant)
        assertEquals(
            "Swiss Grid inventory search must draw a 4-sided outline border when empty",
            listOf(ObservedBorder(width = requireNotNull(idleBorder).width, color = capturedCs.outlineVariant, shape = capturedLook.inputShape)),
            idleBorders,
        )

        val (idleStyle, idlePolicy) = resolveThemedSurfacePolicy(
            look = capturedLook,
            colorScheme = capturedCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.TILE,
            shape = capturedLook.inputShape,
            containerColor = capturedCs.surfaceContainerLow,
            border = idleBorder,
            useDefaultBorder = true,
            allowSurfaceTreatment = false,
            allowRuleBorderRouting = false,
            allowNeutralCardFillNormalization = false,
        )
        val idleRule = resolveThemedSurfaceRuleStyle(
            look = capturedLook,
            role = ThemedSurfaceRole.TILE,
            useDefaultBorder = true,
            border = idleBorder,
            borderColor = null,
            containerColor = capturedCs.surfaceContainerLow,
            colorScheme = capturedCs,
            allowRuleBorderRouting = false,
        )
        assertEquals(capturedCs.surfaceContainerLow, idleStyle.containerColor)
        assertEquals(idleBorder, idlePolicy.surfaceBorder)
        assertEquals(0.dp, idleRule.topRuleWidth)
        assertEquals(0.dp, idleRule.bottomRuleWidth)

        // Active query switches the 4-sided border to primary while retaining the neutral fill.
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("Jacket")
        composeRule.waitForIdle()
        val activeNode = searchSurface.fetchSemanticsNode()
        val activeBorder = requireNotNull(resolveLinkpointInlineTextFieldBorder(capturedLook, capturedCs.primary))
        assertTrue(
            "Active query search must retain neutral surfaceContainerLow fill",
            activeNode.observedBackgroundColors().contains(capturedCs.surfaceContainerLow),
        )
        assertEquals(
            "Active query search must draw a 4-sided primary border",
            listOf(ObservedBorder(width = activeBorder.width, color = capturedCs.primary, shape = capturedLook.inputShape)),
            activeNode.observedBorders(),
        )
    }

    @Test
    fun inventorySearchSurfaceStaysBorderlessInTonalAndRetroBevelLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var layoutPack by mutableIntStateOf(0)
        val layouts = listOf(LayoutPacks.DEFAULT, LayoutPacks.WIN95)
        composeRule.setContent {
            key(layoutPack) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layouts[layoutPack]) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Material tonal (non-high-contrast) stays borderless.
        val tonalSurface = composeRule.onNodeWithTag("inventory_search_surface").fetchSemanticsNode()
        assertTrue(
            "Material tonal inventory search surface must stay borderless (observed=${tonalSurface.observedBorders()})",
            tonalSurface.observedBorders().isEmpty(),
        )

        // Win95 retroControlBevel stays borderless on ThemedSurface so retroInputWell draws the bezel without double border.
        layoutPack = 1
        composeRule.waitForIdle()
        val win95Surface = composeRule.onNodeWithTag("inventory_search_input_well").fetchSemanticsNode()
        assertTrue(
            "Win95 retro-bevel inventory search surface must stay borderless (observed=${win95Surface.observedBorders()})",
            win95Surface.observedBorders().isEmpty(),
        )
    }
}
