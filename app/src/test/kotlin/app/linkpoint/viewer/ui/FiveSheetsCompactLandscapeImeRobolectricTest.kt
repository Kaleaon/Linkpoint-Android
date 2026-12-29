package app.linkpoint.viewer.ui

import android.view.inspector.WindowInspector
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests on a compact landscape phone (`w640dp-h360dp-land`) with
 * simulated soft keyboard (IME) insets verifying that all five migrated phone modal sheets keep
 * positive, scrollable list/form height without throwing `IllegalStateException`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w640dp-h360dp-land")
class FiveSheetsCompactLandscapeImeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchImeInsetsToAllWindows(imeHeightDp: Int) {
        composeRule.runOnIdle {
            val density = ApplicationProvider.getApplicationContext<TestLinkpointApp>().resources.displayMetrics.density
            val imePx = (imeHeightDp * density).toInt()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
                .build()
            for (view in WindowInspector.getGlobalWindowViews()) {
                val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
            }
        }
        composeRule.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun languagePickerSheetKeepsPositiveRowHeightUnderCompactLandscapeAndIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LanguagePickerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        dispatchImeInsetsToAllWindows(imeHeightDp = 185)

        val _ = composeRule.onNodeWithTag("language_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("language_sheet_search").performScrollTo().assertIsDisplayed()
        val systemRowBounds = composeRule
            .onNodeWithTag("language_option_system")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected language_option_system to have positive height under landscape IME, got ${systemRowBounds.height}",
            systemRowBounds.height > 0.dp,
        )
    }

    @Test
    fun appearanceBottomSheetKeepsThemeNameInputUnoccludedByFooterAndSwitchesTabsCleanlyUnderIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        dispatchImeInsetsToAllWindows(imeHeightDp = 185)

        val _ = composeRule.onNodeWithTag("appearance_sheet_body").assertIsDisplayed()
        val nameInputBounds = composeRule
            .onNodeWithTag("theme_studio_name_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected theme_studio_name_input to have positive height under landscape IME, got ${nameInputBounds.height}",
            nameInputBounds.height > 0.dp,
        )

        val saveButtonBounds = composeRule
            .onNodeWithTag("theme_studio_save")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected theme_studio_save footer button to remain reachable with positive height, got ${saveButtonBounds.height}",
            saveButtonBounds.height > 0.dp,
        )

        // Switching to Palettes and Layouts tabs under unified scroll must not crash.
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").performScrollTo().performClick()
        composeRule.waitForIdle()
        val palettesListBounds = composeRule
            .onNodeWithTag("appearance_palettes_list")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected appearance_palettes_list to have positive height, got ${palettesListBounds.height}",
            palettesListBounds.height > 0.dp,
        )

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").performScrollTo().performClick()
        composeRule.waitForIdle()
        val layoutsListBounds = composeRule
            .onNodeWithTag("appearance_layouts_list")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected appearance_layouts_list to have positive height, got ${layoutsListBounds.height}",
            layoutsListBounds.height > 0.dp,
        )
    }

    @Test
    fun inventoryLinkManagerSheetRendersBrokenLinksWithUnloadedBannerScopeChipsAndFooterUnderLandscapeIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val unloadedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000104")
        val brokenLinkId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val missingTargetId = UUID.fromString("00000000-0000-4000-8000-000000000999")

        val brokenLink = InventoryItem(
            id = brokenLinkId,
            parentId = outfitId,
            name = "Broken Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = missingTargetId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                outfitId to InventoryFolder(outfitId, myOutfitsId, "Streetwear", 47, 1),
                unloadedFolderId to InventoryFolder(unloadedFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                outfitId to listOf(brokenLink),
            ),
            // Leave unloadedFolderId unloaded so UnloadedFoldersBanner renders.
            loaded = setOf(rootId, myOutfitsId, outfitId),
        )
        setSessionInventory(app.host.session, inv)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                InventoryLinkManagerSheet(
                    host = app.host,
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.BROKEN_LINKS,
                        initialBrokenScope = BrokenLinkScope.MY_OUTFITS,
                    ),
                    onJumpToLink = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        dispatchImeInsetsToAllWindows(imeHeightDp = 185)

        val _ = composeRule.onNodeWithTag("link_manager_unloaded_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_manager_scope_my_outfits").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_manager_scope_all_inventory").performScrollTo().assertIsDisplayed()

        // Complete the crawl so broken links populate alongside the scope chips and footer.
        setSessionInventory(app.host.session, inv.copy(loaded = inv.folders.keys))
        composeRule.waitForIdle()

        val brokenRowTag = "link_manager_broken_row_$brokenLinkId"
        awaitNodeWithTag(brokenRowTag)
        val rowBounds = composeRule
            .onNodeWithTag(brokenRowTag)
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected broken link row to have positive height with scope chips + footer active, got ${rowBounds.height}",
            rowBounds.height > 0.dp,
        )

        // Select the broken link so StickySheetFooter appears and verify it stays reachable.
        val _ = composeRule.onNodeWithTag(brokenRowTag).performClick()
        composeRule.waitForIdle()
        val footerBounds = composeRule
            .onNodeWithTag("link_manager_broken_delete_cta")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected broken links StickySheetFooter CTA to have positive height, got ${footerBounds.height}",
            footerBounds.height > 0.dp,
        )
    }

    @Test
    fun linkManagerItemPickerSheetKeepsSearchAndRowsReachableUnderLandscapeIme() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val item1Id = UUID.fromString("00000000-0000-4000-8000-000000000311")
        val items = (1..8).map { idx ->
            val id = if (idx == 1) item1Id else UUID.fromString("00000000-0000-4000-8000-%012d".format(310 + idx))
            InventoryItem(
                id = id,
                parentId = rootId,
                name = "Picker Item $idx",
                assetType = InventoryActionLogic.ASSET_CLOTHING,
                invType = 5,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
            items = mapOf(rootId to items),
            loaded = setOf(rootId),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LinkManagerItemPickerSheet(
                    inv = inv,
                    title = "Choose source item",
                    allowLinks = false,
                    excludeItemId = null,
                    scanDispatcher = Dispatchers.Unconfined,
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        dispatchImeInsetsToAllWindows(imeHeightDp = 185)

        val firstItemTag = "link_manager_picker_item_$item1Id"
        awaitNodeWithTag(firstItemTag)
        val _ = composeRule.onNodeWithTag("link_manager_picker_search").performScrollTo().assertIsDisplayed()
        val itemBounds = composeRule
            .onNodeWithTag(firstItemTag)
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected picker item row to have positive height under landscape IME, got ${itemBounds.height}",
            itemBounds.height > 0.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun worldCommandPaletteSheetKeepsResultsReachableWithConditionalBannersUnderLandscapeIme() {
        val pendingApproval = McpPendingApproval(
            id = "approval_1",
            clientName = CommandPaletteRegistry.CLIENT_NAME,
            toolName = "world_rez_prim",
            toolTitle = "Rez Prim",
            category = McpToolCategory.WORLD_BUILD,
            argumentsSummary = "box at <128, 128, 25>",
            createdAtMs = 1_700_000_000_000L,
            expiresAtMs = 1_700_000_060_000L,
            canApproveForSession = false,
        )
        val runningStatus = QuickRoutineStatus.Running(
            routineId = "routine_1",
            routineName = "Morning Check-In",
            stepIndex = 1,
            totalSteps = 3,
            stepLabel = "Set lighting",
            stepToolName = "set_weather",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Command Palette",
                    compactBodyHeaderReserve = 220.dp,
                    scrollableBody = false,
                    compactHeightScrollAdaptive = true,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                ) {
                    CommandPaletteSheetContent(
                        routines = emptyList(),
                        toolPermissions = emptyMap(),
                        killSwitchEngaged = true,
                        pendingApprovals = listOf(pendingApproval),
                        recentIds = emptyList(),
                        canUndo = true,
                        dictationController = null,
                        quickRoutineStatus = runningStatus,
                        speechRecognitionAvailable = false,
                        startVoiceOnOpen = false,
                        onRequestVoiceListening = {},
                        onExecuteTool = { _, _ -> McpExecutionResult(text = "Done") },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        dispatchImeInsetsToAllWindows(imeHeightDp = 185)

        val _ = composeRule.onNodeWithTag("command_palette_kill_switch_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_active_routine_banner").performScrollTo().assertIsDisplayed()
        val resultsBounds = composeRule
            .onNodeWithTag("command_palette_results_list")
            .performScrollTo()
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected command_palette_results_list to have positive height with banners + IME active, got ${resultsBounds.height}",
            resultsBounds.height > 0.dp,
        )
    }
}
